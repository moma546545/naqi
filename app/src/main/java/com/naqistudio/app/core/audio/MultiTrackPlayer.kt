package com.naqistudio.app.core.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.PlaybackParams
import android.os.Build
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
import kotlin.math.sqrt

data class MixerState(
    val vocalsGain: Float = 1.0f,
    val instrumentalGain: Float = 1.0f,
    val vocalsMuted: Boolean = false,
    val instrumentalMuted: Boolean = false,
    val vocalsSolo: Boolean = false,
    val instrumentalSolo: Boolean = false,
    /** Dynamic extra-stem controls (`drums`, `bass`, `guitar`, `piano`, `other`). */
    val stemGains: Map<String, Float> = emptyMap(),
    val stemMuted: Set<String> = emptySet(),
    val stemSolo: Set<String> = emptySet(),
    /** Instant A/B Comparison toggle: true plays original mix, false plays separated stems. */
    val abCompareOriginal: Boolean = false,
    val tempo: Float = 1.0f,
    val pitch: Float = 1.0f
) {
    private val anySoloActive: Boolean
        get() = vocalsSolo || instrumentalSolo || stemSolo.isNotEmpty()

    fun effectiveVocalsGain(): Float {
        if (abCompareOriginal) return 0f
        if (anySoloActive && !vocalsSolo) return 0f
        return if (vocalsMuted) 0f else vocalsGain
    }

    fun effectiveInstrumentalGain(): Float {
        if (abCompareOriginal) return 0f
        if (anySoloActive && !instrumentalSolo) return 0f
        return if (instrumentalMuted) 0f else instrumentalGain
    }

    fun effectiveStemGain(stemKey: String): Float {
        if (abCompareOriginal) return 0f
        if (anySoloActive && stemKey !in stemSolo) return 0f
        if (stemKey in stemMuted) return 0f
        return stemGains[stemKey] ?: 1.0f
    }

    fun usesExtraStemMix(hasExtraStems: Boolean): Boolean {
        if (!hasExtraStems) return false
        return stemGains.isNotEmpty() || stemMuted.isNotEmpty() || stemSolo.isNotEmpty()
    }
}

/**
 * Hardened synchronized multi-track `AudioTrack` player (supports 2, 4, or 6 stems live!):
 * - Real-time per-stem RMS metering callback (powers real VU bars, not synthetic animations).
 * - Zero-allocation reused `ByteBuffer` mixing loop (no GC stutter on long songs).
 * - `12ms` boundary micro-fade across both separated stems AND `A/B` original path.
 * - `AudioFocus` (pauses on calls/media interruption) & `ACTION_AUDIO_BECOMING_NOISY` (pauses on headphone unplug).
 */
