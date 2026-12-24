package com.naqistudio.app.core.audio

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sqrt

/**
 * Streaming gain/headroom, mastering (-14 dBFS RMS proxy + fade in/out), and storage utilities.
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

    /**
     * Computes a safe linear mastering gain toward [targetRmsDb] (default -14 dBFS proxy for
     * Reels/YouTube loudness), capped to at most +12 dB boost and keeping peak <= [maxPeak].
     */
    fun computeRmsNormalizeGain(
        measuredRmsDb: Float,
        measuredPeak: Float,
        targetRmsDb: Float = -14f,
        maxPeak: Float = 0.944f,
        maxBoostDb: Float = 12f
    ): Float {
        if (!measuredRmsDb.isFinite() || measuredRmsDb <= -90f || !measuredPeak.isFinite() || measuredPeak <= 1e-6f) {
            return 1.0f
        }
        val deltaDb = (targetRmsDb - measuredRmsDb).coerceIn(-18f, maxBoostDb)
        val desiredGain = 10.0.pow(deltaDb / 20.0).toFloat()
        val peakCapGain = maxPeak / measuredPeak
        return minOf(desiredGain, peakCapGain).coerceAtLeast(0.05f)
    }

    /** Smooth linear fade-in at start and fade-out at end of an interleaved float buffer. */
    fun applyFadeInOut(
        samples: FloatArray,
        channels: Int,
        sampleRateHz: Int,
        fadeInMs: Long,
        fadeOutMs: Long
    ) {
        if (channels <= 0 || sampleRateHz <= 0) return
        val totalFrames = samples.size / channels
        if (totalFrames <= 1) return

        val inFrames = ((fadeInMs.coerceAtLeast(0L) * sampleRateHz) / 1000L).toInt().coerceAtMost(totalFrames / 2)
        for (f in 0 until inFrames) {
            val g = f.toFloat() / inFrames
            val base = f * channels
            for (ch in 0 until channels) samples[base + ch] *= g
        }
        val outFrames = ((fadeOutMs.coerceAtLeast(0L) * sampleRateHz) / 1000L).toInt().coerceAtMost(totalFrames / 2)
        for (f in 0 until outFrames) {
            val g = f.toFloat() / outFrames
            val base = (totalFrames - 1 - f) * channels
            for (ch in 0 until channels) samples[base + ch] *= g
        }
    }

    /** Returns `(rmsDb, peak)` across a PCM_16 or FLOAT_32 WAV file. */
    fun measureWavRmsAndPeak(wavFile: File): Pair<Float, Float> {
        val header = readWavHeader(wavFile)
        val buffer = ByteArray(64 * 1024)
        var peak = 0f
        var sumSq = 0.0
        var count = 0L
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
                        val s = le.float
                        val a = abs(s)
                        if (a > peak) peak = a
                        sumSq += s.toDouble() * s.toDouble()
                    }
                    count += floats
                } else if (header.bitsPerSample == 24) {
                    val samples24 = read / 3
                    var off = 0
                    repeat(samples24) {
                        val b0 = buffer[off].toInt() and 0xFF
                        val b1 = buffer[off + 1].toInt() and 0xFF
                        val b2 = buffer[off + 2].toInt()
                        val s = ((b2 shl 16) or (b1 shl 8) or b0) / 8388608.0f
                        val a = abs(s)
                        if (a > peak) peak = a
                        sumSq += s.toDouble() * s.toDouble()
                        off += 3
                    }
                    count += samples24
                } else {
                    val shorts = read / 2
                    repeat(shorts) {
                        val s = le.short / 32768.0f
                        val a = abs(s)
                        if (a > peak) peak = a
                        sumSq += s.toDouble() * s.toDouble()
                    }
                    count += shorts
                }
                remaining -= read.toLong()
            }
        }
        val rms = if (count > 0L) sqrt(sumSq / count) else 0.0
        val rmsDb = if (rms <= 1e-6) -120f else (20.0 * log10(rms)).toFloat()
        return rmsDb to peak
    }

    /** Computes total size in bytes of a file or directory tree safely. */
    fun folderSizeBytes(root: File?): Long {
        if (root == null || !root.exists()) return 0L
        if (root.isFile) return root.length()
        var total = 0L
        val stack = ArrayDeque<File>()
        stack.addLast(root)
        while (stack.isNotEmpty()) {
            val cur = stack.removeLast()
            val children = cur.listFiles() ?: continue
            for (c in children) {
                if (c.isFile) total += c.length() else if (c.isDirectory) stack.addLast(c)
            }
        }
        return total
    }

    /** Deletes all children inside [dir] without removing [dir] itself; returns freed bytes. */
    fun clearDirectoryContents(dir: File?): Long {
        if (dir == null || !dir.exists() || !dir.isDirectory) return 0L
        val before = folderSizeBytes(dir)
        dir.listFiles()?.forEach { it.deleteRecursively() }
        return before
    }

    fun formatSizeMb(bytes: Long): String {
        val mb = bytes / 1048576.0
        return if (mb >= 100.0) "${"%.0f".format(mb)} MB" else "${"%.1f".format(mb)} MB"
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
                } else if (header.bitsPerSample == 24) {
                    val samples24 = read / 3
                    var off = 0
                    repeat(samples24) {
                        val b0 = buffer[off].toInt() and 0xFF
                        val b1 = buffer[off + 1].toInt() and 0xFF
                        val b2 = buffer[off + 2].toInt()
                        val v = abs(((b2 shl 16) or (b1 shl 8) or b0) / 8388608.0f)
                        if (v > peak) peak = v
                        off += 3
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
