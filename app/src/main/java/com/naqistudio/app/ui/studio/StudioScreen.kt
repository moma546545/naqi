package com.naqistudio.app.ui.studio

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ChevronLeft
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.ContentCopy
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Equalizer
import androidx.compose.material.icons.outlined.Forward10
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Replay10
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material.icons.outlined.Speed
import androidx.compose.material.icons.outlined.Subtitles
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.outlined.Undo
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material.icons.outlined.ZoomIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.launch
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.naqistudio.app.core.audio.EqSettings
import com.naqistudio.app.core.audio.ExportProfile
import com.naqistudio.app.core.audio.MasterTarget
import com.naqistudio.app.core.audio.MixerState
import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.vad.GapDetectionMode
import com.naqistudio.app.ml.vad.GapDetectorConfig
import com.naqistudio.app.ml.vad.GapRemoverEngine
import com.naqistudio.app.ml.vad.KeepSegment
import com.naqistudio.app.ml.vad.SegmentAction
import com.naqistudio.app.ui.theme.GapCrimson
import com.naqistudio.app.ui.theme.GlassSheet
import com.naqistudio.app.ui.theme.GlassSoft
import com.naqistudio.app.ui.theme.GlassStroke
import com.naqistudio.app.ui.theme.GlowMint
import com.naqistudio.app.ui.theme.GlowTeal
import com.naqistudio.app.ui.theme.InkMuted
import com.naqistudio.app.ui.theme.InkPrimary
import com.naqistudio.app.ui.theme.InkSubtle
import com.naqistudio.app.ui.theme.LocalAppStrings
import com.naqistudio.app.ui.theme.LocalNaqiAccent
import com.naqistudio.app.ui.theme.LocalNaqiAmoled
import com.naqistudio.app.ui.theme.LocalNaqiGlow
import com.naqistudio.app.ui.theme.LocalNaqiStageBg
import com.naqistudio.app.ui.theme.MonoReadoutBrightStyle
import com.naqistudio.app.ui.theme.MonoReadoutStyle
import com.naqistudio.app.ui.theme.PatchWaveformGlyph
import com.naqistudio.app.ui.theme.StageBlack
import com.naqistudio.app.ui.theme.StemBass
import com.naqistudio.app.ui.theme.StemDrums
import com.naqistudio.app.ui.theme.StemMusic
import com.naqistudio.app.ui.theme.StemVocals
import com.naqistudio.app.ui.theme.StemVuMeter
import java.io.File
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioScreen(
    project: StudioProject?,
    vocalsPeaks: FloatArray,
    instrumentalPeaks: FloatArray,
    extraStemPeaks: Map<String, FloatArray> = emptyMap(),
    stemLevels: Map<String, Float> = emptyMap(),
    sampleRateHz: Int = 44100,
    durationMs: Long,
    positionMs: Long,
    isPlaying: Boolean,
    skipGapsLive: Boolean,
    mixerState: MixerState,
    segments: List<KeepSegment>,
    gapConfig: GapDetectorConfig,
    masteringEnabled: Boolean,
    masterTarget: MasterTarget = MasterTarget.YOUTUBE,
    eqSettings: EqSettings = EqSettings(),
    autoDuckEnabled: Boolean = false,
    isTranscribing: Boolean = false,
    isPreparingOriginal: Boolean = false,
    originalPrepError: String? = null,
    loopStartMs: Long? = null,
    loopEndMs: Long? = null,
    canUndo: Boolean,
    canRedo: Boolean,
    exportMessage: String?,
    canShareLastExport: Boolean,
    isBusy: Boolean,
    onBack: () -> Unit,
    onGoToNew: () -> Unit,
    onTogglePlay: () -> Unit,
    onToggleSkipGapsLive: () -> Unit,
    onSeekMs: (Long) -> Unit,
    onMixerChange: (MixerState) -> Unit,
    onGapConfigChange: (GapDetectorConfig) -> Unit,
    onMasteringToggle: (Boolean) -> Unit,
    onMasterTargetChange: (MasterTarget) -> Unit = {},
    onEqChange: (EqSettings) -> Unit = {},
    onAutoDuckToggle: (Boolean) -> Unit = {},
    onResizeSegmentEdge: (index: Int, moveStart: Boolean, newMs: Long, recordUndo: Boolean) -> Unit = { _, _, _, _ -> },
    onTranscribe: (String) -> Unit = {},
    onExportSrt: () -> Unit = {},
    onSetLoopA: () -> Unit = {},
    onSetLoopB: () -> Unit = {},
    onClearLoop: () -> Unit = {},
    onApplyExportProfile: (ExportProfile) -> Unit = {},
    onAnalyzeGaps: () -> Unit,
    onTapSegmentIndex: (Int) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onPreviewSelectedGaps: () -> Unit,
    onPreviewAfterCuts: () -> Unit,
    onExportAudio: (formatId: String) -> Unit,
    onExportVocalsRaw: () -> Unit,
    onExportInstrumentalRaw: () -> Unit,
    onExportExtraStem: (stemKey: String, asRaw: Boolean) -> Unit,
    onExportVideo: () -> Unit,
    onShareLastExport: () -> Unit
) {
    val s = LocalAppStrings.current
    val accent = LocalNaqiAccent.current
    val glow = LocalNaqiGlow.current
    val stageBg = LocalNaqiStageBg.current
    val amoled = LocalNaqiAmoled.current

    if (project == null) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    if (amoled) Brush.linearGradient(listOf(stageBg, stageBg))
                    else Brush.radialGradient(
                        colors = listOf(glow.copy(alpha = 0.25f), stageBg),
                        center = Offset(540f, 360f),
                        radius = 900f
                    )
                ),
            contentAlignment = Alignment.Center
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(32.dp)) {
                PatchWaveformGlyph(modifier = Modifier.size(64.dp))
                Spacer(Modifier.height(16.dp))
                Text(if (s.isEn) "Pick a track to open the mixer" else "اختر مشروعاً لتشغيل الميكسر", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(14.dp))
                Button(
                    onClick = onGoToNew,
                    colors = ButtonDefaults.buttonColors(containerColor = InkPrimary, contentColor = StageBlack),
                    shape = RoundedCornerShape(16.dp)
                ) { Text(s.newTrack, fontWeight = FontWeight.Bold) }
            }
        }
        return
    }

    val haptics = LocalHapticFeedback.current
    val stats = GapRemoverEngine.computeStats(segments, gapConfig.speedUpFactor)
    val needsVideoSync = GapRemoverEngine.requiresVideoReencode(segments, mixerState.tempo, mixerState.pitch)
    val hasGaps = stats.gapCount > 0
    val lyricCues = remember(project.transcriptSrt) { parseSrtCues(project.transcriptSrt) }
    val activeCueIndex = remember(lyricCues, positionMs) {
        lyricCues.indexOfFirst { positionMs in it.startMs..it.endMs }
            .takeIf { it >= 0 }
            ?: lyricCues.indexOfLast { it.startMs <= positionMs }
    }

    var openSheet by rememberSaveable { mutableStateOf<String?>(null) } // "gaps" | "zoom" | "lyrics" | "master" | "speed" | "export"

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(stageBg)
    ) {
        // Ambient Apple Music-style atmospheric wash (disabled on pure AMOLED black)
        if (!amoled) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(glow.copy(alpha = 0.36f), Color.Transparent),
                        center = Offset(size.width * 0.5f, size.height * 0.04f),
                        radius = size.width * 1.15f
                    )
                )
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(GlowMint.copy(alpha = 0.18f), Color.Transparent),
                        center = Offset(size.width * 0.15f, size.height * 0.25f),
                        radius = size.width * 0.85f
                    )
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            // 1. Minimal Top Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(GlassSoft)
                        .border(1.dp, GlassStroke, CircleShape)
                        .clickable(onClick = onBack),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(if (s.isEn) Icons.Outlined.ChevronLeft else Icons.Outlined.ChevronRight, null, tint = InkPrimary, modifier = Modifier.size(22.dp))
                }
                Column(modifier = Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(project.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                    val srLabel = if (sampleRateHz % 1000 == 0) "${sampleRateHz / 1000} kHz" else "${"%.1f".format(sampleRateHz / 1000f)} kHz"
                    val metaParts = buildList {
                        add(if (project.isJumpcutOnly) "Auto-Jumpcut" else project.modelId.uppercase())
                        project.bpm?.let { add("$it BPM") }
                        project.musicalKey?.let { add(it) }
                        add(srLabel)
                    }
                    Text(
                        metaParts.joinToString(" • "),
                        style = MonoReadoutStyle,
                        maxLines = 1
                    )
                }
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(GlassSoft)
                        .border(1.dp, GlassStroke, CircleShape)
                        .clickable { openSheet = "export" },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Outlined.Download, "تصدير", tint = InkPrimary, modifier = Modifier.size(19.dp))
                }
            }

            // 2. Clean Overview Waveform Scrubber + Skip Gaps Toggle Pill
            Column(modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                    OverviewTimelineBar(
                        peaks = vocalsPeaks,
                        durationMs = durationMs,
                        positionMs = positionMs,
                        segments = segments,
                        loopStartMs = loopStartMs,
                        loopEndMs = loopEndMs,
                        onSeekMs = onSeekMs,
                        onLongPressSegment = { idx ->
                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                            onTapSegmentIndex(idx)
                        }
                    )
                }
                Spacer(Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(formatShortMs(positionMs), style = MonoReadoutBrightStyle)
                    if (hasGaps) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (skipGapsLive) StemVocals.copy(alpha = 0.16f) else GlassSoft)
                                .border(
                                    1.dp,
                                    if (skipGapsLive) StemVocals.copy(alpha = 0.42f) else GlassStroke,
                                    RoundedCornerShape(999.dp)
                                )
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onToggleSkipGapsLive()
                                }
                                .padding(horizontal = 12.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(if (skipGapsLive) StemVocals else InkSubtle)
                            )
                    Text(
                        if (s.isEn) "${if (skipGapsLive) "Skip" else "Off"} ${stats.gapCount} gaps (-${stats.totalRemovedMs / 1000}s)"
                        else if (skipGapsLive) "تخطّي ${stats.gapCount} فراغ (-${stats.totalRemovedMs / 1000} ث)" else s.skipOff,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (skipGapsLive) StemVocals else InkMuted
                    )
                        }
                    } else {
                        val statusHint = when {
                            isPreparingOriginal && !project.isJumpcutOnly -> if (s.isEn) "Preparing A/B…" else "جاري تجهيز A/B…"
                            originalPrepError != null && !project.isJumpcutOnly -> if (s.isEn) "Original unavailable" else originalPrepError
                            else -> ""
                        }
                        Text(
                            statusHint,
                            style = MaterialTheme.typography.bodySmall,
                            color = if (originalPrepError != null) StemDrums else InkMuted,
                            maxLines = 1
                        )
                    }
                    Text(formatShortMs(durationMs), style = MonoReadoutStyle)
                }
                if (lyricCues.isNotEmpty() && activeCueIndex >= 0) {
                    val cue = lyricCues[activeCueIndex]
                    Surface(
                        onClick = { openSheet = "lyrics" },
                        color = StemMusic.copy(alpha = 0.12f),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Icon(Icons.Outlined.Subtitles, null, tint = StemMusic, modifier = Modifier.size(15.dp))
                            Text(
                                cue.text,
                                style = MaterialTheme.typography.bodyMedium,
                                color = InkPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // 3. HERO PER-STEM WAVEFORM DRAGGABLE MIXER LANES (2, 4, or 6 live stems!)
            val laneHeight = if (project.extraStems.isEmpty() && !project.isJumpcutOnly) 114.dp else 78.dp
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                StemWaveformLane(
                    title = if (project.isJumpcutOnly) s.originalLabel else s.vocalsLabel,
                    icon = Icons.Outlined.GraphicEq,
                    color = StemVocals,
                    peaks = vocalsPeaks,
                    progressFrac = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
                    gain = mixerState.vocalsGain,
                    muted = mixerState.vocalsMuted,
                    solo = mixerState.vocalsSolo,
                    isPlaying = isPlaying,
                    level = stemLevels["vocals"] ?: 0f,
                    heightDp = laneHeight.value,
                    onGainChange = { onMixerChange(mixerState.copy(vocalsGain = it)) },
                    onToggleMute = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onMixerChange(mixerState.copy(vocalsMuted = !mixerState.vocalsMuted))
                    },
                    onToggleSolo = {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onMixerChange(mixerState.copy(vocalsSolo = !mixerState.vocalsSolo))
                    }
                )

                if (!project.isJumpcutOnly && project.extraStems.isEmpty()) {
                    StemWaveformLane(
                        title = s.musicLabel,
                        icon = Icons.Outlined.MusicNote,
                        color = StemMusic,
                        peaks = instrumentalPeaks,
                        progressFrac = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
                        gain = mixerState.instrumentalGain,
                        muted = mixerState.instrumentalMuted,
                        solo = mixerState.instrumentalSolo,
                        isPlaying = isPlaying,
                        level = stemLevels["instrumental"] ?: 0f,
                        heightDp = laneHeight.value,
                        onGainChange = { onMixerChange(mixerState.copy(instrumentalGain = it)) },
                        onToggleMute = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onMixerChange(mixerState.copy(instrumentalMuted = !mixerState.instrumentalMuted))
                        },
                        onToggleSolo = {
                            haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                            onMixerChange(mixerState.copy(instrumentalSolo = !mixerState.instrumentalSolo))
                        }
                    )
                }

                // Live mixable 4/6-stem lanes with real waveforms, VU meters, and per-stem export
                if (project.extraStems.isNotEmpty()) {
                    project.extraStems.keys.forEach { key ->
                        val color = stemColor(key)
                        val g = mixerState.stemGains[key] ?: 1.0f
                        val isMuted = key in mixerState.stemMuted
                        val isSolo = key in mixerState.stemSolo
                        StemWaveformLane(
                            title = stemArabicLabel(key),
                            icon = Icons.Outlined.Equalizer,
                            color = color,
                            peaks = extraStemPeaks[key] ?: FloatArray(0),
                            progressFrac = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f,
                            gain = g,
                            muted = isMuted,
                            solo = isSolo,
                            isPlaying = isPlaying,
                            level = stemLevels[key] ?: 0f,
                            heightDp = laneHeight.value,
                            onGainChange = { newG ->
                                onMixerChange(mixerState.copy(stemGains = mixerState.stemGains + (key to newG)))
                            },
                            onToggleMute = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val next = if (isMuted) mixerState.stemMuted - key else mixerState.stemMuted + key
                                onMixerChange(mixerState.copy(stemMuted = next))
                            },
                            onToggleSolo = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                val next = if (isSolo) mixerState.stemSolo - key else mixerState.stemSolo + key
                                onMixerChange(mixerState.copy(stemSolo = next))
                            }
                        )
                    }
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(top = 2.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        project.extraStems.keys.forEach { key ->
                            val rawExt = project.extraStemsMp3[key]?.let { File(it).extension.uppercase() }
                            SmallPillButton(
                                label = "${stemArabicLabel(key)} ${rawExt ?: "WAV"}",
                                color = stemColor(key),
                                enabled = !isBusy
                            ) { onExportExtraStem(key, rawExt != null) }
                        }
                    }
                }

                Text(
                    s.dragHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSubtle,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 2.dp)
                )
            }

            // 4. Bottom Transport + Frosted 4-Icon Dock
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    // Sliding A/B pill switch
                    if (!project.isJumpcutOnly) {
                        SlidingABSwitch(
                            isOriginal = mixerState.abCompareOriginal,
                            enabled = project.originalWavPath != null,
                            onToggle = {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                onMixerChange(mixerState.copy(abCompareOriginal = !mixerState.abCompareOriginal))
                            }
                        )
                    } else {
                        Spacer(Modifier.width(108.dp))
                    }

                    // -10s • Play/Pause • +10s
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(GlassSoft)
                                .border(1.dp, GlassStroke, CircleShape)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSeekMs((positionMs - 10_000L).coerceAtLeast(0L))
                                },
                            contentAlignment = Alignment.Center
                        ) { Icon(Icons.Outlined.Replay10, "رجوع 10 ثواني", tint = InkPrimary, modifier = Modifier.size(20.dp)) }

                        Box(
                            modifier = Modifier
                                .size(60.dp)
                                .clip(CircleShape)
                                .background(InkPrimary)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onTogglePlay()
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = if (isPlaying) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                                contentDescription = if (isPlaying) "إيقاف" else "تشغيل",
                                tint = StageBlack,
                                modifier = Modifier.size(30.dp)
                            )
                        }

                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(GlassSoft)
                                .border(1.dp, GlassStroke, CircleShape)
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    onSeekMs((positionMs + 10_000L).coerceAtMost(durationMs))
                                },
                            contentAlignment = Alignment.Center
                        ) { Icon(Icons.Outlined.Forward10, "تقديم 10 ثواني", tint = InkPrimary, modifier = Modifier.size(20.dp)) }
                    }

                    Box(
                        modifier = Modifier
                            .size(38.dp)
                            .clip(CircleShape)
                            .background(GlassSoft)
                            .border(1.dp, GlassStroke, CircleShape)
                            .clickable(enabled = canUndo) { onUndo() },
                        contentAlignment = Alignment.Center
                    ) { Icon(Icons.Outlined.Undo, "تراجع", tint = if (canUndo) InkPrimary else InkSubtle.copy(alpha = 0.4f), modifier = Modifier.size(18.dp)) }
                }

                // Frosted 5-Icon Dock (Gaps • Zoom • Lyrics • Master • Speed — Export is top-right!)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(24.dp))
                        .background(GlassSheet.copy(alpha = 0.88f))
                        .border(1.dp, GlassStroke, RoundedCornerShape(24.dp))
                        .padding(vertical = 8.dp, horizontal = 6.dp)
                ) {
                    DockToolItem(Modifier.weight(1f), Icons.Outlined.ContentCut, s.toolGaps, GapCrimson) { openSheet = "gaps" }
                    DockToolItem(Modifier.weight(1f), Icons.Outlined.ZoomIn, s.toolZoom, StemVocals) { openSheet = "zoom" }
                    DockToolItem(
                        Modifier.weight(1f),
                        Icons.Outlined.Subtitles,
                        if (s.isEn) "Lyrics" else "كلمات",
                        if (lyricCues.isNotEmpty()) StemMusic else InkPrimary.copy(alpha = 0.82f)
                    ) { openSheet = "lyrics" }
                    DockToolItem(
                        Modifier.weight(1f),
                        Icons.Outlined.Equalizer,
                        if (masteringEnabled || !eqSettings.isFlat || autoDuckEnabled) "${s.toolMaster} ✓" else s.toolMaster,
                        if (masteringEnabled || !eqSettings.isFlat || autoDuckEnabled) StemVocals else InkMuted
                    ) { openSheet = "master" }
                    DockToolItem(Modifier.weight(1f), Icons.Outlined.Speed, s.toolSpeed, StemDrums) { openSheet = "speed" }
                }
            }
        }
    }

    // =============== FROSTED MODAL BOTTOM SHEETS ===============
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    if (openSheet == "gaps") {
        ModalBottomSheet(onDismissRequest = { openSheet = null }, sheetState = sheetState, containerColor = GlassSheet) {
            GapsBottomSheet(
                project = project,
                gapConfig = gapConfig,
                gapCount = stats.gapCount,
                removedMs = stats.totalRemovedMs,
                isBusy = isBusy,
                canUndo = canUndo,
                canRedo = canRedo,
                onGapConfigChange = onGapConfigChange,
                onUndo = onUndo,
                onRedo = onRedo,
                onPreviewGaps = { openSheet = null; onPreviewSelectedGaps() },
                onPreviewAfterCuts = { openSheet = null; onPreviewAfterCuts() },
                onAnalyze = onAnalyzeGaps
            )
        }
    } else if (openSheet == "zoom") {
        ModalBottomSheet(onDismissRequest = { openSheet = null }, sheetState = sheetState, containerColor = GlassSheet) {
            DualWaveformZoomSheet(
                vocalsPeaks = vocalsPeaks,
                instrumentalPeaks = instrumentalPeaks,
                durationMs = durationMs,
                positionMs = positionMs,
                segments = segments,
                canUndo = canUndo,
                canRedo = canRedo,
                onSeekMs = onSeekMs,
                onToggleSegment = onTapSegmentIndex,
                onResizeEdge = onResizeSegmentEdge,
                onUndo = onUndo,
                onRedo = onRedo,
                onDone = { openSheet = null }
            )
        }
    } else if (openSheet == "lyrics") {
        ModalBottomSheet(onDismissRequest = { openSheet = null }, sheetState = sheetState, containerColor = GlassSheet) {
            LyricsBottomSheet(
                cues = lyricCues,
                activeCueIndex = activeCueIndex,
                statusMessage = exportMessage,
                isTranscribing = isTranscribing,
                isBusy = isBusy,
                onTranscribe = onTranscribe,
                onSeekMs = { ms -> onSeekMs(ms) },
                onExportSrt = onExportSrt,
                onDone = { openSheet = null }
            )
        }
    } else if (openSheet == "master") {
        ModalBottomSheet(onDismissRequest = { openSheet = null }, sheetState = sheetState, containerColor = GlassSheet) {
            MasterEqSheet(
                project = project,
                masteringEnabled = masteringEnabled,
                masterTarget = masterTarget,
                eqSettings = eqSettings,
                autoDuckEnabled = autoDuckEnabled,
                isTranscribing = isTranscribing,
                isBusy = isBusy,
                onMasteringToggle = onMasteringToggle,
                onTargetChange = onMasterTargetChange,
                onEqChange = onEqChange,
                onAutoDuckToggle = onAutoDuckToggle,
                onTranscribe = onTranscribe,
                onExportSrt = onExportSrt,
                onDone = { openSheet = null }
            )
        }
    } else if (openSheet == "speed") {
        ModalBottomSheet(onDismissRequest = { openSheet = null }, sheetState = sheetState, containerColor = GlassSheet) {
            SpeedPitchSheet(
                mixerState = mixerState,
                loopStartMs = loopStartMs,
                loopEndMs = loopEndMs,
                onChange = onMixerChange,
                onSetLoopA = onSetLoopA,
                onSetLoopB = onSetLoopB,
                onClearLoop = onClearLoop,
                onDone = { openSheet = null }
            )
        }
    } else if (openSheet == "export") {
        ModalBottomSheet(onDismissRequest = { openSheet = null }, sheetState = sheetState, containerColor = GlassSheet) {
            ExportBottomSheet(
                project = project,
                masteringEnabled = masteringEnabled,
                needsVideoSync = needsVideoSync,
                exportMessage = exportMessage,
                canShare = canShareLastExport,
                isBusy = isBusy,
                onMasteringToggle = onMasteringToggle,
                onApplyProfile = onApplyExportProfile,
                onExportAudio = { fmt -> onExportAudio(fmt) },
                onExportVocalsRaw = onExportVocalsRaw,
                onExportInstRaw = onExportInstrumentalRaw,
                onExportSrt = onExportSrt,
                onExportVideo = onExportVideo,
                onShare = onShareLastExport
            )
        }
    }
}

