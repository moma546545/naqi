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
 * Hardened synchronized multi-track `AudioTrack` player:
 * - **Session-ID guard** eliminates the `stop()` -> `finally -> onFinished()` race condition.
 * - **Instant `flush()`** on live seeking (eliminates 150–250ms ring-buffer lag).
 * - **12ms boundary micro-fade** across `playSequence` ranges (`Skip Gaps Live` has zero clicks!).
 * - **Hot-attachable `original.wav`** for zero-delay Studio opening with background A/B prep.
 */
class MultiTrackPlayer(
    initialOriginalWav: File?,
    private val vocalsWav: File,
    private val instrumentalWav: File
) : Closeable {

    private val origWavRef = AtomicReference<File?>(initialOriginalWav)
    private val header = AudioGainUtils.readWavHeader(vocalsWav)
    private val sampleRate = header.sampleRateHz
    private val channels = header.channels
    private val totalFrames = header.totalFrames

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null
    private val sessionCounter = AtomicLong(0L)
    private val isPlaying = AtomicBoolean(false)
    private val currentFrame = AtomicLong(0L)
    private val seekFlushRequested = AtomicBoolean(false)
    private val mixerState = AtomicReference(MixerState())
    private val audioTrackRef = AtomicReference<AudioTrack?>(null)

    val durationMs: Long get() = header.durationMs

    fun setOriginalWav(file: File?) {
        origWavRef.set(file)
    }

    fun updateMixer(state: MixerState) {
        mixerState.set(state)
        audioTrackRef.get()?.let { track ->
            if (isPlaying.get()) {
                runCatching {
                    track.playbackParams = PlaybackParams()
                        .setSpeed(state.tempo.coerceIn(0.5f, 2.0f))
                        .setPitch(state.pitch.coerceIn(0.5f, 2.0f))
                }
            }
        }
    }

    fun getPositionMs(): Long = (currentFrame.get() * 1000L) / sampleRate

    fun isCurrentlyPlaying(): Boolean = isPlaying.get()

    fun seekToMs(ms: Long) {
        val target = ((ms * sampleRate) / 1000L).coerceIn(0L, totalFrames)
        currentFrame.set(target)
        seekFlushRequested.set(true)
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

    fun playSequence(
        ranges: List<Pair<Long, Long>>,
        onPositionMs: (Long) -> Unit = {},
        onRangeChanged: (index: Int, startMs: Long, endMs: Long) -> Unit = { _, _, _ -> },
        onOriginalMismatch: () -> Unit = {},
        onFinished: () -> Unit = {}
    ) {
        stop()
        if (ranges.isEmpty()) {
            onFinished()
            return
        }

        val mySession = sessionCounter.incrementAndGet()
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

        audioTrackRef.set(track)
        track.play()
        runCatching {
            val st = mixerState.get()
            if (st.tempo != 1.0f || st.pitch != 1.0f) {
                track.playbackParams = PlaybackParams()
                    .setSpeed(st.tempo.coerceIn(0.5f, 2.0f))
                    .setPitch(st.pitch.coerceIn(0.5f, 2.0f))
            }
        }
        isPlaying.set(true)

        val microFadeFrames = (sampleRate * 0.012f).toInt().coerceAtLeast(16) // 12ms anti-click

        playJob = scope.launch {
            val blockFrames = 2048
            val bytesPerBlock = blockFrames * channels * 2
            val vocBytes = ByteArray(bytesPerBlock)
            val instBytes = ByteArray(bytesPerBlock)
            val origBytes = ByteArray(bytesPerBlock)
            val outBytes = ByteArray(bytesPerBlock)

            val vocHdr = AudioGainUtils.readWavHeader(vocalsWav)
            val instHdr = AudioGainUtils.readWavHeader(instrumentalWav)
            var currentOrigFile: File? = origWavRef.get()?.takeIf { it.exists() }
            var origHdr = currentOrigFile?.let { runCatching { AudioGainUtils.readWavHeader(it) }.getOrNull() }
            var notifiedMismatch = false

            RandomAccessFile(vocalsWav, "r").use { vocRaf ->
                RandomAccessFile(instrumentalWav, "r").use { instRaf ->
                    var origRaf: RandomAccessFile? = if (origHdr != null && currentOrigFile != null) RandomAccessFile(currentOrigFile, "r") else null
                    try {
                        for ((rangeIdx, range) in ranges.withIndex()) {
                            if (!isActive || sessionCounter.get() != mySession) break
                            val rStartMs = range.first.coerceIn(0L, durationMs)
                            val rEndMs = range.second.coerceIn(rStartMs, durationMs)
                            val startFrame = (rStartMs * sampleRate) / 1000L
                            val endFrame = (rEndMs * sampleRate) / 1000L
                            val useEdgeFade = ranges.size > 1
                            currentFrame.set(startFrame)
                            onRangeChanged(rangeIdx, rStartMs, rEndMs)

                            while (isActive && sessionCounter.get() == mySession) {
                                if (seekFlushRequested.getAndSet(false)) {
                                    runCatching {
                                        track.pause()
                                        track.flush()
                                        track.play()
                                    }
                                }
                                val pos = currentFrame.get()
                                if (pos >= endFrame) break
                                val count = minOf(blockFrames.toLong(), endFrame - pos).toInt()
                                val byteLen = count * channels * 2
                                val state = mixerState.get()

                                if (origRaf == null && state.abCompareOriginal) {
                                    val candidate = origWavRef.get()?.takeIf { it.exists() }
                                    if (candidate != null) {
                                        val hdr = runCatching { AudioGainUtils.readWavHeader(candidate) }.getOrNull()
                                        if (hdr != null) {
                                            currentOrigFile = candidate
                                            origHdr = hdr
                                            origRaf = runCatching { RandomAccessFile(candidate, "r") }.getOrNull()
                                        }
                                    }
                                }

                                val useOrig = state.abCompareOriginal && origRaf != null && origHdr != null && origHdr!!.sampleRateHz == sampleRate
                                if (state.abCompareOriginal && !useOrig && !notifiedMismatch && origHdr != null && origHdr!!.sampleRateHz != sampleRate) {
                                    notifiedMismatch = true
                                    onOriginalMismatch()
                                }

                                if (useOrig && origRaf != null && origHdr != null) {
                                    val offset = origHdr!!.dataOffset + pos * origHdr!!.bytesPerFrame
                                    if (offset < origRaf!!.length()) {
                                        origRaf!!.seek(offset)
                                        val orRead = origRaf!!.read(origBytes, 0, byteLen).coerceAtLeast(0)
                                        if (orRead > 0) track.write(origBytes, 0, orRead)
                                    }
                                } else {
                                    vocRaf.seek(vocHdr.dataOffset + pos * vocHdr.bytesPerFrame)
                                    val vr = vocRaf.read(vocBytes, 0, byteLen).coerceAtLeast(0)
                                    instRaf.seek(instHdr.dataOffset + pos * instHdr.bytesPerFrame)
                                    val ir = instRaf.read(instBytes, 0, byteLen).coerceAtLeast(0)
                                    val framesRead = minOf(vr, ir) / (channels * 2)
                                    if (framesRead <= 0) break

                                    val vGain = state.effectiveVocalsGain()
                                    val iGain = state.effectiveInstrumentalGain()
                                    val vBuf = ByteBuffer.wrap(vocBytes, 0, framesRead * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
                                    val iBuf = ByteBuffer.wrap(instBytes, 0, framesRead * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
                                    val oBuf = ByteBuffer.wrap(outBytes, 0, framesRead * channels * 2).order(ByteOrder.LITTLE_ENDIAN)

                                    for (f in 0 until framesRead) {
                                        var fade = 1.0f
                                        if (useEdgeFade) {
                                            val fromStart = (pos + f) - startFrame
                                            val fromEnd = endFrame - 1L - (pos + f)
                                            if (fromStart < microFadeFrames) fade = (fromStart.toFloat() / microFadeFrames).coerceIn(0f, 1f)
                                            else if (fromEnd < microFadeFrames) fade = (fromEnd.toFloat() / microFadeFrames).coerceIn(0f, 1f)
                                        }
                                        for (c in 0 until channels) {
                                            val mixed = ((vBuf.short * vGain + iBuf.short * iGain) * fade)
                                                .toInt()
                                                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                            oBuf.putShort(mixed.toShort())
                                        }
                                    }
                                    track.write(outBytes, 0, framesRead * channels * 2)
                                }

                                val nextPos = pos + count
                                currentFrame.set(nextPos)
                                onPositionMs((nextPos * 1000L) / sampleRate)
                            }
                        }
                    } finally {
                        origRaf?.close()
                        if (sessionCounter.get() == mySession) {
                            isPlaying.set(false)
                            audioTrackRef.compareAndSet(track, null)
                            runCatching { track.stop() }
                            runCatching { track.release() }
                            onFinished()
                        } else {
                            runCatching { track.stop() }
                            runCatching { track.release() }
                        }
                    }
                }
            }
        }
    }

    fun stop() {
        sessionCounter.incrementAndGet()
        isPlaying.set(false)
        playJob?.cancel()
        playJob = null
        audioTrackRef.getAndSet(null)?.let {
            runCatching { it.stop() }
            runCatching { it.release() }
        }
    }

    override fun close() {
        stop()
        scope.cancel()
    }
}
