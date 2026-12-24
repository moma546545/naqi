package com.naqistudio.app.ml.vad

import kotlin.math.log10
import kotlin.math.sqrt

/**
 * Pure-Kotlin RMS energy detector with hysteresis (`openDb` / `closeDb`),
 * breath preservation, padding, and minimum-gap filtering.
 * Runs instantaneously on the isolated `Vocals` stem returned by the GPU server.
 */
object RmsEnergyDetector {

    fun computeFrameDb(
        interleavedSamples: FloatArray,
        channels: Int,
        sampleRateHz: Int,
        frameMs: Int = 20
    ): FloatArray {
        require(channels > 0 && sampleRateHz > 0 && frameMs > 0)
        val totalFrames = interleavedSamples.size / channels
        val windowFrames = maxOf(1, (sampleRateHz * frameMs) / 1000)
        val numWindows = maxOf(1, (totalFrames + windowFrames - 1) / windowFrames)
        val dbs = FloatArray(numWindows)

        for (w in 0 until numWindows) {
            val start = w * windowFrames
            val end = minOf(totalFrames, start + windowFrames)
            val count = end - start
            if (count <= 0) {
                dbs[w] = -120f
                continue
            }
            var sumSq = 0.0
            for (f in start until end) {
                var mono = 0.0
                val base = f * channels
                for (ch in 0 until channels) mono += interleavedSamples[base + ch]
                mono /= channels
                sumSq += mono * mono
            }
            val rms = sqrt(sumSq / count)
            dbs[w] = if (rms <= 1e-6) -120f else (20.0 * log10(rms)).toFloat()
        }
        return dbs
    }

    fun detectSegments(
        frameDb: FloatArray,
        frameMs: Int,
        totalDurationMs: Long,
        config: GapDetectorConfig
    ): List<KeepSegment> = detectSegmentsDual(
        vocalsDb = frameDb,
        instDb = null,
        frameMs = frameMs,
        totalDurationMs = totalDurationMs,
        config = config
    )

    /**
     * Dual-stem gap detection: combines `Vocals` hysteresis (`openDb`/`closeDb`) with
     * `vocalsDb - instDb >= config.vocalOverInstMinDb` when music is playing loudly (`instDb > -45 dB`),
     * preventing reverb bleed during loud instrumental solos from fooling the detector.
     */
    fun detectSegmentsDual(
        vocalsDb: FloatArray,
        instDb: FloatArray?,
        frameMs: Int,
        totalDurationMs: Long,
        config: GapDetectorConfig
    ): List<KeepSegment> {
        if (totalDurationMs <= 0L || vocalsDb.isEmpty()) return emptyList()

        val active = BooleanArray(vocalsDb.size)
        var inVoice = false
        val hasInst = config.useDualStemRatio && instDb != null && instDb.isNotEmpty()
        // Adaptive instrumental floor based on track's 90th percentile (avoids fixed -45 dB bias).
        val adaptiveInstFloorDb = if (hasInst) {
            val sorted = instDb!!.copyOf().apply { sort() }
            val p90 = sorted[(sorted.size * 9 / 10).coerceIn(0, sorted.lastIndex)]
            (p90 - 26f).coerceIn(-55f, -30f)
        } else {
            -45f
        }
        val hangoverFrames = maxOf(0, (140 / frameMs.coerceAtLeast(1)))
        var hangoverLeft = 0
        for (i in vocalsDb.indices) {
            val vDb = vocalsDb[i]
            val baseVoice = if (inVoice) vDb >= config.closeDb else vDb >= config.openDb
            val ratioPass = if (hasInst && i < instDb!!.size && instDb[i] > adaptiveInstFloorDb) {
                (vDb - instDb[i]) >= config.vocalOverInstMinDb
            } else {
                true
            }
            val rawSpeech = baseVoice && ratioPass
            if (rawSpeech) {
                inVoice = true
                hangoverLeft = hangoverFrames
            } else if (hangoverLeft > 0) {
                hangoverLeft--
                inVoice = true
            } else {
                inVoice = false
            }
            active[i] = inVoice
        }

        val rawActive = mutableListOf<Pair<Long, Long>>()
        var i = 0
        while (i < active.size) {
            if (!active[i]) {
                i++
                continue
            }
            val startMs = i.toLong() * frameMs
            while (i < active.size && active[i]) i++
            val endMs = minOf(totalDurationMs, i.toLong() * frameMs)
            rawActive.add(startMs to endMs)
        }

        if (rawActive.isEmpty()) {
            val action = if (totalDurationMs >= config.minGapMs) config.defaultGapAction else SegmentAction.KEEP
            return listOf(KeepSegment(0L, totalDurationMs, action))
        }

        val mergedActive = mutableListOf<Pair<Long, Long>>()
        for ((s, e) in rawActive) {
            val paddedStart = (s - config.paddingBeforeMs).coerceAtLeast(0L)
            val paddedEnd = (e + config.paddingAfterMs).coerceAtMost(totalDurationMs)
            if (mergedActive.isEmpty()) {
                mergedActive.add(paddedStart to paddedEnd)
            } else {
                val (prevS, prevE) = mergedActive.last()
                val gap = paddedStart - prevE
                val shouldBridge = gap <= 0L ||
                    (config.preserveBreaths && gap <= config.maxBreathMs) ||
                    gap < config.minGapMs
                if (shouldBridge) {
                    mergedActive[mergedActive.lastIndex] = prevS to maxOf(prevE, paddedEnd)
                } else {
                    mergedActive.add(paddedStart to paddedEnd)
                }
            }
        }

        val segments = mutableListOf<KeepSegment>()
        var cursor = 0L
        for ((s, e) in mergedActive) {
            if (s > cursor) {
                val gapLen = s - cursor
                val action = if (gapLen >= config.minGapMs) config.defaultGapAction else SegmentAction.KEEP
                segments.add(KeepSegment(cursor, s, action))
            }
            segments.add(KeepSegment(s, e, SegmentAction.KEEP))
            cursor = e
        }
        if (cursor < totalDurationMs) {
            val gapLen = totalDurationMs - cursor
            val action = if (gapLen >= config.minGapMs) config.defaultGapAction else SegmentAction.KEEP
            segments.add(KeepSegment(cursor, totalDurationMs, action))
        }

        return coalesceAdjacentKeep(segments)
    }

    private fun coalesceAdjacentKeep(list: List<KeepSegment>): List<KeepSegment> {
        if (list.isEmpty()) return list
        val out = mutableListOf<KeepSegment>()
        for (seg in list) {
            if (seg.durationMs <= 0L) continue
            val last = out.lastOrNull()
            if (last != null && last.action == seg.action && last.endMs == seg.startMs) {
                out[out.lastIndex] = last.copy(endMs = seg.endMs)
            } else {
                out.add(seg)
            }
        }
        return out
    }
}
