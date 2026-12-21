package com.naqistudio.app.ui.home

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AudioFile
import androidx.compose.material.icons.outlined.AutoFixHigh
import androidx.compose.material.icons.outlined.Cloud
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Memory
import androidx.compose.material.icons.outlined.OfflineBolt
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Stop
import androidx.compose.material.icons.outlined.VerifiedUser
import androidx.compose.material.icons.outlined.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.naqistudio.app.R
import com.naqistudio.app.core.audio.AudioImportMetadata
import com.naqistudio.app.core.audio.MixerState
import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.cloud.CloudConfig
import com.naqistudio.app.ml.model.ModelRole
import com.naqistudio.app.ml.model.ModelSpec
import com.naqistudio.app.ml.model.PinnedModelRegistry
import com.naqistudio.app.ml.ort.OrtProviderChoice
import com.naqistudio.app.ml.ort.SeparationPreset
import com.naqistudio.app.ml.vad.GapDetectorConfig
import com.naqistudio.app.ml.vad.KeepSegment
import com.naqistudio.app.service.SeparationUiState
import com.naqistudio.app.ui.studio.StudioScreen
import com.naqistudio.app.ui.theme.StudioAccent
import com.naqistudio.app.ui.theme.StudioAccentMuted
import com.naqistudio.app.ui.theme.StudioAmber
import com.naqistudio.app.ui.theme.StudioBg
import com.naqistudio.app.ui.theme.StudioOutline
import com.naqistudio.app.ui.theme.StudioRed
import com.naqistudio.app.ui.theme.StudioSurface
import com.naqistudio.app.ui.theme.StudioSurfaceVariant
import com.naqistudio.app.ui.theme.StudioTextSecondary

