package com.naqistudio.app.ui.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CompareArrows
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.FastForward
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Redo
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material.icons.outlined.ZoomOut
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.naqistudio.app.core.audio.MixerState
import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.vad.GapDetectionMode
import com.naqistudio.app.ml.vad.GapDetectorConfig
import com.naqistudio.app.ml.vad.GapRemoverEngine
import com.naqistudio.app.ml.vad.KeepSegment
import com.naqistudio.app.ml.vad.SegmentAction
import com.naqistudio.app.ui.theme.ConsoleBay
import com.naqistudio.app.ui.theme.ConsoleElevated
import com.naqistudio.app.ui.theme.ConsoleWell
import com.naqistudio.app.ui.theme.DeskObsidian
import com.naqistudio.app.ui.theme.HairlineRule
import com.naqistudio.app.ui.theme.InkBone
import com.naqistudio.app.ui.theme.InkPewter
import com.naqistudio.app.ui.theme.MonoReadoutBrightStyle
import com.naqistudio.app.ui.theme.MonoReadoutStyle
import com.naqistudio.app.ui.theme.PatchWaveformGlyph
import com.naqistudio.app.ui.theme.SignalVermilion
import com.naqistudio.app.ui.theme.SignalVermilionDim
import com.naqistudio.app.ui.theme.StemBrass
import com.naqistudio.app.ui.theme.StemSage
import kotlin.math.abs
import kotlin.math.hypot

