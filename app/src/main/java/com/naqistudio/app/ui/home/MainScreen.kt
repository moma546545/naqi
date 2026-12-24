package com.naqistudio.app.ui.home

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Equalizer
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.QueueMusic
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SystemUpdate
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.naqistudio.app.BuildConfig
import com.naqistudio.app.core.audio.AudioGainUtils
import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.cloud.CloudConfig
import com.naqistudio.app.ml.cloud.CloudKeepMode
import com.naqistudio.app.ml.cloud.CloudOutputFormat
import com.naqistudio.app.ml.cloud.CloudPreset
import com.naqistudio.app.ml.cloud.CloudQuality
import com.naqistudio.app.ml.offline.OfflineModelCatalog
import com.naqistudio.app.ml.offline.OfflineQualityMode
import com.naqistudio.app.ui.NaqiViewModel
import com.naqistudio.app.ui.settings.SettingsScreen
import com.naqistudio.app.ui.studio.StudioScreen
import com.naqistudio.app.ui.theme.GapCrimson
import com.naqistudio.app.ui.theme.GlassSheet
import com.naqistudio.app.ui.theme.GlassSoft
import com.naqistudio.app.ui.theme.GlassStroke
import com.naqistudio.app.ui.theme.GlowMint
import com.naqistudio.app.ui.theme.GlowOcean
import com.naqistudio.app.ui.theme.GlowTeal
import com.naqistudio.app.ui.theme.InkMuted
import com.naqistudio.app.ui.theme.InkPrimary
import com.naqistudio.app.ui.theme.InkSubtle
import com.naqistudio.app.ui.theme.LedIndicator
import com.naqistudio.app.ui.theme.LocalAppStrings
import com.naqistudio.app.ui.theme.LocalNaqiAccent
import com.naqistudio.app.ui.theme.LocalNaqiAmoled
import com.naqistudio.app.ui.theme.LocalNaqiCompact
import com.naqistudio.app.ui.theme.LocalNaqiGlow
import com.naqistudio.app.ui.theme.LocalNaqiHaptics
import com.naqistudio.app.ui.theme.LocalNaqiStageBg
import com.naqistudio.app.ui.theme.MonoReadoutBrightStyle
import com.naqistudio.app.ui.theme.MonoReadoutStyle
import com.naqistudio.app.ui.theme.PatchWaveformGlyph
import com.naqistudio.app.ui.theme.StageBlack
import com.naqistudio.app.ui.theme.StemBass
import com.naqistudio.app.ui.theme.StemDrums
import com.naqistudio.app.ui.theme.StemMusic
import com.naqistudio.app.ui.theme.StemVocals

enum class BatchStatus { PENDING, RUNNING, DONE, FAILED }

data class BatchQueueItem(
    val uriString: String,
    val displayName: String,
    val status: BatchStatus = BatchStatus.PENDING,
    val error: String? = null
)

