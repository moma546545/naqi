package com.naqistudio.app

import com.naqistudio.app.ml.model.ModelRole
import com.naqistudio.app.ml.model.ModelSpec
import com.naqistudio.app.ml.model.PinnedModelRegistry
import com.naqistudio.app.ml.model.PrimaryStem
import com.naqistudio.app.ml.model.ModelPrecision
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelSpecTest {

    @Test
    fun gtcrnIsClassifiedAsSpeechEnhancementNotVocalSeparation() {
        val gtcrn = PinnedModelRegistry.catalog.first { it.id == "gtcrn_denoise" }
        assertEquals(ModelRole.SPEECH_ENHANCEMENT, gtcrn.role)
    }

    @Test
    fun sileroVadUses16kSampleRateAndVerifiedMitLicense() {
        val silero = PinnedModelRegistry.catalog.first { it.id == "silero_vad_16k" }
        assertEquals(ModelRole.VAD, silero.role)
        assertEquals(16000, silero.sampleRate)
        assertTrue(silero.licenseVerified)
    }

    @Test
    fun floatingMainUrlIsRejectedByDownloadReadyGuard() {
        val spec = ModelSpec(
            id = "test_model",
            version = "1",
            displayName = "Test",
            role = ModelRole.VOCAL_SEPARATION,
            sampleRate = 44100,
            inputShape = listOf(1, 4, 3072, 256),
            outputShape = listOf(1, 4, 3072, 256),
            normalization = "test",
            chunkFrames = 256,
            overlapRatio = 0.25f,
            primaryStem = PrimaryStem.VOCALS,
            precision = ModelPrecision.FP32,
            pinnedUrl = "https://example.com/repo/resolve/main/model.onnx",
            sha256 = "a".repeat(64),
            license = "MIT",
            licenseVerified = true
        )
        assertFalse(spec.isDownloadReady)
    }
}
