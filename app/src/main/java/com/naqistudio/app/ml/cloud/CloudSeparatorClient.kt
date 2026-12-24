package com.naqistudio.app.ml.cloud

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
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

data class TranscribeResult(
    val language: String,
    val srt: String,
    val linesJson: String? = null
)

data class CloudSeparationResult(
    val jobId: String,
    val vocalsFile: File?,
    val instrumentalFile: File?,
    val extraStemFiles: Map<String, File> = emptyMap(),
    val elapsedMs: Long,
    val bpm: Int? = null,
    val musicalKey: String? = null,
    val gpuWaitMs: Long = 0L,
    val downloadMs: Long = 0L,
    val serverGpuSeconds: Double? = null,
    val keepModeId: String = CloudKeepMode.BOTH.id
)

data class CloudProgressUpdate(
    val progress: Float,
    val phaseIndex: Int, // 0 = prep/upload, 1 = gpu, 2 = download, 3 = local decode
    val statusText: String,
    val etaSeconds: Int? = null
)

/**
 * Hardened async job client (`POST /jobs` -> poll `GET /jobs/{id}` -> download `/result`):
 * - Uses exact `setFixedLengthStreamingMode` instead of chunked upload (avoids Cloudflare/ISP resets).
 * - Uses `Connection: close` to prevent stale keep-alive sockets on Android.
 * - Retries transient `Connection reset` / 502 / 503 errors during upload, polling & downloads.
 * - Supports 2-stem, 4-stem (`htdemucs_ft`), and 6-stem (`htdemucs_6s`) bundles plus presets & quality.
 */
object CloudSeparatorClient {

    @Volatile
    var useEnglish: Boolean = false

