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
    val selectedModelId: String = DEFAULT_CLOUD_MODEL
) {
    val isConfigured: Boolean
        get() = normalizeServerUrl(serverUrl).startsWith("https://") ||
            normalizeServerUrl(serverUrl).startsWith("http://")

    companion object {
        const val DEFAULT_CLOUD_MODEL = "mdx23c_instvoc_hq"

        val supportedModels: List<CloudModelOption> = listOf(
            CloudModelOption(
                id = "mdx23c_instvoc_hq",
                label = "MDX23C-InstVoc HQ",
                description = "جودتك المفضلة — Full-band 8K FFT"
            ),
            CloudModelOption(
                id = "bs_roformer_317",
                label = "BS-RoFormer ep_317",
                description = "أعلى نقاء عالمي في العزل"
            ),
            CloudModelOption(
                id = "inst_hq_5",
                label = "Inst_HQ_5",
                description = "الأسرع على كارت الشاشة السحابي"
            )
        )

        fun normalizeServerUrl(raw: String): String {
            return raw.trim().trimEnd('/')
        }
    }
}

/**
 * Stores the user's own Bring-Your-Own-Server (`Modal` / `Kaggle` / `FastAPI`) credentials
 * locally on the device only. No API keys or personal endpoints are ever bundled in the APK.
 */
class CloudConfigStore(context: Context) {
    private val prefs = context.getSharedPreferences("naqi_cloud_prefs", Context.MODE_PRIVATE)

    fun load(): CloudConfig {
        return CloudConfig(
            serverUrl = prefs.getString(KEY_URL, "").orEmpty(),
            apiToken = prefs.getString(KEY_TOKEN, "").orEmpty(),
            selectedModelId = prefs.getString(KEY_MODEL, CloudConfig.DEFAULT_CLOUD_MODEL)
                ?: CloudConfig.DEFAULT_CLOUD_MODEL
        )
    }

    fun save(config: CloudConfig) {
        prefs.edit()
            .putString(KEY_URL, CloudConfig.normalizeServerUrl(config.serverUrl))
            .putString(KEY_TOKEN, config.apiToken.trim())
            .putString(KEY_MODEL, config.selectedModelId)
            .apply()
    }

    companion object {
        private const val KEY_URL = "server_url"
        private const val KEY_TOKEN = "api_token"
        private const val KEY_MODEL = "model_id"
    }
}
