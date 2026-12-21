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
}
