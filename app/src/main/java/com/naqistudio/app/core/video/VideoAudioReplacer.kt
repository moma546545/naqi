package com.naqistudio.app.core.video

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer

/**
 * Replaces the audio track of an MP4 video while copying the original compressed
 * video stream intact (`Stream Copy` — fast, zero video quality loss).
 *
 * Properly **interleaves video and audio samples by presentation timestamp (`pts`)**
 * so long/high-bitrate MP4s never suffer A/V drift or bloated moov tables, and validates
 * codec compatibility early with clear Arabic error messages.
 */
object VideoAudioReplacer {

    private val SUPPORTED_VIDEO_MIMES = setOf(
        MediaFormat.MIMETYPE_VIDEO_AVC,
        MediaFormat.MIMETYPE_VIDEO_HEVC,
        MediaFormat.MIMETYPE_VIDEO_MPEG4,
        MediaFormat.MIMETYPE_VIDEO_H263
    )

    suspend fun replaceAudioStreamCopy(
        context: Context,
        sourceVideoUri: Uri,
        replacementM4aFile: File,
        outputMp4File: File
    ): File = withContext(Dispatchers.IO) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        var muxerStarted = false

        try {
            outputMp4File.parentFile?.mkdirs()
            videoExtractor.setDataSource(context, sourceVideoUri, null)
            audioExtractor.setDataSource(replacementM4aFile.absolutePath)

            val videoTrackIdx = findTrack(videoExtractor, "video/")
                ?: error("لا يوجد مسار فيديو في الملف المصدر.")
            val audioTrackIdx = findTrack(audioExtractor, "audio/")
                ?: error("لا يوجد مسار صوت في ملف M4A البديل.")

            val videoFormat = videoExtractor.getTrackFormat(videoTrackIdx)
            val videoMime = videoFormat.getString(MediaFormat.KEY_MIME).orEmpty()
            if (videoMime.isNotEmpty() && videoMime !in SUPPORTED_VIDEO_MIMES) {
                error("صيغة الفيديو ($videoMime) لا تدعم التبديل السريع داخل MP4. صدّر الصوت WAV/M4A أو حوّل الفيديو إلى MP4 (H.264/HEVC).")
            }

            videoExtractor.selectTrack(videoTrackIdx)
            audioExtractor.selectTrack(audioTrackIdx)

            muxer = MediaMuxer(outputMp4File.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outVideoTrack = muxer.addTrack(videoFormat)
            val outAudioTrack = muxer.addTrack(audioExtractor.getTrackFormat(audioTrackIdx))
            muxer.start()
            muxerStarted = true

            // Proper timestamp-interleaved muxing (video <= audio).
            val vidBuf = ByteBuffer.allocate(2 * 1024 * 1024)
            val audBuf = ByteBuffer.allocate(512 * 1024)
            val info = MediaCodec.BufferInfo()

            var vidTime = videoExtractor.sampleTime
            var audTime = audioExtractor.sampleTime
            val vidOffsetUs = if (vidTime > 0L) vidTime else 0L
            val audOffsetUs = if (audTime > 0L) audTime else 0L
            var vidDone = vidTime < 0L
            var audDone = audTime < 0L

            while (!vidDone || !audDone) {
                val relVid = if (vidDone) Long.MAX_VALUE else (vidTime - vidOffsetUs).coerceAtLeast(0L)
                val relAud = if (audDone) Long.MAX_VALUE else (audTime - audOffsetUs).coerceAtLeast(0L)
                val writeVideo = when {
                    vidDone -> false
                    audDone -> true
                    else -> relVid <= relAud
                }
                if (writeVideo) {
                    vidBuf.clear()
                    val size = videoExtractor.readSampleData(vidBuf, 0)
                    if (size < 0) {
                        vidDone = true
                    } else {
                        info.offset = 0
                        info.size = size
                        info.presentationTimeUs = relVid
                        info.flags = videoExtractor.sampleFlags
                        muxer.writeSampleData(outVideoTrack, vidBuf, info)
                        videoExtractor.advance()
                        vidTime = videoExtractor.sampleTime
                        if (vidTime < 0L) vidDone = true
                    }
                } else {
                    audBuf.clear()
                    val size = audioExtractor.readSampleData(audBuf, 0)
                    if (size < 0) {
                        audDone = true
                    } else {
                        info.offset = 0
                        info.size = size
                        info.presentationTimeUs = relAud
                        info.flags = audioExtractor.sampleFlags
                        muxer.writeSampleData(outAudioTrack, audBuf, info)
                        audioExtractor.advance()
                        audTime = audioExtractor.sampleTime
                        if (audTime < 0L) audDone = true
                    }
                }
            }

            outputMp4File
        } finally {
            videoExtractor.release()
            audioExtractor.release()
            if (muxerStarted) runCatching { muxer?.stop() }
            runCatching { muxer?.release() }
        }
    }

    private fun findTrack(extractor: MediaExtractor, mimePrefix: String): Int? {
        for (i in 0 until extractor.trackCount) {
            val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix)) return i
        }
        return null
    }
}
