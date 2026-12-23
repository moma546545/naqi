package com.naqistudio.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.naqistudio.app.core.audio.AacM4aExporter
import com.naqistudio.app.core.audio.AudioDecodeHelper
import com.naqistudio.app.core.audio.AudioGainUtils
import com.naqistudio.app.core.audio.AudioImportMetadata
import com.naqistudio.app.core.audio.AudioImporter
import com.naqistudio.app.core.audio.ExportedMediaResult
import com.naqistudio.app.core.audio.MediaDecoder
import com.naqistudio.app.core.audio.MixerState
import com.naqistudio.app.core.audio.MultiTrackPlayer
import com.naqistudio.app.core.audio.PublicExporter
import com.naqistudio.app.core.audio.WavWriter
import com.naqistudio.app.core.audio.WaveformExtractor
import com.naqistudio.app.core.video.VideoAudioReplacer
import com.naqistudio.app.core.video.VideoSegmentCutter
import com.naqistudio.app.data.ProjectStore
import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.cloud.ActiveCloudJob
import com.naqistudio.app.ml.cloud.ActiveJobStore
import com.naqistudio.app.ml.cloud.CloudConfig
import com.naqistudio.app.ml.cloud.CloudConfigStore
import com.naqistudio.app.ml.cloud.CloudPreset
import com.naqistudio.app.ml.cloud.CloudSeparatorClient
import com.naqistudio.app.ml.cloud.JobWatchWorker
import com.naqistudio.app.ml.vad.GapDetectionMode
import com.naqistudio.app.ml.vad.GapDetectorConfig
import com.naqistudio.app.ml.vad.GapHistory
import com.naqistudio.app.ml.vad.GapRemoverEngine
import com.naqistudio.app.ml.vad.KeepSegment
import com.naqistudio.app.ui.home.BatchQueueItem
import com.naqistudio.app.ui.home.BatchStatus
import com.naqistudio.app.ui.home.MainScreen
import com.naqistudio.app.ui.home.SeparationUiState
import com.naqistudio.app.ui.theme.NaqiStudioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : ComponentActivity() {

    private lateinit var projectStore: ProjectStore
    private lateinit var cloudConfigStore: CloudConfigStore
    private lateinit var activeJobStore: ActiveJobStore

    private var selectedTab by mutableIntStateOf(0)
    private var importedMedia by mutableStateOf<AudioImportMetadata?>(null)
    private var importError by mutableStateOf<String?>(null)
    private var isImporting by mutableStateOf(false)
    private var trimStartMs by mutableLongStateOf(0L)
    private var trimEndMs by mutableLongStateOf(0L)

    private var batchItems by mutableStateOf<List<BatchQueueItem>>(emptyList())
    private val cancelBatchFlag = AtomicBoolean(false)

    private var cloudConfig by mutableStateOf(CloudConfig())
    private var cloudTestMessage by mutableStateOf<String?>(null)
    private var cacheSizeBytes by mutableLongStateOf(0L)
    private var cacheMessage by mutableStateOf<String?>(null)
    private var separationState by mutableStateOf(SeparationUiState())

    private var savedProjects by mutableStateOf<List<StudioProject>>(emptyList())
    private var projectSizes by mutableStateOf<Map<String, Long>>(emptyMap())
    private var activeProject by mutableStateOf<StudioProject?>(null)
    private var vocalsPeaks by mutableStateOf(FloatArray(0))
    private var instrumentalPeaks by mutableStateOf(FloatArray(0))
    private var durationMs by mutableLongStateOf(0L)
    private var positionMs by mutableLongStateOf(0L)
    private var isPlaying by mutableStateOf(false)
    private var mixerState by mutableStateOf(MixerState())
    private var gapConfig by mutableStateOf(GapDetectorConfig())
    private var masteringEnabled by mutableStateOf(false)
    private val gapHistory = GapHistory(emptyList())
    private var segments by mutableStateOf<List<KeepSegment>>(emptyList())
    private var canUndo by mutableStateOf(false)
    private var canRedo by mutableStateOf(false)
    private var exportMessage by mutableStateOf<String?>(null)
    private var lastExport by mutableStateOf<ExportedMediaResult?>(null)
    private var isStudioBusy by mutableStateOf(false)

    private var player: MultiTrackPlayer? = null
    private var askedNotificationOnce = false

    private val notifPermLauncher = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }
    private val audioPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { batchItems = emptyList(); handleMediaUri(uri) }
    }
    private val videoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) { batchItems = emptyList(); handleMediaUri(uri) }
    }
    private val batchPicker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) loadBatchSelection(uris)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        projectStore = ProjectStore(File(filesDir, "projects"))
        cloudConfigStore = CloudConfigStore(this)
        activeJobStore = ActiveJobStore(this)
        cloudConfig = cloudConfigStore.load()
        refreshProjectsAndStorage()

        handleIncomingIntent(intent)

        setContent {
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                NaqiStudioTheme {
                    MainScreen(
                        selectedTab = selectedTab,
                        onSelectTab = { selectedTab = it },
                        importedMedia = importedMedia,
                        importError = importError,
                        isImporting = isImporting,
                        trimStartMs = trimStartMs,
                        trimEndMs = trimEndMs,
                        onTrimChange = { s, e -> trimStartMs = s; trimEndMs = e },
                        batchItems = batchItems,
                        onPickBatch = { batchPicker.launch(arrayOf("audio/*", "video/*")) },
                        onClearBatch = { batchItems = emptyList() },
                        onStartBatch = ::startBatchSeparation,
                        onCancelBatch = { cancelBatchFlag.set(true) },
                        cloudConfig = cloudConfig,
                        onCloudConfigChange = { cfg -> cloudConfig = cfg; cloudConfigStore.save(cfg) },
                        cloudTestMessage = cloudTestMessage,
                        onTestCloudHealth = ::testCloudHealth,
                        onScanServerQr = ::scanServerQr,
                        cacheSizeBytes = cacheSizeBytes,
                        cacheMessage = cacheMessage,
                        onClearCache = ::clearAppCache,
                        onRefreshStorage = ::refreshProjectsAndStorage,
                        separationState = separationState,
                        savedProjects = savedProjects,
                        projectSizes = projectSizes,
                        activeProject = activeProject,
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
                        canShareLastExport = lastExport != null,
                        isStudioBusy = isStudioBusy,
                        onPickAudio = { audioPicker.launch(arrayOf("audio/*")) },
                        onPickVideo = { videoPicker.launch(arrayOf("video/*")) },
                        onStartSeparation = ::startCloudSeparation,
                        onStartJumpcutOnly = ::startJumpcutOnly,
                        onOpenProject = ::openProjectInStudio,
                        onRenameProject = ::renameProject,
                        onDeleteProject = ::deleteProject,
                        onTogglePlay = ::togglePlayback,
                        onSeekMs = ::seekToMs,
                        onMixerChange = { state -> mixerState = state; player?.updateMixer(state) },
                        onGapConfigChange = { gapConfig = it },
                        onMasteringToggle = { masteringEnabled = it },
                        onAnalyzeGaps = ::analyzeGaps,
                        onTapSegmentIndex = ::toggleSegment,
                        onUndo = { syncGapHistory(gapHistory.undo()) },
                        onRedo = { syncGapHistory(gapHistory.redo()) },
                        onPreviewSelectedGaps = ::previewSelectedGaps,
                        onPreviewAfterCuts = ::previewAfterCuts,
                        onExportWav = { exportAudio("mix_wav") },
                        onExportM4a = { exportAudio("mix_m4a") },
                        onExportVocalsOnly = { exportAudio("vocals_wav") },
                        onExportInstrumentalOnly = { exportAudio("inst_wav") },
                        onExportVocalsMp3 = { exportRawStemMp3(activeProject?.mp3VocalsPath, "vocals") },
                        onExportInstrumentalMp3 = { exportRawStemMp3(activeProject?.mp3InstPath, "instrumental") },
                        onExportExtraStem = ::exportExtraStem,
                        onExportVideo = ::exportVideo,
                        onShareLastExport = ::shareLastExport
                    )
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        JobWatchWorker.cancel(this)
        refreshProjectsAndStorage()
        val pending = activeJobStore.load()
        if (pending != null && !separationState.isRunning) {
            resumeActiveCloudJob(pending)
        }
    }

    override fun onStop() {
        super.onStop()
        if (activeJobStore.load() != null) {
            JobWatchWorker.enqueue(this)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    override fun onDestroy() {
        cancelBatchFlag.set(true)
        player?.close()
        player = null
        super.onDestroy()
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        val openProjectId = intent.getStringExtra(JobWatchWorker.EXTRA_OPEN_PROJECT_ID)
        if (!openProjectId.isNullOrBlank()) {
            val found = savedProjects.firstOrNull { it.id == openProjectId }
                ?: projectStore.listAll().firstOrNull { it.id == openProjectId }
            if (found != null) {
                openProjectInStudio(found)
                return
            }
        }
        if (intent.action != Intent.ACTION_SEND) return
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (uri != null) { batchItems = emptyList(); handleMediaUri(uri) }
    }

    private fun refreshProjectsAndStorage() {
        lifecycleScope.launch {
            val (list, sizes, cache) = withContext(Dispatchers.IO) {
                val all = projectStore.listAll()
                val sz = all.associate { it.id to it.diskSizeBytes() }
                val c = AudioGainUtils.folderSizeBytes(cacheDir)
                Triple(all, sz, c)
            }
            savedProjects = list
            projectSizes = sizes
            cacheSizeBytes = cache
        }
    }

    private fun clearAppCache() {
        lifecycleScope.launch {
            val freed = withContext(Dispatchers.IO) { AudioGainUtils.clearDirectoryContents(cacheDir) }
            cacheSizeBytes = 0L
            cacheMessage = "تم تنظيف ${AudioGainUtils.formatSizeMb(freed)}"
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (askedNotificationOnce || Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            askedNotificationOnce = true
            notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun scanServerQr() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        val scanner = GmsBarcodeScanning.getClient(this, options)
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                val raw = barcode.rawValue.orEmpty()
                val pair = CloudConfig.parseQrPayload(raw)
                if (pair == null) {
                    cloudTestMessage = "الـ QR غير صالح — امسح الكود من Kaggle"
                } else {
                    val updated = cloudConfig.copy(serverUrl = pair.first, apiToken = pair.second)
                    cloudConfig = updated
                    cloudConfigStore.save(updated)
                    cloudTestMessage = "تم الربط بالـ QR — جاري الاختبار…"
                    testCloudHealth()
                }
            }
            .addOnFailureListener { e ->
                cloudTestMessage = "تعذّر مسح الـ QR: ${e.localizedMessage}"
            }
    }

    private fun handleMediaUri(uri: Uri) {
        isImporting = true
        importError = null
        lifecycleScope.launch {
            runCatching { AudioImporter.inspect(this@MainActivity, uri) }
                .onSuccess {
                    importedMedia = it
                    trimStartMs = 0L
                    trimEndMs = it.durationMs
                    selectedTab = 0
                }
                .onFailure { importError = it.localizedMessage ?: it.javaClass.simpleName }
            isImporting = false
        }
    }

    private fun loadBatchSelection(uris: List<Uri>) {
        isImporting = true
        importedMedia = null
        lifecycleScope.launch {
            val loaded = uris.mapNotNull { uri ->
                runCatching {
                    val meta = AudioImporter.inspect(this@MainActivity, uri)
                    BatchQueueItem(uriString = meta.uriString, displayName = meta.displayName)
                }.getOrNull()
            }
            batchItems = loaded
            isImporting = false
        }
    }

    private fun testCloudHealth() {
        cloudTestMessage = "جاري الاتصال…"
        lifecycleScope.launch {
            runCatching { CloudSeparatorClient.testHealth(cloudConfig.serverUrl) }
                .onSuccess { cloudTestMessage = it }
                .onFailure { cloudTestMessage = "فشل: ${it.localizedMessage}" }
        }
    }

    private fun startCloudSeparation() {
        val media = importedMedia ?: return
        val cfg = cloudConfig
        val isTrimmed = media.durationMs > 2000L && (trimStartMs > 0L || trimEndMs < media.durationMs - 200L)
        requestNotificationPermissionIfNeeded()

        separationState = SeparationUiState(isRunning = true, progress = 0.08f, statusText = "جاري التجهيز…")
        lifecycleScope.launch {
            runCatching {
                separateSingleMedia(
                    media = media,
                    cfg = cfg,
                    startMs = if (isTrimmed) trimStartMs else 0L,
                    endMs = if (isTrimmed) trimEndMs else null
                ) { status ->
                    separationState = SeparationUiState(isRunning = true, progress = 0.55f, statusText = status)
                }
            }.onSuccess { (project, elapsedMs) ->
                separationState = SeparationUiState(isRunning = false, progress = 1f, statusText = "تم في ${"%.1f".format(elapsedMs / 1000f)} ثانية")
                refreshProjectsAndStorage()
                openProjectInStudio(project)
            }.onFailure { err ->
                activeJobStore.clear()
                separationState = SeparationUiState(isRunning = false, statusText = "خطأ: ${err.localizedMessage ?: err.javaClass.simpleName}")
            }
        }
    }

    private fun resumeActiveCloudJob(active: ActiveCloudJob) {
        val cfg = cloudConfig
        if (!cfg.isConfigured || cfg.apiToken.isBlank()) return
        separationState = SeparationUiState(isRunning = true, progress = 0.5f, statusText = "استئناف المهمة «${active.title}»…")
        lifecycleScope.launch {
            runCatching {
                finalizeCloudJob(active, cfg) { status ->
                    separationState = SeparationUiState(isRunning = true, progress = 0.6f, statusText = status)
                }
            }.onSuccess { (project, elapsedMs) ->
                activeJobStore.clear()
                separationState = SeparationUiState(isRunning = false, progress = 1f, statusText = "تم في ${"%.1f".format(elapsedMs / 1000f)} ثانية")
                refreshProjectsAndStorage()
                openProjectInStudio(project)
            }.onFailure { err ->
                activeJobStore.clear()
                separationState = SeparationUiState(isRunning = false, statusText = "انتهت المهمة السابقة: ${err.localizedMessage}")
            }
        }
    }

    private fun startBatchSeparation() {
        if (batchItems.isEmpty()) return
        val cfg = cloudConfig
        requestNotificationPermissionIfNeeded()
        cancelBatchFlag.set(false)
        separationState = SeparationUiState(isRunning = true, progress = 0f, statusText = "بدء الدفعة…")

        lifecycleScope.launch {
            val total = batchItems.size
            var succeeded = 0
            for (i in batchItems.indices) {
                if (cancelBatchFlag.get()) break
                val item = batchItems[i]
                updateBatchItem(i, BatchStatus.RUNNING)
                separationState = SeparationUiState(
                    isRunning = true,
                    progress = i.toFloat() / total,
                    statusText = "${i + 1}/$total — ${item.displayName}"
                )
                runCatching {
                    val meta = AudioImporter.inspect(this@MainActivity, Uri.parse(item.uriString))
                    separateSingleMedia(meta, cfg, 0L, null) { status ->
                        separationState = separationState.copy(statusText = "${i + 1}/$total — $status")
                    }
                }.onSuccess {
                    succeeded++
                    updateBatchItem(i, BatchStatus.DONE)
                }.onFailure { err ->
                    activeJobStore.clear()
                    updateBatchItem(i, BatchStatus.FAILED, err.localizedMessage)
                }
            }
            refreshProjectsAndStorage()
            separationState = SeparationUiState(
                isRunning = false,
                progress = 1f,
                statusText = "اكتملت الدفعة: $succeeded/$total"
            )
            if (succeeded > 0) selectedTab = 1
        }
    }

    private fun updateBatchItem(index: Int, status: BatchStatus, error: String? = null) {
        val list = batchItems.toMutableList()
        if (index in list.indices) {
            list[index] = list[index].copy(status = status, error = error)
            batchItems = list
        }
    }

    private suspend fun separateSingleMedia(
        media: AudioImportMetadata,
        cfg: CloudConfig,
        startMs: Long,
        endMs: Long?,
        onStatus: (String) -> Unit
    ): Pair<StudioProject, Long> {
        val isTrimmed = endMs != null || startMs > 0L
        val projectId = "${media.displayName.hashCode()}_${cfg.selectedPresetId}_${cfg.selectedModelId}_${if (isTrimmed) "${startMs}_${endMs ?: "end"}" else "full"}"
        val workDir = File(filesDir, "jobs/$projectId").apply { mkdirs() }
        val origWav = File(workDir, "original.wav")

        val uploadFile: File
        val uploadFilename: String
        if (!media.hasVideoTrack && !isTrimmed) {
            onStatus("نسخ الملف للرفع السريع…")
            val ext = media.displayName.substringAfterLast('.', "").lowercase()
                .takeIf { it.isNotEmpty() && it.length <= 5 } ?: "mp3"
            val copied = File(workDir, "source.$ext")
            withContext(Dispatchers.IO) {
                contentResolver.openInputStream(Uri.parse(media.uriString))?.use { src ->
                    copied.outputStream().use { dst -> src.copyTo(dst, 64 * 1024) }
                } ?: error("تعذّر قراءة الملف.")
            }
            uploadFile = copied
            uploadFilename = "${safeStem(media.displayName)}.$ext"
        } else {
            val pcmFile = File(workDir, "input.f32")
            val decoded = MediaDecoder.decodeToFloatPcmFile(
                context = this,
                uri = Uri.parse(media.uriString),
                outputPcmFile = pcmFile,
                trimStartMs = startMs,
                trimEndMs = endMs
            ) { p ->
                onStatus("تجهيز الصوت: ${(p * 100).toInt()}%")
            }
            onStatus("تحويل الملف للرفع…")
            withContext(Dispatchers.IO) {
                AudioDecodeHelper.writeResampledWav(pcmFile, origWav, decoded.sampleRateHz, decoded.channels, 44100)
                pcmFile.delete()
            }
            uploadFile = origWav
            uploadFilename = "${safeStem(media.displayName)}.wav"
        }

        val remoteJobId = CloudSeparatorClient.submitJob(cfg, uploadFile, uploadFilename, onStatus)
        val active = ActiveCloudJob(
            jobId = remoteJobId,
            projectId = projectId,
            title = media.displayName,
            sourceUri = media.uriString,
            hasVideoTrack = media.hasVideoTrack,
            modelId = cfg.selectedModelId,
            presetId = cfg.selectedPresetId,
            qualityId = cfg.selectedQualityId,
            workDirPath = workDir.absolutePath,
            origWavPath = origWav.absolutePath,
            isTrimmed = isTrimmed,
            startedAtMs = System.currentTimeMillis()
        )
        activeJobStore.save(active)

        return finalizeCloudJob(active, cfg, onStatus).also {
            activeJobStore.clear()
        }
    }

    private suspend fun finalizeCloudJob(
        active: ActiveCloudJob,
        cfg: CloudConfig,
        onStatus: (String) -> Unit
    ): Pair<StudioProject, Long> {
        val workDir = File(active.workDirPath).apply { mkdirs() }
        val vocWav = File(workDir, "vocals.wav")
        val instWav = File(workDir, "instrumental.wav")
        val origWav = File(active.origWavPath)

        val res = CloudSeparatorClient.pollAndDownloadJob(
            serverUrl = cfg.serverUrl,
            apiToken = cfg.apiToken,
            jobId = active.jobId,
            workDir = workDir,
            startedAtMs = active.startedAtMs,
            onStatus = onStatus
        )

        val vocMp3 = AudioDecodeHelper.ensureWavStem(
            this, res.vocalsFile, vocWav, workDir, "voc_tmp.f32",
            keepRawMp3Path = File(workDir, "vocals_src.mp3"),
            onStatus = onStatus
        )
        val instMp3 = AudioDecodeHelper.ensureWavStem(
            this, res.instrumentalFile, instWav, workDir, "inst_tmp.f32",
            keepRawMp3Path = File(workDir, "instrumental_src.mp3"),
            onStatus = onStatus
        )

        val extraWavs = linkedMapOf<String, String>()
        val extraMp3s = linkedMapOf<String, String>()
        for ((stemKey, file) in res.extraStemFiles) {
            val targetWav = File(workDir, "$stemKey.wav")
            val savedMp3 = AudioDecodeHelper.ensureWavStem(
                this, file, targetWav, workDir, "${stemKey}_tmp.f32",
                keepRawMp3Path = File(workDir, "${stemKey}_src.mp3"),
                onStatus = onStatus
            )
            extraWavs[stemKey] = targetWav.absolutePath
            if (savedMp3 != null) extraMp3s[stemKey] = savedMp3.absolutePath
        }

        if (!origWav.exists()) {
            onStatus("تجهيز مقارنة الأصلي (A/B)…")
            runCatching {
                val pcmFile = File(workDir, "input.f32")
                val decoded = MediaDecoder.decodeToFloatPcmFile(this, Uri.parse(active.sourceUri), pcmFile)
                withContext(Dispatchers.IO) {
                    val vocSr = AudioGainUtils.readWavHeader(vocWav).sampleRateHz
                    AudioDecodeHelper.writeResampledWav(pcmFile, origWav, decoded.sampleRateHz, decoded.channels, vocSr)
                    pcmFile.delete()
                }
            }
        }

        val detected = if (active.presetId == CloudPreset.PODCAST.id) {
            onStatus("تحليل السكاتات تلقائياً…")
            val podcastCfg = GapDetectorConfig(mode = GapDetectionMode.SPEECH_VIDEO, minGapMs = 800L)
            gapConfig = podcastCfg
            withContext(Dispatchers.IO) {
                runCatching { GapRemoverEngine.analyzeDualStemsWav(vocWav, instWav, podcastCfg) }.getOrDefault(emptyList())
            }
        } else {
            emptyList()
        }

        val project = StudioProject(
            id = active.projectId,
            title = active.title,
            sourceUri = active.sourceUri,
            hasVideoTrack = active.hasVideoTrack && !active.isTrimmed,
            modelId = active.modelId,
            presetId = active.presetId,
            vocalsWavPath = vocWav.absolutePath,
            instrumentalWavPath = instWav.absolutePath,
            originalWavPath = origWav.takeIf { it.exists() }?.absolutePath,
            segments = detected,
            extraStems = extraWavs,
            mp3VocalsPath = vocMp3?.absolutePath,
            mp3InstPath = instMp3?.absolutePath,
            extraStemsMp3 = extraMp3s
        )
        withContext(Dispatchers.IO) { projectStore.save(project) }
        return project to res.elapsedMs
    }

    /** Standalone Auto-Jumpcut — removes silences directly on device without contacting the server. */
    private fun startJumpcutOnly() {
        val media = importedMedia ?: return
        val isTrimmed = media.durationMs > 2000L && (trimStartMs > 0L || trimEndMs < media.durationMs - 200L)
        val projectId = "${media.displayName.hashCode()}_jumpcut_${if (isTrimmed) "${trimStartMs}_${trimEndMs}" else "full"}"
        separationState = SeparationUiState(isRunning = true, progress = 0.2f, statusText = "جاري تجهيز الملف…")

        lifecycleScope.launch {
            runCatching {
                val workDir = File(filesDir, "jobs/$projectId").apply { mkdirs() }
                val pcmFile = File(workDir, "input.f32")
                val origWav = File(workDir, "original.wav")
                val silentWav = File(workDir, "instrumental.wav")

                val decoded = MediaDecoder.decodeToFloatPcmFile(
                    this@MainActivity, Uri.parse(media.uriString), pcmFile,
                    if (isTrimmed) trimStartMs else 0L,
                    if (isTrimmed) trimEndMs else null
                ) { p ->
                    separationState = SeparationUiState(isRunning = true, progress = p * 0.7f, statusText = "تجهيز الصوت: ${(p * 100).toInt()}%")
                }
                withContext(Dispatchers.IO) {
                    AudioDecodeHelper.writeResampledWav(pcmFile, origWav, decoded.sampleRateHz, decoded.channels, 44100)
                    pcmFile.delete()
                    val hdr = AudioGainUtils.readWavHeader(origWav)
                    WavWriter(silentWav, hdr.sampleRateHz, hdr.channels).use { writer ->
                        var rem = hdr.totalFrames
                        val zeros = FloatArray(16384 * hdr.channels)
                        while (rem > 0L) {
                            val chunk = minOf(16384L, rem).toInt()
                            writer.writeSamples(zeros, chunk * hdr.channels)
                            rem -= chunk
                        }
                    }
                }

                val cfg = GapDetectorConfig(mode = GapDetectionMode.SPEECH_VIDEO, minGapMs = 800L, useDualStemRatio = false)
                val detected = withContext(Dispatchers.IO) { GapRemoverEngine.analyzeVocalsWav(origWav, cfg) }
                val project = StudioProject(
                    id = projectId,
                    title = media.displayName,
                    sourceUri = media.uriString,
                    hasVideoTrack = media.hasVideoTrack && !isTrimmed,
                    modelId = "jumpcut",
                    presetId = "jumpcut",
                    vocalsWavPath = origWav.absolutePath,
                    instrumentalWavPath = silentWav.absolutePath,
                    originalWavPath = origWav.absolutePath,
                    segments = detected,
                    isJumpcutOnly = true
                )
                withContext(Dispatchers.IO) { projectStore.save(project) }
                gapConfig = cfg
                project
            }.onSuccess { project ->
                separationState = SeparationUiState(isRunning = false)
                refreshProjectsAndStorage()
                openProjectInStudio(project)
            }.onFailure { err ->
                separationState = SeparationUiState(isRunning = false, statusText = "خطأ: ${err.localizedMessage}")
            }
        }
    }

    private fun openProjectInStudio(project: StudioProject) {
        player?.close()
        activeProject = project
        selectedTab = 2
        exportMessage = null
        lastExport = null
        positionMs = 0L
        isPlaying = false
        mixerState = if (project.isJumpcutOnly) MixerState(vocalsGain = 1f, instrumentalGain = 0f, instrumentalMuted = true) else MixerState()

        val vocFile = File(project.vocalsWavPath)
        val instFile = File(project.instrumentalWavPath)
        val origFile = project.originalWavPath?.let { File(it) }
        val newPlayer = MultiTrackPlayer(origFile, vocFile, instFile)
        newPlayer.updateMixer(mixerState)
        player = newPlayer
        durationMs = newPlayer.durationMs

        gapHistory.reset(project.segments)
        syncGapHistory(gapHistory.current)

        lifecycleScope.launch {
            val (vPeaks, iPeaks) = withContext(Dispatchers.IO) {
                val vp = WaveformExtractor.extractPeaks(vocFile, targetBars = 240)
                val ip = if (project.isJumpcutOnly) FloatArray(0) else WaveformExtractor.extractPeaks(instFile, targetBars = 240)
                vp to ip
            }
            vocalsPeaks = vPeaks
            instrumentalPeaks = iPeaks
        }
    }

    private fun renameProject(project: StudioProject, newTitle: String) {
        val updated = projectStore.rename(project.id, newTitle) ?: return
        refreshProjectsAndStorage()
        if (activeProject?.id == project.id) activeProject = updated
    }

    private fun deleteProject(project: StudioProject) {
        if (activeProject?.id == project.id) {
            player?.close(); player = null; activeProject = null
            vocalsPeaks = FloatArray(0); instrumentalPeaks = FloatArray(0); segments = emptyList()
        }
        projectStore.delete(project.id)
        File(filesDir, "jobs/${project.id}").deleteRecursively()
        refreshProjectsAndStorage()
    }

    private fun togglePlayback() {
        val p = player ?: return
        if (isPlaying) { p.stop(); isPlaying = false } else {
            isPlaying = true
            p.play(startMs = positionMs, onPositionMs = { positionMs = it }, onFinished = { isPlaying = false })
        }
    }

    private fun seekToMs(ms: Long) {
        positionMs = ms.coerceIn(0L, durationMs)
        player?.seekToMs(positionMs)
    }

    private fun analyzeGaps() {
        val proj = activeProject ?: return
        isStudioBusy = true
        exportMessage = "جاري التحليل…"
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val inst = if (proj.isJumpcutOnly) null else File(proj.instrumentalWavPath)
                    GapRemoverEngine.analyzeDualStemsWav(File(proj.vocalsWavPath), inst, gapConfig)
                }
            }.onSuccess { detected ->
                gapHistory.reset(detected)
                syncGapHistory(detected)
                val stats = GapRemoverEngine.computeStats(detected, gapConfig.speedUpFactor)
                exportMessage = "${stats.gapCount} فراغ"
            }.onFailure { err -> exportMessage = "فشل: ${err.localizedMessage}" }
            isStudioBusy = false
        }
    }

    private fun toggleSegment(index: Int) {
        syncGapHistory(gapHistory.toggleSegmentAt(index, gapConfig.defaultGapAction))
    }

    private fun syncGapHistory(list: List<KeepSegment>) {
        segments = list
        canUndo = gapHistory.canUndo
        canRedo = gapHistory.canRedo
        activeProject?.let { proj ->
            val updated = proj.copy(segments = list, updatedAtEpochMs = System.currentTimeMillis())
            activeProject = updated
            projectStore.save(updated)
        }
    }

    private fun previewSelectedGaps() {
        val p = player ?: return
        val gapRanges = GapRemoverEngine.selectedGapSegments(segments).map { it.startMs to it.endMs }
        if (gapRanges.isEmpty()) return
        isPlaying = true
        p.playSequence(
            ranges = gapRanges,
            onPositionMs = { positionMs = it },
            onRangeChanged = { idx, s, e -> exportMessage = "فراغ ${idx + 1}/${gapRanges.size}: ${s / 1000}s → ${e / 1000}s" },
            onFinished = { isPlaying = false }
        )
    }

    private fun previewAfterCuts() {
        val p = player ?: return
        val keptRanges = GapRemoverEngine.keptPreviewSegments(segments).map { it.startMs to it.endMs }
        if (keptRanges.isEmpty()) return
        isPlaying = true
        exportMessage = "معاينة بعد القص…"
        p.playSequence(
            ranges = keptRanges,
            onPositionMs = { positionMs = it },
            onRangeChanged = { _, _, _ -> },
            onFinished = { isPlaying = false; exportMessage = "انتهت معاينة بعد القص" }
        )
    }

    private fun exportRawStemMp3(mp3Path: String?, suffix: String) {
        val proj = activeProject ?: return
        if (mp3Path.isNullOrBlank()) return
        val src = File(mp3Path)
        if (!src.exists()) return
        isStudioBusy = true
        exportMessage = "حفظ MP3 (320k)…"
        lifecycleScope.launch {
            runCatching {
                val outName = "${safeStem(proj.title)}_${suffix}.mp3"
                PublicExporter.saveToDownloads(this@MainActivity, src, outName, "audio/mpeg")
            }.onSuccess { res -> lastExport = res; exportMessage = "تم الحفظ في ${res.displayPath}" }
                .onFailure { err -> exportMessage = "فشل: ${err.localizedMessage}" }
            isStudioBusy = false
        }
    }

    private fun exportExtraStem(stemKey: String, asMp3: Boolean) {
        val proj = activeProject ?: return
        if (asMp3) {
            exportRawStemMp3(proj.extraStemsMp3[stemKey], stemKey)
            return
        }
        val wavPath = proj.extraStems[stemKey] ?: return
        isStudioBusy = true
        exportMessage = "تصدير $stemKey…"
        lifecycleScope.launch {
            runCatching {
                val stem = safeStem(proj.title)
                val tmpDir = File(cacheDir, "exports").apply { mkdirs() }
                val segs = segments.ifEmpty { listOf(KeepSegment(0L, durationMs)) }
                val tmpWav = File(tmpDir, "${stem}_$stemKey.wav")
                withContext(Dispatchers.IO) {
                    GapRemoverEngine.renderWavWithSegments(File(wavPath), tmpWav, segs, gapConfig.crossfadeMs, gapConfig.speedUpFactor)
                    if (masteringEnabled) GapRemoverEngine.applyMasteringToWavInPlace(tmpWav)
                }
                PublicExporter.saveToDownloads(this@MainActivity, tmpWav, "${stem}_$stemKey.wav", "audio/wav").also { tmpWav.delete() }
            }.onSuccess { res -> lastExport = res; exportMessage = "تم الحفظ في ${res.displayPath}" }
                .onFailure { err -> exportMessage = "فشل: ${err.localizedMessage}" }
            isStudioBusy = false
        }
    }

    private fun exportAudio(format: String) {
        val proj = activeProject ?: return
        isStudioBusy = true
        exportMessage = if (masteringEnabled) "جاري التصدير مع الماستر…" else "جاري التصدير…"
        lifecycleScope.launch {
            runCatching {
                val stem = safeStem(proj.title)
                val tmpDir = File(cacheDir, "exports").apply { mkdirs() }
                val segs = segments.ifEmpty { listOf(KeepSegment(0L, durationMs)) }

                when (format) {
                    "mix_wav" -> {
                        val tmpWav = File(tmpDir, "${stem}_mix.wav")
                        withContext(Dispatchers.IO) {
                            GapRemoverEngine.renderSynchronizedMix(
                                File(proj.vocalsWavPath), File(proj.instrumentalWavPath), tmpWav, segs,
                                mixerState.effectiveVocalsGain(), mixerState.effectiveInstrumentalGain(),
                                gapConfig.crossfadeMs, gapConfig.speedUpFactor
                            )
                            if (masteringEnabled) GapRemoverEngine.applyMasteringToWavInPlace(tmpWav)
                        }
                        PublicExporter.saveToDownloads(this@MainActivity, tmpWav, "${stem}_mix.wav", "audio/wav").also { tmpWav.delete() }
                    }
                    "mix_m4a" -> {
                        val tmpWav = File(tmpDir, "_tmp_mix.wav")
                        val rawM4a = File(tmpDir, "_raw_mix.m4a")
                        val finalM4a = File(tmpDir, "${stem}_mix.m4a")
                        withContext(Dispatchers.IO) {
                            GapRemoverEngine.renderSynchronizedMix(
                                File(proj.vocalsWavPath), File(proj.instrumentalWavPath), tmpWav, segs,
                                mixerState.effectiveVocalsGain(), mixerState.effectiveInstrumentalGain(),
                                gapConfig.crossfadeMs, gapConfig.speedUpFactor
                            )
                            if (masteringEnabled) GapRemoverEngine.applyMasteringToWavInPlace(tmpWav)
                        }
                        AacM4aExporter.exportFromWav(tmpWav, rawM4a)
                        tmpWav.delete()
                        if (mixerState.tempo != 1.0f || mixerState.pitch != 1.0f) {
                            VideoSegmentCutter.exportPitchTempoM4a(this@MainActivity, rawM4a, finalM4a, mixerState.tempo, mixerState.pitch)
                            rawM4a.delete()
                        } else {
                            rawM4a.renameTo(finalM4a)
                        }
                        PublicExporter.saveToDownloads(this@MainActivity, finalM4a, "${stem}_mix.m4a", "audio/mp4").also { finalM4a.delete() }
                    }
                    "vocals_wav" -> {
                        val tmpWav = File(tmpDir, "${stem}_vocals.wav")
                        withContext(Dispatchers.IO) {
                            GapRemoverEngine.renderWavWithSegments(File(proj.vocalsWavPath), tmpWav, segs, gapConfig.crossfadeMs, gapConfig.speedUpFactor)
                            if (masteringEnabled) GapRemoverEngine.applyMasteringToWavInPlace(tmpWav)
                        }
                        PublicExporter.saveToDownloads(this@MainActivity, tmpWav, "${stem}_vocals.wav", "audio/wav").also { tmpWav.delete() }
                    }
                    else -> {
                        val tmpWav = File(tmpDir, "${stem}_instrumental.wav")
                        withContext(Dispatchers.IO) {
                            GapRemoverEngine.renderWavWithSegments(File(proj.instrumentalWavPath), tmpWav, segs, gapConfig.crossfadeMs, gapConfig.speedUpFactor)
                            if (masteringEnabled) GapRemoverEngine.applyMasteringToWavInPlace(tmpWav)
                        }
                        PublicExporter.saveToDownloads(this@MainActivity, tmpWav, "${stem}_instrumental.wav", "audio/wav").also { tmpWav.delete() }
                    }
                }
            }.onSuccess { res -> lastExport = res; exportMessage = "تم الحفظ في ${res.displayPath}" }
                .onFailure { err -> exportMessage = "فشل: ${err.localizedMessage}" }
            isStudioBusy = false
        }
    }

    private fun exportVideo() {
        val proj = activeProject ?: return
        isStudioBusy = true
        exportMessage = "جاري تصدير الفيديو…"
        lifecycleScope.launch {
            runCatching {
                val stem = safeStem(proj.title)
                val tmpDir = File(cacheDir, "exports").apply { mkdirs() }
                val segs = segments.ifEmpty { listOf(KeepSegment(0L, durationMs)) }
                val needsSyncCut = GapRemoverEngine.requiresVideoReencode(segs, mixerState.tempo, mixerState.pitch)

                val fullMuteOnlySegs = GapRemoverEngine.toFullDurationMuteOnly(segs)
                val tmpWav = File(tmpDir, "_tmp_vid.wav")
                val tmpM4a = File(tmpDir, "_tmp_vid.m4a")
                val muxedFullMp4 = File(tmpDir, "_tmp_full.mp4")
                val finalMp4 = File(tmpDir, "${stem}_out.mp4")

                withContext(Dispatchers.IO) {
                    GapRemoverEngine.renderSynchronizedMix(
                        File(proj.vocalsWavPath), File(proj.instrumentalWavPath), tmpWav, fullMuteOnlySegs,
                        mixerState.effectiveVocalsGain(), mixerState.effectiveInstrumentalGain(),
                        gapConfig.crossfadeMs
                    )
                    if (masteringEnabled) GapRemoverEngine.applyMasteringToWavInPlace(tmpWav)
                }
                AacM4aExporter.exportFromWav(tmpWav, tmpM4a)
                VideoAudioReplacer.replaceAudioStreamCopy(this@MainActivity, Uri.parse(proj.sourceUri), tmpM4a, muxedFullMp4)
                tmpWav.delete(); tmpM4a.delete()

                val outputToSave = if (needsSyncCut) {
                    exportMessage = "جاري قص ومزامنة الفيديو…"
                    VideoSegmentCutter.exportCutAndSpedVideo(
                        context = this@MainActivity,
                        fullLengthMp4 = muxedFullMp4,
                        segments = segs,
                        speedUpFactor = gapConfig.speedUpFactor,
                        outputMp4 = finalMp4,
                        pitch = mixerState.pitch,
                        tempo = mixerState.tempo
                    )
                    muxedFullMp4.delete()
                    finalMp4
                } else {
                    muxedFullMp4
                }

                PublicExporter.saveToDownloads(this@MainActivity, outputToSave, "${stem}_out.mp4", "video/mp4")
                    .also { outputToSave.delete() }
            }.onSuccess { res -> lastExport = res; exportMessage = "تم الحفظ في ${res.displayPath}" }
                .onFailure { err -> exportMessage = "فشل الفيديو: ${err.localizedMessage}" }
            isStudioBusy = false
        }
    }

    private fun shareLastExport() {
        val res = lastExport ?: return
        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = res.mimeType
            putExtra(Intent.EXTRA_STREAM, res.uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(shareIntent, "مشاركة"))
    }

    private fun safeStem(name: String): String = name.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9\\u0600-\\u06FF._-]"), "_")
}
