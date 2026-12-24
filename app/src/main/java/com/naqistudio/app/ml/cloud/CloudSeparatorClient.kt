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
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.zip.ZipInputStream

data class CloudSeparationResult(
    val jobId: String,
    val vocalsFile: File,
    val instrumentalFile: File,
    val extraStemFiles: Map<String, File> = emptyMap(),
    val elapsedMs: Long
)

/**
 * Hardened async job client (`POST /jobs` -> poll `GET /jobs/{id}` -> download `/result`):
 * - Uses exact `setFixedLengthStreamingMode` instead of chunked upload (avoids Cloudflare/ISP resets).
 * - Uses `Connection: close` to prevent stale keep-alive sockets on Android.
 * - Retries transient `Connection reset` / 502 / 503 errors during upload, polling & downloads.
 * - Supports 2-stem, 4-stem (`htdemucs_ft`), and 6-stem (`htdemucs_6s`) bundles plus presets & quality.
 */
object CloudSeparatorClient {

    suspend fun testHealth(serverUrl: String): String = withContext(Dispatchers.IO) {
        val base = CloudConfig.normalizeServerUrl(serverUrl)
        require(base.startsWith("https://") || base.startsWith("http://")) {
            "الرابط لازم يبدأ بـ https:// أو http://"
        }
        var lastError: Throwable? = null
        for (attempt in 1..3) {
            val conn = (URL("$base/health").openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 15_000
                readTimeout = 20_000
                setRequestProperty("Connection", "close")
            }
            try {
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                if (code !in 200..299) {
                    error("السيرفر رجّع خطأ ($code): ${body.take(180)}")
                }
                val cuda = runCatching { JSONObject(body).optBoolean("cuda", false) }.getOrDefault(false)
                return@withContext if (cuda) "متصل • GPU جاهز" else "متصل بنجاح"
            } catch (e: IOException) {
                lastError = e
                if (attempt < 3) delay(1200L * attempt)
            } finally {
                conn.disconnect()
            }
        }
        throw (lastError ?: IOException("تعذّر الاتصال بالسيرفر."))
    }

    suspend fun submitJob(
        config: CloudConfig,
        audioFile: File,
        uploadFilename: String,
        onStatus: (String) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        val base = CloudConfig.normalizeServerUrl(config.serverUrl)
        val token = config.apiToken.trim()
        require(base.startsWith("https://") || base.startsWith("http://")) { "أدخل رابط السيرفر أولاً." }
        require(token.isNotBlank()) { "أدخل API Token أولاً." }
        require(audioFile.exists() && audioFile.length() > 0L) { "الملف الصوتي غير موجود." }
        submitJobWithRetry(base, token, config, audioFile, uploadFilename, onStatus)
    }

    suspend fun cancelJob(serverUrl: String, apiToken: String, jobId: String): Boolean = withContext(Dispatchers.IO) {
        val base = CloudConfig.normalizeServerUrl(serverUrl)
        val token = apiToken.trim()
        if (jobId.isBlank() || !(base.startsWith("https://") || base.startsWith("http://"))) return@withContext false
        val conn = (URL("$base/jobs/$jobId").openConnection() as HttpURLConnection).apply {
            requestMethod = "DELETE"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Connection", "close")
            setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            conn.responseCode in 200..299
        } catch (_: Exception) {
            false
        } finally {
            conn.disconnect()
        }
    }

