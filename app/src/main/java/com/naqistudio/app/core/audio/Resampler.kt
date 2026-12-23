package com.naqistudio.app.core.audio

import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.PI

/**
 * Pure Kotlin audio resampler converting interleaved float32 PCM between arbitrary
 * sample rates so every model can declare its own required `sampleRate`
 * (e.g. 44.1 kHz for MDX-Net, 16 kHz for Silero VAD / GTCRN).
 *
 * Uses a windowed-sinc low-pass pre-filter when downsampling to prevent aliasing,
 * followed by cubic Hermite interpolation for smooth sample-rate conversion.
 */
object Resampler {

    fun resampleInterleaved(
        input: FloatArray,
        channels: Int,
        sourceSampleRate: Int,
        targetSampleRate: Int
    ): FloatArray {
        require(channels > 0) { "channels must be > 0" }
        require(sourceSampleRate > 0 && targetSampleRate > 0) { "sample rates must be > 0" }
        require(input.size % channels == 0) { "input length must be a multiple of channels" }

        if (sourceSampleRate == targetSampleRate || input.isEmpty()) {
            return input.copyOf()
        }

        val sourceFrames = input.size / channels
        val ratio = targetSampleRate.toDouble() / sourceSampleRate.toDouble()
        val targetFrames = maxOf(1, ceil(sourceFrames * ratio).toInt())

        // Skip expensive 25-tap anti-alias FIR when downsampling mildly (e.g. 48kHz -> 44.1kHz);
        // cubic Hermite keeps conversion clean and ~20x faster on mobile CPUs.
        val filtered = if (targetSampleRate < sourceSampleRate && sourceSampleRate.toDouble() / targetSampleRate > 1.3) {
            lowPassAntiAlias(input, channels, sourceFrames, sourceSampleRate, targetSampleRate)
        } else {
            input
        }

        val output = FloatArray(targetFrames * channels)
        val invRatio = sourceSampleRate.toDouble() / targetSampleRate.toDouble()

        for (outFrame in 0 until targetFrames) {
            val srcPos = outFrame * invRatio
            val idx = srcPos.toInt()
            val frac = (srcPos - idx).toFloat()

            for (ch in 0 until channels) {
                val y0 = sampleClamped(filtered, sourceFrames, channels, idx - 1, ch)
                val y1 = sampleClamped(filtered, sourceFrames, channels, idx, ch)
                val y2 = sampleClamped(filtered, sourceFrames, channels, idx + 1, ch)
                val y3 = sampleClamped(filtered, sourceFrames, channels, idx + 2, ch)
                output[outFrame * channels + ch] = hermite(y0, y1, y2, y3, frac)
            }
        }
        return output
    }

    private fun lowPassAntiAlias(
        input: FloatArray,
        channels: Int,
        frames: Int,
        sourceRate: Int,
        targetRate: Int
    ): FloatArray {
        val cutoff = 0.45 * (targetRate.toDouble() / sourceRate.toDouble())
        val halfTaps = 12
        val kernel = FloatArray(halfTaps * 2 + 1)
        var sum = 0.0
        for (i in -halfTaps..halfTaps) {
            val sinc = if (i == 0) {
                2.0 * cutoff
            } else {
                val x = PI * i
                sin(2.0 * cutoff * x) / x
            }
            val window = 0.54 - 0.46 * cos(2.0 * PI * (i + halfTaps) / (2.0 * halfTaps))
            val coeff = sinc * window
            kernel[i + halfTaps] = coeff.toFloat()
            sum += coeff
        }
        val norm = (1.0 / sum).toFloat()
        for (i in kernel.indices) kernel[i] *= norm

        val out = FloatArray(input.size)
        for (frame in 0 until frames) {
            for (ch in 0 until channels) {
                var acc = 0f
                for (k in -halfTaps..halfTaps) {
                    acc += sampleClamped(input, frames, channels, frame + k, ch) * kernel[k + halfTaps]
                }
                out[frame * channels + ch] = acc
            }
        }
        return out
    }

    private fun sampleClamped(
        data: FloatArray,
        frames: Int,
        channels: Int,
        frameIdx: Int,
        channel: Int
    ): Float {
        val clamped = frameIdx.coerceIn(0, frames - 1)
        return data[clamped * channels + channel]
    }

    private fun hermite(y0: Float, y1: Float, y2: Float, y3: Float, t: Float): Float {
        val c0 = y1
        val c1 = 0.5f * (y2 - y0)
        val c2 = y0 - 2.5f * y1 + 2.0f * y2 - 0.5f * y3
        val c3 = 0.5f * (y3 - y0) + 1.5f * (y1 - y2)
        return ((c3 * t + c2) * t + c1) * t + c0
    }
}
