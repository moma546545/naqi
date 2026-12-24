package com.naqistudio.app.core.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext

data class DecodedAudioInfo(
    val pcmFile: File,
    val sampleRateHz: Int,
    val channels: Int,
    val totalFrames: Long
)

data class DecodedWavInfo(
    val wavFile: File,
    val sampleRateHz: Int,
    val channels: Int,
    val totalFrames: Long
)

/**
 * Streaming audio decoder (`MediaExtractor` + `MediaCodec`) writing interleaved
 * little-endian float32 PCM directly to disk so long tracks never spike RAM.
 * Supports optional `[trimStartMs, trimEndMs]` windowing before separation.
 */
object MediaDecoder {

    private const val TIMEOUT_US = 10_000L

    suspend fun decodeToFloatPcmFile(
        context: Context,
        uri: Uri,
        outputPcmFile: File,
        trimStartMs: Long = 0L,
        trimEndMs: Long? = null,
        onProgress: (Float) -> Unit = {}
    ): DecodedAudioInfo = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            val audioTrackIndex = findAudioTrackIndex(extractor)
                ?: error("لم يتم العثور على مسار صوت داخل الملف.")
            extractor.selectTrack(audioTrackIndex)

            val inputFormat = extractor.getTrackFormat(audioTrackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: error("نوع مسار الصوت غير مدعوم.")
            val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }

            val startUs = (trimStartMs.coerceAtLeast(0L)) * 1000L
            val endUs = trimEndMs?.takeIf { it > trimStartMs }?.times(1000L)
            if (startUs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            var sampleRate = if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            } else {
                44100
            }
            var channels = if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else {
                2
            }
            var encoding = android.media.AudioFormat.ENCODING_PCM_16BIT
            var totalSamples = 0L
            var lastProgressMs = 0L
            val spanUs = ((endUs ?: durationUs) - startUs).coerceAtLeast(1L)
            var scratch = ByteArray(16 * 1024)

