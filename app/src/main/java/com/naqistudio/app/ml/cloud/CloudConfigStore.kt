package com.naqistudio.app.ml.cloud

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

data class CloudModelOption(
    val id: String,
    val label: String,
    val description: String
)

enum class CloudPreset(val id: String, val label: String, val hint: String) {
    STANDARD("standard", "عادي", "اختيار الموديل يدوياً"),
    ACAPELLA("acapella", "أكابيلا", "BS-RoFormer + إزالة الصدى"),
    KARAOKE("karaoke", "كاريوكي", "موسيقى صافية بأقل صوت بشري"),
    PODCAST("podcast", "بودكاست", "عزل + إزالة صدى + كشف سكاتات"),
    STEMS4("stems4", "4 مسارات", "صوت • طبول • باص • أخرى"),
    STEMS6("stems6", "6 مسارات", "صوت • طبول • باص • جيتار • بيانو • أخرى");

    companion object {
        fun fromId(id: String): CloudPreset = entries.firstOrNull { it.id == id } ?: STANDARD
    }
}

enum class CloudQuality(val id: String, val label: String) {
    FAST("fast", "سريع"),
    BALANCED("balanced", "متوازن"),
    QUALITY("quality", "أقصى جودة");

    companion object {
        fun fromId(id: String): CloudQuality = entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

enum class CloudOutputFormat(val id: String, val label: String, val hint: String) {
    MP3("mp3", "MP3", "خفيف ومتوافق"),
    FLAC("flac", "FLAC", "بدون أي فقدان"),
    M4A("m4a", "M4A", "AAC نقي"),
    OGG("ogg", "OPUS", "أصغر حجم"),
    WAV("wav", "WAV", "خام 24-bit");

    companion object {
        fun fromId(id: String): CloudOutputFormat = entries.firstOrNull { it.id == id } ?: MP3
    }
}

@Serializable
private data class QrPairingPayload(
    val url: String = "",
    val token: String = ""
)

data class CloudConfig(
    val serverUrl: String = "",
    val apiToken: String = "",
    val selectedModelId: String = DEFAULT_CLOUD_MODEL,
    val applyDereverb: Boolean = false,
    val selectedPresetId: String = CloudPreset.STANDARD.id,
    val selectedQualityId: String = CloudQuality.BALANCED.id,
    val selectedOutputFormatId: String = CloudOutputFormat.MP3.id
) {
    val isConfigured: Boolean
        get() = normalizeServerUrl(serverUrl).startsWith("https://") ||
            normalizeServerUrl(serverUrl).startsWith("http://")

    val preset: CloudPreset get() = CloudPreset.fromId(selectedPresetId)
    val quality: CloudQuality get() = CloudQuality.fromId(selectedQualityId)
    val outputFormat: CloudOutputFormat get() = CloudOutputFormat.fromId(selectedOutputFormatId)

    companion object {
        const val DEFAULT_CLOUD_MODEL = "mdx23c_instvoc_hq"
        private val qrJson = Json { ignoreUnknownKeys = true }

        val supportedModels: List<CloudModelOption> = listOf(
            CloudModelOption("mdx23c_instvoc_hq", "MDX23C HQ", "الأفضل يومياً"),
            CloudModelOption("bs_roformer_317", "BS-RoFormer", "أعلى نقاء"),
            CloudModelOption("inst_hq_5", "Inst_HQ_5", "الأسرع")
        )

        fun normalizeServerUrl(raw: String): String = raw.trim().trimEnd('/')

        /**
         * Parses QR code content printed by `kaggle_server.py`:
         * `{"url":"https://xxx.trycloudflare.com","token":"..."}`
         */
        fun parseQrPayload(raw: String): Pair<String, String>? {
            val trimmed = raw.trim()
            if (!trimmed.startsWith("{")) return null
            val parsed = runCatching { qrJson.decodeFromString<QrPairingPayload>(trimmed) }.getOrNull() ?: return null
            val normUrl = normalizeServerUrl(parsed.url)
            val cleanToken = parsed.token.trim()
            if (!(normUrl.startsWith("https://") || normUrl.startsWith("http://")) || cleanToken.isEmpty()) {
                return null
            }
            return normUrl to cleanToken
        }
    }
}

class CloudConfigStore(context: Context) {
    private val prefs = context.getSharedPreferences("naqi_cloud_prefs", Context.MODE_PRIVATE)

    fun load(): CloudConfig = CloudConfig(
        serverUrl = prefs.getString(KEY_URL, "").orEmpty(),
        apiToken = prefs.getString(KEY_TOKEN, "").orEmpty(),
        selectedModelId = prefs.getString(KEY_MODEL, CloudConfig.DEFAULT_CLOUD_MODEL)
            ?: CloudConfig.DEFAULT_CLOUD_MODEL,
        applyDereverb = prefs.getBoolean(KEY_DEREVERB, false),
        selectedPresetId = prefs.getString(KEY_PRESET, CloudPreset.STANDARD.id) ?: CloudPreset.STANDARD.id,
        selectedQualityId = prefs.getString(KEY_QUALITY, CloudQuality.BALANCED.id) ?: CloudQuality.BALANCED.id,
        selectedOutputFormatId = prefs.getString(KEY_OUTPUT_FMT, CloudOutputFormat.MP3.id) ?: CloudOutputFormat.MP3.id
    )

    fun save(config: CloudConfig) {
        prefs.edit()
            .putString(KEY_URL, CloudConfig.normalizeServerUrl(config.serverUrl))
            .putString(KEY_TOKEN, config.apiToken.trim())
            .putString(KEY_MODEL, config.selectedModelId)
            .putBoolean(KEY_DEREVERB, config.applyDereverb)
            .putString(KEY_PRESET, config.selectedPresetId)
            .putString(KEY_QUALITY, config.selectedQualityId)
            .putString(KEY_OUTPUT_FMT, config.selectedOutputFormatId)
            .apply()
    }

    companion object {
        private const val KEY_URL = "server_url"
        private const val KEY_TOKEN = "api_token"
        private const val KEY_MODEL = "model_id"
        private const val KEY_DEREVERB = "apply_dereverb"
        private const val KEY_PRESET = "preset_id"
        private const val KEY_QUALITY = "quality_id"
        private const val KEY_OUTPUT_FMT = "output_format_id"
    }
}
