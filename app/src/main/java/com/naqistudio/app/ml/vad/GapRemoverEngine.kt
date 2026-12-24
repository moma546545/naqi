package com.naqistudio.app.ml.vad

import com.naqistudio.app.core.audio.AudioGainUtils
import com.naqistudio.app.core.audio.WavWriter
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos

/**
 * Smart Gap Remover engine (Round 1 Hardened):
 *
 * - **Constant ~1 MB RAM streaming** for KEEP / MUTE / SPEED_UP (no 1.2 GB OOM on long podcasts).
 * - **Global headroom gain** (no per-segment volume jumps at cut boundaries).
 * - **Pure-Kotlin OLA / Hann time-scale compressor** for `SPEED_UP` (preserves natural pitch —
 *   no chipmunk octave-shift artifact from sample dropping!).
 * - **Short-read / frame-mismatch tolerant** across MP3-decoded stems with slightly different lengths.
 * - **CRITICAL SYNC INVARIANT:** Every stem uses the **exact same [KeepSegment] list**.
 */
object GapRemoverEngine {

    private const val STREAM_BLOCK_FRAMES = 16 * 1024

    fun computeStats(segments: List<KeepSegment>, speedUpFactor: Float = 2.0f): GapStats {
        var gapCount = 0
        var removedMs = 0L
        var keptMs = 0L
        var origMs = 0L
        for (seg in segments) {
            val dur = seg.durationMs
            origMs += dur
            when (seg.action) {
                SegmentAction.KEEP -> keptMs += dur
                SegmentAction.CUT -> {
                    gapCount++
                    removedMs += dur
                }
                SegmentAction.MUTE -> {
                    gapCount++
                    keptMs += dur
                }
                SegmentAction.SPEED_UP -> {
                    gapCount++
                    val newDur = (dur / speedUpFactor.coerceAtLeast(1.1f)).toLong()
                    removedMs += (dur - newDur).coerceAtLeast(0L)
                    keptMs += newDur
                }
            }
        }
        return GapStats(gapCount, removedMs, keptMs, origMs)
    }

    /** Returns only segments marked for removal/modification (powers `Preview Selected Gaps`). */
    fun selectedGapSegments(segments: List<KeepSegment>): List<KeepSegment> {
        return segments.filter { it.action != SegmentAction.KEEP }
    }

    /** Returns only kept/sped segments (powers `Skip Gaps Live` preview jumping over red cuts). */
    fun keptPreviewSegments(segments: List<KeepSegment>): List<KeepSegment> {
        return segments.filter { it.action != SegmentAction.CUT }
    }

    /**
     * Converts CUT/SPEED_UP into KEEP while leaving MUTE as silence so audio stays at
     * original duration before handing the muxed MP4 to Media3 Transformer for exact cuts.
     */
    fun toFullDurationMuteOnly(segments: List<KeepSegment>): List<KeepSegment> {
        return segments.map { seg ->
            if (seg.action == SegmentAction.MUTE) seg else seg.copy(action = SegmentAction.KEEP)
        }
    }

    /** Returns true if video export requires Media3 frame-accurate cutting or speed effects. */
    fun requiresVideoReencode(
        segments: List<KeepSegment>,
        tempo: Float = 1.0f,
        pitch: Float = 1.0f
    ): Boolean {
        return segments.any { it.action == SegmentAction.CUT || it.action == SegmentAction.SPEED_UP } ||
            tempo != 1.0f ||
            pitch != 1.0f
    }

    /** Detects synchronized segments directly from an isolated `Vocals` PCM_16/FLOAT_32 WAV file. */
    fun analyzeVocalsWav(
        vocalsWav: File,
        config: GapDetectorConfig,
        frameMs: Int = 20
    ): List<KeepSegment> {
        val (vocDbs, durationMs) = computeWavFrameDbs(vocalsWav, frameMs)
        return RmsEnergyDetector.detectSegments(
            frameDb = vocDbs,
            frameMs = frameMs,
            totalDurationMs = durationMs,
            config = config
        )
    }