@Composable
private fun OverviewTimelineBar(
    peaks: FloatArray,
    durationMs: Long,
    positionMs: Long,
    segments: List<KeepSegment>,
    loopStartMs: Long? = null,
    loopEndMs: Long? = null,
    onSeekMs: (Long) -> Unit,
    onLongPressSegment: (Int) -> Unit
) {
    val latestDur by rememberUpdatedState(durationMs)
    val latestSegs by rememberUpdatedState(segments)
    val latestOnSeek by rememberUpdatedState(onSeekMs)
    var scrubMs by remember { mutableStateOf<Long?>(null) }
    val displayPos = scrubMs ?: positionMs
    val progress = if (durationMs > 0L) (displayPos.toFloat() / durationMs).coerceIn(0f, 1f) else 0f

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(68.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF101216))
            .border(1.dp, if (scrubMs != null) StemMusic.copy(alpha = 0.65f) else GlassStroke, RoundedCornerShape(18.dp))
            .padding(horizontal = 10.dp, vertical = 10.dp)
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { off ->
                        if (latestDur > 0L && size.width > 0) {
                            latestOnSeek(((off.x / size.width).coerceIn(0f, 1f) * latestDur).toLong())
                        }
                    },
                    onLongPress = { off ->
                        if (latestDur > 0L && size.width > 0) {
                            val ms = ((off.x / size.width).coerceIn(0f, 1f) * latestDur).toLong()
                            val idx = latestSegs.indexOfFirst { ms in it.startMs..it.endMs }
                            if (idx >= 0) onLongPressSegment(idx)
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures(
                    onDragStart = { off ->
                        if (latestDur > 0L && size.width > 0) {
                            scrubMs = ((off.x / size.width).coerceIn(0f, 1f) * latestDur).toLong()
                        }
                    },
                    onHorizontalDrag = { change, _ ->
                        change.consume()
                        if (latestDur > 0L && size.width > 0) {
                            scrubMs = ((change.position.x / size.width).coerceIn(0f, 1f) * latestDur).toLong()
                        }
                    },
                    onDragEnd = {
                        val finalMs = scrubMs
                        scrubMs = null
                        if (finalMs != null) latestOnSeek(finalMs)
                    },
                    onDragCancel = { scrubMs = null }
                )
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val mid = h / 2f
            val bars = if (peaks.isNotEmpty()) minOf(56, peaks.size) else 48
            val stride = if (peaks.isNotEmpty()) peaks.size.toFloat() / bars else 1f
            val step = w / bars

            if (loopStartMs != null && durationMs > 0L) {
                val xA = (loopStartMs.toFloat() / durationMs).coerceIn(0f, 1f) * w
                val xB = ((loopEndMs ?: durationMs).toFloat() / durationMs).coerceIn(0f, 1f) * w
                if (loopEndMs != null && xB > xA) {
                    drawRect(StemDrums.copy(alpha = 0.16f), Offset(xA, 0f), Size(xB - xA, h))
                    drawLine(StemDrums, Offset(xB, 0f), Offset(xB, h), strokeWidth = 3f)
                }
                drawLine(StemDrums, Offset(xA, 0f), Offset(xA, h), strokeWidth = 3f)
            }

            for (i in 0 until bars) {
                val frac = i.toFloat() / bars
                val msAtBar = (frac * durationMs).toLong()
                val inGap = segments.any { it.action != SegmentAction.KEEP && msAtBar in it.startMs..it.endMs }
                val rawPeak = if (peaks.isNotEmpty()) peaks[(i * stride).toInt().coerceIn(0, peaks.lastIndex)] else 0.25f
                val amp = (rawPeak * h * 0.44f).coerceAtLeast(3f)
                val x = i * step + step / 2f
                val passed = frac <= progress
                val color = when {
                    inGap && passed -> GapCrimson
                    inGap -> GapCrimson.copy(alpha = 0.36f)
                    passed -> StemMusic
                    else -> Color.White.copy(alpha = 0.22f)
                }
                drawLine(color, Offset(x, mid - amp), Offset(x, mid + amp), strokeWidth = maxOf(2f, step * 0.56f), cap = StrokeCap.Round)
            }

            // Crisp playhead marker so scrubbing position is unmistakable
            val px = progress * w
            drawLine(InkPrimary, Offset(px, 0f), Offset(px, h), strokeWidth = if (scrubMs != null) 4f else 2.5f)
            drawCircle(InkPrimary, radius = if (scrubMs != null) 6f else 4f, center = Offset(px, 4f))
        }
    }
}

