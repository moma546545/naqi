package com.naqistudio.app.ui.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Redo
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.naqistudio.app.core.audio.MixerState
import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.vad.GapDetectionMode
import com.naqistudio.app.ml.vad.GapDetectorConfig
import com.naqistudio.app.ml.vad.GapRemoverEngine
import com.naqistudio.app.ml.vad.KeepSegment
import com.naqistudio.app.ml.vad.SegmentAction
import com.naqistudio.app.ui.theme.StudioAccent
import com.naqistudio.app.ui.theme.StudioAmber
import com.naqistudio.app.ui.theme.StudioOutline
import com.naqistudio.app.ui.theme.StudioRed
import com.naqistudio.app.ui.theme.StudioSurface
import com.naqistudio.app.ui.theme.StudioSurfaceVariant
import com.naqistudio.app.ui.theme.StudioTextSecondary

@Composable
fun StudioScreen(
    padding: PaddingValues,
    project: StudioProject?,
    waveformPeaks: FloatArray,
    durationMs: Long,
    positionMs: Long,
    isPlaying: Boolean,
    mixerState: MixerState,
    segments: List<KeepSegment>,
    gapConfig: GapDetectorConfig,
    canUndo: Boolean,
    canRedo: Boolean,
    exportMessage: String?,
    canShareLastExport: Boolean,
    isBusy: Boolean,
    onTogglePlay: () -> Unit,
    onSeekMs: (Long) -> Unit,
    onMixerChange: (MixerState) -> Unit,
    onGapConfigChange: (GapDetectorConfig) -> Unit,
    onAnalyzeGaps: () -> Unit,
    onTapSegmentIndex: (Int) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onPreviewSelectedGaps: () -> Unit,
    onExportWav: () -> Unit,
    onExportM4a: () -> Unit,
    onExportVocalsOnly: () -> Unit,
    onExportInstrumentalOnly: () -> Unit,
    onExportVideo: () -> Unit,
    onShareLastExport: () -> Unit
) {
    if (project == null) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Outlined.GraphicEq, null, tint = StudioAccent, modifier = Modifier.size(56.dp))
            Spacer(Modifier.height(12.dp))
            Text("اختر مشروعاً من المكتبة", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text("أو ابدأ فصلاً جديداً", style = MaterialTheme.typography.bodySmall)
        }
        return
    }

    val stats = GapRemoverEngine.computeStats(segments, gapConfig.speedUpFactor)
    val needsVideoSync = GapRemoverEngine.requiresVideoReencode(segments, mixerState.tempo, mixerState.pitch)
    var showAdvancedGap by rememberSaveable { mutableStateOf(false) }
    var showPitchTempo by rememberSaveable { mutableStateOf(false) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        // Player + Interactive Waveform
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = StudioSurface),
                border = BorderStroke(1.dp, StudioOutline),
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(project.title, style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.weight(1f))
                        Text("${formatMs(positionMs)} / ${formatMs(durationMs)}", style = MaterialTheme.typography.bodySmall)
                    }

                    InteractiveGapWaveform(
                        peaks = waveformPeaks,
                        durationMs = durationMs,
                        positionMs = positionMs,
                        segments = segments,
                        onTapMs = { ms ->
                            val idx = segments.indexOfFirst { ms in it.startMs..it.endMs }
                            if (idx >= 0) onTapSegmentIndex(idx) else onSeekMs(ms)
                        }
                    )

                    if (durationMs > 0L) {
                        Slider(
                            value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                            onValueChange = { onSeekMs(it.toLong()) },
                            valueRange = 0f..durationMs.toFloat()
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = onTogglePlay,
                            colors = ButtonDefaults.buttonColors(containerColor = StudioAccent),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow, null)
                            Spacer(Modifier.width(4.dp))
                            Text(if (isPlaying) "إيقاف" else "تشغيل", fontWeight = FontWeight.Bold)
                        }

                        if (!project.isJumpcutOnly) {
                            FilterChip(
                                selected = mixerState.abCompareOriginal,
                                onClick = { onMixerChange(mixerState.copy(abCompareOriginal = !mixerState.abCompareOriginal)) },
                                label = { Text(if (mixerState.abCompareOriginal) "الأصلي" else "المفصول") },
                                leadingIcon = { Icon(Icons.Outlined.CompareArrows, null, modifier = Modifier.size(16.dp)) }
                            )
                        }

                        Spacer(Modifier.weight(1f))

                        IconButton(onClick = { showPitchTempo = !showPitchTempo }) {
                            Icon(
                                Icons.Outlined.Speed,
                                contentDescription = "السرعة والنغمة",
                                tint = if (mixerState.tempo != 1f || mixerState.pitch != 1f) StudioAccent else StudioTextSecondary
                            )
                        }
                    }

                    AnimatedVisibility(visible = showPitchTempo) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("السرعة: ${"%.2f".format(mixerState.tempo)}x  •  النغمة: ${"%.2f".format(mixerState.pitch)}x", style = MaterialTheme.typography.bodySmall, color = StudioAccent)
                                TextButton(onClick = { onMixerChange(mixerState.copy(tempo = 1f, pitch = 1f)) }) {
                                    Icon(Icons.Outlined.Refresh, null, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text("إعادة")
                                }
                            }
                            Slider(
                                value = mixerState.tempo,
                                onValueChange = { onMixerChange(mixerState.copy(tempo = it)) },
                                valueRange = 0.5f..2.0f
                            )
                            Slider(
                                value = mixerState.pitch,
                                onValueChange = { onMixerChange(mixerState.copy(pitch = it)) },
                                valueRange = 0.5f..2.0f
                            )
                        }
                    }
                }
            }
        }

        // Mixer (hidden cleanly for Jumpcut-only projects)
        if (!project.isJumpcutOnly) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(1.dp, StudioOutline),
                    shape = RoundedCornerShape(22.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        StemRow(
                            label = "الصوت",
                            gain = mixerState.vocalsGain,
                            muted = mixerState.vocalsMuted,
                            solo = mixerState.vocalsSolo,
                            onGain = { onMixerChange(mixerState.copy(vocalsGain = it)) },
                            onMute = { onMixerChange(mixerState.copy(vocalsMuted = !mixerState.vocalsMuted)) },
                            onSolo = { onMixerChange(mixerState.copy(vocalsSolo = !mixerState.vocalsSolo)) }
                        )
                        StemRow(
                            label = "الموسيقى",
                            gain = mixerState.instrumentalGain,
                            muted = mixerState.instrumentalMuted,
                            solo = mixerState.instrumentalSolo,
                            onGain = { onMixerChange(mixerState.copy(instrumentalGain = it)) },
                            onMute = { onMixerChange(mixerState.copy(instrumentalMuted = !mixerState.instrumentalMuted)) },
                            onSolo = { onMixerChange(mixerState.copy(instrumentalSolo = !mixerState.instrumentalSolo)) }
                        )
                    }
                }
            }
        }

        // Smart Gap Remover
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                border = BorderStroke(1.dp, StudioAccent.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(if (project.isJumpcutOnly) "إزالة السكاتات" else "إزالة الفراغات", style = MaterialTheme.typography.titleMedium, color = StudioAccent)
                        Row {
                            IconButton(onClick = onUndo, enabled = canUndo) { Icon(Icons.Outlined.Undo, "Undo") }
                            IconButton(onClick = onRedo, enabled = canRedo) { Icon(Icons.Outlined.Redo, "Redo") }
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FilterChip(
                            selected = gapConfig.mode == GapDetectionMode.SONGS,
                            onClick = { onGapConfigChange(gapConfig.copy(mode = GapDetectionMode.SONGS)) },
                            label = { Text("أغاني") }
                        )
                        FilterChip(
                            selected = gapConfig.mode == GapDetectionMode.SPEECH_VIDEO,
                            onClick = { onGapConfigChange(gapConfig.copy(mode = GapDetectionMode.SPEECH_VIDEO)) },
                            label = { Text("كلام") }
                        )
                        Spacer(Modifier.weight(1f))
                        listOf(SegmentAction.CUT to "قص", SegmentAction.MUTE to "كتم", SegmentAction.SPEED_UP to "2x").forEach { (action, title) ->
                            FilterChip(
                                selected = gapConfig.defaultGapAction == action,
                                onClick = { onGapConfigChange(gapConfig.copy(defaultGapAction = action)) },
                                label = { Text(title) }
                            )
                        }
                    }

                    Text("أقل فراغ: ${"%.1f".format(gapConfig.minGapMs / 1000f)} ث", style = MaterialTheme.typography.bodySmall)
                    Slider(
                        value = gapConfig.minGapMs.toFloat(),
                        onValueChange = { onGapConfigChange(gapConfig.copy(minGapMs = it.toLong())) },
                        valueRange = 400f..6000f
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("حفظ التنفس والوقفات", style = MaterialTheme.typography.bodySmall)
                        Switch(checked = gapConfig.preserveBreaths, onCheckedChange = { onGapConfigChange(gapConfig.copy(preserveBreaths = it)) })
                    }

                    TextButton(onClick = { showAdvancedGap = !showAdvancedGap }) {
                        Icon(Icons.Outlined.Tune, null, modifier = Modifier.size(16.dp), tint = StudioAccent)
                        Spacer(Modifier.width(4.dp))
                        Text(if (showAdvancedGap) "إخفاء" else "ضبط متقدم", color = StudioAccent)
                    }

                    AnimatedVisibility(visible = showAdvancedGap) {
                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("فتح ${gapConfig.openDb.toInt()} dB  •  إغلاق ${gapConfig.closeDb.toInt()} dB", style = MaterialTheme.typography.bodySmall)
                            Slider(value = gapConfig.openDb, onValueChange = { onGapConfigChange(gapConfig.copy(openDb = it, closeDb = minOf(gapConfig.closeDb, it - 2f))) }, valueRange = -55f..-18f)
                            Slider(value = gapConfig.closeDb, onValueChange = { onGapConfigChange(gapConfig.copy(closeDb = minOf(it, gapConfig.openDb - 2f))) }, valueRange = -65f..-22f)
                            Text("Padding ${gapConfig.paddingBeforeMs}ms  •  Crossfade ${gapConfig.crossfadeMs}ms", style = MaterialTheme.typography.bodySmall)
                            Slider(value = gapConfig.paddingBeforeMs.toFloat(), onValueChange = { val p = it.toLong(); onGapConfigChange(gapConfig.copy(paddingBeforeMs = p, paddingAfterMs = p + 40L)) }, valueRange = 50f..400f)
                            Slider(value = gapConfig.crossfadeMs.toFloat(), onValueChange = { onGapConfigChange(gapConfig.copy(crossfadeMs = it.toLong())) }, valueRange = 10f..100f)
                        }
                    }

                    if (stats.gapCount > 0) {
                        Text("${stats.gapCount} فراغ • توفير ${formatMs(stats.totalRemovedMs)}", style = MaterialTheme.typography.labelMedium, color = StudioAmber)
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = onAnalyzeGaps,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = StudioAccent),
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("تحليل", fontWeight = FontWeight.Bold) }
                        OutlinedButton(
                            onClick = onPreviewSelectedGaps,
                            enabled = !isBusy && stats.gapCount > 0,
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, StudioAmber),
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("معاينة", color = StudioAmber) }
                    }
                }
            }
        }

        // Export
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = StudioSurface),
                border = BorderStroke(1.dp, StudioOutline),
                shape = RoundedCornerShape(22.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("تصدير", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = onExportWav,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f),
                            colors = ButtonDefaults.buttonColors(containerColor = StudioAccent),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Outlined.Download, null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(4.dp))
                            Text("WAV")
                        }
                        OutlinedButton(
                            onClick = onExportM4a,
                            enabled = !isBusy,
                            modifier = Modifier.weight(1f),
                            border = BorderStroke(1.dp, StudioAccent),
                            shape = RoundedCornerShape(12.dp)
                        ) { Text("M4A", color = StudioAccent) }
                    }
                    if (!project.isJumpcutOnly) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedButton(onClick = onExportVocalsOnly, enabled = !isBusy, modifier = Modifier.weight(1f), border = BorderStroke(1.dp, StudioOutline), shape = RoundedCornerShape(12.dp)) { Text("صوت فقط") }
                            OutlinedButton(onClick = onExportInstrumentalOnly, enabled = !isBusy, modifier = Modifier.weight(1f), border = BorderStroke(1.dp, StudioOutline), shape = RoundedCornerShape(12.dp)) { Text("موسيقى فقط") }
                        }
                    }
                    if (project.hasVideoTrack) {
                        OutlinedButton(
                            onClick = onExportVideo,
                            enabled = !isBusy,
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, if (needsVideoSync) StudioAccent else StudioOutline),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Outlined.VideoFile, null, tint = StudioAccent)
                            Spacer(Modifier.width(6.dp))
                            Text(if (needsVideoSync) "تصدير MP4 (مع القص/السرعة)" else "تصدير MP4")
                        }
                    }
                    if (!exportMessage.isNullOrBlank()) {
                        Text(exportMessage, style = MaterialTheme.typography.bodySmall, color = StudioAccent)
                    }
                    if (canShareLastExport) {
                        OutlinedButton(
                            onClick = onShareLastExport,
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, StudioAccent),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Icon(Icons.Outlined.Share, null, tint = StudioAccent)
                            Spacer(Modifier.width(6.dp))
                            Text("مشاركة", color = StudioAccent)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InteractiveGapWaveform(
    peaks: FloatArray,
    durationMs: Long,
    positionMs: Long,
    segments: List<KeepSegment>,
    onTapMs: (Long) -> Unit
) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(96.dp)
            .pointerInput(durationMs, segments) {
                detectTapGestures { offset ->
                    if (durationMs > 0L && size.width > 0) {
                        onTapMs(((offset.x / size.width).coerceIn(0f, 1f) * durationMs).toLong())
                    }
                }
            }
    ) {
        val w = size.width
        val h = size.height
        val centerY = h / 2f

        if (durationMs > 0L) {
            for (seg in segments) {
                if (seg.action == SegmentAction.KEEP) continue
                val xStart = (seg.startMs.toFloat() / durationMs) * w
                val xEnd = (seg.endMs.toFloat() / durationMs) * w
                val color = if (seg.action == SegmentAction.CUT) StudioRed.copy(alpha = 0.28f) else StudioAmber.copy(alpha = 0.26f)
                drawRect(color = color, topLeft = Offset(xStart, 0f), size = Size((xEnd - xStart).coerceAtLeast(2f), h))
            }
        }

        if (peaks.isNotEmpty()) {
            val step = w / peaks.size
            for (i in peaks.indices) {
                val amp = (peaks[i] * (h * 0.43f)).coerceAtLeast(2f)
                val x = i * step + step / 2f
                drawLine(color = StudioAccent, start = Offset(x, centerY - amp), end = Offset(x, centerY + amp), strokeWidth = maxOf(1.8f, step * 0.56f))
            }
        }

        if (durationMs > 0L) {
            val px = (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) * w
            drawLine(color = Color.White, start = Offset(px, 0f), end = Offset(px, h), strokeWidth = 3f)
        }
    }
}

@Composable
private fun StemRow(
    label: String,
    gain: Float,
    muted: Boolean,
    solo: Boolean,
    onGain: (Float) -> Unit,
    onMute: () -> Unit,
    onSolo: () -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            FilterChip(selected = muted, onClick = onMute, label = { Text("M") })
            FilterChip(selected = solo, onClick = onSolo, label = { Text("S") })
        }
        Slider(value = gain, onValueChange = onGain, valueRange = 0f..1.5f)
    }
}

private fun formatMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L)) / 1000L
    return "%02d:%02d".format(totalSec / 60L, totalSec % 60L)
}