class MultiTrackPlayer(
    initialOriginalWav: File?,
    private val vocalsWav: File,
    private val instrumentalWav: File,
    private val extraStemWavs: Map<String, File> = emptyMap(),
    private val appContext: Context? = null,
    private val onAutoPaused: () -> Unit = {}
) : Closeable {

    private val origWavRef = AtomicReference<File?>(initialOriginalWav)
    private val origDirty = AtomicBoolean(false)
    private val header = AudioGainUtils.readWavHeader(vocalsWav)
    val sampleRateHz: Int = header.sampleRateHz
    private val channels = header.channels
    private val totalFrames = header.totalFrames

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var playJob: Job? = null
    private val sessionCounter = AtomicLong(0L)
    private val isPlaying = AtomicBoolean(false)
    private val currentFrame = AtomicLong(0L)
    private val seekTargetFrame = AtomicLong(-1L)
    private val mixerState = AtomicReference(MixerState())
    private val audioTrackRef = AtomicReference<AudioTrack?>(null)

    private val audioManager = appContext?.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private var focusRequest: AudioFocusRequest? = null
    private var noisyReceiverRegistered = false

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY && isPlaying.get()) {
                stop()
                onAutoPaused()
            }
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        if ((change == AudioManager.AUDIOFOCUS_LOSS || change == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) && isPlaying.get()) {
            stop()
            onAutoPaused()
        }
    }

    val durationMs: Long get() = header.durationMs

    fun setOriginalWav(file: File?) {
        origWavRef.set(file)
        origDirty.set(true)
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

    fun getPositionMs(): Long = (currentFrame.get() * 1000L) / sampleRateHz

    fun isCurrentlyPlaying(): Boolean = isPlaying.get()

    fun seekToMs(ms: Long) {
        val target = ((ms * sampleRateHz) / 1000L).coerceIn(0L, totalFrames)
        seekTargetFrame.set(target)
        currentFrame.set(target)
    }

    fun play(
        startMs: Long = getPositionMs(),
        endMs: Long? = null,
        loop: Boolean = false,
        onPositionMs: (Long) -> Unit = {},
        onStemLevels: (Map<String, Float>) -> Unit = {},
        onFinished: () -> Unit = {}
    ) {
        val clampedEnd = endMs?.coerceIn(startMs, durationMs) ?: durationMs
        playSequence(
            ranges = listOf(startMs.coerceIn(0L, durationMs) to clampedEnd),
            loop = loop,
            onPositionMs = onPositionMs,
            onStemLevels = onStemLevels,
            onFinished = onFinished
        )
    }

    fun playSequence(
        ranges: List<Pair<Long, Long>>,
        loop: Boolean = false,
        onPositionMs: (Long) -> Unit = {},
        onRangeChanged: (index: Int, startMs: Long, endMs: Long) -> Unit = { _, _, _ -> },
        onStemLevels: (Map<String, Float>) -> Unit = {},
        onOriginalMismatch: () -> Unit = {},
        onFinished: () -> Unit = {}
    ) {
        stop()
        if (ranges.isEmpty()) {
            onFinished()
            return
        }

        requestFocusAndNoisyReceiver()

        val mySession = sessionCounter.incrementAndGet()
        val channelMask = if (channels == 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBufBytes = AudioTrack.getMinBufferSize(sampleRateHz, channelMask, AudioFormat.ENCODING_PCM_16BIT)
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
                    .setSampleRate(sampleRateHz)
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

        val microFadeFrames = (sampleRateHz * 0.012f).toInt().coerceAtLeast(16) // 12ms anti-click

        playJob = scope.launch {
            val blockFrames = 2048
            val bytesPerBlock = blockFrames * channels * 2
            val vocBytes = ByteArray(bytesPerBlock)
            val instBytes = ByteArray(bytesPerBlock)
            val origBytes = ByteArray(bytesPerBlock)
            val outBytes = ByteArray(bytesPerBlock)
            val mixAccum = FloatArray(blockFrames * channels)

            val vBuf = ByteBuffer.wrap(vocBytes).order(ByteOrder.LITTLE_ENDIAN)
            val iBuf = ByteBuffer.wrap(instBytes).order(ByteOrder.LITTLE_ENDIAN)
            val origBuf = ByteBuffer.wrap(origBytes).order(ByteOrder.LITTLE_ENDIAN)
            val oBuf = ByteBuffer.wrap(outBytes).order(ByteOrder.LITTLE_ENDIAN)

            val vocHdr = AudioGainUtils.readWavHeader(vocalsWav)
            val instHdr = AudioGainUtils.readWavHeader(instrumentalWav)

            val extraList = extraStemWavs.filterValues { it.exists() }.entries.toList()
            val extraHdrs = extraList.map { AudioGainUtils.readWavHeader(it.value) }
            val extraRafs = extraList.map { RandomAccessFile(it.value, "r") }
            val extraBytes = extraList.map { ByteArray(bytesPerBlock) }
            val extraBufs = extraBytes.map { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN) }

            var currentOrigFile: File? = origWavRef.get()?.takeIf { it.exists() }
            var origHdr = currentOrigFile?.let { runCatching { AudioGainUtils.readWavHeader(it) }.getOrNull() }
            var notifiedMismatch = false
            var lastUiReportMs = 0L

            RandomAccessFile(vocalsWav, "r").use { vocRaf ->
                RandomAccessFile(instrumentalWav, "r").use { instRaf ->
                    var origRaf: RandomAccessFile? = if (origHdr != null && currentOrigFile != null) RandomAccessFile(currentOrigFile, "r") else null
                    try {
                        do {
                        for ((rangeIdx, range) in ranges.withIndex()) {
                            if (!isActive || sessionCounter.get() != mySession) break
                            val rStartMs = range.first.coerceIn(0L, durationMs)
                            val rEndMs = range.second.coerceIn(rStartMs, durationMs)
                            val startFrame = (rStartMs * sampleRateHz) / 1000L
                            val endFrame = (rEndMs * sampleRateHz) / 1000L
                            val useEdgeFade = ranges.size > 1
                            currentFrame.set(startFrame)
                            onRangeChanged(rangeIdx, rStartMs, rEndMs)

                            while (isActive && sessionCounter.get() == mySession) {
                                val pendingJump = seekTargetFrame.getAndSet(-1L)
                                val pos = if (pendingJump >= 0L) {
                                    runCatching {
                                        track.pause()
                                        track.flush()
                                        track.play()
                                    }
                                    currentFrame.set(pendingJump)
                                    pendingJump
                                } else {
                                    currentFrame.get()
                                }
                                if (pos >= endFrame) break
                                val count = minOf(blockFrames.toLong(), endFrame - pos).toInt()
                                val byteLen = count * channels * 2
                                val state = mixerState.get()

                                if (origDirty.getAndSet(false)) {
                                    runCatching { origRaf?.close() }
                                    origRaf = null
                                    origHdr = null
                                    currentOrigFile = null
                                    notifiedMismatch = false
                                }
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

                                val useOrig = state.abCompareOriginal && origRaf != null && origHdr != null && origHdr!!.sampleRateHz == sampleRateHz
                                if (state.abCompareOriginal && !useOrig && !notifiedMismatch && origHdr != null && origHdr!!.sampleRateHz != sampleRateHz) {
                                    notifiedMismatch = true
                                    onOriginalMismatch()
                                }

                                val framesProcessed: Int
                                val levelMap = mutableMapOf<String, Float>()

                                if (useOrig && origRaf != null && origHdr != null) {
                                    val offset = origHdr!!.dataOffset + pos * origHdr!!.bytesPerFrame
                                    if (offset >= origRaf!!.length()) break
                                    origRaf!!.seek(offset)
                                    val orRead = origRaf!!.read(origBytes, 0, byteLen).coerceAtLeast(0)
                                    framesProcessed = orRead / (channels * 2)
                                    if (framesProcessed <= 0) break

                                    origBuf.position(0).limit(framesProcessed * channels * 2)
                                    oBuf.position(0).limit(framesProcessed * channels * 2)
                                    var sumSq = 0.0
                                    for (f in 0 until framesProcessed) {
                                        var fade = 1.0f
                                        if (useEdgeFade) {
                                            val fromStart = (pos + f) - startFrame
                                            val fromEnd = endFrame - 1L - (pos + f)
                                            if (fromStart < microFadeFrames) fade = (fromStart.toFloat() / microFadeFrames).coerceIn(0f, 1f)
                                            else if (fromEnd < microFadeFrames) fade = (fromEnd.toFloat() / microFadeFrames).coerceIn(0f, 1f)
                                        }
                                        for (c in 0 until channels) {
                                            val s = origBuf.short
                                            val outVal = (s * fade).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                            oBuf.putShort(outVal.toShort())
                                            val norm = outVal / 32768.0
                                            sumSq += norm * norm
                                        }
                                    }
                                    track.write(outBytes, 0, framesProcessed * channels * 2)
                                    val lvl = (sqrt(sumSq / (framesProcessed * channels)) * 3.0).toFloat().coerceIn(0f, 1f)
                                    levelMap["vocals"] = lvl
                                    levelMap["instrumental"] = lvl
                                } else {
                                    vocRaf.seek(vocHdr.dataOffset + pos * vocHdr.bytesPerFrame)
                                    val vr = vocRaf.read(vocBytes, 0, byteLen).coerceAtLeast(0)
                                    val vocFrames = vr / (channels * 2)
                                    if (vocFrames <= 0) break

                                    val useExtras = state.usesExtraStemMix(extraRafs.isNotEmpty())
                                    val vGain = state.effectiveVocalsGain()
                                    val samplesCount = vocFrames * channels

                                    vBuf.position(0).limit(samplesCount * 2)
                                    var vocSq = 0.0
                                    for (i in 0 until samplesCount) {
                                        val s = vBuf.short / 32768.0f
                                        mixAccum[i] = s * vGain
                                        vocSq += (s * vGain) * (s * vGain)
                                    }
                                    levelMap["vocals"] = (sqrt(vocSq / samplesCount) * 3.4).toFloat().coerceIn(0f, 1f)

                                    if (useExtras) {
                                        for (si in extraRafs.indices) {
                                            val key = extraList[si].key
                                            val hdr = extraHdrs[si]
                                            val g = state.effectiveStemGain(key)
                                            extraRafs[si].seek(hdr.dataOffset + pos * hdr.bytesPerFrame)
                                            val srBytes = extraRafs[si].read(extraBytes[si], 0, samplesCount * 2).coerceAtLeast(0)
                                            val sFrames = srBytes / (channels * 2)
                                            val sSamples = minOf(sFrames * channels, samplesCount)
                                            val eBuf = extraBufs[si]
                                            eBuf.position(0).limit(sSamples * 2)
                                            var eSq = 0.0
                                            for (i in 0 until sSamples) {
                                                val sv = (eBuf.short / 32768.0f) * g
                                                mixAccum[i] += sv
                                                eSq += sv * sv
                                            }
                                            levelMap[key] = if (sSamples > 0) (sqrt(eSq / sSamples) * 3.4).toFloat().coerceIn(0f, 1f) else 0f
                                        }
                                        framesProcessed = vocFrames
                                    } else {
                                        instRaf.seek(instHdr.dataOffset + pos * instHdr.bytesPerFrame)
                                        val ir = instRaf.read(instBytes, 0, samplesCount * 2).coerceAtLeast(0)
                                        val iSamples = minOf((ir / (channels * 2)) * channels, samplesCount)
                                        val iGain = state.effectiveInstrumentalGain()
                                        iBuf.position(0).limit(iSamples * 2)
                                        var instSq = 0.0
                                        for (i in 0 until iSamples) {
                                            val sv = (iBuf.short / 32768.0f) * iGain
                                            mixAccum[i] += sv
                                            instSq += sv * sv
                                        }
                                        levelMap["instrumental"] = if (iSamples > 0) (sqrt(instSq / iSamples) * 3.4).toFloat().coerceIn(0f, 1f) else 0f
                                        framesProcessed = vocFrames
                                    }

                                    oBuf.position(0).limit(samplesCount * 2)
                                    for (f in 0 until framesProcessed) {
                                        var fade = 1.0f
                                        if (useEdgeFade) {
                                            val fromStart = (pos + f) - startFrame
                                            val fromEnd = endFrame - 1L - (pos + f)
                                            if (fromStart < microFadeFrames) fade = (fromStart.toFloat() / microFadeFrames).coerceIn(0f, 1f)
                                            else if (fromEnd < microFadeFrames) fade = (fromEnd.toFloat() / microFadeFrames).coerceIn(0f, 1f)
                                        }
                                        val base = f * channels
                                        for (c in 0 until channels) {
                                            val mixed = (mixAccum[base + c] * fade * 32767f)
                                                .toInt()
                                                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                            oBuf.putShort(mixed.toShort())
                                        }
                                    }
                                    track.write(outBytes, 0, samplesCount * 2)
                                }

                                if (seekTargetFrame.get() < 0L) {
                                    val nextPos = pos + framesProcessed
                                    currentFrame.compareAndSet(pos, nextPos)
                                    val now = System.currentTimeMillis()
                                    if (now - lastUiReportMs >= 50L || nextPos >= endFrame) {
                                        lastUiReportMs = now
                                        onPositionMs((nextPos * 1000L) / sampleRateHz)
                                        onStemLevels(levelMap)
                                    }
                                }
                            }
                        }
                        } while (loop && isActive && sessionCounter.get() == mySession)
                    } finally {
                        origRaf?.close()
                        extraRafs.forEach { runCatching { it.close() } }
                        onStemLevels(emptyMap())
                        if (sessionCounter.get() == mySession) {
                            isPlaying.set(false)
                            audioTrackRef.compareAndSet(track, null)
                            abandonFocusAndNoisyReceiver()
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

    private fun requestFocusAndNoisyReceiver() {
        val ctx = appContext ?: return
        audioManager?.let { am ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setOnAudioFocusChangeListener(focusListener)
                    .build()
                focusRequest = req
                am.requestAudioFocus(req)
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(focusListener, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN)
            }
        }
        if (!noisyReceiverRegistered) {
            runCatching {
                val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ctx.registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
                } else {
                    ctx.registerReceiver(noisyReceiver, filter)
                }
                noisyReceiverRegistered = true
            }
        }
    }

    private fun abandonFocusAndNoisyReceiver() {
        val ctx = appContext
        audioManager?.let { am ->
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                focusRequest?.let { runCatching { am.abandonAudioFocusRequest(it) } }
                focusRequest = null
            } else {
                @Suppress("DEPRECATION")
                runCatching { am.abandonAudioFocus(focusListener) }
            }
        }
        if (noisyReceiverRegistered && ctx != null) {
            runCatching { ctx.unregisterReceiver(noisyReceiver) }
            noisyReceiverRegistered = false
        }
    }

    fun stop() {
        sessionCounter.incrementAndGet()
        isPlaying.set(false)
        playJob?.cancel()
        playJob = null
        abandonFocusAndNoisyReceiver()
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
