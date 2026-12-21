package com.naqistudio.app

import com.naqistudio.app.core.dsp.RealFftEngine
import com.naqistudio.app.core.dsp.StftProcessor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure-Kotlin real DFT used exclusively inside JVM unit tests so StftProcessor
 * round-trip accuracy is verified on CI without requiring the Android `.so` library.
 */
private class NaiveRealDft(override val nFft: Int) : RealFftEngine {
    override fun forward(timeIn: FloatArray, realOut: FloatArray, imagOut: FloatArray) {
        val bins = nFft / 2 + 1
        for (k in 0 until bins) {
            var re = 0.0
            var im = 0.0
            val wBase = -2.0 * PI * k / nFft
            for (n in 0 until nFft) {
                val angle = wBase * n
                re += timeIn[n] * cos(angle)
                im += timeIn[n] * sin(angle)
            }
            realOut[k] = re.toFloat()
            imagOut[k] = im.toFloat()
        }
    }

    override fun inverse(realIn: FloatArray, imagIn: FloatArray, timeOut: FloatArray) {
        val bins = nFft / 2 + 1
        for (n in 0 until nFft) {
            var sum = realIn[0].toDouble()
            val nyquist = bins - 1
            if (nFft % 2 == 0) {
                sum += realIn[nyquist] * cos(PI * n)
            }
            val wBase = 2.0 * PI * n / nFft
            val upper = if (nFft % 2 == 0) nyquist - 1 else nyquist
            for (k in 1..upper) {
                val angle = wBase * k
                sum += 2.0 * (realIn[k] * cos(angle) - imagIn[k] * sin(angle))
            }
            timeOut[n] = (sum / nFft).toFloat()
        }
    }

    override fun close() = Unit
}

class StftProcessorTest {

    @Test
    fun fullBandStftRoundTripReconstructsStereoWaveform() {
        val nFft = 64
        val hop = 16
        val dimF = nFft / 2 + 1 // full band
        val dimT = 17
        val chunkFrames = hop * (dimT - 1)

        val signal = FloatArray(chunkFrames * 2) { i ->
            val frame = i / 2
            val ch = i % 2
            if (ch == 0) {
                (0.6 * sin(2.0 * PI * 3.0 * frame / chunkFrames)).toFloat()
            } else {
                (0.4 * cos(2.0 * PI * 5.0 * frame / chunkFrames)).toFloat()
            }
        }

        val stft = StftProcessor(NaiveRealDft(nFft), hopLength = hop, dimF = dimF, dimT = dimT)
        val spec = stft.stftStereo(signal, chunkFrames)
        assertEquals(4 * dimF * dimT, spec.size)

        val rec = stft.istftStereo(spec, chunkFrames)
        assertEquals(signal.size, rec.size)

        // Verify interior samples closely match original input.
        var maxErr = 0f
        for (f in 16 until chunkFrames - 16) {
            for (ch in 0 until 2) {
                val err = abs(signal[f * 2 + ch] - rec[f * 2 + ch])
                if (err > maxErr) maxErr = err
            }
        }
        assertTrue("Max STFT round-trip error too high: $maxErr", maxErr < 1e-3f)
    }
}
