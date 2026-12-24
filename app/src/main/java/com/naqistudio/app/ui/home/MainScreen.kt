package com.naqistudio.app.ui.home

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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.MoreVert
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.QueueMusic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.naqistudio.app.BuildConfig
import com.naqistudio.app.core.audio.AudioGainUtils
import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.cloud.CloudConfig
import com.naqistudio.app.ml.cloud.CloudPreset
import com.naqistudio.app.ml.cloud.CloudQuality
import com.naqistudio.app.ui.NaqiViewModel
import com.naqistudio.app.ui.studio.StudioScreen
import com.naqistudio.app.ui.theme.ConsoleBay
import com.naqistudio.app.ui.theme.ConsoleElevated
import com.naqistudio.app.ui.theme.ConsoleWell
import com.naqistudio.app.ui.theme.DeskObsidian
import com.naqistudio.app.ui.theme.HairlineRule
import com.naqistudio.app.ui.theme.InkBone
import com.naqistudio.app.ui.theme.InkPewter
import com.naqistudio.app.ui.theme.LedIndicator
import com.naqistudio.app.ui.theme.MiniTrackWaveform
import com.naqistudio.app.ui.theme.MonoReadoutBrightStyle
import com.naqistudio.app.ui.theme.MonoReadoutStyle
import com.naqistudio.app.ui.theme.NaqiBrandMark
import com.naqistudio.app.ui.theme.PatchWaveformGlyph
import com.naqistudio.app.ui.theme.SignalVermilion
import com.naqistudio.app.ui.theme.SignalVermilionDim
import com.naqistudio.app.ui.theme.StemBrass
import com.naqistudio.app.ui.theme.StemSage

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
    val progress: Float = 0f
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
    var showSettings by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    val haptics = LocalHapticFeedback.current
    val serverReady = vm.cloudConfig.isConfigured && vm.cloudConfig.apiToken.isNotBlank()

    LaunchedEffect(vm.snackbarMessage) {
        val msg = vm.snackbarMessage ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        vm.clearSnackbar()
    }

    Scaffold(
        containerColor = DeskObsidian,
        snackbarHost = {
            SnackbarHost(hostState = snackbarHostState) { data ->
                Snackbar(
                    snackbarData = data,
                    containerColor = ConsoleElevated,
                    contentColor = InkBone,
                    shape = RoundedCornerShape(6.dp)
                )
            }
        },
        topBar = {
            Column(modifier = Modifier.background(DeskObsidian).statusBarsPadding()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    NaqiBrandMark(modifier = Modifier.size(22.dp))
                    Spacer(Modifier.width(10.dp))
                    Text("نقي", style = MaterialTheme.typography.headlineSmall)
                    Spacer(Modifier.width(6.dp))
                    Text("STUDIO", style = MonoReadoutStyle.copy(color = InkPewter))
                    Spacer(Modifier.weight(1f))

                    // Hardware LED server status pill
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(4.dp))
                            .background(ConsoleBay)
                            .border(1.dp, if (serverReady) HairlineRule else StemBrass.copy(alpha = 0.6f), RoundedCornerShape(4.dp))
                            .clickable {
                                vm.refreshProjectsAndStorage()
                                showSettings = true
                            }
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        LedIndicator(
                            active = serverReady,
                            activeColor = StemSage,
                            inactiveColor = StemBrass
                        )
                        Text(
                            if (serverReady) "متصل" else "ربط السيرفر",
                            style = MaterialTheme.typography.labelMedium,
                            color = if (serverReady) InkBone else StemBrass
                        )
                    }
                    IconButton(onClick = { vm.refreshProjectsAndStorage(); showSettings = true }) {
                        Icon(Icons.Outlined.Settings, "الإعدادات", tint = InkBone, modifier = Modifier.size(20.dp))
                    }
                }
                HorizontalDivider(color = HairlineRule, thickness = 1.dp)
            }
        },
        bottomBar = {
            Column(modifier = Modifier.background(DeskObsidian).navigationBarsPadding()) {
                HorizontalDivider(color = HairlineRule, thickness = 1.dp)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(58.dp)
                ) {
                    val tabs = listOf(
                        Triple(0, "جديد", Icons.Outlined.AutoFixHigh),
                        Triple(1, "المكتبة", Icons.Outlined.LibraryMusic),
                        Triple(2, "الاستوديو", Icons.Outlined.GraphicEq)
                    )
                    tabs.forEach { (idx, label, icon) ->
                        val sel = vm.selectedTab == idx
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable {
                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    if (idx == 1) vm.refreshProjectsAndStorage()
                                    vm.selectTab(idx)
                                },
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(2.dp)
                                    .background(if (sel) SignalVermilion else Color.Transparent)
                            )
                            Spacer(Modifier.weight(1f))
                            Icon(icon, label, modifier = Modifier.size(19.dp), tint = if (sel) InkBone else InkPewter)
                            Spacer(Modifier.height(2.dp))
                            Text(label, style = MaterialTheme.typography.labelMedium, color = if (sel) InkBone else InkPewter)
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }
    ) { padding ->
        when (vm.selectedTab) {
            0 -> NewDeskTab(
                padding = padding,
                vm = vm,
                serverReady = serverReady,
                onPickAudio = onPickAudio,
                onPickVideo = onPickVideo,
                onPickBatch = onPickBatch,
                onOpenSettings = { vm.refreshProjectsAndStorage(); showSettings = true },
                onStartSeparation = onStartSeparation,
                onStartBatch = onStartBatch
            )
            1 -> LibraryTracklistTab(
                padding = padding,
                projects = vm.savedProjects,
                projectSizes = vm.projectSizes,
                projectThumbs = vm.projectThumbs,
                onOpenProject = vm::openProjectInStudio,
                onRenameProject = vm::renameProject,
                onDeleteProject = vm::deleteProject,
                onGoToNew = { vm.selectTab(0) }
            )
            else -> StudioScreen(
                padding = padding,
                project = vm.activeProject,
                vocalsPeaks = vm.vocalsPeaks,
                instrumentalPeaks = vm.instrumentalPeaks,
                durationMs = vm.durationMs,
                positionMs = vm.positionMs,
                isPlaying = vm.isPlaying,
                mixerState = vm.mixerState,
                segments = vm.segments,
                gapConfig = vm.gapConfig,
                masteringEnabled = vm.masteringEnabled,
                canUndo = vm.canUndo,
                canRedo = vm.canRedo,
                exportMessage = vm.exportMessage,
                canShareLastExport = vm.lastExport != null,
                isBusy = vm.isStudioBusy,
                onGoToNew = { vm.selectTab(0) },
                onTogglePlay = vm::togglePlayback,
                onSeekMs = vm::seekToMs,
                onMixerChange = vm::updateMixer,
                onGapConfigChange = vm::updateGapConfig,
                onMasteringToggle = vm::toggleMastering,
                onAnalyzeGaps = vm::analyzeGaps,
                onTapSegmentIndex = vm::toggleSegment,
                onResizeSegmentEdge = vm::resizeSegmentEdge,
                onUndo = vm::undoGapEdit,
                onRedo = vm::redoGapEdit,
                onPreviewSelectedGaps = vm::previewSelectedGaps,
                onPreviewAfterCuts = vm::previewAfterCuts,
                onExportWav = { vm.exportAudio("mix_wav") },
                onExportM4a = { vm.exportAudio("mix_m4a") },
                onExportVocalsOnly = { vm.exportAudio("vocals_wav") },
                onExportInstrumentalOnly = { vm.exportAudio("inst_wav") },
                onExportVocalsMp3 = { vm.exportRawStemMp3(vm.activeProject?.mp3VocalsPath, "vocals") },
                onExportInstrumentalMp3 = { vm.exportRawStemMp3(vm.activeProject?.mp3InstPath, "instrumental") },
                onExportExtraStem = vm::exportExtraStem,
                onExportVideo = vm::exportVideo,
                onShareLastExport = onShareLastExport
            )
        }
    }

    if (showSettings) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showSettings = false },
            sheetState = sheetState,
            containerColor = ConsoleBay
        ) {
            SettingsDeskSheet(
                config = vm.cloudConfig,
                testMessage = vm.cloudTestMessage,
                isTesting = vm.isTestingHealth,
                cacheSizeBytes = vm.cacheSizeBytes,
                cacheMessage = vm.cacheMessage,
                onSave = vm::updateCloudConfig,
                onTest = vm::testCloudHealth,
                onScanQr = onScanServerQr,
                onClearCache = vm::clearAppCache,
                onDone = { showSettings = false }
            )
        }
    }
}

