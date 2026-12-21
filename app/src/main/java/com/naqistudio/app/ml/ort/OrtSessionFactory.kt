package com.naqistudio.app.ml.ort

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import java.io.File
import java.util.EnumSet

enum class OrtProviderChoice {
    /** Baseline portable CPU execution. */
    CPU,

    /** Recommended starting point to benchmark on Android ARM64 (MediaTek included). */
    XNNPACK,

    /** Optional accelerator test with FP16 relaxation — must be benchmarked per device/model. */
    NNAPI
}

/**
 * Offline speed/quality presets controlling STFT chunk overlap.
 * Lower overlap cuts inference time by ~20-25% while keeping Hann crossfade smooth.
 */
enum class SeparationPreset(val overlapRatio: Float, val labelAr: String) {
    FAST(0.08f, "سريع (0.08)"),
    BALANCED(0.15f, "متوازن (0.15)"),
    QUALITY(0.25f, "نقاء (0.25)")
}

data class OrtSessionResult(
    val session: OrtSession,
    val activeProvider: OrtProviderChoice,
    val fallbackReason: String? = null
)

/**
 * Creates ONNX Runtime sessions with explicit provider choice and safe CPU fallback
 * so we can benchmark CPU vs XNNPACK vs NNAPI (FP16) on real MediaTek/Android 16 hardware.
 */
object OrtSessionFactory {

    fun create(
        env: OrtEnvironment,
        modelFile: File,
        preferred: OrtProviderChoice = OrtProviderChoice.XNNPACK,
        intraOpThreads: Int = defaultThreadCount(),
        lowMemoryMode: Boolean = true
    ): OrtSessionResult {
        val attempt = runCatching {
            val threads = intraOpThreads.coerceIn(1, 8)
            val options = baseOptions(
                intraOpThreads = if (preferred == OrtProviderChoice.XNNPACK) 1 else threads,
                lowMemoryMode = lowMemoryMode
            )
            when (preferred) {
                OrtProviderChoice.CPU -> Unit
                OrtProviderChoice.XNNPACK -> {
                    options.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
                }
                OrtProviderChoice.NNAPI -> {
                    // Enable FP16 relaxation for faster mobile GPU/NPU execution on MediaTek.
                    // Intentionally omit CPU_DISABLED so unsupported ops fall back cleanly.
                    options.addNnapi(EnumSet.of(NNAPIFlags.USE_FP16))
                }
            }
            OrtSessionResult(
                session = env.createSession(modelFile.absolutePath, options),
                activeProvider = preferred
            )
        }

        if (attempt.isSuccess) return attempt.getOrThrow()

        val error = attempt.exceptionOrNull()
        val fallbackOptions = baseOptions(intraOpThreads, lowMemoryMode)
        return OrtSessionResult(
            session = env.createSession(modelFile.absolutePath, fallbackOptions),
            activeProvider = OrtProviderChoice.CPU,
            fallbackReason = error?.localizedMessage ?: error?.javaClass?.simpleName
        )
    }

    private fun baseOptions(intraOpThreads: Int, lowMemoryMode: Boolean): OrtSession.SessionOptions {
        return OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            setIntraOpNumThreads(intraOpThreads.coerceIn(1, 8))
            if (lowMemoryMode) {
                setCPUArenaAllocator(false)
                setMemoryPatternOptimization(false)
            }
        }
    }

    private fun defaultThreadCount(): Int {
        val cores = Runtime.getRuntime().availableProcessors()
        return (cores / 2).coerceIn(2, 4)
    }
}
