package com.naqistudio.app.ml.offline

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.providers.NNAPIFlags
import com.naqistudio.app.core.audio.AudioGainUtils
import com.naqistudio.app.core.audio.Resampler
import com.naqistudio.app.core.audio.WavWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.EnumSet
import kotlin.coroutines.coroutineContext
import kotlin.math.PI
import kotlin.math.cos

data class OfflineProgressUpdate(
    val progress: Float,
    val statusText: String,
    val etaSeconds: Int? = null
)

data class OfflineSeparationOutput(
    val vocalsWav: File,
    val instrumentalWav: File,
    val elapsedMs: Long,
    val sampleRateHz: Int,
    val engineUsed: String
)

/**
 * Pure Kotlin + ONNX Runtime ARM64 offline vocal/music separator (ZERO NDK / CMake / KissFFT).
 * - Uses `OptLevel.ALL_OPT` + `XNNPACK` tuned to big ARM64 cores (plus optional `NNAPI` auto-fallback).
 * - Reuses STFT, tensor, and chunk buffers across chunks to minimize GC pauses on mobile devices.
 * - Matches official UVR MDX-Net chunk trimming, periodic Hann STFT, `compensate`, and stem subtraction.
 */
object OfflineMdxSeparator {

    private const val TARGET_SR = 44_100

