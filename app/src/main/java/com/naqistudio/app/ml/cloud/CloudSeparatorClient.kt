package com.naqistudio.app.ml.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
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
 * Zero-dependency async job client (`POST /jobs` -> poll `GET /jobs/{id}` -> download `/result`).
 * Prevents Cloudflare Error 524 (100s synchronous timeout) completely and shows live GPU status.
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
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                error("السيرفر رجّع خطأ ($code): ${body.take(180)}")
            }
            val cuda = runCatching { JSONObject(body).optBoolean("cuda", false) }.getOrDefault(false)
            if (cuda) "متصل • GPU جاهز ✅" else "متصل بنجاح ✅"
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
        val token = config.apiToken.trim()
        require(base.startsWith("https://") || base.startsWith("http://")) { "أدخل رابط السيرفر أولاً." }
        require(token.isNotBlank()) { "أدخل API Token أولاً." }
        require(audioFile.exists() && audioFile.length() > 0L) { "الملف الصوتي غير موجود." }

        // 1) Upload file -> receive job_id immediately (avoids Cloudflare 524!).
        val jobId = submitJob(base, token, config, audioFile, uploadFilename, onStatus)

        // 2) Poll job status every 2 seconds until done/failed.
        val maxWaitMs = 15 * 60 * 1000L
        while (System.currentTimeMillis() - startMs < maxWaitMs) {
            delay(2000L)
            val statusJson = pollJob(base, token, jobId)
            val status = statusJson.optString("status")
            val elapsedS = statusJson.optDouble("elapsed_s", 0.0).toInt()
            val sizeMb = if (statusJson.isNull("size_mb")) null else statusJson.optDouble("size_mb")

            when (status) {
                "queued" -> onStatus("في الطابور… (${elapsedS}s)")
                "loading_model" -> onStatus("تحميل الموديل على GPU… (${elapsedS}s)")
                "separating" -> onStatus("جاري الفصل على GPU… (${elapsedS}s)")
                "dereverb" -> onStatus("إزالة الصدى… (${elapsedS}s)")
                "packing" -> onStatus("تجهيز الملفات… (${elapsedS}s)")
                "done" -> {
                    val label = sizeMb?.let { "جاري تنزيل المسارات (${"%.1f".format(it)} MB)…" } ?: "جاري تنزيل المسارات…"
                    onStatus(label)
                    val (vOut, iOut) = downloadAndExtract(base, token, jobId, outVocalsWav, outInstrumentalWav, onStatus)
                    return@withContext CloudSeparationResult(
                        vocalsWav = vOut,
                        instrumentalWav = iOut,
                        elapsedMs = System.currentTimeMillis() - startMs
                    )
                }
                "failed" -> error(statusJson.optString("error", "فشل الفصل على السيرفر."))
                else -> onStatus("جاري المعالجة ($status)… (${elapsedS}s)")
            }
        }
        error("انتهى وقت الانتظار على السيرفر.")
    }

    private fun submitJob(
        base: String,
        token: String,
        config: CloudConfig,
        audioFile: File,
        uploadFilename: String,
        onStatus: (String) -> Unit
    ): String {
        val boundary = "----NaqiBoundary${UUID.randomUUID().toString().replace("-", "")}"
        val crlf = "\r\n"
        onStatus("جاري رفع الملف…")

        val conn = (URL("$base/jobs").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            doInput = true
            connectTimeout = 30_000
            readTimeout = 90_000
            setChunkedStreamingMode(64 * 1024)
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }

        try {
            DataOutputStream(BufferedOutputStream(conn.outputStream, 64 * 1024)).use { out ->
                out.writeBytes("--$boundary$crlf")
                out.writeBytes("Content-Disposition: form-data; name=\"model_id\"$crlf$crlf")
                out.writeBytes("${config.selectedModelId}$crlf")

                out.writeBytes("--$boundary$crlf")
                out.writeBytes("Content-Disposition: form-data; name=\"dereverb\"$crlf$crlf")
                out.writeBytes("${config.applyDereverb}$crlf")

                val safeName = uploadFilename.replace("\"", "_")
                out.writeBytes("--$boundary$crlf")
                out.writeBytes("Content-Disposition: form-data; name=\"file\"; filename=\"$safeName\"$crlf")
                out.writeBytes("Content-Type: application/octet-stream$crlf$crlf")

                val totalBytes = audioFile.length().coerceAtLeast(1L)
                var sentBytes = 0L
                var lastPct = -1
                FileInputStream(audioFile).use { fis ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val read = fis.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        sentBytes += read
                        val pct = ((sentBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
                        if (pct >= lastPct + 5 || pct == 100) {
                            lastPct = pct
                            onStatus("رفع الملف: $pct% (${"%.1f".format(sentBytes / 1048576.0)}/${"%.1f".format(totalBytes / 1048576.0)} MB)")
                        }
                    }
                }
                out.writeBytes("$crlf--$boundary--$crlf")
                out.flush()
            }

            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                when (code) {
                    401 -> error("الـ API Token غير صحيح (401).")
                    404 -> error("السيرفر قديم — حدّث كود kaggle_server.py أولاً (404).")
                    413 -> error("الملف أكبر من 120 MB.")
                    else -> error("فشل بدء المهمة ($code): ${body.take(200)}")
                }
            }
            return JSONObject(body).getString("job_id")
        } finally {
            conn.disconnect()
        }
    }

    private fun pollJob(base: String, token: String, jobId: String): JSONObject {
        val conn = (URL("$base/jobs/$jobId").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                error("خطأ في متابعة المهمة ($code): ${body.take(180)}")
            }
            return JSONObject(body)
        } finally {
            conn.disconnect()
        }
    }

    private fun downloadAndExtract(
        base: String,
        token: String,
        jobId: String,
        outVocalsWav: File,
        outInstrumentalWav: File,
        onStatus: (String) -> Unit
    ): Pair<File, File> {
        val conn = (URL("$base/jobs/$jobId/result").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 30_000
            readTimeout = 180_000
            setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            val code = conn.responseCode
            if (code !in 200..299) {
                val errBody = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                error("فشل تنزيل النتيجة ($code): ${errBody.take(180)}")
            }

            outVocalsWav.parentFile?.mkdirs()
            var vocalsFile: File? = null
            var instFile: File? = null

            ZipInputStream(conn.inputStream).use { zis ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val lower = entry.name.lowercase()
                    val ext = lower.substringAfterLast('.', "wav").takeIf { it.length in 2..4 } ?: "wav"
                    val target = when {
                        lower.contains("vocal") -> File(outVocalsWav.parentFile, "vocals_dl.$ext").also { vocalsFile = it }
                        lower.contains("instrument") -> File(outInstrumentalWav.parentFile, "inst_dl.$ext").also { instFile = it }
                        else -> null
                    }
                    if (target != null) {
                        var dlBytes = 0L
                        FileOutputStream(target).use { fos ->
                            while (true) {
                                val read = zis.read(buf)
                                if (read <= 0) break
                                fos.write(buf, 0, read)
                                dlBytes += read
                            }
                        }
                        onStatus("تم تنزيل ${target.name} (${"%.1f".format(dlBytes / 1048576.0)} MB)")
                    }
                    zis.closeEntry()
                }
            }

            val vOut = vocalsFile
            val iOut = instFile
            check(vOut != null && iOut != null) { "الرد لا يحتوي على مسارات الصوت والموسيقى." }
            return vOut to iOut
        } finally {
            conn.disconnect()
        }
    }
}
