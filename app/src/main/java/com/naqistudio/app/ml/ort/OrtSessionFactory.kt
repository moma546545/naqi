package com.naqistudio.app.ml.ort

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File

enum class OrtProviderChoice {
    /** Baseline portable CPU execution. */
    CPU,

    /** Recommended starting point to benchmark on Android ARM64 (MediaTek included). */
    XNNPACK,

    /** Optional accelerator test — must be benchmarked per model/device before enabling by default. */
    NNAPI
}

data class OrtSessionResult(
    val session: OrtSession,
    val activeProvider: OrtProviderChoice,
    val fallbackReason: String? = null
)

/**
 * Creates ONNX Runtime sessions with explicit provider choice and safe CPU fallback
 * so Phase 2 can benchmark CPU vs XNNPACK vs NNAPI on real MediaTek/Android 16 hardware.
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
                    // Pass thread count to XNNPACK itself to avoid oversubscribing CPU cores.
                    options.addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
                }
                OrtProviderChoice.NNAPI -> options.addNnapi()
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
                // Proven in Phase 0: default ORT CPU arena caused `bad allocation` on Chunk 2
                // under ~3.2 GB free RAM; disabling arena + mem pattern prevents OOM spikes.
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
