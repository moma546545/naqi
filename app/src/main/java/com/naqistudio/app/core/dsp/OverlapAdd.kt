package com.naqistudio.app.core.dsp

import kotlin.math.PI
import kotlin.math.cos

/**
 * Chunk planning and Hann-windowed overlap-add utilities.
 * Ensures full audio coverage (including the final tail segment) and smooth
 * boundary transitions without audible clicks/pops.
 */
object ChunkPlanner {

    fun planStarts(totalFrames: Int, chunkFrames: Int, overlapRatio: Float): List<Int> {
        require(totalFrames >= 0) { "totalFrames must be >= 0" }
        require(chunkFrames > 0) { "chunkFrames must be > 0" }
        require(overlapRatio in 0f..<1f) { "overlapRatio must be in [0, 1)" }

        if (totalFrames == 0) return emptyList()
        if (totalFrames <= chunkFrames) return listOf(0)

        val step = maxOf(1, (chunkFrames * (1f - overlapRatio)).toInt())
        val starts = mutableListOf<Int>()
        var pos = 0
        while (pos + chunkFrames < totalFrames) {
            starts.add(pos)
            pos += step
        }
        val tailStart = totalFrames - chunkFrames
        if (starts.isEmpty() || starts.last() != tailStart) {
            starts.add(tailStart)
        }
        return starts
    }

    /** Symmetric Hann fade window avoiding exact zero endpoints when normalizing overlap weights. */
    fun hannFadeWindow(size: Int): FloatArray {
        require(size > 0) { "size must be > 0" }
        if (size == 1) return floatArrayOf(1f)
        return FloatArray(size) { i ->
            val w = 0.5 * (1.0 - cos(2.0 * PI * i / (size - 1)))
            w.toFloat().coerceAtLeast(1e-4f)
        }
    }
}

class OverlapAddAccumulator(
    private val totalFrames: Int,
    private val channels: Int,
    private val chunkFrames: Int
) {
    private val accum = FloatArray(totalFrames * channels)
    private val weights = FloatArray(totalFrames)
    private val window = ChunkPlanner.hannFadeWindow(chunkFrames)

    fun addChunk(startFrame: Int, interleavedChunk: FloatArray) {
        val validFrames = minOf(chunkFrames, totalFrames - startFrame)
        if (validFrames <= 0) return
        for (f in 0 until validFrames) {
            val w = window[f]
            val dstFrame = startFrame + f
            weights[dstFrame] += w
            val dstBase = dstFrame * channels
            val srcBase = f * channels
            for (ch in 0 until channels) {
                accum[dstBase + ch] += interleavedChunk[srcBase + ch] * w
            }
        }
    }

    fun normalize(): FloatArray {
        val out = FloatArray(accum.size)
        for (f in 0 until totalFrames) {
            val inv = 1f / weights[f].coerceAtLeast(1e-8f)
            val base = f * channels
            for (ch in 0 until channels) {
                out[base + ch] = accum[base + ch] * inv
            }
        }
        return out
    }
}
