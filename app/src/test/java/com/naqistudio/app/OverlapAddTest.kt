package com.naqistudio.app

import com.naqistudio.app.core.dsp.ChunkPlanner
import com.naqistudio.app.core.dsp.OverlapAddAccumulator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlapAddTest {

    @Test
    fun planStartsAlwaysCoversTailFrame() {
        val total = 1000
        val chunk = 300
        val starts = ChunkPlanner.planStarts(total, chunk, overlapRatio = 0.25f)
        assertTrue(starts.isNotEmpty())
        assertEquals(0, starts.first())
        assertEquals(total - chunk, starts.last())
    }

    @Test
    fun constantSignalReconstructsSmoothlyWithoutClicks() {
        val totalFrames = 1000
        val chunkFrames = 256
        val channels = 2
        val starts = ChunkPlanner.planStarts(totalFrames, chunkFrames, overlapRatio = 0.5f)
        val acc = OverlapAddAccumulator(totalFrames, channels, chunkFrames)
        val constantChunk = FloatArray(chunkFrames * channels) { 0.42f }

        for (start in starts) {
            acc.addChunk(start, constantChunk)
        }
        val out = acc.normalize()
        assertEquals(totalFrames * channels, out.size)
        for (sample in out) {
            assertEquals(0.42f, sample, 1e-4f)
        }
    }
}
