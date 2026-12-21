package com.naqistudio.app.ml.model

/**
 * Phase 0 / Phase 1 model catalog.
 *
 * IMPORTANT: No fake hashes or floating `main` URLs are placed here.
 * Run Phase 0 evaluation (`docs/PHASE0_EVALUATION.md`) to fill verified
 * `pinnedUrl`, `sha256`, exact ONNX `inputShape`/`outputShape`, and `licenseVerified`.
 * Users can already import local `.onnx` files in Model Manager to inspect SHA-256.
 */
object PinnedModelRegistry {

    val catalog: List<ModelSpec> = listOf(
        ModelSpec(
            id = "uvr_mdx_net_voc_ft",
            version = "uvr-local-verified-2026-12",
            displayName = "UVR-MDX-NET-Voc_FT",
            role = ModelRole.VOCAL_SEPARATION,
            sampleRate = 44100,
            inputShape = listOf(1, 4, 3072, 256),
            outputShape = listOf(1, 4, 3072, 256),
            normalization = "stft_complex_channels_compensate",
            chunkFrames = 256,
            overlapRatio = 0.25f,
            nFft = 7680,
            hopLength = 1024,
            dimF = 3072,
            compensate = 1.021f,
            primaryStem = PrimaryStem.VOCALS,
            precision = ModelPrecision.FP32,
            pinnedUrl = null,
            sha256 = "534b2070fcc7df514b13ef660dc8cbb328679c2374d04354a5c42bb14ecce111",
            license = "Pending independent weights audit",
            licenseVerified = false,
            notes = "مُتحقق منه محلياً من UVR5 (63.67 MB | nFFT=7680 | dimF=3072 | dimT=256 | compensate=1.021). يحتاج تدقيق ترخيص ورابط مثبّت إن أُتيح للتحميل."
        ),
        ModelSpec(
            id = "uvr_mdx_net_inst_hq_5",
            version = "uvr-local-verified-2026-12",
            displayName = "UVR-MDX-NET-Inst_HQ_5",
            role = ModelRole.VOCAL_SEPARATION,
            sampleRate = 44100,
            inputShape = listOf(1, 4, 2560, 256),
            outputShape = listOf(1, 4, 2560, 256),
            normalization = "stft_complex_channels_compensate",
            chunkFrames = 256,
            overlapRatio = 0.25f,
            nFft = 5120,
            hopLength = 1024,
            dimF = 2560,
            compensate = 1.01f,
            primaryStem = PrimaryStem.INSTRUMENTAL,
            precision = ModelPrecision.FP32,
            pinnedUrl = null,
            sha256 = "811cb24095d865763752310848b7ec86aeede0626cb05749ab35350e46897000",
            license = "Pending independent weights audit",
            licenseVerified = false,
            notes = "مُتحقق منه محلياً من UVR5 (56.34 MB | nFFT=5120 | dimF=2560 | dimT=256 | compensate=1.01). أخف حجماً وأقل تكلفة حسابية — مرشح ممتاز للموبايل!"
        ),
        ModelSpec(
            id = "kim_vocal_2",
            version = "uvr-local-verified-2026-12",
            displayName = "Kim_Vocal_2",
            role = ModelRole.VOCAL_SEPARATION,
            sampleRate = 44100,
            inputShape = listOf(1, 4, 3072, 256),
            outputShape = listOf(1, 4, 3072, 256),
            normalization = "stft_complex_channels_compensate",
            chunkFrames = 256,
            overlapRatio = 0.25f,
            nFft = 7680,
            hopLength = 1024,
            dimF = 3072,
            compensate = 1.009f,
            primaryStem = PrimaryStem.VOCALS,
            precision = ModelPrecision.FP32,
            pinnedUrl = null,
            sha256 = "ce74ef3b6a6024ce44211a07be9cf8bc6d87728cc852a68ab34eb8e58cde9c8b",
            license = "Pending independent weights audit",
            licenseVerified = false,
            notes = "مُتحقق منه محلياً من UVR5 (63.67 MB | nFFT=7680 | dimF=3072 | dimT=256 | compensate=1.009)."
        ),
        ModelSpec(
            id = "silero_vad_16k",
            version = "pending-tag-pin",
            displayName = "Silero VAD (16kHz)",
            role = ModelRole.VAD,
            sampleRate = 16000,
            inputShape = listOf(1, 512),
            outputShape = listOf(1, 1),
            normalization = "pcm_float32_mono_16k",
            chunkFrames = 512,
            overlapRatio = 0.0f,
            primaryStem = PrimaryStem.SPEECH,
            precision = ModelPrecision.FP32,
            pinnedUrl = null,
            sha256 = null,
            license = "MIT (snakers4/silero-vad)",
            licenseVerified = true,
            notes = "يُستخدم في Phase 4 داخل Smart Gap Remover لوضع الكلام والفيديو (يحتاج Resampler إلى 16kHz)."
        ),
        ModelSpec(
            id = "gtcrn_denoise",
            version = "phase6-optional",
            displayName = "GTCRN (Speech Enhancement)",
            role = ModelRole.SPEECH_ENHANCEMENT,
            sampleRate = 16000,
            inputShape = listOf(1, 257, 1, 2),
            outputShape = listOf(1, 257, 1, 2),
            normalization = "stft_16k_mono",
            chunkFrames = 256,
            overlapRatio = 0.5f,
            primaryStem = PrimaryStem.SPEECH,
            precision = ModelPrecision.FP32,
            pinnedUrl = null,
            sha256 = null,
            license = "Pending independent audit",
            licenseVerified = false,
            isExperimental = true,
            notes = "مهم: لتحسين الكلام وتقليل الضوضاء فقط — ليس موديل فصل صوت المغني عن الموسيقى."
        ),
        ModelSpec(
            id = "mdx23c_instvoc_hq_exp",
            version = "phase6-experimental",
            displayName = "MDX23C-InstVoc HQ (تجريبي)",
            role = ModelRole.VOCAL_SEPARATION,
            sampleRate = 44100,
            inputShape = listOf(),
            outputShape = listOf(),
            normalization = "full_band_8k_fft",
            chunkFrames = 0,
            overlapRatio = 0.25f,
            nFft = 8192,
            primaryStem = PrimaryStem.VOCALS,
            precision = ModelPrecision.FP16,
            pinnedUrl = null,
            sha256 = null,
            license = "Pending independent weights audit",
            licenseVerified = false,
            isExperimental = true,
            notes = "المرجع الذي اختبرته سابقاً. مؤجل إلى Phase 6 بعد تثبيت محرك MDX-Net أساسي واحد واختباره على الهاتف."
        )
    )
}
