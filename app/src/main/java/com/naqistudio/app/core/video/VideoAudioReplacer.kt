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
 * Phase 5 baseline: replaces the audio track of an MP4 video while copying the
 * original compressed video stream intact (`Stream Copy` — fast, zero quality loss).
 *
 * NOTE: Frame-exact video cutting (and synchronized `Speed up 2x/4x`) requires
 * video re-encoding because `MediaExtractor` seeks only to sync samples (keyframes).
 * That advanced cutter builds on top of this verified remuxer in a later step.
 */
object VideoAudioReplacer {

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

            videoExtractor.selectTrack(videoTrackIdx)
            audioExtractor.selectTrack(audioTrackIdx)

            muxer = MediaMuxer(outputMp4File.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outVideoTrack = muxer.addTrack(videoExtractor.getTrackFormat(videoTrackIdx))
            val outAudioTrack = muxer.addTrack(audioExtractor.getTrackFormat(audioTrackIdx))
            muxer.start()
            muxerStarted = true

            copyTrack(videoExtractor, muxer, outVideoTrack)
            copyTrack(audioExtractor, muxer, outAudioTrack)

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

    private fun copyTrack(extractor: MediaExtractor, muxer: MediaMuxer, outTrack: Int) {
        val buffer = ByteBuffer.allocate(1024 * 1024)
        val info = MediaCodec.BufferInfo()
        while (true) {
            buffer.clear()
            val sampleSize = extractor.readSampleData(buffer, 0)
            if (sampleSize < 0) break
            info.offset = 0
            info.size = sampleSize
            info.presentationTimeUs = extractor.sampleTime
            info.flags = extractor.sampleFlags
            muxer.writeSampleData(outTrack, buffer, info)
            extractor.advance()
        }
    }
}
