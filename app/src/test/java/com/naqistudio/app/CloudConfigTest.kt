package com.naqistudio.app

import com.naqistudio.app.ml.cloud.CloudConfig
import com.naqistudio.app.ml.cloud.CloudPreset
import com.naqistudio.app.ml.cloud.CloudQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
        assertTrue(ids.contains("mel_band_roformer"))
        assertTrue(ids.contains("bs_roformer_317"))
        assertTrue(ids.contains("karaoke_becruily"))
        assertTrue(ids.contains("inst_hq_5"))
        assertEquals(CloudPreset.ENSEMBLE, CloudPreset.fromId("ensemble"))
    }

    @Test
    fun parsesValidAndRejectsInvalidQrPairingPayloads() {
        val ok = CloudConfig.parseQrPayload("""{"url":"https://demo-tunnel.trycloudflare.com/","token":"abc123XYZ"}""")
        assertNotNull(ok)
        assertEquals("https://demo-tunnel.trycloudflare.com", ok!!.first)
        assertEquals("abc123XYZ", ok.second)

        assertNull(CloudConfig.parseQrPayload("not json at all"))
        assertNull(CloudConfig.parseQrPayload("""{"url":"ftp://bad","token":"abc"}"""))
        assertNull(CloudConfig.parseQrPayload("""{"url":"https://ok.trycloudflare.com","token":""}"""))
    }

    @Test
    fun resolvesPresetsAndQualitiesWithSafeFallbacks() {
        assertEquals(CloudPreset.ACAPELLA, CloudPreset.fromId("acapella"))
        assertEquals(CloudPreset.STEMS4, CloudPreset.fromId("stems4"))
        assertEquals(CloudPreset.STANDARD, CloudPreset.fromId("unknown"))

        assertEquals(CloudQuality.FAST, CloudQuality.fromId("fast"))
        assertEquals(CloudQuality.QUALITY, CloudQuality.fromId("quality"))
        assertEquals(CloudQuality.BALANCED, CloudQuality.fromId("unknown"))

        assertEquals(com.naqistudio.app.ml.cloud.CloudOutputFormat.FLAC, com.naqistudio.app.ml.cloud.CloudOutputFormat.fromId("flac"))
        assertEquals(com.naqistudio.app.ml.cloud.CloudOutputFormat.OGG, com.naqistudio.app.ml.cloud.CloudOutputFormat.fromId("ogg"))
        assertEquals(com.naqistudio.app.ml.cloud.CloudOutputFormat.WAV, com.naqistudio.app.ml.cloud.CloudOutputFormat.fromId("wav"))
        assertEquals(com.naqistudio.app.ml.cloud.CloudOutputFormat.MP3, com.naqistudio.app.ml.cloud.CloudOutputFormat.fromId("nope"))

        assertEquals(com.naqistudio.app.ml.cloud.CloudKeepMode.VOCALS, com.naqistudio.app.ml.cloud.CloudKeepMode.fromId("vocals"))
        assertEquals(com.naqistudio.app.ml.cloud.CloudKeepMode.INSTRUMENTAL, com.naqistudio.app.ml.cloud.CloudKeepMode.fromId("instrumental"))
        assertEquals(com.naqistudio.app.ml.cloud.CloudKeepMode.BOTH, com.naqistudio.app.ml.cloud.CloudKeepMode.fromId("bad"))
    }

    @Test
    fun resolvesAppLanguageAndAccentSettings() {
        assertTrue(com.naqistudio.app.data.AppLanguage.EN.resolveIsEnglish())
        assertFalse(com.naqistudio.app.data.AppLanguage.AR.resolveIsEnglish())
        assertEquals(com.naqistudio.app.data.AppAccent.EMERALD, com.naqistudio.app.data.AppAccent.fromId("emerald"))
        assertEquals(com.naqistudio.app.data.AppAccent.CYAN, com.naqistudio.app.data.AppAccent.fromId("unknown"))
        assertTrue(com.naqistudio.app.data.AppSettings(languageId = "en").isEnglish)
    }
}
