package com.naqistudio.app.core.video

import android.content.Context
import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.common.audio.SpeedChangingAudioProcessor
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.UnstableApi
import androidx.media3.effect.SpeedChangeEffect
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import android.os.Handler
import android.os.Looper
import com.naqistudio.app.ml.vad.KeepSegment
import com.naqistudio.app.ml.vad.SegmentAction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Hardware-accelerated Media3 Transformer pipeline for:
 * 1) Frame-synced MP4 cutting and `SPEED_UP` concatenation (video + audio together).
 * 2) Studio-quality Pitch/Tempo audio export via `SonicAudioProcessor`.
 */
@OptIn(UnstableApi::class)
object VideoSegmentCutter {

    suspend fun exportCutAndSpedVideo(
        context: Context,
        fullLengthMp4: File,
        segments: List<KeepSegment>,
        speedUpFactor: Float,
        outputMp4: File,
        pitch: Float = 1.0f,
        tempo: Float = 1.0f,
        onProgress: (Int) -> Unit = {}
    ): File = withContext(Dispatchers.Main) {
        val activeSegments = segments.filter { it.action != SegmentAction.CUT && it.durationMs > 20L }
        require(activeSegments.isNotEmpty()) { "كل المقاطع محذوفة — أبقِ مقطعاً واحداً على الأقل." }
        outputMp4.parentFile?.mkdirs()

        val uri = Uri.fromFile(fullLengthMp4)
        val editedItems = activeSegments.map { seg ->
            val clipping = MediaItem.ClippingConfiguration.Builder()
                .setStartPositionMs(seg.startMs)
                .setEndPositionMs(seg.endMs)
                .build()
            val mediaItem = MediaItem.Builder()
                .setUri(uri)
                .setClippingConfiguration(clipping)
                .build()

            val effectiveSpeed = if (seg.action == SegmentAction.SPEED_UP) {
                (speedUpFactor.coerceAtLeast(1.1f) * tempo).coerceIn(0.5f, 4.0f)
            } else {
                tempo.coerceIn(0.5f, 2.0f)
            }

            val builder = EditedMediaItem.Builder(mediaItem)
            if (effectiveSpeed != 1.0f || pitch != 1.0f) {
                val speedProvider = constantSpeedProvider(effectiveSpeed)
                val audioProcessors: List<AudioProcessor> = buildList {
                    if (seg.action == SegmentAction.SPEED_UP) {
                        add(SpeedChangingAudioProcessor(speedProvider))
                        if (pitch != 1.0f) {
                            add(SonicAudioProcessor().apply { setPitch(pitch.coerceIn(0.5f, 2.0f)) })
                        }
                    } else if (tempo != 1.0f || pitch != 1.0f) {
                        add(SonicAudioProcessor().apply {
                            setSpeed(tempo.coerceIn(0.5f, 2.0f))
                            setPitch(pitch.coerceIn(0.5f, 2.0f))
                        })
                    }
                }
                val videoEffects: List<Effect> = if (effectiveSpeed != 1.0f) {
                    listOf(SpeedChangeEffect(speedProvider))
                } else {
                    emptyList()
                }
                builder.setEffects(Effects(audioProcessors, videoEffects))
            }
            builder.build()
        }

        val sequence = EditedMediaItemSequence(editedItems)
        val composition = Composition.Builder(listOf(sequence)).build()

        runTransformer(context, composition, outputMp4, onProgress)
    }

    /**
     * Exports an audio file with true Pitch & Tempo adjustment via `SonicAudioProcessor`.
     */
    suspend fun exportPitchTempoM4a(
        context: Context,
        inputAudioFile: File,
        outputM4aFile: File,
        tempo: Float,
        pitch: Float
    ): File = withContext(Dispatchers.Main) {
        outputM4aFile.parentFile?.mkdirs()
        val sonic = SonicAudioProcessor().apply {
            setSpeed(tempo.coerceIn(0.5f, 2.0f))
            setPitch(pitch.coerceIn(0.5f, 2.0f))
        }
        val edited = EditedMediaItem.Builder(MediaItem.fromUri(Uri.fromFile(inputAudioFile)))
            .setRemoveVideo(true)
            .setEffects(Effects(listOf(sonic), emptyList()))
            .build()
        val composition = Composition.Builder(listOf(EditedMediaItemSequence(listOf(edited)))).build()
        runTransformer(context, composition, outputM4aFile)
    }

    private suspend fun runTransformer(
        context: Context,
        composition: Composition,
        outputFile: File,
        onProgress: (Int) -> Unit = {}
    ): File = suspendCancellableCoroutine { cont ->
        if (outputFile.exists()) outputFile.delete()
        val handler = Handler(Looper.getMainLooper())
        val holder = ProgressHolder()
        var finished = false
        val transformer = Transformer.Builder(context)
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) {
                    finished = true
                    handler.removeCallbacksAndMessages(null)
                    onProgress(100)
                    if (cont.isActive) cont.resume(outputFile)
                }

                override fun onError(
                    composition: Composition,
                    exportResult: ExportResult,
                    exportException: ExportException
                ) {
                    finished = true
                    handler.removeCallbacksAndMessages(null)
                    if (cont.isActive) cont.resumeWithException(exportException)
                }
            })
            .build()

        val pollRunnable = object : Runnable {
            override fun run() {
                if (finished || !cont.isActive) return
                val state = transformer.getProgress(holder)
                if (state == Transformer.PROGRESS_STATE_AVAILABLE) {
                    onProgress(holder.progress.coerceIn(0, 100))
                }
                handler.postDelayed(this, 250L)
            }
        }

        cont.invokeOnCancellation {
            finished = true
            handler.removeCallbacksAndMessages(null)
            runCatching { transformer.cancel() }
        }
        transformer.start(composition, outputFile.absolutePath)
        handler.postDelayed(pollRunnable, 250L)
    }

    private fun constantSpeedProvider(factor: Float): SpeedProvider = object : SpeedProvider {
        override fun getSpeed(timeUs: Long): Float = factor
        override fun getNextSpeedChangeTimeUs(timeUs: Long): Long = C.TIME_UNSET
    }
}