    /**
     * Dual-stem gap analysis comparing `Vocals` energy vs `Instrumental` energy per frame.
     * Falls back cleanly to single-stem analysis if `instrumentalWav` is absent.
     */
    fun analyzeDualStemsWav(
        vocalsWav: File,
        instrumentalWav: File?,
        config: GapDetectorConfig,
        frameMs: Int = 20
    ): List<KeepSegment> {
        if (!config.useDualStemRatio || instrumentalWav == null || !instrumentalWav.exists()) {
            return analyzeVocalsWav(vocalsWav, config, frameMs)
        }
        val (vocDbs, vocDur) = computeWavFrameDbs(vocalsWav, frameMs)
        val (instDbs, _) = computeWavFrameDbs(instrumentalWav, frameMs)
        return RmsEnergyDetector.detectSegmentsDual(
            vocalsDb = vocDbs,
            instDb = instDbs,
            frameMs = frameMs,
            totalDurationMs = vocDur,
            config = config
        )
    }

    /**
     * Streams a single WAV file using the synchronized [KeepSegment] list, applying smooth
     * crossfades at segment boundaries, pitch-preserving WSOLA/OLA for `SPEED_UP`, and a
     * **single global headroom gain** across the entire file.
     */
    fun renderWavWithSegments(
        inputWav: File,
        outputWav: File,
        segments: List<KeepSegment>,
        crossfadeMs: Long = 35L,
        speedUpFactor: Float = 2.0f,
        applyHeadroom: Boolean = true,
        outputFormat: WavWriter.Format = WavWriter.Format.PCM_16
    ): File {
        val header = AudioGainUtils.readWavHeader(inputWav)
        val gain = if (applyHeadroom) {
            AudioGainUtils.computeHeadroomGain(AudioGainUtils.measureWavPeak(inputWav))
        } else {
            1.0f
        }
        val sr = header.sampleRateHz
        val ch = header.channels
        val fadeFrames = maxOf(0, ((crossfadeMs * sr) / 1000L).toInt())

        outputWav.parentFile?.mkdirs()
        WavWriter(outputWav, sr, ch, outputFormat).use { writer ->
            RandomAccessFile(inputWav, "r").use { raf ->
                for (seg in segments) {
                    when (seg.action) {
                        SegmentAction.CUT -> continue
                        SegmentAction.MUTE -> writeSilence(writer, seg.durationMs, sr, ch)
                        SegmentAction.KEEP -> streamKeepSingle(raf, header, seg.startMs, seg.endMs, fadeFrames, gain, writer)
                        SegmentAction.SPEED_UP -> streamSpeedUpSingle(raf, header, seg.startMs, seg.endMs, sr, ch, speedUpFactor.coerceAtLeast(1.1f), fadeFrames, gain, writer)
                    }
                }
            }
        }
        return outputWav
    }

