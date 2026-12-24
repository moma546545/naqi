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
        onProgress: (Float) -> Unit = {},
        onStatus: (String) -> Unit = {}
    ): File? {
        val ext = downloaded.extension.lowercase().ifEmpty { "mp3" }
        val rawSavedTarget = keepRawMp3Path?.let { File(it.parentFile, "${it.nameWithoutExtension}.$ext") }

        if (ext == "wav") {
            return withContext(Dispatchers.IO) {
                val hdr = runCatching { AudioGainUtils.readWavHeader(downloaded) }.getOrNull()
                val alreadyPlayablePcm16Stereo = hdr != null &&
                    hdr.audioFormat == 1 &&
                    hdr.bitsPerSample == 16 &&
                    hdr.channels == 2
                if (alreadyPlayablePcm16Stereo) {
                    if (downloaded.absolutePath != targetWav.absolutePath) {
                        if (targetWav.exists()) targetWav.delete()
                        if (!downloaded.renameTo(targetWav)) {
                            downloaded.copyTo(targetWav, overwrite = true)
                            downloaded.delete()
                        }
                    }
                    onProgress(1f)
                    targetWav
                } else if (hdr != null) {
                    // Convert 24-bit / Float32 / mono WAV into stereo PCM_16 so MultiTrackPlayer,
                    // GapRemover, and AAC/Opus encoders NEVER play loud garbage static!
                    convertWavToPcm16Stereo(downloaded, hdr, targetWav, onProgress)
                    if (rawSavedTarget != null) {
                        if (rawSavedTarget.exists()) rawSavedTarget.delete()
                        if (!downloaded.renameTo(rawSavedTarget)) {
                            downloaded.copyTo(rawSavedTarget, overwrite = true)
                            downloaded.delete()
                        }
                        rawSavedTarget
                    } else {
                        downloaded.delete()
                        targetWav
                    }
                } else {
                    MediaDecoder.decodeToPcm16WavDirect(context, Uri.fromFile(downloaded), targetWav, onProgress = onProgress)
                    if (rawSavedTarget != null) {
                        if (rawSavedTarget.exists()) rawSavedTarget.delete()
                        downloaded.renameTo(rawSavedTarget)
                        rawSavedTarget
                    } else {
                        downloaded.delete()
                        null
                    }
                }
            }
        }

        // Fast direct decode: MP3/FLAC/M4A/OGG -> stereo PCM_16 WAV with ZERO temp `.f32` file!
        onStatus("فك ضغط ${downloaded.name}…")
        MediaDecoder.decodeToPcm16WavDirect(context, Uri.fromFile(downloaded), targetWav, onProgress = onProgress)

        return withContext(Dispatchers.IO) {
            if (rawSavedTarget != null) {
                if (rawSavedTarget.exists()) rawSavedTarget.delete()
                if (!downloaded.renameTo(rawSavedTarget)) {
                    downloaded.copyTo(rawSavedTarget, overwrite = true)
                    downloaded.delete()
                }
                rawSavedTarget
            } else {
                downloaded.delete()
                null
            }
        }
    }

    private fun convertWavToPcm16Stereo(
        srcWav: File,
        hdr: AudioGainUtils.WavHeader,
        dstWav: File,
        onProgress: (Float) -> Unit
    ) {
        val blockFrames = 16 * 1024
        val buf = ByteArray(blockFrames * hdr.bytesPerFrame)
        dstWav.parentFile?.mkdirs()
        WavWriter(dstWav, hdr.sampleRateHz, channels = 2, WavWriter.Format.PCM_16).use { writer ->
            RandomAccessFile(srcWav, "r").use { raf ->
                raf.seek(hdr.dataOffset)
                var remaining = hdr.dataBytes
                var doneFrames = 0L
                val outStereo = FloatArray(blockFrames * 2)
                while (remaining > 0L) {
                    val toRead = minOf(buf.size.toLong(), remaining).toInt()
                    val aligned = (toRead / hdr.bytesPerFrame) * hdr.bytesPerFrame
                    if (aligned <= 0) break
                    val read = raf.read(buf, 0, aligned)
                    if (read <= 0) break
                    val framesRead = read / hdr.bytesPerFrame
                    val le = ByteBuffer.wrap(buf, 0, read).order(ByteOrder.LITTLE_ENDIAN)
                    val ch = hdr.channels
                    var byteOff = 0
                    for (f in 0 until framesRead) {
                        var s0 = 0f
                        var s1 = 0f
                        for (c in 0 until ch) {
                            val v = when {
                                hdr.audioFormat == 3 -> le.float
                                hdr.bitsPerSample == 24 -> {
                                    val b0 = buf[byteOff].toInt() and 0xFF
                                    val b1 = buf[byteOff + 1].toInt() and 0xFF
                                    val b2 = buf[byteOff + 2].toInt()
                                    byteOff += 3
                                    ((b2 shl 16) or (b1 shl 8) or b0) / 8388608.0f
                                }
                                hdr.bitsPerSample == 32 -> le.int / 2147483648.0f
                                else -> le.short / 32768.0f
                            }
                            if (c == 0) s0 = v else if (c == 1) s1 = v
                        }
                        if (ch == 1) s1 = s0
                        outStereo[f * 2] = s0.coerceIn(-1f, 1f)
                        outStereo[f * 2 + 1] = s1.coerceIn(-1f, 1f)
                    }
                    writer.writeSamples(outStereo, framesRead * 2)
                    remaining -= read.toLong()
                    doneFrames += framesRead
                    if (hdr.totalFrames > 0L) onProgress((doneFrames.toFloat() / hdr.totalFrames).coerceIn(0f, 1f))
                }
            }
        }
        onProgress(1f)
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
