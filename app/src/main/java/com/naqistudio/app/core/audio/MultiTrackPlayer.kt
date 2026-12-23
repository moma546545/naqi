package com.naqistudio.app.core.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

data class MixerState(
    val vocalsGain: Float = 1.0f,
    val instrumentalGain: Float = 1.0f,
    val vocalsMuted: Boolean = false,
    val instrumentalMuted: Boolean = false,
    val vocalsSolo: Boolean = false,
    val instrumentalSolo: Boolean = false,
    /** Instant A/B Comparison toggle: true plays original mix, false plays separated stems. */
    val abCompareOriginal: Boolean = false,
    val tempo: Float = 1.0f,
    val pitch: Float = 1.0f
) {
    fun effectiveVocalsGain(): Float {
        if (abCompareOriginal) return 0f
        if (instrumentalSolo && !vocalsSolo) return 0f
        return if (vocalsMuted) 0f else vocalsGain
    }

    fun effectiveInstrumentalGain(): Float {
        if (abCompareOriginal) return 0f
        if (vocalsSolo && !instrumentalSolo) return 0f
        return if (instrumentalMuted) 0f else instrumentalGain
    }
}

/**
 * Synchronized streaming multi-track `AudioTrack` player supporting:
 * - Instant `A/B Comparison` (Original vs Separated at the exact same frame).
 * - Per-stem volume, Mute, and Solo in real time.
 * - Range preview (for Smart Gap Remover `Preview Selected Gaps`).
 */
