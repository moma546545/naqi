package com.naqistudio.app.ml.offline

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import kotlin.coroutines.coroutineContext

enum class OfflineQualityMode(
    val id: String,
    val overlapRatio: Float,
    val labelAr: String,
    val labelEn: String
) {
    FAST("fast", 0.0f, "سريع (مرور واحد)", "Fast (1 pass)"),
    BALANCED("balanced", 0.25f, "متوازن (أنعم)", "Balanced (smoother)");

    fun displayLabel(isEn: Boolean): String = if (isEn) labelEn else labelAr

    companion object {
        fun fromId(id: String): OfflineQualityMode = entries.firstOrNull { it.id == id } ?: FAST
    }
}

enum class OfflineAccelMode(
    val id: String,
    val labelAr: String,
    val labelEn: String
) {
    XNNPACK("xnnpack", "XNNPACK (أضمن وأثبت)", "XNNPACK (best stability)"),
    NNAPI_AUTO("nnapi", "NNAPI تلقائي", "NNAPI Auto");

    fun displayLabel(isEn: Boolean): String = if (isEn) labelEn else labelAr

    companion object {
        fun fromId(id: String): OfflineAccelMode = entries.firstOrNull { it.id == id } ?: XNNPACK
    }
}

data class OfflineModelSpec(
    val id: String,
    val fileName: String,
    val label: String,
    val descAr: String,
    val descEn: String,
    val downloadUrl: String,
    val expectedBytes: Long,
    val nFft: Int,
    val hopLength: Int,
    val dimF: Int,
    val dimT: Int,
    val compensate: Float,
    val primaryIsVocals: Boolean
) {
    val sizeMb: Int get() = (expectedBytes / (1024L * 1024L)).toInt()
    fun displayDesc(isEn: Boolean): String = if (isEn) descEn else descAr
}

data class OfflineConfig(
    val useOfflineEngine: Boolean = false,
    val selectedModelId: String = OfflineModelCatalog.DEFAULT_MODEL_ID,
    val qualityModeId: String = OfflineQualityMode.FAST.id,
    val accelModeId: String = OfflineAccelMode.XNNPACK.id,
    val cpuThreads: Int = 0 // 0 = Auto (tuned to big ARM64 cores)
) {
    val model: OfflineModelSpec get() = OfflineModelCatalog.byId(selectedModelId)
    val quality: OfflineQualityMode get() = OfflineQualityMode.fromId(qualityModeId)
    val accel: OfflineAccelMode get() = OfflineAccelMode.fromId(accelModeId)

    fun resolvedThreads(): Int {
        if (cpuThreads in 1..8) return cpuThreads
        val cores = Runtime.getRuntime().availableProcessors()
        // Target big performance cores (typically 2-4 on MediaTek Dimensity/Helio) without little-core contention.
        return minOf(4, maxOf(2, cores / 2))
    }
}

/**
 * Official byte-exact UVR MDX-Net ONNX models downloaded on-demand from `TRvlvr/model_repo`.
 * Specs match `aaatmy/uvr-mdx-net-onnx/manifest.json` & UVR `model_data_new.json`.
 */
object OfflineModelCatalog {
    const val DEFAULT_MODEL_ID = "kim_vocal_2"

    val models: List<OfflineModelSpec> = listOf(
        OfflineModelSpec(
            id = "kim_vocal_2",
            fileName = "Kim_Vocal_2.onnx",
            label = "Kim Vocal 2",
            descAr = "الأفضل للصوت • 64 MB",
            descEn = "Best vocals • 64 MB",
            downloadUrl = "https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/Kim_Vocal_2.onnx",
            expectedBytes = 66_759_214L,
            nFft = 7680,
            hopLength = 1024,
            dimF = 3072,
            dimT = 256,
            compensate = 1.009f,
            primaryIsVocals = true
        ),
        OfflineModelSpec(
            id = "voc_ft",
            fileName = "UVR-MDX-NET-Voc_FT.onnx",
            label = "UVR Voc_FT",
            descAr = "صوت استوديو نقي • 64 MB",
            descEn = "Studio vocals • 64 MB",
            downloadUrl = "https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/UVR-MDX-NET-Voc_FT.onnx",
            expectedBytes = 66_762_490L,
            nFft = 7680,
            hopLength = 1024,
            dimF = 3072,
            dimT = 256,
            compensate = 1.021f,
            primaryIsVocals = true
        ),
        OfflineModelSpec(
            id = "inst_hq_4",
            fileName = "UVR-MDX-NET-Inst_HQ_4.onnx",
            label = "Inst HQ 4",
            descAr = "الأسرع للموسيقى • 56 MB",
            descEn = "Fastest music • 56 MB",
            downloadUrl = "https://github.com/TRvlvr/model_repo/releases/download/all_public_uvr_models/UVR-MDX-NET-Inst_HQ_4.onnx",
            expectedBytes = 59_074_342L,
            nFft = 5120,
            hopLength = 1024,
            dimF = 2560,
            dimT = 256,
            compensate = 1.019f,
            primaryIsVocals = false
        )
    )

    fun byId(id: String): OfflineModelSpec = models.firstOrNull { it.id == id } ?: models.first()
}

class OfflineModelStore(context: Context) {

    private val appContext = context.applicationContext
    private val prefs = appContext.getSharedPreferences("naqi_offline_prefs", Context.MODE_PRIVATE)
    private val modelsDir = File(appContext.filesDir, "offline_models").apply { mkdirs() }