@Composable
private fun StemWaveformLane(
    title: String,
    icon: ImageVector,
    color: Color,
    peaks: FloatArray,
    progressFrac: Float,
    gain: Float,
    muted: Boolean,
    solo: Boolean,
    isPlaying: Boolean,
    level: Float = 0f,
    heightDp: Float,
    onGainChange: (Float) -> Unit,
    onToggleMute: () -> Unit,
    onToggleSolo: () -> Unit
) {
    val fillFrac = (gain / 1.5f).coerceIn(0f, 1f)
    val latestOnGain by rememberUpdatedState(onGainChange)

    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(heightDp.dp)
                .alpha(if (muted) 0.45f else 1f)
                .clip(RoundedCornerShape(22.dp))
                .background(Color.White.copy(alpha = 0.05f))
                .border(1.dp, if (solo) color.copy(alpha = 0.55f) else GlassStroke, RoundedCornerShape(22.dp))
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        change.consume()
                        val frac = (change.position.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                        latestOnGain(frac * 1.5f)
                    }
                }
        ) {
            // Live volume fill + embedded stem waveform
            Canvas(modifier = Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val fillW = w * fillFrac

                drawRect(
                    brush = Brush.horizontalGradient(listOf(color.copy(alpha = 0.28f), color.copy(alpha = 0.08f))),
                    topLeft = Offset.Zero,
                    size = Size(fillW, h)
                )

                // Per-stem real waveform inside the fader lane!
                if (peaks.isNotEmpty()) {
                    val bars = minOf(52, peaks.size)
                    val stride = peaks.size.toFloat() / bars
                    val padX = 14f
                    val availW = (w - padX * 2).coerceAtLeast(1f)
                    val step = availW / bars
                    val mid = h / 2f
                    for (i in 0 until bars) {
                        val frac = i.toFloat() / bars
                        val p = peaks[(i * stride).toInt().coerceIn(0, peaks.lastIndex)]
                        val amp = (p * h * 0.34f).coerceAtLeast(2.5f)
                        val x = padX + i * step + step / 2f
                        drawLine(
                            color = color.copy(alpha = if (frac <= progressFrac) 0.56f else 0.16f),
                            start = Offset(x, mid - amp),
                            end = Offset(x, mid + amp),
                            strokeWidth = maxOf(2f, step * 0.52f),
                            cap = StrokeCap.Round
                        )
                    }
                }

                // Glowing vertical volume cursor edge
                if (fillFrac > 0.01f) {
                    drawRoundRect(
                        color = color,
                        topLeft = Offset((fillW - 3f).coerceAtLeast(0f), 10f),
                        size = Size(4f, (h - 20f).coerceAtLeast(1f)),
                        cornerRadius = CornerRadius(4f, 4f)
                    )
                }
            }

            // Overlaid crisp controls (RTL-friendly layout inside LTR drag box)
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    RoundMSButton("M", selected = muted, activeBg = GapCrimson, activeFg = InkPrimary, onClick = onToggleMute)
                    RoundMSButton("S", selected = solo, activeBg = StemDrums, activeFg = StageBlack, onClick = onToggleSolo)
                }
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        StemVuMeter(isPlaying = isPlaying, muted = muted, color = color, level = level)
                        Text(title, style = MaterialTheme.typography.titleMedium)
                    }
                    Text("${(gain * 100).toInt()}%", style = MonoReadoutBrightStyle.copy(color = InkPrimary.copy(alpha = 0.8f)))
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(color.copy(alpha = 0.22f)),
                    contentAlignment = Alignment.Center
                ) { Icon(icon, null, tint = color, modifier = Modifier.size(20.dp)) }
            }
        }
    }
}

