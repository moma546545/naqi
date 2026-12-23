package com.naqistudio.app.ui.home

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CleaningServices
import androidx.compose.material.icons.outlined.ContentCut
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.ErrorOutline
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.QrCodeScanner
import androidx.compose.material.icons.outlined.QueueMusic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.naqistudio.app.BuildConfig
import com.naqistudio.app.R
import com.naqistudio.app.core.audio.AudioGainUtils
import com.naqistudio.app.core.audio.AudioImportMetadata
import com.naqistudio.app.core.audio.MixerState
import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.cloud.CloudConfig
import com.naqistudio.app.ml.cloud.CloudPreset
import com.naqistudio.app.ml.cloud.CloudQuality
import com.naqistudio.app.ml.vad.GapDetectorConfig
import com.naqistudio.app.ml.vad.KeepSegment
import com.naqistudio.app.ui.studio.StudioScreen
import com.naqistudio.app.ui.theme.StudioAccent
import com.naqistudio.app.ui.theme.StudioAccentMuted
import com.naqistudio.app.ui.theme.StudioAmber
import com.naqistudio.app.ui.theme.StudioBg
import com.naqistudio.app.ui.theme.StudioOutline
import com.naqistudio.app.ui.theme.StudioRed
import com.naqistudio.app.ui.theme.StudioSurface
import com.naqistudio.app.ui.theme.StudioTextSecondary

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
    selectedTab: Int,
    onSelectTab: (Int) -> Unit,
    importedMedia: AudioImportMetadata?,
    importError: String?,
    isImporting: Boolean,
    trimStartMs: Long,
    trimEndMs: Long,
    onTrimChange: (Long, Long) -> Unit,
    batchItems: List<BatchQueueItem>,
    onPickBatch: () -> Unit,
    onClearBatch: () -> Unit,
    onStartBatch: () -> Unit,
    onCancelBatch: () -> Unit,
    cloudConfig: CloudConfig,
    onCloudConfigChange: (CloudConfig) -> Unit,
    cloudTestMessage: String?,
    onTestCloudHealth: () -> Unit,
    onScanServerQr: () -> Unit,
    cacheSizeBytes: Long,
    cacheMessage: String?,
    onClearCache: () -> Unit,
    onRefreshStorage: () -> Unit,
    separationState: SeparationUiState,
    savedProjects: List<StudioProject>,
    projectSizes: Map<String, Long>,
    activeProject: StudioProject?,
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
    isStudioBusy: Boolean,
    onPickAudio: () -> Unit,
    onPickVideo: () -> Unit,
    onStartSeparation: () -> Unit,
    onStartJumpcutOnly: () -> Unit,
    onOpenProject: (StudioProject) -> Unit,
    onRenameProject: (StudioProject, String) -> Unit,
    onDeleteProject: (StudioProject) -> Unit,
    onTogglePlay: () -> Unit,
    onSeekMs: (Long) -> Unit,
    onMixerChange: (MixerState) -> Unit,
    onGapConfigChange: (GapDetectorConfig) -> Unit,
    onMasteringToggle: (Boolean) -> Unit,
    onAnalyzeGaps: () -> Unit,
    onTapSegmentIndex: (Int) -> Unit,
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
    var showSettings by remember { mutableStateOf(false) }
    val serverReady = cloudConfig.isConfigured && cloudConfig.apiToken.isNotBlank()

    Scaffold(
        containerColor = StudioBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = StudioBg),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.headlineSmall)
                        Surface(
                            onClick = { onRefreshStorage(); showSettings = true },
                            color = if (serverReady) StudioAccentMuted else StudioAmber.copy(alpha = 0.16f),
                            shape = RoundedCornerShape(999.dp)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(7.dp)
                                        .clip(CircleShape)
                                        .background(if (serverReady) StudioAccent else StudioAmber)
                                )
                                Text(
                                    text = if (serverReady) "جاهز" else "السيرفر",
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (serverReady) StudioAccent else StudioAmber
                                )
                            }
                        }
                    }
                },
                actions = {
                    IconButton(onClick = { onRefreshStorage(); showSettings = true }) {
                        Icon(Icons.Outlined.Settings, contentDescription = "الإعدادات")
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = StudioSurface) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { onSelectTab(0) },
                    icon = { Icon(Icons.Outlined.AutoFixHigh, null) },
                    label = { Text("جديد") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { onRefreshStorage(); onSelectTab(1) },
                    icon = { Icon(Icons.Outlined.LibraryMusic, null) },
                    label = { Text("المكتبة") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { onSelectTab(2) },
                    icon = { Icon(Icons.Outlined.GraphicEq, null) },
                    label = { Text("الاستوديو") }
                )
            }
        }
    ) { padding ->
        when (selectedTab) {
            0 -> NewSeparationTab(
                padding = padding,
                importedMedia = importedMedia,
                importError = importError,
                isImporting = isImporting,
                trimStartMs = trimStartMs,
                trimEndMs = trimEndMs,
                onTrimChange = onTrimChange,
                batchItems = batchItems,
                onPickBatch = onPickBatch,
                onClearBatch = onClearBatch,
                onStartBatch = onStartBatch,
                onCancelBatch = onCancelBatch,
                cloudConfig = cloudConfig,
                serverReady = serverReady,
                onCloudConfigChange = onCloudConfigChange,
                separationState = separationState,
                onPickAudio = onPickAudio,
                onPickVideo = onPickVideo,
                onOpenSettings = { onRefreshStorage(); showSettings = true },
                onStartSeparation = onStartSeparation,
                onStartJumpcutOnly = onStartJumpcutOnly
            )
            1 -> LibraryTab(
                padding = padding,
                projects = savedProjects,
                projectSizes = projectSizes,
                onOpenProject = onOpenProject,
                onRenameProject = onRenameProject,
                onDeleteProject = onDeleteProject
            )
            else -> StudioScreen(
                padding = padding,
                project = activeProject,
                vocalsPeaks = vocalsPeaks,
                instrumentalPeaks = instrumentalPeaks,
                durationMs = durationMs,
                positionMs = positionMs,
                isPlaying = isPlaying,
                mixerState = mixerState,
                segments = segments,
                gapConfig = gapConfig,
                masteringEnabled = masteringEnabled,
                canUndo = canUndo,
                canRedo = canRedo,
                exportMessage = exportMessage,
                canShareLastExport = canShareLastExport,
                isBusy = isStudioBusy,
                onTogglePlay = onTogglePlay,
                onSeekMs = onSeekMs,
                onMixerChange = onMixerChange,
                onGapConfigChange = onGapConfigChange,
                onMasteringToggle = onMasteringToggle,
                onAnalyzeGaps = onAnalyzeGaps,
                onTapSegmentIndex = onTapSegmentIndex,
                onUndo = onUndo,
                onRedo = onRedo,
                onPreviewSelectedGaps = onPreviewSelectedGaps,
                onPreviewAfterCuts = onPreviewAfterCuts,
                onExportWav = onExportWav,
                onExportM4a = onExportM4a,
                onExportVocalsOnly = onExportVocalsOnly,
                onExportInstrumentalOnly = onExportInstrumentalOnly,
                onExportVocalsMp3 = onExportVocalsMp3,
                onExportInstrumentalMp3 = onExportInstrumentalMp3,
                onExportExtraStem = onExportExtraStem,
                onExportVideo = onExportVideo,
                onShareLastExport = onShareLastExport
            )
        }
    }

    if (showSettings) {
        val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(
            onDismissRequest = { showSettings = false },
            sheetState = sheetState,
            containerColor = StudioSurface
        ) {
            SettingsSheetContent(
                config = cloudConfig,
                testMessage = cloudTestMessage,
                cacheSizeBytes = cacheSizeBytes,
                cacheMessage = cacheMessage,
                onSave = onCloudConfigChange,
                onTest = onTestCloudHealth,
                onScanQr = onScanServerQr,
                onClearCache = onClearCache,
                onDone = { showSettings = false }
            )
        }
    }
}