    suspend fun pollAndDownloadJob(
        serverUrl: String,
        apiToken: String,
        jobId: String,
        workDir: File,
        startedAtMs: Long = System.currentTimeMillis(),
        onStatus: (String) -> Unit = {}
    ): CloudSeparationResult = withContext(Dispatchers.IO) {
        val base = CloudConfig.normalizeServerUrl(serverUrl)
        val token = apiToken.trim()
        val maxWaitMs = 20 * 60 * 1000L
        var consecutiveNetErrors = 0

        while (System.currentTimeMillis() - startedAtMs < maxWaitMs) {
            val statusJson = try {
                val res = pollJob(base, token, jobId)
                consecutiveNetErrors = 0
                res
            } catch (e: IOException) {
                consecutiveNetErrors++
                if (consecutiveNetErrors >= 6) throw e
                onStatus("إعادة الاتصال (${consecutiveNetErrors}/6)…")
                delay(1500L * consecutiveNetErrors)
                continue
            }

            val status = statusJson.optString("status")
            val elapsedS = statusJson.optDouble("elapsed_s", 0.0).toInt()
            val sizeMb = if (statusJson.isNull("size_mb")) null else statusJson.optDouble("size_mb")

            when (status) {
                "queued" -> onStatus("في الطابور… (${elapsedS}s)")
                "loading_model" -> onStatus("تحميل الموديل على GPU… (${elapsedS}s)")
                "separating" -> onStatus("جاري الفصل على GPU… (${elapsedS}s)")
                "retrying_low_vram" -> onStatus("ضبط الذاكرة التلقائي (batch=1)… (${elapsedS}s)")
                "dereverb" -> onStatus("إزالة الصدى… (${elapsedS}s)")
                "packing" -> onStatus("تجهيز المسارات… (${elapsedS}s)")
                "done" -> {
                    val label = sizeMb?.let { "جاري تنزيل المسارات (${"%.1f".format(it)} MB)…" } ?: "جاري تنزيل المسارات…"
                    onStatus(label)
                    val bundle = downloadWithRetry(base, token, jobId, workDir, onStatus)
                    return@withContext CloudSeparationResult(
                        jobId = jobId,
                        vocalsFile = bundle.vocalsFile,
                        instrumentalFile = bundle.instrumentalFile,
                        extraStemFiles = bundle.extraStems,
                        elapsedMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(1L)
                    )
                }
                "failed" -> error(statusJson.optString("error", "فشل الفصل على السيرفر."))
                else -> onStatus("جاري المعالجة ($status)… (${elapsedS}s)")
            }
            delay(2000L)
        }
        error("انتهى وقت الانتظار على السيرفر.")
    }

    private suspend fun submitJobWithRetry(
        base: String,
        token: String,
        config: CloudConfig,
        audioFile: File,
        uploadFilename: String,
        onStatus: (String) -> Unit
    ): String {
        var lastError: Throwable? = null
        for (attempt in 1..3) {
            try {
                return submitJobFixedLength(base, token, config, audioFile, uploadFilename, onStatus)
            } catch (e: IOException) {
                lastError = e
                if (attempt < 3) {
                    onStatus("تقطّع الاتصال أثناء الرفع — إعادة المحاولة ($attempt/3)…")
                    delay(1800L * attempt)
                }
            }
        }
        throw (lastError ?: IOException("فشل رفع الملف."))
    }

