package com.naqistudio.app

import com.naqistudio.app.ml.cloud.CloudConfig
import com.naqistudio.app.ml.ort.SeparationPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudConfigAndPresetTest {

    @Test
    fun normalizesServerUrlTrailingSlashes() {
        assertEquals(
            "https://example.modal.run",
            CloudConfig.normalizeServerUrl("  https://example.modal.run///  ")
        )
        assertTrue(CloudConfig(serverUrl = "https://example.modal.run/").isConfigured)
        assertFalse(CloudConfig(serverUrl = "not-a-url").isConfigured)
    }

    @Test
    fun separationPresetsAreOrderedFastToQuality() {
        assertTrue(SeparationPreset.FAST.overlapRatio < SeparationPreset.BALANCED.overlapRatio)
        assertTrue(SeparationPreset.BALANCED.overlapRatio < SeparationPreset.QUALITY.overlapRatio)
    }
}
