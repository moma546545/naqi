package com.naqistudio.app.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Custom geometric hardware marks for Naqi Studio (no emoji icons, crisp at any DPR).
 */
@Composable
fun NaqiBrandMark(
    modifier: Modifier = Modifier.size(22.dp),
    barColor: Color = InkBone,
    accentColor: Color = SignalVermilion
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val barW = w * 0.12f
        val heights = floatArrayOf(0.32f, 0.64f, 0.90f, 0.56f, 0.30f)
        val gap = (w - barW * heights.size) / (heights.size - 1)
        heights.forEachIndexed { i, frac ->
            val bh = h * frac
            val x = i * (barW + gap)
            val y = (h - bh) / 2f
            drawRoundRect(
                color = if (i == 2) accentColor else barColor,
                topLeft = Offset(x, y),
                size = Size(barW, bh),
                cornerRadius = CornerRadius(barW / 2f, barW / 2f)
            )
        }
    }
}

@Composable
fun LedIndicator(
    active: Boolean,
    size: Dp = 7.dp,
    activeColor: Color = SignalVermilion,
    inactiveColor: Color = InkPewter
) {
    Canvas(modifier = Modifier.size(size)) {
        drawCircle(color = if (active) activeColor else inactiveColor.copy(alpha = 0.55f))
    }
}

@Composable
fun PatchWaveformGlyph(
    modifier: Modifier = Modifier.size(44.dp),
    stemTopColor: Color = StemSage,
    stemBottomColor: Color = StemBrass
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val mid = h / 2f
        val peaks = floatArrayOf(0.18f, 0.44f, 0.78f, 0.52f, 0.92f, 0.60f, 0.84f, 0.35f, 0.66f, 0.28f)
        val step = w / peaks.size
        drawLine(HairlineRule, Offset(0f, mid), Offset(w, mid), strokeWidth = 1.5f)
        peaks.forEachIndexed { i, p ->
            val x = i * step + step / 2f
            val topAmp = p * h * 0.38f
            val botAmp = (1f - p * 0.55f) * h * 0.30f
            drawLine(stemTopColor, Offset(x, mid - 2f), Offset(x, mid - 2f - topAmp), strokeWidth = step * 0.42f, cap = StrokeCap.Round)
            drawLine(stemBottomColor, Offset(x, mid + 2f), Offset(x, mid + 2f + botAmp), strokeWidth = step * 0.42f, cap = StrokeCap.Round)
        }
    }
}

@Composable
fun MiniTrackWaveform(
    peaks: FloatArray,
    modifier: Modifier = Modifier,
    color: Color = StemSage
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val mid = h / 2f
        if (peaks.isEmpty()) {
            drawLine(HairlineRule, Offset(0f, mid), Offset(w, mid), strokeWidth = 2f)
            return@Canvas
        }
        val bars = minOf(32, peaks.size)
        val stride = peaks.size.toFloat() / bars
        val step = w / bars
        for (i in 0 until bars) {
            val idx = (i * stride).toInt().coerceIn(0, peaks.lastIndex)
            val amp = (peaks[idx] * h * 0.44f).coerceAtLeast(1.5f)
            val x = i * step + step / 2f
            drawLine(
                color = if (peaks[idx] > 0.72f) StemBrass else color,
                start = Offset(x, mid - amp),
                end = Offset(x, mid + amp),
                strokeWidth = maxOf(1.5f, step * 0.52f),
                cap = StrokeCap.Round
            )
        }
    }
}