@Composable
fun StudioScreen(
    padding: PaddingValues,
    project: StudioProject?,
    vocalsPeaks: FloatArray,
    instrumentalPeaks: FloatArray,
    durationMs: Long,
    positionMs: Long,
    isPlaying: Boolean,
    mixerState: MixerState,
    segments: List<KeepSegment>,
    gapConfig: GapDetectorConfig,
    masteringEnabled: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    exportMessage: String?,
    canShareLastExport: Boolean,
    isBusy: Boolean,
    onGoToNew: () -> Unit,
    onTogglePlay: () -> Unit,
    onSeekMs: (Long) -> Unit,
    onMixerChange: (MixerState) -> Unit,
    onGapConfigChange: (GapDetectorConfig) -> Unit,
    onMasteringToggle: (Boolean) -> Unit,
    onAnalyzeGaps: () -> Unit,
    onTapSegmentIndex: (Int) -> Unit,
    onResizeSegmentEdge: (index: Int, moveStart: Boolean, newMs: Long, recordUndo: Boolean) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onPreviewSelectedGaps: () -> Unit,
    onPreviewAfterCuts: () -> Unit,
    onExportWav: () -> Unit,
    onExportM4a: () -> Unit,
    onExportVocalsOnly: () -> Unit,
    onExportInstrumentalOnly: () -> Unit,
    onExportVocalsMp3: () -> Unit,
    onExportInstrumentalMp3: () -> Unit,
    onExportExtraStem: (stemKey: String, asMp3: Boolean) -> Unit,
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
            PatchWaveformGlyph(modifier = Modifier.size(64.dp))
            Spacer(Modifier.height(16.dp))
            Text("الاستوديو فاضي حالياً", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text("افتح مشروعاً من المكتبة أو ابدأ فصلاً جديداً", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(18.dp))
            OutlinedButton(
                onClick = onGoToNew,
                border = BorderStroke(1.dp, HairlineRule),
                shape = RoundedCornerShape(6.dp)
            ) {
                Text("ابدأ فصلاً جديداً", color = InkBone)
            }
        }
        return
    }

    val haptics = LocalHapticFeedback.current
    val stats = GapRemoverEngine.computeStats(segments, gapConfig.speedUpFactor)
    val needsVideoSync = GapRemoverEngine.requiresVideoReencode(segments, mixerState.tempo, mixerState.pitch)
    var inspectorTab by rememberSaveable { mutableIntStateOf(0) } // 0 Mixer, 1 Gaps, 2 Export
    var waveformZoom by rememberSaveable(project.id) { mutableFloatStateOf(1f) }
    var editCutsMode by rememberSaveable { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(DeskObsidian)
            .padding(padding)
    ) {
        // 1. Compact Track Header
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(project.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    Text(
                        "${formatMsTenths(positionMs)} / ${formatMsTenths(durationMs)}",
                        style = MonoReadoutStyle
                    )
                }
            }
            if (segments.any { it.action != SegmentAction.KEEP }) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .background(if (editCutsMode) SignalVermilionDim else ConsoleBay)
                        .border(1.dp, if (editCutsMode) SignalVermilion else HairlineRule, RoundedCornerShape(4.dp))
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            editCutsMode = !editCutsMode
                        }
                        .padding(horizontal = 8.dp, vertical = 5.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(Icons.Outlined.ContentCut, null, modifier = Modifier.size(13.dp), tint = if (editCutsMode) SignalVermilion else InkPewter)
                        Text(
                            if (editCutsMode) "تعديل القص" else "تحديد",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (editCutsMode) SignalVermilion else InkPewter
                        )
                    }
                }
            }
            IconButton(
                onClick = { waveformZoom = (waveformZoom / 1.5f).coerceAtLeast(1f) },
                enabled = waveformZoom > 1.01f,
                modifier = Modifier.size(28.dp)
            ) { Icon(Icons.Outlined.ZoomOut, "تصغير", modifier = Modifier.size(17.dp), tint = InkPewter) }
            Text(
                "${"%.1f".format(waveformZoom)}x",
                style = MonoReadoutStyle,
                modifier = Modifier.clickable { waveformZoom = 1f }
            )
            IconButton(
                onClick = { waveformZoom = (waveformZoom * 1.5f).coerceAtMost(6f) },
                enabled = waveformZoom < 5.9f,
                modifier = Modifier.size(28.dp)
            ) { Icon(Icons.Outlined.ZoomIn, "تكبير", modifier = Modifier.size(17.dp), tint = InkPewter) }
        }

        // 2. HERO FOCAL STAGE — Full-Bleed LTR Dual Waveform Timeline Bay
        HorizontalDivider(color = HairlineRule, thickness = 1.dp)
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            MasteringWaveformStage(
                vocalsPeaks = vocalsPeaks,
                instrumentalPeaks = if (project.isJumpcutOnly) FloatArray(0) else instrumentalPeaks,
                durationMs = durationMs,
                positionMs = positionMs,
                isPlaying = isPlaying,
                segments = segments,
                zoom = waveformZoom,
                editCutsMode = editCutsMode,
                onZoomChange = { waveformZoom = it.coerceIn(1f, 6f) },
                onSeekMs = onSeekMs,
                onToggleSegment = { idx ->
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    onTapSegmentIndex(idx)
                },
                onResizeEdge = onResizeSegmentEdge
            )
        }
        HorizontalDivider(color = HairlineRule, thickness = 1.dp)

        // Subtle scrub ruler directly under the bay
        if (durationMs > 0L) {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Slider(
                    value = positionMs.toFloat().coerceIn(0f, durationMs.toFloat()),
                    onValueChange = { onSeekMs(it.toLong()) },
                    valueRange = 0f..durationMs.toFloat(),
                    colors = SliderDefaults.colors(
                        thumbColor = InkBone,
                        activeTrackColor = SignalVermilion,
                        inactiveTrackColor = HairlineRule
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(26.dp)
                        .padding(horizontal = 12.dp)
                )
            }
        }

        // 3. Three-Way Segmented Inspector Strip
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(DeskObsidian)
        ) {
            listOf("الميكسر", "الفراغات", "التصدير").forEachIndexed { idx, label ->
                val selected = inspectorTab == idx
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clickable {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            inspectorTab = idx
                        }
                        .padding(top = 10.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (selected) InkBone else InkPewter,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
                    )
                    Spacer(Modifier.height(8.dp))
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(2.dp)
                            .background(if (selected) SignalVermilion else HairlineRule)
                    )
                }
            }
        }

        // 4. Active Inspector Bay (scrollable independently — Waveform & Transport stay locked!)
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (inspectorTab) {
                0 -> MixerInspector(
                    project = project,
                    mixerState = mixerState,
                    isBusy = isBusy,
                    onMixerChange = onMixerChange,
                    onExportExtraStem = onExportExtraStem
                )
                1 -> GapsInspector(
                    project = project,
                    gapConfig = gapConfig,
                    statsGapCount = stats.gapCount,
                    statsRemovedMs = stats.totalRemovedMs,
                    isBusy = isBusy,
                    onGapConfigChange = onGapConfigChange,
                    onAnalyzeGaps = onAnalyzeGaps,
                    onPreviewSelectedGaps = onPreviewSelectedGaps,
                    onPreviewAfterCuts = onPreviewAfterCuts
                )
                else -> ExportInspector(
                    project = project,
                    masteringEnabled = masteringEnabled,
                    needsVideoSync = needsVideoSync,
                    exportMessage = exportMessage,
                    canShareLastExport = canShareLastExport,
                    isBusy = isBusy,
                    onMasteringToggle = onMasteringToggle,
                    onExportWav = onExportWav,
                    onExportM4a = onExportM4a,
                    onExportVocalsOnly = onExportVocalsOnly,
                    onExportInstrumentalOnly = onExportInstrumentalOnly,
                    onExportVocalsMp3 = onExportVocalsMp3,
                    onExportInstrumentalMp3 = onExportInstrumentalMp3,
                    onExportVideo = onExportVideo,
                    onShareLastExport = onShareLastExport
                )
            }
        }

        // 5. Sticky Bottom Hardware Transport Deck
        HorizontalDivider(color = HairlineRule, thickness = 1.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(ConsoleWell)
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onUndo, enabled = canUndo, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Outlined.Undo, "تراجع", tint = if (canUndo) InkBone else InkPewter.copy(alpha = 0.35f), modifier = Modifier.size(19.dp))
                }
                IconButton(onClick = onRedo, enabled = canRedo, modifier = Modifier.size(38.dp)) {
                    Icon(Icons.Outlined.Redo, "إعادة", tint = if (canRedo) InkBone else InkPewter.copy(alpha = 0.35f), modifier = Modifier.size(19.dp))
                }
            }

            // Center giant vermilion hardware Play/Pause disc
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(CircleShape)
                    .background(SignalVermilion)
                    .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onTogglePlay()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    contentDescription = if (isPlaying) "إيقاف" else "تشغيل",
                    tint = InkBone,
                    modifier = Modifier.size(28.dp)
                )
            }

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (stats.gapCount > 0) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(ConsoleBay)
                            .border(1.dp, HairlineRule, RoundedCornerShape(4.dp))
                            .clickable(enabled = !isBusy) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onPreviewAfterCuts()
                            }
                            .padding(horizontal = 9.dp, vertical = 7.dp)
                    ) {
                        Icon(Icons.Outlined.FastForward, "بعد القص", tint = StemBrass, modifier = Modifier.size(17.dp))
                    }
                }
                if (!project.isJumpcutOnly) {
                    val isOrig = mixerState.abCompareOriginal
                    val readyOrig = project.originalWavPath != null
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(if (isOrig) SignalVermilionDim else ConsoleBay)
                            .border(1.dp, if (isOrig) SignalVermilion else HairlineRule, RoundedCornerShape(4.dp))
                            .clickable(enabled = readyOrig) {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onMixerChange(mixerState.copy(abCompareOriginal = !isOrig))
                            }
                            .padding(horizontal = 10.dp, vertical = 7.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            Icon(Icons.Outlined.CompareArrows, null, modifier = Modifier.size(14.dp), tint = if (isOrig) SignalVermilion else if (readyOrig) InkBone else InkPewter)
                            Text(
                                if (isOrig) "الأصلي" else "A/B",
                                style = MonoReadoutBrightStyle,
                                color = if (isOrig) SignalVermilion else if (readyOrig) InkBone else InkPewter
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MixerInspector(
    project: StudioProject,
    mixerState: MixerState,
    isBusy: Boolean,
    onMixerChange: (MixerState) -> Unit,
    onExportExtraStem: (String, Boolean) -> Unit
) {
    if (!project.isJumpcutOnly) {
        ConsoleFaderRow(
            label = "الصوت",
            accent = StemSage,
            gain = mixerState.vocalsGain,
            muted = mixerState.vocalsMuted,
            solo = mixerState.vocalsSolo,
            onGain = { onMixerChange(mixerState.copy(vocalsGain = it)) },
            onMute = { onMixerChange(mixerState.copy(vocalsMuted = !mixerState.vocalsMuted)) },
            onSolo = { onMixerChange(mixerState.copy(vocalsSolo = !mixerState.vocalsSolo)) }
        )
        HorizontalDivider(color = HairlineRule, thickness = 1.dp)
        ConsoleFaderRow(
            label = "الموسيقى",
            accent = StemBrass,
            gain = mixerState.instrumentalGain,
            muted = mixerState.instrumentalMuted,
            solo = mixerState.instrumentalSolo,
            onGain = { onMixerChange(mixerState.copy(instrumentalGain = it)) },
            onMute = { onMixerChange(mixerState.copy(instrumentalMuted = !mixerState.instrumentalMuted)) },
            onSolo = { onMixerChange(mixerState.copy(instrumentalSolo = !mixerState.instrumentalSolo)) }
        )
        HorizontalDivider(color = HairlineRule, thickness = 1.dp)
    }

    // Speed & Pitch row
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("السرعة والنغمة", style = MaterialTheme.typography.labelMedium, color = InkPewter)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("${"%.2f".format(mixerState.tempo)}x  /  ${"%.2f".format(mixerState.pitch)}x", style = MonoReadoutBrightStyle)
                if (mixerState.tempo != 1f || mixerState.pitch != 1f) {
                    IconButton(onClick = { onMixerChange(mixerState.copy(tempo = 1f, pitch = 1f)) }, modifier = Modifier.size(26.dp)) {
                        Icon(Icons.Outlined.Refresh, "إعادة", tint = SignalVermilion, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }
        Slider(
            value = mixerState.tempo,
            onValueChange = { onMixerChange(mixerState.copy(tempo = it)) },
            valueRange = 0.5f..2.0f,
            colors = consoleSliderColors(StemSage)
        )
        Slider(
            value = mixerState.pitch,
            onValueChange = { onMixerChange(mixerState.copy(pitch = it)) },
            valueRange = 0.5f..2.0f,
            colors = consoleSliderColors(StemBrass)
        )
    }

    if (project.extraStems.isNotEmpty()) {
        HorizontalDivider(color = HairlineRule, thickness = 1.dp)
        Text("المسارات المنفصلة", style = MaterialTheme.typography.labelMedium, color = StemBrass)
        project.extraStems.keys.forEach { key ->
            val hasMp3 = project.extraStemsMp3.containsKey(key)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(stemArabicLabel(key), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                HairlineActionButton("WAV", enabled = !isBusy) { onExportExtraStem(key, false) }
                if (hasMp3) {
                    HairlineActionButton("MP3", accent = StemBrass, enabled = !isBusy) { onExportExtraStem(key, true) }
                }
            }
            HorizontalDivider(color = HairlineRule.copy(alpha = 0.55f), thickness = 1.dp)
        }
    }
}

@Composable
private fun GapsInspector(
    project: StudioProject,
    gapConfig: GapDetectorConfig,
    statsGapCount: Int,
    statsRemovedMs: Long,
    isBusy: Boolean,
    onGapConfigChange: (GapDetectorConfig) -> Unit,
    onAnalyzeGaps: () -> Unit,
    onPreviewSelectedGaps: () -> Unit,
    onPreviewAfterCuts: () -> Unit
) {
    var showAdvanced by rememberSaveable { mutableStateOf(false) }

    // Segmented Mode & Action rails
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SegmentedRail(
            modifier = Modifier.weight(1f),
            items = listOf("أغاني", "كلام"),
            selectedIndex = if (gapConfig.mode == GapDetectionMode.SONGS) 0 else 1,
            onSelect = { idx ->
                onGapConfigChange(gapConfig.copy(mode = if (idx == 0) GapDetectionMode.SONGS else GapDetectionMode.SPEECH_VIDEO))
            }
        )
        SegmentedRail(
            modifier = Modifier.weight(1.2f),
            items = listOf("قص", "كتم", "تسريع"),
            selectedIndex = when (gapConfig.defaultGapAction) {
                SegmentAction.CUT -> 0
                SegmentAction.MUTE -> 1
                else -> 2
            },
            onSelect = { idx ->
                val act = when (idx) { 0 -> SegmentAction.CUT; 1 -> SegmentAction.MUTE; else -> SegmentAction.SPEED_UP }
                onGapConfigChange(gapConfig.copy(defaultGapAction = act))
            }
        )
    }

    if (gapConfig.defaultGapAction == SegmentAction.SPEED_UP) {
        val speeds = listOf(1.5f, 2f, 3f, 4f)
        val sel = speeds.indexOfFirst { abs(it - gapConfig.speedUpFactor) < 0.1f }.coerceAtLeast(1)
        SegmentedRail(
            modifier = Modifier.fillMaxWidth(),
            items = speeds.map { if (it == 1.5f) "1.5x" else "${it.toInt()}x" },
            selectedIndex = sel,
            onSelect = { onGapConfigChange(gapConfig.copy(speedUpFactor = speeds[it])) }
        )
    }

    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text("أقل طول للفراغ", style = MaterialTheme.typography.bodySmall)
        Text("${"%.1f".format(gapConfig.minGapMs / 1000f)}s", style = MonoReadoutBrightStyle)
    }
    Slider(
        value = gapConfig.minGapMs.toFloat(),
        onValueChange = { onGapConfigChange(gapConfig.copy(minGapMs = it.toLong())) },
        valueRange = 400f..6000f,
        colors = consoleSliderColors(SignalVermilion)
    )

    ToggleSettingRow("حفظ التنفس والوقفات", gapConfig.preserveBreaths) {
        onGapConfigChange(gapConfig.copy(preserveBreaths = it))
    }
    if (!project.isJumpcutOnly) {
        ToggleSettingRow("كشف ذكي مزدوج (صوت مقابل موسيقى)", gapConfig.useDualStemRatio) {
            onGapConfigChange(gapConfig.copy(useDualStemRatio = it))
        }
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { showAdvanced = !showAdvanced }
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Icon(Icons.Outlined.Tune, null, modifier = Modifier.size(15.dp), tint = InkPewter)
        Text(if (showAdvanced) "إخفاء الضبط الدقيق" else "ضبط دقيق", style = MaterialTheme.typography.bodySmall, color = InkPewter)
    }

    AnimatedVisibility(visible = showAdvanced) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.background(ConsoleWell).padding(12.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("حد الفتح / الإغلاق", style = MaterialTheme.typography.bodySmall)
                Text("${gapConfig.openDb.toInt()} / ${gapConfig.closeDb.toInt()} dB", style = MonoReadoutStyle)
            }
            Slider(value = gapConfig.openDb, onValueChange = { onGapConfigChange(gapConfig.copy(openDb = it, closeDb = minOf(gapConfig.closeDb, it - 2f))) }, valueRange = -55f..-18f, colors = consoleSliderColors(StemSage))
            Slider(value = gapConfig.closeDb, onValueChange = { onGapConfigChange(gapConfig.copy(closeDb = minOf(it, gapConfig.openDb - 2f))) }, valueRange = -65f..-22f, colors = consoleSliderColors(StemSage))
            if (!project.isJumpcutOnly && gapConfig.useDualStemRatio) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("نسبة الصوت إلى الموسيقى", style = MaterialTheme.typography.bodySmall)
                    Text("${gapConfig.vocalOverInstMinDb.toInt()} dB", style = MonoReadoutStyle)
                }
                Slider(value = gapConfig.vocalOverInstMinDb, onValueChange = { onGapConfigChange(gapConfig.copy(vocalOverInstMinDb = it)) }, valueRange = -14f..4f, colors = consoleSliderColors(StemBrass))
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Padding / Crossfade", style = MaterialTheme.typography.bodySmall)
                Text("${gapConfig.paddingBeforeMs}ms / ${gapConfig.crossfadeMs}ms", style = MonoReadoutStyle)
            }
            Slider(value = gapConfig.paddingBeforeMs.toFloat(), onValueChange = { val p = it.toLong(); onGapConfigChange(gapConfig.copy(paddingBeforeMs = p, paddingAfterMs = p + 40L)) }, valueRange = 50f..400f, colors = consoleSliderColors(InkPewter))
            Slider(value = gapConfig.crossfadeMs.toFloat(), onValueChange = { onGapConfigChange(gapConfig.copy(crossfadeMs = it.toLong())) }, valueRange = 10f..100f, colors = consoleSliderColors(InkPewter))
        }
    }

    if (statsGapCount > 0) {
        Text(
            "$statsGapCount فراغ  •  توفير ${formatMsTenths(statsRemovedMs)}",
            style = MonoReadoutBrightStyle,
            color = StemBrass
        )
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Button(
            onClick = onAnalyzeGaps,
            enabled = !isBusy,
            modifier = Modifier.weight(1.1f).height(44.dp),
            colors = ButtonDefaults.buttonColors(containerColor = SignalVermilion),
            shape = RoundedCornerShape(6.dp)
        ) { Text("تحليل", fontWeight = FontWeight.SemiBold) }
        OutlinedButton(
            onClick = onPreviewSelectedGaps,
            enabled = !isBusy && statsGapCount > 0,
            modifier = Modifier.weight(1f).height(44.dp),
            border = BorderStroke(1.dp, StemBrass.copy(alpha = 0.7f)),
            shape = RoundedCornerShape(6.dp)
        ) { Text("الفراغات", color = StemBrass, maxLines = 1) }
        OutlinedButton(
            onClick = onPreviewAfterCuts,
            enabled = !isBusy && statsGapCount > 0,
            modifier = Modifier.weight(1f).height(44.dp),
            border = BorderStroke(1.dp, HairlineRule),
            shape = RoundedCornerShape(6.dp)
        ) { Text("بعد القص", color = InkBone, maxLines = 1) }
    }
}