@Composable
private fun RoundMSButton(label: String, selected: Boolean, activeBg: Color, activeFg: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(36.dp)
            .clip(CircleShape)
            .background(if (selected) activeBg else Color.Black.copy(alpha = 0.52f))
            .border(1.dp, if (selected) activeBg else Color.White.copy(alpha = 0.14f), CircleShape)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Text(label, style = MonoReadoutBrightStyle, color = if (selected) activeFg else InkPrimary)
    }
}

@Composable
private fun SlidingABSwitch(isOriginal: Boolean, enabled: Boolean, onToggle: () -> Unit) {
    val thumbOffset by animateDpAsState(targetValue = if (isOriginal) 52.dp else 0.dp, animationSpec = tween(220), label = "ab")
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Box(
            modifier = Modifier
                .width(108.dp)
                .height(38.dp)
                .alpha(if (enabled) 1f else 0.45f)
                .clip(RoundedCornerShape(999.dp))
                .background(GlassSoft)
                .border(1.dp, GlassStroke, RoundedCornerShape(999.dp))
                .clickable(enabled = enabled, onClick = onToggle)
                .padding(3.dp)
        ) {
            Box(
                modifier = Modifier
                    .offset(x = thumbOffset)
                    .width(50.dp)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(999.dp))
                    .background(InkPrimary)
            )
            Row(modifier = Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text("المفصول", style = MaterialTheme.typography.labelSmall, color = if (!isOriginal) StageBlack else InkMuted, maxLines = 1)
                }
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text("الأصلي", style = MaterialTheme.typography.labelSmall, color = if (isOriginal) StageBlack else InkMuted, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun DockToolItem(modifier: Modifier, icon: ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        Icon(icon, label, tint = tint, modifier = Modifier.size(20.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = InkPrimary.copy(alpha = 0.9f), maxLines = 1)
    }
}

@Composable
private fun GapsBottomSheet(
    project: StudioProject,
    gapConfig: GapDetectorConfig,
    gapCount: Int,
    removedMs: Long,
    isBusy: Boolean,
    canUndo: Boolean,
    canRedo: Boolean,
    onGapConfigChange: (GapDetectorConfig) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onPreviewGaps: () -> Unit,
    onPreviewAfterCuts: () -> Unit,
    onAnalyze: () -> Unit
) {
    var showAdv by rememberSaveable { mutableStateOf(false) }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("إزالة الفراغات", style = MaterialTheme.typography.headlineSmall)
            if (gapCount > 0) {
                Text("$gapCount • -${removedMs / 1000}s", style = MonoReadoutBrightStyle.copy(color = GapCrimson))
            }
        }

        MoisesPillSelector(
            items = listOf("قص", "كتم", "تسريع"),
            selectedIndex = when (gapConfig.defaultGapAction) {
                SegmentAction.CUT -> 0; SegmentAction.MUTE -> 1; else -> 2
            },
            onSelect = { idx ->
                val act = when (idx) { 0 -> SegmentAction.CUT; 1 -> SegmentAction.MUTE; else -> SegmentAction.SPEED_UP }
                onGapConfigChange(gapConfig.copy(defaultGapAction = act))
            }
        )

        if (gapConfig.defaultGapAction == SegmentAction.SPEED_UP) {
            val speeds = listOf(1.5f, 2f, 3f, 4f)
            val sel = speeds.indexOfFirst { abs(it - gapConfig.speedUpFactor) < 0.1f }.coerceAtLeast(1)
            MoisesPillSelector(
                items = speeds.map { if (it == 1.5f) "1.5x" else "${it.toInt()}x" },
                selectedIndex = sel,
                onSelect = { onGapConfigChange(gapConfig.copy(speedUpFactor = speeds[it])) }
            )
        }

        MoisesPillSelector(
            items = listOf("أغاني وموسيقى", "كلام وبودكاست"),
            selectedIndex = if (gapConfig.mode == GapDetectionMode.SONGS) 0 else 1,
            onSelect = { onGapConfigChange(gapConfig.copy(mode = if (it == 0) GapDetectionMode.SONGS else GapDetectionMode.SPEECH_VIDEO)) }
        )

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("أقل طول للفراغ", style = MaterialTheme.typography.bodyMedium)
            Text("${"%.1f".format(gapConfig.minGapMs / 1000f)}s", style = MonoReadoutBrightStyle)
        }
        Slider(
            value = gapConfig.minGapMs.toFloat(),
            onValueChange = { onGapConfigChange(gapConfig.copy(minGapMs = it.toLong())) },
            valueRange = 400f..6000f,
            colors = SliderDefaults.colors(thumbColor = InkPrimary, activeTrackColor = StemMusic, inactiveTrackColor = GlassSoft)
        )

        SheetSwitchRow("حفظ التنفس والوقفات", gapConfig.preserveBreaths) { onGapConfigChange(gapConfig.copy(preserveBreaths = it)) }
        if (!project.isJumpcutOnly) {
            SheetSwitchRow("كشف ذكي مزدوج (صوت مقابل موسيقى)", gapConfig.useDualStemRatio) { onGapConfigChange(gapConfig.copy(useDualStemRatio = it)) }
        }

        Row(Modifier.fillMaxWidth().clickable { showAdv = !showAdv }.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Icon(Icons.Outlined.Tune, null, tint = InkMuted, modifier = Modifier.size(16.dp))
            Text(if (showAdv) "إخفاء الضبط الدقيق" else "ضبط دقيق (dB / Padding)", style = MaterialTheme.typography.bodySmall)
        }
        AnimatedVisibility(showAdv) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(GlassSoft).padding(12.dp)) {
                Text("فتح ${gapConfig.openDb.toInt()} dB / إغلاق ${gapConfig.closeDb.toInt()} dB", style = MonoReadoutStyle)
                Slider(value = gapConfig.openDb, onValueChange = { onGapConfigChange(gapConfig.copy(openDb = it, closeDb = minOf(gapConfig.closeDb, it - 2f))) }, valueRange = -55f..-18f)
                Slider(value = gapConfig.closeDb, onValueChange = { onGapConfigChange(gapConfig.copy(closeDb = minOf(it, gapConfig.openDb - 2f))) }, valueRange = -65f..-22f)
                if (!project.isJumpcutOnly && gapConfig.useDualStemRatio) {
                    Text("نسبة الصوت للموسيقى: ${gapConfig.vocalOverInstMinDb.toInt()} dB", style = MonoReadoutStyle)
                    Slider(value = gapConfig.vocalOverInstMinDb, onValueChange = { onGapConfigChange(gapConfig.copy(vocalOverInstMinDb = it)) }, valueRange = -14f..4f)
                }
            }
        }

        if (canUndo || canRedo) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onUndo, enabled = canUndo) { Text("تراجع", color = if (canUndo) InkPrimary else InkSubtle) }
                TextButton(onClick = onRedo, enabled = canRedo) { Text("إعادة", color = if (canRedo) InkPrimary else InkSubtle) }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onPreviewAfterCuts, enabled = !isBusy && gapCount > 0, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, GlassStroke)) {
                Text("اسمع بعد القص", color = InkPrimary, maxLines = 1)
            }
            Button(onClick = onAnalyze, enabled = !isBusy, modifier = Modifier.weight(1f).height(48.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = InkPrimary, contentColor = StageBlack)) {
                Text("تحليل الآن", fontWeight = FontWeight.Bold)
            }
        }
        if (gapCount > 0) {
            TextButton(onClick = onPreviewGaps, modifier = Modifier.align(Alignment.CenterHorizontally)) {
                Text("اسمع الفراغات المحددة فقط", color = StemDrums)
            }
        }
    }
}

