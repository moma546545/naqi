package com.naqistudio.app.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

@Composable
fun LedIndicator(
    active: Boolean,
    size: Dp = 8.dp,
    activeColor: Color = StemVocals,
    inactiveColor: Color = StemDrums
) {
    Canvas(modifier = Modifier.size(size)) {
        drawCircle(color = if (active) activeColor else inactiveColor.copy(alpha = 0.7f))
    }
}

@Composable
fun PatchWaveformGlyph(
    modifier: Modifier = Modifier.size(42.dp),
    colorTop: Color = StemVocals,
    colorBottom: Color = StemMusic
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val mid = h / 2f
        val peaks = floatArrayOf(0.24f, 0.56f, 0.88f, 0.52f, 0.94f, 0.62f, 0.76f, 0.34f)
        val step = w / peaks.size
        peaks.forEachIndexed { i, p ->
            val x = i * step + step / 2f
            val amp = p * h * 0.42f
            drawLine(
                color = if (i % 2 == 0) colorTop else colorBottom,
                start = Offset(x, mid - amp),
                end = Offset(x, mid + amp),
                strokeWidth = maxOf(2f, step * 0.48f),
                cap = StrokeCap.Round
            )
        }
    }
}

/**
 * Real-time 3-bar mini VU meter driven by actual per-stem RMS amplitude from `MultiTrackPlayer`.
 */
@Composable
fun StemVuMeter(
    isPlaying: Boolean,
    muted: Boolean,
    color: Color,
    level: Float = 0f,
    modifier: Modifier = Modifier
) {
    val activeLevel = if (isPlaying && !muted) level.coerceIn(0f, 1f) else 0f
    val smooth by animateFloatAsState(
        targetValue = activeLevel,
        animationSpec = tween(durationMillis = 70, easing = LinearEasing),
        label = "vuSmooth"
    )
    val bars = if (isPlaying && !muted) {
        floatArrayOf(
            (smooth * 0.85f).coerceIn(0.08f, 1f),
            (smooth * 1.15f).coerceIn(0.10f, 1f),
            (smooth * 0.68f).coerceIn(0.08f, 1f)
        )
    } else {
        floatArrayOf(0.24f, 0.42f, 0.28f)
    }

    Row(
        modifier = modifier.height(12.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        bars.forEach { frac ->
            Canvas(modifier = Modifier.width(2.5.dp).height(12.dp)) {
                val barH = size.height * frac
                drawRoundRect(
                    color = if (muted) InkSubtle.copy(alpha = 0.4f) else color,
                    topLeft = Offset(0f, size.height - barH),
                    size = Size(size.width, barH),
                    cornerRadius = CornerRadius(2f, 2f)
                )
            }
        }
    }
}