data class LocalOnnxInspection(
    val fileName: String,
    val localPath: String,
    val sha256: String,
    val sizeBytes: Long,
    val matchedSpec: ModelSpec?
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
    localOnnxResult: LocalOnnxInspection?,
    sileroVadPath: String?,
    onnxError: String?,
    isHashingOnnx: Boolean,
    preferredProvider: OrtProviderChoice,
    onSelectProvider: (OrtProviderChoice) -> Unit,
    separationPreset: SeparationPreset,
    onSelectPreset: (SeparationPreset) -> Unit,
    useCloudMode: Boolean,
    onToggleCloudMode: (Boolean) -> Unit,
    cloudConfig: CloudConfig,
    onCloudConfigChange: (CloudConfig) -> Unit,
    cloudTestMessage: String?,
    onTestCloudHealth: () -> Unit,
    separationState: SeparationUiState,
    savedProjects: List<StudioProject>,
    activeProject: StudioProject?,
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
    isStudioBusy: Boolean,
    onPickAudio: () -> Unit,
    onPickVideo: () -> Unit,
    onImportLocalOnnx: () -> Unit,
    onImportSileroVad: () -> Unit,
    onStartSeparation: () -> Unit,
    onCancelSeparation: () -> Unit,
    onOpenProject: (StudioProject) -> Unit,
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
    onExportVideoStreamCopy: () -> Unit,
    onShareLastExport: () -> Unit
) {
    Scaffold(
        containerColor = StudioBg,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(containerColor = StudioBg),
                title = {
                    Column {
                        Text(
                            text = stringResource(R.string.app_name),
                            style = MaterialTheme.typography.headlineSmall
                        )
                        Text(
                            text = stringResource(R.string.offline_badge),
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioAccent
                        )
                    }
                }
            )
        },
        bottomBar = {
            NavigationBar(containerColor = StudioSurface) {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { onSelectTab(0) },
                    icon = { Icon(Icons.Outlined.AudioFile, contentDescription = null) },
                    label = { Text("الرئيسية") }
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { onSelectTab(1) },
                    icon = { Icon(Icons.Outlined.GraphicEq, contentDescription = null) },
                    label = { Text("الاستوديو") }
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { onSelectTab(2) },
                    icon = { Icon(Icons.Outlined.Memory, contentDescription = null) },
                    label = { Text("الموديلات") }
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { onSelectTab(3) },
                    icon = { Icon(Icons.Outlined.Info, contentDescription = null) },
                    label = { Text("الخطة") }
                )
            }
        }
    ) { padding ->
        when (selectedTab) {
            0 -> HomeTab(
                padding = padding,
                importedMedia = importedMedia,
                importError = importError,
                isImporting = isImporting,
                trimStartMs = trimStartMs,
                trimEndMs = trimEndMs,
                onTrimChange = onTrimChange,
                localOnnxResult = localOnnxResult,
                preferredProvider = preferredProvider,
                onSelectProvider = onSelectProvider,
                separationPreset = separationPreset,
                onSelectPreset = onSelectPreset,
                useCloudMode = useCloudMode,
                onToggleCloudMode = onToggleCloudMode,
                cloudConfig = cloudConfig,
                onCloudConfigChange = onCloudConfigChange,
                cloudTestMessage = cloudTestMessage,
                onTestCloudHealth = onTestCloudHealth,
                separationState = separationState,
                savedProjects = savedProjects,
                onPickAudio = onPickAudio,
                onPickVideo = onPickVideo,
                onGoModels = { onSelectTab(2) },
                onStartSeparation = onStartSeparation,
                onCancelSeparation = onCancelSeparation,
                onOpenProject = onOpenProject
            )
            1 -> StudioScreen(
                padding = padding,
                project = activeProject,
                waveformPeaks = waveformPeaks,
                durationMs = durationMs,
                positionMs = positionMs,
                isPlaying = isPlaying,
                mixerState = mixerState,
                segments = segments,
                gapConfig = gapConfig,
                sileroVadReady = !sileroVadPath.isNullOrBlank(),
                canUndo = canUndo,
                canRedo = canRedo,
                exportMessage = exportMessage,
                canShareLastExport = canShareLastExport,
                isBusy = isStudioBusy,
                onTogglePlay = onTogglePlay,
                onSeekMs = onSeekMs,
                onMixerChange = onMixerChange,
                onGapConfigChange = onGapConfigChange,
                onAnalyzeGaps = onAnalyzeGaps,
                onTapSegmentIndex = onTapSegmentIndex,
                onUndo = onUndo,
                onRedo = onRedo,
                onPreviewSelectedGaps = onPreviewSelectedGaps,
                onExportWav = onExportWav,
                onExportM4a = onExportM4a,
                onExportVocalsOnly = onExportVocalsOnly,
                onExportInstrumentalOnly = onExportInstrumentalOnly,
                onExportVideoStreamCopy = onExportVideoStreamCopy,
                onShareLastExport = onShareLastExport
            )
            2 -> ModelsTab(
                padding = padding,
                localOnnxResult = localOnnxResult,
                sileroVadPath = sileroVadPath,
                onnxError = onnxError,
                isHashingOnnx = isHashingOnnx,
                onImportLocalOnnx = onImportLocalOnnx,
                onImportSileroVad = onImportSileroVad
            )
            else -> InfoTab(padding = padding)
        }
    }
}

