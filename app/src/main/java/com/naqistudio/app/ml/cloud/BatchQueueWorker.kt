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
import com.naqistudio.app.core.audio.AacM4aExporter
import com.naqistudio.app.core.audio.AudioDecodeHelper
import com.naqistudio.app.core.audio.MediaDecoder
import com.naqistudio.app.core.audio.PublicExporter
import com.naqistudio.app.data.AppSettingsStore
import com.naqistudio.app.data.ProjectStore
import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.vad.GapDetectionMode
import com.naqistudio.app.ml.vad.GapDetectorConfig
import com.naqistudio.app.ml.vad.GapRemoverEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.UUID

/**
 * Persistent background Foreground Service (`dataSync`) that processes 1 or 20+ songs end-to-end
 * even when the user leaves, locks, or closes the app:
 * - Compresses/uploads each song smartly
 * - Requests only the user's chosen stem(s) (`both` / `vocals` / `instrumental`)
 * - Saves finished stems directly to `Music/NaqiStudio/<folder>/` (zero manual downloading!)
 * - Skips decoding giant WAVs for batch items to save 1.5+ GB and minutes of CPU
 * - Sends live progress notifications and a final completion notification.
 */
class BatchQueueWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    private var isEn: Boolean = false

    override suspend fun doWork(): Result {
        isEn = AppSettingsStore(applicationContext).load().isEnglish
        CloudSeparatorClient.useEnglish = isEn
        val snapshot0 = BatchQueueStore.load(applicationContext) ?: return Result.success()
        if (snapshot0.items.isEmpty()) return Result.success()

        val liveCfg = CloudConfigStore(applicationContext).load()
        val apiToken = liveCfg.apiToken.trim()
        val serverUrl = snapshot0.serverUrl.ifBlank { liveCfg.serverUrl }.trim()
        if (serverUrl.isBlank() || apiToken.isBlank()) {
            BatchQueueStore.update(applicationContext) {
                it.copy(isActive = false, finishedAtMs = System.currentTimeMillis(), summaryText = if (isEn) "Check server URL and API Token" else "تحقق من رابط السيرفر والـ Token")
            }
            return Result.failure()
        }

        val cfg = CloudConfig(
            serverUrl = serverUrl,
            apiToken = apiToken,
            selectedModelId = snapshot0.modelId,
            applyDereverb = snapshot0.applyDereverb,
            selectedPresetId = snapshot0.presetId,
            selectedQualityId = snapshot0.qualityId,
            selectedOutputFormatId = snapshot0.outputFormatId,
            selectedKeepModeId = snapshot0.keepModeId,
            autoSaveToDevice = snapshot0.autoSaveToDevice
        )

        ensureChannels()
        val total = snapshot0.items.size
        val isBatch = total > 1
        var lastNotifMs = 0L
        var lastRemoteJobId: String? = null
        var lastProjectOpened: String? = null
        var lastSingleSummary: String? = null
        var totalSavedFiles = 0

        runCatching {
            setForeground(
                createForegroundInfo(
                    title = if (isBatch) { if (isEn) "Naqi • Preparing batch ($total)" else "نقي • تجهيز الدفعة ($total)" } else { if (isEn) "Naqi • ${snapshot0.items.first().displayName}" else "نقي • ${snapshot0.items.first().displayName}" },
                    progressPct = 1,
                    statusText = if (isEn) "Starting…" else "جاري البدء…"
                )
            )
        }

        val projectStore = ProjectStore(File(applicationContext.filesDir, "projects"))

        return try {
            for (idx in snapshot0.items.indices) {
                if (isStopped) throw CancellationException("Cancelled by user")
                val latest = BatchQueueStore.load(applicationContext) ?: break
                val item = latest.items.getOrNull(idx) ?: continue
                if (item.status == QueueItemStatus.DONE) {
                    totalSavedFiles += item.savedFilesCount
                    continue
                }

                val prefix = if (isBatch) "${idx + 1}/$total — " else ""
                val itemStartMs = System.currentTimeMillis()
                BatchQueueStore.update(applicationContext) { snap ->
                    val list = snap.items.toMutableList()
                    if (idx in list.indices) {
                        list[idx] = list[idx].copy(status = QueueItemStatus.RUNNING, error = null, statusText = if (isEn) "Preparing file…" else "تجهيز الملف…")
                    }
                    snap.copy(items = list, currentIndex = idx, isActive = true)
                }

                fun report(upd: CloudProgressUpdate) {
                    val p = upd.progress.coerceIn(0f, 0.99f)
                    BatchQueueStore.update(applicationContext) { snap ->
                        val list = snap.items.toMutableList()
                        if (idx in list.indices) {
                            list[idx] = list[idx].copy(
                                status = QueueItemStatus.RUNNING,
                                progress = maxOf(list[idx].progress, p),
                                phaseIndex = upd.phaseIndex,
                                etaSeconds = upd.etaSeconds,
                                statusText = upd.statusText
                            )
                        }
                        snap.copy(items = list, currentIndex = idx, isActive = true)
                    }
                    val now = System.currentTimeMillis()
                    if (now - lastNotifMs >= 1000L) {
                        lastNotifMs = now
                        val overallPct = (((idx + p) / total) * 100f).toInt().coerceIn(0, 99)
                        val title = if (isBatch) { if (isEn) "Naqi • ${idx + 1}/$total • ${item.displayName}" else "نقي • ${idx + 1}/$total • ${item.displayName}" } else { if (isEn) "Naqi • ${item.displayName}" else "نقي • ${item.displayName}" }
                        runCatching { setForegroundAsync(createForegroundInfo(title, overallPct, upd.statusText)) }
                    }
                }

                try {
                    val projId = item.projectId ?: "${safeStem(item.displayName).take(14)}_${System.currentTimeMillis().toString(36)}_${UUID.randomUUID().toString().replace("-", "").take(6)}"
                    val workDir = item.workDirPath?.let { File(it) } ?: File(applicationContext.filesDir, "jobs/$projId")
                    workDir.mkdirs()
                    val origWav = File(workDir, "original.wav")
                    val isTrimmed = item.trimEndMs != null || item.trimStartMs > 0L
                    val wantsLossless = cfg.outputFormat == CloudOutputFormat.FLAC || cfg.outputFormat == CloudOutputFormat.WAV

                    var uploadMs = 0L
                    val remoteJobId = item.remoteJobId?.takeIf { it.isNotBlank() } ?: run {
                        val (uploadFile, uploadName, tempUpload) = prepareUploadFile(item, workDir, origWav, wantsLossless, keepOrigWav = !isBatch, ::report)
                        val tUp = System.currentTimeMillis()
                        val jid = try {
                            CloudSeparatorClient.submitJob(cfg, uploadFile, uploadName, ::report)
                        } finally {
                            tempUpload?.delete()
                        }
                        uploadMs = (System.currentTimeMillis() - tUp).coerceAtLeast(0L)
                        BatchQueueStore.update(applicationContext) { snap ->
                            val list = snap.items.toMutableList()
                            if (idx in list.indices) {
                                list[idx] = list[idx].copy(remoteJobId = jid, projectId = projId, workDirPath = workDir.absolutePath)
                            }
                            snap.copy(items = list)
                        }
                        jid
                    }
                    lastRemoteJobId = remoteJobId

                    val res = CloudSeparatorClient.pollAndDownloadJob(
                        serverUrl = cfg.serverUrl,
                        apiToken = cfg.apiToken,
                        jobId = remoteJobId,
                        workDir = workDir,
                        startedAtMs = System.currentTimeMillis(),
                        keepModeId = cfg.selectedKeepModeId,
                        onProgress = ::report
                    )
                    lastRemoteJobId = null

                    val tDec = System.currentTimeMillis()
                    var savedCount = 0
                    var savedFolderLabel: String? = null
                    val indexPrefix = if (isBatch) "%02d_".format(idx + 1) else ""
                    val baseStemName = "${indexPrefix}${safeStem(item.displayName)}"
                    val musicSubfolder = if (cfg.autoSaveToDevice) snapshot0.folderName else null

                    suspend fun persistAndAutoSave(rawFile: File, suffixLabel: String, targetName: String): File {
                        val ext = rawFile.extension.lowercase().ifEmpty { cfg.outputFormat.id }
                        val finalSrc = File(workDir, "${targetName}.$ext")
                        if (rawFile.absolutePath != finalSrc.absolutePath) {
                            if (finalSrc.exists()) finalSrc.delete()
                            if (!rawFile.renameTo(finalSrc)) {
                                rawFile.copyTo(finalSrc, overwrite = true)
                                rawFile.delete()
                            }
                        }
                        if (musicSubfolder != null) {
                            val dispName = "${baseStemName}_${suffixLabel}.$ext"
                            val mime = PublicExporter.mimeTypeForAudioExt(ext)
                            val saved = PublicExporter.saveAudioToMusic(applicationContext, finalSrc, dispName, mime, musicSubfolder)
                            savedCount++
                            savedFolderLabel = saved.displayPath.substringBeforeLast('/')
                        }
                        return finalSrc
                    }

                    val vocRaw = res.vocalsFile?.let { persistAndAutoSave(it, "Vocals", "vocals_src") }
                    val instRaw = res.instrumentalFile?.let { persistAndAutoSave(it, "Music", "instrumental_src") }
                    val extraRawMap = linkedMapOf<String, String>()
                    for ((k, f) in res.extraStemFiles) {
                        val savedF = persistAndAutoSave(f, k.replaceFirstChar(Char::uppercase), "${k}_src")
                        extraRawMap[k] = savedF.absolutePath
                    }

                    // Single-song mode decodes WAV right away for instant Studio playback;
                    // Batch mode skips heavy 90MB WAV decoding so 20 songs stay ~100MB instead of ~1.8GB!
                    val vocWav = File(workDir, "vocals.wav")
                    val instWav = File(workDir, "instrumental.wav")
                    val extraWavs = linkedMapOf<String, String>()
                    if (!isBatch) {
                        report(CloudProgressUpdate(0.93f, 3, if (isEn) "Preparing stems for playback…" else "تجهيز المسارات للتشغيل…"))
                        coroutineScope {
                            val vDef = vocRaw?.let { raw ->
                                async(Dispatchers.IO) {
                                    AudioDecodeHelper.ensureWavStem(applicationContext, raw, vocWav, workDir, "voc_b.f32")
                                }
                            }
                            val iDef = instRaw?.let { raw ->
                                async(Dispatchers.IO) {
                                    AudioDecodeHelper.ensureWavStem(applicationContext, raw, instWav, workDir, "inst_b.f32")
                                }
                            }
                            val eDefs = extraRawMap.map { (k, p) ->
                                async(Dispatchers.IO) {
                                    val tWav = File(workDir, "$k.wav")
                                    AudioDecodeHelper.ensureWavStem(applicationContext, File(p), tWav, workDir, "${k}_b.f32")
                                    k to tWav.absolutePath
                                }
                            }
                            vDef?.await()
                            iDef?.await()
                            for (ed in eDefs) {
                                val (k, wp) = ed.await()
                                extraWavs[k] = wp
                            }
                        }
                    }

                    val finalKeepMode = when {
                        vocRaw != null && instRaw != null -> CloudKeepMode.BOTH.id
                        vocRaw != null -> CloudKeepMode.VOCALS.id
                        instRaw != null -> CloudKeepMode.INSTRUMENTAL.id
                        else -> cfg.selectedKeepModeId
                    }

                    // Ensure primary/secondary paths are non-empty for StudioProject schema compatibility
                    val resolvedVocWavPath = when {
                        vocWav.exists() -> vocWav.absolutePath
                        instWav.exists() -> instWav.absolutePath
                        else -> vocWav.absolutePath
                    }
                    val resolvedInstWavPath = when {
                        instWav.exists() -> instWav.absolutePath
                        vocWav.exists() -> vocWav.absolutePath
                        else -> instWav.absolutePath
                    }

                    val detectedSegments = if (!isBatch && cfg.selectedPresetId == CloudPreset.PODCAST.id && vocWav.exists() && instWav.exists()) {
                        withContext(Dispatchers.IO) {
                            runCatching {
                                GapRemoverEngine.analyzeDualStemsWav(
                                    vocWav, instWav, GapDetectorConfig(mode = GapDetectionMode.SPEECH_VIDEO, minGapMs = 800L)
                                )
                            }.getOrDefault(emptyList())
                        }
                    } else emptyList()

                    val project = StudioProject(
                        id = projId,
                        title = item.displayName,
                        sourceUri = item.uriString,
                        hasVideoTrack = item.hasVideoTrack && !isTrimmed,
                        wasTrimmedVideo = item.hasVideoTrack && isTrimmed,
                        modelId = cfg.selectedModelId,
                        presetId = cfg.selectedPresetId,
                        vocalsWavPath = resolvedVocWavPath,
                        instrumentalWavPath = resolvedInstWavPath,
                        originalWavPath = origWav.takeIf { it.exists() }?.absolutePath,
                        segments = detectedSegments,
                        extraStems = extraWavs,
                        mp3VocalsPath = vocRaw?.absolutePath,
                        mp3InstPath = instRaw?.absolutePath,
                        extraStemsMp3 = extraRawMap,
                        remoteJobId = res.jobId,
                        musicalKey = res.musicalKey,
                        bpm = res.bpm,
                        keepModeId = finalKeepMode,
                        savedDisplayPath = savedFolderLabel
                    )
                    withContext(Dispatchers.IO) { projectStore.save(project) }
                    lastProjectOpened = project.id
                    totalSavedFiles += savedCount

                    val decodeMs = (System.currentTimeMillis() - tDec).coerceAtLeast(0L)
                    val totalMs = (System.currentTimeMillis() - itemStartMs).coerceAtLeast(1L)
                    val gpuSec = res.serverGpuSeconds?.toInt() ?: (res.gpuWaitMs / 1000L).toInt()
                    val summary = buildString {
                        append(if (isEn) "Done in ${totalMs / 1000}s" else "تم في ${totalMs / 1000}ث")
                        if (uploadMs > 0L) append(if (isEn) " • up ${uploadMs / 1000}s" else " • رفع ${uploadMs / 1000}ث")
                        append(if (isEn) " • GPU ${gpuSec}s" else " • GPU ${gpuSec}ث")
                        append(if (isEn) " • dl ${res.downloadMs / 1000}s" else " • تحميل ${res.downloadMs / 1000}ث")
                        append(if (isEn) " • dec ${decodeMs / 1000}s" else " • فك ${decodeMs / 1000}ث")
                        if (savedFolderLabel != null) append(" • $savedFolderLabel")
                    }
                    lastSingleSummary = summary

                    BatchQueueStore.update(applicationContext) { snap ->
                        val list = snap.items.toMutableList()
                        if (idx in list.indices) {
                            list[idx] = list[idx].copy(
                                status = QueueItemStatus.DONE,
                                progress = 1f,
                                statusText = if (savedCount > 0) { if (isEn) "Saved ($savedCount)" else "محفوظة ($savedCount)" } else { if (isEn) "Done" else "تمت" },
                                projectId = projId,
                                savedFilesCount = savedCount
                            )
                        }
                        snap.copy(items = list, summaryText = summary)
                    }
                } catch (ce: CancellationException) {
                    throw ce
                } catch (t: Throwable) {
                    lastRemoteJobId = null
                    BatchQueueStore.update(applicationContext) { snap ->
                        val list = snap.items.toMutableList()
                        if (idx in list.indices) {
                            list[idx] = list[idx].copy(
                                status = QueueItemStatus.FAILED,
                                error = t.localizedMessage ?: t.javaClass.simpleName,
                                statusText = if (isEn) "Failed: ${t.localizedMessage ?: "Error"}" else "فشلت: ${t.localizedMessage ?: "خطأ"}"
                            )
                        }
                        snap.copy(items = list)
                    }
                    if (!isBatch) {
                        val errMsg = if (isEn) "Separation failed: ${t.localizedMessage ?: t.javaClass.simpleName}" else "فشل الفصل: ${t.localizedMessage ?: t.javaClass.simpleName}"
                        BatchQueueStore.update(applicationContext) {
                            it.copy(isActive = false, finishedAtMs = System.currentTimeMillis(), summaryText = errMsg)
                        }
                        postDoneNotification(null, item.displayName, errMsg, isBatch = false)
                        return Result.failure()
                    }
                }
            }

            val doneSnap = BatchQueueStore.update(applicationContext) { snap ->
                val doneC = snap.items.count { it.status == QueueItemStatus.DONE }
                val finalMsg = if (isBatch) {
                    val savedTxt = if (snap.autoSaveToDevice && totalSavedFiles > 0) { if (isEn) " • Saved $totalSavedFiles files to Music/${snap.folderName}" else " • تم حفظ $totalSavedFiles ملف في Music/${snap.folderName}" } else ""
                    if (isEn) "Batch complete: $doneC/${snap.items.size}$savedTxt" else "اكتملت الدفعة: $doneC/${snap.items.size}$savedTxt"
                } else {
                    lastSingleSummary ?: if (isEn) "Separation complete" else "اكتمل الفصل"
                }
                snap.copy(isActive = false, finishedAtMs = System.currentTimeMillis(), summaryText = finalMsg)
            }
            val finalTitle = if (isBatch) {
                if (isEn) "Batch complete (${doneSnap?.doneCount ?: 0}/$total)" else "اكتملت الدفعة (${doneSnap?.doneCount ?: 0}/$total)"
            } else {
                if (isEn) "Separated \"${snapshot0.items.first().displayName}\"" else "تم فصل «${snapshot0.items.first().displayName}»"
            }
            val finalBody = doneSnap?.summaryText ?: if (isEn) "Tap to open Naqi Studio" else "اضغط لفتح نقي ستوديو"
            postDoneNotification(if (isBatch) null else lastProjectOpened, finalTitle, finalBody, isBatch = isBatch)
            Result.success()
        } catch (_: CancellationException) {
            lastRemoteJobId?.let { jid ->
                runCatching { CloudSeparatorClient.cancelJob(cfg.serverUrl, cfg.apiToken, jid) }
            }
            BatchQueueStore.update(applicationContext) {
                it.copy(isActive = false, finishedAtMs = System.currentTimeMillis(), summaryText = if (isEn) "Job cancelled" else "تم إلغاء المهمة")
            }
            Result.success()
        }
    }

    private suspend fun prepareUploadFile(
        item: PersistedQueueItem,
        workDir: File,
        origWav: File,
        wantsLossless: Boolean,
        keepOrigWav: Boolean,
        onProgress: (CloudProgressUpdate) -> Unit
    ): Triple<File, String, File?> {
        val uri = Uri.parse(item.uriString)
        val isTrimmed = item.trimEndMs != null || item.trimStartMs > 0L
        val ext = item.displayName.substringAfterLast('.', "").lowercase()
            .takeIf { it.isNotEmpty() && it.length <= 5 } ?: "mp3"
        val alreadyCompact = ext in setOf("mp3", "m4a", "aac", "ogg", "opus")
        val stem = safeStem(item.displayName)

        if (!item.hasVideoTrack && !isTrimmed && (alreadyCompact || wantsLossless)) {
            onProgress(CloudProgressUpdate(0.02f, 0, if (isEn) "Preparing file for fast upload…" else "تجهيز الملف للرفع السريع…"))
            val copied = File(workDir, "source_upload.$ext")
            withContext(Dispatchers.IO) {
                applicationContext.contentResolver.openInputStream(uri)?.use { src ->
                    copied.outputStream().use { dst -> src.copyTo(dst, 256 * 1024) }
                } ?: error(if (isEn) "Could not read file." else "تعذّر قراءة الملف.")
            }
            val copiedMb = copied.length() / 1048576.0
            // Upload MP3/M4A/AAC/OGG/OPUS directly unless truly huge (>25 MB): re-encoding a normal 8-15 MB song on phone CPU is far slower than uploading it!
            val compressLossy = !wantsLossless && alreadyCompact && copiedMb > 25.0 && ext != "opus" && ext != "ogg"
            val compressLossless = !wantsLossless && !alreadyCompact && copiedMb > 30.0
            if (compressLossy || compressLossless) {
                val targetBr = if (compressLossy) 160_000 else 192_000
                val tmpWav = File(workDir, "_up_tmp.wav")
                val outM4a = File(workDir, "_upload_fast.m4a")
                onProgress(CloudProgressUpdate(0.03f, 0, if (isEn) "Compressing (${"%.0f".format(copiedMb)} MB)…" else "ضغط سريع (${"%.0f".format(copiedMb)} MB)…"))
                val fastM4a = runCatching {
                    withTimeoutOrNull(25_000L) {
                        MediaDecoder.decodeToPcm16WavDirect(applicationContext, Uri.fromFile(copied), tmpWav) { p ->
                            onProgress(CloudProgressUpdate(0.03f + p * 0.01f, 0, if (isEn) "Preparing (${(p * 100).toInt()}%)…" else "تجهيز (${(p * 100).toInt()}%)…"))
                        }
                        AacM4aExporter.exportFromWav(tmpWav, outM4a, bitrateBps = targetBr) { p ->
                            onProgress(CloudProgressUpdate(0.04f + p * 0.01f, 0, if (isEn) "Compressing (${(p * 100).toInt()}%)…" else "ضغط (${(p * 100).toInt()}%)…"))
                        }
                        outM4a
                    }
                }.getOrNull()
                tmpWav.delete()
                if (fastM4a != null && fastM4a.exists() && fastM4a.length() < (copied.length() * 0.80).toLong()) {
                    copied.delete()
                    return Triple(fastM4a, "$stem.m4a", fastM4a)
                }
                outM4a.delete()
            }
            return Triple(copied, "$stem.$ext", copied)
        }

        val targetWav = if (keepOrigWav) origWav else File(workDir, "_up_decoded.wav")
        val decoded = MediaDecoder.decodeToPcm16WavDirect(
            context = applicationContext,
            uri = uri,
            outputWavFile = targetWav,
            trimStartMs = item.trimStartMs,
            trimEndMs = item.trimEndMs
        ) { p ->
            onProgress(CloudProgressUpdate(0.01f + p * 0.02f, 0, if (isEn) "Preparing audio: ${(p * 100).toInt()}%" else "تجهيز الصوت: ${(p * 100).toInt()}%"))
        }
        if (!wantsLossless && decoded.totalFrames > 0L && targetWav.length() > 25L * 1048576L) {
            onProgress(CloudProgressUpdate(0.035f, 0, if (isEn) "Compressing for fast upload…" else "ضغط سريع للرفع…"))
            val outM4a = File(workDir, "_upload_fast.m4a")
            val ok = runCatching {
                withTimeoutOrNull(25_000L) {
                    AacM4aExporter.exportFromWav(targetWav, outM4a, bitrateBps = 192_000) { p ->
                        onProgress(CloudProgressUpdate(0.035f + p * 0.015f, 0, if (isEn) "Compressing (${(p * 100).toInt()}%)…" else "ضغط (${(p * 100).toInt()}%)…"))
                    }
                } != null
            }.getOrDefault(false)
            if (ok && outM4a.exists() && outM4a.length() < targetWav.length()) {
                if (!keepOrigWav) targetWav.delete()
                return Triple(outM4a, "$stem.m4a", outM4a)
            }
            outM4a.delete()
        }
        return Triple(targetWav, "$stem.wav", if (keepOrigWav) null else targetWav)
    }

    private fun safeStem(name: String): String =
        name.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9\\u0600-\\u06FF._-]+"), "_").trim('_').ifEmpty { "track" }

    private fun ensureChannels() {
        val manager = applicationContext.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(NotificationChannel(CHANNEL_PROGRESS, if (isEn) "Background Separation Progress" else "تقدّم الفصل في الخلفية", NotificationManager.IMPORTANCE_LOW))
        manager.createNotificationChannel(NotificationChannel(CHANNEL_DONE, if (isEn) "Separation Complete" else "اكتمال الفصل", NotificationManager.IMPORTANCE_DEFAULT))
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
        val notif = NotificationCompat.Builder(applicationContext, CHANNEL_PROGRESS)
            .setSmallIcon(R.drawable.ic_stat_naqi)
            .setContentTitle(title)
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

    private fun postDoneNotification(projectId: String?, title: String, body: String, isBatch: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        ensureChannels()
        val openIntent = Intent(applicationContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
            if (projectId != null) putExtra(JobWatchWorker.EXTRA_OPEN_PROJECT_ID, projectId)
            if (isBatch) putExtra(EXTRA_OPEN_LIBRARY, true)
        }
        val pending = PendingIntent.getActivity(
            applicationContext,
            (projectId ?: "batch").hashCode(),
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notif = NotificationCompat.Builder(applicationContext, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_naqi)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        NotificationManagerCompat.from(applicationContext).notify((projectId ?: "batch_done").hashCode(), notif)
    }

    companion object {
        const val UNIQUE_WORK_NAME = "naqi_batch_queue_worker"
        const val EXTRA_OPEN_LIBRARY = "extra_open_library"
        private const val CHANNEL_PROGRESS = "naqi_bg_progress"
        private const val CHANNEL_DONE = "naqi_bg_done"
        private const val PROGRESS_NOTIF_ID = 4201

        fun enqueue(context: Context) {
            val req = OneTimeWorkRequestBuilder<BatchQueueWorker>()
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(UNIQUE_WORK_NAME, ExistingWorkPolicy.REPLACE, req)
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}
