package com.naqistudio.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.naqistudio.app.R
import com.naqistudio.app.core.audio.AudioGainUtils
import com.naqistudio.app.core.audio.MediaDecoder
import com.naqistudio.app.core.audio.Resampler
import com.naqistudio.app.core.audio.WavWriter
import com.naqistudio.app.core.util.CheckpointStore
import com.naqistudio.app.data.ProjectStore
import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.model.PinnedModelRegistry
import com.naqistudio.app.ml.ort.ChunkedMdxRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.cancellation.CancellationException

/**
 * Android 15/16 compliant `mediaProcessing` Foreground Service executing the full
 * Offline separation pipeline (`MediaDecoder` → resampled `original.wav` for exact
 * A/B Comparison → `ChunkedMdxRunner` with atomic checkpoints → `ProjectStore`).
 */
class ProcessingService : Service() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var activeJob: Job? = null
    private lateinit var checkpointStore: CheckpointStore
    private lateinit var projectStore: ProjectStore

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        checkpointStore = CheckpointStore(File(filesDir, "checkpoints"))
        projectStore = ProjectStore(File(filesDir, "projects"))
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_CANCEL) {
            ProcessingSession.requestCancel()
            updateNotification("جاري الإيقاف الآمن وحفظ التقدم…", 0, indeterminate = true)
            return START_NOT_STICKY
        }

        val request = ProcessingSession.pendingRequest
        if (request == null) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (activeJob?.isActive == true) {
            return START_NOT_STICKY
        }

        ProcessingSession.clearCancel()
        val initialNotif = buildNotification("جاري تجهيز محرك الفصل…", 0, indeterminate = true)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            startForeground(
                NOTIFICATION_ID,
                initialNotif,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING
            )
        } else {
            startForeground(NOTIFICATION_ID, initialNotif)
        }

        activeJob = scope.launch {
            executeJob(request, startId)
        }
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        // Triggered on Android 15/16 when mediaProcessing hits the 6h/24h budget.
        ProcessingSession.requestCancel()
        val msg = "تم حفظ التقدم مؤقتاً بسبب حد النظام — يمكنك الاستئناف لاحقاً."
        ProcessingSession.updateState(
            ProcessingSession.state.value.copy(isRunning = false, statusText = msg)
        )
        updateNotification(msg, 0, indeterminate = false)
        stopSelf(startId)
    }

    override fun onDestroy() {
        ProcessingSession.requestCancel()
        activeJob?.cancel()
        scope.cancel()
        super.onDestroy()
    }

    private suspend fun executeJob(request: SeparationJobRequest, startId: Int) {
        try {
            val spec = PinnedModelRegistry.catalog.firstOrNull { it.id == request.modelId }
                ?: error("مواصفات الموديل غير موجودة: ${request.modelId}")
            val modelFile = File(request.modelPath)
            require(modelFile.exists()) { "ملف الموديل غير موجود على الجهاز." }

            val workDir = File(filesDir, "jobs/${request.jobId}").apply { mkdirs() }
            val pcmFile = File(workDir, "input.f32")
            val origWav = File(workDir, "original.wav")
            val vocWav = File(workDir, "vocals.wav")
            val instWav = File(workDir, "instrumental.wav")

            ProcessingSession.updateState(
                SeparationUiState(isRunning = true, statusText = "جاري فك ترميز الصوت…")
            )

            val decoded = MediaDecoder.decodeToFloatPcmFile(
                context = applicationContext,
                uri = Uri.parse(request.sourceUri),
                outputPcmFile = pcmFile,
                trimStartMs = request.trimStartMs,
                trimEndMs = request.trimEndMs
            ) { p ->
                val pct = (p * 100).toInt()
                ProcessingSession.updateState(
                    SeparationUiState(
                        isRunning = true,
                        progress = p * 0.1f,
                        statusText = "فك الترميز: $pct%"
                    )
                )
                updateNotification("فك الترميز: $pct%", (p * 10).toInt(), indeterminate = false)
            }

            // Resample original.wav to match model sampleRate so A/B Comparison stays 100% in sync (e.g. 48kHz video).
            writeAlignedOriginalWav(
                pcmFile = decoded.pcmFile,
                outWav = origWav,
                sourceSampleRate = decoded.sampleRateHz,
                sourceChannels = decoded.channels,
                targetSampleRate = spec.sampleRate
            )

            val runner = ChunkedMdxRunner(checkpointStore)
            val result = runner.run(
                jobId = request.jobId,
                sourceUri = request.sourceUri,
                inputPcmFile = decoded.pcmFile,
                inputSampleRateHz = decoded.sampleRateHz,
                inputChannels = decoded.channels,
                inputTotalFrames = decoded.totalFrames,
                modelFile = modelFile,
                spec = spec,
                workDir = workDir,
                outVocalsWav = vocWav,
                outInstrumentalWav = instWav,
                preferredProvider = request.preferredProvider,
                overlapOverride = request.preset.overlapRatio,
                shouldStop = { ProcessingSession.cancelRequested.get() }
            ) { done, total, provider ->
                val frac = 0.1f + 0.9f * (done.toFloat() / maxOf(1, total))
                val text = "Chunk $done/$total (${provider.name})"
                ProcessingSession.updateState(
                    SeparationUiState(
                        isRunning = true,
                        progress = frac,
                        completedChunks = done,
                        totalChunks = total,
                        activeProvider = provider,
                        statusText = text
                    )
                )
                updateNotification(text, (frac * 100).toInt(), indeterminate = false)
            }

            val project = StudioProject(
                id = request.jobId,
                title = request.displayName,
                sourceUri = request.sourceUri,
                hasVideoTrack = request.hasVideoTrack && request.trimStartMs == 0L && request.trimEndMs == null,
                modelId = spec.id,
                vocalsWavPath = result.vocalsWav.absolutePath,
                instrumentalWavPath = result.instrumentalWav.absolutePath,
                originalWavPath = origWav.absolutePath
            )
            projectStore.save(project)

            val doneMsg = "اكتمل الفصل في ${"%.1f".format(result.elapsedMs / 1000f)} ثانية (${result.activeProvider.name})"
            ProcessingSession.updateState(
                SeparationUiState(
                    isRunning = false,
                    progress = 1f,
                    completedChunks = result.chunksCompleted,
                    totalChunks = result.totalChunks,
                    activeProvider = result.activeProvider,
                    statusText = doneMsg
                )
            )
            ProcessingSession.emitCompleted(project)
        } catch (ce: CancellationException) {
            ProcessingSession.updateState(
                ProcessingSession.state.value.copy(
                    isRunning = false,
                    statusText = "تم الإيقاف وحفظ التقدم — يمكنك الاستئناف لاحقاً."
                )
            )
        } catch (t: Throwable) {
            ProcessingSession.updateState(
                SeparationUiState(
                    isRunning = false,
                    statusText = "خطأ: ${t.localizedMessage ?: t.javaClass.simpleName}"
                )
            )
        } finally {
            ProcessingSession.pendingRequest = null
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf(startId)
        }
    }

    private fun writeAlignedOriginalWav(
        pcmFile: File,
        outWav: File,
        sourceSampleRate: Int,
        sourceChannels: Int,
        targetSampleRate: Int
    ) {
        val blockFrames = 16 * 1024
        val buf = ByteArray(blockFrames * sourceChannels * 4)
        WavWriter(outWav, targetSampleRate, channels = 2, WavWriter.Format.PCM_16).use { writer ->
            RandomAccessFile(pcmFile, "r").use { raf ->
                while (true) {
                    val read = raf.read(buf)
                    if (read <= 0) break
                    val floats = FloatArray(read / 4)
                    ByteBuffer.wrap(buf, 0, read).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
                    val frames = floats.size / sourceChannels
                    val stereo = if (sourceChannels == 2) {
                        floats
                    } else {
                        FloatArray(frames * 2).also { out ->
                            for (f in 0 until frames) {
                                if (sourceChannels == 1) {
                                    val s = floats[f]
                                    out[f * 2] = s
                                    out[f * 2 + 1] = s
                                } else {
                                    out[f * 2] = floats[f * sourceChannels]
                                    out[f * 2 + 1] = floats[f * sourceChannels + 1]
                                }
                            }
                        }
                    }
                    val aligned = if (sourceSampleRate == targetSampleRate) {
                        stereo
                    } else {
                        Resampler.resampleInterleaved(stereo, 2, sourceSampleRate, targetSampleRate)
                    }
                    val peak = AudioGainUtils.measurePeak(aligned)
                    if (peak > 0.99f) {
                        AudioGainUtils.applyGainInPlace(aligned, AudioGainUtils.computeHeadroomGain(peak))
                    }
                    writer.writeSamples(aligned)
                }
            }
        }
    }

    private fun ensureNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notification_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        manager.createNotificationChannel(channel)
    }

    private fun updateNotification(text: String, progress: Int, indeterminate: Boolean) {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        manager.notify(NOTIFICATION_ID, buildNotification(text, progress, indeterminate))
    }

    private fun buildNotification(text: String, progress: Int, indeterminate: Boolean): Notification {
        val cancelIntent = Intent(this, ProcessingService::class.java).apply { action = ACTION_CANCEL }
        val cancelPending = PendingIntent.getService(
            this,
            1,
            cancelIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setProgress(100, progress.coerceIn(0, 100), indeterminate)
            .setOngoing(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "إيقاف وحفظ", cancelPending)
            .build()
    }

    companion object {
        const val ACTION_START = "com.naqistudio.app.action.START_PROCESSING"
        const val ACTION_CANCEL = "com.naqistudio.app.action.CANCEL_PROCESSING"
        private const val CHANNEL_ID = "naqi_processing_channel"
        private const val NOTIFICATION_ID = 1001
    }
}