@Composable
private fun SpeedPitchSheet(
    mixerState: MixerState,
    loopStartMs: Long?,
    loopEndMs: Long?,
    onChange: (MixerState) -> Unit,
    onSetLoopA: () -> Unit,
    onSetLoopB: () -> Unit,
    onClearLoop: () -> Unit,
    onDone: () -> Unit
) {
    val currentSemis = ExportProfile.pitchRatioToSemitones(mixerState.pitch)
    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("السرعة والمقام والتكرار", style = MaterialTheme.typography.headlineSmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("السرعة (Tempo)", style = MaterialTheme.typography.bodyMedium)
            Text("${"%.2f".format(mixerState.tempo)}x", style = MonoReadoutBrightStyle.copy(color = StemMusic))
        }
        Slider(value = mixerState.tempo, onValueChange = { onChange(mixerState.copy(tempo = it)) }, valueRange = 0.5f..2.0f, colors = SliderDefaults.colors(thumbColor = InkPrimary, activeTrackColor = StemMusic))

        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("تغيير المقام (Semitones)", style = MaterialTheme.typography.bodyMedium)
            Text("${if (currentSemis > 0) "+" else ""}$currentSemis st", style = MonoReadoutBrightStyle.copy(color = StemDrums))
        }
        Slider(
            value = currentSemis.toFloat(),
            onValueChange = { st -> onChange(mixerState.copy(pitch = ExportProfile.semitonesToPitchRatio(st.toInt()))) },
            valueRange = -6f..6f,
            steps = 11,
            colors = SliderDefaults.colors(thumbColor = InkPrimary, activeTrackColor = StemDrums)
        )

        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(GlassSoft).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("تكرار جزء للتدريب (A–B Loop)", style = MaterialTheme.typography.bodySmall)
                if (loopStartMs != null) {
                    Text(
                        "${formatShortMs(loopStartMs)} → ${loopEndMs?.let(::formatShortMs) ?: "…"}",
                        style = MonoReadoutStyle.copy(color = StemDrums)
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                SmallPillButton("بداية A", Modifier.weight(1f), StemDrums, true, onSetLoopA)
                SmallPillButton("نهاية B", Modifier.weight(1f), StemDrums, loopStartMs != null, onSetLoopB)
                SmallPillButton("مسح", Modifier.weight(1f), InkMuted, loopStartMs != null, onClearLoop)
            }
        }

        Spacer(Modifier.height(4.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = { onChange(mixerState.copy(tempo = 1f, pitch = 1f)); onClearLoop() }, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, GlassStroke)) {
                Text("إعادة للطبيعي", color = InkPrimary)
            }
            Button(onClick = onDone, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = InkPrimary, contentColor = StageBlack)) {
                Text("تم", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ExportBottomSheet(
    project: StudioProject,
    masteringEnabled: Boolean,
    needsVideoSync: Boolean,
    exportMessage: String?,
    canShare: Boolean,
    isBusy: Boolean,
    onMasteringToggle: (Boolean) -> Unit,
    onApplyProfile: (ExportProfile) -> Unit,
    onExportAudio: (String) -> Unit,
    onExportVocalsRaw: () -> Unit,
    onExportInstRaw: () -> Unit,
    onExportSrt: () -> Unit,
    onExportVideo: () -> Unit,
    onShare: () -> Unit
) {
    val vocExt = project.mp3VocalsPath?.let { File(it).extension.uppercase() }
    val instExt = project.mp3InstPath?.let { File(it).extension.uppercase() }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("تصدير الملف", style = MaterialTheme.typography.headlineSmall)

        Text("بروفايلات جاهزة بضغطة واحدة", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            ExportProfile.entries.forEach { prof ->
                Surface(
                    onClick = { if (!isBusy) onApplyProfile(prof) },
                    color = StemMusic.copy(alpha = 0.14f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, StemMusic.copy(alpha = 0.35f))
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 9.dp)) {
                        Text(prof.label, style = MaterialTheme.typography.labelMedium, color = InkPrimary, fontWeight = FontWeight.Bold)
                        Text(prof.hint, style = MonoReadoutStyle.copy(color = StemMusic))
                    }
                }
            }
        }

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(18.dp))
                .background(GlassSoft)
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text("ماستر حقيقي (ITU-R LUFS)", style = MaterialTheme.typography.titleMedium)
                Text("توازن مستوى الصوت + Limiter + Fade In/Out", style = MaterialTheme.typography.bodySmall)
            }
            Switch(
                checked = masteringEnabled,
                onCheckedChange = onMasteringToggle,
                colors = SwitchDefaults.colors(checkedThumbColor = InkPrimary, checkedTrackColor = StemVocals)
            )
        }

        Text("المكس الكامل — اختر الجودة", style = MaterialTheme.typography.bodySmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ExportFormatTile(Modifier.weight(1f), "WAV 16", "قياسي", !isBusy, primary = false) { onExportAudio("mix_wav_16") }
            ExportFormatTile(Modifier.weight(1f), "WAV 24", "استوديو", !isBusy, primary = true) { onExportAudio("mix_wav_24") }
            ExportFormatTile(Modifier.weight(1f), "WAV 32f", "ماسترينج", !isBusy, primary = false) { onExportAudio("mix_wav_32f") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ExportFormatTile(Modifier.weight(1f), "M4A 320", "AAC نقي", !isBusy, primary = false) { onExportAudio("mix_m4a_320") }
            ExportFormatTile(Modifier.weight(1f), "M4A 192", "متوازن", !isBusy, primary = false) { onExportAudio("mix_m4a_192") }
            ExportFormatTile(Modifier.weight(1f), "M4A 128", "خفيف", !isBusy, primary = false) { onExportAudio("mix_m4a_128") }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            ExportFormatTile(Modifier.weight(1f), "OPUS 192", "عالي", !isBusy, primary = false) { onExportAudio("mix_ogg_192") }
            ExportFormatTile(Modifier.weight(1f), "OPUS 128", "متوازن", !isBusy, primary = false) { onExportAudio("mix_ogg_128") }
            ExportFormatTile(Modifier.weight(1f), "OPUS 96", "واتساب", !isBusy, primary = false) { onExportAudio("mix_ogg_96") }
        }

        if (!project.transcriptSrt.isNullOrBlank()) {
            SmallPillButton("حفظ ملف الكلمات SRT", Modifier.fillMaxWidth(), StemVocals, !isBusy, onExportSrt)
        }

        if (!project.isJumpcutOnly) {
            Text("المسارات المنفصلة (فوري + WAV)", style = MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                SmallPillButton("صوت WAV", Modifier.weight(1f), InkPrimary, !isBusy) { onExportAudio("vocals_wav") }
                SmallPillButton("موسيقى WAV", Modifier.weight(1f), InkPrimary, !isBusy) { onExportAudio("inst_wav") }
            }
            if (vocExt != null || instExt != null) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    SmallPillButton("صوت ${vocExt ?: "MP3"}", Modifier.weight(1f), StemVocals, !isBusy && vocExt != null) { onExportVocalsRaw() }
                    SmallPillButton("موسيقى ${instExt ?: "MP3"}", Modifier.weight(1f), StemMusic, !isBusy && instExt != null) { onExportInstRaw() }
                }
            }
        }

        if (project.hasVideoTrack) {
            OutlinedButton(
                onClick = onExportVideo,
                enabled = !isBusy,
                modifier = Modifier.fillMaxWidth().height(48.dp),
                shape = RoundedCornerShape(16.dp),
                border = BorderStroke(1.dp, if (needsVideoSync) StemMusic else GlassStroke)
            ) {
                Icon(Icons.Outlined.VideoFile, null, tint = StemMusic, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (needsVideoSync) "تصدير الفيديو MP4 (مع القص)" else "تصدير الفيديو MP4", color = InkPrimary)
            }
        } else if (project.wasTrimmedVideo) {
            Text("تم قص الفيديو قبل الفصل، لذلك التصدير متاح كملف صوتي فقط.", style = MaterialTheme.typography.bodySmall)
        }

        if (!exportMessage.isNullOrBlank()) {
            Text(exportMessage, style = MaterialTheme.typography.bodySmall, color = StemVocals)
        }
        if (canShare) {
            Button(
                onClick = onShare,
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(containerColor = StemMusic, contentColor = StageBlack)
            ) {
                Icon(Icons.Outlined.Share, null, modifier = Modifier.size(17.dp))
                Spacer(Modifier.width(6.dp))
                Text("مشاركة آخر ملف", fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun ExportFormatTile(
    modifier: Modifier,
    title: String,
    subtitle: String,
    enabled: Boolean,
    primary: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        color = if (primary) InkPrimary else GlassSoft,
        shape = RoundedCornerShape(16.dp),
        border = if (primary) null else BorderStroke(1.dp, GlassStroke)
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 11.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, style = MonoReadoutBrightStyle, color = if (primary) StageBlack else InkPrimary, fontWeight = FontWeight.Bold)
            Text(subtitle, style = MaterialTheme.typography.bodySmall, color = if (primary) StageBlack.copy(alpha = 0.65f) else InkMuted, maxLines = 1)
        }
    }
}

