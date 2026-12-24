package com.naqistudio.app.core.audio

import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * One-tap export presets combining format, bitrate, LUFS target, EQ warmth, and Auto-Ducking.
 */
enum class ExportProfile(
    val id: String,
    val label: String,
    val hint: String,
    val formatId: String,
    val enableMastering: Boolean,
    val masterTarget: MasterTarget,
    val eqSettings: EqSettings,
    val enableAutoDuck: Boolean,
    val muteVocalsForKaraoke: Boolean = false,
    val labelEn: String = label,
    val hintEn: String = hint
) {
    REELS(
        id = "reels",
        label = "ريل / تيك توك",
        hint = "M4A 192k • -14 LUFS",
        formatId = "mix_m4a_192",
        enableMastering = true,
        masterTarget = MasterTarget.YOUTUBE,
        eqSettings = EqSettings(bassDb = 1.0f, midDb = 0.5f, airDb = 1.5f),
        enableAutoDuck = true,
        labelEn = "Reels / TikTok",
        hintEn = "M4A 192k • -14 LUFS"
    ),
    PODCAST(
        id = "podcast",
        label = "بودكاست صافي",
        hint = "M4A 192k • -16 LUFS • Duck",
        formatId = "mix_m4a_192",
        enableMastering = true,
        masterTarget = MasterTarget.PODCAST,
        eqSettings = EqSettings(bassDb = -1.0f, midDb = 2.0f, airDb = 1.5f),
        enableAutoDuck = true,
        labelEn = "Clean Podcast",
        hintEn = "M4A 192k • -16 LUFS • Duck"
    ),
    KARAOKE(
        id = "karaoke",
        label = "كاريوكي نقي",
        hint = "WAV 24 • موسيقى فقط",
        formatId = "mix_wav_24",
        enableMastering = true,
        masterTarget = MasterTarget.YOUTUBE,
        eqSettings = EqSettings(),
        enableAutoDuck = false,
        muteVocalsForKaraoke = true,
        labelEn = "Clean Karaoke",
        hintEn = "WAV 24 • Music only"
    ),
    WHATSAPP(
        id = "whatsapp",
        label = "واتساب خفيف",
        hint = "OPUS 96k • أصغر حجم",
        formatId = "mix_ogg_96",
        enableMastering = true,
        masterTarget = MasterTarget.YOUTUBE,
        eqSettings = EqSettings(),
        enableAutoDuck = false,
        labelEn = "WhatsApp Light",
        hintEn = "OPUS 96k • Smallest"
    );

    fun displayLabel(isEn: Boolean): String = if (isEn) labelEn else label
    fun displayHint(isEn: Boolean): String = if (isEn) hintEn else hint

    companion object {
        fun semitonesToPitchRatio(semitones: Int): Float =
            2.0.pow(semitones.coerceIn(-12, 12) / 12.0).toFloat()

        fun pitchRatioToSemitones(ratio: Float): Int {
            val safe = ratio.coerceIn(0.5f, 2.0f).toDouble()
            return (12.0 * kotlin.math.ln(safe) / kotlin.math.ln(2.0)).roundToInt().coerceIn(-12, 12)
        }
    }
}
