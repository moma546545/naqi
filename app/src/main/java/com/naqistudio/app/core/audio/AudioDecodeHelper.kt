package com.naqistudio.app.core.audio

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Shared audio decoding & stem conversion utilities used by both `MainActivity`
 * and background `JobWatchWorker`.
 */
object AudioDecodeHelper {

    suspend fun ensureWavStem(
        context: Context,
        downloaded: File,
        targetWav: File,
        workDir: File,
        tempPcmName: String,
        keepRawMp3Path: File? = null,
        onStatus: (String) -> Unit = {}
    ): File? {
        val rawMp3Saved = if (keepRawMp3Path != null && downloaded.extension.equals("mp3", ignoreCase = true)) {
            downloaded.copyTo(keepRawMp3Path, overwrite = true)
            keepRawMp3Path
        } else {
            null
        }

        if (downloaded.extension.equals("wav", ignoreCase = true)) {
            if (downloaded.absolutePath != targetWav.absolutePath) {
                downloaded.copyTo(targetWav, overwrite = true)
                downloaded.delete()
            }
            return rawMp3Saved
        }

        onStatus("فك ضغط ${downloaded.name}…")
        val tmpPcm = File(workDir, tempPcmName)
        val decoded = MediaDecoder.decodeToFloatPcmFile(context, Uri.fromFile(downloaded), tmpPcm)
        withContext(Dispatchers.IO) {
            writeResampledWav(tmpPcm, targetWav, decoded.sampleRateHz, decoded.channels, decoded.sampleRateHz)
            tmpPcm.delete()
            downloaded.delete()
        }
        return rawMp3Saved
    }

    fun writeResampledWav(
        pcmFile: File,
        outWav: File,
        sourceSampleRate: Int,
        sourceChannels: Int,
        targetSampleRate: Int
    ) {
        val blockFrames = 16 * 1024
        val buf = ByteArray(blockFrames * sourceChannels * 4)
        WavWriter(outWav, targetSampleRate, channels = 2, WavWriter.Format.PCM_16).use { writer ->
            RandomAccessFile(pcmFile, "r").use { raf ->
                while (true) {
                    val read = raf.read(buf)
                    if (read <= 0) break
                    val floats = FloatArray(read / 4)
                    ByteBuffer.wrap(buf, 0, read).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
                    val frames = floats.size / sourceChannels
                    val stereo = if (sourceChannels == 2) floats else FloatArray(frames * 2).also { out ->
                        for (f in 0 until frames) {
                            if (sourceChannels == 1) {
                                val s = floats[f]
                                out[f * 2] = s
                                out[f * 2 + 1] = s
                            } else {
                                out[f * 2] = floats[f * sourceChannels]
                                out[f * 2 + 1] = floats[f * sourceChannels + 1]
                            }
                        }
                    }
                    val aligned = if (sourceSampleRate == targetSampleRate) {
                        stereo
                    } else {
                        Resampler.resampleInterleaved(stereo, 2, sourceSampleRate, targetSampleRate)
                    }
                    val peak = AudioGainUtils.measurePeak(aligned)
                    if (peak > 0.99f) AudioGainUtils.applyGainInPlace(aligned, AudioGainUtils.computeHeadroomGain(peak))
                    writer.writeSamples(aligned)
                }
            }
        }
    }
}
