package com.naqistudio.app.core.audio

import android.media.MediaCodec
import android.media.MediaFormat
import android.media.MediaMuxer
import android.os.Build
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Encodes a PCM_16 WAV file into `.ogg` (Opus) using Android 10+ native
 * `MediaCodec` (`audio/opus`) + `MediaMuxer` (`MUXER_OUTPUT_OGG`).
 * Automatically resamples non-48kHz audio to 48 kHz (required by Opus).
 */
object OggOpusExporter {

    private const val TIMEOUT_US = 5_000L
    private const val OPUS_SAMPLE_RATE = 48_000

    suspend fun exportFromWav(
        wavFile: File,
        outOggFile: File,
        bitrateBps: Int = 128_000,
        onProgress: (Float) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            error("تصدير OPUS / OGG يتطلب Android 10 أو أحدث — استخدم M4A بدلاً منه.")
        }
        val header = AudioGainUtils.readWavHeader(wavFile)
        require(header.audioFormat == 1 && header.bitsPerSample == 16) {
            "OggOpusExporter expects PCM_16 WAV input."
        }

        outOggFile.parentFile?.mkdirs()
        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_OPUS,
            OPUS_SAMPLE_RATE,
            header.channels
        ).apply {
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_OPUS)
        val muxer = MediaMuxer(outOggFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_OGG)
        var muxerStarted = false
        var trackIndex = -1
        var srcScratch = ByteArray(16 * 1024)
        var outScratch = ByteArray(32 * 1024)

        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            RandomAccessFile(wavFile, "r").use { raf ->
                raf.seek(header.dataOffset)
                var remaining = header.dataBytes
                var totalOutFramesFed = 0L
                val bufferInfo = MediaCodec.BufferInfo()
                var sawInputEos = false
                var sawOutputEos = false
                val bytesPerFrame = header.bytesPerFrame
                val needResample = header.sampleRateHz != OPUS_SAMPLE_RATE

                while (!sawOutputEos) {
                    if (!sawInputEos) {
                        val inIdx = codec.dequeueInputBuffer(TIMEOUT_US)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx) ?: continue
                            inBuf.clear()
                            if (remaining <= 0L) {
                                val ptsUs = (totalOutFramesFed * 1_000_000L) / OPUS_SAMPLE_RATE
                                codec.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                sawInputEos = true
                            } else {
                                val targetMaxBytes = if (needResample) {
                                    // Generous headroom for resampler rounding so chunks NEVER silently clip trailing frames.
                                    (((inBuf.remaining() - bytesPerFrame * 24).coerceAtLeast(bytesPerFrame) * header.sampleRateHz.toLong()) / OPUS_SAMPLE_RATE).toInt()
                                } else {
                                    inBuf.remaining()
                                }
                                val maxRead = minOf(targetMaxBytes.toLong(), remaining).toInt().coerceAtLeast(bytesPerFrame)
                                val aligned = (maxRead / bytesPerFrame) * bytesPerFrame
                                if (srcScratch.size < aligned) srcScratch = ByteArray(aligned)
                                val read = raf.read(srcScratch, 0, aligned)
                                if (read <= 0) {
                                    remaining = 0L
                                } else {
                                    val feedBytes: ByteArray
                                    val feedLen: Int
                                    val framesFedNow: Long
                                    if (needResample) {
                                        val samples = read / 2
                                        val leIn = ByteBuffer.wrap(srcScratch, 0, read).order(ByteOrder.LITTLE_ENDIAN)
                                        val floats = FloatArray(samples) { leIn.short / 32768.0f }
                                        val resampled = Resampler.resampleInterleaved(floats, header.channels, header.sampleRateHz, OPUS_SAMPLE_RATE)
                                        val needed = minOf(resampled.size * 2, inBuf.remaining())
                                        val alignedOut = (needed / bytesPerFrame) * bytesPerFrame
                                        val sampleCountOut = alignedOut / 2
                                        if (outScratch.size < alignedOut) outScratch = ByteArray(alignedOut)
                                        val leOut = ByteBuffer.wrap(outScratch, 0, alignedOut).order(ByteOrder.LITTLE_ENDIAN)
                                        for (i in 0 until sampleCountOut) {
                                            leOut.putShort((resampled[i].coerceIn(-1f, 1f) * 32767f).toInt().toShort())
                                        }
                                        feedBytes = outScratch
                                        feedLen = alignedOut
                                        framesFedNow = (alignedOut / bytesPerFrame).toLong()
                                    } else {
                                        feedBytes = srcScratch
                                        feedLen = read
                                        framesFedNow = (read / bytesPerFrame).toLong()
                                    }
                                    inBuf.put(feedBytes, 0, feedLen)
                                    val ptsUs = (totalOutFramesFed * 1_000_000L) / OPUS_SAMPLE_RATE
                                    codec.queueInputBuffer(inIdx, 0, feedLen, ptsUs, 0)
                                    remaining -= read.toLong()
                                    totalOutFramesFed += framesFedNow
                                    if (header.dataBytes > 0L) {
                                        onProgress(((header.dataBytes - remaining).toFloat() / header.dataBytes).coerceIn(0f, 1f))
                                    }
                                }
                            }
                        }
                    }

                    var outIdx = codec.dequeueOutputBuffer(bufferInfo, if (sawInputEos) TIMEOUT_US else 1_000L)
                    while (outIdx != MediaCodec.INFO_TRY_AGAIN_LATER) {
                        when {
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                check(!muxerStarted) { "Output format changed twice" }
                                trackIndex = muxer.addTrack(codec.outputFormat)
                                muxer.start()
                                muxerStarted = true
                            }
                            outIdx >= 0 -> {
                                val outBuf = codec.getOutputBuffer(outIdx)
                                if (outBuf != null && bufferInfo.size > 0 && muxerStarted) {
                                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                                        outBuf.position(bufferInfo.offset)
                                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                                        muxer.writeSampleData(trackIndex, outBuf, bufferInfo)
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

            onProgress(1f)
            outOggFile
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            if (muxerStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }
}