    /**
     * Mixes `vocalsWav` + `instrumentalWav` in constant memory using the exact same
     * [KeepSegment] list, **global headroom gain**, and pitch-preserving `SPEED_UP`.
     */
    fun renderSynchronizedMix(
        vocalsWav: File,
        instrumentalWav: File,
        outputMixWav: File,
        segments: List<KeepSegment>,
        vocalsGain: Float,
        instrumentalGain: Float,
        crossfadeMs: Long = 35L,
        speedUpFactor: Float = 2.0f,
        outputFormat: WavWriter.Format = WavWriter.Format.PCM_16
    ): File {
        val vHdr = AudioGainUtils.readWavHeader(vocalsWav)
        val iHdr = AudioGainUtils.readWavHeader(instrumentalWav)
        val sr = vHdr.sampleRateHz
        val ch = vHdr.channels
        val fadeFrames = maxOf(0, ((crossfadeMs * sr) / 1000L).toInt())

        // Global conservative headroom ceiling (prevents segment-to-segment level jumps!).
        val estGlobalPeak = AudioGainUtils.measureWavPeak(vocalsWav) * vocalsGain +
            AudioGainUtils.measureWavPeak(instrumentalWav) * instrumentalGain
        val globalGain = AudioGainUtils.computeHeadroomGain(estGlobalPeak)

        outputMixWav.parentFile?.mkdirs()
        WavWriter(outputMixWav, sr, ch, outputFormat).use { writer ->
            RandomAccessFile(vocalsWav, "r").use { vRaf ->
                RandomAccessFile(instrumentalWav, "r").use { iRaf ->
                    for (seg in segments) {
                        when (seg.action) {
                            SegmentAction.CUT -> continue
                            SegmentAction.MUTE -> writeSilence(writer, seg.durationMs, sr, ch)
                            SegmentAction.KEEP -> streamKeepMix(vRaf, vHdr, iRaf, iHdr, seg.startMs, seg.endMs, vocalsGain, instrumentalGain, globalGain, fadeFrames, writer)
                            SegmentAction.SPEED_UP -> streamSpeedUpMix(vRaf, vHdr, iRaf, iHdr, seg.startMs, seg.endMs, sr, ch, vocalsGain, instrumentalGain, globalGain, speedUpFactor.coerceAtLeast(1.1f), fadeFrames, writer)
                        }
                    }
                }
            }
        }
        return outputMixWav
    }

    /**
     * Pure-Kotlin WSOLA / Overlap-Add time-scale compressor that speeds up audio by [factor]
     * **without raising pitch** (eliminates chipmunk voice!). Public for JVM unit testing.
     */
    fun timeCompressPreservePitch(
        input: FloatArray,
        channels: Int,
        sampleRateHz: Int,
        factor: Float
    ): FloatArray {
        val safeFactor = factor.coerceIn(1.05f, 4.0f)
        val inFrames = input.size / channels
        if (inFrames <= 64) return input.copyOf()

        val windowFrames = maxOf(256, (sampleRateHz * 0.040f).toInt()) // 40ms Hann window
        val synthesisHop = windowFrames / 2                           // 50% overlap (COLA = 1.0!)
        val analysisHop = maxOf(1, (synthesisHop * safeFactor).toInt())
        val searchRadius = maxOf(16, (sampleRateHz * 0.008f).toInt()) // +/- 8ms alignment search

        val outFrames = maxOf(synthesisHop, (inFrames / safeFactor).toInt())
        val out = FloatArray(outFrames * channels)
        val winSum = FloatArray(outFrames)
        val hann = FloatArray(windowFrames) { n ->
            (0.5 * (1.0 - cos(2.0 * PI * n / (windowFrames - 1)))).toFloat()
        }

        var inPos = 0
        var outPos = 0
        while (outPos < outFrames && inPos < inFrames) {
            val actualInPos = if (outPos == 0) {
                0
            } else {
                findBestOffset(input, out, channels, inPos, outPos, inFrames, outFrames, windowFrames / 4, searchRadius)
            }

            val availIn = (inFrames - actualInPos).coerceAtLeast(0)
            val availOut = (outFrames - outPos).coerceAtLeast(0)
            val copyLen = minOf(windowFrames, availIn, availOut)
            for (n in 0 until copyLen) {
                val w = hann[n]
                val oFrame = outPos + n
                winSum[oFrame] += w
                val inBase = (actualInPos + n) * channels
                val outBase = oFrame * channels
                for (c in 0 until channels) {
                    out[outBase + c] += input[inBase + c] * w
                }
            }
            inPos += analysisHop
            outPos += synthesisHop
        }

        for (f in 0 until outFrames) {
            val norm = winSum[f]
            if (norm > 1e-4f) {
                val inv = 1.0f / norm
                val base = f * channels
                for (c in 0 until channels) out[base + c] = (out[base + c] * inv).coerceIn(-1f, 1f)
            }
        }
        return out
    }