data class SeparationUiState(
    val isRunning: Boolean = false,
    val statusText: String = "",
    val progress: Float = 0f,
    val phaseIndex: Int = 0,
    val etaSeconds: Int? = null,
    val startedAtMs: Long = 0L
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MainScreen(
    vm: NaqiViewModel,
    onPickAudio: () -> Unit,
    onPickVideo: () -> Unit,
    onPickBatch: () -> Unit,
    onStartSeparation: () -> Unit,
    onStartBatch: () -> Unit,
    onScanServerQr: () -> Unit,
    onShareLastExport: () -> Unit
) {
    val s = LocalAppStrings.current
    var showImportSheet by rememberSaveable { mutableStateOf(false) }
    var showSettingsSheet by rememberSaveable { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val serverReady = vm.cloudConfig.isConfigured && vm.cloudConfig.apiToken.isNotBlank()

    // Automatically surface the sleek Import sheet whenever a file is picked externally (Share Intent)
    LaunchedEffect(vm.importedMedia?.uriString, vm.batchItems.size) {
        if ((vm.importedMedia != null || vm.batchItems.isNotEmpty()) && !vm.separationState.isRunning && vm.selectedTab != 2) {
            showImportSheet = true
        }
    }

    LaunchedEffect(vm.separationState.isRunning) {
        if (vm.separationState.isRunning) showImportSheet = false
    }

    LaunchedEffect(vm.snackbarMessage) {
        val msg = vm.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        vm.clearSnackbar()
    }

    Scaffold(
        containerColor = StageBlack,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = GlassSheet,
                    contentColor = InkPrimary,
                    shape = RoundedCornerShape(16.dp)
                )
            }
        }
    ) { _ ->
        when {
            // Animated full-screen GPU Separation Progress experience
            vm.separationState.isRunning -> {
                SeparatingProgressScreen(
                    state = vm.separationState,
                    title = vm.importedMedia?.displayName ?: vm.batchItems.firstOrNull()?.displayName ?: if (s.isEn) "Audio file" else "ملف صوتي",
                    onCancel = { if (vm.batchItems.isNotEmpty()) vm.cancelBatch() else vm.cancelActiveCloudJob() }
                )
            }
            // Full-screen Moises-style Mixer when Studio tab is active
            vm.selectedTab == 2 -> {
                StudioScreen(
                    project = vm.activeProject,
                    vocalsPeaks = vm.vocalsPeaks,
                    instrumentalPeaks = vm.instrumentalPeaks,
                    extraStemPeaks = vm.extraStemPeaks,
                    stemLevels = vm.stemLevels,
                    sampleRateHz = vm.sampleRateHz,
                    durationMs = vm.durationMs,
                    positionMs = vm.positionMs,
                    isPlaying = vm.isPlaying,
                    skipGapsLive = vm.skipGapsLive,
                    mixerState = vm.mixerState,
                    segments = vm.segments,
                    gapConfig = vm.gapConfig,
                    masteringEnabled = vm.masteringEnabled,
                    masterTarget = vm.masterTarget,
                    eqSettings = vm.eqSettings,
                    autoDuckEnabled = vm.autoDuckEnabled,
                    isTranscribing = vm.isTranscribing,
                    isPreparingOriginal = vm.isPreparingOriginal,
                    originalPrepError = vm.originalPrepError,
                    loopStartMs = vm.loopStartMs,
                    loopEndMs = vm.loopEndMs,
                    canUndo = vm.canUndo,
                    canRedo = vm.canRedo,
                    exportMessage = vm.exportMessage,
                    canShareLastExport = vm.lastExport != null,
                    isBusy = vm.isStudioBusy,
                    onBack = { vm.refreshProjectsAndStorage(); vm.selectTab(1) },
                    onGoToNew = { showImportSheet = true },
                    onTogglePlay = vm::togglePlayback,
                    onToggleSkipGapsLive = vm::toggleSkipGapsLive,
                    onSeekMs = vm::seekToMs,
                    onMixerChange = vm::updateMixer,
                    onGapConfigChange = vm::updateGapConfig,
                    onMasteringToggle = vm::toggleMastering,
                    onMasterTargetChange = vm::updateMasterTarget,
                    onEqChange = vm::updateEqSettings,
                    onAutoDuckToggle = vm::toggleAutoDuck,
                    onResizeSegmentEdge = vm::resizeSegmentEdge,
                    onTranscribe = vm::transcribeActiveProject,
                    onExportSrt = vm::exportTranscriptSrt,
                    onSetLoopA = vm::setLoopA,
                    onSetLoopB = vm::setLoopB,
                    onClearLoop = vm::clearLoop,
                    onApplyExportProfile = vm::applyExportProfile,
                    onAnalyzeGaps = vm::analyzeGaps,
                    onTapSegmentIndex = vm::toggleSegment,
                    onUndo = vm::undoGapEdit,
                    onRedo = vm::redoGapEdit,
                    onPreviewSelectedGaps = vm::previewSelectedGaps,
                    onPreviewAfterCuts = vm::previewAfterCuts,
                    onExportAudio = vm::exportAudio,
                    onExportVocalsRaw = { vm.exportRawStemMp3(vm.activeProject?.mp3VocalsPath, "vocals") },
                    onExportInstrumentalRaw = { vm.exportRawStemMp3(vm.activeProject?.mp3InstPath, "instrumental") },
                    onExportExtraStem = vm::exportExtraStem,
                    onExportVideo = vm::exportVideo,
                    onShareLastExport = onShareLastExport
                )
            }
            // Full-screen Settings screen (Language, Appearance, Cloud QR, Defaults, Storage, Updates)
            vm.selectedTab == 3 -> {
                SettingsScreen(
                    vm = vm,
                    onBack = { vm.refreshProjectsAndStorage(); vm.selectTab(0) },
                    onScanQr = onScanServerQr
                )
            }
            // Default Home = Clean Moises Song Library + Floating Glass Dock + White '+' Button
            else -> {
                LibraryHomeScreen(
                    vm = vm,
                    serverReady = serverReady,
                    onOpenProject = vm::openProjectInStudio,
                    onOpenImport = { showImportSheet = true },
                    onOpenSettings = { vm.refreshProjectsAndStorage(); vm.selectTab(3) },
                    onOpenMixer = {
                        if (vm.activeProject != null) vm.selectTab(2)
                        else vm.savedProjects.firstOrNull()?.let { vm.openProjectInStudio(it) }
                    }
                )
            }
        }
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    if (showImportSheet && !vm.separationState.isRunning) {
        ModalBottomSheet(onDismissRequest = { showImportSheet = false }, sheetState = sheetState, containerColor = GlassSheet) {
            ImportBottomSheet(
                vm = vm,
                serverReady = serverReady,
                onPickAudio = onPickAudio,
                onPickVideo = onPickVideo,
                onPickBatch = onPickBatch,
                onOpenSettings = { showImportSheet = false; showSettingsSheet = true },
                onStartSeparation = { showImportSheet = false; onStartSeparation() },
                onStartBatch = { showImportSheet = false; onStartBatch() },
                onStartJumpcut = { showImportSheet = false; vm.startJumpcutOnly() }
            )
        }
    }

    if (showSettingsSheet) {
        ModalBottomSheet(onDismissRequest = { showSettingsSheet = false }, sheetState = sheetState, containerColor = GlassSheet) {
            ServerQrSheet(
                config = vm.cloudConfig,
                testMessage = vm.cloudTestMessage,
                isTesting = vm.isTestingHealth,
                cacheSizeBytes = vm.cacheSizeBytes,
                cacheMessage = vm.cacheMessage,
                availableUpdateTag = vm.availableUpdate?.tagName,
                isCheckingUpdate = vm.isCheckingUpdate,
                isDownloadingUpdate = vm.isDownloadingUpdate,
                updateProgress = vm.updateDownloadProgress,
                updateStatus = vm.updateStatusText,
                onSave = vm::updateCloudConfig,
                onTest = vm::testCloudHealth,
                onScanQr = onScanServerQr,
                onClearCache = vm::clearAppCache,
                onCheckUpdate = { vm.checkForAppUpdate(silent = false) },
                onInstallUpdate = vm::installAvailableUpdate,
                onDone = { showSettingsSheet = false }
            )
        }
    }

    val promptRelease = vm.availableUpdate
    if (promptRelease != null && vm.dismissedUpdateTag != promptRelease.tagName && !vm.separationState.isRunning) {
        Dialog(onDismissRequest = { if (!vm.isDownloadingUpdate) vm.dismissUpdatePrompt() }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(Brush.verticalGradient(listOf(StemVocals.copy(alpha = 0.20f), GlassSheet)))
                    .border(1.dp, StemVocals.copy(alpha = 0.50f), RoundedCornerShape(26.dp))
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(StemVocals.copy(alpha = 0.20f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(Icons.Outlined.SystemUpdate, null, tint = StemVocals, modifier = Modifier.size(24.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(
                            "${s.updateReady} • ${promptRelease.tagName}",
                            style = MaterialTheme.typography.titleMedium,
                            color = InkPrimary,
                            fontWeight = FontWeight.Bold
                        )
                        val meta = buildList {
                            add("${BuildConfig.VERSION_NAME} → ${promptRelease.tagName}")
                            if (promptRelease.sizeBytes > 0L) add(AudioGainUtils.formatSizeMb(promptRelease.sizeBytes))
                        }.joinToString(" • ")
                        Text(meta, style = MonoReadoutStyle.copy(color = StemVocals))
                    }
                }
                if (promptRelease.notes.isNotBlank()) {
                    Text(
                        promptRelease.notes.take(200),
                        style = MaterialTheme.typography.bodySmall,
                        color = InkMuted
                    )
                }
                if (vm.isDownloadingUpdate) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinearProgressIndicator(
                            progress = { vm.updateDownloadProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                            color = StemVocals,
                            trackColor = Color.White.copy(alpha = 0.12f)
                        )
                        Text(
                            "${(vm.updateDownloadProgress * 100).toInt()}% • ${s.downloading}",
                            style = MonoReadoutStyle.copy(color = StemVocals)
                        )
                    }
                } else if (!vm.updateStatusText.isNullOrBlank()) {
                    Text(vm.updateStatusText ?: "", style = MaterialTheme.typography.bodySmall, color = InkMuted)
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    OutlinedButton(
                        onClick = vm::dismissUpdatePrompt,
                        enabled = !vm.isDownloadingUpdate,
                        modifier = Modifier.weight(1f).height(46.dp),
                        shape = RoundedCornerShape(16.dp),
                        border = BorderStroke(1.dp, GlassStroke)
                    ) {
                        Text(if (s.isEn) "Later" else "لاحقاً", color = InkMuted)
                    }
                    Button(
                        onClick = vm::installAvailableUpdate,
                        enabled = !vm.isDownloadingUpdate,
                        modifier = Modifier.weight(1.3f).height(46.dp),
                        shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = StemVocals, contentColor = StageBlack)
                    ) {
                        Text(
                            if (vm.isDownloadingUpdate) "${(vm.updateDownloadProgress * 100).toInt()}%" else s.updateNow,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryHomeScreen(
    vm: NaqiViewModel,
    serverReady: Boolean,
    onOpenProject: (StudioProject) -> Unit,
    onOpenImport: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenMixer: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    var renamingProject by remember { mutableStateOf<StudioProject?>(null) }
    var renameText by remember { mutableStateOf("") }

    val totalBytes = vm.projectSizes.values.sum()
    val filtered = vm.savedProjects.filter { p ->
        val matchesType = when (vm.libraryFilter) {
            "video" -> p.hasVideoTrack || p.wasTrimmedVideo
            "podcast" -> p.presetId == CloudPreset.PODCAST.id || p.isJumpcutOnly
            "songs" -> !p.hasVideoTrack && !p.isJumpcutOnly && p.presetId != CloudPreset.PODCAST.id
            else -> true
        }
        val q = vm.searchQuery.trim()
        val matchesQuery = q.isEmpty() ||
            p.title.contains(q, ignoreCase = true) ||
            p.modelId.contains(q, ignoreCase = true) ||
            p.presetId.contains(q, ignoreCase = true) ||
            (p.musicalKey?.contains(q, ignoreCase = true) == true) ||
            (p.bpm?.toString()?.contains(q) == true)
        matchesType && matchesQuery
    }

    val s = LocalAppStrings.current
    val accent = LocalNaqiAccent.current
    val glow = LocalNaqiGlow.current
    val stageBg = LocalNaqiStageBg.current
    val amoled = LocalNaqiAmoled.current
    val compact = LocalNaqiCompact.current
    val hapticsEnabled = LocalNaqiHaptics.current

    Box(modifier = Modifier.fillMaxSize().background(stageBg)) {
        // Subtle ambient midnight glow (hidden on pure AMOLED black)
        if (!amoled) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(glow.copy(alpha = 0.28f), Color.Transparent),
                        center = Offset(size.width * 0.8f, size.height * 0.0f),
                        radius = size.width * 0.95f
                    )
                )
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
        ) {
            // Header
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column {
                    Text(s.appName, style = MaterialTheme.typography.bodySmall, color = InkMuted)
                    Text(s.songsTitle, style = MaterialTheme.typography.headlineSmall.copy(fontSize = 28.sp))
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(GlassSoft)
                        .border(1.dp, GlassStroke, RoundedCornerShape(999.dp))
                        .clickable(onClick = onOpenSettings)
                        .padding(horizontal = 13.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    LedIndicator(active = serverReady, activeColor = StemVocals, inactiveColor = StemDrums)
                    Text(if (serverReady) s.gpuReady else s.pairServer, style = MaterialTheme.typography.labelMedium)
                }
            }

            // Search bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .height(46.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(GlassSoft)
                    .border(1.dp, GlassStroke, RoundedCornerShape(16.dp))
                    .padding(horizontal = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Icon(Icons.Outlined.Search, null, tint = InkMuted, modifier = Modifier.size(18.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (vm.searchQuery.isEmpty()) {
                        Text(s.searchHint, style = MaterialTheme.typography.bodySmall, color = InkSubtle)
                    }
                    BasicTextField(
                        value = vm.searchQuery,
                        onValueChange = vm::updateSearchQuery,
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(color = InkPrimary),
                        cursorBrush = SolidColor(StemMusic),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Filter Pills + Storage Readout
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.weight(1f)) {
                    val filters = listOf("all" to s.filterAll, "songs" to s.filterSongs, "video" to s.filterVideo, "podcast" to s.filterPodcast)
                    items(filters) { (id, lbl) ->
                        val sel = vm.libraryFilter == id
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (sel) accent else GlassSoft)
                                .clickable { vm.updateLibraryFilter(id) }
                                .padding(horizontal = 14.dp, vertical = 7.dp)
                        ) {
                            Text(lbl, style = MaterialTheme.typography.labelMedium, color = if (sel) StageBlack else InkMuted, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
                        }
                    }
                }
                if (totalBytes > 0L) {
                    Text(AudioGainUtils.formatSizeMb(totalBytes), style = MonoReadoutStyle, modifier = Modifier.padding(start = 8.dp))
                }
            }

            // In-app GitHub Releases Auto-Update Banner
            vm.availableUpdate?.let { rel ->
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Brush.linearGradient(listOf(StemVocals.copy(alpha = 0.24f), GlassSheet)))
                        .border(1.dp, StemVocals.copy(alpha = 0.55f), RoundedCornerShape(20.dp))
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("${s.updateReady} • ${rel.tagName}", style = MaterialTheme.typography.titleMedium, color = StemVocals)
                            Text(
                                if (vm.isDownloadingUpdate) "${(vm.updateDownloadProgress * 100).toInt()}%"
                                else (vm.updateStatusText ?: ""),
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                        Button(
                            onClick = vm::installAvailableUpdate,
                            enabled = !vm.isDownloadingUpdate,
                            shape = RoundedCornerShape(14.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = StemVocals, contentColor = StageBlack)
                        ) {
                            Text(if (vm.isDownloadingUpdate) s.downloading else s.updateNow, fontWeight = FontWeight.Bold)
                        }
                    }
                    if (vm.isDownloadingUpdate) {
                        LinearProgressIndicator(
                            progress = { vm.updateDownloadProgress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                            color = StemVocals,
                            trackColor = Color.White.copy(alpha = 0.1f)
                        )
                    }
                }
            }

            // 3-step onboarding card for first-time users when server isn't paired yet
            if (!serverReady) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 10.dp)
                        .clip(RoundedCornerShape(20.dp))
                        .background(Brush.linearGradient(listOf(GlowTeal.copy(alpha = 0.42f), GlassSheet)))
                        .border(1.dp, StemMusic.copy(alpha = 0.35f), RoundedCornerShape(20.dp))
                        .clickable(onClick = onOpenSettings)
                        .padding(14.dp)
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(s.onboardingTitle, style = MaterialTheme.typography.titleMedium, color = accent)
                        Text(s.onboardingBody, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // Multi-select batch action bar (Batch ZIP + Bulk Delete)
            if (vm.selectedProjectIds.isNotEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp)
                        .padding(bottom = 8.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(StemMusic.copy(alpha = 0.16f))
                        .border(1.dp, StemMusic.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(if (s.isEn) "${vm.selectedProjectIds.size} selected" else "${vm.selectedProjectIds.size} محدد", style = MaterialTheme.typography.labelMedium, color = InkPrimary, modifier = Modifier.weight(1f))
                    TextButton(onClick = vm::exportSelectedAsZip) { Text(if (s.isEn) "Export ZIP" else "تصدير ZIP", color = StemVocals) }
                    TextButton(onClick = vm::deleteSelectedProjects) { Text(if (s.isEn) "Delete" else "حذف", color = GapCrimson) }
                    TextButton(onClick = vm::clearProjectSelection) { Text(if (s.isEn) "Cancel" else "إلغاء", color = InkMuted) }
                }
            }

            // Content
            if (filtered.isEmpty()) {
                Box(modifier = Modifier.weight(1f).fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        PatchWaveformGlyph(modifier = Modifier.size(62.dp))
                        Spacer(Modifier.height(16.dp))
                        Text(if (vm.savedProjects.isEmpty()) s.emptyTitle else s.emptyNoMatch, style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.height(6.dp))
                        Text(s.emptySubtitle, style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 112.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Featured "Continue" banner for most recent project
                    if (vm.searchQuery.isEmpty() && vm.libraryFilter == "all") {
                        val hero = filtered.first()
                        val heroSize = vm.projectSizes[hero.id] ?: 0L
                        item(key = "hero_${hero.id}") {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(24.dp))
                                    .background(
                                        Brush.linearGradient(
                                            listOf(GlowTeal.copy(alpha = 0.65f), GlowOcean.copy(alpha = 0.35f), GlassSheet)
                                        )
                                    )
                                    .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(24.dp))
                                    .clickable {
                                        if (hapticsEnabled) haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                        onOpenProject(hero)
                                    }
                                    .padding(16.dp)
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                                    Box(
                                        modifier = Modifier
                                            .size(58.dp)
                                            .clip(RoundedCornerShape(16.dp))
                                            .background(Brush.linearGradient(listOf(accent, Color(0xFF0369A1)))),
                                        contentAlignment = Alignment.Center
                                    ) { PatchWaveformGlyph(modifier = Modifier.size(30.dp), colorTop = InkPrimary, colorBottom = InkPrimary.copy(alpha = 0.7f)) }
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(s.continueWork, style = MaterialTheme.typography.labelMedium, color = accent)
                                        Text(hero.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                        Text(
                                            if (heroSize > 0L) "${presetBadge(hero, s.isEn)} • ${AudioGainUtils.formatSizeMb(heroSize)}" else presetBadge(hero, s.isEn),
                                            style = MonoReadoutStyle
                                        )
                                    }
                                    Box(
                                        modifier = Modifier.size(44.dp).clip(CircleShape).background(InkPrimary),
                                        contentAlignment = Alignment.Center
                                    ) { Icon(Icons.Outlined.PlayArrow, if (s.isEn) "Open" else "فتح", tint = StageBlack, modifier = Modifier.size(22.dp)) }
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                        }
                    }

                    items(filtered, key = { it.id }) { proj ->
                        var menuOpen by remember { mutableStateOf(false) }
                        val sz = vm.projectSizes[proj.id] ?: 0L
                        val coverColors = coverGradient(proj)
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(18.dp))
                                .clickable { onOpenProject(proj) }
                                .padding(vertical = if (compact) 4.dp else 8.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(if (compact) 42.dp else 54.dp)
                                    .clip(RoundedCornerShape(if (compact) 12.dp else 16.dp))
                                    .background(Brush.linearGradient(coverColors)),
                                contentAlignment = Alignment.Center
                            ) {
                                val ic = when {
                                    proj.hasVideoTrack || proj.wasTrimmedVideo -> Icons.Outlined.VideoFile
                                    proj.presetId == CloudPreset.PODCAST.id || proj.isJumpcutOnly -> Icons.Outlined.Mic
                                    else -> Icons.Outlined.MusicNote
                                }
                                Icon(ic, null, tint = InkPrimary, modifier = Modifier.size(24.dp))
                            }
                            Column(modifier = Modifier.weight(1f)) {
                                Text(proj.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Text(presetBadge(proj, s.isEn), style = MaterialTheme.typography.bodySmall, color = coverColors.first())
                                    if (sz > 0L) Text(AudioGainUtils.formatSizeMb(sz), style = MonoReadoutStyle)
                                }
                            }
                            Box {
                                IconButton(onClick = { menuOpen = true }) {
                                    Icon(Icons.Outlined.MoreVert, if (s.isEn) "Options" else "خيارات", tint = InkMuted)
                                }
                                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }, containerColor = GlassSheet) {
                                    DropdownMenuItem(
                                        text = { Text(if (proj.id in vm.selectedProjectIds) (if (s.isEn) "Unselect" else "إلغاء التحديد") else (if (s.isEn) "Select for ZIP" else "تحديد للدفعة (ZIP)"), color = StemMusic) },
                                        onClick = { menuOpen = false; vm.toggleProjectSelection(proj.id) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (s.isEn) "Free up space" else "توفير المساحة", color = StemVocals) },
                                        onClick = { menuOpen = false; vm.compactProjectStorage(proj) }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (s.isEn) "Rename" else "إعادة تسمية", color = InkPrimary) },
                                        onClick = { menuOpen = false; renamingProject = proj; renameText = proj.title }
                                    )
                                    DropdownMenuItem(
                                        text = { Text(if (s.isEn) "Delete" else "حذف", color = GapCrimson) },
                                        onClick = { menuOpen = false; vm.deleteProject(proj) }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Floating Glass Dock + Big White '+' Button
        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(58.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(GlassSheet.copy(alpha = 0.90f))
                    .border(1.dp, GlassStroke, RoundedCornerShape(999.dp))
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    modifier = Modifier.clickable { },
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Outlined.LibraryMusic, null, tint = accent, modifier = Modifier.size(19.dp))
                    Text(s.navSongs, style = MaterialTheme.typography.labelMedium, color = InkPrimary)
                }
                Box(Modifier.width(1.dp).height(20.dp).background(GlassStroke))
                Row(
                    modifier = Modifier.clickable(onClick = onOpenMixer),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Outlined.Equalizer, null, tint = InkMuted, modifier = Modifier.size(19.dp))
                    Text(s.navMixer, style = MaterialTheme.typography.labelMedium, color = InkMuted)
                }
                Box(Modifier.width(1.dp).height(20.dp).background(GlassStroke))
                Row(
                    modifier = Modifier.clickable(onClick = onOpenSettings),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(Icons.Outlined.Settings, null, tint = InkMuted, modifier = Modifier.size(19.dp))
                    Text(s.navSettings, style = MaterialTheme.typography.labelMedium, color = InkMuted)
                }
            }

            Box(
                modifier = Modifier
                    .size(58.dp)
                    .clip(CircleShape)
                    .background(InkPrimary)
                    .clickable {
                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                        onOpenImport()
                    },
                contentAlignment = Alignment.Center
            ) {
                Icon(Icons.Outlined.Add, if (s.isEn) "Add file" else "إضافة ملف", tint = StageBlack, modifier = Modifier.size(28.dp))
            }
        }
    }

    renamingProject?.let { proj ->
        AlertDialog(
            onDismissRequest = { renamingProject = null },
            containerColor = GlassSheet,
            title = { Text(if (s.isEn) "Rename" else "إعادة تسمية") },
            text = { OutlinedTextField(renameText, { renameText = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = { TextButton(onClick = { vm.renameProject(proj, renameText); renamingProject = null }) { Text(if (s.isEn) "Save" else "حفظ", color = StemMusic) } },
            dismissButton = { TextButton(onClick = { renamingProject = null }) { Text(if (s.isEn) "Cancel" else "إلغاء", color = InkMuted) } }
        )
    }
}

@Composable
private fun SeparatingProgressScreen(
    state: SeparationUiState,
    title: String,
    onCancel: () -> Unit
) {
    val inf = rememberInfiniteTransition(label = "orb")
    val angle by inf.animateFloat(0f, 360f, infiniteRepeatable(tween(4200, easing = LinearEasing)), label = "angle")
    val pulse by inf.animateFloat(0.90f, 1.07f, infiniteRepeatable(tween(1800), RepeatMode.Reverse), label = "pulse")
    val smoothProgress by animateFloatAsState(
        targetValue = state.progress.coerceIn(0f, 1f),
        animationSpec = tween(durationMillis = 380),
        label = "progressArc"
    )
    var nowMs by remember(state.startedAtMs) { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(state.startedAtMs) {
        while (true) {
            kotlinx.coroutines.delay(1000L)
            nowMs = System.currentTimeMillis()
        }
    }
    val s = LocalAppStrings.current
    val accent = LocalNaqiAccent.current
    val stageBg = LocalNaqiStageBg.current
    val amoled = LocalNaqiAmoled.current
    val elapsedSec = if (state.startedAtMs > 0L) ((nowMs - state.startedAtMs) / 1000L).coerceAtLeast(0L) else 0L
    val phases = listOf(s.phaseUpload, s.phaseGpu, s.phaseDownload, s.phasePrep)
    val activePhaseLabel = phases.getOrElse(state.phaseIndex) { s.phaseGpu }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(stageBg)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        if (!amoled) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(accent.copy(alpha = 0.24f), GlowMint.copy(alpha = 0.12f), Color.Transparent),
                        center = Offset(size.width * 0.5f, size.height * 0.42f),
                        radius = size.width * 0.9f * pulse
                    )
                )
            }
        }

        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 26.dp, vertical = 22.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(s.processingTitle, style = MaterialTheme.typography.titleMedium)
                Text(activePhaseLabel, style = MonoReadoutBrightStyle.copy(color = accent))
            }

            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(modifier = Modifier.size(220.dp), contentAlignment = Alignment.Center) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val outerStroke = 2.5.dp.toPx()
                        val mainStroke = 6.dp.toPx()
                        val mainInset = 18.dp.toPx()
                        val outerSize = Size(size.width - outerStroke * 2, size.height - outerStroke * 2)
                        val mainSize = Size(size.width - mainInset * 2, size.height - mainInset * 2)

                        // Subtle spinning outer halo
                        drawCircle(color = Color.White.copy(alpha = 0.06f), style = Stroke(width = outerStroke))
                        rotate(angle) {
                            drawArc(
                                brush = Brush.sweepGradient(listOf(StemMusic.copy(alpha = 0.85f), Color.Transparent, Color.Transparent)),
                                startAngle = 0f,
                                sweepAngle = 110f,
                                useCenter = false,
                                topLeft = Offset(outerStroke, outerStroke),
                                size = outerSize,
                                style = Stroke(width = outerStroke, cap = StrokeCap.Round)
                            )
                        }

                        // Real determinate progress ring (0% -> 100%)
                        drawArc(
                            color = Color.White.copy(alpha = 0.09f),
                            startAngle = -90f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(mainInset, mainInset),
                            size = mainSize,
                            style = Stroke(width = mainStroke, cap = StrokeCap.Round)
                        )
                        val sweep = (smoothProgress * 360f).coerceAtLeast(if (smoothProgress > 0f) 6f else 0f)
                        if (sweep > 0f) {
                            drawArc(
                                brush = Brush.linearGradient(listOf(StemVocals, StemMusic)),
                                startAngle = -90f,
                                sweepAngle = sweep,
                                useCenter = false,
                                topLeft = Offset(mainInset, mainInset),
                                size = mainSize,
                                style = Stroke(width = mainStroke, cap = StrokeCap.Round)
                            )
                        }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            "${(smoothProgress * 100f).toInt()}%",
                            style = MonoReadoutBrightStyle.copy(fontSize = 36.sp, fontWeight = FontWeight.Bold)
                        )
                        Spacer(Modifier.height(6.dp))
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            val elapsedText = formatMmSs(elapsedSec)
                            val etaText = state.etaSeconds?.let { " / ~${formatMmSs(it.toLong())}" } ?: ""
                            Text(
                                "$elapsedText$etaText",
                                style = MonoReadoutStyle.copy(fontSize = 12.sp, color = InkMuted)
                            )
                        }
                    }
                }

                Spacer(Modifier.height(20.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    phases.forEachIndexed { idx, label ->
                        val active = idx == state.phaseIndex
                        val done = idx < state.phaseIndex
                        Surface(
                            color = when {
                                active -> StemMusic.copy(alpha = 0.18f)
                                done -> StemVocals.copy(alpha = 0.14f)
                                else -> GlassSoft
                            },
                            shape = RoundedCornerShape(999.dp),
                            border = BorderStroke(
                                1.dp,
                                when {
                                    active -> StemMusic.copy(alpha = 0.65f)
                                    done -> StemVocals.copy(alpha = 0.45f)
                                    else -> GlassStroke
                                }
                            )
                        ) {
                            Text(
                                label,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                                style = MaterialTheme.typography.labelMedium,
                                color = when {
                                    active -> StemMusic
                                    done -> StemVocals
                                    else -> InkSubtle
                                }
                            )
                        }
                    }
                }

                Spacer(Modifier.height(18.dp))
                Text(state.statusText.ifBlank { if (LocalAppStrings.current.isEn) "Separating stems…" else "جاري فصل المسارات…" }, style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Spacer(Modifier.height(6.dp))
                Text(title, style = MaterialTheme.typography.bodySmall, maxLines = 1)
                Spacer(Modifier.height(10.dp))
                Text(
                    s.bgHint,
                    style = MaterialTheme.typography.bodySmall,
                    color = InkSubtle,
                    textAlign = TextAlign.Center
                )
            }

            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.fillMaxWidth().height(50.dp),
                shape = RoundedCornerShape(18.dp),
                border = BorderStroke(1.dp, GapCrimson.copy(alpha = 0.55f))
            ) {
                Text(s.cancelJob, color = GapCrimson, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

private fun formatMmSs(totalSec: Long): String {
    val s = totalSec.coerceAtLeast(0L)
    val m = s / 60L
    val rem = s % 60L
    return "%02d:%02d".format(m, rem)
}

@Composable
private fun ImportBottomSheet(
    vm: NaqiViewModel,
    serverReady: Boolean,
    onPickAudio: () -> Unit,
    onPickVideo: () -> Unit,
    onPickBatch: () -> Unit,
    onOpenSettings: () -> Unit,
    onStartSeparation: () -> Unit,
    onStartBatch: () -> Unit,
    onStartJumpcut: () -> Unit
) {
    val s = LocalAppStrings.current
    val media = vm.importedMedia
    val cfg = vm.cloudConfig
    val activePreset = cfg.preset

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(if (s.isEn) "New track" else "إضافة ملف جديد", style = MaterialTheme.typography.headlineSmall)

        // 3 source tiles
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            SourceTile(Modifier.weight(1f), Icons.Outlined.AudioFile, if (s.isEn) "Audio" else "صوت", StemVocals, onPickAudio)
            SourceTile(Modifier.weight(1f), Icons.Outlined.VideoFile, if (s.isEn) "Video" else "فيديو", StemDrums, onPickVideo)
            SourceTile(Modifier.weight(1f), Icons.Outlined.QueueMusic, if (s.isEn) "Batch" else "دفعة", StemMusic, onPickBatch)
        }

        if (vm.isImporting) LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = StemMusic)
        if (!vm.importError.isNullOrBlank()) Text(vm.importError!!, color = GapCrimson, style = MaterialTheme.typography.bodySmall)

        if (vm.batchItems.isNotEmpty()) {
            Text(if (s.isEn) "Batch selected (${vm.batchItems.size} files)" else "دفعة مختارة (${vm.batchItems.size} ملفات)", style = MaterialTheme.typography.titleMedium, color = StemMusic)
            TextButton(onClick = vm::clearBatch) { Text(if (s.isEn) "Clear list" else "مسح القائمة", color = GapCrimson) }
        } else if (media != null) {
            var showTrimControls by rememberSaveable(media.uriString) { mutableStateOf(false) }
            val isTrimmedNow = media.durationMs > 2000L && (vm.trimStartMs > 500L || (vm.trimEndMs > 500L && vm.trimEndMs < media.durationMs - 1000L))
            Column(
                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(GlassSoft).padding(12.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(if (media.hasVideoTrack) Icons.Outlined.VideoFile else Icons.Outlined.AudioFile, null, tint = StemMusic, modifier = Modifier.size(18.dp))
                    Text(media.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1, modifier = Modifier.weight(1f))
                    Text(formatDuration(media.durationMs), style = MonoReadoutStyle)
                }
                if (media.durationMs > 2000L) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        TextButton(onClick = { showTrimControls = !showTrimControls }) {
                            Text(
                                if (isTrimmedNow) {
                                    if (s.isEn) "Trimmed: ${formatDuration(vm.trimStartMs)} → ${formatDuration(vm.trimEndMs)}"
                                    else "مقصوص: ${formatDuration(vm.trimStartMs)} → ${formatDuration(vm.trimEndMs)}"
                                } else {
                                    if (s.isEn) "Trim clip (optional)" else "قص جزء من الملف (اختياري)"
                                },
                                color = if (isTrimmedNow) StemDrums else InkMuted,
                                style = MaterialTheme.typography.labelMedium
                            )
                        }
                        if (isTrimmedNow) {
                            TextButton(onClick = { vm.updateTrim(0L, media.durationMs); showTrimControls = false }) {
                                Text(if (s.isEn) "Reset full" else "رجّع كامل", color = StemVocals, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                    if (showTrimControls) {
                        val maxMs = media.durationMs.toFloat()
                        val tStart = vm.trimStartMs.toFloat().coerceIn(0f, maxMs)
                        val tEnd = vm.trimEndMs.toFloat().coerceIn(tStart, maxMs)
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                            RangeSlider(
                                value = tStart..tEnd,
                                onValueChange = { vm.updateTrim(it.start.toLong(), it.endInclusive.toLong()) },
                                valueRange = 0f..maxMs,
                                colors = SliderDefaults.colors(thumbColor = InkPrimary, activeTrackColor = StemMusic)
                            )
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text(formatDuration(tStart.toLong()), style = MonoReadoutStyle)
                                Text(formatDuration(tEnd.toLong()), style = MonoReadoutStyle)
                            }
                        }
                    }
                }
            }
        }

        // Engine selector: Cloud GPU (fastest & highest quality) vs Offline (on-device, no internet)
        val offlineCfg = vm.offlineConfig
        val useOffline = offlineCfg.useOfflineEngine
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(42.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(GlassSoft)
                .padding(3.dp)
        ) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (!useOffline) StemMusic else Color.Transparent)
                    .clickable { vm.updateOfflineConfig(offlineCfg.copy(useOfflineEngine = false)) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (s.isEn) "Cloud GPU" else "سحابي GPU",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (!useOffline) StageBlack else InkMuted,
                    fontWeight = if (!useOffline) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1
                )
            }
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight()
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (useOffline) StemVocals else Color.Transparent)
                    .clickable { vm.updateOfflineConfig(offlineCfg.copy(useOfflineEngine = true)) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (s.isEn) "Offline (Device)" else "أوفلاين (الجهاز)",
                    style = MaterialTheme.typography.labelMedium,
                    color = if (useOffline) StageBlack else InkMuted,
                    fontWeight = if (useOffline) FontWeight.Bold else FontWeight.Normal,
                    maxLines = 1
                )
            }
        }

        if (useOffline) {
            Text(
                if (s.isEn) "On-device model (no internet after download • ~1.5–4 min/song)"
                else "موديل محلي (بدون نت بعد التحميل • حوالي 1.5–4 دقايق للأغنية)",
                style = MaterialTheme.typography.bodySmall,
                color = InkMuted
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                OfflineModelCatalog.models.forEach { om ->
                    val sel = offlineCfg.selectedModelId == om.id
                    val ready = om.id in vm.offlineDownloadedIds
                    val isDl = vm.offlineDownloadModelId == om.id
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(16.dp))
                            .background(if (sel) StemVocals.copy(alpha = 0.14f) else GlassSoft)
                            .border(1.dp, if (sel) StemVocals.copy(alpha = 0.6f) else Color.Transparent, RoundedCornerShape(16.dp))
                            .clickable { vm.updateOfflineConfig(offlineCfg.copy(selectedModelId = om.id)) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                            Column(Modifier.weight(1f)) {
                                Text(om.label, style = MaterialTheme.typography.titleMedium, color = if (sel) InkPrimary else InkMuted)
                                Text(om.displayDesc(s.isEn), style = MaterialTheme.typography.bodySmall)
                            }
                            when {
                                isDl -> TextButton(onClick = vm::cancelOfflineModelDownload) {
                                    Text("${(vm.offlineDownloadProgress * 100).toInt()}%", color = StemVocals, fontWeight = FontWeight.Bold)
                                }
                                ready -> Surface(color = StemVocals.copy(alpha = 0.2f), shape = RoundedCornerShape(999.dp)) {
                                    Text(
                                        if (s.isEn) "Ready" else "جاهز",
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = StemVocals,
                                        fontWeight = FontWeight.Bold
                                    )
                                }
                                else -> TextButton(onClick = { vm.downloadOfflineModel(om) }) {
                                    Text(if (s.isEn) "Download" else "تحميل", color = StemMusic, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                        if (isDl) {
                            LinearProgressIndicator(
                                progress = { vm.offlineDownloadProgress.coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(999.dp)),
                                color = StemVocals,
                                trackColor = Color.White.copy(alpha = 0.1f)
                            )
                            vm.offlineDownloadStatus?.let { st ->
                                Text(st, style = MonoReadoutStyle)
                            }
                        }
                    }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(14.dp)).background(GlassSoft).padding(3.dp)
            ) {
                OfflineQualityMode.entries.forEach { oq ->
                    val sel = offlineCfg.qualityModeId == oq.id
                    Box(
                        modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(11.dp)).background(if (sel) InkPrimary else Color.Transparent).clickable { vm.updateOfflineConfig(offlineCfg.copy(qualityModeId = oq.id)) },
                        contentAlignment = Alignment.Center
                    ) {
                        Text(oq.displayLabel(s.isEn), style = MaterialTheme.typography.labelMedium, color = if (sel) StageBlack else InkMuted, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal, maxLines = 1)
                    }
                }
            }

            val selectedReady = offlineCfg.selectedModelId in vm.offlineDownloadedIds
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(
                    onClick = {
                        if (selectedReady) vm.startOfflineSeparation()
                        else vm.downloadOfflineModel(offlineCfg.model)
                    },
                    enabled = (if (selectedReady) media != null else vm.offlineDownloadModelId == null),
                    modifier = Modifier.weight(1f).height(52.dp),
                    shape = RoundedCornerShape(18.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = StemVocals, contentColor = StageBlack)
                ) {
                    Text(
                        when {
                            !selectedReady && vm.offlineDownloadModelId != null -> "${(vm.offlineDownloadProgress * 100).toInt()}%"
                            !selectedReady -> if (s.isEn) "Download ${offlineCfg.model.label} (${offlineCfg.model.sizeMb} MB)" else "تحميل ${offlineCfg.model.label} (${offlineCfg.model.sizeMb} MB)"
                            else -> if (s.isEn) "Separate offline" else "ابدأ الفصل أوفلاين"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
                if (media != null) {
                    OutlinedButton(onClick = onStartJumpcut, modifier = Modifier.height(52.dp), shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, GlassStroke)) {
                        Icon(Icons.Outlined.ContentCut, if (s.isEn) "Cut silence locally" else "شيل السكاتات محلياً", tint = StemVocals, modifier = Modifier.size(20.dp))
                    }
                }
            }
        } else {
        Text(if (s.isEn) "Mode" else "الوضع", style = MaterialTheme.typography.bodySmall)
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            CloudPreset.entries.forEach { preset ->
                val sel = activePreset == preset
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(if (sel) StemMusic.copy(alpha = 0.16f) else GlassSoft)
                        .border(1.dp, if (sel) StemMusic.copy(alpha = 0.6f) else Color.Transparent, RoundedCornerShape(16.dp))
                        .clickable { vm.updateCloudConfig(cfg.copy(selectedPresetId = preset.id)) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(preset.displayLabel(s.isEn), style = MaterialTheme.typography.titleMedium, color = if (sel) InkPrimary else InkMuted)
                        Text(preset.displayHint(s.isEn), style = MaterialTheme.typography.bodySmall)
                    }
                    if (sel) Box(Modifier.size(10.dp).clip(CircleShape).background(StemMusic))
                }
            }
        }

        if (activePreset == CloudPreset.STANDARD) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                items(CloudConfig.supportedModels) { m ->
                    val sel = cfg.selectedModelId == m.id
                    Surface(
                        onClick = { vm.updateCloudConfig(cfg.copy(selectedModelId = m.id)) },
                        color = if (sel) InkPrimary else GlassSoft,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)) {
                            Text(
                                m.label,
                                style = MaterialTheme.typography.labelMedium,
                                color = if (sel) StageBlack else InkPrimary,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                            Text(
                                m.displayDescription(s.isEn),
                                style = MaterialTheme.typography.bodySmall,
                                color = if (sel) StageBlack.copy(alpha = 0.65f) else InkMuted,
                                maxLines = 1
                            )
                        }
                    }
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (s.isEn) "Remove reverb (De-Reverb)" else "إزالة الصدى", style = MaterialTheme.typography.bodyMedium)
                Switch(
                    checked = cfg.applyDereverb,
                    onCheckedChange = { vm.updateCloudConfig(cfg.copy(applyDereverb = it)) },
                    colors = SwitchDefaults.colors(checkedThumbColor = InkPrimary, checkedTrackColor = StemVocals)
                )
            }
        }

        Text(if (s.isEn) "Keep stems (single stem is ~50% faster)" else "الاحتفاظ بـ (مسار واحد أسرع 50%)", style = MaterialTheme.typography.bodySmall)
        Row(
            modifier = Modifier.fillMaxWidth().height(42.dp).clip(RoundedCornerShape(14.dp)).background(GlassSoft).padding(3.dp)
        ) {
            CloudKeepMode.entries.forEach { km ->
                val sel = cfg.selectedKeepModeId == km.id
                Box(
                    modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(11.dp)).background(if (sel) StemVocals else Color.Transparent).clickable { vm.updateCloudConfig(cfg.copy(selectedKeepModeId = km.id)) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        km.displayLabel(s.isEn),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (sel) StageBlack else InkMuted,
                        fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 1
                    )
                }
            }
        }

        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Column(Modifier.weight(1f)) {
                Text(if (s.isEn) "Auto-save to Music/NaqiStudio" else "حفظ تلقائي في Music/NaqiStudio", style = MaterialTheme.typography.bodyMedium)
                Text(if (s.isEn) "Runs in background and notifies when done" else "يعمل في الخلفية ويرسل إشعاراً عند الانتهاء", style = MaterialTheme.typography.bodySmall)
            }
            Switch(
                checked = cfg.autoSaveToDevice,
                onCheckedChange = { vm.updateCloudConfig(cfg.copy(autoSaveToDevice = it)) },
                colors = SwitchDefaults.colors(checkedThumbColor = InkPrimary, checkedTrackColor = StemVocals)
            )
        }

        Text(if (s.isEn) "Output format" else "صيغة الملف", style = MaterialTheme.typography.bodySmall)
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(CloudOutputFormat.entries) { fmt ->
                val sel = cfg.selectedOutputFormatId == fmt.id
                Surface(
                    onClick = { vm.updateCloudConfig(cfg.copy(selectedOutputFormatId = fmt.id)) },
                    color = if (sel) InkPrimary else GlassSoft,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Column(Modifier.padding(horizontal = 12.dp, vertical = 7.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(fmt.label, style = MonoReadoutBrightStyle, color = if (sel) StageBlack else InkPrimary, fontWeight = FontWeight.Bold)
                        Text(fmt.displayHint(s.isEn), style = MaterialTheme.typography.bodySmall, color = if (sel) StageBlack.copy(alpha = 0.65f) else InkMuted)
                    }
                }
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().height(40.dp).clip(RoundedCornerShape(14.dp)).background(GlassSoft).padding(3.dp)
        ) {
            CloudQuality.entries.forEach { q ->
                val sel = cfg.selectedQualityId == q.id
                Box(
                    modifier = Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(11.dp)).background(if (sel) InkPrimary else Color.Transparent).clickable { vm.updateCloudConfig(cfg.copy(selectedQualityId = q.id)) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(q.displayLabel(s.isEn), style = MaterialTheme.typography.labelMedium, color = if (sel) StageBlack else InkMuted, fontWeight = if (sel) FontWeight.Bold else FontWeight.Normal)
                }
            }
        }

        if (!serverReady) {
            OutlinedButton(onClick = onOpenSettings, modifier = Modifier.fillMaxWidth().height(46.dp), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, StemDrums)) {
                Icon(Icons.Outlined.QrCodeScanner, null, tint = StemDrums, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(if (s.isEn) "Scan server QR to connect first" else "امسح QR للربط أولاً", color = StemDrums)
            }
        }

        if (vm.batchItems.isNotEmpty()) {
            Button(onClick = onStartBatch, enabled = serverReady, modifier = Modifier.fillMaxWidth().height(52.dp), shape = RoundedCornerShape(18.dp), colors = ButtonDefaults.buttonColors(containerColor = InkPrimary, contentColor = StageBlack)) {
                Text(if (s.isEn) "Start batch (${vm.batchItems.size})" else "ابدأ الدفعة (${vm.batchItems.size})", fontWeight = FontWeight.Bold)
            }
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                Button(onClick = onStartSeparation, enabled = media != null && serverReady, modifier = Modifier.weight(1f).height(52.dp), shape = RoundedCornerShape(18.dp), colors = ButtonDefaults.buttonColors(containerColor = InkPrimary, contentColor = StageBlack)) {
                    Text(if (s.isEn) "Start separation" else "ابدأ الفصل", fontWeight = FontWeight.Bold)
                }
                if (media != null) {
                    OutlinedButton(onClick = onStartJumpcut, modifier = Modifier.height(52.dp), shape = RoundedCornerShape(18.dp), border = BorderStroke(1.dp, GlassStroke)) {
                        Icon(Icons.Outlined.ContentCut, if (s.isEn) "Cut silence locally" else "شيل السكاتات محلياً", tint = StemVocals, modifier = Modifier.size(20.dp))
                    }
                }
            }
        }
        }
    }
}