@Composable
private fun NewSeparationTab(
    padding: PaddingValues,
    importedMedia: AudioImportMetadata?,
    importError: String?,
    isImporting: Boolean,
    trimStartMs: Long,
    trimEndMs: Long,
    onTrimChange: (Long, Long) -> Unit,
    batchItems: List<BatchQueueItem>,
    onPickBatch: () -> Unit,
    onClearBatch: () -> Unit,
    onStartBatch: () -> Unit,
    onCancelBatch: () -> Unit,
    cloudConfig: CloudConfig,
    serverReady: Boolean,
    onCloudConfigChange: (CloudConfig) -> Unit,
    separationState: SeparationUiState,
    onPickAudio: () -> Unit,
    onPickVideo: () -> Unit,
    onOpenSettings: () -> Unit,
    onStartSeparation: () -> Unit,
    onStartJumpcutOnly: () -> Unit
) {
    val activePreset = cloudConfig.preset

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ImportTile(Modifier.weight(1f), Icons.Outlined.AudioFile, "صوت", onPickAudio)
                ImportTile(Modifier.weight(1f), Icons.Outlined.VideoFile, "فيديو", onPickVideo)
                ImportTile(Modifier.weight(1f), Icons.Outlined.QueueMusic, "دفعة", onPickBatch)
            }
        }

        if (isImporting) {
            item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = StudioAccent) }
        }
        if (!importError.isNullOrBlank()) {
            item { Text(importError, color = StudioRed, style = MaterialTheme.typography.bodySmall) }
        }

        if (batchItems.isNotEmpty()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(1.dp, StudioOutline),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("دفعة (${batchItems.size})", style = MaterialTheme.typography.titleMedium)
                            if (!separationState.isRunning) {
                                TextButton(onClick = onClearBatch) { Text("مسح", color = StudioRed) }
                            }
                        }
                        batchItems.forEach { item ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                when (item.status) {
                                    BatchStatus.DONE -> Icon(Icons.Outlined.CheckCircle, null, tint = StudioAccent, modifier = Modifier.size(18.dp))
                                    BatchStatus.FAILED -> Icon(Icons.Outlined.ErrorOutline, null, tint = StudioRed, modifier = Modifier.size(18.dp))
                                    BatchStatus.RUNNING -> Icon(Icons.Outlined.AutoFixHigh, null, tint = StudioAmber, modifier = Modifier.size(18.dp))
                                    BatchStatus.PENDING -> Icon(Icons.Outlined.AudioFile, null, tint = StudioTextSecondary, modifier = Modifier.size(18.dp))
                                }
                                Text(item.displayName, style = MaterialTheme.typography.bodySmall, maxLines = 1, modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        } else if (importedMedia != null) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(1.dp, StudioOutline),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(
                                if (importedMedia.hasVideoTrack) Icons.Outlined.VideoFile else Icons.Outlined.AudioFile,
                                null, tint = StudioAccent
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(importedMedia.displayName, style = MaterialTheme.typography.titleMedium, maxLines = 1)
                                Text(formatDuration(importedMedia.durationMs), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (importedMedia.durationMs > 2000L) {
                            val maxMs = importedMedia.durationMs.toFloat()
                            val s = trimStartMs.toFloat().coerceIn(0f, maxMs)
                            val e = trimEndMs.toFloat().coerceIn(s, maxMs)
                            RangeSlider(
                                value = s..e,
                                onValueChange = { onTrimChange(it.start.toLong(), it.endInclusive.toLong()) },
                                valueRange = 0f..maxMs
                            )
                            Text("${formatDuration(s.toLong())} → ${formatDuration(e.toLong())}", style = MaterialTheme.typography.bodySmall, color = StudioAccent)
                        }
                    }
                }
            }
        }

        // One-Tap Presets + Model + Server Quality selector
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = StudioSurface),
                border = BorderStroke(1.dp, StudioOutline),
                shape = RoundedCornerShape(20.dp)
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("الوضع", style = MaterialTheme.typography.labelMedium, color = StudioTextSecondary)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(CloudPreset.entries) { preset ->
                            FilterChip(
                                selected = activePreset == preset,
                                onClick = { onCloudConfigChange(cloudConfig.copy(selectedPresetId = preset.id)) },
                                label = { Text(preset.label, maxLines = 1) }
                            )
                        }
                    }

                    if (activePreset == CloudPreset.STANDARD) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            CloudConfig.supportedModels.forEach { m ->
                                FilterChip(
                                    selected = cloudConfig.selectedModelId == m.id,
                                    onClick = { onCloudConfigChange(cloudConfig.copy(selectedModelId = m.id)) },
                                    label = { Text(m.label, maxLines = 1) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("إزالة الصدى (De-Reverb)", style = MaterialTheme.typography.bodyMedium)
                            Switch(
                                checked = cloudConfig.applyDereverb,
                                onCheckedChange = { onCloudConfigChange(cloudConfig.copy(applyDereverb = it)) }
                            )
                        }
                    } else {
                        Text(activePreset.hint, style = MaterialTheme.typography.bodySmall, color = StudioAccent)
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        CloudQuality.entries.forEach { q ->
                            FilterChip(
                                selected = cloudConfig.selectedQualityId == q.id,
                                onClick = { onCloudConfigChange(cloudConfig.copy(selectedQualityId = q.id)) },
                                label = { Text(q.label, maxLines = 1) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        if (!serverReady && (batchItems.isNotEmpty() || importedMedia != null)) {
            item {
                OutlinedButton(
                    onClick = onOpenSettings,
                    modifier = Modifier.fillMaxWidth().height(48.dp),
                    border = BorderStroke(1.dp, StudioAmber),
                    shape = RoundedCornerShape(16.dp)
                ) {
                    Icon(Icons.Outlined.QrCodeScanner, null, tint = StudioAmber, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("اربط السيرفر (QR أو رابط)", color = StudioAmber)
                }
            }
        }

        item {
            if (separationState.isRunning) {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioAccentMuted),
                    shape = RoundedCornerShape(20.dp)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        LinearProgressIndicator(
                            progress = { separationState.progress.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth(),
                            color = StudioAccent
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(separationState.statusText, style = MaterialTheme.typography.bodyMedium, color = StudioAccent, modifier = Modifier.weight(1f))
                            if (batchItems.isNotEmpty()) {
                                TextButton(onClick = onCancelBatch) { Text("إيقاف", color = StudioRed) }
                            }
                        }
                    }
                }
            } else if (batchItems.isNotEmpty()) {
                Button(
                    onClick = onStartBatch,
                    enabled = serverReady,
                    modifier = Modifier.fillMaxWidth().height(56.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = StudioAccent),
                    shape = RoundedCornerShape(18.dp)
                ) {
                    Icon(Icons.Outlined.QueueMusic, null)
                    Spacer(Modifier.width(8.dp))
                    Text("ابدأ الدفعة (${batchItems.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onStartSeparation,
                        enabled = importedMedia != null && serverReady,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = StudioAccent),
                        shape = RoundedCornerShape(18.dp)
                    ) {
                        Icon(Icons.Outlined.AutoFixHigh, null)
                        Spacer(Modifier.width(8.dp))
                        Text("ابدأ الفصل", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    }
                    if (importedMedia != null) {
                        OutlinedButton(
                            onClick = onStartJumpcutOnly,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            border = BorderStroke(1.dp, StudioOutline),
                            shape = RoundedCornerShape(16.dp)
                        ) {
                            Icon(Icons.Outlined.ContentCut, null, tint = StudioAccent, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("شيل السكاتات فقط (بدون سيرفر)")
                        }
                    }
                }
            }
            if (!separationState.isRunning && separationState.statusText.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(separationState.statusText, style = MaterialTheme.typography.bodySmall, color = StudioTextSecondary)
            }
        }
    }
}

@Composable
private fun ImportTile(modifier: Modifier, icon: ImageVector, title: String, onClick: () -> Unit) {
    Card(
        modifier = modifier.height(98.dp).clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, StudioAccent.copy(alpha = 0.35f)),
        shape = RoundedCornerShape(20.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(icon, null, tint = StudioAccent, modifier = Modifier.size(28.dp))
            Spacer(Modifier.height(6.dp))
            Text(title, style = MaterialTheme.typography.labelMedium)
        }
    }
}

@Composable
private fun LibraryTab(
    padding: PaddingValues,
    projects: List<StudioProject>,
    projectSizes: Map<String, Long>,
    onOpenProject: (StudioProject) -> Unit,
    onRenameProject: (StudioProject, String) -> Unit,
    onDeleteProject: (StudioProject) -> Unit
) {
    var renamingProject by remember { mutableStateOf<StudioProject?>(null) }
    var renameText by remember { mutableStateOf("") }

    if (projects.isEmpty()) {
        Column(
            modifier = Modifier.fillMaxSize().padding(padding),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Icon(Icons.Outlined.LibraryMusic, null, tint = StudioTextSecondary, modifier = Modifier.size(52.dp))
            Spacer(Modifier.height(10.dp))
            Text("لا توجد مشاريع بعد", style = MaterialTheme.typography.titleMedium)
        }
        return
    }

    val totalBytes = projectSizes.values.sum()

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            Text(
                "${projects.size} مشاريع • ${AudioGainUtils.formatSizeMb(totalBytes)}",
                style = MaterialTheme.typography.bodySmall,
                color = StudioTextSecondary
            )
        }
        items(projects, key = { it.id }) { proj ->
            val sizeBytes = projectSizes[proj.id] ?: 0L
            val badge = when {
                proj.isJumpcutOnly -> "Auto-Jumpcut"
                proj.presetId != CloudPreset.STANDARD.id -> CloudPreset.fromId(proj.presetId).label
                else -> proj.modelId
            }
            Card(
                modifier = Modifier.fillMaxWidth().clickable { onOpenProject(proj) },
                colors = CardDefaults.cardColors(containerColor = StudioSurface),
                border = BorderStroke(1.dp, StudioOutline),
                shape = RoundedCornerShape(18.dp)
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        if (proj.isJumpcutOnly) Icons.Outlined.ContentCut else Icons.Outlined.PlayArrow,
                        null, tint = StudioAccent
                    )
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(proj.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1)
                        Text(
                            if (sizeBytes > 0L) "$badge • ${AudioGainUtils.formatSizeMb(sizeBytes)}" else badge,
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                    IconButton(onClick = { renamingProject = proj; renameText = proj.title }) {
                        Icon(Icons.Outlined.Edit, "تسمية")
                    }
                    IconButton(onClick = { onDeleteProject(proj) }) {
                        Icon(Icons.Outlined.Delete, "حذف", tint = StudioRed)
                    }
                }
            }
        }
    }

    renamingProject?.let { proj ->
        AlertDialog(
            onDismissRequest = { renamingProject = null },
            containerColor = StudioSurface,
            title = { Text("إعادة تسمية") },
            text = { OutlinedTextField(renameText, { renameText = it }, singleLine = true, modifier = Modifier.fillMaxWidth()) },
            confirmButton = {
                TextButton(onClick = { onRenameProject(proj, renameText); renamingProject = null }) { Text("حفظ", color = StudioAccent) }
            },
            dismissButton = {
                TextButton(onClick = { renamingProject = null }) { Text("إلغاء") }
            }
        )
    }
}