    private fun findBestOffset(
        input: FloatArray,
        output: FloatArray,
        channels: Int,
        nominalIn: Int,
        outPos: Int,
        inFrames: Int,
        outFrames: Int,
        compareLen: Int,
        radius: Int
    ): Int {
        val effComp = minOf(compareLen, outFrames - outPos)
        if (effComp <= 8) return nominalIn.coerceIn(0, inFrames - 1)
        val lo = (nominalIn - radius).coerceAtLeast(0)
        val hi = (nominalIn + radius).coerceAtMost((inFrames - effComp).coerceAtLeast(0))
        var best = nominalIn.coerceIn(lo, hi)
        var bestScore = -Float.MAX_VALUE
        var cand = lo
        while (cand <= hi) {
            var corr = 0f
            var n = 0
            while (n < effComp) {
                val iVal = input[(cand + n) * channels]
                val oVal = output[(outPos + n) * channels]
                corr += iVal * oVal
                n += 4 // decimated correlation -> 4x faster, virtually identical alignment
            }
            if (corr > bestScore) {
                bestScore = corr
                best = cand
            }
            cand += 4
        }
        return best
    }

    /**
     * Applies `-14 dBFS` RMS-proxy mastering normalization + `-0.5 dBFS` peak ceiling +
     * smooth Fade In / Fade Out directly to a rendered PCM_16/FLOAT_32 WAV file.
     */
    fun applyMasteringToWavInPlace(
        wavFile: File,
        targetRmsDb: Float = -14f,
        fadeInMs: Long = 350L,
        fadeOutMs: Long = 600L
    ): File {
        val header = AudioGainUtils.readWavHeader(wavFile)
        val (rmsDb, peak) = AudioGainUtils.measureWavRmsAndPeak(wavFile)
        val gain = AudioGainUtils.computeRmsNormalizeGain(rmsDb, peak, targetRmsDb = targetRmsDb)
        val totalFrames = header.totalFrames
        if (totalFrames <= 0L) return wavFile

        val outFmt = when {
            header.audioFormat == 3 -> WavWriter.Format.FLOAT_32
            header.bitsPerSample == 24 -> WavWriter.Format.PCM_24
            else -> WavWriter.Format.PCM_16
        }
        val sr = header.sampleRateHz
        val ch = header.channels
        val fadeInFrames = ((fadeInMs.coerceAtLeast(0L) * sr) / 1000L).coerceAtMost(totalFrames / 2)
        val fadeOutFrames = ((fadeOutMs.coerceAtLeast(0L) * sr) / 1000L).coerceAtMost(totalFrames / 2)
        val buf = ByteArray(STREAM_BLOCK_FRAMES * header.bytesPerFrame)
        val tmpOut = File(wavFile.parentFile, "${wavFile.name}.master.tmp")

        WavWriter(tmpOut, sr, ch, outFmt).use { writer ->
            RandomAccessFile(wavFile, "r").use { raf ->
                raf.seek(header.dataOffset)
                var framePos = 0L
                while (framePos < totalFrames) {
                    val toReadFrames = minOf(STREAM_BLOCK_FRAMES.toLong(), totalFrames - framePos).toInt()
                    val read = raf.read(buf, 0, toReadFrames * header.bytesPerFrame)
                    if (read <= 0) break
                    val framesRead = read / header.bytesPerFrame
                    val sampleCount = framesRead * ch
                    val floats = FloatArray(sampleCount)
                    val le = ByteBuffer.wrap(buf, 0, read).order(ByteOrder.LITTLE_ENDIAN)
                    when {
                        header.audioFormat == 3 -> repeat(sampleCount) { floats[it] = le.float }
                        header.bitsPerSample == 24 -> {
                            var off = 0
                            repeat(sampleCount) {
                                val b0 = buf[off].toInt() and 0xFF
                                val b1 = buf[off + 1].toInt() and 0xFF
                                val b2 = buf[off + 2].toInt()
                                val s24 = (b2 shl 16) or (b1 shl 8) or b0
                                floats[it] = s24 / 8388608.0f
                                off += 3
                            }
                        }
                        else -> repeat(sampleCount) { floats[it] = le.short / 32768.0f }
                    }
                    for (f in 0 until framesRead) {
                        val absFrame = framePos + f
                        var env = gain
                        if (fadeInFrames > 0L && absFrame < fadeInFrames) {
                            env *= absFrame.toFloat() / fadeInFrames.toFloat()
                        }
                        val fromEnd = totalFrames - 1L - absFrame
                        if (fadeOutFrames > 0L && fromEnd < fadeOutFrames) {
                            env *= fromEnd.toFloat() / fadeOutFrames.toFloat()
                        }
                        val base = f * ch
                        for (c in 0 until ch) {
                            floats[base + c] = (floats[base + c] * env).coerceIn(-1.0f, 1.0f)
                        }
                    }
                    writer.writeSamples(floats)
                    framePos += framesRead
                }
            }
        }
        wavFile.delete()
        if (!tmpOut.renameTo(wavFile)) {
            tmpOut.copyTo(wavFile, overwrite = true)
            tmpOut.delete()
        }
        return wavFile
    }

