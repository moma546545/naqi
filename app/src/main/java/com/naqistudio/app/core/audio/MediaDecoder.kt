package com.naqistudio.app.core.audio

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

data class DecodedAudioInfo(
    val pcmFile: File,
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
            val spanUs = ((endUs ?: durationUs) - startUs).coerceAtLeast(1L)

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
                                if (ptsUs >= startUs) {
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
                                    totalSamples += writePcmBufferAsFloat32(outBuf, encoding, out)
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
        out: BufferedOutputStream
    ): Int {
        val le = buffer.order(ByteOrder.LITTLE_ENDIAN)
        return if (pcmEncoding == android.media.AudioFormat.ENCODING_PCM_FLOAT) {
            val count = le.remaining() / 4
            val bytes = ByteArray(count * 4)
            le.get(bytes)
            out.write(bytes)
            count
        } else {
            val count = le.remaining() / 2
            val floatBuf = ByteBuffer.allocate(count * 4).order(ByteOrder.LITTLE_ENDIAN)
            repeat(count) { floatBuf.putFloat(le.short / 32768.0f) }
            out.write(floatBuf.array())
            count
        }
    }
}