@Composable
private fun HomeTab(
    padding: PaddingValues,
    importedMedia: AudioImportMetadata?,
    importError: String?,
    isImporting: Boolean,
    trimStartMs: Long,
    trimEndMs: Long,
    onTrimChange: (Long, Long) -> Unit,
    localOnnxResult: LocalOnnxInspection?,
    preferredProvider: OrtProviderChoice,
    onSelectProvider: (OrtProviderChoice) -> Unit,
    separationPreset: SeparationPreset,
    onSelectPreset: (SeparationPreset) -> Unit,
    useCloudMode: Boolean,
    onToggleCloudMode: (Boolean) -> Unit,
    cloudConfig: CloudConfig,
    onCloudConfigChange: (CloudConfig) -> Unit,
    cloudTestMessage: String?,
    onTestCloudHealth: () -> Unit,
    separationState: SeparationUiState,
    savedProjects: List<StudioProject>,
    onPickAudio: () -> Unit,
    onPickVideo: () -> Unit,
    onGoModels: () -> Unit,
    onStartSeparation: () -> Unit,
    onCancelSeparation: () -> Unit,
    onOpenProject: (StudioProject) -> Unit
) {
    val canStart = importedMedia != null && !separationState.isRunning && (
        if (useCloudMode) {
            cloudConfig.isConfigured && cloudConfig.apiToken.isNotBlank()
        } else {
            localOnnxResult?.matchedSpec != null
        }
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = StudioAccentMuted),
                border = BorderStroke(1.dp, StudioAccent.copy(alpha = 0.35f)),
                shape = RoundedCornerShape(16.dp)
            ) {
                Row(
                    modifier = Modifier.padding(16.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Outlined.OfflineBolt,
                        contentDescription = null,
                        tint = StudioAccent,
                        modifier = Modifier.size(28.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column {
                        Text(
                            text = "نقي ستوديو — جاهز للتشغيل",
                            style = MaterialTheme.typography.titleMedium,
                            color = StudioAccent
                        )
                        Text(
                            text = if (localOnnxResult?.matchedSpec != null) {
                                "الموديل النشط: ${localOnnxResult.matchedSpec.displayName} (SHA-256 مطابق)"
                            } else {
                                "استورد ملف .onnx (Inst_HQ_5 / Voc_FT / Kim_Vocal_2) من تبويب الموديلات لبدء الفصل."
                            },
                            style = MaterialTheme.typography.bodySmall
                        )
                    }
                }
            }
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Button(
                    onClick = onPickAudio,
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = StudioAccent),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.AudioFile, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text("استيراد صوت", fontWeight = FontWeight.Bold)
                }

                OutlinedButton(
                    onClick = onPickVideo,
                    modifier = Modifier
                        .weight(1f)
                        .height(54.dp),
                    border = BorderStroke(1.dp, StudioOutline),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Icon(Icons.Outlined.VideoFile, contentDescription = null, tint = StudioAccent)
                    Spacer(Modifier.width(8.dp))
                    Text("استيراد فيديو", color = MaterialTheme.colorScheme.onBackground)
                }
            }
        }

        if (isImporting) {
            item {
                Text("جاري قراءة بيانات الملف...", style = MaterialTheme.typography.bodyMedium, color = StudioAccent)
            }
        }

        if (!importError.isNullOrBlank()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(1.dp, StudioRed)
                ) {
                    Text(
                        text = "تنبيه: $importError",
                        color = StudioRed,
                        modifier = Modifier.padding(14.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        if (importedMedia != null) {
            item { MediaMetadataCard(importedMedia) }
            if (importedMedia.durationMs > 2000L) {
                item {
                    val maxMs = importedMedia.durationMs.toFloat()
                    val curStart = trimStartMs.toFloat().coerceIn(0f, maxMs)
                    val curEnd = trimEndMs.toFloat().coerceIn(curStart, maxMs)
                    Card(
                        colors = CardDefaults.cardColors(containerColor = StudioSurface),
                        border = BorderStroke(1.dp, StudioOutline),
                        shape = RoundedCornerShape(16.dp)
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("قص مبدئي قبل الفصل (اختياري — Trim)", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "من ${formatDuration(curStart.toLong())} إلى ${formatDuration(curEnd.toLong())} (المدة: ${formatDuration((curEnd - curStart).toLong())})",
                                style = MaterialTheme.typography.bodySmall,
                                color = StudioAccent
                            )
                            RangeSlider(
                                value = curStart..curEnd,
                                onValueChange = { range ->
                                    onTrimChange(range.start.toLong(), range.endInclusive.toLong())
                                },
                                valueRange = 0f..maxMs
                            )
                        }
                    }
                }
            }
        }

        // Hybrid Mode Switch (Offline on-device vs BYO Cloud GPU) + Run Separation CTA
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = StudioSurface),
                border = BorderStroke(1.dp, StudioOutline),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("وضع الفصل (Hybrid)", style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(
                            selected = !useCloudMode,
                            onClick = { onToggleCloudMode(false) },
                            label = { Text("Offline (الموبايل)") }
                        )
                        FilterChip(
                            selected = useCloudMode,
                            onClick = { onToggleCloudMode(true) },
                            leadingIcon = { Icon(Icons.Outlined.Cloud, null, modifier = Modifier.size(18.dp)) },
                            label = { Text("Online (GPU سحابي)") }
                        )
                    }

                    if (!useCloudMode) {
                        Text("محرك التشغيل (MediaTek — NNAPI يفعّل FP16)", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OrtProviderChoice.entries.forEach { ep ->
                                FilterChip(
                                    selected = preferredProvider == ep,
                                    onClick = { onSelectProvider(ep) },
                                    label = { Text(if (ep == OrtProviderChoice.NNAPI) "NNAPI FP16" else ep.name) }
                                )
                            }
                        }

                        Text("السرعة مقابل الجودة (Chunk Overlap)", style = MaterialTheme.typography.bodySmall)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            SeparationPreset.entries.forEach { p ->
                                FilterChip(
                                    selected = separationPreset == p,
                                    onClick = { onSelectPreset(p) },
                                    label = { Text(p.labelAr) }
                                )
                            }
                        }

                        if (localOnnxResult?.matchedSpec == null) {
                            OutlinedButton(
                                onClick = onGoModels,
                                modifier = Modifier.fillMaxWidth(),
                                border = BorderStroke(1.dp, StudioAmber)
                            ) {
                                Icon(Icons.Outlined.Memory, null, tint = StudioAmber)
                                Spacer(Modifier.width(6.dp))
                                Text("تجهيز موديل .onnx أولاً", color = StudioAmber)
                            }
                        }
                    } else {
                        Text(
                            text = "أدخل رابط سيرفرك المجاني (Modal / Kaggle) — الـ Token يُحفظ على موبايلك فقط ولا يُضمَّن داخل التطبيق.",
                            style = MaterialTheme.typography.bodySmall,
                            color = StudioTextSecondary
                        )
                        OutlinedTextField(
                            value = cloudConfig.serverUrl,
                            onValueChange = { onCloudConfigChange(cloudConfig.copy(serverUrl = it)) },
                            label = { Text("Server URL (https://...modal.run)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        OutlinedTextField(
                            value = cloudConfig.apiToken,
                            onValueChange = { onCloudConfigChange(cloudConfig.copy(apiToken = it)) },
                            label = { Text("API Token السري") },
                            visualTransformation = PasswordVisualTransformation(),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Text("الموديل السحابي", style = MaterialTheme.typography.bodySmall)
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            CloudConfig.supportedModels.forEach { m ->
                                FilterChip(
                                    selected = cloudConfig.selectedModelId == m.id,
                                    onClick = { onCloudConfigChange(cloudConfig.copy(selectedModelId = m.id)) },
                                    label = { Text("${m.label} — ${m.description}") }
                                )
                            }
                        }
                        OutlinedButton(
                            onClick = onTestCloudHealth,
                            modifier = Modifier.fillMaxWidth(),
                            border = BorderStroke(1.dp, StudioAccent)
                        ) {
                            Text("اختبار الاتصال بالسيرفر (/health)", color = StudioAccent)
                        }
                        if (!cloudTestMessage.isNullOrBlank()) {
                            Text(cloudTestMessage, style = MaterialTheme.typography.bodySmall, color = StudioAccent)
                        }
                    }

                    if (separationState.isRunning) {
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
                            Text(separationState.statusText, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                            if (!useCloudMode) {
                                OutlinedButton(onClick = onCancelSeparation, border = BorderStroke(1.dp, StudioRed)) {
                                    Icon(Icons.Outlined.Stop, null, tint = StudioRed)
                                    Spacer(Modifier.width(4.dp))
                                    Text("إيقاف وحفظ", color = StudioRed)
                                }
                            }
                        }
                    } else {
                        Button(
                            onClick = onStartSeparation,
                            enabled = canStart,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(52.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = StudioAccent),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(if (useCloudMode) Icons.Outlined.Cloud else Icons.Outlined.AutoFixHigh, contentDescription = null)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = if (useCloudMode) "تشغيل الفصل السحابي" else "تشغيل الفصل (Offline)",
                                fontWeight = FontWeight.Bold
                            )
                        }
                        if (separationState.statusText.isNotBlank()) {
                            Text(separationState.statusText, style = MaterialTheme.typography.bodySmall, color = StudioAccent)
                        }
                    }
                }
            }
        }

        if (savedProjects.isNotEmpty()) {
            item {
                Text("المشاريع المحفوظة", style = MaterialTheme.typography.titleMedium)
            }
            items(savedProjects, key = { it.id }) { proj ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onOpenProject(proj) },
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(1.dp, StudioOutline),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(14.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Outlined.PlayArrow, null, tint = StudioAccent)
                        Spacer(Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(proj.title, style = MaterialTheme.typography.bodyMedium)
                            Text("الموديل: ${proj.modelId}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }

        item { DeviceSpecCard() }
    }
}

@Composable
private fun MediaMetadataCard(media: AudioImportMetadata) {
    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, StudioOutline),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(text = media.displayName, style = MaterialTheme.typography.titleMedium)
            MetaRow("النوع", media.mimeType)
            MetaRow("المدة", formatDuration(media.durationMs))
            MetaRow("معدل العينة (Sample Rate)", media.sampleRateHz?.let { "$it Hz" } ?: "غير معروف")
            MetaRow("القنوات", media.channelCount?.toString() ?: "غير معروف")
            MetaRow("مسار فيديو", if (media.hasVideoTrack) "نعم (Stream Copy متاح)" else "لا (صوت فقط)")
            MetaRow("الحجم", if (media.sizeBytes >= 0) "%.2f MB".format(media.sizeBytes / 1048576.0) else "غير متاح")
        }
    }
}

