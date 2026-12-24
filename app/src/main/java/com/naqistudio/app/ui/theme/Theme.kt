package com.naqistudio.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.naqistudio.app.R

// Anodized Mastering Desk — warm matte carbon, bone ink, vermilion signal, brass stem.
// Zero dark-navy, zero neon cyan, zero purple gradients.
val DeskObsidian = Color(0xFF0E0D0C)
val ConsoleBay = Color(0xFF171614)
val ConsoleWell = Color(0xFF12110F)
val ConsoleElevated = Color(0xFF1F1D1A)
val HairlineRule = Color(0xFF2B2925)
val InkBone = Color(0xFFF2EFE9)
val InkPewter = Color(0xFF938D83)
val SignalVermilion = Color(0xFFE84A2F)
val SignalVermilionDim = Color(0xFF2E1813)
val StemBrass = Color(0xFFD4A24C)
val StemSage = Color(0xFF9CC0B1)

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
    color = InkPewter
)

val MonoReadoutBrightStyle = MonoReadoutStyle.copy(
    fontSize = 12.sp,
    color = InkBone
)

private val MasteringDeskColors = darkColorScheme(
    primary = SignalVermilion,
    onPrimary = InkBone,
    primaryContainer = SignalVermilionDim,
    onPrimaryContainer = SignalVermilion,
    secondary = StemBrass,
    onSecondary = DeskObsidian,
    background = DeskObsidian,
    onBackground = InkBone,
    surface = ConsoleBay,
    onSurface = InkBone,
    surfaceVariant = ConsoleElevated,
    onSurfaceVariant = InkPewter,
    outline = HairlineRule,
    error = SignalVermilion
)

private val MasteringDeskTypography = Typography(
    headlineSmall = TextStyle(
        fontFamily = IbmPlexArabic,
        fontSize = 22.sp,
        fontWeight = FontWeight.Bold,
        lineHeight = 29.sp,
        color = InkBone
    ),
    titleMedium = TextStyle(
        fontFamily = IbmPlexArabic,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 21.sp,
        color = InkBone
    ),
    bodyMedium = TextStyle(
        fontFamily = IbmPlexArabic,
        fontSize = 14.sp,
        fontWeight = FontWeight.Normal,
        lineHeight = 20.sp,
        color = InkBone
    ),
    bodySmall = TextStyle(
        fontFamily = IbmPlexArabic,
        fontSize = 12.sp,
        fontWeight = FontWeight.Normal,
        lineHeight = 17.sp,
        color = InkPewter
    ),
    labelMedium = TextStyle(
        fontFamily = IbmPlexArabic,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 16.sp,
        color = InkBone
    ),
    labelSmall = TextStyle(
        fontFamily = JetBrainsMono,
        fontSize = 10.sp,
        fontWeight = FontWeight.Medium,
        lineHeight = 13.sp,
        letterSpacing = 0.6.sp,
        fontFeatureSettings = "tnum",
        color = InkPewter
    )
)

@Composable
fun NaqiStudioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = MasteringDeskColors,
        typography = MasteringDeskTypography,
        content = content
    )
}
