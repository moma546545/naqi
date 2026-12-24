package com.naqistudio.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import com.naqistudio.app.R
import com.naqistudio.app.data.AppSettings

// Naqi Studio v2 — Moises usability × Apple Music ambient dark depth.
val StageBlack = Color(0xFF060709)
val GlassSheet = Color(0xFF17191E)
val GlassSurface = Color(0xFF14161C)
val GlassSoft = Color(0x14FFFFFF)       // 8% white frost
val GlassStroke = Color(0x17FFFFFF)     // 9% white hairline
val InkPrimary = Color(0xFFF8FAFC)
val InkMuted = Color(0xFF94A3B8)
val InkSubtle = Color(0xFF64748B)

// Ambient radial glows (Apple Music depth, soft & atmospheric)
val GlowTeal = Color(0xFF0E6C86)
val GlowMint = Color(0xFF147D6A)
val GlowOcean = Color(0xFF125CA8)

// Musical stem coding (clean, unmistakable Moises separation)
val StemVocals = Color(0xFF34D399)
val StemMusic = Color(0xFF38BDF8)
val StemDrums = Color(0xFFFBBF24)
val StemBass = Color(0xFFFB7185)
val GapCrimson = Color(0xFFFF453A)

val IbmPlexArabic = FontFamily(
    Font(R.font.ibm_plex_sans_arabic_regular, FontWeight.Normal),
    Font(R.font.ibm_plex_sans_arabic_medium, FontWeight.Medium),
    Font(R.font.ibm_plex_sans_arabic_semibold, FontWeight.SemiBold),
    Font(R.font.ibm_plex_sans_arabic_bold, FontWeight.Bold)
)

val JetBrainsMono = FontFamily(
    Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
    Font(R.font.jetbrains_mono_medium, FontWeight.Medium)
)

val MonoReadoutStyle = TextStyle(
    fontFamily = JetBrainsMono,
    fontWeight = FontWeight.Medium,
    fontSize = 11.sp,
    lineHeight = 14.sp,
    fontFeatureSettings = "tnum",
    color = InkMuted
)

val MonoReadoutBrightStyle = MonoReadoutStyle.copy(
    fontSize = 12.sp,
    color = InkPrimary
)

private val NaqiDarkColors = darkColorScheme(
    primary = InkPrimary,
    onPrimary = StageBlack,
    primaryContainer = GlassSheet,
    onPrimaryContainer = InkPrimary,
    secondary = StemMusic,
    onSecondary = StageBlack,
    background = StageBlack,
    onBackground = InkPrimary,
    surface = GlassSheet,
    onSurface = InkPrimary,
    surfaceVariant = GlassSurface,
    onSurfaceVariant = InkMuted,
    outline = GlassStroke,
    error = GapCrimson
)

private val NaqiTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = IbmPlexArabic,
        fontSize = 24.sp,
        fontWeight = FontWeight.Bold,
        lineHeight = 31.sp,
        color = InkPrimary
    ),
    titleMedium = TextStyle(
        fontFamily = IbmPlexArabic,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 21.sp,
        color = InkPrimary
    ),
    bodyMedium = TextStyle(
        fontFamily = IbmPlexArabic,
        fontSize = 14.sp,
        fontWeight = FontWeight.Normal,
        lineHeight = 20.sp,
        color = InkPrimary
    ),
    bodySmall = TextStyle(
        fontFamily = IbmPlexArabic,
        fontSize = 12.sp,
        fontWeight = FontWeight.Normal,
        lineHeight = 17.sp,
        color = InkMuted
    ),
    labelMedium = TextStyle(
        fontFamily = IbmPlexArabic,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 16.sp,
        color = InkPrimary
    ),
    labelSmall = TextStyle(
        fontFamily = JetBrainsMono,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 13.sp,
        fontFeatureSettings = "tnum",
        color = InkMuted
    )
)

@Composable
fun NaqiStudioTheme(
    settings: AppSettings = AppSettings(),
    content: @Composable () -> Unit
) {
    val isEn = settings.isEnglish
    val accent = Color(settings.accent.primaryHex)
    val glow = Color(settings.accent.glowHex)
    val stageBg = if (settings.amoledBlack) Color.Black else StageBlack
    val colorScheme = NaqiDarkColors.copy(
        secondary = accent,
        background = stageBg
    )
    CompositionLocalProvider(
        LocalLayoutDirection provides if (isEn) LayoutDirection.Ltr else LayoutDirection.Rtl,
        LocalAppStrings provides if (isEn) EnglishStrings else ArabicStrings,
        LocalNaqiAccent provides accent,
        LocalNaqiGlow provides glow,
        LocalNaqiStageBg provides stageBg,
        LocalNaqiAmoled provides settings.amoledBlack,
        LocalNaqiHaptics provides settings.hapticsEnabled,
        LocalNaqiCompact provides settings.compactLibrary
    ) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = NaqiTypography,
            content = content
        )
    }
}