    suspend fun testHealth(serverUrl: String): String = withContext(Dispatchers.IO) {
        val base = CloudConfig.normalizeServerUrl(serverUrl)
        require(base.startsWith("https://") || base.startsWith("http://")) {
            if (useEnglish) "URL must start with https:// or http://" else "الرابط لازم يبدأ بـ https:// أو http://"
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
                val t0 = System.currentTimeMillis()
                val code = conn.responseCode
                val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                    ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                val rttMs = System.currentTimeMillis() - t0
                if (code !in 200..299) {
                    error(if (useEnglish) "Server returned error ($code): ${body.take(180)}" else "السيرفر رجّع خطأ ($code): ${body.take(180)}")
                }
                val json = runCatching { JSONObject(body) }.getOrNull()
                val cuda = json?.optBoolean("cuda", false) ?: false
                val gpus = json?.optInt("gpus", if (cuda) 1 else 0) ?: 0
                return@withContext when {
                    gpus >= 2 -> if (useEnglish) "Connected • ${gpus}× GPU • ${rttMs}ms" else "متصل • ${gpus}× GPU • ${rttMs}ms"
                    cuda -> if (useEnglish) "Connected • GPU ready • ${rttMs}ms" else "متصل • GPU جاهز • ${rttMs}ms"
                    else -> if (useEnglish) "Connected • ${rttMs}ms" else "متصل • ${rttMs}ms"
                }
            } catch (e: IOException) {
                lastError = e
                if (attempt < 3) delay(1200L * attempt)
            } finally {
                conn.disconnect()
            }
        }
        throw (lastError ?: IOException(if (useEnglish) "Could not reach server." else "تعذّر الاتصال بالسيرفر."))
    }

    suspend fun submitJob(
        config: CloudConfig,
        audioFile: File,
        uploadFilename: String,
        onProgress: (CloudProgressUpdate) -> Unit = {}
    ): String = withContext(Dispatchers.IO) {
        val base = CloudConfig.normalizeServerUrl(config.serverUrl)
        val token = config.apiToken.trim()
        require(base.startsWith("https://") || base.startsWith("http://")) { if (useEnglish) "Enter server URL first." else "أدخل رابط السيرفر أولاً." }
        require(token.isNotBlank()) { if (useEnglish) "Enter API Token first." else "أدخل API Token أولاً." }
        require(audioFile.exists() && audioFile.length() > 0L) { if (useEnglish) "Audio file not found." else "الملف الصوتي غير موجود." }
        submitJobWithRetry(base, token, config, audioFile, uploadFilename, onProgress)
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
        keepModeId: String = CloudKeepMode.BOTH.id,
        onProgress: (CloudProgressUpdate) -> Unit = {}
    ): CloudSeparationResult = withContext(Dispatchers.IO) {
        val base = CloudConfig.normalizeServerUrl(serverUrl)
        val token = apiToken.trim()
        val maxWaitMs = 20 * 60 * 1000L
        var consecutiveNetErrors = 0
        var lastGpuProgress = 0.28f

        while (System.currentTimeMillis() - startedAtMs < maxWaitMs) {
            val statusJson = try {
                val res = pollJob(base, token, jobId)
                consecutiveNetErrors = 0
                res
            } catch (e: IOException) {
                consecutiveNetErrors++
                if (consecutiveNetErrors >= 6) throw e
                onProgress(CloudProgressUpdate(lastGpuProgress, 1, if (useEnglish) "Reconnecting ($consecutiveNetErrors/6)…" else "إعادة الاتصال ($consecutiveNetErrors/6)…"))
                delay(1500L * consecutiveNetErrors)
                continue
            }

            val status = statusJson.optString("status")
            val elapsedS = statusJson.optDouble("elapsed_s", 0.0).toInt()
            val serverPct = statusJson.optDouble("progress", -1.0)
            val stepText = statusJson.optString("step_text", "")
            val etaS = if (statusJson.isNull("eta_s")) null else statusJson.optInt("eta_s").takeIf { it >= 0 }
            val sizeMb = if (statusJson.isNull("size_mb")) null else statusJson.optDouble("size_mb")
            val bpmVal = if (statusJson.isNull("bpm")) null else statusJson.optInt("bpm").takeIf { it > 0 }
            val keyVal = if (statusJson.isNull("musical_key")) null else statusJson.optString("musical_key").takeIf { it.isNotBlank() }
            val serverGpuS = if (statusJson.isNull("gpu_s")) null else statusJson.optDouble("gpu_s").takeIf { it >= 0.0 }

            val mappedGpu = if (serverPct >= 0.0) {
                (0.26f + (serverPct.toFloat().coerceIn(0f, 100f) / 100f) * 0.52f).coerceIn(0.26f, 0.78f)
            } else {
                // Smooth fallback curve if talking to an older server without live `progress`.
                (0.28f + (1f - kotlin.math.exp(-elapsedS / 45f)) * 0.46f).coerceIn(0.28f, 0.74f)
            }
            if (mappedGpu > lastGpuProgress) lastGpuProgress = mappedGpu
            val stepSuffix = if (stepText.isNotBlank()) " • $stepText" else ""

            when (status) {
                "queued" -> onProgress(CloudProgressUpdate(maxOf(lastGpuProgress, 0.25f), 1, if (useEnglish) "Queued…" else "في الطابور…", etaS))
                "loading_model" -> onProgress(CloudProgressUpdate(maxOf(lastGpuProgress, 0.27f), 1, if (useEnglish) "Loading model on GPU…" else "تحميل الموديل على GPU…", etaS))
                "separating" -> onProgress(CloudProgressUpdate(lastGpuProgress, 1, if (useEnglish) "Separating on GPU$stepSuffix" else "فصل على GPU$stepSuffix", etaS))
                "retrying_low_vram" -> onProgress(CloudProgressUpdate(lastGpuProgress, 1, if (useEnglish) "Adjusting GPU memory…" else "ضبط ذاكرة GPU تلقائياً…", etaS))
                "dereverb" -> onProgress(CloudProgressUpdate(lastGpuProgress, 1, if (useEnglish) "Removing reverb$stepSuffix" else "إزالة الصدى$stepSuffix", etaS))
                "packing" -> onProgress(CloudProgressUpdate(maxOf(lastGpuProgress, 0.77f), 1, if (useEnglish) "Packing stems…" else "ضغط المسارات بسرعة…", etaS))
                "done" -> {
                    val gpuDoneMs = System.currentTimeMillis()
                    val label = if (useEnglish) { sizeMb?.let { "Downloading stems (${"%.1f".format(it)} MB)…" } ?: "Downloading stems…" } else { sizeMb?.let { "تنزيل المسارات (${"%.1f".format(it)} MB)…" } ?: "تنزيل المسارات…" }
                    onProgress(CloudProgressUpdate(0.78f, 2, label, null))
                    val bundle = downloadWithRetry(base, token, jobId, workDir, sizeMb, keepModeId, onProgress)
                    val dlDoneMs = System.currentTimeMillis()
                    return@withContext CloudSeparationResult(
                        jobId = jobId,
                        vocalsFile = bundle.vocalsFile,
                        instrumentalFile = bundle.instrumentalFile,
                        extraStemFiles = bundle.extraStems,
                        elapsedMs = (dlDoneMs - startedAtMs).coerceAtLeast(1L),
                        bpm = bpmVal,
                        musicalKey = keyVal,
                        gpuWaitMs = (gpuDoneMs - startedAtMs).coerceAtLeast(0L),
                        downloadMs = (dlDoneMs - gpuDoneMs).coerceAtLeast(0L),
                        serverGpuSeconds = serverGpuS,
                        keepModeId = keepModeId
                    )
                }
                "failed" -> error(statusJson.optString("error", if (useEnglish) "Separation failed on server." else "فشل الفصل على السيرفر."))
                else -> onProgress(CloudProgressUpdate(lastGpuProgress, 1, if (useEnglish) "Processing ($status)…" else "معالجة ($status)…", etaS))
            }
            delay(1500L)
        }
        error(if (useEnglish) "Timed out waiting on server." else "انتهى وقت الانتظار على السيرفر.")
    }

    private suspend fun submitJobWithRetry(
        base: String,
        token: String,
        config: CloudConfig,
        audioFile: File,
        uploadFilename: String,
        onProgress: (CloudProgressUpdate) -> Unit
    ): String {
        var lastError: Throwable? = null
        for (attempt in 1..3) {
            try {
                return submitJobFixedLength(base, token, config, audioFile, uploadFilename, onProgress)
            } catch (e: IOException) {
                lastError = e
                if (attempt < 3) {
                    onProgress(CloudProgressUpdate(0.04f, 0, if (useEnglish) "Upload interrupted — retrying ($attempt/3)…" else "تقطّع الرفع — إعادة المحاولة ($attempt/3)…"))
                    delay(1800L * attempt)
                }
            }
        }
        throw (lastError ?: IOException(if (useEnglish) "File upload failed." else "فشل رفع الملف."))
    }

    private fun submitJobFixedLength(
        base: String,
        token: String,
        config: CloudConfig,
        audioFile: File,
        uploadFilename: String,
        onProgress: (CloudProgressUpdate) -> Unit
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
            appendField("keep_stems", config.selectedKeepModeId)
            append("--$boundary$crlf")
            append("Content-Disposition: form-data; name=\"file\"; filename=\"$safeName\"$crlf")
            append("Content-Type: application/octet-stream$crlf$crlf")
        }.toByteArray(Charsets.UTF_8)

        val footerBytes = "$crlf--$boundary--$crlf".toByteArray(Charsets.UTF_8)
        val totalContentLength = headerBytes.size.toLong() + audioFile.length() + footerBytes.size.toLong()

        onProgress(CloudProgressUpdate(0.04f, 0, if (useEnglish) "Uploading file…" else "جاري رفع الملف…"))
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
            val uploadStartMs = System.currentTimeMillis()
            DataOutputStream(BufferedOutputStream(conn.outputStream, 256 * 1024)).use { out ->
                out.write(headerBytes)
                val totalBytes = audioFile.length().coerceAtLeast(1L)
                var sentBytes = 0L
                var lastReportMs = 0L
                FileInputStream(audioFile).use { fis ->
                    val buf = ByteArray(256 * 1024)
                    while (true) {
                        val read = fis.read(buf)
                        if (read <= 0) break
                        out.write(buf, 0, read)
                        sentBytes += read
                        val now = System.currentTimeMillis()
                        if (now - lastReportMs >= 200L || sentBytes == totalBytes) {
                            lastReportMs = now
                            val frac = (sentBytes.toFloat() / totalBytes).coerceIn(0f, 1f)
                            val elapsedSec = ((now - uploadStartMs) / 1000.0).coerceAtLeast(0.25)
                            val bytesPerSec = sentBytes / elapsedSec
                            val etaS = if (bytesPerSec > 1024) ((totalBytes - sentBytes) / bytesPerSec).toInt() else null
                            val pct = (frac * 100f).toInt()
                            onProgress(
                                CloudProgressUpdate(
                                    progress = 0.04f + frac * 0.20f,
                                    phaseIndex = 0,
                                    statusText = if (useEnglish) "Uploading: $pct% (${"%.1f".format(sentBytes / 1048576.0)}/${"%.1f".format(totalBytes / 1048576.0)} MB)" else "رفع الملف: $pct% (${"%.1f".format(sentBytes / 1048576.0)}/${"%.1f".format(totalBytes / 1048576.0)} MB)",
                                    etaSeconds = etaS
                                )
                            )
                        }
                    }
                }
                out.write(footerBytes)
                out.flush()
            }

            onProgress(CloudProgressUpdate(0.24f, 0, if (useEnglish) "Confirming job on server…" else "تأكيد المهمة على السيرفر…"))
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                when (code) {
                    401 -> error(if (useEnglish) "Invalid API Token (401)." else "الـ API Token غير صحيح (401).")
                    404 -> error(if (useEnglish) "Update kaggle_server.py first (404)." else "حدّث كود kaggle_server.py أولاً (404).")
                    413 -> error(if (useEnglish) "File exceeds 120 MB limit." else "الملف أكبر من 120 MB.")
                    else -> error(if (useEnglish) "Failed to start job ($code): ${body.take(200)}" else "فشل بدء المهمة ($code): ${body.take(200)}")
                }
            }
            return JSONObject(body).getString("job_id")
        } finally {
            conn.disconnect()
        }
    }

    suspend fun transcribeVocals(
        serverUrl: String,
        apiToken: String,
        vocalsFile: File,
        language: String = "auto"
    ): TranscribeResult = withContext(Dispatchers.IO) {
        val base = CloudConfig.normalizeServerUrl(serverUrl)
        val token = apiToken.trim()
        require(base.startsWith("https://") || base.startsWith("http://")) { if (useEnglish) "Enter server URL first." else "أدخل رابط السيرفر أولاً." }
        require(token.isNotBlank()) { if (useEnglish) "Enter API Token first." else "أدخل API Token أولاً." }
        require(vocalsFile.exists() && vocalsFile.length() > 0L) { if (useEnglish) "Vocals file not found." else "ملف الصوت غير موجود." }

        val boundary = "----NaqiSrt${UUID.randomUUID().toString().replace("-", "")}"
        val crlf = "\r\n"
        val headerBytes = buildString {
            append("--$boundary$crlf")
            append("Content-Disposition: form-data; name=\"language\"$crlf$crlf")
            append("$language$crlf")
            append("--$boundary$crlf")
            append("Content-Disposition: form-data; name=\"file\"; filename=\"${vocalsFile.name}\"$crlf")
            append("Content-Type: application/octet-stream$crlf$crlf")
        }.toByteArray(Charsets.UTF_8)
        val footerBytes = "$crlf--$boundary--$crlf".toByteArray(Charsets.UTF_8)
        val totalLen = headerBytes.size.toLong() + vocalsFile.length() + footerBytes.size.toLong()

        val conn = (URL("$base/transcribe").openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            doInput = true
            connectTimeout = 30_000
            readTimeout = 240_000
            setFixedLengthStreamingMode(totalLen)
            setRequestProperty("Connection", "close")
            setRequestProperty("Authorization", "Bearer $token")
            setRequestProperty("Content-Type", "multipart/form-data; boundary=$boundary")
        }
        try {
            DataOutputStream(BufferedOutputStream(conn.outputStream, 128 * 1024)).use { out ->
                out.write(headerBytes)
                FileInputStream(vocalsFile).use { fis ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        val r = fis.read(buf)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                    }
                }
                out.write(footerBytes)
                out.flush()
            }
            val code = conn.responseCode
            val body = (if (code in 200..299) conn.inputStream else conn.errorStream)
                ?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            if (code !in 200..299) error(if (useEnglish) "Lyrics transcription failed ($code): ${body.take(180)}" else "فشل استخراج الكلمات ($code): ${body.take(180)}")
            val json = JSONObject(body)
            val linesJson = json.optJSONArray("lines")?.takeIf { it.length() > 0 }?.toString()
            TranscribeResult(
                language = json.optString("language", language),
                srt = json.optString("srt", ""),
                linesJson = linesJson
            )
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
                error(if (useEnglish) "Job polling error ($code): ${body.take(180)}" else "خطأ في متابعة المهمة ($code): ${body.take(180)}")
            }
            return JSONObject(body)
        } finally {
            conn.disconnect()
        }
    }

    private data class DownloadedBundle(
        val vocalsFile: File?,
        val instrumentalFile: File?,
        val extraStems: Map<String, File>
    )

    private suspend fun downloadWithRetry(
        base: String,
        token: String,
        jobId: String,
        workDir: File,
        expectedSizeMb: Double?,
        keepModeId: String,
        onProgress: (CloudProgressUpdate) -> Unit
    ): DownloadedBundle {
        var lastError: Throwable? = null
        for (attempt in 1..3) {
            try {
                return downloadAndExtract(base, token, jobId, workDir, expectedSizeMb, keepModeId, onProgress)
            } catch (e: IOException) {
                lastError = e
                if (attempt < 3) {
                    onProgress(CloudProgressUpdate(0.78f, 2, if (useEnglish) "Download interrupted — retrying ($attempt/3)…" else "تقطّع التنزيل — إعادة المحاولة ($attempt/3)…"))
                    delay(1800L * attempt)
                }
            }
        }
        throw (lastError ?: IOException(if (useEnglish) "Failed to download result." else "فشل تنزيل النتيجة."))
    }

    private fun downloadAndExtract(
        base: String,
        token: String,
        jobId: String,
        workDir: File,
        expectedSizeMb: Double?,
        keepModeId: String,
        onProgress: (CloudProgressUpdate) -> Unit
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
                error(if (useEnglish) "Failed to download result ($code): ${errBody.take(180)}" else "فشل تنزيل النتيجة ($code): ${errBody.take(180)}")
            }

            val totalExpected = conn.contentLengthLong.takeIf { it > 0L }
                ?: expectedSizeMb?.let { (it * 1048576.0).toLong() }?.takeIf { it > 0L }
                ?: 0L
            val dlStartMs = System.currentTimeMillis()
            var totalDownloaded = 0L
            var lastReportMs = 0L

            workDir.mkdirs()
            var vocalsFile: File? = null
            var instFile: File? = null
            val extraStems = linkedMapOf<String, File>()

            ZipInputStream(BufferedInputStream(conn.inputStream, 256 * 1024)).use { zis ->
                val buf = ByteArray(256 * 1024)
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
                        BufferedOutputStream(FileOutputStream(target), 256 * 1024).use { fos ->
                            while (true) {
                                val read = zis.read(buf)
                                if (read <= 0) break
                                fos.write(buf, 0, read)
                                totalDownloaded += read
                                val now = System.currentTimeMillis()
                                if (now - lastReportMs >= 200L) {
                                    lastReportMs = now
                                    val frac = if (totalExpected > 0L) (totalDownloaded.toFloat() / totalExpected).coerceIn(0f, 1f) else 0.5f
                                    val elapsedSec = ((now - dlStartMs) / 1000.0).coerceAtLeast(0.25)
                                    val bps = totalDownloaded / elapsedSec
                                    val etaS = if (totalExpected > totalDownloaded && bps > 1024) ((totalExpected - totalDownloaded) / bps).toInt() else null
                                    val msg = if (totalExpected > 0L) {
                                        if (useEnglish) "Downloading stems: ${(frac * 100).toInt()}% (${"%.1f".format(totalDownloaded / 1048576.0)}/${"%.1f".format(totalExpected / 1048576.0)} MB)" else "تنزيل المسارات: ${(frac * 100).toInt()}% (${"%.1f".format(totalDownloaded / 1048576.0)}/${"%.1f".format(totalExpected / 1048576.0)} MB)"
                                    } else {
                                        if (useEnglish) "Downloading $stemKey: ${"%.1f".format(totalDownloaded / 1048576.0)} MB…" else "تنزيل $stemKey: ${"%.1f".format(totalDownloaded / 1048576.0)} MB…"
                                    }
                                    onProgress(CloudProgressUpdate(0.78f + frac * 0.14f, 2, msg, etaS))
                                }
                            }
                        }
                        when (stemKey) {
                            "vocals" -> vocalsFile = target
                            "instrumental" -> instFile = target
                            else -> extraStems[stemKey] = target
                        }
                    }
                    zis.closeEntry()
                }
            }

            onProgress(CloudProgressUpdate(0.92f, 3, if (useEnglish) "Download complete — preparing stems…" else "اكتمل التنزيل — تجهيز المسارات…", null))
            val vOut = vocalsFile
            val iOut = instFile ?: extraStems["other"]
            val hasRequested = when (keepModeId) {
                CloudKeepMode.VOCALS.id -> vOut != null
                CloudKeepMode.INSTRUMENTAL.id -> iOut != null
                else -> (vOut != null && iOut != null) || (vOut != null || iOut != null)
            }
            check(hasRequested) { if (useEnglish) "Response is missing the requested stem." else "الرد لا يحتوي على المسار المطلوب." }
            return DownloadedBundle(vOut, iOut, extraStems)
        } finally {
            conn.disconnect()
        }
    }
}