    suspend fun separateWav(
        inputWav: File,
        modelFile: File,
        spec: OfflineModelSpec,
        config: OfflineConfig,
        outVocalsWav: File,
        outInstrumentalWav: File,
        isEn: Boolean,
        onProgress: (OfflineProgressUpdate) -> Unit
    ): OfflineSeparationOutput = withContext(Dispatchers.Default) {
        require(modelFile.exists() && modelFile.length() > 1_000_000L) {
            if (isEn) "Offline model not downloaded." else "الموديل الأوفلاين غير محمّل."
        }
        val tStart = System.currentTimeMillis()
        onProgress(OfflineProgressUpdate(0.02f, if (isEn) "Loading audio…" else "تحميل الصوت…"))

        val (origL, origR, sampleRate) = loadStereoWav(inputWav)
        coroutineContext.ensureActive()
        val nFrames = origL.size
        require(nFrames > 0) { if (isEn) "Audio file is empty." else "الملف الصوتي فارغ." }

        val workL: FloatArray
        val workR: FloatArray
        if (sampleRate != TARGET_SR) {
            onProgress(OfflineProgressUpdate(0.05f, if (isEn) "Resampling to 44.1 kHz…" else "ضبط التردد إلى 44.1 kHz…"))
            workL = resampleMono(origL, sampleRate, TARGET_SR)
            workR = resampleMono(origR, sampleRate, TARGET_SR)
        } else {
            workL = origL
            workR = origR
        }
        val totalLen = workL.size

        onProgress(OfflineProgressUpdate(0.08f, if (isEn) "Loading ${spec.label}…" else "تشغيل ${spec.label}…"))
        val env = OrtEnvironment.getEnvironment()
        val threads = config.resolvedThreads()
        val (session, engineLabel) = createOptimizedSession(env, modelFile, config.accel, threads)

        try {
            val inputName = session.inputNames.first()
            val nFft = spec.nFft
            val hop = spec.hopLength
            val dimF = spec.dimF
            val dimT = spec.dimT
            val chunkSize = hop * (dimT - 1)
            val trim = nFft / 2
            val coreStep = (chunkSize - 2 * trim).coerceAtLeast(hop)
            val step = if (config.quality == OfflineQualityMode.BALANCED) {
                (coreStep * 0.75f).toInt().coerceAtLeast(hop)
            } else {
                coreStep
            }

            // Build chunk start indices covering [0 .. totalLen)
            val starts = ArrayList<Int>()
            var pos = 0
            while (pos < totalLen) {
                starts.add(pos)
                if (pos + coreStep >= totalLen) break
                pos += step
            }
            if (starts.isEmpty()) starts.add(0)
            val numChunks = starts.size

            val fft = MdxFft(nFft)
            val primL = FloatArray(totalLen)
            val primR = FloatArray(totalLen)
            val normW = FloatArray(totalLen)

            val padWorkL = FloatArray(chunkSize)
            val padWorkR = FloatArray(chunkSize)
            val outChunkL = FloatArray(chunkSize)
            val outChunkR = FloatArray(chunkSize)
            val winSumBuf = FloatArray(chunkSize + nFft)
            val tensorBuf = FloatArray(4 * dimF * dimT)
            val tensorShape = longArrayOf(1L, 4L, dimF.toLong(), dimT.toLong())

            // Exact unity-gain raised-cosine crossfade over the real overlap region (after zeroing trim/2 STFT edges)
            val safeEdge = trim / 2
            val activeLen = chunkSize - 2 * safeEdge
            val overlapSamples = (activeLen - step).coerceAtLeast(0)
            val rampLen = overlapSamples.coerceIn(0, activeLen / 2)
            val crossWin = FloatArray(chunkSize) { i ->
                when {
                    i < safeEdge || i >= chunkSize - safeEdge -> 0f
                    rampLen <= 0 -> 1f
                    i < safeEdge + rampLen -> {
                        val t = (i - safeEdge).toDouble() / rampLen
                        (0.5 * (1.0 - cos(PI * t))).toFloat()
                    }
                    i >= chunkSize - safeEdge - rampLen -> {
                        val t = (chunkSize - safeEdge - 1 - i).toDouble() / rampLen
                        (0.5 * (1.0 - cos(PI * t))).toFloat()
                    }
                    else -> 1f
                }
            }

            val tInferStart = System.currentTimeMillis()
            for (cIdx in 0 until numChunks) {
                coroutineContext.ensureActive()
                val startSample = starts[cIdx] - trim

                for (i in 0 until chunkSize) {
                    val src = startSample + i
                    if (src in 0 until totalLen) {
                        padWorkL[i] = workL[src]
                        padWorkR[i] = workR[src]
                    } else {
                        padWorkL[i] = 0f
                        padWorkR[i] = 0f
                    }
                }

                fft.stftToMdxTensor(padWorkL, padWorkR, 0, chunkSize, hop, dimF, dimT, tensorBuf)
                val outArr: FloatArray
                OnnxTensor.createTensor(env, FloatBuffer.wrap(tensorBuf), tensorShape).use { inTensor ->
                    session.run(mapOf(inputName to inTensor)).use { results ->
                        val outVal = results[0] as OnnxTensor
                        val outFb = outVal.floatBuffer
                        outArr = FloatArray(outFb.remaining())
                        outFb.get(outArr)
                    }
                }
                fft.istftFromMdxTensor(outArr, chunkSize, hop, dimF, dimT, outChunkL, outChunkR, winSumBuf)

                val comp = spec.compensate
                val isFirst = cIdx == 0
                val isLast = cIdx == numChunks - 1
                for (i in 0 until chunkSize) {
                    val dst = startSample + i
                    if (dst !in 0 until totalLen) continue
                    val w = when {
                        isFirst && i < safeEdge + rampLen -> 1f
                        isLast && i >= chunkSize - safeEdge - rampLen -> 1f
                        else -> crossWin[i]
                    }
                    if (w <= 0f) continue
                    primL[dst] += outChunkL[i] * comp * w
                    primR[dst] += outChunkR[i] * comp * w
                    normW[dst] += w
                }

                val done = cIdx + 1
                val elapsedChunkMs = (System.currentTimeMillis() - tInferStart).coerceAtLeast(1L)
                val perChunkMs = elapsedChunkMs.toDouble() / done
                val etaS = ((numChunks - done) * perChunkMs / 1000.0).toInt().coerceAtLeast(1)
                val prog = 0.12f + (done.toFloat() / numChunks) * 0.80f
                val msg = if (isEn) {
                    "Offline ($engineLabel) • chunk $done/$numChunks"
                } else {
                    "فصل أوفلاين ($engineLabel) • جزء $done/$numChunks"
                }
                onProgress(OfflineProgressUpdate(prog, msg, if (done < numChunks) etaS else 0))
            }

            onProgress(OfflineProgressUpdate(0.94f, if (isEn) "Saving stems…" else "حفظ المسارات…"))
            val secL = FloatArray(totalLen)
            val secR = FloatArray(totalLen)
            var peak = 0f
            for (i in 0 until totalLen) {
                val nw = normW[i]
                if (nw > 1e-6f) {
                    primL[i] /= nw
                    primR[i] /= nw
                }
                val sl = workL[i] - primL[i]
                val sr = workR[i] - primR[i]
                secL[i] = sl
                secR[i] = sr
                val m = maxOf(kotlin.math.abs(primL[i]), kotlin.math.abs(primR[i]), kotlin.math.abs(sl), kotlin.math.abs(sr))
                if (m > peak) peak = m
            }
            val gain = AudioGainUtils.computeHeadroomGain(peak, targetPeak = 0.96f)
            val vocL = if (spec.primaryIsVocals) primL else secL
            val vocR = if (spec.primaryIsVocals) primR else secR
            val instL = if (spec.primaryIsVocals) secL else primL
            val instR = if (spec.primaryIsVocals) secR else primR

            writeStereoWav(outVocalsWav, vocL, vocR, TARGET_SR, gain)
            writeStereoWav(outInstrumentalWav, instL, instR, TARGET_SR, gain)

            val totalMs = (System.currentTimeMillis() - tStart).coerceAtLeast(1L)
            onProgress(OfflineProgressUpdate(1f, if (isEn) "Done in ${totalMs / 1000}s" else "تم في ${totalMs / 1000}ث"))
            OfflineSeparationOutput(outVocalsWav, outInstrumentalWav, totalMs, TARGET_SR, engineLabel)
        } finally {
            runCatching { session.close() }
        }
    }

