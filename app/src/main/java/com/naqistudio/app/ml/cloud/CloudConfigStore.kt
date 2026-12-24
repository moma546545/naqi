package com.naqistudio.app.ml.cloud

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class CloudModelOption(
    val id: String,
    val label: String,
    val description: String,
    val descriptionEn: String = description
) {
    fun displayDescription(isEn: Boolean): String = if (isEn) descriptionEn else description
}

enum class CloudPreset(val id: String, val label: String, val hint: String, val labelEn: String, val hintEn: String) {
    STANDARD("standard", "عادي", "اختيار الموديل يدوياً", "Standard", "Pick model manually"),
    ACAPELLA("acapella", "أكابيلا", "Mel-RoFormer + إزالة الصدى", "Acapella", "Mel-RoFormer + De-Reverb"),
    KARAOKE("karaoke", "كاريوكي برو", "عزل المطرب وحفظ الكورال الخلفي", "Karaoke Pro", "Remove lead, keep backing"),
    ENSEMBLE("ensemble", "أعلى جودة عالمياً", "BS+Mel بالتوازي على T4×2", "Ensemble HD", "BS + Mel in parallel on 2× GPU"),
    PODCAST("podcast", "بودكاست", "عزل + إزالة صدى + كشف سكاتات", "Podcast", "Clean voice + gap detection"),
    STEMS4("stems4", "4 مسارات", "صوت • طبول • باص • أخرى", "4 Stems", "Vocals • Drums • Bass • Other"),
    STEMS6("stems6", "6 مسارات", "صوت • طبول • باص • جيتار • بيانو • أخرى", "6 Stems", "Vocals • Drums • Bass • Guitar • Piano • Other");

    fun displayLabel(isEn: Boolean): String = if (isEn) labelEn else label
    fun displayHint(isEn: Boolean): String = if (isEn) hintEn else hint

    companion object {
        fun fromId(id: String): CloudPreset = entries.firstOrNull { it.id == id } ?: STANDARD
    }
}

enum class CloudQuality(val id: String, val label: String, val labelEn: String) {
    FAST("fast", "سريع", "Fast"),
    BALANCED("balanced", "متوازن", "Balanced"),
    QUALITY("quality", "أقصى جودة", "Max");

    fun displayLabel(isEn: Boolean): String = if (isEn) labelEn else label

    companion object {
        fun fromId(id: String): CloudQuality = entries.firstOrNull { it.id == id } ?: BALANCED
    }
}

enum class CloudOutputFormat(val id: String, val label: String, val hint: String, val hintEn: String) {
    MP3("mp3", "MP3", "سريع ومتوافق", "Fast & universal"),
    OGG("ogg", "OPUS", "الأسرع تحميلاً", "Fastest download"),
    M4A("m4a", "M4A", "AAC نقي وسريع", "Clean AAC"),
    FLAC("flac", "FLAC", "ضخم • تحميل أبطأ", "Lossless • larger"),
    WAV("wav", "WAV", "الأضخم • خام 24-bit", "Raw 24-bit • largest");

    fun displayHint(isEn: Boolean): String = if (isEn) hintEn else hint

    companion object {
        fun fromId(id: String): CloudOutputFormat = entries.firstOrNull { it.id == id } ?: MP3
    }
}

enum class CloudKeepMode(val id: String, val label: String, val labelEn: String, val hint: String) {
    BOTH("both", "الاثنين", "Both", "كامل"),
    VOCALS("vocals", "الصوت فقط", "Vocals Only", "أسرع 50%"),
    INSTRUMENTAL("instrumental", "الموسيقى فقط", "Music Only", "أسرع 50%");

    fun displayLabel(isEn: Boolean): String = if (isEn) labelEn else label