@Composable
private fun ExportInspector(
    project: StudioProject,
    masteringEnabled: Boolean,
    needsVideoSync: Boolean,
    exportMessage: String?,
    canShareLastExport: Boolean,
    isBusy: Boolean,
    onMasteringToggle: (Boolean) -> Unit,
    onExportWav: () -> Unit,
    onExportM4a: () -> Unit,
    onExportVocalsOnly: () -> Unit,
    onExportInstrumentalOnly: () -> Unit,
    onExportVocalsMp3: () -> Unit,
    onExportInstrumentalMp3: () -> Unit,
    onExportVideo: () -> Unit,
    onShareLastExport: () -> Unit
) {
    ToggleSettingRow("ماسترينج -14 dB + Fade In/Out", masteringEnabled, onMasteringToggle)
    HorizontalDivider(color = HairlineRule, thickness = 1.dp)

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        Button(
            onClick = onExportWav,
            enabled = !isBusy,
            modifier = Modifier.weight(1f).height(46.dp),
            colors = ButtonDefaults.buttonColors(containerColor = SignalVermilion),
            shape = RoundedCornerShape(6.dp)
        ) {
            Icon(Icons.Outlined.Download, null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("WAV", style = MonoReadoutBrightStyle)
        }
        OutlinedButton(
            onClick = onExportM4a,
            enabled = !isBusy,
            modifier = Modifier.weight(1f).height(46.dp),
            border = BorderStroke(1.dp, HairlineRule),
            shape = RoundedCornerShape(6.dp)
        ) { Text("M4A (AAC)", style = MonoReadoutBrightStyle) }
    }

    if (!project.isJumpcutOnly) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            HairlineActionButton("صوت WAV", Modifier.weight(1f), enabled = !isBusy, onClick = onExportVocalsOnly)
            HairlineActionButton("موسيقى WAV", Modifier.weight(1f), enabled = !isBusy, onClick = onExportInstrumentalOnly)
        }
        if (project.mp3VocalsPath != null || project.mp3InstPath != null) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                HairlineActionButton("صوت MP3", Modifier.weight(1f), accent = StemSage, enabled = !isBusy && project.mp3VocalsPath != null, onClick = onExportVocalsMp3)
                HairlineActionButton("موسيقى MP3", Modifier.weight(1f), accent = StemBrass, enabled = !isBusy && project.mp3InstPath != null, onClick = onExportInstrumentalMp3)
            }
        }
    }

    if (project.hasVideoTrack) {
        OutlinedButton(
            onClick = onExportVideo,
            enabled = !isBusy,
            modifier = Modifier.fillMaxWidth().height(46.dp),
            border = BorderStroke(1.dp, if (needsVideoSync) SignalVermilion else HairlineRule),
            shape = RoundedCornerShape(6.dp)
        ) {
            Icon(Icons.Outlined.VideoFile, null, tint = if (needsVideoSync) SignalVermilion else InkBone, modifier = Modifier.size(17.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                if (needsVideoSync) "تصدير MP4 (مع القص والمزامنة)" else "تصدير MP4 (نسخ سريع)",
                color = InkBone
            )
        }
    } else if (project.wasTrimmedVideo) {
        Text(
            "الفيديو اتقص قبل الفصل، لذلك يتاح تصدير الصوت فقط (WAV / M4A).",
            style = MaterialTheme.typography.bodySmall,
            color = InkPewter
        )
    }

    if (!exportMessage.isNullOrBlank()) {
        Text(exportMessage, style = MaterialTheme.typography.bodySmall, color = StemBrass)
    }
    if (canShareLastExport) {
        OutlinedButton(
            onClick = onShareLastExport,
            modifier = Modifier.fillMaxWidth().height(44.dp),
            border = BorderStroke(1.dp, StemSage),
            shape = RoundedCornerShape(6.dp)
        ) {
            Icon(Icons.Outlined.Share, null, tint = StemSage, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text("مشاركة آخر ملف", color = StemSage)
        }
    }
}

@Composable
private fun MasteringWaveformStage(
    vocalsPeaks: FloatArray,
    instrumentalPeaks: FloatArray,
    durationMs: Long,
    positionMs: Long,
    isPlaying: Boolean,
    segments: List<KeepSegment>,
    zoom: Float,
    editCutsMode: Boolean,
    onZoomChange: (Float) -> Unit,
    onSeekMs: (Long) -> Unit,
    onToggleSegment: (Int) -> Unit,
    onResizeEdge: (index: Int, moveStart: Boolean, newMs: Long, recordUndo: Boolean) -> Unit
) {
    val scrollState = rememberScrollState()
    val hasInst = instrumentalPeaks.isNotEmpty()
    val stageHeight = if (hasInst) 172.dp else 132.dp
    val rulerHeight = 20.dp
    val latestZoom by rememberUpdatedState(zoom)
    val latestOnZoom by rememberUpdatedState(onZoomChange)
    val latestDuration by rememberUpdatedState(durationMs)
    val latestSegments by rememberUpdatedState(segments)
    val latestEditMode by rememberUpdatedState(editCutsMode)
    val density = LocalDensity.current

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .background(ConsoleBay)
            .pointerInput(Unit) {
                awaitPointerEventScope {
                    var prevSpan = 0f
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.filter { it.pressed }
                        if (pressed.size >= 2) {
                            val span = hypot(
                                (pressed[0].position.x - pressed[1].position.x).toDouble(),
                                (pressed[0].position.y - pressed[1].position.y).toDouble()
                            ).toFloat()
                            if (prevSpan > 10f && span > 10f) {
                                val factor = span / prevSpan
                                if (factor !in 0.99f..1.01f) {
                                    latestOnZoom((latestZoom * factor).coerceIn(1f, 6f))
                                    pressed.forEach { it.consume() }
                                }
                            }
                            prevSpan = span
                        } else {
                            prevSpan = 0f
                        }
                    }
                }
            }
    ) {
        val viewportPx = with(density) { maxWidth.toPx() }
        val canvasWidthDp = maxWidth * zoom
        val totalWidthPx = viewportPx * zoom

        // Auto-scroll to follow playhead smoothly when zoomed & playing.
        LaunchedEffect(positionMs, isPlaying, zoom) {
            if (isPlaying && zoom > 1.05f && durationMs > 0L && totalWidthPx > viewportPx) {
                val playX = (positionMs.toFloat() / durationMs) * totalWidthPx
                val targetScroll = (playX - viewportPx * 0.35f).toInt().coerceIn(0, (totalWidthPx - viewportPx).toInt())
                scrollState.scrollTo(targetScroll)
            }
        }

        val edgeHitPx = with(density) { 14.dp.toPx() }
        var draggingEdge by rememberSaveable { mutableStateOf<Int?>(null) }
        var draggingStart by rememberSaveable { mutableStateOf(false) }
        var didRecordDragUndo by rememberSaveable { mutableStateOf(false) }

        Box(modifier = Modifier.horizontalScroll(scrollState, enabled = draggingEdge == null)) {
            Column(modifier = Modifier.width(canvasWidthDp)) {
                // Precision Timecode Ruler
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(rulerHeight)
                        .background(ConsoleWell)
                ) {
                    val w = size.width
                    val h = size.height
                    drawLine(HairlineRule, Offset(0f, h), Offset(w, h), strokeWidth = 1f)
                    if (durationMs > 0L) {
                        val tickStepMs = when {
                            durationMs / zoom > 300_000L -> 30_000L
                            durationMs / zoom > 90_000L -> 15_000L
                            else -> 5_000L
                        }
                        var t = 0L
                        while (t <= durationMs) {
                            val x = (t.toFloat() / durationMs) * w
                            drawLine(InkPewter.copy(alpha = 0.6f), Offset(x, h * 0.45f), Offset(x, h), strokeWidth = 1.2f)
                            t += tickStepMs
                        }
                    }
                }

                // Dual Waveform Canvas + diagonal hatched gap zones + draggable handles
                Canvas(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(stageHeight)
                        .pointerInput(Unit) {
                            detectTapGestures(
                                onTap = { offset ->
                                    val dur = latestDuration
                                    if (dur <= 0L || size.width <= 0) return@detectTapGestures
                                    val ms = ((offset.x / size.width).coerceIn(0f, 1f) * dur).toLong()
                                    if (latestEditMode) {
                                        val idx = latestSegments.indexOfFirst { ms in it.startMs..it.endMs }
                                        if (idx >= 0) onToggleSegment(idx)
                                    } else {
                                        onSeekMs(ms)
                                    }
                                },
                                onLongPress = { offset ->
                                    val dur = latestDuration
                                    if (dur <= 0L || size.width <= 0) return@detectTapGestures
                                    val ms = ((offset.x / size.width).coerceIn(0f, 1f) * dur).toLong()
                                    val idx = latestSegments.indexOfFirst { ms in it.startMs..it.endMs }
                                    if (idx >= 0) onToggleSegment(idx)
                                }
                            )
                        }
                        .pointerInput(editCutsMode, durationMs) {
                            if (!editCutsMode || durationMs <= 0L) return@pointerInput
                            detectHorizontalDragGestures(
                                onDragStart = { start ->
                                    val w = size.width.toFloat().coerceAtLeast(1f)
                                    var foundIdx: Int? = null
                                    var isStart = false
                                    var bestDist = edgeHitPx
                                    latestSegments.forEachIndexed { i, seg ->
                                        if (seg.action == SegmentAction.KEEP) return@forEachIndexed
                                        val sx = (seg.startMs.toFloat() / durationMs) * w
                                        val ex = (seg.endMs.toFloat() / durationMs) * w
                                        val dS = abs(start.x - sx)
                                        val dE = abs(start.x - ex)
                                        if (i > 0 && dS < bestDist) { bestDist = dS; foundIdx = i; isStart = true }
                                        if (i < latestSegments.lastIndex && dE < bestDist) { bestDist = dE; foundIdx = i; isStart = false }
                                    }
                                    draggingEdge = foundIdx
                                    draggingStart = isStart
                                    didRecordDragUndo = false
                                },
                                onDragEnd = { draggingEdge = null; didRecordDragUndo = false },
                                onDragCancel = { draggingEdge = null; didRecordDragUndo = false },
                                onHorizontalDrag = { change, _ ->
                                    val idx = draggingEdge ?: return@detectHorizontalDragGestures
                                    change.consume()
                                    val ms = ((change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f) * durationMs).toLong()
                                    onResizeEdge(idx, draggingStart, ms, !didRecordDragUndo)
                                    didRecordDragUndo = true
                                }
                            )
                        }
                ) {
                    val w = size.width
                    val h = size.height

                    // Non-KEEP regions with subtle diagonal hatch pattern
                    if (durationMs > 0L) {
                        for (seg in segments) {
                            if (seg.action == SegmentAction.KEEP) continue
                            val xs = (seg.startMs.toFloat() / durationMs) * w
                            val xe = (seg.endMs.toFloat() / durationMs) * w
                            val segW = (xe - xs).coerceAtLeast(2f)
                            val baseColor = if (seg.action == SegmentAction.CUT) SignalVermilion else StemBrass
                            drawRect(color = baseColor.copy(alpha = 0.16f), topLeft = Offset(xs, 0f), size = Size(segW, h))
                            clipRect(left = xs, top = 0f, right = xs + segW, bottom = h) {
                                var hx = xs - h
                                while (hx < xs + segW) {
                                    drawLine(
                                        color = baseColor.copy(alpha = 0.28f),
                                        start = Offset(hx, h),
                                        end = Offset(hx + h, 0f),
                                        strokeWidth = 1.4f
                                    )
                                    hx += 16f
                                }
                            }
                            if (editCutsMode) {
                                drawLine(baseColor, Offset(xs, 0f), Offset(xs, h), strokeWidth = 3f)
                                drawLine(baseColor, Offset(xe, 0f), Offset(xe, h), strokeWidth = 3f)
                                drawCircle(baseColor, radius = 6f, center = Offset(xs, 10f))
                                drawCircle(baseColor, radius = 6f, center = Offset(xe, h - 10f))
                            }
                        }
                    }

                    // Dual waveforms
                    if (hasInst) {
                        val topCenter = h * 0.27f
                        val botCenter = h * 0.73f
                        val maxAmp = h * 0.21f
                        drawLine(HairlineRule, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), strokeWidth = 1.5f)
                        if (vocalsPeaks.isNotEmpty()) {
                            val step = w / vocalsPeaks.size
                            for (i in vocalsPeaks.indices) {
                                val amp = (vocalsPeaks[i] * maxAmp).coerceAtLeast(1.5f)
                                val x = i * step + step / 2f
                                drawLine(StemSage, Offset(x, topCenter - amp), Offset(x, topCenter + amp), strokeWidth = maxOf(1.6f, step * 0.56f), cap = StrokeCap.Round)
                            }
                        }
                        val stepI = w / instrumentalPeaks.size
                        for (i in instrumentalPeaks.indices) {
                            val amp = (instrumentalPeaks[i] * maxAmp).coerceAtLeast(1.5f)
                            val x = i * stepI + stepI / 2f
                            drawLine(StemBrass.copy(alpha = 0.88f), Offset(x, botCenter - amp), Offset(x, botCenter + amp), strokeWidth = maxOf(1.6f, stepI * 0.56f), cap = StrokeCap.Round)
                        }
                    } else if (vocalsPeaks.isNotEmpty()) {
                        val centerY = h / 2f
                        val step = w / vocalsPeaks.size
                        for (i in vocalsPeaks.indices) {
                            val amp = (vocalsPeaks[i] * (h * 0.42f)).coerceAtLeast(1.5f)
                            val x = i * step + step / 2f
                            drawLine(InkBone, Offset(x, centerY - amp), Offset(x, centerY + amp), strokeWidth = maxOf(1.8f, step * 0.56f), cap = StrokeCap.Round)
                        }
                    }

                    // Crisp hardware playhead needle
                    if (durationMs > 0L) {
                        val px = (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) * w
                        drawLine(InkBone, Offset(px, 0f), Offset(px, h), strokeWidth = 2.6f)
                        val capPath = Path().apply {
                            moveTo(px - 6f, 0f)
                            lineTo(px + 6f, 0f)
                            lineTo(px, 8f)
                            close()
                        }
                        drawPath(capPath, InkBone)
                    }
                }
            }
        }
    }
}

