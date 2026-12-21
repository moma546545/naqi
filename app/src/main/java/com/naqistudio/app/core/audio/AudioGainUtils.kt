package com.naqistudio.app.core.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Streaming gain/headroom utilities.
 *
 * Added after Phase 0 found hot tracks (e.g. `mosafer_20s.wav`, peak=1.154) clip
 * when written directly to 16-bit PCM without headroom protection.
 */
object AudioGainUtils {

    /** Computes linear gain factor so peak stays at or below [targetPeak] (default -0.5 dBFS ≈ 0.944f). */
    fun computeHeadroomGain(measuredPeak: Float, targetPeak: Float = 0.944f): Float {
        if (!measuredPeak.isFinite() || measuredPeak <= targetPeak || measuredPeak <= 0f) {
            return 1.0f
        }
        return targetPeak / measuredPeak
    }

    /** Measures max absolute amplitude across a float buffer. */
    fun measurePeak(samples: FloatArray, count: Int = samples.size): Float {
        var peak = 0f
        for (i in 0 until count) {
            val a = abs(samples[i])
            if (a > peak) peak = a
        }
        return peak
    }

    /** Applies gain in-place with soft safety clamp. */
    fun applyGainInPlace(samples: FloatArray, gain: Float, count: Int = samples.size) {
        if (gain == 1.0f) return
        for (i in 0 until count) {
            samples[i] = (samples[i] * gain).coerceIn(-1.0f, 1.0f)
        }
    }

    /** Scans a standard 16-bit PCM WAV file and returns peak amplitude in [0, 1]. */
    fun measureWavPeak(wavFile: File): Float {
        val header = readWavHeader(wavFile)
        val buffer = ByteArray(64 * 1024)
        var peak = 0f
        RandomAccessFile(wavFile, "r").use { raf ->
            raf.seek(header.dataOffset)
            var remaining = header.dataBytes
            while (remaining > 0L) {
                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                val read = raf.read(buffer, 0, toRead)
                if (read <= 0) break
                val le = ByteBuffer.wrap(buffer, 0, read).order(ByteOrder.LITTLE_ENDIAN)
                if (header.audioFormat == 3) {
                    val floats = read / 4
                    repeat(floats) {
                        val v = abs(le.float)
                        if (v > peak) peak = v
                    }
                } else {
                    val shorts = read / 2
                    repeat(shorts) {
                        val v = abs(le.short / 32768.0f)
                        if (v > peak) peak = v
                    }
                }
                remaining -= read.toLong()
            }
        }
        return peak
    }

    data class WavHeader(
        val sampleRateHz: Int,
        val channels: Int,
        val bitsPerSample: Int,
        val audioFormat: Int,
        val dataOffset: Long,
        val dataBytes: Long
    ) {
        val bytesPerFrame: Int get() = channels * (bitsPerSample / 8)
        val totalFrames: Long get() = if (bytesPerFrame > 0) dataBytes / bytesPerFrame else 0L
        val durationMs: Long get() = if (sampleRateHz > 0) (totalFrames * 1000L) / sampleRateHz else 0L
    }

    /** Minimal RIFF/WAV chunk parser handling standard 44-byte and extended headers safely. */
    fun readWavHeader(file: File): WavHeader {
        RandomAccessFile(file, "r").use { raf ->
            val riff = ByteArray(12)
            raf.readFully(riff)
            val riffMagic = String(riff, 0, 4, Charsets.US_ASCII)
            val waveMagic = String(riff, 8, 4, Charsets.US_ASCII)
            require(riffMagic == "RIFF" && waveMagic == "WAVE") { "Not a valid WAV file: ${file.name}" }

            var audioFormat = 1
            var channels = 2
            var sampleRate = 44100
            var bitsPerSample = 16
            var dataOffset = 44L
            var dataBytes = 0L

            var pos = 12L
            val length = raf.length()
            val chunkHdr = ByteArray(8)
            while (pos + 8 <= length) {
                raf.seek(pos)
                raf.readFully(chunkHdr)
                val id = String(chunkHdr, 0, 4, Charsets.US_ASCII)
                val size = ByteBuffer.wrap(chunkHdr, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
                val payloadPos = pos + 8
                when (id) {
                    "fmt " -> {
                        val fmt = ByteArray(minOf(size, 40L).toInt())
                        raf.readFully(fmt)
                        val bb = ByteBuffer.wrap(fmt).order(ByteOrder.LITTLE_ENDIAN)
                        audioFormat = bb.getShort(0).toInt() and 0xFFFF
                        channels = bb.getShort(2).toInt() and 0xFFFF
                        sampleRate = bb.getInt(4)
                        bitsPerSample = bb.getShort(14).toInt() and 0xFFFF
                    }
                    "data" -> {
                        dataOffset = payloadPos
                        dataBytes = minOf(size, length - payloadPos)
                        break
                    }
                }
                pos = payloadPos + size + (size and 1L)
            }
            return WavHeader(sampleRate, channels, bitsPerSample, audioFormat, dataOffset, dataBytes)
        }
    }
}
