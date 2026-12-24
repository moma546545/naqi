package com.naqistudio.app

import com.naqistudio.app.core.audio.AudioGainUtils
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioGainUtilsTest {

    @Test
    fun reducesHotPeakFromPhase0FindingToPreventPcm16Clipping() {
        // Peak 1.154f was observed on `mosafer_20s.wav` during Phase 0 testing.
        val gain = AudioGainUtils.computeHeadroomGain(measuredPeak = 1.154f, targetPeak = 0.944f)
        assertTrue(gain < 1.0f)
        assertEquals(0.944f, 1.154f * gain, 1e-4f)
    }

    @Test
    fun leavesSafeTracksUntouched() {
        assertEquals(1.0f, AudioGainUtils.computeHeadroomGain(0.80f), 1e-6f)
    }

    @Test
    fun rmsNormalizeCapsGainAtPeakCeilingAndClearsTempDir() {
        val capped = AudioGainUtils.computeRmsNormalizeGain(measuredRmsDb = -20f, measuredPeak = 0.8f, targetRmsDb = -14f, maxPeak = 0.944f)
        assertEquals(0.944f / 0.8f, capped, 1e-4f)

        val tmp = java.nio.file.Files.createTempDirectory("naqi_cache_test").toFile()
        try {
            val f = java.io.File(tmp, "blob.bin")
            f.writeBytes(ByteArray(2048))
            assertEquals(2048L, AudioGainUtils.folderSizeBytes(tmp))
            val freed = AudioGainUtils.clearDirectoryContents(tmp)
            assertEquals(2048L, freed)
            assertEquals(0L, AudioGainUtils.folderSizeBytes(tmp))
            assertTrue(tmp.exists())
        } finally {
            tmp.deleteRecursively()
        }
    }

    @Test
    fun wav24BitRoundTripsThroughHeaderAndRmsMeasurement() {
        val wav24 = java.io.File.createTempFile("naqi_24b_", ".wav")
        try {
            val sr = 16000
            val samples = FloatArray(sr * 2) { 0.5f }
            com.naqistudio.app.core.audio.WavWriter(wav24, sr, 2, com.naqistudio.app.core.audio.WavWriter.Format.PCM_24).use {
                it.writeSamples(samples)
            }
            val hdr = AudioGainUtils.readWavHeader(wav24)
            assertEquals(24, hdr.bitsPerSample)
            assertEquals(1, hdr.audioFormat)
            val (_, peak) = AudioGainUtils.measureWavRmsAndPeak(wav24)
            assertEquals(0.5f, peak, 1e-3f)
        } finally {
            wav24.delete()
        }
    }
}