@Composable
private fun ConsoleFaderRow(
    label: String,
    accent: Color,
    gain: Float,
    muted: Boolean,
    solo: Boolean,
    onGain: (Float) -> Unit,
    onMute: () -> Unit,
    onSolo: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(modifier = Modifier.size(6.dp).clip(CircleShape).background(if (muted) InkPewter.copy(alpha = 0.3f) else accent))
            Text(label, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            Text("${(gain * 100).toInt()}%", style = MonoReadoutStyle)
            HardwarePushButton("M", selected = muted, activeColor = SignalVermilion, onClick = onMute)
            HardwarePushButton("S", selected = solo, activeColor = StemBrass, onClick = onSolo)
        }
        Slider(
            value = gain,
            onValueChange = onGain,
            valueRange = 0f..1.5f,
            colors = consoleSliderColors(if (muted) InkPewter else accent)
        )
    }
}

@Composable
private fun HardwarePushButton(label: String, selected: Boolean, activeColor: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(30.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(if (selected) activeColor else ConsoleBay)
            .border(1.dp, if (selected) activeColor else HairlineRule, RoundedCornerShape(4.dp))
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = MonoReadoutBrightStyle, color = if (selected) DeskObsidian else InkPewter)
    }
}

@Composable
private fun SegmentedRail(
    modifier: Modifier = Modifier,
    items: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit
) {
    Row(
        modifier = modifier
            .height(36.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(ConsoleWell)
            .border(1.dp, HairlineRule, RoundedCornerShape(6.dp))
            .padding(2.dp)
    ) {
        items.forEachIndexed { idx, label ->
            val sel = idx == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(4.dp))
                    .background(if (sel) ConsoleElevated else Color.Transparent)
                    .clickable { onSelect(idx) },
                contentAlignment = Alignment.Center
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = if (sel) InkBone else InkPewter, maxLines = 1)
            }
        }
    }
}

