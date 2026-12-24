package com.naqistudio.app.core.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Pure-Kotlin **ITU-R BS.1770-4 K-weighted integrated loudness (LUFS)** estimator
 * plus soft-knee peak limiter so mastering targets (`-14 LUFS`, `-16 LUFS`, `-9 LUFS`)
 * match YouTube / Reels / Podcast loudness standards instead of plain unweighted RMS.
 */
object LoudnessMeter {

    private class Biquad(
        private val b0: Double,
        private val b1: Double,
        private val b2: Double,
        private val a1: Double,
        private val a2: Double
    ) {
        private var z1 = 0.0
        private var z2 = 0.0

        fun process(x: Double): Double {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }
    }

    /** Stage 1: K-weighting high-shelf (+4 dB @ ~1681 Hz) designed for arbitrary sample rate. */
    private fun makePreFilter(sr: Int): Biquad {
        val db = 3.999843853973347
        val f0 = 1681.974450955533
        val q = 0.7071752369554196
        val k = kotlin.math.tan(PI * f0 / sr)
        val vh = 10.0.pow(db / 20.0)
        val vb = vh.pow(0.4996667741545416)
        val a0 = 1.0 + k / q + k * k
        return Biquad(
            b0 = (vh + vb * k / q + k * k) / a0,
            b1 = 2.0 * (k * k - vh) / a0,
            b2 = (vh - vb * k / q + k * k) / a0,
            a1 = 2.0 * (k * k - 1.0) / a0,
            a2 = (1.0 - k / q + k * k) / a0
        )
    }

    /** Stage 2: RLB high-pass (~38 Hz) designed for arbitrary sample rate. */
    private fun makeRlbFilter(sr: Int): Biquad {
        val f0 = 38.13547087602444
        val q = 0.5003270373238773
        val k = kotlin.math.tan(PI * f0 / sr)
        val a0 = 1.0 + k / q + k * k
        return Biquad(
            b0 = 1.0 / a0,
            b1 = -2.0 / a0,
            b2 = 1.0 / a0,
            a1 = 2.0 * (k * k - 1.0) / a0,
            a2 = (1.0 - k / q + k * k) / a0
        )
    }

    /** Returns `(integratedLufs, truePeakApprox)` across a 16-bit, 24-bit, or Float32 WAV file. */
    fun measureWavLufsAndPeak(wavFile: File): Pair<Float, Float> {
        val hdr = AudioGainUtils.readWavHeader(wavFile)
        val sr = hdr.sampleRateHz.coerceAtLeast(8000)
        val ch = hdr.channels.coerceAtLeast(1)
        val pre = Array(ch) { makePreFilter(sr) }
        val rlb = Array(ch) { makeRlbFilter(sr) }

        val blockFrames = maxOf(1, (sr * 0.4).toInt()) // 400ms gating block
        var blockEnergy = 0.0
        var blockFramesSeen = 0
        val blockEnergies = ArrayList<Double>(512)
        var peak = 0f

        val readBuf = ByteArray(16 * 1024 * hdr.bytesPerFrame)
        val le = ByteBuffer.wrap(readBuf).order(ByteOrder.LITTLE_ENDIAN)

        RandomAccessFile(wavFile, "r").use { raf ->
            raf.seek(hdr.dataOffset)
            var remaining = hdr.dataBytes
            while (remaining > 0L) {
                val toRead = minOf(readBuf.size.toLong(), remaining).toInt()
                val aligned = (toRead / hdr.bytesPerFrame) * hdr.bytesPerFrame
                if (aligned <= 0) break
                val read = raf.read(readBuf, 0, aligned)
                if (read <= 0) break
                val frames = read / hdr.bytesPerFrame
                le.position(0).limit(read)
                var off = 0
                for (f in 0 until frames) {
                    var frameEnergy = 0.0
                    for (c in 0 until ch) {
                        val s = when {
                            hdr.audioFormat == 3 -> le.float.toDouble()
                            hdr.bitsPerSample == 24 -> {
                                val b0 = readBuf[off].toInt() and 0xFF
                                val b1 = readBuf[off + 1].toInt() and 0xFF
                                val b2 = readBuf[off + 2].toInt()
                                off += 3
                                ((b2 shl 16) or (b1 shl 8) or b0) / 8388608.0
                            }
                            else -> le.short / 32768.0
                        }
                        val a = abs(s).toFloat()
                        if (a > peak) peak = a
                        val kw = rlb[c].process(pre[c].process(s))
                        frameEnergy += kw * kw
                    }
                    blockEnergy += frameEnergy
                    blockFramesSeen++
                    if (blockFramesSeen >= blockFrames) {
                        val meanSq = blockEnergy / blockFramesSeen
                        blockEnergies.add(meanSq)
                        blockEnergy = 0.0
                        blockFramesSeen = 0
                    }
                }
                remaining -= read.toLong()
            }
        }
        if (blockFramesSeen > blockFrames / 4) {
            blockEnergies.add(blockEnergy / blockFramesSeen)
        }
        if (blockEnergies.isEmpty()) return -120f to peak

        // Absolute gate (-70 LUFS => meanSq threshold 10^((-70 + 0.691)/10))
        val absThresh = 10.0.pow((-70.0 + 0.691) / 10.0)
        val absGated = blockEnergies.filter { it >= absThresh }
        if (absGated.isEmpty()) return -120f to peak
        val relMean = absGated.average()
        val relThresh = relMean * 0.1 // -10 LU relative gate
        val finalBlocks = absGated.filter { it >= relThresh }
        val integratedMean = if (finalBlocks.isNotEmpty()) finalBlocks.average() else relMean
        val lufs = if (integratedMean <= 1e-12) -120f else (-0.691 + 10.0 * log10(integratedMean)).toFloat()
        return lufs to peak
    }

    fun computeLufsGain(measuredLufs: Float, targetLufs: Float = -14f, maxBoostDb: Float = 14f): Float {
        if (!measuredLufs.isFinite() || measuredLufs <= -90f) return 1.0f
        val deltaDb = (targetLufs - measuredLufs).coerceIn(-18f, maxBoostDb)
        return 10.0.pow(deltaDb / 20.0).toFloat()
    }

    /** Soft-knee ceiling limiter preserving warmth without harsh digital clipping. */
    fun softLimit(sample: Float, ceiling: Float = 0.944f, kneeStart: Float = 0.78f): Float {
        val a = abs(sample)
        if (a <= kneeStart) return sample
        val sign = if (sample < 0f) -1f else 1f
        val span = (ceiling - kneeStart).coerceAtLeast(0.05f)
        val compressed = kneeStart + span * tanh(((a - kneeStart) / span).toDouble()).toFloat()
        return sign * minOf(compressed, ceiling)
    }

    /** Suppress unused-import warning when referenced from tests. */
    fun rmsDb(samples: FloatArray): Float {
        if (samples.isEmpty()) return -120f
        var sum = 0.0
        for (s in samples) sum += s.toDouble() * s.toDouble()
        val rms = sqrt(sum / samples.size)
        return if (rms <= 1e-6) -120f else (20.0 * log10(rms)).toFloat()
    }
}
