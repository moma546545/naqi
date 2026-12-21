package com.naqistudio.app.ml.ort

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import com.naqistudio.app.core.audio.Resampler
import com.naqistudio.app.core.audio.WavWriter
import com.naqistudio.app.core.dsp.ChunkPlanner
import com.naqistudio.app.core.dsp.KissFftBridge
import com.naqistudio.app.core.dsp.StftProcessor
import com.naqistudio.app.core.util.CheckpointStore
import com.naqistudio.app.core.util.ProcessingCheckpoint
import com.naqistudio.app.ml.model.ModelRole
import com.naqistudio.app.ml.model.ModelSpec
import com.naqistudio.app.ml.model.PrimaryStem
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.coroutines.cancellation.CancellationException

data class SeparationResult(
    val vocalsWav: File,
    val instrumentalWav: File,
    val activeProvider: OrtProviderChoice,
    val fallbackReason: String?,
    val elapsedMs: Long,
    val chunksCompleted: Int,
    val totalChunks: Int
)

/**
 * Streaming, disk-backed MDX-Net separation engine for Android.
 *
 * Key engineering invariants:
 * - Never loads a full song into RAM (reads/accumulates chunks via RandomAccessFile).
 * - Resamples per chunk if source sample rate != `spec.sampleRate`.
 * - Saves atomic checkpoints after every chunk to survive Android 15/16 `onTimeout()`.
 * - Supports true resume from `checkpoint.lastCompletedChunkIndex + 1`.
 */
