package com.naqistudio.app

import com.naqistudio.app.core.audio.Resampler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class ResamplerTest {

    @Test
    fun identitySampleRateReturnsExactCopy() {
        val input = floatArrayOf(0.1f, -0.2f, 0.3f, -0.4f)
        val out = Resampler.resampleInterleaved(input, channels = 2, sourceSampleRate = 44100, targetSampleRate = 44100)
        assertEquals(input.size, out.size)
        for (i in input.indices) assertEquals(input[i], out[i], 1e-6f)
    }

    @Test
    fun downsamples44100To16000ForSileroVadWithExpectedLengthAndFiniteValues() {
        val frames = 4410 // 0.1s
        val stereo = FloatArray(frames * 2) { i ->
            val frame = i / 2
            sin(2.0 * PI * 440.0 * frame / 44100.0).toFloat() * 0.5f
        }
        val out = Resampler.resampleInterleaved(stereo, channels = 2, sourceSampleRate = 44100, targetSampleRate = 16000)
        val outFrames = out.size / 2
        assertTrue("Expected ~1600 frames, got $outFrames", outFrames in 1598..1602)
        assertTrue(out.all { it.isFinite() })
    }

    @Test
    fun upsamples44100To48000Cleanly() {
        val frames = 4410
        val mono = FloatArray(frames) { i -> sin(2.0 * PI * 220.0 * i / 44100.0).toFloat() }
        val out = Resampler.resampleInterleaved(mono, channels = 1, sourceSampleRate = 44100, targetSampleRate = 48000)
        assertTrue("Expected ~4800 frames, got ${out.size}", out.size in 4798..4802)
        assertTrue(out.all { it.isFinite() })
    }
}
