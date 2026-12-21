package com.naqistudio.app.core.dsp

import kotlin.math.PI
import kotlin.math.cos

/**
 * Stereo complex-as-channels STFT / iSTFT matching UVR MDX-Net & `tools/phase0_eval.py`.
 *
 * Tensor layout: `[1, 4, dimF, dimT]` flattened row-major as:
 *   channel 0: Left real
 *   channel 1: Left imag
 *   channel 2: Right real
 *   channel 3: Right imag
 */
class StftProcessor(
    private val fft: RealFftEngine,
    private val hopLength: Int,
    private val dimF: Int,
    private val dimT: Int
) {
    private val nFft = fft.nFft
    private val bins = fft.bins
    private val pad = nFft / 2
    private val window = periodicHannWindow(nFft)
    private val winSq = FloatArray(nFft) { window[it] * window[it] }

    private val frameBuf = FloatArray(nFft)
    private val realBuf = FloatArray(bins)
    private val imagBuf = FloatArray(bins)

    init {
        require(hopLength > 0) { "hopLength must be > 0" }
        require(dimF in 1..bins) { "dimF=$dimF must be in 1..$bins" }
        require(dimT > 0) { "dimT must be > 0" }
    }

    /**
     * Transforms stereo interleaved chunk `[chunkFrames * 2]` (where `chunkFrames = hopLength * (dimT - 1)`)
     * into flattened `[4 * dimF * dimT]` complex-as-channels spectrogram.
     */
    fun stftStereo(interleavedStereo: FloatArray, chunkFrames: Int): FloatArray {
        val paddedLen = chunkFrames + 2 * pad
        val out = FloatArray(4 * dimF * dimT)
        val channelStride = dimF * dimT

        for (ch in 0 until 2) {
            val reBase = (ch * 2) * channelStride
            val imBase = (ch * 2 + 1) * channelStride
            for (t in 0 until dimT) {
                val frameStart = t * hopLength
                if (frameStart + nFft > paddedLen) break

                for (i in 0 until nFft) {
                    val sampleIdx = reflectIndex(frameStart + i - pad, chunkFrames)
                    frameBuf[i] = interleavedStereo[sampleIdx * 2 + ch] * window[i]
                }

                fft.forward(frameBuf, realBuf, imagBuf)

                for (f in 0 until dimF) {
                    val idx = f * dimT + t
                    out[reBase + idx] = realBuf[f]
                    out[imBase + idx] = imagBuf[f]
                }
            }
        }
        return out
    }

    /**
     * Reconstructs stereo interleaved waveform `[targetFrames * 2]` from flattened
     * `[4 * dimF * dimT]` complex-as-channels spectrogram.
     */
    fun istftStereo(specCac: FloatArray, targetFrames: Int): FloatArray {
        val outLen = (dimT - 1) * hopLength + nFft
        val left = FloatArray(outLen)
        val right = FloatArray(outLen)
        val winSum = FloatArray(outLen)
        val channelStride = dimF * dimT

        for (ch in 0 until 2) {
            val reBase = (ch * 2) * channelStride
            val imBase = (ch * 2 + 1) * channelStride
            val dst = if (ch == 0) left else right

            for (t in 0 until dimT) {
                realBuf.fill(0f)
                imagBuf.fill(0f)
                for (f in 0 until dimF) {
                    val idx = f * dimT + t
                    realBuf[f] = specCac[reBase + idx]
                    imagBuf[f] = specCac[imBase + idx]
                }
                fft.inverse(realBuf, imagBuf, frameBuf)

                val start = t * hopLength
                for (i in 0 until nFft) {
                    dst[start + i] += frameBuf[i] * window[i]
                    if (ch == 0) winSum[start + i] += winSq[i]
                }
            }
        }

        val interleaved = FloatArray(targetFrames * 2)
        for (i in 0 until targetFrames) {
            val srcIdx = pad + i
            val norm = 1f / winSum[srcIdx].coerceAtLeast(1e-8f)
            interleaved[i * 2] = left[srcIdx] * norm
            interleaved[i * 2 + 1] = right[srcIdx] * norm
        }
        return interleaved
    }

    private fun reflectIndex(index: Int, length: Int): Int {
        if (length <= 1) return 0
        var i = index
        val max = length - 1
        while (i < 0 || i > max) {
            if (i < 0) i = -i
            if (i > max) i = 2 * max - i
        }
        return i
    }

    companion object {
        /** Periodic Hann window matching `np.hanning(n_fft + 1)[:-1]`. */
        fun periodicHannWindow(nFft: Int): FloatArray {
            return FloatArray(nFft) { i ->
                (0.5 * (1.0 - cos(2.0 * PI * i / nFft))).toFloat()
            }
        }
    }
}