@Composable
private fun SmallPillButton(
    label: String,
    modifier: Modifier = Modifier,
    color: Color,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(40.dp),
        color = GlassSoft,
        shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, GlassStroke)
    ) {
        Box(contentAlignment = Alignment.Center, modifier = Modifier.padding(horizontal = 12.dp)) {
            Text(label, style = MaterialTheme.typography.labelMedium, color = if (enabled) color else InkSubtle, maxLines = 1)
        }
    }
}

@Composable
private fun MoisesPillSelector(items: List<String>, selectedIndex: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(42.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(GlassSoft)
            .padding(4.dp)
    ) {
        items.forEachIndexed { idx, label ->
            val sel = idx == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (sel) InkPrimary else Color.Transparent)
                    .clickable { onSelect(idx) },
                contentAlignment = Alignment.Center
            ) {
                Text(label, style = MaterialTheme.typography.labelMedium, color = if (sel) StageBlack else InkMuted, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
            }
        }
    }
}

@Composable
private fun SheetSwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(checkedThumbColor = InkPrimary, checkedTrackColor = StemVocals)
        )
    }
}

private data class ActiveEdgeDrag(
    val index: Int,
    val moveStart: Boolean,
    val ms: Long
)

@Composable
private fun DualWaveformZoomSheet(
    vocalsPeaks: FloatArray,
    instrumentalPeaks: FloatArray,
    durationMs: Long,
    positionMs: Long,
    segments: List<KeepSegment>,
    canUndo: Boolean,
    canRedo: Boolean,
    onSeekMs: (Long) -> Unit,
    onToggleSegment: (Int) -> Unit,
    onResizeEdge: (index: Int, moveStart: Boolean, newMs: Long, recordUndo: Boolean) -> Unit,
    onUndo: () -> Unit,
    onRedo: () -> Unit,
    onDone: () -> Unit
) {
    var zoom by rememberSaveable { mutableStateOf(2f) }
    val zoomLevels = listOf(1f, 2f, 4f, 8f)
    val latestOnResize by rememberUpdatedState(onResizeEdge)
    val latestSegs by rememberUpdatedState(segments)
    val safeDur = durationMs.coerceAtLeast(1L)
    val scrollState = rememberScrollState()
    val scope = rememberCoroutineScope()
    var activeDrag by remember { mutableStateOf<ActiveEdgeDrag?>(null) }

    // Pre-downsample bar arrays once per zoom change so dragging runs at silky 60fps!
    val targetBars = remember(zoom) { (96 * zoom.toInt().coerceIn(1, 4)).coerceAtMost(240) }
    val vocBars = remember(vocalsPeaks, targetBars) { downsamplePeaks(vocalsPeaks, targetBars) }
    val instBars = remember(instrumentalPeaks, targetBars) { downsamplePeaks(instrumentalPeaks, targetBars) }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text("محرر الموجة المزدوجة", style = MaterialTheme.typography.headlineSmall)
            val dragInfo = activeDrag
            if (dragInfo != null) {
                Text(formatShortMs(dragInfo.ms), style = MonoReadoutBrightStyle.copy(color = GapCrimson))
            } else {
                Text("${zoom.toInt()}x", style = MonoReadoutBrightStyle.copy(color = StemVocals))
            }
        }

        MoisesPillSelector(
            items = zoomLevels.map { "${it.toInt()}x" },
            selectedIndex = zoomLevels.indexOfFirst { abs(it - zoom) < 0.1f }.coerceAtLeast(1),
            onSelect = { zoom = zoomLevels[it] }
        )

        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(186.dp)
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White.copy(alpha = 0.04f))
                    .border(1.dp, GlassStroke, RoundedCornerShape(20.dp))
            ) {
                val baseW = maxWidth
                val canvasW = baseW * zoom
                val density = androidx.compose.ui.platform.LocalDensity.current
                val canvasWidthPx = with(density) { canvasW.toPx() }.coerceAtLeast(1f)
                val viewportPx = with(density) { baseW.toPx() }

                Box(
                    modifier = Modifier
                        .horizontalScroll(scrollState, enabled = activeDrag == null)
                        .width(canvasW)
                        .fillMaxHeight()
                ) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(safeDur) {
                                detectTapGestures { offset ->
                                    val frac = (offset.x / size.width.toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f)
                                    onSeekMs((frac * safeDur).toLong())
                                }
                            }
                    ) {
                        val w = size.width
                        val h = size.height
                        val topMid = h * 0.28f
                        val botMid = h * 0.72f
                        val curDrag = activeDrag

                        segments.forEachIndexed { idx, seg ->
                            if (seg.action == SegmentAction.KEEP) return@forEachIndexed
                            val sMs = if (curDrag != null && curDrag.index == idx && curDrag.moveStart) curDrag.ms else seg.startMs
                            val eMs = if (curDrag != null && curDrag.index == idx && !curDrag.moveStart) curDrag.ms else seg.endMs
                            val x0 = (sMs.toFloat() / safeDur) * w
                            val x1 = (eMs.toFloat() / safeDur) * w
                            drawRect(
                                color = GapCrimson.copy(alpha = if (curDrag?.index == idx) 0.30f else 0.20f),
                                topLeft = Offset(minOf(x0, x1), 0f),
                                size = Size(abs(x1 - x0).coerceAtLeast(2f), h)
                            )
                        }

                        if (vocBars.isNotEmpty()) {
                            val step = w / vocBars.size
                            val sw = maxOf(1.5f, step * 0.50f)
                            for (i in vocBars.indices) {
                                val amp = (vocBars[i] * h * 0.20f).coerceAtLeast(2f)
                                val x = i * step + step * 0.5f
                                drawLine(StemVocals.copy(alpha = 0.85f), Offset(x, topMid - amp), Offset(x, topMid + amp), strokeWidth = sw)
                            }
                        }

                        if (instBars.isNotEmpty()) {
                            val step = w / instBars.size
                            val sw = maxOf(1.5f, step * 0.50f)
                            for (i in instBars.indices) {
                                val amp = (instBars[i] * h * 0.20f).coerceAtLeast(2f)
                                val x = i * step + step * 0.5f
                                drawLine(StemMusic.copy(alpha = 0.78f), Offset(x, botMid - amp), Offset(x, botMid + amp), strokeWidth = sw)
                            }
                        }

                        drawLine(GlassStroke, Offset(0f, h * 0.5f), Offset(w, h * 0.5f), strokeWidth = 1f)
                        val px = (positionMs.toFloat() / safeDur).coerceIn(0f, 1f) * w
                        drawLine(InkPrimary, Offset(px, 0f), Offset(px, h), strokeWidth = 3f)
                    }

                    // Comfortable 32dp handles using stable pointerInput keys (zero drag restarts!)
                    segments.forEachIndexed { idx, seg ->
                        if (seg.action == SegmentAction.KEEP) return@forEachIndexed
                        val curDrag = activeDrag
                        val dispStart = if (curDrag != null && curDrag.index == idx && curDrag.moveStart) curDrag.ms else seg.startMs
                        val dispEnd = if (curDrag != null && curDrag.index == idx && !curDrag.moveStart) curDrag.ms else seg.endMs
                        val xStartDp = canvasW * (dispStart.toFloat() / safeDur)
                        val xEndDp = canvasW * (dispEnd.toFloat() / safeDur)

                        Box(
                            modifier = Modifier
                                .offset(x = xStartDp - 16.dp)
                                .width(32.dp)
                                .fillMaxHeight()
                                .pointerInput(idx, safeDur, canvasWidthPx) {
                                    var dragMs = 0f
                                    detectHorizontalDragGestures(
                                        onDragStart = {
                                            val cur = latestSegs.getOrNull(idx) ?: return@detectHorizontalDragGestures
                                            dragMs = cur.startMs.toFloat()
                                            activeDrag = ActiveEdgeDrag(idx, true, cur.startMs)
                                        },
                                        onHorizontalDrag = { change, dragAmount ->
                                            change.consume()
                                            val cur = latestSegs.getOrNull(idx) ?: return@detectHorizontalDragGestures
                                            val maxAllowed = (cur.endMs - 180L).coerceAtLeast(0L).toFloat()
                                            dragMs = (dragMs + (dragAmount / canvasWidthPx) * safeDur).coerceIn(0f, maxAllowed)
                                            activeDrag = ActiveEdgeDrag(idx, true, dragMs.toLong())
                                        },
                                        onDragEnd = {
                                            val finalMs = dragMs.toLong()
                                            activeDrag = null
                                            latestOnResize(idx, true, finalMs, true)
                                        },
                                        onDragCancel = { activeDrag = null }
                                    )
                                }
                                .clickable { onToggleSegment(idx) },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(Modifier.width(if (curDrag?.index == idx && curDrag.moveStart) 5.dp else 3.5.dp).fillMaxHeight(0.86f).clip(RoundedCornerShape(4.dp)).background(GapCrimson))
                        }

                        Box(
                            modifier = Modifier
                                .offset(x = xEndDp - 16.dp)
                                .width(32.dp)
                                .fillMaxHeight()
                                .pointerInput(idx + 10000, safeDur, canvasWidthPx) {
                                    var dragMs = 0f
                                    detectHorizontalDragGestures(
                                        onDragStart = {
                                            val cur = latestSegs.getOrNull(idx) ?: return@detectHorizontalDragGestures
                                            dragMs = cur.endMs.toFloat()
                                            activeDrag = ActiveEdgeDrag(idx, false, cur.endMs)
                                        },
                                        onHorizontalDrag = { change, dragAmount ->
                                            change.consume()
                                            val cur = latestSegs.getOrNull(idx) ?: return@detectHorizontalDragGestures
                                            val minAllowed = (cur.startMs + 180L).coerceAtMost(safeDur).toFloat()
                                            dragMs = (dragMs + (dragAmount / canvasWidthPx) * safeDur).coerceIn(minAllowed, safeDur.toFloat())
                                            activeDrag = ActiveEdgeDrag(idx, false, dragMs.toLong())
                                        },
                                        onDragEnd = {
                                            val finalMs = dragMs.toLong()
                                            activeDrag = null
                                            latestOnResize(idx, false, finalMs, true)
                                        },
                                        onDragCancel = { activeDrag = null }
                                    )
                                }
                                .clickable { onToggleSegment(idx) },
                            contentAlignment = Alignment.Center
                        ) {
                            Box(Modifier.width(if (curDrag?.index == idx && !curDrag.moveStart) 5.dp else 3.5.dp).fillMaxHeight(0.86f).clip(RoundedCornerShape(4.dp)).background(GapCrimson))
                        }
                    }
                }

                // Quick jump-to-playhead pill
                Surface(
                    onClick = {
                        val targetPx = ((positionMs.toFloat() / safeDur) * canvasWidthPx - viewportPx * 0.4f).toInt().coerceAtLeast(0)
                        scope.launch { scrollState.animateScrollTo(targetPx) }
                    },
                    color = StageBlack.copy(alpha = 0.72f),
                    shape = RoundedCornerShape(999.dp),
                    modifier = Modifier.align(Alignment.TopEnd).padding(8.dp)
                ) {
                    Icon(Icons.Outlined.MyLocation, "المؤشر", tint = InkPrimary, modifier = Modifier.padding(6.dp).size(16.dp))
                }
            }
        }

        Text("اسحب الحواف الحمراء لتعديل حدود الفراغ بسلاسة • اضغط على الموجة للقفز", style = MaterialTheme.typography.bodySmall, color = InkSubtle)

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            TextButton(onClick = onUndo, enabled = canUndo) { Text("تراجع", color = if (canUndo) InkPrimary else InkSubtle) }
            TextButton(onClick = onRedo, enabled = canRedo) { Text("إعادة", color = if (canRedo) InkPrimary else InkSubtle) }
            Spacer(Modifier.weight(1f))
            Button(onClick = onDone, shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = InkPrimary, contentColor = StageBlack)) {
                Text("تم", fontWeight = FontWeight.Bold)
            }
        }
    }
}

