package com.naqistudio.app.ml.cloud

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.naqistudio.app.MainActivity
import com.naqistudio.app.R
import com.naqistudio.app.core.audio.AudioDecodeHelper
import com.naqistudio.app.core.audio.AudioGainUtils
import com.naqistudio.app.core.audio.MediaDecoder
import com.naqistudio.app.data.AppSettingsStore
import com.naqistudio.app.data.ProjectStore
import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.vad.GapDetectionMode
import com.naqistudio.app.ml.vad.GapDetectorConfig
import com.naqistudio.app.ml.vad.GapRemoverEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import java.io.File

/**
 * Watches an active cloud separation job via `ActiveJobStore` as a **dataSync Foreground Service**
 * (Android 14+/16 & MediaTek battery-manager safe!) with a live progress notification and Cancel action.
 */
class JobWatchWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    private var isEn: Boolean = false

    override suspend fun doWork(): Result {
        isEn = AppSettingsStore(applicationContext).load().isEnglish
        CloudSeparatorClient.useEnglish = isEn
        val jobStore = ActiveJobStore(applicationContext)
        val active = jobStore.load() ?: return Result.success()
        val cfg = CloudConfigStore(applicationContext).load()
        if (!cfg.isConfigured || cfg.apiToken.isBlank()) return Result.failure()

        ensureChannel()
        runCatching { setForeground(createForegroundInfo(active.title, 28, if (isEn) "Resuming in background…" else "جاري المتابعة في الخلفية…")) }

        val workDir = File(active.workDirPath).apply { mkdirs() }
        val vocWav = File(workDir, "vocals.wav")
        val instWav = File(workDir, "instrumental.wav")
        val origWav = File(active.origWavPath)
        var lastNotifMs = 0L

        return try {
            val res = CloudSeparatorClient.pollAndDownloadJob(
                serverUrl = cfg.serverUrl,
                apiToken = cfg.apiToken,
                jobId = active.jobId,
                workDir = workDir,
                startedAtMs = active.startedAtMs
            ) { upd ->
                val now = System.currentTimeMillis()
                if (now - lastNotifMs >= 1500L) {
                    lastNotifMs = now
                    val pct = (upd.progress * 100f).toInt().coerceIn(0, 99)
                    runCatching {
                        setForegroundAsync(createForegroundInfo(active.title, pct, upd.statusText))
                    }
                }
            }

            // Guard against race if foreground Activity already finalized this exact job.
            if (jobStore.load()?.jobId != active.jobId) {
                return Result.success()
            }

            runCatching { setForeground(createForegroundInfo(active.title, 94, if (isEn) "Preparing stems…" else "تجهيز المسارات…")) }

            val extraWavs = linkedMapOf<String, String>()
            val extraMp3s = linkedMapOf<String, String>()
            val (vocMp3, instMp3) = coroutineScope {
                val vDef = res.vocalsFile?.let { vf ->
                    async(Dispatchers.IO) {
                        AudioDecodeHelper.ensureWavStem(
                            applicationContext, vf, vocWav, workDir, "voc_w.f32",
                            keepRawMp3Path = File(workDir, "vocals_src.mp3")
                        )
                    }
                }
                val iDef = res.instrumentalFile?.let { inf ->
                    async(Dispatchers.IO) {
                        AudioDecodeHelper.ensureWavStem(
                            applicationContext, inf, instWav, workDir, "inst_w.f32",
                            keepRawMp3Path = File(workDir, "instrumental_src.mp3")
                        )
                    }
                }
                val eDefs = res.extraStemFiles.map { (stemKey, file) ->
                    async(Dispatchers.IO) {
                        val targetWav = File(workDir, "$stemKey.wav")
                        val savedMp3 = AudioDecodeHelper.ensureWavStem(
                            applicationContext, file, targetWav, workDir, "${stemKey}_w.f32",
                            keepRawMp3Path = File(workDir, "${stemKey}_src.mp3")
                        )
                        Triple(stemKey, targetWav.absolutePath, savedMp3?.absolutePath)
                    }
                }
                for (ed in eDefs) {
                    val (k, wp, mp) = ed.await()
                    extraWavs[k] = wp
                    if (mp != null) extraMp3s[k] = mp
                }
                vDef?.await() to iDef?.await()
            }

            if (!origWav.exists()) {
                runCatching {
                    val decoded = MediaDecoder.decodeToPcm16WavDirect(applicationContext, Uri.parse(active.sourceUri), origWav)
                    val sr = AudioGainUtils.readWavHeader(vocWav).sampleRateHz
                    if (decoded.sampleRateHz != sr) {
                        val tmpPcm = File(workDir, "orig_w.f32")
                        val aligned = File(workDir, "orig_aligned.wav")
                        val info = MediaDecoder.decodeToFloatPcmFile(applicationContext, Uri.parse(active.sourceUri), tmpPcm)
                        AudioDecodeHelper.writeResampledWav(tmpPcm, aligned, info.sampleRateHz, info.channels, sr)
                        tmpPcm.delete()
                        origWav.delete()
                        aligned.renameTo(origWav)
                    }
                }
            }

            val segments = if (active.presetId == CloudPreset.PODCAST.id) {
                runCatching {
                    GapRemoverEngine.analyzeDualStemsWav(
                        vocWav, instWav, GapDetectorConfig(mode = GapDetectionMode.SPEECH_VIDEO, minGapMs = 800L)
                    )
                }.getOrDefault(emptyList())
            } else {
                emptyList()
            }

            val project = StudioProject(
                id = active.projectId,
                title = active.title,
                sourceUri = active.sourceUri,
                hasVideoTrack = active.hasVideoTrack && !active.isTrimmed,
                wasTrimmedVideo = active.hasVideoTrack && active.isTrimmed,
                modelId = active.modelId,
                presetId = active.presetId,
                vocalsWavPath = vocWav.absolutePath,
                instrumentalWavPath = instWav.absolutePath,
                originalWavPath = origWav.takeIf { it.exists() }?.absolutePath,
                segments = segments,
                extraStems = extraWavs,
                mp3VocalsPath = vocMp3?.absolutePath,
                mp3InstPath = instMp3?.absolutePath,
                extraStemsMp3 = extraMp3s
            )
            ProjectStore(File(applicationContext.filesDir, "projects")).save(project)
            jobStore.clear()
            postDoneNotification(project.id, project.title)
            Result.success()
        } catch (t: Throwable) {
            if (runAttemptCount < 2) Result.retry() else Result.failure()
        }
    }

    private fun ensureChannel() {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(CHANNEL_ID, if (isEn) "Separation Jobs" else "مهام الفصل", NotificationManager.IMPORTANCE_LOW)
        manager.createNotificationChannel(channel)
        val doneChannel = NotificationChannel(DONE_CHANNEL_ID, if (isEn) "Separation Complete" else "اكتمال الفصل", NotificationManager.IMPORTANCE_DEFAULT)
        manager.createNotificationChannel(doneChannel)
    }

    private fun createForegroundInfo(title: String, progressPct: Int, statusText: String): ForegroundInfo {
        val cancelIntent = WorkManager.getInstance(applicationContext).createCancelPendingIntent(id)
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            applicationContext,
            PROGRESS_NOTIF_ID,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notif = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_naqi)
            .setContentTitle(if (isEn) "Naqi • $title ($progressPct%)" else "نقي • $title ($progressPct%)")
            .setContentText(statusText)
            .setProgress(100, progressPct, false)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openPending)
            .addAction(0, if (isEn) "Cancel" else "إلغاء", cancelIntent)
            .build()

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            ForegroundInfo(PROGRESS_NOTIF_ID, notif, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else {
            ForegroundInfo(PROGRESS_NOTIF_ID, notif)
        }
    }

    private fun postDoneNotification(projectId: String, title: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannel()

        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(EXTRA_OPEN_PROJECT_ID, projectId)
        }
        val pending = PendingIntent.getActivity(
            applicationContext,
            projectId.hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(applicationContext, DONE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_naqi)
            .setContentTitle(if (isEn) "Separated \"$title\"" else "تم فصل «$title»")
            .setContentText(if (isEn) "Tap to open project in Studio" else "اضغط لفتح المشروع في الاستوديو")
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()

        NotificationManagerCompat.from(applicationContext).notify(projectId.hashCode(), notification)
    }

    companion object {
        const val UNIQUE_WORK_NAME = "naqi_active_cloud_job"
        const val EXTRA_OPEN_PROJECT_ID = "extra_open_project_id"
        private const val CHANNEL_ID = "naqi_cloud_progress"
        private const val DONE_CHANNEL_ID = "naqi_cloud_jobs"
        private const val PROGRESS_NOTIF_ID = 4101

        fun enqueue(context: Context) {
            val req = OneTimeWorkRequestBuilder<JobWatchWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, req)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}