class MultiTrackPlayer(
    private val originalWav: File?,
    private val vocalsWav: File,
    private val instrumentalWav: File
) : Closeable {

    private val header = AudioGainUtils.readWavHeader(vocalsWav)
    private val sampleRate = header.sampleRateHz
    private val channels = header.channels
    private val totalFrames = header.totalFrames

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null
    private val isPlaying = AtomicBoolean(false)
    private val currentFrame = AtomicLong(0L)
    private val mixerState = AtomicReference(MixerState())
    private var audioTrack: AudioTrack? = null

    val durationMs: Long get() = header.durationMs

    fun updateMixer(state: MixerState) {
        mixerState.set(state)
        audioTrack?.let { track ->
            runCatching {
                track.playbackParams = PlaybackParams()
                    .setSpeed(state.tempo.coerceIn(0.5f, 2.0f))
                    .setPitch(state.pitch.coerceIn(0.5f, 2.0f))
            }
        }
    }

    fun getPositionMs(): Long = (currentFrame.get() * 1000L) / sampleRate

    fun isCurrentlyPlaying(): Boolean = isPlaying.get()

    fun seekToMs(ms: Long) {
        val target = ((ms * sampleRate) / 1000L).coerceIn(0L, totalFrames)
        currentFrame.set(target)
    }

    fun play(
        startMs: Long = getPositionMs(),
        endMs: Long? = null,
        onPositionMs: (Long) -> Unit = {},
        onFinished: () -> Unit = {}
    ) {
        val clampedEnd = endMs?.coerceIn(startMs, durationMs) ?: durationMs
        playSequence(
            ranges = listOf(startMs.coerceIn(0L, durationMs) to clampedEnd),
            onPositionMs = onPositionMs,
            onFinished = onFinished
        )
    }

    /**
     * Plays a list of `[startMs, endMs]` ranges back-to-back seamlessly.
     * Powers `Preview Selected Gaps` inside Smart Gap Remover.
     */
    fun playSequence(
        ranges: List<Pair<Long, Long>>,
        onPositionMs: (Long) -> Unit = {},
        onRangeChanged: (index: Int, startMs: Long, endMs: Long) -> Unit = { _, _, _ -> },
        onFinished: () -> Unit = {}
    ) {
        stop()
        if (ranges.isEmpty()) {
            onFinished()
            return
        }

        val channelMask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBufBytes = AudioTrack.getMinBufferSize(sampleRate, channelMask, AudioFormat.ENCODING_PCM_16BIT)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(channelMask)
                    .build()
            )
            .setBufferSizeInBytes(maxOf(minBufBytes, 16 * 1024))
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        audioTrack = track
        runCatching {
            val st = mixerState.get()
            if (st.tempo != 1.0f || st.pitch != 1.0f) {
                track.playbackParams = PlaybackParams()
                    .setSpeed(st.tempo.coerceIn(0.5f, 2.0f))
                    .setPitch(st.pitch.coerceIn(0.5f, 2.0f))
            }
        }
        track.play()
        isPlaying.set(true)

        playJob = scope.launch {
            val blockFrames = 2048
            val bytesPerBlock = blockFrames * channels * 2
            val vocBytes = ByteArray(bytesPerBlock)
            val instBytes = ByteArray(bytesPerBlock)
            val origBytes = ByteArray(bytesPerBlock)
            val outBytes = ByteArray(bytesPerBlock)

            val vocHdr = AudioGainUtils.readWavHeader(vocalsWav)
            val instHdr = AudioGainUtils.readWavHeader(instrumentalWav)
            val origHdr = originalWav?.takeIf { it.exists() }?.let { AudioGainUtils.readWavHeader(it) }

            RandomAccessFile(vocalsWav, "r").use { vocRaf ->
                RandomAccessFile(instrumentalWav, "r").use { instRaf ->
                    val origRaf = if (origHdr != null && originalWav != null) RandomAccessFile(originalWav, "r") else null
                    try {
                        for ((rangeIdx, range) in ranges.withIndex()) {
                            if (!isActive || !isPlaying.get()) break
                            val rStartMs = range.first.coerceIn(0L, durationMs)
                            val rEndMs = range.second.coerceIn(rStartMs, durationMs)
                            val startFrame = (rStartMs * sampleRate) / 1000L
                            val endFrame = (rEndMs * sampleRate) / 1000L
                            currentFrame.set(startFrame)
                            onRangeChanged(rangeIdx, rStartMs, rEndMs)

                            while (isActive && isPlaying.get()) {
                                val pos = currentFrame.get()
                                if (pos >= endFrame) break
                                val count = minOf(blockFrames.toLong(), endFrame - pos).toInt()
                                val byteLen = count * channels * 2
                                val state = mixerState.get()

                                val vocOffset = vocHdr.dataOffset + pos * vocHdr.bytesPerFrame
                                val instOffset = instHdr.dataOffset + pos * instHdr.bytesPerFrame

                                vocRaf.seek(vocOffset)
                                val vr = vocRaf.read(vocBytes, 0, byteLen).coerceAtLeast(0)
                                instRaf.seek(instOffset)
                                val ir = instRaf.read(instBytes, 0, byteLen).coerceAtLeast(0)

                                val useOrig = state.abCompareOriginal &&
                                    origRaf != null &&
                                    origHdr != null &&
                                    origHdr.sampleRateHz == sampleRate
                                if (useOrig && origRaf != null && origHdr != null) {
                                    origRaf.seek(origHdr.dataOffset + pos * origHdr.bytesPerFrame)
                                    val orRead = origRaf.read(origBytes, 0, byteLen).coerceAtLeast(0)
                                    track.write(origBytes, 0, orRead)
                                } else {
                                    val vGain = state.effectiveVocalsGain()
                                    val iGain = state.effectiveInstrumentalGain()
                                    val sampleCount = minOf(vr, ir) / 2
                                    val vBuf = ByteBuffer.wrap(vocBytes, 0, sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN)
                                    val iBuf = ByteBuffer.wrap(instBytes, 0, sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN)
                                    val oBuf = ByteBuffer.wrap(outBytes, 0, sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN)
                                    repeat(sampleCount) {
                                        val mixed = (vBuf.short * vGain + iBuf.short * iGain)
                                            .toInt()
                                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                        oBuf.putShort(mixed.toShort())
                                    }
                                    track.write(outBytes, 0, sampleCount * 2)
                                }

                                val nextPos = pos + count
                                currentFrame.set(nextPos)
                                onPositionMs((nextPos * 1000L) / sampleRate)
                            }
                        }
                    } finally {
                        origRaf?.close()
                        isPlaying.set(false)
                        runCatching { track.stop() }
                        runCatching { track.release() }
                        onFinished()
                    }
                }
            }
        }
    }

    fun stop() {
        isPlaying.set(false)
        playJob?.cancel()
        playJob = null
        audioTrack?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
        audioTrack = null
    }

    override fun close() {
        stop()
        scope.cancel()
    }
}