    private fun writeSilence(writer: WavWriter, durationMs: Long, sr: Int, ch: Int) {
        var remainingFrames = ((durationMs.coerceAtLeast(0L) * sr) / 1000L)
        if (remainingFrames <= 0L) return
        val zeros = FloatArray(minOf(STREAM_BLOCK_FRAMES.toLong(), remainingFrames).toInt() * ch)
        while (remainingFrames > 0L) {
            val chunk = minOf(STREAM_BLOCK_FRAMES.toLong(), remainingFrames).toInt()
            writer.writeSamples(zeros, chunk * ch)
            remainingFrames -= chunk
        }
    }

    private fun streamKeepSingle(
        raf: RandomAccessFile,
        header: AudioGainUtils.WavHeader,
        startMs: Long,
        endMs: Long,
        fadeFrames: Int,
        gain: Float,
        writer: WavWriter
    ) {
        val startFrame = ((startMs * header.sampleRateHz) / 1000L).coerceIn(0L, header.totalFrames)
        val endFrame = ((endMs * header.sampleRateHz) / 1000L).coerceIn(startFrame, header.totalFrames)
        val segFrames = endFrame - startFrame
        if (segFrames <= 0L) return
        val effFade = minOf(fadeFrames.toLong(), segFrames / 2)
        val ch = header.channels
        val raw = ByteArray(STREAM_BLOCK_FRAMES * header.bytesPerFrame)

        var pos = 0L
        while (pos < segFrames) {
            val count = minOf(STREAM_BLOCK_FRAMES.toLong(), segFrames - pos).toInt()
            val floats = readFramesSafe(raf, header, startFrame + pos, count, raw)
            applyChunkEdgeFadeAndGain(floats, ch, pos, segFrames, effFade, gain)
            writer.writeSamples(floats)
            pos += count
        }
    }

    private fun streamSpeedUpSingle(
        raf: RandomAccessFile,
        header: AudioGainUtils.WavHeader,
        startMs: Long,
        endMs: Long,
        sr: Int,
        ch: Int,
        factor: Float,
        fadeFrames: Int,
        gain: Float,
        writer: WavWriter
    ) {
        val startFrame = ((startMs * sr) / 1000L).coerceIn(0L, header.totalFrames)
        val endFrame = ((endMs * sr) / 1000L).coerceIn(startFrame, header.totalFrames)
        val totalSegFrames = endFrame - startFrame
        if (totalSegFrames <= 0L) return
        // Process SPEED_UP in bounded 10-second chunks so RAM stays tiny even for huge gaps.
        val chunkFrames = sr * 10
        val raw = ByteArray(minOf(chunkFrames.toLong(), totalSegFrames).toInt() * header.bytesPerFrame)
        var pos = 0L
        while (pos < totalSegFrames) {
            val count = minOf(chunkFrames.toLong(), totalSegFrames - pos).toInt()
            val buf = readFramesSafe(raf, header, startFrame + pos, count, raw)
            val compressed = timeCompressPreservePitch(buf, ch, sr, factor)
            val outFrames = (compressed.size / ch).toLong()
            val effFade = minOf(fadeFrames.toLong(), outFrames / 2)
            applyChunkEdgeFadeAndGain(compressed, ch, 0L, outFrames, effFade, gain)
            writer.writeSamples(compressed)
            pos += count
        }
    }

