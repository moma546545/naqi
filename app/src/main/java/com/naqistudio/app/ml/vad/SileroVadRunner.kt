package com.naqistudio.app.ml.vad

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import com.naqistudio.app.core.audio.Resampler
import com.naqistudio.app.ml.ort.OrtProviderChoice
import com.naqistudio.app.ml.ort.OrtSessionFactory
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer

/**
 * Optional Silero VAD (16 kHz, MIT) ONNX runner for Phase 4 SPEECH_VIDEO mode.
 * Resamples mono input automatically to 16 kHz via [Resampler] and produces
 * speech probabilities aligned to 20 ms or 32 ms frames.
 */
object SileroVadRunner {

    private const val TARGET_SR = 16000
    private const val WINDOW_SAMPLES = 512 // 32 ms at 16 kHz

    fun computeSpeechProbabilities(
        vadModelFile: File,
        interleavedSamples: FloatArray,
        channels: Int,
        sourceSampleRateHz: Int,
        targetFrameCount: Int
    ): FloatArray {
        val frames = interleavedSamples.size / channels
        val mono = FloatArray(frames) { f ->
            var sum = 0f
            val base = f * channels
            for (ch in 0 until channels) sum += interleavedSamples[base + ch]
            sum / channels
        }
        val mono16k = if (sourceSampleRateHz == TARGET_SR) {
            mono
        } else {
            Resampler.resampleInterleaved(mono, channels = 1, sourceSampleRate = sourceSampleRateHz, targetSampleRate = TARGET_SR)
        }

        val env = OrtEnvironment.getEnvironment()
        val sessionResult = OrtSessionFactory.create(env, vadModelFile, OrtProviderChoice.CPU, intraOpThreads = 2)
        val session = sessionResult.session
        val chunkProbs = mutableListOf<Float>()

        try {
            val state = FloatArray(2 * 1 * 128) // Silero v5/v6 LSTM state
            val srArr = longArrayOf(TARGET_SR.toLong())
            var pos = 0

            while (pos < mono16k.size) {
                val chunk = FloatArray(WINDOW_SAMPLES)
                val copyLen = minOf(WINDOW_SAMPLES, mono16k.size - pos)
                mono16k.copyInto(chunk, 0, pos, pos + copyLen)

                val inputs = buildMap<String, OnnxTensor> {
                    put("input", OnnxTensor.createTensor(env, FloatBuffer.wrap(chunk), longArrayOf(1, WINDOW_SAMPLES.toLong())))
                    put("sr", OnnxTensor.createTensor(env, LongBuffer.wrap(srArr), longArrayOf()))
                    put("state", OnnxTensor.createTensor(env, FloatBuffer.wrap(state), longArrayOf(2, 1, 128)))
                }

                try {
                    session.run(inputs).use { outputs ->
                        val probTensor = outputs[0] as OnnxTensor
                        val prob = probTensor.floatBuffer.get(0)
                        chunkProbs.add(prob)

                        if (outputs.size() > 1) {
                            val nextState = (outputs[1] as OnnxTensor).floatBuffer
                            nextState.rewind()
                            nextState.get(state, 0, minOf(state.size, nextState.remaining()))
                        }
                    }
                } finally {
                    inputs.values.forEach { it.close() }
                }
                pos += WINDOW_SAMPLES
            }
        } finally {
            session.close()
        }

        if (chunkProbs.isEmpty() || targetFrameCount <= 0) return FloatArray(targetFrameCount)
        return FloatArray(targetFrameCount) { idx ->
            val mapped = ((idx.toDouble() / targetFrameCount) * chunkProbs.size).toInt()
                .coerceIn(0, chunkProbs.lastIndex)
            chunkProbs[mapped]
        }
    }
}
