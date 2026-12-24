package com.naqistudio.app.core.audio

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * Extracts normalized peak bins [0..1] from a WAV file by streaming in blocks,
 * with tiny binary peak caching (`~1 KB` per track) so opening Studio projects
 * and rendering mini-waveforms in Library rows is instantaneous.
 */
object WaveformExtractor {

    fun extractPeaks(
        wavFile: File,
        targetBars: Int = 220,
        cacheFile: File? = null
    ): FloatArray {
        if (!wavFile.exists() || targetBars <= 0) return FloatArray(0)

        if (cacheFile != null && cacheFile.exists() && cacheFile.lastModified() >= wavFile.lastModified()) {
            loadPeaksCache(cacheFile, targetBars)?.let { return it }
        }

        val header = AudioGainUtils.readWavHeader(wavFile)
        val totalFrames = header.totalFrames
        if (totalFrames <= 0L) return FloatArray(targetBars)

        val framesPerBar = maxOf(1L, totalFrames / targetBars)
        val peaks = FloatArray(targetBars)
        val bytesPerFrame = header.bytesPerFrame
        val buf = ByteArray(minOf(64 * 1024, maxOf(bytesPerFrame, (framesPerBar * bytesPerFrame).coerceAtMost(64 * 1024L).toInt())))

        RandomAccessFile(wavFile, "r").use { raf ->
            raf.seek(header.dataOffset)
            var frameIndex = 0L
            while (frameIndex < totalFrames) {
                val remainingBytes = (totalFrames - frameIndex) * bytesPerFrame
                val toRead = minOf(buf.size.toLong(), remainingBytes).toInt()
                val aligned = (toRead / bytesPerFrame) * bytesPerFrame
                if (aligned <= 0) break

                val read = raf.read(buf, 0, aligned)
                if (read <= 0) break
                val framesRead = read / bytesPerFrame
                val le = ByteBuffer.wrap(buf, 0, read).order(ByteOrder.LITTLE_ENDIAN)

                for (f in 0 until framesRead) {
                    var frameMax = 0f
                    for (ch in 0 until header.channels) {
                        val s = if (header.audioFormat == 3) {
                            abs(le.float)
                        } else {
                            abs(le.short / 32768.0f)
                        }
                        if (s > frameMax) frameMax = s
                    }
                    val barIdx = ((frameIndex + f) / framesPerBar).toInt().coerceIn(0, targetBars - 1)
                    if (frameMax > peaks[barIdx]) peaks[barIdx] = frameMax
                }
                frameIndex += framesRead
            }
        }

        val maxPeak = peaks.maxOrNull()?.coerceAtLeast(1e-4f) ?: 1f
        val normalized = FloatArray(peaks.size) { (peaks[it] / maxPeak).coerceIn(0f, 1f) }
        if (cacheFile != null) {
            runCatching { savePeaksCache(cacheFile, normalized) }
        }
        return normalized
    }

    fun loadPeaksCache(cacheFile: File, expectedBars: Int? = null): FloatArray? {
        if (!cacheFile.exists() || cacheFile.length() < 4L) return null
        return runCatching {
            DataInputStream(FileInputStream(cacheFile).buffered()).use { dis ->
                val count = dis.readInt()
                if (count <= 0 || count > 4096) return null
                if (expectedBars != null && count != expectedBars) return null
                FloatArray(count) { dis.readFloat().coerceIn(0f, 1f) }
            }
        }.getOrNull()
    }

    private fun savePeaksCache(cacheFile: File, peaks: FloatArray) {
        cacheFile.parentFile?.mkdirs()
        DataOutputStream(FileOutputStream(cacheFile).buffered()).use { dos ->
            dos.writeInt(peaks.size)
            for (v in peaks) dos.writeFloat(v)
        }
    }
}
