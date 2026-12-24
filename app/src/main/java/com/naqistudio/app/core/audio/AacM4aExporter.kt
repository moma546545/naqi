package com.naqistudio.app.core.audio

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import kotlin.coroutines.coroutineContext

/**
 * Encodes a PCM_16 WAV file into M4A (AAC-LC) using Android's native
 * `MediaCodec` (encoder) + `MediaMuxer` (MP4 container), reusing a single
 * scratch buffer and draining all queued output buffers per pass.
 */
object AacM4aExporter {

    private const val TIMEOUT_US = 5_000L

    suspend fun exportFromWav(
        wavFile: File,
        outM4aFile: File,
        bitrateBps: Int = 256_000,
        onProgress: (Float) -> Unit = {}
    ): File = withContext(Dispatchers.IO) {
        val header = AudioGainUtils.readWavHeader(wavFile)
        require(header.audioFormat == 1 && header.bitsPerSample == 16) {
            "AacM4aExporter expects PCM_16 WAV input."
        }

        outM4aFile.parentFile?.mkdirs()
        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC,
            header.sampleRateHz,
            header.channels
        ).apply {
            setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrateBps)
            setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024)
        }

        val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        val muxer = MediaMuxer(outM4aFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
        var muxerStarted = false
        var trackIndex = -1
        var scratch = ByteArray(64 * 1024)
        var lastProgressMs = 0L
        var lastOutputMs = System.currentTimeMillis()
        var eosSentAtMs = 0L

        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            RandomAccessFile(wavFile, "r").use { raf ->
                raf.seek(header.dataOffset)
                var remaining = header.dataBytes
                var totalFramesFed = 0L
                val bufferInfo = MediaCodec.BufferInfo()
                var sawInputEos = false
                var sawOutputEos = false
                val bytesPerFrame = header.bytesPerFrame

                while (!sawOutputEos) {
                    coroutineContext.ensureActive()
                    val loopNow = System.currentTimeMillis()
                    if (sawInputEos && eosSentAtMs > 0L && loopNow - eosSentAtMs > 4_000L && loopNow - lastOutputMs > 2_500L) {
                        // Guard against MediaTek AAC encoders that swallow EOS and spin forever.
                        break
                    }
                    if (!sawInputEos) {
                        val inIdx = codec.dequeueInputBuffer(TIMEOUT_US)
                        if (inIdx >= 0) {
                            val inBuf = codec.getInputBuffer(inIdx) ?: continue
                            inBuf.clear()
                            if (remaining < bytesPerFrame.toLong()) {
                                val ptsUs = (totalFramesFed * 1_000_000L) / header.sampleRateHz
                                codec.queueInputBuffer(
                                    inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                sawInputEos = true
                                eosSentAtMs = System.currentTimeMillis()
                            } else {
                                val maxRead = minOf(inBuf.remaining().toLong(), remaining).toInt()
                                val aligned = (maxRead / bytesPerFrame) * bytesPerFrame
                                if (aligned <= 0) {
                                    remaining = 0L
                                } else {
                                    if (scratch.size < aligned) scratch = ByteArray(aligned)
                                    val read = raf.read(scratch, 0, aligned)
                                    if (read <= 0) {
                                        remaining = 0L
                                    } else {
                                        val alignedRead = (read / bytesPerFrame) * bytesPerFrame
                                        if (alignedRead <= 0) {
                                            remaining = 0L
                                        } else {
                                            inBuf.put(scratch, 0, alignedRead)
                                            val ptsUs = (totalFramesFed * 1_000_000L) / header.sampleRateHz
                                            codec.queueInputBuffer(inIdx, 0, alignedRead, ptsUs, 0)
                                            remaining -= alignedRead.toLong()
                                            totalFramesFed += (alignedRead / bytesPerFrame).toLong()
                                            val now = System.currentTimeMillis()
                                            if (header.totalFrames > 0L && now - lastProgressMs >= 150L) {
                                                lastProgressMs = now
                                                onProgress((totalFramesFed.toFloat() / header.totalFrames).coerceIn(0f, 1f))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }

                    var outIdx = codec.dequeueOutputBuffer(bufferInfo, if (sawInputEos) TIMEOUT_US else 1_000L)
                    while (outIdx != MediaCodec.INFO_TRY_AGAIN_LATER) {
                        lastOutputMs = System.currentTimeMillis()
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
            outM4aFile
        } finally {
            runCatching { codec.stop() }
            runCatching { codec.release() }
            if (muxerStarted) runCatching { muxer.stop() }
            runCatching { muxer.release() }
        }
    }
}
