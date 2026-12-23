package com.naqistudio.app.ml.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.zip.ZipInputStream

data class CloudSeparationResult(
    val vocalsWav: File,
    val instrumentalWav: File,
    val elapsedMs: Long
)

/**
 * Lightweight zero-dependency HTTP client (`HttpURLConnection` + `ZipInputStream`)
 * connecting Naqi Studio to the user's own Modal / FastAPI GPU endpoint.
 */
object CloudSeparatorClient {

    suspend fun testHealth(serverUrl: String): String = withContext(Dispatchers.IO) {
        val base = CloudConfig.normalizeServerUrl(serverUrl)
        require(base.startsWith("https://") || base.startsWith("http://")) {
            "الرابط لازم يبدأ بـ https:// أو http://"
        }
        val conn = (URL("$base/health").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
        }
        try {
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)
                ?.use { it.readText() }
                .orEmpty()
            if (code !in 200..299) {
                error("السيرفر رجّع خطأ ($code): ${body.take(180)}")
            }
            "متصل بنجاح! ✅ ($code)"
        } finally {
            conn.disconnect()
        }
    }

    suspend fun separateOnline(
        config: CloudConfig,
        audioFile: File,
        uploadFilename: String,
        outVocalsWav: File,
        outInstrumentalWav: File,
        onStatus: (String) -> Unit = {}
    ): CloudSeparationResult = withContext(Dispatchers.IO) {
        val startMs = System.currentTimeMillis()
        val base = CloudConfig.normalizeServerUrl(config.serverUrl)
        require(base.startsWith("https://") || base.startsWith("http://")) {
            "أدخل رابط السيرفر (https://...) أولاً."
        }
        require(config.apiToken.isNotBlank()) {
            "أدخل API Token الخاص بسيرفرك أولاً."
        }
        require(audioFile.exists() && audioFile.length() > 0L) {
            "الملف الصوتي للرفع غير موجود."
        }

        val boundary = "----NaqiBoundary${UUID.randomUUID().toString().replace("-", "")}"
        val crlf = "\r\n"

        onStatus("جاري رفع الملف للسيرفر السحابي…")
        val conn = (URL("$base/separate").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            doInput = true
            connectTimeout = 30_000
            // First cold start on serverless GPU can take ~60-120s while downloading weights.
            readTimeout = 600_000
            setChunkedStreamingMode(64 * 1024)
            setRequestProperty("Authorization", "Bearer ${config.apiToken.trim()}")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }

        try {
            DataOutputStream(BufferedOutputStream(conn.outputStream, 64 * 1024)).use { out ->
                // Field: model_id
                out.writeBytes("--$boundary$crlf")
                out.writeBytes("Content-Disposition: form-data; name=\"model_id\"$crlf$crlf")
                out.writeBytes("${config.selectedModelId}$crlf")

                // Field: dereverb
                out.writeBytes("--$boundary$crlf")
                out.writeBytes("Content-Disposition: form-data; name=\"dereverb\"$crlf$crlf")
                out.writeBytes("${config.applyDereverb}$crlf")

                // Field: file
                val safeName = uploadFilename.replace("\"", "_")
                out.writeBytes("--$boundary$crlf")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"$safeName\"$crlf")
                out.writeBytes("Content-Type: application/octet-stream$crlf$crlf")

                FileInputStream(audioFile).use { fis ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = fis.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                    }
                }
                out.writeBytes("$crlf--$boundary--$crlf")
                out.flush()
            }

            onStatus("جاري الفصل على كارت الشاشة السحابي…")
            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                when (code) {
                    401 -> error("الـ API Token غير صحيح (401).")
                    413 -> error("حجم الملف أكبر من حد السيرفر (120 MB).")
                    else -> error("فشل الفصل السحابي ($code): ${errBody.take(240)}")
                }
            }

            onStatus("جاري تنزيل واستخراج المسارات…")
            outVocalsWav.parentFile?.mkdirs()
            var gotVocals = false
            var gotInst = false

            ZipInputStream(conn.inputStream).use { zis ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val lower = entry.name.lowercase()
                    val target = when {
                        lower.contains("vocal") -> {
                            gotVocals = true
                            outVocalsWav
                        }
                        lower.contains("instrument") -> {
                            gotInst = true
                            outInstrumentalWav
                        }
                        else -> null
                    }
                    if (target != null) {
                        FileOutputStream(target).use { fos ->
                            while (true) {
                                val read = zis.read(buf)
                                if (read <= 0) break
                                fos.write(buf, 0, read)
                            }
                        }
                    }
                    zis.closeEntry()
                }
            }

            check(gotVocals && gotInst) {
                "الرد السحابي لا يحتوي على vocals.wav و instrumental.wav."
            }

            CloudSeparationResult(
                vocalsWav = outVocalsWav,
                instrumentalWav = outInstrumentalWav,
                elapsedMs = System.currentTimeMillis() - startMs
            )
        } finally {
            conn.disconnect()
        }
    }
}
