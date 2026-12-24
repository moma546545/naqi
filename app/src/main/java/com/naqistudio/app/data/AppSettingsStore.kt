package com.naqistudio.app.data

import android.content.Context
import java.util.Locale

enum class AppLanguage(val id: String, val labelAr: String, val labelEn: String) {
    SYSTEM("system", "تلقائي", "System"),
    AR("ar", "العربية", "العربية"),
    EN("en", "English", "English");

    fun resolveIsEnglish(): Boolean = when (this) {
        EN -> true
        AR -> false
        SYSTEM -> !Locale.getDefault().language.startsWith("ar", ignoreCase = true)
    }

    companion object {
        fun fromId(id: String): AppLanguage = entries.firstOrNull { it.id == id } ?: AR
    }
}

enum class AppAccent(val id: String, val labelAr: String, val labelEn: String, val primaryHex: Long, val glowHex: Long) {
    CYAN("cyan", "محيطي", "Ocean", 0xFF38BDF8L, 0xFF0E6C86L),
    EMERALD("emerald", "زمردي", "Emerald", 0xFF34D399L, 0xFF147D6AL),
    AMBER("amber", "عنبر", "Amber", 0xFFFBBF24L, 0xFF8A5A08L),
    ROSE("rose", "ياقوتي", "Rose", 0xFFFB7185L, 0xFF881337L);

    companion object {
        fun fromId(id: String): AppAccent = entries.firstOrNull { it.id == id } ?: CYAN
    }
}

data class AppSettings(
    val languageId: String = AppLanguage.AR.id,
    val accentId: String = AppAccent.CYAN.id,
    val amoledBlack: Boolean = false,
    val compactLibrary: Boolean = false,
    val hapticsEnabled: Boolean = true
) {
    val language: AppLanguage get() = AppLanguage.fromId(languageId)
    val accent: AppAccent get() = AppAccent.fromId(accentId)
    val isEnglish: Boolean get() = language.resolveIsEnglish()
}

class AppSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("naqi_app_settings", Context.MODE_PRIVATE)

    fun load(): AppSettings = AppSettings(
        languageId = prefs.getString(KEY_LANG, AppLanguage.AR.id) ?: AppLanguage.AR.id,
        accentId = prefs.getString(KEY_ACCENT, AppAccent.CYAN.id) ?: AppAccent.CYAN.id,
        amoledBlack = prefs.getBoolean(KEY_AMOLED, false),
        compactLibrary = prefs.getBoolean(KEY_COMPACT, false),
        hapticsEnabled = prefs.getBoolean(KEY_HAPTICS, true)
    )

    fun save(settings: AppSettings) {
        prefs.edit()
            .putString(KEY_LANG, settings.languageId)
            .putString(KEY_ACCENT, settings.accentId)
            .putBoolean(KEY_AMOLED, settings.amoledBlack)
            .putBoolean(KEY_COMPACT, settings.compactLibrary)
            .putBoolean(KEY_HAPTICS, settings.hapticsEnabled)
            .apply()
    }

    companion object {
        private const val KEY_LANG = "language_id"
        private const val KEY_ACCENT = "accent_id"
        private const val KEY_AMOLED = "amoled_black"
        private const val KEY_COMPACT = "compact_library"
        private const val KEY_HAPTICS = "haptics_enabled"
    }
}
