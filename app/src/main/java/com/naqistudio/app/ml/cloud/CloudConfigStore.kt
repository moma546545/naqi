package com.naqistudio.app.ml.cloud

import android.content.Context

data class CloudModelOption(
    val id: String,
    val label: String,
    val description: String
)

data class CloudConfig(
    val serverUrl: String = "",
    val apiToken: String = "",
    val selectedModelId: String = DEFAULT_CLOUD_MODEL,
    val applyDereverb: Boolean = false
) {
    val isConfigured: Boolean
        get() = normalizeServerUrl(serverUrl).startsWith("https://") ||
            normalizeServerUrl(serverUrl).startsWith("http://")

    companion object {
        const val DEFAULT_CLOUD_MODEL = "mdx23c_instvoc_hq"

        val supportedModels: List<CloudModelOption> = listOf(
            CloudModelOption("mdx23c_instvoc_hq", "MDX23C HQ", "الأفضل يومياً"),
            CloudModelOption("bs_roformer_317", "BS-RoFormer", "أعلى نقاء"),
            CloudModelOption("inst_hq_5", "Inst_HQ_5", "الأسرع")
        )

        fun normalizeServerUrl(raw: String): String = raw.trim().trimEnd('/')
    }
}

class CloudConfigStore(context: Context) {
    private val prefs = context.getSharedPreferences("naqi_cloud_prefs", Context.MODE_PRIVATE)

    fun load(): CloudConfig = CloudConfig(
        serverUrl = prefs.getString(KEY_URL, "").orEmpty(),
        apiToken = prefs.getString(KEY_TOKEN, "").orEmpty(),
        selectedModelId = prefs.getString(KEY_MODEL, CloudConfig.DEFAULT_CLOUD_MODEL)
            ?: CloudConfig.DEFAULT_CLOUD_MODEL,
        applyDereverb = prefs.getBoolean(KEY_DEREVERB, false)
    )

    fun save(config: CloudConfig) {
        prefs.edit()
            .putString(KEY_URL, CloudConfig.normalizeServerUrl(config.serverUrl))
            .putString(KEY_TOKEN, config.apiToken.trim())
            .putString(KEY_MODEL, config.selectedModelId)
            .putBoolean(KEY_DEREVERB, config.applyDereverb)
            .apply()
    }

    companion object {
        private const val KEY_URL = "server_url"
        private const val KEY_TOKEN = "api_token"
        private const val KEY_MODEL = "model_id"
        private const val KEY_DEREVERB = "apply_dereverb"
    }
}
