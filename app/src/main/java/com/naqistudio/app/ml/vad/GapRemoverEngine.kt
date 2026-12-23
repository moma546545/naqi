package com.naqistudio.app.ml.vad

import com.naqistudio.app.core.audio.AudioGainUtils
import com.naqistudio.app.core.audio.WavWriter
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Smart Gap Remover engine.
 *
 * CRITICAL SYNC INVARIANT: Every stem (`vocals`, `instrumental`, and mixed export)
 * is rendered from the **EXACT SAME [KeepSegment] list** so tracks never drift out of sync.
 */
object GapRemoverEngine {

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

        val sr = header.sampleRateHz
        val ch = header.channels
        val fadeInFrames = ((fadeInMs.coerceAtLeast(0L) * sr) / 1000L).coerceAtMost(totalFrames / 2)
        val fadeOutFrames = ((fadeOutMs.coerceAtLeast(0L) * sr) / 1000L).coerceAtMost(totalFrames / 2)
        val blockFrames = 16 * 1024
        val buf = ByteArray(blockFrames * header.bytesPerFrame)
        val tmpOut = File(wavFile.parentFile, "${wavFile.name}.master.tmp")

        WavWriter(tmpOut, sr, ch, WavWriter.Format.PCM_16).use { writer ->
            RandomAccessFile(wavFile, "r").use { raf ->
                raf.seek(header.dataOffset)
                var framePos = 0L
                while (framePos < totalFrames) {
                    val toReadFrames = minOf(blockFrames.toLong(), totalFrames - framePos).toInt()
                    val toReadBytes = toReadFrames * header.bytesPerFrame
                    val read = raf.read(buf, 0, toReadBytes)
                    if (read <= 0) break
                    val framesRead = read / header.bytesPerFrame
                    val sampleCount = framesRead * ch
                    val floats = FloatArray(sampleCount)
                    val le = ByteBuffer.wrap(buf, 0, read).order(ByteOrder.LITTLE_ENDIAN)
                    if (header.audioFormat == 3) {
                        repeat(sampleCount) { floats[it] = le.float }
                    } else {
                        repeat(sampleCount) { floats[it] = le.short / 32768.0f }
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

    /**
     * Renders a single WAV file using the synchronized [KeepSegment] list, applying smooth
     * crossfades at boundaries and automatic headroom gain to prevent clipping.
     */
    fun renderWavWithSegments(
        inputWav: File,
        outputWav: File,
        segments: List<KeepSegment>,
        crossfadeMs: Long = 35L,
        speedUpFactor: Float = 2.0f,
        applyHeadroom: Boolean = true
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
        WavWriter(outputWav, sr, ch, WavWriter.Format.PCM_16).use { writer ->
            RandomAccessFile(inputWav, "r").use { raf ->
                for (seg in segments) {
                    when (seg.action) {
                        SegmentAction.CUT -> continue
                        SegmentAction.MUTE -> {
                            val frames = (((seg.endMs - seg.startMs) * sr) / 1000L).coerceAtLeast(0L).toInt()
                            writer.writeSamples(FloatArray(frames * ch))
                        }
                        SegmentAction.KEEP -> {
                            val samples = readSegmentFloat(raf, header, seg.startMs, seg.endMs)
                            applyEdgeFade(samples, ch, fadeFrames)
                            AudioGainUtils.applyGainInPlace(samples, gain)
                            writer.writeSamples(samples)
                        }
                        SegmentAction.SPEED_UP -> {
                            val raw = readSegmentFloat(raf, header, seg.startMs, seg.endMs)
                            val sped = simpleTimeCompress(raw, ch, speedUpFactor.coerceAtLeast(1.1f))
                            applyEdgeFade(sped, ch, fadeFrames)
                            AudioGainUtils.applyGainInPlace(sped, gain)
                            writer.writeSamples(sped)
                        }
                    }
                }
            }
        }
        return outputWav
    }

    /**
     * Mixes `vocalsWav` + `instrumentalWav` using the exact same [KeepSegment] list,
     * applying mixer gains and auto-headroom protection.
     */
    fun renderSynchronizedMix(
        vocalsWav: File,
        instrumentalWav: File,
        outputMixWav: File,
        segments: List<KeepSegment>,
        vocalsGain: Float,
        instrumentalGain: Float,
        crossfadeMs: Long = 35L,
        speedUpFactor: Float = 2.0f
    ): File {
        val vHdr = AudioGainUtils.readWavHeader(vocalsWav)
        val iHdr = AudioGainUtils.readWavHeader(instrumentalWav)
        val sr = vHdr.sampleRateHz
        val ch = vHdr.channels
        val fadeFrames = maxOf(0, ((crossfadeMs * sr) / 1000L).toInt())

        outputMixWav.parentFile?.mkdirs()
        WavWriter(outputMixWav, sr, ch, WavWriter.Format.PCM_16).use { writer ->
            RandomAccessFile(vocalsWav, "r").use { vRaf ->
                RandomAccessFile(instrumentalWav, "r").use { iRaf ->
                    for (seg in segments) {
                        when (seg.action) {
                            SegmentAction.CUT -> continue
                            SegmentAction.MUTE -> {
                                val frames = (((seg.endMs - seg.startMs) * sr) / 1000L).coerceAtLeast(0L).toInt()
                                writer.writeSamples(FloatArray(frames * ch))
                            }
                            SegmentAction.KEEP, SegmentAction.SPEED_UP -> {
                                val vRaw = readSegmentFloat(vRaf, vHdr, seg.startMs, seg.endMs)
                                val iRaw = readSegmentFloat(iRaf, iHdr, seg.startMs, seg.endMs)
                                val count = minOf(vRaw.size, iRaw.size)
                                val mixed = FloatArray(count) { idx ->
                                    (vRaw[idx] * vocalsGain + iRaw[idx] * instrumentalGain)
                                }
                                val finalBuf = if (seg.action == SegmentAction.SPEED_UP) {
                                    simpleTimeCompress(mixed, ch, speedUpFactor.coerceAtLeast(1.1f))
                                } else {
                                    mixed
                                }
                                applyEdgeFade(finalBuf, ch, fadeFrames)
                                val peak = AudioGainUtils.measurePeak(finalBuf)
                                AudioGainUtils.applyGainInPlace(finalBuf, AudioGainUtils.computeHeadroomGain(peak))
                                writer.writeSamples(finalBuf)
                            }
                        }
                    }
                }
            }
        }
        return outputMixWav
    }

    private fun readSegmentFloat(
        raf: RandomAccessFile,
        header: AudioGainUtils.WavHeader,
        startMs: Long,
        endMs: Long
    ): FloatArray {
        val startFrame = ((startMs * header.sampleRateHz) / 1000L).coerceIn(0L, header.totalFrames)
        val endFrame = ((endMs * header.sampleRateHz) / 1000L).coerceIn(startFrame, header.totalFrames)
        val frameCount = (endFrame - startFrame).toInt()
        if (frameCount <= 0) return FloatArray(0)

        val byteLen = frameCount * header.bytesPerFrame
        val raw = ByteArray(byteLen)
        raf.seek(header.dataOffset + startFrame * header.bytesPerFrame)
        raf.readFully(raw)

        val le = ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN)
        val sampleCount = frameCount * header.channels
        return FloatArray(sampleCount) {
            if (header.audioFormat == 3) le.float else le.short / 32768.0f
        }
    }

    private fun readAllFloatSamples(file: File, header: AudioGainUtils.WavHeader): FloatArray {
        RandomAccessFile(file, "r").use { raf ->
            return readSegmentFloat(raf, header, 0L, header.durationMs)
        }
    }

    private fun applyEdgeFade(samples: FloatArray, channels: Int, fadeFrames: Int) {
        val totalFrames = samples.size / channels
        val effFade = minOf(fadeFrames, totalFrames / 2)
        if (effFade <= 0) return
        for (f in 0 until effFade) {
            val gain = f.toFloat() / effFade
            val inBase = f * channels
            val outBase = (totalFrames - 1 - f) * channels
            for (ch in 0 until channels) {
                samples[inBase + ch] *= gain
                samples[outBase + ch] *= gain
            }
        }
    }

    private fun simpleTimeCompress(input: FloatArray, channels: Int, factor: Float): FloatArray {
        val inFrames = input.size / channels
        val outFrames = maxOf(1, (inFrames / factor).toInt())
        val out = FloatArray(outFrames * channels)
        for (f in 0 until outFrames) {
            val src = (f * factor).toInt().coerceIn(0, inFrames - 1)
            for (ch in 0 until channels) {
                out[f * channels + ch] = input[src * channels + ch]
            }
        }
        return out
    }
}
