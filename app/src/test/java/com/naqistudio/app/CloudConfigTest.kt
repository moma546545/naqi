package com.naqistudio.app

import com.naqistudio.app.ml.cloud.CloudConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudConfigTest {

    @Test
    fun normalizesServerUrlTrailingSlashes() {
        assertEquals(
            "https://example.trycloudflare.com",
            CloudConfig.normalizeServerUrl("  https://example.trycloudflare.com///  ")
        )
        assertTrue(CloudConfig(serverUrl = "https://example.trycloudflare.com/").isConfigured)
        assertFalse(CloudConfig(serverUrl = "not-a-url").isConfigured)
    }

    @Test
    fun includesMdx23cAndBsRoformer() {
        val ids = CloudConfig.supportedModels.map { it.id }
        assertTrue(ids.contains("mdx23c_instvoc_hq"))
        assertTrue(ids.contains("bs_roformer_317"))
        assertTrue(ids.contains("inst_hq_5"))
    }
}