    private fun submitJobFixedLength(
        base: String,
        token: String,
        config: CloudConfig,
        audioFile: File,
        uploadFilename: String,
        onStatus: (String) -> Unit
    ): String {
        val boundary = "----NaqiBoundary${UUID.randomUUID().toString().replace("-", "")}"
        val crlf = "\r\n"
        val safeName = uploadFilename.replace("\"", "_")

        val headerBytes = buildString {
            fun appendField(name: String, value: String) {
                append("--$boundary$crlf")
                append("Content-Disposition: form-data; name=\"$name\"$crlf$crlf")
                append("$value$crlf")
            }
            appendField("model_id", config.selectedModelId)
            appendField("dereverb", config.applyDereverb.toString())
            appendField("preset", config.selectedPresetId)
            appendField("quality", config.selectedQualityId)
            appendField("output_format", config.selectedOutputFormatId)
            append("--$boundary$crlf")
            append("Content-Disposition: form-data; name=\"file\"; filename=\"$safeName\"$crlf")
            append("Content-Type: application/octet-stream$crlf$crlf")
        }.toByteArray(Charsets.UTF_8)

        val footerBytes = "$crlf--$boundary--$crlf".toByteArray(Charsets.UTF_8)
        val totalContentLength = headerBytes.size.toLong() + audioFile.length() + footerBytes.size.toLong()

        onStatus("جاري رفع الملف…")
        val conn = (URL("$base/jobs").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            doInput = true
            connectTimeout = 30_000
            readTimeout = 120_000
            setFixedLengthStreamingMode(totalContentLength)
            setRequestProperty("Connection", "close")
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }

        try {
            DataOutputStream(BufferedOutputStream(conn.outputStream, 64 * 1024)).use { out ->
                out.write(headerBytes)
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
                out.write(footerBytes)
                out.flush()
            }

            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                when (code) {
                    401 -> error("الـ API Token غير صحيح (401).")
                    404 -> error("حدّث كود kaggle_server.py أولاً (404).")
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
            setRequestProperty("Connection", "close")
            setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            val code = conn.responseCode
            if (code == 502 || code == 503 || code == 504) {
                throw IOException("Transient gateway error $code")
            }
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

    private data class DownloadedBundle(
        val vocalsFile: File,
        val instrumentalFile: File,
        val extraStems: Map<String, File>
    )

    private suspend fun downloadWithRetry(
        base: String,
        token: String,
        jobId: String,
        workDir: File,
        onStatus: (String) -> Unit
    ): DownloadedBundle {
        var lastError: Throwable? = null
        for (attempt in 1..3) {
            try {
                return downloadAndExtract(base, token, jobId, workDir, onStatus)
            } catch (e: IOException) {
                lastError = e
                if (attempt < 3) {
                    onStatus("تقطّع التنزيل — إعادة المحاولة ($attempt/3)…")
                    delay(1800L * attempt)
                }
            }
        }
        throw (lastError ?: IOException("فشل تنزيل النتيجة."))
    }

    private fun downloadAndExtract(
        base: String,
        token: String,
        jobId: String,
        workDir: File,
        onStatus: (String) -> Unit
    ): DownloadedBundle {
        val conn = (URL("$base/jobs/$jobId/result").openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 30_000
            readTimeout = 180_000
            setRequestProperty("Connection", "close")
            setRequestProperty("Authorization", "Bearer $token")
        }
        try {
            val code = conn.responseCode
            if (code == 502 || code == 503 || code == 504) {
                throw IOException("Transient download error $code")
            }
            if (code !in 200..299) {
                val errBody = conn.errorStream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                error("فشل تنزيل النتيجة ($code): ${errBody.take(180)}")
            }

            workDir.mkdirs()
            var vocalsFile: File? = null
            var instFile: File? = null
            val extraStems = linkedMapOf<String, File>()

            ZipInputStream(conn.inputStream).use { zis ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val entry = zis.nextEntry ?: break
                    val lower = entry.name.lowercase()
                    val ext = lower.substringAfterLast('.', "mp3").takeIf { it.length in 2..4 } ?: "mp3"
                    val stemKey = when {
                        lower.contains("instrument") || lower.contains("no_vocal") -> "instrumental"
                        lower.contains("vocal") -> "vocals"
                        lower.contains("drum") -> "drums"
                        lower.contains("bass") -> "bass"
                        lower.contains("guitar") -> "guitar"
                        lower.contains("piano") -> "piano"
                        lower.contains("other") -> "other"
                        else -> null
                    }
                    if (stemKey != null) {
                        val target = File(workDir, "${stemKey}_dl.$ext")
                        var dlBytes = 0L
                        var lastReportMs = 0L
                        BufferedOutputStream(FileOutputStream(target), 64 * 1024).use { fos ->
                            while (true) {
                                val read = zis.read(buf)
                                if (read <= 0) break
                                fos.write(buf, 0, read)
                                dlBytes += read
                                val now = System.currentTimeMillis()
                                if (now - lastReportMs >= 400L) {
                                    lastReportMs = now
                                    onStatus("تنزيل $stemKey: ${"%.1f".format(dlBytes / 1048576.0)} MB…")
                                }
                            }
                        }
                        when (stemKey) {
                            "vocals" -> vocalsFile = target
                            "instrumental" -> instFile = target
                            else -> extraStems[stemKey] = target
                        }
                        onStatus("تم تنزيل $stemKey (${"%.1f".format(dlBytes / 1048576.0)} MB)")
                    }
                    zis.closeEntry()
                }
            }

            val vOut = vocalsFile
            val iOut = instFile ?: extraStems["other"]
            check(vOut != null && iOut != null) { "الرد لا يحتوي على مسارات الصوت والموسيقى." }
            return DownloadedBundle(vOut, iOut, extraStems)
        } finally {
            conn.disconnect()
        }
    }
}