class ChunkedMdxRunner(
    private val checkpointStore: CheckpointStore
) {

    fun run(
        jobId: String,
        sourceUri: String,
        inputPcmFile: File,
        inputSampleRateHz: Int,
        inputChannels: Int,
        inputTotalFrames: Long,
        modelFile: File,
        spec: ModelSpec,
        workDir: File,
        outVocalsWav: File,
        outInstrumentalWav: File,
        preferredProvider: OrtProviderChoice = OrtProviderChoice.XNNPACK,
        overlapOverride: Float? = null,
        shouldStop: () -> Boolean = { false },
        onProgress: (completedChunks: Int, totalChunks: Int, provider: OrtProviderChoice) -> Unit = { _, _, _ -> }
    ): SeparationResult {
        require(spec.role == ModelRole.VOCAL_SEPARATION) {
            "Model ${spec.displayName} has role ${spec.role} and cannot be used for vocal/music separation."
        }
        val nFft = requireNotNull(spec.nFft) { "nFft missing in ModelSpec ${spec.id}" }
        val hopLength = requireNotNull(spec.hopLength) { "hopLength missing in ModelSpec ${spec.id}" }
        val dimF = requireNotNull(spec.dimF) { "dimF missing in ModelSpec ${spec.id}" }
        val dimT = spec.chunkFrames
        require(dimT > 1) { "Invalid chunkFrames=$dimT for ${spec.id}" }

        workDir.mkdirs()
        val startTimeMs = System.currentTimeMillis()
        val targetRate = spec.sampleRate
        val chunkFrames = hopLength * (dimT - 1)
        val targetTotalFrames = if (inputSampleRateHz == targetRate) {
            inputTotalFrames
        } else {
            maxOf(1L, kotlin.math.ceil(inputTotalFrames * (targetRate.toDouble() / inputSampleRateHz)).toLong())
        }

        require(targetTotalFrames <= Int.MAX_VALUE) { "Track exceeds supported frame count" }
        val effectiveOverlap = (overlapOverride ?: spec.overlapRatio).coerceIn(0f, 0.75f)
        val totalFramesInt = targetTotalFrames.toInt()
        val starts = ChunkPlanner.planStarts(totalFramesInt, chunkFrames, effectiveOverlap)
        val fadeWindow = ChunkPlanner.hannFadeWindow(chunkFrames)

        val accumFile = File(workDir, "${jobId}_primary_accum.f32")
        val weightFile = File(workDir, "${jobId}_weight.f32")
        val existingCkpt = checkpointStore.load(jobId)
        val canResume = existingCkpt != null &&
            existingCkpt.modelId == spec.id &&
            existingCkpt.totalChunks == starts.size &&
            existingCkpt.lastCompletedChunkIndex >= 0 &&
            accumFile.exists() &&
            weightFile.exists()

        val resumeFromIdx = if (canResume) existingCkpt!!.lastCompletedChunkIndex + 1 else 0
        if (!canResume) {
            allocateZeroFile(accumFile, totalFramesInt.toLong() * 2L * 4L)
            allocateZeroFile(weightFile, totalFramesInt.toLong() * 4L)
        }

        val env = OrtEnvironment.getEnvironment()
        val sessionResult = OrtSessionFactory.create(env, modelFile, preferredProvider)
        val session = sessionResult.session
        val inputName = session.inputNames.first()
        val tensorShape = longArrayOf(1L, 4L, dimF.toLong(), dimT.toLong())

        var completedCount = resumeFromIdx

        try {
            KissFftBridge(nFft).use { fft ->
                val stft = StftProcessor(fft, hopLength, dimF, dimT)

                RandomAccessFile(inputPcmFile, "r").use { srcRaf ->
                    RandomAccessFile(accumFile, "rw").use { accRaf ->
                        RandomAccessFile(weightFile, "rw").use { wtRaf ->
                            for (idx in resumeFromIdx until starts.size) {
                                if (shouldStop()) {
                                    throw CancellationException("Stopped safely after chunk $completedCount/${starts.size}")
                                }

                                val dstStartFrame = starts[idx]
                                val stereoChunk = readStereoChunkAtTargetRate(
                                    srcRaf = srcRaf,
                                    srcSampleRate = inputSampleRateHz,
                                    srcChannels = inputChannels,
                                    srcTotalFrames = inputTotalFrames,
                                    targetSampleRate = targetRate,
                                    targetStartFrame = dstStartFrame,
                                    targetChunkFrames = chunkFrames
                                )

                                val specIn = stft.stftStereo(stereoChunk, chunkFrames)
                                val predictedSpec = OnnxTensor.createTensor(
                                    env,
                                    FloatBuffer.wrap(specIn),
                                    tensorShape
                                ).use { inputTensor ->
                                    session.run(mapOf(inputName to inputTensor)).use { outputs ->
                                        extractFloatArray(outputs[0] as OnnxTensor, specIn.size)
                                    }
                                }

                                val reconstructed = stft.istftStereo(predictedSpec, chunkFrames)
                                val compensate = spec.compensate
                                if (compensate != 1.0f) {
                                    for (i in reconstructed.indices) reconstructed[i] *= compensate
                                }

                                val validFrames = minOf(chunkFrames, totalFramesInt - dstStartFrame)
                                accumulateChunkOnDisk(
                                    accRaf = accRaf,
                                    wtRaf = wtRaf,
                                    startFrame = dstStartFrame,
                                    validFrames = validFrames,
                                    interleavedStereo = reconstructed,
                                    fadeWindow = fadeWindow
                                )

                                completedCount = idx + 1
                                checkpointStore.save(
                                    ProcessingCheckpoint(
                                        jobId = jobId,
                                        sourceUri = sourceUri,
                                        modelId = spec.id,
                                        modelSha256 = spec.sha256.orEmpty(),
                                        totalChunks = starts.size,
                                        lastCompletedChunkIndex = idx,
                                        sampleRateHz = targetRate,
                                        channels = 2,
                                        totalFrames = targetTotalFrames,
                                        updatedAtEpochMs = System.currentTimeMillis()
                                    )
                                )
                                onProgress(completedCount, starts.size, sessionResult.activeProvider)
                            }
                        }
                    }
                }
            }

            // Final streaming pass: normalize primary stem & compute secondary = mix - primary.
            writeOutputWavs(
                srcRafPath = inputPcmFile,
                inputSampleRateHz = inputSampleRateHz,
                inputChannels = inputChannels,
                inputTotalFrames = inputTotalFrames,
                accumFile = accumFile,
                weightFile = weightFile,
                targetSampleRateHz = targetRate,
                totalFrames = totalFramesInt,
                primaryStem = spec.primaryStem,
                outVocalsWav = outVocalsWav,
                outInstrumentalWav = outInstrumentalWav
            )

            checkpointStore.clear(jobId)
            accumFile.delete()
            weightFile.delete()

            return SeparationResult(
                vocalsWav = outVocalsWav,
                instrumentalWav = outInstrumentalWav,
                activeProvider = sessionResult.activeProvider,
                fallbackReason = sessionResult.fallbackReason,
                elapsedMs = System.currentTimeMillis() - startTimeMs,
                chunksCompleted = completedCount,
                totalChunks = starts.size
            )
        } finally {
            session.close()
        }
    }

    private fun readStereoChunkAtTargetRate(
        srcRaf: RandomAccessFile,
        srcSampleRate: Int,
        srcChannels: Int,
        srcTotalFrames: Long,
        targetSampleRate: Int,
        targetStartFrame: Int,
        targetChunkFrames: Int
    ): FloatArray {
        val ratio = srcSampleRate.toDouble() / targetSampleRate.toDouble()
        val srcStartFrame = (targetStartFrame * ratio).toLong().coerceIn(0L, srcTotalFrames)
        val srcNeededFrames = if (srcSampleRate == targetSampleRate) {
            targetChunkFrames
        } else {
            kotlin.math.ceil(targetChunkFrames * ratio).toInt() + 2
        }

        val available = (srcTotalFrames - srcStartFrame).coerceAtLeast(0L).toInt()
        val toRead = minOf(srcNeededFrames, available)
        val rawInterleaved = FloatArray(srcNeededFrames * srcChannels)

        if (toRead > 0) {
            val byteOffset = srcStartFrame * srcChannels.toLong() * 4L
            val byteLen = toRead * srcChannels * 4
            val bytes = ByteArray(byteLen)
            srcRaf.seek(byteOffset)
            srcRaf.readFully(bytes)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(rawInterleaved, 0, toRead * srcChannels)
        }

        val stereo = toStereo(rawInterleaved, srcChannels, srcNeededFrames)
        if (srcSampleRate == targetSampleRate) {
            return if (stereo.size == targetChunkFrames * 2) stereo else stereo.copyOf(targetChunkFrames * 2)
        }

        val resampled = Resampler.resampleInterleaved(stereo, channels = 2, sourceSampleRate = srcSampleRate, targetSampleRate = targetSampleRate)
        return resampled.copyOf(targetChunkFrames * 2)
    }

    private fun toStereo(input: FloatArray, channels: Int, frames: Int): FloatArray {
        if (channels == 2) return input
        val out = FloatArray(frames * 2)
        if (channels == 1) {
            for (f in 0 until frames) {
                val s = input[f]
                out[f * 2] = s
                out[f * 2 + 1] = s
            }
        } else {
            for (f in 0 until frames) {
                out[f * 2] = input[f * channels]
                out[f * 2 + 1] = input[f * channels + 1]
            }
        }
        return out
    }

    private fun accumulateChunkOnDisk(
        accRaf: RandomAccessFile,
        wtRaf: RandomAccessFile,
        startFrame: Int,
        validFrames: Int,
        interleavedStereo: FloatArray,
        fadeWindow: FloatArray
    ) {
        val accBytes = ByteArray(validFrames * 2 * 4)
        val wtBytes = ByteArray(validFrames * 4)

        val accOffset = startFrame.toLong() * 2L * 4L
        val wtOffset = startFrame.toLong() * 4L

        accRaf.seek(accOffset)
        accRaf.readFully(accBytes)
        wtRaf.seek(wtOffset)
        wtRaf.readFully(wtBytes)

        val accBuf = ByteBuffer.wrap(accBytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        val wtBuf = ByteBuffer.wrap(wtBytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()

        for (f in 0 until validFrames) {
            val w = fadeWindow[f]
            wtBuf.put(f, wtBuf.get(f) + w)
            val base = f * 2
            accBuf.put(base, accBuf.get(base) + interleavedStereo[base] * w)
            accBuf.put(base + 1, accBuf.get(base + 1) + interleavedStereo[base + 1] * w)
        }

        accRaf.seek(accOffset)
        accRaf.write(accBytes)
        wtRaf.seek(wtOffset)
        wtRaf.write(wtBytes)
    }

    private fun writeOutputWavs(
        srcRafPath: File,
        inputSampleRateHz: Int,
        inputChannels: Int,
        inputTotalFrames: Long,
        accumFile: File,
        weightFile: File,
        targetSampleRateHz: Int,
        totalFrames: Int,
        primaryStem: PrimaryStem,
        outVocalsWav: File,
        outInstrumentalWav: File
    ) {
        val blockFrames = 16 * 1024
        val accBytes = ByteArray(blockFrames * 2 * 4)
        val wtBytes = ByteArray(blockFrames * 4)

        WavWriter(outVocalsWav, targetSampleRateHz, channels = 2, WavWriter.Format.PCM_16).use { vocWriter ->
            WavWriter(outInstrumentalWav, targetSampleRateHz, channels = 2, WavWriter.Format.PCM_16).use { instWriter ->
                RandomAccessFile(srcRafPath, "r").use { srcRaf ->
                    RandomAccessFile(accumFile, "r").use { accRaf ->
                        RandomAccessFile(weightFile, "r").use { wtRaf ->
                            var framePos = 0
                            while (framePos < totalFrames) {
                                val count = minOf(blockFrames, totalFrames - framePos)
                                val mixStereo = readStereoChunkAtTargetRate(
                                    srcRaf = srcRaf,
                                    srcSampleRate = inputSampleRateHz,
                                    srcChannels = inputChannels,
                                    srcTotalFrames = inputTotalFrames,
                                    targetSampleRate = targetSampleRateHz,
                                    targetStartFrame = framePos,
                                    targetChunkFrames = count
                                )

                                accRaf.seek(framePos.toLong() * 2L * 4L)
                                accRaf.readFully(accBytes, 0, count * 2 * 4)
                                wtRaf.seek(framePos.toLong() * 4L)
                                wtRaf.readFully(wtBytes, 0, count * 4)

                                val accBuf = ByteBuffer.wrap(accBytes, 0, count * 2 * 4).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                                val wtBuf = ByteBuffer.wrap(wtBytes, 0, count * 4).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()

                                val primary = FloatArray(count * 2)
                                val secondary = FloatArray(count * 2)
                                for (f in 0 until count) {
                                    val inv = 1f / wtBuf.get(f).coerceAtLeast(1e-8f)
                                    val base = f * 2
                                    val pL = accBuf.get(base) * inv
                                    val pR = accBuf.get(base + 1) * inv
                                    primary[base] = pL
                                    primary[base + 1] = pR
                                    secondary[base] = mixStereo[base] - pL
                                    secondary[base + 1] = mixStereo[base + 1] - pR
                                }

                                if (primaryStem == PrimaryStem.VOCALS) {
                                    vocWriter.writeSamples(primary)
                                    instWriter.writeSamples(secondary)
                                } else {
                                    instWriter.writeSamples(primary)
                                    vocWriter.writeSamples(secondary)
                                }
                                framePos += count
                            }
                        }
                    }
                }
            }
        }
    }

    private fun extractFloatArray(tensor: OnnxTensor, expectedSize: Int): FloatArray {
        val fb = tensor.floatBuffer
        val out = FloatArray(expectedSize)
        fb.rewind()
        fb.get(out, 0, minOf(expectedSize, fb.remaining()))
        return out
    }

    private fun allocateZeroFile(file: File, byteSize: Long) {
        RandomAccessFile(file, "rw").use { raf ->
            raf.setLength(byteSize)
        }
    }
}