@Composable
private fun NewDeskTab(
    padding: PaddingValues,
    vm: NaqiViewModel,
    serverReady: Boolean,
    onPickAudio: () -> Unit,
    onPickVideo: () -> Unit,
    onPickBatch: () -> Unit,
    onOpenSettings: () -> Unit,
    onStartSeparation: () -> Unit,
    onStartBatch: () -> Unit
) {
    val activePreset = vm.cloudConfig.preset
    val media = vm.importedMedia
    val haptics = LocalHapticFeedback.current

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
    ) {
        LazyColumn(
            modifier = Modifier.weight(1f),
            contentPadding = PaddingValues(vertical = 0.dp)
        ) {
            // 1. Open Asymmetric Patch Bay Import Zone
            item {
                Column(modifier = Modifier.fillMaxWidth()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(142.dp)
                            .background(ConsoleBay)
                            .clickable(onClick = onPickAudio)
                    ) {
                        // Machined corner reticle marks
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val pad = 16.dp.toPx()
                            val arm = 14.dp.toPx()
                            val c = HairlineRule
                            val sw = 1.5.dp.toPx()
                            drawLine(c, Offset(pad, pad), Offset(pad + arm, pad), sw)
                            drawLine(c, Offset(pad, pad), Offset(pad, pad + arm), sw)
                            drawLine(c, Offset(size.width - pad, pad), Offset(size.width - pad - arm, pad), sw)
                            drawLine(c, Offset(size.width - pad, pad), Offset(size.width - pad, pad + arm), sw)
                            drawLine(c, Offset(pad, size.height - pad), Offset(pad + arm, size.height - pad), sw)
                            drawLine(c, Offset(pad, size.height - pad), Offset(pad, size.height - pad - arm), sw)
                            drawLine(c, Offset(size.width - pad, size.height - pad), Offset(size.width - pad - arm, size.height - pad), sw)
                            drawLine(c, Offset(size.width - pad, size.height - pad), Offset(size.width - pad, size.height - pad - arm), sw)
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 32.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            PatchWaveformGlyph(modifier = Modifier.size(48.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    if (media != null && !media.hasVideoTrack) "تم تحميل الملف" else "استيراد صوت",
                                    style = MaterialTheme.typography.titleMedium
                                )
                                Text(
                                    if (media != null && !media.hasVideoTrack) media.displayName else "MP3 • WAV • FLAC • M4A",
                                    style = if (media != null) MaterialTheme.typography.bodySmall else MonoReadoutStyle,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = HairlineRule, thickness = 1.dp)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .background(ConsoleWell)
                    ) {
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable(onClick = onPickVideo),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Outlined.VideoFile, null, tint = StemBrass, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("فيديو", style = MaterialTheme.typography.labelMedium)
                        }
                        Box(modifier = Modifier.width(1.dp).fillMaxHeight().background(HairlineRule))
                        Row(
                            modifier = Modifier
                                .weight(1f)
                                .fillMaxHeight()
                                .clickable(onClick = onPickBatch),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.Center
                        ) {
                            Icon(Icons.Outlined.QueueMusic, null, tint = StemSage, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("دفعة متعددة", style = MaterialTheme.typography.labelMedium)
                        }
                    }
                    HorizontalDivider(color = HairlineRule, thickness = 1.dp)
                }
            }

            if (vm.isImporting) {
                item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = SignalVermilion, trackColor = HairlineRule) }
            }
            if (!vm.importError.isNullOrBlank()) {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(Icons.Outlined.ErrorOutline, null, tint = SignalVermilion, modifier = Modifier.size(18.dp))
                        Text(vm.importError!!, color = SignalVermilion, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // 2. Loaded File / Trim OR Batch List
            if (vm.batchItems.isNotEmpty()) {
                item {
                    Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("دفعة جاهزة (${vm.batchItems.size})", style = MaterialTheme.typography.titleMedium)
                            if (!vm.separationState.isRunning) {
                                TextButton(onClick = vm::clearBatch) { Text("مسح", color = SignalVermilion) }
                            }
                        }
                        vm.batchItems.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp)
                            ) {
                                val dotColor = when (item.status) {
                                    BatchStatus.DONE -> StemSage
                                    BatchStatus.FAILED -> SignalVermilion
                                    BatchStatus.RUNNING -> StemBrass
                                    BatchStatus.PENDING -> InkPewter
                                }
                                LedIndicator(active = item.status != BatchStatus.PENDING, activeColor = dotColor)
                                Text(item.displayName, style = MaterialTheme.typography.bodySmall, color = InkBone, maxLines = 1, modifier = Modifier.weight(1f))
                            }
                            HorizontalDivider(color = HairlineRule.copy(alpha = 0.5f), thickness = 1.dp)
                        }
                    }
                }
            } else if (media != null) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(
                                if (media.hasVideoTrack) Icons.Outlined.VideoFile else Icons.Outlined.AudioFile,
                                null, tint = StemBrass, modifier = Modifier.size(18.dp)
                            )
                            Text(media.displayName, style = MaterialTheme.typography.bodyMedium, maxLines = 1, modifier = Modifier.weight(1f))
                            Text(formatDuration(media.durationMs), style = MonoReadoutBrightStyle)
                        }
                        if (media.durationMs > 2000L) {
                            val maxMs = media.durationMs.toFloat()
                            val s = vm.trimStartMs.toFloat().coerceIn(0f, maxMs)
                            val e = vm.trimEndMs.toFloat().coerceIn(s, maxMs)
                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                                RangeSlider(
                                    value = s..e,
                                    onValueChange = { vm.updateTrim(it.start.toLong(), it.endInclusive.toLong()) },
                                    valueRange = 0f..maxMs,
                                    colors = SliderDefaults.colors(
                                        thumbColor = InkBone,
                                        activeTrackColor = SignalVermilion,
                                        inactiveTrackColor = HairlineRule
                                    )
                                )
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text(formatDuration(s.toLong()), style = MonoReadoutStyle)
                                    Text(formatDuration(e.toLong()), style = MonoReadoutStyle)
                                }
                            }
                        }
                    }
                    HorizontalDivider(color = HairlineRule, thickness = 1.dp)
                }
            }

            // 3. Ruled Preset List (NO FilterChip wall!)
            item {
                Text(
                    "وضع المعالجة",
                    style = MaterialTheme.typography.bodySmall,
                    color = InkPewter,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
            items(CloudPreset.entries) { preset ->
                val sel = activePreset == preset
                Column {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(if (sel) ConsoleBay else DeskObsidian)
                            .clickable {
                                haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                vm.updateCloudConfig(vm.cloudConfig.copy(selectedPresetId = preset.id))
                            }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .width(3.dp)
                                .height(22.dp)
                                .background(if (sel) SignalVermilion else Color.Transparent)
                        )
                        Spacer(Modifier.width(13.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(preset.label, style = MaterialTheme.typography.titleMedium, color = if (sel) InkBone else InkPewter)
                            Text(preset.hint, style = MaterialTheme.typography.bodySmall)
                        }
                        if (sel) {
                            Icon(Icons.Outlined.Check, null, tint = SignalVermilion, modifier = Modifier.size(18.dp))
                        }
                        Spacer(Modifier.width(16.dp))
                    }
                    HorizontalDivider(color = HairlineRule.copy(alpha = 0.6f), thickness = 1.dp)
                }
            }

            if (activePreset == CloudPreset.STANDARD) {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(ConsoleWell)
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(36.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(DeskObsidian)
                                .border(1.dp, HairlineRule, RoundedCornerShape(6.dp))
                                .padding(2.dp)
                        ) {
                            CloudConfig.supportedModels.forEach { m ->
                                val sel = vm.cloudConfig.selectedModelId == m.id
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxHeight()
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(if (sel) ConsoleElevated else Color.Transparent)
                                        .clickable { vm.updateCloudConfig(vm.cloudConfig.copy(selectedModelId = m.id)) },
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(m.label, style = MaterialTheme.typography.labelMedium, color = if (sel) InkBone else InkPewter, maxLines = 1)
                                }
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("إزالة الصدى (De-Reverb)", style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = vm.cloudConfig.applyDereverb,
                                onCheckedChange = { vm.updateCloudConfig(vm.cloudConfig.copy(applyDereverb = it)) },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = InkBone,
                                    checkedTrackColor = SignalVermilion,
                                    uncheckedThumbColor = InkPewter,
                                    uncheckedTrackColor = DeskObsidian,
                                    uncheckedBorderColor = HairlineRule
                                )
                            )
                        }
                    }
                    HorizontalDivider(color = HairlineRule, thickness = 1.dp)
                }
            }

            // 4. Server Quality 3-Segment Hardware Rail
            item {
                Column(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("جودة الإخراج والتنزيل", style = MaterialTheme.typography.bodySmall, color = InkPewter)
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(38.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(ConsoleWell)
                            .border(1.dp, HairlineRule, RoundedCornerShape(6.dp))
                            .padding(2.dp)
                    ) {
                        CloudQuality.entries.forEach { q ->
                            val sel = vm.cloudConfig.selectedQualityId == q.id
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(if (sel) ConsoleElevated else Color.Transparent)
                                    .clickable { vm.updateCloudConfig(vm.cloudConfig.copy(selectedQualityId = q.id)) },
                                contentAlignment = Alignment.Center
                            ) {
                                Text(q.label, style = MaterialTheme.typography.labelMedium, color = if (sel) InkBone else InkPewter)
                            }
                        }
                    }
                }
            }
        }

        // 5. Docked Bottom Action Bar
        HorizontalDivider(color = HairlineRule, thickness = 1.dp)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(ConsoleWell)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (vm.separationState.isRunning) {
                LinearProgressIndicator(
                    progress = { vm.separationState.progress.coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                    color = SignalVermilion,
                    trackColor = HairlineRule
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(vm.separationState.statusText, style = MaterialTheme.typography.bodySmall, color = InkBone, modifier = Modifier.weight(1f))
                    TextButton(onClick = { if (vm.batchItems.isNotEmpty()) vm.cancelBatch() else vm.cancelActiveCloudJob() }) {
                        Icon(Icons.Outlined.Close, null, tint = SignalVermilion, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("إلغاء", color = SignalVermilion)
                    }
                }
            } else {
                if (!serverReady && (media != null || vm.batchItems.isNotEmpty())) {
                    OutlinedButton(
                        onClick = onOpenSettings,
                        modifier = Modifier.fillMaxWidth().height(44.dp),
                        border = BorderStroke(1.dp, StemBrass),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Icon(Icons.Outlined.QrCodeScanner, null, tint = StemBrass, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("امسح QR من Kaggle للربط", color = StemBrass)
                    }
                }
                if (vm.batchItems.isNotEmpty()) {
                    Button(
                        onClick = onStartBatch,
                        enabled = serverReady,
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SignalVermilion, disabledContainerColor = ConsoleElevated),
                        shape = RoundedCornerShape(6.dp)
                    ) {
                        Text("ابدأ الدفعة (${vm.batchItems.size})", fontWeight = FontWeight.SemiBold)
                    }
                } else {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                        Button(
                            onClick = onStartSeparation,
                            enabled = media != null && serverReady,
                            modifier = Modifier.weight(1f).height(50.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = SignalVermilion, disabledContainerColor = ConsoleElevated),
                            shape = RoundedCornerShape(6.dp)
                        ) {
                            Text("ابدأ الفصل", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        }
                        if (media != null) {
                            OutlinedButton(
                                onClick = vm::startJumpcutOnly,
                                modifier = Modifier.height(50.dp),
                                border = BorderStroke(1.dp, HairlineRule),
                                shape = RoundedCornerShape(6.dp)
                            ) {
                                Icon(Icons.Outlined.ContentCut, "بدون سيرفر", tint = InkBone, modifier = Modifier.size(18.dp))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LibraryTracklistTab(
    padding: PaddingValues,
    projects: List<StudioProject>,
    projectSizes: Map<String, Long>,
    projectThumbs: Map<String, FloatArray>,
    onOpenProject: (StudioProject) -> Unit,
    onRenameProject: (StudioProject, String) -> Unit,
    onDeleteProject: (StudioProject) -> Unit,
    onGoToNew: () -> Unit
) {
    var renamingProject by remember { mutableStateOf<StudioProject?>(null) }
    var renameText by remember { mutableStateOf("") }

    if (projects.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            PatchWaveformGlyph(modifier = Modifier.size(56.dp))
            Spacer(Modifier.height(14.dp))
            Text("المكتبة فاضية", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(4.dp))
            Text("كل مشاريعك المفصولة بتتحفظ هنا محلياً", style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(16.dp))
            OutlinedButton(onClick = onGoToNew, border = BorderStroke(1.dp, HairlineRule), shape = RoundedCornerShape(6.dp)) {
                Text("استيراد ملف", color = InkBone)
            }
        }
        return
    }

    val totalBytes = projectSizes.values.sum()

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("المشاريع (${projects.size})", style = MaterialTheme.typography.bodySmall, color = InkPewter)
                Text(AudioGainUtils.formatSizeMb(totalBytes), style = MonoReadoutBrightStyle)
            }
            HorizontalDivider(color = HairlineRule, thickness = 1.dp)
        }
        items(projects, key = { it.id }) { proj ->
            var menuOpen by remember { mutableStateOf(false) }
            val sizeBytes = projectSizes[proj.id] ?: 0L
            val badge = when {
                proj.isJumpcutOnly -> "Jumpcut"
                proj.presetId != CloudPreset.STANDARD.id -> CloudPreset.fromId(proj.presetId).label
                else -> proj.modelId
            }
            Column {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenProject(proj) }
                        .padding(start = 16.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    // Mini waveform thumbnail from binary peak cache
                    Box(
                        modifier = Modifier
                            .width(68.dp)
                            .height(34.dp)
                            .clip(RoundedCornerShape(4.dp))
                            .background(ConsoleBay)
                            .border(1.dp, HairlineRule, RoundedCornerShape(4.dp))
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        MiniTrackWaveform(
                            peaks = projectThumbs[proj.id] ?: FloatArray(0),
                            modifier = Modifier.fillMaxSize()
                        )
                    }

                    Column(modifier = Modifier.weight(1f)) {
                        Text(proj.title, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(badge, style = MaterialTheme.typography.bodySmall)
                            if (sizeBytes > 0L) {
                                Text(AudioGainUtils.formatSizeMb(sizeBytes), style = MonoReadoutStyle)
                            }
                        }
                    }

                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Outlined.MoreVert, "خيارات", tint = InkPewter)
                        }
                        DropdownMenu(
                            expanded = menuOpen,
                            onDismissRequest = { menuOpen = false },
                            containerColor = ConsoleElevated
                        ) {
                            DropdownMenuItem(
                                text = { Text("إعادة تسمية", color = InkBone) },
                                onClick = { menuOpen = false; renamingProject = proj; renameText = proj.title }
                            )
                            DropdownMenuItem(
                                text = { Text("حذف", color = SignalVermilion) },
                                onClick = { menuOpen = false; onDeleteProject(proj) }
                            )
                        }
                    }
                }
                HorizontalDivider(color = HairlineRule.copy(alpha = 0.6f), thickness = 1.dp)
            }
        }
    }

    renamingProject?.let { proj ->
        AlertDialog(
            onDismissRequest = { renamingProject = null },
            containerColor = ConsoleBay,
            title = { Text("إعادة تسمية") },
            text = {
                OutlinedTextField(
                    value = renameText,
                    onValueChange = { renameText = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            },
            confirmButton = {
                TextButton(onClick = { onRenameProject(proj, renameText); renamingProject = null }) {
                    Text("حفظ", color = SignalVermilion)
                }
            },
            dismissButton = {
                TextButton(onClick = { renamingProject = null }) { Text("إلغاء", color = InkPewter) }
            }
        )
    }
}

@Composable
private fun SettingsDeskSheet(
    config: CloudConfig,
    testMessage: String?,
    isTesting: Boolean,
    cacheSizeBytes: Long,
    cacheMessage: String?,
    onSave: (CloudConfig) -> Unit,
    onTest: () -> Unit,
    onScanQr: () -> Unit,
    onClearCache: () -> Unit,
    onDone: () -> Unit
) {
    var url by remember(config.serverUrl) { mutableStateOf(config.serverUrl) }
    var token by remember(config.apiToken) { mutableStateOf(config.apiToken) }
    val isPlainHttp = url.trim().startsWith("http://", ignoreCase = true)

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp)
            .padding(bottom = 28.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("إعدادات السيرفر", style = MaterialTheme.typography.headlineSmall)

        Button(
            onClick = onScanQr,
            modifier = Modifier.fillMaxWidth().height(48.dp),
            colors = ButtonDefaults.buttonColors(containerColor = SignalVermilionDim),
            border = BorderStroke(1.dp, SignalVermilion),
            shape = RoundedCornerShape(6.dp)
        ) {
            Icon(Icons.Outlined.QrCodeScanner, null, tint = SignalVermilion, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text("مسح QR Code من Kaggle", color = InkBone, fontWeight = FontWeight.SemiBold)
        }

        OutlinedTextField(
            value = url,
            onValueChange = { url = it; onSave(config.copy(serverUrl = it, apiToken = token)) },
            label = { Text("Server URL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (isPlainHttp) {
            Text(
                "تنبيه: Android 9+ يمنع روابط http:// العامة. استخدم https:// (مثل trycloudflare.com).",
                style = MaterialTheme.typography.bodySmall,
                color = StemBrass
            )
        }
        OutlinedTextField(
            value = token,
            onValueChange = { token = it; onSave(config.copy(serverUrl = url, apiToken = it)) },
            label = { Text("API Token") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = onTest,
                enabled = !isTesting,
                modifier = Modifier.weight(1f).height(44.dp),
                border = BorderStroke(1.dp, HairlineRule),
                shape = RoundedCornerShape(6.dp)
            ) {
                if (isTesting) {
                    CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = InkBone)
                } else {
                    Text("اختبار", color = InkBone)
                }
            }
            Button(
                onClick = onDone,
                modifier = Modifier.weight(1f).height(44.dp),
                colors = ButtonDefaults.buttonColors(containerColor = SignalVermilion),
                shape = RoundedCornerShape(6.dp)
            ) { Text("حفظ", fontWeight = FontWeight.SemiBold) }
        }

        if (!testMessage.isNullOrBlank()) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                val ok = testMessage.startsWith("متصل")
                LedIndicator(active = true, activeColor = if (ok) StemSage else SignalVermilion)
                Text(testMessage, style = MaterialTheme.typography.bodySmall, color = if (ok) StemSage else SignalVermilion)
            }
        }

        HorizontalDivider(color = HairlineRule, thickness = 1.dp)
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                cacheMessage ?: "الكاش المؤقت: ${AudioGainUtils.formatSizeMb(cacheSizeBytes)}",
                style = MonoReadoutStyle
            )
            TextButton(onClick = onClearCache) {
                Icon(Icons.Outlined.CleaningServices, null, modifier = Modifier.size(15.dp), tint = StemBrass)
                Spacer(Modifier.width(4.dp))
                Text("تنظيف الكاش", color = StemBrass)
            }
        }
        Text(
            "نقي ستوديو ${BuildConfig.VERSION_NAME} • بدون إعلانات أو تتبع • تُحفظ بياناتك محلياً فقط.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

private fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "00:00"
    val totalSeconds = durationMs / 1000L
    return "%02d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}