    private fun streamKeepMix(
        vRaf: RandomAccessFile,
        vHdr: AudioGainUtils.WavHeader,
        iRaf: RandomAccessFile,
        iHdr: AudioGainUtils.WavHeader,
        startMs: Long,
        endMs: Long,
        vocalsGain: Float,
        instGain: Float,
        globalGain: Float,
        fadeFrames: Int,
        writer: WavWriter
    ) {
        val sr = vHdr.sampleRateHz
        val ch = vHdr.channels
        val startFrame = ((startMs * sr) / 1000L).coerceIn(0L, vHdr.totalFrames)
        val endFrame = ((endMs * sr) / 1000L).coerceIn(startFrame, vHdr.totalFrames)
        val segFrames = endFrame - startFrame
        if (segFrames <= 0L) return
        val effFade = minOf(fadeFrames.toLong(), segFrames / 2)
        val vRaw = ByteArray(STREAM_BLOCK_FRAMES * vHdr.bytesPerFrame)
        val iRaw = ByteArray(STREAM_BLOCK_FRAMES * iHdr.bytesPerFrame)

        var pos = 0L
        while (pos < segFrames) {
            val count = minOf(STREAM_BLOCK_FRAMES.toLong(), segFrames - pos).toInt()
            val vFloats = readFramesSafe(vRaf, vHdr, startFrame + pos, count, vRaw)
            val iFloats = readFramesSafe(iRaf, iHdr, startFrame + pos, count, iRaw)
            val mixed = FloatArray(vFloats.size) { idx ->
                val iv = if (idx < iFloats.size) iFloats[idx] else 0f
                vFloats[idx] * vocalsGain + iv * instGain
            }
            applyChunkEdgeFadeAndGain(mixed, ch, pos, segFrames, effFade, globalGain)
            writer.writeSamples(mixed)
            pos += count
        }
    }

    private fun streamSpeedUpMix(
        vRaf: RandomAccessFile,
        vHdr: AudioGainUtils.WavHeader,
        iRaf: RandomAccessFile,
        iHdr: AudioGainUtils.WavHeader,
        startMs: Long,
        endMs: Long,
        sr: Int,
        ch: Int,
        vocalsGain: Float,
        instGain: Float,
        globalGain: Float,
        factor: Float,
        fadeFrames: Int,
        writer: WavWriter
    ) {
        val startFrame = ((startMs * sr) / 1000L).coerceIn(0L, vHdr.totalFrames)
        val endFrame = ((endMs * sr) / 1000L).coerceIn(startFrame, vHdr.totalFrames)
        val totalSegFrames = endFrame - startFrame
        if (totalSegFrames <= 0L) return
        val chunkFrames = sr * 10
        val vRaw = ByteArray(minOf(chunkFrames.toLong(), totalSegFrames).toInt() * vHdr.bytesPerFrame)
        val iRaw = ByteArray(minOf(chunkFrames.toLong(), totalSegFrames).toInt() * iHdr.bytesPerFrame)
        var pos = 0L
        while (pos < totalSegFrames) {
            val count = minOf(chunkFrames.toLong(), totalSegFrames - pos).toInt()
            val vFloats = readFramesSafe(vRaf, vHdr, startFrame + pos, count, vRaw)
            val iFloats = readFramesSafe(iRaf, iHdr, startFrame + pos, count, iRaw)
            val mixed = FloatArray(vFloats.size) { idx ->
                val iv = if (idx < iFloats.size) iFloats[idx] else 0f
                vFloats[idx] * vocalsGain + iv * instGain
            }
            val compressed = timeCompressPreservePitch(mixed, ch, sr, factor)
            val outFrames = (compressed.size / ch).toLong()
            val effFade = minOf(fadeFrames.toLong(), outFrames / 2)
            applyChunkEdgeFadeAndGain(compressed, ch, 0L, outFrames, effFade, globalGain)
            writer.writeSamples(compressed)
            pos += count
        }
    }