    companion object {
        fun fromId(id: String): CloudKeepMode = entries.firstOrNull { it.id == id } ?: BOTH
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
    val selectedOutputFormatId: String = CloudOutputFormat.MP3.id,
    val selectedKeepModeId: String = CloudKeepMode.BOTH.id,
    val autoSaveToDevice: Boolean = true
) {
    val isConfigured: Boolean
        get() = normalizeServerUrl(serverUrl).startsWith("https://") ||
            normalizeServerUrl(serverUrl).startsWith("http://")

    val preset: CloudPreset get() = CloudPreset.fromId(selectedPresetId)
    val quality: CloudQuality get() = CloudQuality.fromId(selectedQualityId)
    val outputFormat: CloudOutputFormat get() = CloudOutputFormat.fromId(selectedOutputFormatId)
    val keepMode: CloudKeepMode get() = CloudKeepMode.fromId(selectedKeepModeId)

    companion object {
        const val DEFAULT_CLOUD_MODEL = "mdx23c_instvoc_hq"
        private val qrJson = Json { ignoreUnknownKeys = true }

        val supportedModels: List<CloudModelOption> = listOf(
            CloudModelOption("mdx23c_instvoc_hq", "MDX23C HQ", "الأسرع ~20ث", "Fastest ~20s"),
            CloudModelOption("mel_band_roformer", "Mel-RoFormer", "نقاء عالٍ ~50ث", "Cleanest vocals ~50s"),
            CloudModelOption("bs_roformer_317", "BS-RoFormer", "أعلى SDR ~70ث", "Highest SDR ~70s"),
            CloudModelOption("karaoke_becruily", "Karaoke Pro", "عزل المطرب عن الكورال", "Lead / backing split"),
            CloudModelOption("inst_hq_5", "Inst_HQ_5", "سريع للكاريوكي", "Fast karaoke")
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

    fun load(): CloudConfig {
        val rawEnc = prefs.getString(KEY_TOKEN_ENC, null)
        val token = if (!rawEnc.isNullOrBlank()) {
            decryptToken(rawEnc).orEmpty()
        } else {
            // Migrate legacy plaintext token once into Keystore-encrypted storage.
            val legacy = prefs.getString(KEY_TOKEN, "").orEmpty()
            if (legacy.isNotBlank()) {
                val enc = encryptToken(legacy)
                if (enc != null) {
                    prefs.edit().putString(KEY_TOKEN_ENC, enc).remove(KEY_TOKEN).apply()
                }
            }
            legacy
        }

        return CloudConfig(
            serverUrl = prefs.getString(KEY_URL, "").orEmpty(),
            apiToken = token,
            selectedModelId = prefs.getString(KEY_MODEL, CloudConfig.DEFAULT_CLOUD_MODEL)
                ?: CloudConfig.DEFAULT_CLOUD_MODEL,
            applyDereverb = prefs.getBoolean(KEY_DEREVERB, false),
            selectedPresetId = prefs.getString(KEY_PRESET, CloudPreset.STANDARD.id) ?: CloudPreset.STANDARD.id,
            selectedQualityId = prefs.getString(KEY_QUALITY, CloudQuality.BALANCED.id) ?: CloudQuality.BALANCED.id,
            selectedOutputFormatId = prefs.getString(KEY_OUTPUT_FMT, CloudOutputFormat.MP3.id) ?: CloudOutputFormat.MP3.id,
            selectedKeepModeId = prefs.getString(KEY_KEEP_MODE, CloudKeepMode.BOTH.id) ?: CloudKeepMode.BOTH.id,
            autoSaveToDevice = prefs.getBoolean(KEY_AUTO_SAVE, true)
        )
    }

    fun save(config: CloudConfig) {
        val editor = prefs.edit()
            .putString(KEY_URL, CloudConfig.normalizeServerUrl(config.serverUrl))
            .putString(KEY_MODEL, config.selectedModelId)
            .putBoolean(KEY_DEREVERB, config.applyDereverb)
            .putString(KEY_PRESET, config.selectedPresetId)
            .putString(KEY_QUALITY, config.selectedQualityId)
            .putString(KEY_OUTPUT_FMT, config.selectedOutputFormatId)
            .putString(KEY_KEEP_MODE, config.selectedKeepModeId)
            .putBoolean(KEY_AUTO_SAVE, config.autoSaveToDevice)

        val cleanToken = config.apiToken.trim()
        if (cleanToken.isEmpty()) {
            editor.remove(KEY_TOKEN_ENC).remove(KEY_TOKEN)
        } else {
            val enc = encryptToken(cleanToken)
            if (enc != null) {
                editor.putString(KEY_TOKEN_ENC, enc).remove(KEY_TOKEN)
            } else {
                editor.putString(KEY_TOKEN, cleanToken)
            }
        }
        editor.apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encryptToken(plain: String): String? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val packed = ByteArray(1 + iv.size + ct.size)
        packed[0] = iv.size.toByte()
        System.arraycopy(iv, 0, packed, 1, iv.size)
        System.arraycopy(ct, 0, packed, 1 + iv.size, ct.size)
        Base64.encodeToString(packed, Base64.NO_WRAP)
    }.getOrNull()

    private fun decryptToken(encoded: String): String? = runCatching {
        val packed = Base64.decode(encoded, Base64.NO_WRAP)
        val ivLen = packed[0].toInt() and 0xFF
        val iv = packed.copyOfRange(1, 1 + ivLen)
        val ct = packed.copyOfRange(1 + ivLen, packed.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct), Charsets.UTF_8)
    }.getOrNull()

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "naqi_api_token_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val KEY_URL = "server_url"
        private const val KEY_TOKEN = "api_token"
        private const val KEY_TOKEN_ENC = "api_token_enc"
        private const val KEY_MODEL = "model_id"
        private const val KEY_DEREVERB = "apply_dereverb"
        private const val KEY_PRESET = "preset_id"
        private const val KEY_QUALITY = "quality_id"
        private const val KEY_OUTPUT_FMT = "output_format_id"
        private const val KEY_KEEP_MODE = "keep_mode_id"
        private const val KEY_AUTO_SAVE = "auto_save_device"
    }
}
