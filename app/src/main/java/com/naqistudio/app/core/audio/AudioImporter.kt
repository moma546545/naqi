package com.naqistudio.app.core.audio

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Reads audio/video metadata directly from a SAF/Share Intent Uri without
 * requesting broad legacy storage permissions (Android 16 friendly).
 */
object AudioImporter {

    suspend fun inspect(context: Context, uri: Uri): AudioImportMetadata =
        withContext(Dispatchers.IO) {
            val contentResolver = context.contentResolver
            var displayName = uri.lastPathSegment ?: "media_file"
            var sizeBytes = -1L

            contentResolver.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        sizeBytes = cursor.getLong(sizeIdx)
                    }
                }
            }

            val mimeType = contentResolver.getType(uri) ?: "application/octet-stream"
            var durationMs = 0L
            var videoDurationMs = 0L
            var sampleRateHz: Int? = null
            var channelCount: Int? = null
            var hasVideoTrack = false

            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(context, uri, null)
                for (i in 0 until extractor.trackCount) {
                    val format = extractor.getTrackFormat(i)
                    val trackMime = format.getString(MediaFormat.KEY_MIME) ?: continue
                    if (trackMime.startsWith("video/")) {
                        hasVideoTrack = true
                        if (format.containsKey(MediaFormat.KEY_DURATION)) {
                            videoDurationMs = maxOf(videoDurationMs, format.getLong(MediaFormat.KEY_DURATION) / 1000L)
                        }
                    } else if (trackMime.startsWith("audio/") && sampleRateHz == null) {
                        if (format.containsKey(MediaFormat.KEY_SAMPLE_RATE)) {
                            sampleRateHz = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        }
                        if (format.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) {
                            channelCount = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        }
                        if (format.containsKey(MediaFormat.KEY_DURATION)) {
                            durationMs = format.getLong(MediaFormat.KEY_DURATION) / 1000L
                        }
                    }
                }
                if (videoDurationMs > durationMs) durationMs = videoDurationMs
            } finally {
                extractor.release()
            }

            AudioImportMetadata(
                uriString = uri.toString(),
                displayName = displayName,
                mimeType = mimeType,
                sizeBytes = sizeBytes,
                durationMs = durationMs,
                sampleRateHz = sampleRateHz,
                channelCount = channelCount,
                hasVideoTrack = hasVideoTrack
            )
        }
}
