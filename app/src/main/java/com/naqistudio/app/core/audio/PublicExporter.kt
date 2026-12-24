package com.naqistudio.app.core.audio

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.net.toUri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

data class ExportedMediaResult(
    val uri: Uri,
    val displayPath: String,
    val mimeType: String
)

/**
 * Exports WAV / M4A / MP4 files to `Downloads/NaqiStudio` using `MediaStore` on Android 10+
 * (returning a directly shareable `content://` Uri without broad storage permissions),
 * with safe fallback to app-specific external storage on Android 9 (API 28).
 */
object PublicExporter {

    suspend fun saveToDownloads(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String
    ): ExportedMediaResult = withContext(Dispatchers.IO) {
        val relativeDir = "${Environment.DIRECTORY_DOWNLOADS}/NaqiStudio"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, displayName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, relativeDir)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val itemUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: error("تعذّر إنشاء ملف التصدير في Downloads/NaqiStudio.")

            try {
                resolver.openOutputStream(itemUri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(out, 64 * 1024)
                    }
                } ?: error("تعذّر فتح مجرى الكتابة للملف المصدّر.")

                values.clear()
                values.put(MediaStore.Downloads.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)

                ExportedMediaResult(
                    uri = itemUri,
                    displayPath = "Downloads/NaqiStudio/$displayName",
                    mimeType = mimeType
                )
            } catch (t: Throwable) {
                resolver.delete(itemUri, null, null)
                throw t
            }
        } else {
            val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS), "NaqiStudio")
                .apply { mkdirs() }
            val dst = File(outDir, displayName)
            sourceFile.copyTo(dst, overwrite = true)
            ExportedMediaResult(
                uri = dst.toUri(),
                displayPath = dst.absolutePath,
                mimeType = mimeType
            )
        }
    }

    /**
     * Saves separated audio stems directly into `Music/NaqiStudio/<subfolder>/` via MediaStore
     * so batch jobs (e.g. 20 songs) are immediately ready in the phone's Music/Files app with zero manual downloads.
     */
    suspend fun saveAudioToMusic(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
        subfolder: String = "NaqiStudio"
    ): ExportedMediaResult = withContext(Dispatchers.IO) {
        val cleanSub = subfolder.trim().trim('/').ifEmpty { "NaqiStudio" }
        val relativeDir = "${Environment.DIRECTORY_MUSIC}/$cleanSub"

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Audio.Media.DISPLAY_NAME, displayName)
                put(MediaStore.Audio.Media.MIME_TYPE, mimeType)
                put(MediaStore.Audio.Media.RELATIVE_PATH, relativeDir)
                put(MediaStore.Audio.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val itemUri = resolver.insert(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("تعذّر حفظ الملف في $relativeDir")
            try {
                resolver.openOutputStream(itemUri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(out, 128 * 1024)
                    }
                } ?: error("تعذّر فتح مجرى الكتابة للملف.")
                values.clear()
                values.put(MediaStore.Audio.Media.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
                ExportedMediaResult(
                    uri = itemUri,
                    displayPath = "Music/$cleanSub/$displayName",
                    mimeType = mimeType
                )
            } catch (t: Throwable) {
                resolver.delete(itemUri, null, null)
                throw t
            }
        } else {
            val outDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MUSIC), cleanSub).apply { mkdirs() }
            val dst = File(outDir, displayName)
            sourceFile.copyTo(dst, overwrite = true)
            ExportedMediaResult(
                uri = dst.toUri(),
                displayPath = dst.absolutePath,
                mimeType = mimeType
            )
        }
    }

    fun mimeTypeForAudioExt(ext: String): String = when (ext.lowercase()) {
        "mp3" -> "audio/mpeg"
        "m4a", "aac" -> "audio/mp4"
        "flac" -> "audio/flac"
        "ogg", "opus" -> "audio/ogg"
        "wav" -> "audio/wav"
        else -> "audio/*"
    }
}