            outputPcmFile.parentFile?.mkdirs()
            BufferedOutputStream(FileOutputStream(outputPcmFile), 64 * 1024).use { out ->
                val bufferInfo = MediaCodec.BufferInfo()
                var sawInputEos = false
                var sawOutputEos = false

                while (!sawOutputEos) {
                    if (!sawInputEos) {
                        val inIdx = codec.dequeueInputBuffer(TIMEOUT_US)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx) ?: continue
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            val ptsUs = extractor.sampleTime
                            if (sampleSize < 0 || (endUs != null && ptsUs > endUs + 50_000L)) {
                                codec.queueInputBuffer(
                                    inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                sawInputEos = true
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                                extractor.advance()
                                val now = System.currentTimeMillis()
                                if (ptsUs >= startUs && now - lastProgressMs >= 150L) {
                                    lastProgressMs = now
                                    onProgress(((ptsUs - startUs).toFloat() / spanUs).coerceIn(0f, 1f))
                                }
                            }
                        }
                    }

                    val outIdx = codec.dequeueOutputBuffer(bufferInfo, TIMEOUT_US)
                    when {
                        outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val outFmt = codec.outputFormat
                            if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            }
                            if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                                outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)
                            ) {
                                encoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                            }
                        }
                        outIdx >= 0 -> {
                            val outBuf = codec.getOutputBuffer(outIdx)
                            val ptsUs = bufferInfo.presentationTimeUs
                            if (outBuf != null && bufferInfo.size > 0) {
                                val withinStart = ptsUs >= startUs || startUs == 0L
                                val withinEnd = endUs == null || ptsUs <= endUs
                                if (withinStart && withinEnd) {
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                    val pair = writePcmBufferAsFloat32(outBuf, encoding, out, scratch)
                                    totalSamples += pair.first
                                    scratch = pair.second
                                }
                            }
                            codec.releaseOutputBuffer(outIdx, false)
                            if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                sawOutputEos = true
                            }
                        }
                    }
                }
            }

            onProgress(1f)
            DecodedAudioInfo(
                pcmFile = outputPcmFile,
                sampleRateHz = sampleRate,
                channels = channels,
                totalFrames = if (channels > 0) totalSamples / channels else 0L
            )
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    /**
     * Ultra-fast direct streaming decoder (`MediaCodec` -> stereo `PCM_16` WAV).
     * Eliminates the massive intermediate `.f32` file write + re-read + float allocations,
     * making MP3/FLAC -> WAV stem conversion ~10x faster on Android flash storage.
     */
    suspend fun decodeToPcm16WavDirect(
        context: Context,
        uri: Uri,
        outputWavFile: File,
        trimStartMs: Long = 0L,
        trimEndMs: Long? = null,
        onProgress: (Float) -> Unit = {}
    ): DecodedWavInfo = withContext(Dispatchers.IO) {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        var sampleRate = 44100
        var channels = 2
        var dataBytesWritten = 0L

        try {
            extractor.setDataSource(context, uri, null)
            val audioTrackIndex = findAudioTrackIndex(extractor)
                ?: error("لم يتم العثور على مسار صوت داخل الملف.")
            extractor.selectTrack(audioTrackIndex)

            val inputFormat = extractor.getTrackFormat(audioTrackIndex)
            val mime = inputFormat.getString(MediaFormat.KEY_MIME)
                ?: error("نوع مسار الصوت غير مدعوم.")
            val durationUs = if (inputFormat.containsKey(MediaFormat.KEY_DURATION)) {
                inputFormat.getLong(MediaFormat.KEY_DURATION)
            } else {
                0L
            }
            if (inputFormat.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                sampleRate = inputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            }
            if (inputFormat.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                channels = inputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            }

            val startUs = (trimStartMs.coerceAtLeast(0L)) * 1000L
            val endUs = trimEndMs?.takeIf { it > trimStartMs }?.times(1000L)
            if (startUs > 0L) {
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            }

            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(inputFormat, null, null, 0)
            codec.start()

            var encoding = android.media.AudioFormat.ENCODING_PCM_16BIT
            var lastProgressMs = 0L
            val spanUs = ((endUs ?: durationUs) - startUs).coerceAtLeast(1L)
            var rawScratch = ByteArray(16 * 1024)
            var outScratch = ByteArray(32 * 1024)

            outputWavFile.parentFile?.mkdirs()
            BufferedOutputStream(FileOutputStream(outputWavFile), 128 * 1024).use { out ->
                // Placeholder 44-byte RIFF/WAVE header, patched on finish.
                out.write(ByteArray(44))

                val bufferInfo = MediaCodec.BufferInfo()
                var sawInputEos = false
                var sawOutputEos = false
                var eosSentAtMs = 0L
                var lastOutputMs = System.currentTimeMillis()

                while (!sawOutputEos) {
                    coroutineContext.ensureActive()
                    val loopNow = System.currentTimeMillis()
                    if (sawInputEos && eosSentAtMs > 0L && loopNow - eosSentAtMs > 4_000L && loopNow - lastOutputMs > 2_500L) {
                        // Guard against decoders that swallow EOS after draining all audio.
                        break
                    }
                    if (!sawInputEos) {
                        val inIdx = codec.dequeueInputBuffer(TIMEOUT_US)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx) ?: continue
                            val sampleSize = extractor.readSampleData(inBuf, 0)
                            val ptsUs = extractor.sampleTime
                            if (sampleSize < 0 || (endUs != null && ptsUs > endUs + 50_000L)) {
                                codec.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                                eosSentAtMs = System.currentTimeMillis()
                            } else {
                                codec.queueInputBuffer(inIdx, 0, sampleSize, ptsUs, 0)
                                extractor.advance()
                                val now = System.currentTimeMillis()
                                if (ptsUs >= startUs && spanUs > 1L && now - lastProgressMs >= 150L) {
                                    lastProgressMs = now
                                    onProgress(((ptsUs - startUs).toFloat() / spanUs).coerceIn(0f, 1f))
                                }
                            }
                        }
                    }

                    var outIdx = codec.dequeueOutputBuffer(bufferInfo, if (sawInputEos) TIMEOUT_US else 2_000L)
                    while (outIdx != MediaCodec.INFO_TRY_AGAIN_LATER) {
                        lastOutputMs = System.currentTimeMillis()
                        when {
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                val outFmt = codec.outputFormat
                                if (outFmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                                    sampleRate = outFmt.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                                }
                                if (outFmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                                    channels = outFmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                                }
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
                                    outFmt.containsKey(MediaFormat.KEY_PCM_ENCODING)
                                ) {
                                    encoding = outFmt.getInteger(MediaFormat.KEY_PCM_ENCODING)
                                }
                            }
                            outIdx >= 0 -> {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                val ptsUs = bufferInfo.presentationTimeUs
                                val withinStart = startUs == 0L || ptsUs >= startUs
                                val withinEnd = endUs == null || ptsUs <= endUs
                                if (outBuf != null && bufferInfo.size > 0 && withinStart && withinEnd) {
                                    outBuf.position(bufferInfo.offset)
                                    outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                    val len = outBuf.remaining()
                                    if (rawScratch.size < len) rawScratch = ByteArray(len)
                                    outBuf.get(rawScratch, 0, len)

                                    if (encoding == android.media.AudioFormat.ENCODING_PCM_16BIT && channels == 2) {
                                        // Hot path: direct stereo PCM_16 copy — zero conversion math!
                                        out.write(rawScratch, 0, len)
                                        dataBytesWritten += len.toLong()
                                    } else {
                                        val isFloat = encoding == android.media.AudioFormat.ENCODING_PCM_FLOAT
                                        val sampleSizeBytes = if (isFloat) 4 else 2
                                        val frames = len / (channels * sampleSizeBytes)
                                        val needed = frames * 4 // stereo 16-bit
                                        if (outScratch.size < needed) outScratch = ByteArray(needed)
                                        val inLe = ByteBuffer.wrap(rawScratch, 0, len).order(ByteOrder.LITTLE_ENDIAN)
                                        var o = 0
                                        for (f in 0 until frames) {
                                            val s0: Short
                                            val s1: Short
                                            if (isFloat) {
                                                val v0 = inLe.float.coerceIn(-1f, 1f)
                                                s0 = (v0 * 32767f).toInt().toShort()
                                                if (channels >= 2) {
                                                    val v1 = inLe.float.coerceIn(-1f, 1f)
                                                    s1 = (v1 * 32767f).toInt().toShort()
                                                    for (skip in 2 until channels) inLe.float
                                                } else {
                                                    s1 = s0
                                                }
                                            } else {
                                                s0 = inLe.short
                                                if (channels >= 2) {
                                                    s1 = inLe.short
                                                    for (skip in 2 until channels) inLe.short
                                                } else {
                                                    s1 = s0
                                                }
                                            }
                                            outScratch[o++] = (s0.toInt() and 0xFF).toByte()
                                            outScratch[o++] = ((s0.toInt() ushr 8) and 0xFF).toByte()
                                            outScratch[o++] = (s1.toInt() and 0xFF).toByte()
                                            outScratch[o++] = ((s1.toInt() ushr 8) and 0xFF).toByte()
                                        }
                                        out.write(outScratch, 0, needed)
                                        dataBytesWritten += needed.toLong()
                                    }
                                }
                                codec.releaseOutputBuffer(outIdx, false)
                                if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    sawOutputEos = true
                                    break
                                }
                            }
                        }
                        if (sawOutputEos) break
                        outIdx = codec.dequeueOutputBuffer(bufferInfo, 0L)
                    }
                }
            }

            // Patch exact RIFF/WAVE header (always stereo PCM_16).
            patchPcm16StereoWavHeader(outputWavFile, sampleRate, dataBytesWritten)
            onProgress(1f)
            DecodedWavInfo(
                wavFile = outputWavFile,
                sampleRateHz = sampleRate,
                channels = 2,
                totalFrames = dataBytesWritten / 4L
            )
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            extractor.release()
        }
    }

    private fun patchPcm16StereoWavHeader(wavFile: File, sampleRateHz: Int, dataBytes: Long) {
        val blockAlign: Short = 4
        val byteRate = sampleRateHz * 4
        val riffSize = (36L + dataBytes).coerceAtMost(0xFFFFFFFFL).toInt()
        val dataSize = dataBytes.coerceAtMost(0xFFFFFFFFL).toInt()
        val hdr = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(riffSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(1) // PCM
            putShort(2) // stereo
            putInt(sampleRateHz)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(16) // bits per sample
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }
        RandomAccessFile(wavFile, "rw").use { raf ->
            raf.seek(0L)
            raf.write(hdr.array())
        }
    }

    private fun findAudioTrackIndex(extractor: MediaExtractor): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith("audio/")) return i
        }
        return null
    }

    private fun writePcmBufferAsFloat32(
        buffer: ByteBuffer,
        pcmEncoding: Int,
        out: BufferedOutputStream,
        scratchIn: ByteArray
    ): Pair<Int, ByteArray> {
        val le = buffer.order(ByteOrder.LITTLE_ENDIAN)
        return if (pcmEncoding == android.media.AudioFormat.ENCODING_PCM_FLOAT) {
            val len = le.remaining()
            val count = len / 4
            val bytes = if (scratchIn.size >= len) scratchIn else ByteArray(len)
            le.get(bytes, 0, len)
            out.write(bytes, 0, len)
            count to bytes
        } else {
            val count = le.remaining() / 2
            val needed = count * 4
            val bytes = if (scratchIn.size >= needed) scratchIn else ByteArray(needed)
            val floatBuf = ByteBuffer.wrap(bytes, 0, needed).order(ByteOrder.LITTLE_ENDIAN)
            repeat(count) { floatBuf.putFloat(le.short / 32768.0f) }
            out.write(bytes, 0, needed)
            count to bytes
        }
    }
}