private data class LyricCue(val startMs: Long, val endMs: Long, val text: String)

private fun parseSrtCues(srt: String?): List<LyricCue> {
    if (srt.isNullOrBlank()) return emptyList()
    val tsRe = Regex("""(\d{2}):(\d{2}):(\d{2})[,.](\d{3})\s*-->\s*(\d{2}):(\d{2}):(\d{2})[,.](\d{3})""")
    fun toMs(g: List<String>, off: Int): Long =
        g[off].toLong() * 3_600_000L + g[off + 1].toLong() * 60_000L + g[off + 2].toLong() * 1_000L + g[off + 3].toLong()
    val blocks = srt.replace("\r\n", "\n").trim().split(Regex("""\n{2,}"""))
    val out = mutableListOf<LyricCue>()
    for (block in blocks) {
        val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val tsIdx = lines.indexOfFirst { tsRe.containsMatchIn(it) }
        if (tsIdx < 0) continue
        val m = tsRe.find(lines[tsIdx]) ?: continue
        val start = toMs(m.groupValues, 1)
        val end = toMs(m.groupValues, 5)
        val text = lines.drop(tsIdx + 1).joinToString(" ").trim()
        if (text.isNotEmpty()) out.add(LyricCue(start, maxOf(start + 200L, end), text))
    }
    return out
}

private fun downsamplePeaks(src: FloatArray, target: Int): FloatArray {
    if (src.isEmpty() || target <= 0) return FloatArray(0)
    if (src.size <= target) return src
    return FloatArray(target) { i ->
        val start = ((i.toLong() * src.size) / target).toInt()
        val end = (((i + 1L) * src.size) / target).toInt().coerceIn(start + 1, src.size)
        var peak = 0f
        for (j in start until end) {
            if (src[j] > peak) peak = src[j]
        }
        peak
    }
}

