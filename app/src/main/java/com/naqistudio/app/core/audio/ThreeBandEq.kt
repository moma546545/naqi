package com.naqistudio.app.core.audio

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure-Kotlin 3-band mastering equalizer (`Bass` 120 Hz low-shelf, `Mid` 1 kHz peak, `Air` 8 kHz high-shelf)
 * plus optional gentle compression parameters for vocals/podcasts/music exports.
 */
data class EqSettings(
    val bassDb: Float = 0f,
    val midDb: Float = 0f,
    val airDb: Float = 0f
) {
    val isFlat: Boolean get() = kotlin.math.abs(bassDb) < 0.05f && kotlin.math.abs(midDb) < 0.05f && kotlin.math.abs(airDb) < 0.05f
}

enum class MasterTarget(val id: String, val label: String, val targetLufs: Float, val labelEn: String = label) {
    YOUTUBE("youtube", "يوتيوب / ريلز (-14)", -14f, "YouTube / Reels (-14)"),
    PODCAST("podcast", "بودكاست (-16)", -16f, "Podcast (-16)"),
    LOUD("loud", "مرتفع (-9)", -9f, "Loud (-9)");

    fun displayLabel(isEn: Boolean): String = if (isEn) labelEn else label

    companion object {
        fun fromId(id: String): MasterTarget = entries.firstOrNull { it.id == id } ?: YOUTUBE
    }
}

class ThreeBandEq(
    sampleRateHz: Int,
    private val channels: Int,
    settings: EqSettings
) {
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

    private val active = !settings.isFlat
    private val low = Array(channels) { makeLowShelf(sampleRateHz, 120.0, settings.bassDb.toDouble()) }
    private val mid = Array(channels) { makePeaking(sampleRateHz, 1000.0, 0.9, settings.midDb.toDouble()) }
    private val high = Array(channels) { makeHighShelf(sampleRateHz, 8000.0, settings.airDb.toDouble()) }

    fun processInterleavedInPlace(samples: FloatArray, sampleCount: Int = samples.size) {
        if (!active) return
        val frames = sampleCount / channels
        for (f in 0 until frames) {
            val base = f * channels
            for (c in 0 until channels) {
                var x = samples[base + c].toDouble()
                x = low[c].process(x)
                x = mid[c].process(x)
                x = high[c].process(x)
                samples[base + c] = x.toFloat()
            }
        }
    }

    companion object {
        private fun makeLowShelf(sr: Int, freq: Double, gainDb: Double): Biquad {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freq / sr.coerceAtLeast(8000)
            val cosW = cos(w0)
            val sinW = sin(w0)
            val alpha = sinW / 2.0 * sqrt(2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1) + (a - 1) * cosW + twoSqrtAAlpha
            return Biquad(
                b0 = (a * ((a + 1) - (a - 1) * cosW + twoSqrtAAlpha)) / a0,
                b1 = (2 * a * ((a - 1) - (a + 1) * cosW)) / a0,
                b2 = (a * ((a + 1) - (a - 1) * cosW - twoSqrtAAlpha)) / a0,
                a1 = (-2 * ((a - 1) + (a + 1) * cosW)) / a0,
                a2 = ((a + 1) + (a - 1) * cosW - twoSqrtAAlpha) / a0
            )
        }

        private fun makeHighShelf(sr: Int, freq: Double, gainDb: Double): Biquad {
            val a = 10.0.pow(gainDb / 40.0)
            val safeFreq = freq.coerceAtMost(sr * 0.45)
            val w0 = 2.0 * PI * safeFreq / sr.coerceAtLeast(8000)
            val cosW = cos(w0)
            val sinW = sin(w0)
            val alpha = sinW / 2.0 * sqrt(2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha
            val a0 = (a + 1) - (a - 1) * cosW + twoSqrtAAlpha
            return Biquad(
                b0 = (a * ((a + 1) + (a - 1) * cosW + twoSqrtAAlpha)) / a0,
                b1 = (-2 * a * ((a - 1) + (a + 1) * cosW)) / a0,
                b2 = (a * ((a + 1) + (a - 1) * cosW - twoSqrtAAlpha)) / a0,
                a1 = (2 * ((a - 1) - (a + 1) * cosW)) / a0,
                a2 = ((a + 1) - (a - 1) * cosW - twoSqrtAAlpha) / a0
            )
        }

        private fun makePeaking(sr: Int, freq: Double, q: Double, gainDb: Double): Biquad {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * freq / sr.coerceAtLeast(8000)
            val cosW = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha / a
            return Biquad(
                b0 = (1.0 + alpha * a) / a0,
                b1 = (-2.0 * cosW) / a0,
                b2 = (1.0 - alpha * a) / a0,
                a1 = (-2.0 * cosW) / a0,
                a2 = (1.0 - alpha / a) / a0
            )
        }
    }
}
