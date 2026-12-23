package com.naqistudio.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val StudioBg = Color(0xFF070A0F)
val StudioSurface = Color(0xFF10161F)
val StudioSurfaceVariant = Color(0xFF161F2C)
val StudioOutline = Color(0xFF232F42)
val StudioAccent = Color(0xFF1FD6A4)
val StudioAccentMuted = Color(0xFF0E332B)
val StudioBlue = Color(0xFF5B9BFF)
val StudioAmber = Color(0xFFF6B749)
val StudioRed = Color(0xFFEF6161)
val StudioTextPrimary = Color(0xFFF5F7FA)
val StudioTextSecondary = Color(0xFF8C9BB0)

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
        fontSize = 21.sp,
        fontWeight = FontWeight.Bold,
        lineHeight = 28.sp,
        color = StudioTextPrimary
    ),
    titleMedium = TextStyle(
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        lineHeight = 22.sp,
        color = StudioTextPrimary
    ),
    bodyMedium = TextStyle(
        fontSize = 14.sp,
        lineHeight = 20.sp,
        color = StudioTextPrimary
    ),
    bodySmall = TextStyle(
        fontSize = 12.sp,
        lineHeight = 17.sp,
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