@Composable
private fun DeviceSpecCard() {
    val abis = Build.SUPPORTED_ABIS.joinToString(", ")
    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, StudioOutline),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("معلومات الجهاز", style = MaterialTheme.typography.titleMedium)
            MetaRow("إصدار أندرويد", "Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
            MetaRow("الموديل", "${Build.MANUFACTURER} ${Build.MODEL}")
            MetaRow("المعمارية (ABI)", abis)
        }
    }
}

@Composable
private fun ModelsTab(
    padding: PaddingValues,
    localOnnxResult: LocalOnnxInspection?,
    sileroVadPath: String?,
    onnxError: String?,
    isHashingOnnx: Boolean,
    onImportLocalOnnx: () -> Unit,
    onImportSileroVad: () -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            OutlinedButton(
                onClick = onImportLocalOnnx,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(50.dp),
                border = BorderStroke(1.dp, StudioAccent),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Outlined.FolderOpen, contentDescription = null, tint = StudioAccent)
                Spacer(Modifier.width(8.dp))
                Text("استيراد موديل فصل .onnx والتحقق بـ SHA-256", color = StudioAccent)
            }
        }

        item {
            OutlinedButton(
                onClick = onImportSileroVad,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                border = BorderStroke(1.dp, if (!sileroVadPath.isNullOrBlank()) StudioAccent else StudioOutline),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Outlined.Memory, contentDescription = null, tint = if (!sileroVadPath.isNullOrBlank()) StudioAccent else StudioTextSecondary)
                Spacer(Modifier.width(8.dp))
                Text(
                    text = if (!sileroVadPath.isNullOrBlank()) "✅ Silero VAD جاهز (كلام / فيديو)" else "استيراد silero_vad.onnx (اختياري لوضع الكلام)",
                    color = if (!sileroVadPath.isNullOrBlank()) StudioAccent else MaterialTheme.colorScheme.onBackground
                )
            }
        }

        if (isHashingOnnx) {
            item {
                Text(
                    "جاري نسخ الملف وحساب SHA-256 بالتدفق...",
                    style = MaterialTheme.typography.bodySmall,
                    color = StudioAccent
                )
            }
        }

        if (!onnxError.isNullOrBlank()) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioSurface),
                    border = BorderStroke(1.dp, StudioRed)
                ) {
                    Text(
                        text = "تعذّر فحص ملف ONNX: $onnxError",
                        color = StudioRed,
                        modifier = Modifier.padding(14.dp),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        if (localOnnxResult != null) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = StudioSurfaceVariant),
                    border = BorderStroke(1.dp, if (localOnnxResult.matchedSpec != null) StudioAccent else StudioAmber),
                    shape = RoundedCornerShape(14.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Text(
                            text = localOnnxResult.matchedSpec?.let { "✅ مطابق للموديل: ${it.displayName}" }
                                ?: "⚠️ ملف غير مسجل ببصمة SHA-256 معروفة",
                            style = MaterialTheme.typography.titleMedium,
                            color = if (localOnnxResult.matchedSpec != null) StudioAccent else StudioAmber
                        )
                        MetaRow("الملف", localOnnxResult.fileName)
                        MetaRow("الحجم", "%.2f MB".format(localOnnxResult.sizeBytes / 1048576.0))
                        Text(
                            text = localOnnxResult.sha256,
                            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace)
                        )
                    }
                }
            }
        }

        items(PinnedModelRegistry.catalog, key = { it.id }) { spec ->
            ModelSpecCard(spec)
        }
    }
}