@Composable
private fun LyricsBottomSheet(
    cues: List<LyricCue>,
    activeCueIndex: Int,
    statusMessage: String?,
    isTranscribing: Boolean,
    isBusy: Boolean,
    onTranscribe: (String) -> Unit,
    onSeekMs: (Long) -> Unit,
    onExportSrt: () -> Unit,
    onDone: () -> Unit
) {
    val clipboard = LocalClipboardManager.current
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.Subtitles, null, tint = StemMusic, modifier = Modifier.size(22.dp))
                Text("كلمات الأغنية", style = MaterialTheme.typography.headlineSmall)
            }
            if (cues.isNotEmpty()) {
                Text("${cues.size} سطر", style = MonoReadoutStyle.copy(color = StemVocals))
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = { onTranscribe("ar") },
                enabled = !isTranscribing && !isBusy,
                modifier = Modifier.weight(1f).height(46.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = StemMusic, contentColor = StageBlack)
            ) {
                if (isTranscribing) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = StageBlack)
                    Spacer(Modifier.width(6.dp))
                }
                Text(if (isTranscribing) "جاري…" else "تفريغ عربي", fontWeight = FontWeight.Bold, maxLines = 1)
            }
            OutlinedButton(
                onClick = { onTranscribe("auto") },
                enabled = !isTranscribing && !isBusy,
                modifier = Modifier.weight(1f).height(46.dp),
                shape = RoundedCornerShape(14.dp),
                border = BorderStroke(1.dp, GlassStroke)
            ) {
                Text("تلقائي", color = InkPrimary, maxLines = 1)
            }
        }

        if (!statusMessage.isNullOrBlank()) {
            Text(
                statusMessage,
                style = MaterialTheme.typography.bodySmall,
                color = if (statusMessage.contains("فشل") || statusMessage.contains("خطأ")) GapCrimson else StemVocals
            )
        }

        if (cues.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(GlassSoft),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (isTranscribing) "Whisper بيفرّغ الكلمات على سيرفر Kaggle…" else "لسه مفيش كلمات — اضغط «تفريغ عربي» أو «تلقائي»",
                    style = MaterialTheme.typography.bodyMedium,
                    color = InkMuted
                )
            }
        } else {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(260.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(Color.White.copy(alpha = 0.04f))
                    .border(1.dp, GlassStroke, RoundedCornerShape(18.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                cues.forEachIndexed { idx, cue ->
                    val isActive = idx == activeCueIndex
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (isActive) StemMusic.copy(alpha = 0.18f) else Color.Transparent)
                            .clickable { onSeekMs(cue.startMs) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(formatShortMs(cue.startMs), style = MonoReadoutStyle.copy(color = if (isActive) StemMusic else InkSubtle))
                        Text(
                            cue.text,
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (isActive) InkPrimary else InkMuted,
                            fontWeight = if (isActive) FontWeight.Bold else FontWeight.Normal,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { clipboard.setText(AnnotatedString(cues.joinToString("\n") { it.text })) },
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, GlassStroke)
                ) {
                    Icon(Icons.Outlined.ContentCopy, null, tint = InkPrimary, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("نسخ النص", color = InkPrimary, maxLines = 1)
                }
                Button(
                    onClick = onExportSrt,
                    enabled = !isBusy,
                    modifier = Modifier.weight(1f).height(44.dp),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = StemVocals, contentColor = StageBlack)
                ) {
                    Text("حفظ SRT", fontWeight = FontWeight.Bold, maxLines = 1)
                }
            }
        }

        Button(
            onClick = onDone,
            modifier = Modifier.fillMaxWidth().height(46.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = InkPrimary, contentColor = StageBlack)
        ) { Text("تم", fontWeight = FontWeight.Bold) }
    }
}

@Composable
private fun MasterEqSheet(
    project: StudioProject,
    masteringEnabled: Boolean,
    masterTarget: MasterTarget,
    eqSettings: EqSettings,
    autoDuckEnabled: Boolean,
    isTranscribing: Boolean,
    isBusy: Boolean,
    onMasteringToggle: (Boolean) -> Unit,
    onTargetChange: (MasterTarget) -> Unit,
    onEqChange: (EqSettings) -> Unit,
    onAutoDuckToggle: (Boolean) -> Unit,
    onTranscribe: (String) -> Unit,
    onExportSrt: () -> Unit,
    onDone: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("الماستر والـ EQ والكلمات", style = MaterialTheme.typography.headlineSmall)

        SheetSwitchRow("ماستر حقيقي (ITU-R LUFS)", masteringEnabled, onMasteringToggle)
        if (masteringEnabled) {
            MoisesPillSelector(
                items = MasterTarget.entries.map { it.label },
                selectedIndex = MasterTarget.entries.indexOf(masterTarget).coerceAtLeast(0),
                onSelect = { onTargetChange(MasterTarget.entries[it]) }
            )
        }

        if (!project.isJumpcutOnly) {
            SheetSwitchRow("خفض الموسيقى تلقائياً عند الكلام (Auto-Duck)", autoDuckEnabled, onAutoDuckToggle)
        }

        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(GlassSoft).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Bass (120 Hz)", style = MaterialTheme.typography.bodySmall)
                Text("${"%+.1f".format(eqSettings.bassDb)} dB", style = MonoReadoutStyle)
            }
            Slider(value = eqSettings.bassDb, onValueChange = { onEqChange(eqSettings.copy(bassDb = it)) }, valueRange = -8f..8f, colors = SliderDefaults.colors(thumbColor = InkPrimary, activeTrackColor = StemBass))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Mid (1 kHz)", style = MaterialTheme.typography.bodySmall)
                Text("${"%+.1f".format(eqSettings.midDb)} dB", style = MonoReadoutStyle)
            }
            Slider(value = eqSettings.midDb, onValueChange = { onEqChange(eqSettings.copy(midDb = it)) }, valueRange = -8f..8f, colors = SliderDefaults.colors(thumbColor = InkPrimary, activeTrackColor = StemDrums))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Air (8 kHz)", style = MaterialTheme.typography.bodySmall)
                Text("${"%+.1f".format(eqSettings.airDb)} dB", style = MonoReadoutStyle)
            }
            Slider(value = eqSettings.airDb, onValueChange = { onEqChange(eqSettings.copy(airDb = it)) }, valueRange = -8f..8f, colors = SliderDefaults.colors(thumbColor = InkPrimary, activeTrackColor = StemVocals))
            if (!eqSettings.isFlat) {
                TextButton(onClick = { onEqChange(EqSettings()) }, modifier = Modifier.align(Alignment.End)) {
                    Text("تصفير الـ EQ", color = InkMuted)
                }
            }
        }

        Column(
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(GlassSoft).padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(Icons.Outlined.Subtitles, null, tint = StemMusic, modifier = Modifier.size(18.dp))
                Text("تفريغ الكلمات والترجمة (Whisper SRT)", style = MaterialTheme.typography.titleMedium)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                OutlinedButton(
                    onClick = { onTranscribe("ar") },
                    enabled = !isTranscribing && !isBusy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, StemMusic.copy(alpha = 0.55f))
                ) {
                    Text(if (isTranscribing) "جاري…" else "عربي SRT", color = StemMusic, maxLines = 1)
                }
                OutlinedButton(
                    onClick = { onTranscribe("auto") },
                    enabled = !isTranscribing && !isBusy,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, GlassStroke)
                ) {
                    Text("تلقائي", color = InkPrimary, maxLines = 1)
                }
            }
            if (!project.transcriptSrt.isNullOrBlank()) {
                Text(
                    project.transcriptSrt.lines().filter { it.isNotBlank() && !it.contains("-->") && it.toIntOrNull() == null }.take(4).joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall,
                    color = InkMuted,
                    maxLines = 3
                )
                Button(
                    onClick = onExportSrt,
                    enabled = !isBusy,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = StemVocals, contentColor = StageBlack)
                ) {
                    Text("حفظ ملف SRT في Downloads", fontWeight = FontWeight.Bold)
                }
            }
        }

        Button(
            onClick = onDone,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            shape = RoundedCornerShape(16.dp),
            colors = ButtonDefaults.buttonColors(containerColor = InkPrimary, contentColor = StageBlack)
        ) { Text("تم", fontWeight = FontWeight.Bold) }
    }
}

private fun stemColor(key: String): Color = when (key.lowercase()) {
    "drums" -> StemDrums
    "bass" -> StemBass
    "guitar" -> Color(0xFFFB923C)
    "piano" -> Color(0xFF60A5FA)
    else -> StemMusic
}

private fun stemArabicLabel(key: String): String = when (key.lowercase()) {
    "drums" -> "طبول (Drums)"
    "bass" -> "باص (Bass)"
    "guitar" -> "جيتار (Guitar)"
    "piano" -> "بيانو (Piano)"
    "other" -> "أخرى (Other)"
    else -> key
}

private fun formatShortMs(ms: Long): String {
    val totalSec = (ms.coerceAtLeast(0L)) / 1000L
    return "%02d:%02d".format(totalSec / 60L, totalSec % 60L)
}