    /** Zero-pads gracefully if a stem ends slightly early due to MP3 encoder padding. */
    private fun readFramesSafe(
        raf: RandomAccessFile,
        header: AudioGainUtils.WavHeader,
        startFrame: Long,
        frameCount: Int,
        scratch: ByteArray
    ): FloatArray {
        val out = FloatArray(frameCount * header.channels)
        if (startFrame >= header.totalFrames || frameCount <= 0) return out
        val availFrames = minOf(frameCount.toLong(), header.totalFrames - startFrame).toInt()
        val byteLen = availFrames * header.bytesPerFrame
        val buf = if (scratch.size >= byteLen) scratch else ByteArray(byteLen)
        raf.seek(header.dataOffset + startFrame * header.bytesPerFrame)
        val read = raf.read(buf, 0, byteLen)
        if (read <= 0) return out
        val le = ByteBuffer.wrap(buf, 0, read).order(ByteOrder.LITTLE_ENDIAN)
        val samplesRead = if (header.audioFormat == 3) read / 4 else read / 2
        val limit = minOf(samplesRead, out.size)
        for (i in 0 until limit) {
            out[i] = if (header.audioFormat == 3) le.float else le.short / 32768.0f
        }
        return out
    }

    private fun applyChunkEdgeFadeAndGain(
        samples: FloatArray,
        channels: Int,
        chunkStartFrame: Long,
        totalSegFrames: Long,
        fadeFrames: Long,
        gain: Float
    ) {
        val frames = samples.size / channels
        for (f in 0 until frames) {
            val absF = chunkStartFrame + f
            var env = gain
            if (fadeFrames > 0L) {
                if (absF < fadeFrames) env *= absF.toFloat() / fadeFrames.toFloat()
                val fromEnd = totalSegFrames - 1L - absF
                if (fromEnd < fadeFrames) env *= fromEnd.toFloat() / fadeFrames.toFloat()
            }
            if (env != 1.0f) {
                val base = f * channels
                for (c in 0 until channels) {
                    samples[base + c] = (samples[base + c] * env).coerceIn(-1.0f, 1.0f)
                }
            }
        }
    }

    private fun computeWavFrameDbs(wavFile: File, frameMs: Int): Pair<FloatArray, Long> {
        val header = AudioGainUtils.readWavHeader(wavFile)
        val totalFrames = header.totalFrames.toInt()
        val windowFrames = maxOf(1, (header.sampleRateHz * frameMs) / 1000)
        val numWindows = maxOf(1, (totalFrames + windowFrames - 1) / windowFrames)
        val frameDbs = FloatArray(numWindows) { -120f }

        val readBuf = ByteArray(windowFrames * header.bytesPerFrame)
        RandomAccessFile(wavFile, "r").use { raf ->
            raf.seek(header.dataOffset)
            for (w in 0 until numWindows) {
                val read = raf.read(readBuf)
                if (read <= 0) break
                val sampleCount = if (header.audioFormat == 3) read / 4 else read / 2
                val floats = FloatArray(sampleCount)
                val le = ByteBuffer.wrap(readBuf, 0, read).order(ByteOrder.LITTLE_ENDIAN)
                if (header.audioFormat == 3) {
                    repeat(sampleCount) { floats[it] = le.float }
                } else {
                    repeat(sampleCount) { floats[it] = le.short / 32768.0f }
                }
                val db = RmsEnergyDetector.computeFrameDb(floats, header.channels, header.sampleRateHz, frameMs)
                frameDbs[w] = db.firstOrNull() ?: -120f
            }
        }
        return frameDbs to header.durationMs
    }
}
