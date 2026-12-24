package com.naqistudio.app.core.audio

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Streaming RIFF/WAV writer supporting PCM 16-bit and IEEE Float 32-bit.
 *
 * Used explicitly because Android's `MediaMuxer` targets MP4/WebM/3GP containers
 * and does NOT write WAV files.
 */
class WavWriter(
    file: File,
    private val sampleRateHz: Int,
    private val channels: Int,
    private val format: Format = Format.PCM_16
) : Closeable {

    enum class Format(val audioFormatTag: Short, val bitsPerSample: Short) {
        PCM_16(1, 16),
        PCM_24(1, 24),
        FLOAT_32(3, 32)
    }

    private val raf = RandomAccessFile(file, "rw")
    private var dataBytesWritten: Long = 0L
    private var closed = false

    init {
        require(sampleRateHz > 0) { "sampleRateHz must be > 0" }
        require(channels > 0) { "channels must be > 0" }
        raf.setLength(0L)
        writeHeader(0L)
    }

    fun writeSamples(interleavedSamples: FloatArray, count: Int = interleavedSamples.size) {
        check(!closed) { "WavWriter already closed" }
        require(count in 0..interleavedSamples.size) { "Invalid sample count" }
        if (count == 0) return

        val bytesPerSample = format.bitsPerSample / 8
        val byteBuf = ByteBuffer
            .allocate(count * bytesPerSample)
            .order(ByteOrder.LITTLE_ENDIAN)

        when (format) {
            Format.PCM_16 -> {
                for (i in 0 until count) {
                    val clamped = interleavedSamples[i].coerceIn(-1.0f, 1.0f)
                    val pcm = (clamped * 32767.0f).toInt().toShort()
                    byteBuf.putShort(pcm)
                }
            }
            Format.PCM_24 -> {
                for (i in 0 until count) {
                    val clamped = interleavedSamples[i].coerceIn(-1.0f, 1.0f)
                    val pcm = (clamped * 8388607.0f).toInt().coerceIn(-8388608, 8388607)
                    byteBuf.put((pcm and 0xFF).toByte())
                    byteBuf.put(((pcm ushr 8) and 0xFF).toByte())
                    byteBuf.put(((pcm ushr 16) and 0xFF).toByte())
                }
            }
            Format.FLOAT_32 -> {
                for (i in 0 until count) {
                    byteBuf.putFloat(interleavedSamples[i])
                }
            }
        }

        val bytes = byteBuf.array()
        raf.write(bytes)
        dataBytesWritten += bytes.size.toLong()
    }

    override fun close() {
        if (closed) return
        closed = true
        try {
            raf.seek(0L)
            writeHeader(dataBytesWritten)
        } finally {
            raf.close()
        }
    }

    private fun writeHeader(dataSize: Long) {
        val blockAlign = (channels * (format.bitsPerSample / 8)).toShort()
        val byteRate = sampleRateHz * blockAlign.toInt()
        val riffChunkSize = (36L + dataSize).coerceAtMost(0xFFFFFFFFL).toInt()
        val safeDataSize = dataSize.coerceAtMost(0xFFFFFFFFL).toInt()

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(riffChunkSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM / IEEE float fmt chunk size
            putShort(format.audioFormatTag)
            putShort(channels.toShort())
            putInt(sampleRateHz)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(format.bitsPerSample)
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(safeDataSize)
        }
        raf.write(header.array())
    }
}
