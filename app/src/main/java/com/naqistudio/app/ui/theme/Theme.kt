package com.naqistudio.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val StudioBg = Color(0xFF0A0E14)
val StudioSurface = Color(0xFF121821)
val StudioSurfaceVariant = Color(0xFF1A2230)
val StudioOutline = Color(0xFF283345)
val StudioAccent = Color(0xFF22D3A6)
val StudioAccentMuted = Color(0xFF113831)
val StudioAmber = Color(0xFFF5B041)
val StudioRed = Color(0xFFEF6461)
val StudioTextPrimary = Color(0xFFF2F5F9)
val StudioTextSecondary = Color(0xFF9AA7B8)

private val DarkStudioColors = darkColorScheme(
    primary = StudioAccent,
    onPrimary = Color(0xFF04221A),
    primaryContainer = StudioAccentMuted,
    onPrimaryContainer = StudioAccent,
    secondary = StudioAmber,
    background = StudioBg,
    onBackground = StudioTextPrimary,
    surface = StudioSurface,
    onSurface = StudioTextPrimary,
    surfaceVariant = StudioSurfaceVariant,
    onSurfaceVariant = StudioTextSecondary,
    outline = StudioOutline,
    error = StudioRed
)

private val StudioTypography = Typography(
    headlineSmall = TextStyle(
        fontSize = 22.sp,
        fontWeight = FontWeight.Bold,
        lineHeight = 30.sp,
        color = StudioTextPrimary
    ),
    titleMedium = TextStyle(
        fontSize = 16.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 24.sp,
        color = StudioTextPrimary
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 21.sp,
        color = StudioTextPrimary
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 18.sp,
        color = StudioTextSecondary
    ),
    labelMedium = TextStyle(
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        color = StudioTextPrimary
    )
)

@Composable
fun NaqiStudioTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DarkStudioColors,
        typography = StudioTypography,
        content = content
    )
}