    fun load(): OfflineConfig = OfflineConfig(
        useOfflineEngine = prefs.getBoolean(KEY_USE_OFFLINE, false),
        selectedModelId = prefs.getString(KEY_MODEL_ID, OfflineModelCatalog.DEFAULT_MODEL_ID)
            ?: OfflineModelCatalog.DEFAULT_MODEL_ID,
        qualityModeId = prefs.getString(KEY_QUALITY, OfflineQualityMode.FAST.id)
            ?: OfflineQualityMode.FAST.id,
        accelModeId = prefs.getString(KEY_ACCEL, OfflineAccelMode.XNNPACK.id)
            ?: OfflineAccelMode.XNNPACK.id,
        cpuThreads = prefs.getInt(KEY_THREADS, 0)
    )

    fun save(config: OfflineConfig) {
        prefs.edit()
            .putBoolean(KEY_USE_OFFLINE, config.useOfflineEngine)
            .putString(KEY_MODEL_ID, config.selectedModelId)
            .putString(KEY_QUALITY, config.qualityModeId)
            .putString(KEY_ACCEL, config.accelModeId)
            .putInt(KEY_THREADS, config.cpuThreads)
            .apply()
    }

    fun modelFile(spec: OfflineModelSpec): File = File(modelsDir, spec.fileName)

    fun isDownloaded(spec: OfflineModelSpec): Boolean {
        val f = modelFile(spec)
        return f.exists() && f.length() >= (spec.expectedBytes * 0.95).toLong()
    }

    fun downloadedIds(): Set<String> = OfflineModelCatalog.models
        .filter { isDownloaded(it) }
        .map { it.id }
        .toSet()

    fun totalDownloadedBytes(): Long = OfflineModelCatalog.models
        .map { modelFile(it) }
        .filter { it.exists() }
        .sumOf { it.length() }

    fun deleteModel(spec: OfflineModelSpec): Boolean {
        File(modelsDir, "${spec.fileName}.part").delete()
        val f = modelFile(spec)
        return if (f.exists()) f.delete() else false
    }

    suspend fun downloadModel(
        spec: OfflineModelSpec,
        isEn: Boolean,
        onProgress: (Float, String) -> Unit
    ): File = withContext(Dispatchers.IO) {
        modelsDir.mkdirs()
        val dest = modelFile(spec)
        if (isDownloaded(spec)) {
            onProgress(1f, if (isEn) "Ready" else "جاهز")
            return@withContext dest
        }
        val part = File(modelsDir, "${spec.fileName}.part")
        val existingBytes = if (part.exists() && part.length() < spec.expectedBytes) part.length() else 0L
        if (existingBytes == 0L && part.exists()) part.delete()

        val conn = (URL(spec.downloadUrl).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 60_000
            setRequestProperty("User-Agent", "NaqiStudio-Android")
            if (existingBytes > 0L) setRequestProperty("Range", "bytes=$existingBytes-")
        }
        try {
            val code = conn.responseCode
            val resumeAccepted = existingBytes > 0L && code == 206
            if (code !in 200..299) {
                error(if (isEn) "Download failed ($code)" else "فشل تنزيل الموديل ($code)")
            }
            val startBytes = if (resumeAccepted) existingBytes else 0L
            val contentLen = conn.contentLengthLong.takeIf { it > 0L }
            val totalExpected = if (resumeAccepted && contentLen != null) startBytes + contentLen
                else contentLen ?: spec.expectedBytes

            var done = startBytes
            var lastTickMs = 0L
            val tStart = System.currentTimeMillis()
            BufferedInputStream(conn.inputStream, 128 * 1024).use { inp ->
                BufferedOutputStream(FileOutputStream(part, resumeAccepted), 128 * 1024).use { out ->
                    val buf = ByteArray(128 * 1024)
                    while (true) {
                        coroutineContext.ensureActive()
                        val r = inp.read(buf)
                        if (r <= 0) break
                        out.write(buf, 0, r)
                        done += r
                        val now = System.currentTimeMillis()
                        if (now - lastTickMs >= 160L || done >= totalExpected) {
                            lastTickMs = now
                            val frac = (done.toFloat() / totalExpected.coerceAtLeast(1L)).coerceIn(0f, 1f)
                            val elapsedS = ((now - tStart).coerceAtLeast(1L)) / 1000.0
                            val mbPerS = ((done - startBytes) / 1048576.0) / elapsedS
                            val label = if (isEn) {
                                "${"%.1f".format(done / 1048576.0)}/${"%.1f".format(totalExpected / 1048576.0)} MB • ${"%.1f".format(mbPerS)} MB/s"
                            } else {
                                "${"%.1f".format(done / 1048576.0)}/${"%.1f".format(totalExpected / 1048576.0)} MB • ${"%.1f".format(mbPerS)} م.ب/ث"
                            }
                            onProgress(frac, label)
                        }
                    }
                }
            }

            if (part.length() < (spec.expectedBytes * 0.95).toLong()) {
                error(if (isEn) "Download incomplete — retry" else "التنزيل ناقص — أعد المحاولة")
            }
            if (dest.exists()) dest.delete()
            if (!part.renameTo(dest)) {
                part.copyTo(dest, overwrite = true)
                part.delete()
            }
            onProgress(1f, if (isEn) "Ready" else "جاهز")
            dest
        } finally {
            conn.disconnect()
        }
    }

    companion object {
        private const val KEY_USE_OFFLINE = "use_offline_engine"
        private const val KEY_MODEL_ID = "selected_model_id"
        private const val KEY_QUALITY = "quality_mode_id"
        private const val KEY_ACCEL = "accel_mode_id"
        private const val KEY_THREADS = "cpu_threads"
    }
}