@Composable
private fun SourceTile(modifier: Modifier, icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        modifier = modifier.height(74.dp),
        color = GlassSoft,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, GlassStroke)
    ) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, label, tint = tint, modifier = Modifier.size(22.dp))
            Spacer(Modifier.height(4.dp))
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun ServerQrSheet(
    config: CloudConfig,
    testMessage: String?,
    isTesting: Boolean,
    cacheSizeBytes: Long,
    cacheMessage: String?,
    availableUpdateTag: String?,
    isCheckingUpdate: Boolean,
    isDownloadingUpdate: Boolean,
    updateProgress: Float,
    updateStatus: String?,
    onSave: (CloudConfig) -> Unit,
    onTest: () -> Unit,
    onScanQr: () -> Unit,
    onClearCache: () -> Unit,
    onCheckUpdate: () -> Unit,
    onInstallUpdate: () -> Unit,
    onDone: () -> Unit
) {
    val s = LocalAppStrings.current
    var url by remember(config.serverUrl) { mutableStateOf(config.serverUrl) }
    var token by remember(config.apiToken) { mutableStateOf(config.apiToken) }
    val isPlainHttp = url.trim().startsWith("http://", ignoreCase = true)

    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 28.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(if (s.isEn) "Connect server" else "ربط السيرفر", style = MaterialTheme.typography.headlineSmall)
            Text("GPU CLOUD", style = MonoReadoutStyle.copy(color = StemVocals))
        }
        Button(onClick = onScanQr, modifier = Modifier.fillMaxWidth().height(50.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = InkPrimary, contentColor = StageBlack)) {
            Icon(Icons.Outlined.QrCodeScanner, null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (s.isEn) "Scan QR code" else "مسح QR Code", fontWeight = FontWeight.Bold)
        }
        OutlinedTextField(value = url, onValueChange = { url = it; onSave(config.copy(serverUrl = it, apiToken = token)) }, label = { Text("Server URL") }, singleLine = true, modifier = Modifier.fillMaxWidth())
        if (isPlainHttp) {
            Text(if (s.isEn) "Android 9+ blocks public http:// URLs — use https://." else "Android 9+ يمنع روابط http:// العامة — استخدم https://.", style = MaterialTheme.typography.bodySmall, color = StemDrums)
        }
        OutlinedTextField(value = token, onValueChange = { token = it; onSave(config.copy(serverUrl = url, apiToken = it)) }, label = { Text("API Token") }, visualTransformation = PasswordVisualTransformation(), singleLine = true, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(onClick = onTest, enabled = !isTesting, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, GlassStroke)) {
                if (isTesting) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = InkPrimary) else Text(if (s.isEn) "Test" else "اختبار", color = InkPrimary)
            }
            Button(onClick = onDone, modifier = Modifier.weight(1f).height(46.dp), shape = RoundedCornerShape(16.dp), colors = ButtonDefaults.buttonColors(containerColor = StemMusic, contentColor = StageBlack)) {
                Text(if (s.isEn) "Save" else "حفظ", fontWeight = FontWeight.Bold)
            }
        }
        if (!testMessage.isNullOrBlank()) {
            val ok = testMessage.startsWith("متصل") || testMessage.startsWith("Connected")
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LedIndicator(active = true, activeColor = if (ok) StemVocals else GapCrimson)
                Text(testMessage, style = MaterialTheme.typography.bodySmall, color = if (ok) StemVocals else GapCrimson)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(cacheMessage ?: "${if (s.isEn) "Cache" else "الكاش"}: ${AudioGainUtils.formatSizeMb(cacheSizeBytes)}", style = MonoReadoutStyle)
            TextButton(onClick = onClearCache) {
                Icon(Icons.Outlined.CleaningServices, null, modifier = Modifier.size(15.dp), tint = StemDrums)
                Spacer(Modifier.width(4.dp))
                Text(if (s.isEn) "Clear cache" else "تنظيف الكاش", color = StemDrums)
            }
        }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Text(
                updateStatus ?: "${if (s.isEn) "Version" else "الإصدار"} ${BuildConfig.VERSION_NAME} (#${BuildConfig.CI_BUILD_NUMBER})",
                style = MaterialTheme.typography.bodySmall,
                color = if (availableUpdateTag != null) StemVocals else InkMuted,
                modifier = Modifier.weight(1f)
            )
            if (availableUpdateTag != null) {
                TextButton(onClick = onInstallUpdate, enabled = !isDownloadingUpdate) {
                    Text(if (isDownloadingUpdate) "${(updateProgress * 100).toInt()}%" else (if (s.isEn) "Update now" else "تحديث الآن"), color = StemVocals, fontWeight = FontWeight.Bold)
                }
            } else {
                TextButton(onClick = onCheckUpdate, enabled = !isCheckingUpdate) {
                    Text(if (isCheckingUpdate) "…" else (if (s.isEn) "Check updates" else "فحص التحديثات"), color = StemMusic)
                }
            }
        }
        Text(if (s.isEn) "Naqi Studio ${BuildConfig.VERSION_NAME} • Ad-free • Local-first." else "نقي ستوديو ${BuildConfig.VERSION_NAME} • بدون إعلانات أو تتبع • ملفاتك على جهازك فقط.", style = MaterialTheme.typography.bodySmall)
    }
}

private fun presetBadge(proj: StudioProject, isEn: Boolean = false): String = when {
    proj.isJumpcutOnly -> if (isEn) "Auto Cut" else "قص تلقائي"
    proj.presetId != CloudPreset.STANDARD.id -> CloudPreset.fromId(proj.presetId).displayLabel(isEn)
    else -> proj.modelId.uppercase().take(10)
}

private fun coverGradient(proj: StudioProject): List<Color> = when {
    proj.hasVideoTrack || proj.wasTrimmedVideo -> listOf(StemDrums, Color(0xFF92400E))
    proj.presetId == CloudPreset.PODCAST.id || proj.isJumpcutOnly -> listOf(StemVocals, Color(0xFF065F46))
    proj.presetId == CloudPreset.ACAPELLA.id -> listOf(StemBass, Color(0xFF881337))
    else -> listOf(StemMusic, Color(0xFF0369A1))
}

private fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "00:00"
    val totalSeconds = durationMs / 1000L
    return "%02d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}