    private fun createOptimizedSession(
        env: OrtEnvironment,
        modelFile: File,
        accel: OfflineAccelMode,
        threads: Int
    ): Pair<OrtSession, String> {
        if (accel == OfflineAccelMode.NNAPI_AUTO) {
            val nnapi = runCatching {
                val opts = OrtSession.SessionOptions().apply {
                    setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
                    addNnapi(EnumSet.of(NNAPIFlags.USE_FP16))
                }
                env.createSession(modelFile.absolutePath, opts) to "NNAPI"
            }.getOrNull()
            if (nnapi != null) return nnapi
        }
        val xnnOpts = OrtSession.SessionOptions().apply {
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            addConfigEntry("session.intra_op.allow_spinning", "0")
            setIntraOpNumThreads(1)
            runCatching {
                addXnnpack(mapOf("intra_op_num_threads" to threads.toString()))
            }.onFailure {
                setIntraOpNumThreads(threads)
            }
        }
        return env.createSession(modelFile.absolutePath, xnnOpts) to "XNNPACK ${threads}T"
    }

    private fun loadStereoWav(wavFile: File): Triple<FloatArray, FloatArray, Int> {
        val hdr = AudioGainUtils.readWavHeader(wavFile)
        val nFrames = hdr.totalFrames.toInt().coerceAtLeast(0)
        val left = FloatArray(nFrames)
        val right = FloatArray(nFrames)
        val blockFrames = 16 * 1024
        val buf = ByteArray(blockFrames * hdr.bytesPerFrame)
        RandomAccessFile(wavFile, "r").use { raf ->
            raf.seek(hdr.dataOffset)
            var remaining = hdr.dataBytes
            var written = 0
            while (remaining > 0L && written < nFrames) {
                val toRead = minOf(buf.size.toLong(), remaining).toInt()
                val aligned = (toRead / hdr.bytesPerFrame) * hdr.bytesPerFrame
                if (aligned <= 0) break
                val read = raf.read(buf, 0, aligned)
                if (read <= 0) break
                val framesRead = minOf(read / hdr.bytesPerFrame, nFrames - written)
                val le = ByteBuffer.wrap(buf, 0, read).order(ByteOrder.LITTLE_ENDIAN)
                val ch = hdr.channels
                var bOff = 0
                for (f in 0 until framesRead) {
                    var s0 = 0f
                    var s1 = 0f
                    for (c in 0 until ch) {
                        val v = when {
                            hdr.audioFormat == 3 -> le.float
                            hdr.bitsPerSample == 24 -> {
                                val b0 = buf[bOff].toInt() and 0xFF
                                val b1 = buf[bOff + 1].toInt() and 0xFF
                                val b2 = buf[bOff + 2].toInt()
                                bOff += 3
                                ((b2 shl 16) or (b1 shl 8) or b0) / 8388608.0f
                            }
                            else -> le.short / 32768.0f
                        }
                        if (c == 0) s0 = v else if (c == 1) s1 = v
                    }
                    left[written + f] = s0
                    right[written + f] = if (ch == 1) s0 else s1
                }
                written += framesRead
                remaining -= read.toLong()
            }
        }
        return Triple(left, right, hdr.sampleRateHz)
    }

    private fun resampleMono(src: FloatArray, fromSr: Int, toSr: Int): FloatArray {
        val monoInterleaved = Resampler.resampleInterleaved(src, 1, fromSr, toSr)
        return monoInterleaved
    }

    private fun writeStereoWav(outFile: File, left: FloatArray, right: FloatArray, sr: Int, gain: Float) {
        outFile.parentFile?.mkdirs()
        val block = 16 * 1024
        val buf = FloatArray(block * 2)
        WavWriter(outFile, sr, channels = 2, WavWriter.Format.PCM_16).use { writer ->
            var off = 0
            while (off < left.size) {
                val n = minOf(block, left.size - off)
                for (i in 0 until n) {
                    buf[i * 2] = (left[off + i] * gain).coerceIn(-1f, 1f)
                    buf[i * 2 + 1] = (right[off + i] * gain).coerceIn(-1f, 1f)
                }
                writer.writeSamples(buf, n * 2)
                off += n
            }
        }
    }
}