@Composable
private fun ModelSpecCard(spec: ModelSpec) {
    val roleLabel = when (spec.role) {
        ModelRole.VOCAL_SEPARATION -> "فصل صوت / موسيقى"
        ModelRole.SPEECH_ENHANCEMENT -> "تحسين كلام فقط (ليس فصل موسيقى)"
        ModelRole.VAD -> "كشف كلام (VAD)"
    }
    val badgeColor = when {
        spec.role == ModelRole.SPEECH_ENHANCEMENT -> StudioAmber
        spec.isExperimental -> StudioAmber
        spec.licenseVerified -> StudioAccent
        else -> StudioTextSecondary
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = StudioSurface),
        border = BorderStroke(1.dp, StudioOutline),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(spec.displayName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                Surface(color = badgeColor.copy(alpha = 0.16f), shape = RoundedCornerShape(8.dp)) {
                    Text(
                        text = spec.precision.name,
                        color = badgeColor,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                    )
                }
            }
            Text(roleLabel, style = MaterialTheme.typography.bodySmall, color = badgeColor)
            MetaRow("Sample Rate", "${spec.sampleRate} Hz")
            spec.nFft?.let { MetaRow("n_fft / dim_f / dim_t", "$it / ${spec.dimF} / ${spec.chunkFrames}") }
            MetaRow("Compensate", "${spec.compensate}")
            MetaRow("SHA-256", spec.sha256?.take(16)?.plus("…") ?: "غير مثبّت بعد")
            MetaRow("الترخيص", if (spec.licenseVerified) "✅ ${spec.license}" else "⚠️ ${spec.license}")
            if (spec.notes.isNotBlank()) {
                Text(spec.notes, style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}

@Composable
private fun InfoTab(padding: PaddingValues) {
    val phases = listOf(
        "Phase 0 — التحقق من موديلات UVR5 + اختبار 20ث" to "مكتمل ✅",
        "Phase 1 — واجهة Dark Studio + أيقونة + APK" to "مكتمل ✅",
        "Phase 2 — KissFFT (BSD-3) + ProcessingService + Resume" to "مكتمل ✅",
        "Phase 3 — Mixer + A/B + MediaStore + Share + Stems" to "مكتمل ✅",
        "Phase 4 — Smart Gap Remover + Silero VAD + معاينة متتابعة" to "مكتمل ✅",
        "Phase 5 — MP4 Stream Copy (القص الدقيق مؤجل)" to "الأساس جاهز",
        "Phase 6 — HTDemucs / Ensemble تجريبي / GTCRN" to "مؤجل",
        "Phase 7 — قياسات MediaTek الفعلية والنشر" to "التالي بعد الـ APK"
    )

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(padding)
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(vertical = 12.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = StudioSurface),
                border = BorderStroke(1.dp, StudioOutline),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Outlined.VerifiedUser, contentDescription = null, tint = StudioAccent)
                        Spacer(Modifier.width(8.dp))
                        Text("التراخيص الأساسية", style = MaterialTheme.typography.titleMedium)
                    }
                    MetaRow("KissFFT 131.2.0", "BSD-3-Clause (ليس MIT)")
                    MetaRow("ONNX Runtime Android", "MIT")
                    MetaRow("Silero VAD", "MIT")
                    MetaRow("AndroidX / Compose / Kotlin", "Apache-2.0")
                }
            }
        }

        items(phases) { (title, status) ->
            Card(
                colors = CardDefaults.cardColors(containerColor = StudioSurface),
                border = BorderStroke(1.dp, StudioOutline),
                shape = RoundedCornerShape(12.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text(status, style = MaterialTheme.typography.labelMedium, color = StudioAccent)
                }
            }
        }
    }
}

@Composable
private fun MetaRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, style = MaterialTheme.typography.bodySmall)
        Spacer(Modifier.width(12.dp))
        Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onBackground)
    }
}

private fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "غير معروف"
    val totalSeconds = durationMs / 1000L
    return "%02d:%02d".format(totalSeconds / 60L, totalSeconds % 60L)
}