@Composable
private fun ToggleSettingRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = InkBone,
                checkedTrackColor = SignalVermilion,
                uncheckedThumbColor = InkPewter,
                uncheckedTrackColor = ConsoleWell,
                uncheckedBorderColor = HairlineRule
            )
        )
    }
}

@Composable
private fun HairlineActionButton(
    label: String,
    modifier: Modifier = Modifier,
    accent: Color = InkBone,
    enabled: Boolean = true,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(40.dp),
        color = ConsoleBay,
        border = BorderStroke(1.dp, if (enabled) HairlineRule else HairlineRule.copy(alpha = 0.4f)),
        shape = RoundedCornerShape(6.dp)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 10.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = if (enabled) accent else InkPewter.copy(alpha = 0.4f), maxLines = 1)
        }
    }
}

@Composable
private fun consoleSliderColors(active: Color) = SliderDefaults.colors(
    thumbColor = InkBone,
    activeTrackColor = active,
    inactiveTrackColor = HairlineRule
)

private fun stemArabicLabel(key: String): String = when (key.lowercase()) {
    "drums" -> "طبول (Drums)"
    "bass" -> "باص (Bass)"
    "guitar" -> "جيتار (Guitar)"
    "piano" -> "بيانو (Piano)"
    "other" -> "أخرى (Other)"
    else -> key
}

private fun formatMsTenths(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    val totalSec = safe / 1000L
    val tenths = (safe % 1000L) / 100L
    return "%02d:%02d.%d".format(totalSec / 60L, totalSec % 60L, tenths)
}