@Composable
private fun SettingsSheetContent(
    config: CloudConfig,
    testMessage: String?,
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
            colors = ButtonDefaults.buttonColors(containerColor = StudioAccentMuted),
            border = BorderStroke(1.dp, StudioAccent),
            shape = RoundedCornerShape(14.dp)
        ) {
            Icon(Icons.Outlined.QrCodeScanner, null, tint = StudioAccent)
            Spacer(Modifier.width(8.dp))
            Text("مسح QR Code من Kaggle", color = StudioAccent, fontWeight = FontWeight.Bold)
        }

        OutlinedTextField(
            value = url,
            onValueChange = { url = it; onSave(config.copy(serverUrl = it, apiToken = token)) },
            label = { Text("Server URL") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = token,
            onValueChange = { token = it; onSave(config.copy(serverUrl = url, apiToken = it)) },
            label = { Text("API Token") },
            visualTransformation = PasswordVisualTransformation(),
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            OutlinedButton(
                onClick = onTest,
                modifier = Modifier.weight(1f),
                border = BorderStroke(1.dp, StudioAccent),
                shape = RoundedCornerShape(14.dp)
            ) { Text("اختبار", color = StudioAccent) }
            Button(
                onClick = onDone,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(containerColor = StudioAccent),
                shape = RoundedCornerShape(14.dp)
            ) { Text("حفظ", fontWeight = FontWeight.Bold) }
        }
        if (!testMessage.isNullOrBlank()) {
            Text(testMessage, style = MaterialTheme.typography.bodySmall, color = StudioAccent)
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                cacheMessage ?: "الكاش المؤقت: ${AudioGainUtils.formatSizeMb(cacheSizeBytes)}",
                style = MaterialTheme.typography.bodySmall
            )
            TextButton(onClick = onClearCache) {
                Icon(Icons.Outlined.CleaningServices, null, modifier = Modifier.size(16.dp), tint = StudioAmber)
                Spacer(Modifier.width(4.dp))
                Text("تنظيف الكاش", color = StudioAmber)
            }
        }

        Text(
            "نقي ستوديو ${BuildConfig.VERSION_NAME} • بدون إعلانات أو تتبع • تُحفظ بياناتك على جهازك فقط.",
            style = MaterialTheme.typography.bodySmall
        )
    }
}

private fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "00:00"
    val totalSeconds = durationMs / 1000L
    return "%02d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}
