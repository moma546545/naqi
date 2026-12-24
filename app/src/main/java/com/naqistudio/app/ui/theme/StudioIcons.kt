package com.naqistudio.app.ui.theme

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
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
 * Animated 3-bar mini VU indicator dancing subtly inside each active stem lane while playing.
 */
@Composable
fun StemVuMeter(
    isPlaying: Boolean,
    muted: Boolean,
    color: Color,
    modifier: Modifier = Modifier
) {
    val inf = rememberInfiniteTransition(label = "vu")
    val b1 by inf.animateFloat(
        initialValue = 0.25f, targetValue = 0.95f,
        animationSpec = infiniteRepeatable(tween(420, easing = LinearEasing), RepeatMode.Reverse),
        label = "b1"
    )
    val b2 by inf.animateFloat(
        initialValue = 0.85f, targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(340, easing = LinearEasing), RepeatMode.Reverse),
        label = "b2"
    )
    val b3 by inf.animateFloat(
        initialValue = 0.35f, targetValue = 0.90f,
        animationSpec = infiniteRepeatable(tween(480, easing = LinearEasing), RepeatMode.Reverse),
        label = "b3"
    )
    val vals = if (isPlaying && !muted) floatArrayOf(b1, b2, b3) else floatArrayOf(0.32f, 0.55f, 0.38f)

    Row(
        modifier = modifier.height(12.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        vals.forEach { frac ->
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
