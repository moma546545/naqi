package com.naqistudio.app.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.naqistudio.app.core.audio.AacM4aExporter
import com.naqistudio.app.core.audio.EqSettings
import com.naqistudio.app.core.audio.ExportProfile
import com.naqistudio.app.core.audio.MasterTarget
import com.naqistudio.app.core.audio.OggOpusExporter
import com.naqistudio.app.core.audio.AudioDecodeHelper
import com.naqistudio.app.core.audio.AudioGainUtils
import com.naqistudio.app.core.audio.AudioImportMetadata
import com.naqistudio.app.core.audio.AudioImporter
import com.naqistudio.app.core.audio.ExportedMediaResult
import com.naqistudio.app.core.audio.MediaDecoder
import com.naqistudio.app.core.audio.MixerState
import com.naqistudio.app.core.audio.MultiTrackPlayer
import com.naqistudio.app.core.audio.NaqiMediaController
import com.naqistudio.app.core.audio.PublicExporter
import com.naqistudio.app.core.audio.WavWriter
import com.naqistudio.app.core.audio.WaveformExtractor
import com.naqistudio.app.core.update.AppReleaseInfo
import com.naqistudio.app.core.update.AppUpdater
import com.naqistudio.app.BuildConfig
import com.naqistudio.app.core.video.VideoAudioReplacer
import com.naqistudio.app.core.video.VideoSegmentCutter
import com.naqistudio.app.data.AppSettings
import com.naqistudio.app.data.AppSettingsStore
import com.naqistudio.app.data.ProjectStore
import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.cloud.ActiveCloudJob
import com.naqistudio.app.ml.cloud.ActiveJobStore
import com.naqistudio.app.ml.cloud.BatchQueueSnapshot
import com.naqistudio.app.ml.cloud.BatchQueueStore
import com.naqistudio.app.ml.cloud.BatchQueueWorker
import com.naqistudio.app.ml.cloud.CloudConfig
import com.naqistudio.app.ml.cloud.CloudConfigStore
import com.naqistudio.app.ml.cloud.CloudKeepMode
import com.naqistudio.app.ml.cloud.CloudOutputFormat
import com.naqistudio.app.ml.cloud.CloudPreset
import com.naqistudio.app.ml.cloud.CloudProgressUpdate
import com.naqistudio.app.ml.cloud.CloudSeparatorClient
import com.naqistudio.app.ml.cloud.PersistedQueueItem
import com.naqistudio.app.ml.cloud.QueueItemStatus
import com.naqistudio.app.ml.offline.OfflineConfig
import com.naqistudio.app.ml.offline.OfflineMdxSeparator
import com.naqistudio.app.ml.offline.OfflineModelCatalog
import com.naqistudio.app.ml.offline.OfflineModelSpec
import com.naqistudio.app.ml.offline.OfflineModelStore
import com.naqistudio.app.ml.vad.GapDetectionMode
import com.naqistudio.app.ml.vad.GapDetectorConfig
import com.naqistudio.app.ml.vad.GapHistory
import com.naqistudio.app.ml.vad.GapRemoverEngine
import com.naqistudio.app.ml.vad.KeepSegment
import com.naqistudio.app.ui.home.BatchQueueItem
import com.naqistudio.app.ui.home.BatchStatus
import com.naqistudio.app.ui.home.SeparationUiState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Holds all app state and audio playback across screen rotations / folding on Android 16.
 */
class NaqiViewModel(app: Application) : AndroidViewModel(app) {

    private val appContext get() = getApplication<Application>()
    private val projectStore = ProjectStore(File(app.filesDir, "projects"))
    private val appSettingsStore = AppSettingsStore(app)
    private val cloudConfigStore = CloudConfigStore(app)
    private val offlineStore = OfflineModelStore(app)
    private val activeJobStore = ActiveJobStore(app)

    var selectedTab by mutableIntStateOf(0)
        private set
    var importedMedia by mutableStateOf<AudioImportMetadata?>(null)
        private set
    var importError by mutableStateOf<String?>(null)
        private set
    var isImporting by mutableStateOf(false)
        private set
    var trimStartMs by mutableLongStateOf(0L)
        private set
    var trimEndMs by mutableLongStateOf(0L)

    var batchItems by mutableStateOf<List<BatchQueueItem>>(emptyList())
        private set
    private val cancelBatchFlag = AtomicBoolean(false)
    private var activeCloudTask: Job? = null
    private var offlineDownloadJob: Job? = null

    var cloudConfig by mutableStateOf(cloudConfigStore.load())
        private set
    var offlineConfig by mutableStateOf(offlineStore.load())
        private set
    var offlineDownloadedIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var offlineModelsBytes by mutableLongStateOf(0L)
        private set
    var offlineDownloadModelId by mutableStateOf<String?>(null)
        private set
    var offlineDownloadProgress by mutableStateOf(0f)
        private set
    var offlineDownloadStatus by mutableStateOf<String?>(null)
        private set
    var offlineDownloadError by mutableStateOf<String?>(null)
        private set
    var appSettings by mutableStateOf(appSettingsStore.load())
        private set
    private val isEn: Boolean get() = appSettings.isEnglish
    var cloudTestMessage by mutableStateOf<String?>(null)
        private set
    var isTestingHealth by mutableStateOf(false)
        private set
    var cacheSizeBytes by mutableLongStateOf(0L)
        private set
    var cacheMessage by mutableStateOf<String?>(null)
        private set
    var availableUpdate by mutableStateOf<AppReleaseInfo?>(null)
        private set
    var dismissedUpdateTag by mutableStateOf<String?>(null)
        private set
    private var lastUpdateCheckMs: Long = 0L
    var isCheckingUpdate by mutableStateOf(false)
        private set
    var isDownloadingUpdate by mutableStateOf(false)
        private set
    var updateDownloadProgress by mutableStateOf(0f)
        private set
    var updateStatusText by mutableStateOf<String?>(null)
        private set
    var separationState by mutableStateOf(SeparationUiState())
        private set

    var savedProjects by mutableStateOf<List<StudioProject>>(emptyList())
        private set
    var projectSizes by mutableStateOf<Map<String, Long>>(emptyMap())
        private set
    var projectThumbs by mutableStateOf<Map<String, FloatArray>>(emptyMap())
        private set
    var activeProject by mutableStateOf<StudioProject?>(null)
        private set
    var vocalsPeaks by mutableStateOf(FloatArray(0))
        private set
    var instrumentalPeaks by mutableStateOf(FloatArray(0))
        private set
    var extraStemPeaks by mutableStateOf<Map<String, FloatArray>>(emptyMap())
        private set
    var stemLevels by mutableStateOf<Map<String, Float>>(emptyMap())
        private set
    var sampleRateHz by mutableIntStateOf(44100)
        private set
    var durationMs by mutableLongStateOf(0L)
        private set
    var positionMs by mutableLongStateOf(0L)
        private set
    var isPlaying by mutableStateOf(false)
        private set
    var mixerState by mutableStateOf(MixerState())
        private set
    var gapConfig by mutableStateOf(GapDetectorConfig())
        private set
    var masteringEnabled by mutableStateOf(false)
        private set
    var masterTarget by mutableStateOf(MasterTarget.YOUTUBE)
        private set
    var eqSettings by mutableStateOf(EqSettings())
        private set
    var autoDuckEnabled by mutableStateOf(false)
        private set
    var isTranscribing by mutableStateOf(false)
        private set
    var isPreparingOriginal by mutableStateOf(false)
        private set
    var originalPrepError by mutableStateOf<String?>(null)
        private set
    private val preparingOrigIds = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    var loopStartMs by mutableStateOf<Long?>(null)
        private set
    var loopEndMs by mutableStateOf<Long?>(null)
        private set
    var selectedProjectIds by mutableStateOf<Set<String>>(emptySet())
        private set
    var skipGapsLive by mutableStateOf(false)
        private set
    var searchQuery by mutableStateOf("")
        private set
    var libraryFilter by mutableStateOf("all")
        private set
    var sepStage by mutableIntStateOf(0) // 0 upload, 1 gpu, 2 download
        private set
    private val gapHistory = GapHistory(emptyList())
    var segments by mutableStateOf<List<KeepSegment>>(emptyList())
        private set
    var canUndo by mutableStateOf(false)
        private set
    var canRedo by mutableStateOf(false)
        private set
    var exportMessage by mutableStateOf<String?>(null)
        private set
    var lastExport by mutableStateOf<ExportedMediaResult?>(null)
        private set
    var isStudioBusy by mutableStateOf(false)
        private set
    var snackbarMessage by mutableStateOf<String?>(null)
        private set

    private var player: MultiTrackPlayer? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mediaController = NaqiMediaController(
        context = app,
        onTogglePlay = { mainHandler.post { togglePlayback() } },
        onSeekMs = { ms -> mainHandler.post { seekToMs(ms) } },
        onStop = {
            mainHandler.post {
                player?.stop()
                isPlaying = false
                stemLevels = emptyMap()
                updateMediaSessionState(false)
            }
        }
    )

    private fun updateMediaSessionState(playing: Boolean) {
        mediaController.updatePlaybackState(playing, positionMs)
    }

    private var lastObservedBatchId: String? = null
    private var lastObservedBatchActive = false

    init {
        CloudSeparatorClient.useEnglish = appSettings.isEnglish
        refreshOfflineModels()
        refreshProjectsAndStorage()
        checkForAppUpdate(silent = true)
        observeBackgroundQueue()
    }

    fun refreshOfflineModels() {
        offlineDownloadedIds = offlineStore.downloadedIds()
        offlineModelsBytes = offlineStore.totalDownloadedBytes()
    }

    fun updateOfflineConfig(cfg: OfflineConfig) {
        offlineConfig = cfg
        offlineStore.save(cfg)
    }

    fun downloadOfflineModel(spec: OfflineModelSpec) {
        if (offlineDownloadJob?.isActive == true) return
        offlineDownloadModelId = spec.id
        offlineDownloadProgress = 0f
        offlineDownloadStatus = if (isEn) "Starting download…" else "جاري بدء التنزيل…"
        offlineDownloadError = null
        offlineDownloadJob = viewModelScope.launch {
            runCatching {
                offlineStore.downloadModel(spec, isEn = isEn) { p, txt ->
                    mainHandler.post {
                        offlineDownloadProgress = p
                        offlineDownloadStatus = txt
                    }
                }
            }.onSuccess {
                refreshOfflineModels()
                snackbarMessage = if (isEn) "${spec.label} ready offline" else "تم تنزيل ${spec.label} للأوفلاين"
            }.onFailure { err ->
                if (err !is kotlinx.coroutines.CancellationException) {
                    offlineDownloadError = err.localizedMessage ?: if (isEn) "Download failed" else "فشل التنزيل"
                    snackbarMessage = offlineDownloadError
                }
            }
            offlineDownloadModelId = null
            offlineDownloadStatus = null
            offlineDownloadJob = null
        }
    }

    fun cancelOfflineModelDownload() {
        offlineDownloadJob?.cancel()
        offlineDownloadJob = null
        offlineDownloadModelId = null
        offlineDownloadStatus = null
    }

    fun deleteOfflineModel(spec: OfflineModelSpec) {
        offlineStore.deleteModel(spec)
        refreshOfflineModels()
        snackbarMessage = if (isEn) "Deleted ${spec.label}" else "تم حذف ${spec.label}"
    }

    fun startOfflineSeparation() {
        val media = importedMedia ?: return
        val cfg = offlineConfig
        val spec = cfg.model
        if (!offlineStore.isDownloaded(spec)) {
            snackbarMessage = if (isEn) "Download ${spec.label} first" else "حمّل ${spec.label} أولاً"
            return
        }
        val startMs = if (trimStartMs > 500L) trimStartMs else 0L
        val endMs = if (media.durationMs > 2000L && trimEndMs in (startMs + 500L) until (media.durationMs - 1000L)) trimEndMs else null
        val unique = UUID.randomUUID().toString().replace("-", "").take(6)
        val projectId = "${safeStem(media.displayName).take(14)}_${System.currentTimeMillis().toString(36)}_$unique"
        val workDir = File(appContext.filesDir, "jobs/$projectId").apply { mkdirs() }
        val origWav = File(workDir, "original.wav")
        val vocWav = File(workDir, "vocals.wav")
        val instWav = File(workDir, "instrumental.wav")

        activeCloudTask?.cancel()
        separationState = SeparationUiState(
            isRunning = true,
            progress = 0.02f,
            phaseIndex = 0,
            statusText = if (isEn) "Decoding audio…" else "تجهيز الصوت…"
        )
        activeCloudTask = viewModelScope.launch {
            runCatching {
                MediaDecoder.decodeToPcm16WavDirect(
                    context = appContext,
                    uri = Uri.parse(media.uriString),
                    outputWavFile = origWav,
                    trimStartMs = startMs,
                    trimEndMs = endMs
                ) { p ->
                    mainHandler.post {
                        separationState = separationState.copy(
                            progress = 0.02f + p * 0.08f,
                            phaseIndex = 0,
                            statusText = if (isEn) "Decoding audio: ${(p * 100).toInt()}%" else "تجهيز الصوت: ${(p * 100).toInt()}%"
                        )
                    }
                }
                val out = OfflineMdxSeparator.separateWav(
                    inputWav = origWav,
                    modelFile = offlineStore.modelFile(spec),
                    spec = spec,
                    config = cfg,
                    outVocalsWav = vocWav,
                    outInstrumentalWav = instWav,
                    isEn = isEn
                ) { upd ->
                    mainHandler.post {
                        separationState = separationState.copy(
                            progress = (0.10f + upd.progress * 0.88f).coerceIn(0f, 0.99f),
                            phaseIndex = if (upd.progress < 0.92f) 1 else 3,
                            statusText = upd.statusText,
                            etaSeconds = upd.etaSeconds
                        )
                    }
                }
                val project = StudioProject(
                    id = projectId,
                    title = media.displayName.substringBeforeLast('.').ifBlank { media.displayName },
                    sourceUri = media.uriString,
                    hasVideoTrack = media.hasVideoTrack && endMs == null && startMs == 0L,
                    wasTrimmedVideo = media.hasVideoTrack && (endMs != null || startMs > 0L),
                    modelId = spec.id,
                    presetId = "offline",
                    vocalsWavPath = vocWav.absolutePath,
                    instrumentalWavPath = instWav.absolutePath,
                    originalWavPath = origWav.absolutePath,
                    segments = emptyList(),
                    keepModeId = "both"
                )
                withContext(Dispatchers.IO) {
                    projectStore.save(project)
                    runCatching {
                        WaveformExtractor.extractPeaks(vocWav, 240, project.vocPeaksCache())
                        WaveformExtractor.extractPeaks(instWav, 240, project.instPeaksCache())
                    }
                }
                project to out
            }.onSuccess { (project, out) ->
                val sec = (out.elapsedMs / 1000L).coerceAtLeast(1L)
                lastTimingSummary = if (isEn) "Offline (${out.engineUsed}) • ${sec}s" else "أوفلاين (${out.engineUsed}) • ${sec}ث"
                separationState = SeparationUiState(isRunning = false, progress = 1f, statusText = lastTimingSummary ?: "")
                snackbarMessage = if (isEn) "Separated offline in ${sec}s" else "تم الفصل أوفلاين في ${sec}ث"
                refreshProjectsAndStorage()
                openProjectInStudio(project)
            }.onFailure { err ->
                if (err is kotlinx.coroutines.CancellationException) {
                    runCatching { workDir.deleteRecursively() }
                } else {
                    runCatching { workDir.deleteRecursively() }
                    val msg = if (isEn) "Offline failed: ${err.localizedMessage}" else "فشل الفصل الأوفلاين: ${err.localizedMessage}"
                    separationState = SeparationUiState(isRunning = false, statusText = msg)
                    snackbarMessage = msg
                }
            }
            activeCloudTask = null
        }
    }

    private fun observeBackgroundQueue() {
        BatchQueueStore.load(appContext)
        viewModelScope.launch {
            BatchQueueStore.state.collect { snap ->
                if (snap == null) return@collect
                val total = snap.items.size.coerceAtLeast(1)
                val curIdx = snap.currentIndex.coerceIn(0, snap.items.lastIndex)
                val curItem = snap.items[curIdx]

                // Sync batch queue cards cleanly while active or right as it finishes
                if (snap.isActive || (lastObservedBatchActive && lastObservedBatchId == snap.batchId)) {
                    batchItems = snap.items.map { qi ->
                        BatchQueueItem(
                            uriString = qi.uriString,
                            displayName = qi.displayName,
                            status = when (qi.status) {
                                QueueItemStatus.QUEUED -> BatchStatus.PENDING
                                QueueItemStatus.RUNNING -> BatchStatus.RUNNING
                                QueueItemStatus.DONE -> BatchStatus.DONE
                                QueueItemStatus.FAILED -> BatchStatus.FAILED
                            },
                            error = qi.error
                        )
                    }
                }

                if (snap.isActive) {
                    val overall = ((snap.doneCount + curItem.progress.coerceIn(0f, 1f)) / total).coerceIn(0.01f, 0.99f)
                    val label = if (snap.isBatch) {
                        "${snap.doneCount + 1}/$total — ${curItem.displayName} • ${curItem.statusText}"
                    } else {
                        curItem.statusText.ifBlank { if (isEn) "Separating in background…" else "جاري الفصل في الخلفية…" }
                    }
                    separationState = SeparationUiState(
                        isRunning = true,
                        progress = if (lastObservedBatchId == snap.batchId) maxOf(separationState.progress, overall) else overall,
                        phaseIndex = curItem.phaseIndex,
                        etaSeconds = curItem.etaSeconds,
                        startedAtMs = snap.startedAtMs,
                        statusText = label
                    )
                } else if (lastObservedBatchActive && lastObservedBatchId == snap.batchId) {
                    val msg = snap.summaryText ?: if (isEn) "Job complete" else "اكتملت المهمة"
                    separationState = SeparationUiState(isRunning = false, progress = 1f, statusText = msg)
                    snackbarMessage = msg
                    refreshProjectsAndStorage()
                    if (!snap.isBatch) {
                        val pid = snap.items.firstOrNull()?.projectId
                        if (pid != null && snap.items.firstOrNull()?.status == QueueItemStatus.DONE) {
                            openProjectById(pid)
                        }
                    } else if (snap.doneCount > 0) {
                        selectedTab = 1
                    }
                }
                lastObservedBatchId = snap.batchId
                lastObservedBatchActive = snap.isActive
            }
        }
    }

    fun checkForAppUpdateIfNeeded(minIntervalMs: Long = 5 * 60_000L) {
        val now = System.currentTimeMillis()
        if (now - lastUpdateCheckMs < minIntervalMs) return
        checkForAppUpdate(silent = true)
    }

    fun dismissUpdatePrompt() {
        dismissedUpdateTag = availableUpdate?.tagName
    }

    fun checkForAppUpdate(silent: Boolean = false) {
        if (isCheckingUpdate || isDownloadingUpdate) return
        isCheckingUpdate = true
        lastUpdateCheckMs = System.currentTimeMillis()
        if (!silent) updateStatusText = if (isEn) "Checking for updates…" else "جاري فحص التحديثات…"
        viewModelScope.launch {
            runCatching {
                AppUpdater.checkLatestRelease(
                    repo = BuildConfig.GITHUB_REPO,
                    currentVersionName = BuildConfig.VERSION_NAME,
                    currentBuildNumber = BuildConfig.CI_BUILD_NUMBER,
                    isEn = isEn
                )
            }.onSuccess { rel ->
                val prevTag = availableUpdate?.tagName
                availableUpdate = rel
                if (rel != null && (!silent || rel.tagName != prevTag)) {
                    dismissedUpdateTag = null
                }
                updateStatusText = when {
                    rel != null -> if (isEn) "Update available: ${rel.tagName}" else "تحديث جديد متاح: ${rel.tagName}"
                    !silent -> if (isEn) "You're up to date (${BuildConfig.VERSION_NAME})" else "أنت على أحدث نسخة (${BuildConfig.VERSION_NAME})"
                    else -> null
                }
                if (rel != null && !silent) snackbarMessage = if (isEn) "Update available: ${rel.tagName}" else "تحديث جديد متاح: ${rel.tagName}"
            }.onFailure { err ->
                if (!silent) {
                    val msg = err.localizedMessage?.takeIf { it.isNotBlank() } ?: if (isEn) "Could not check for updates" else "تعذّر فحص التحديثات"
                    updateStatusText = msg
                    snackbarMessage = msg
                }
            }
            isCheckingUpdate = false
        }
    }

    fun installAvailableUpdate() {
        val rel = availableUpdate ?: return
        if (isDownloadingUpdate) return
        if (!AppUpdater.canInstallPackages(appContext)) {
            updateStatusText = if (isEn) "Allow app installs from Naqi Studio, then tap Update now" else "فعّل السماح بتثبيت التطبيقات من نقي ستوديو ثم اضغط تحديث الآن"
            snackbarMessage = updateStatusText
            AppUpdater.openInstallPermissionSettings(appContext)
            return
        }
        isDownloadingUpdate = true
        updateDownloadProgress = 0f
        updateStatusText = if (isEn) "Downloading update…" else "جاري تنزيل التحديث…"
        viewModelScope.launch {
            runCatching {
                AppUpdater.downloadApk(appContext, rel, isEn = isEn) { p ->
                    mainHandler.post { updateDownloadProgress = p }
                }
            }.onSuccess { apk ->
                updateStatusText = if (isEn) "Tap Install to finish updating" else "اضغط تثبيت لإكمال التحديث"
                runCatching { AppUpdater.launchApkInstaller(appContext, apk) }
                    .onFailure { err ->
                        updateStatusText = if (isEn) "Could not open installer: ${err.localizedMessage}" else "تعذّر فتح المثبت: ${err.localizedMessage}"
                        snackbarMessage = updateStatusText
                    }
            }.onFailure { err ->
                updateStatusText = if (isEn) "Download failed: ${err.localizedMessage}" else "فشل التنزيل: ${err.localizedMessage}"
                snackbarMessage = updateStatusText
            }
            isDownloadingUpdate = false
        }
    }

    override fun onCleared() {
        cancelBatchFlag.set(true)
        mediaController.close()
        player?.close()
        player = null
        super.onCleared()
    }

    fun hasActiveCloudJob(): Boolean = activeJobStore.load() != null

    fun selectTab(tab: Int) {
        selectedTab = tab
    }

    fun clearSnackbar() {
        snackbarMessage = null
    }

    fun updateTrim(startMs: Long, endMs: Long) {
        trimStartMs = startMs
        trimEndMs = endMs
    }

    fun updateCloudConfig(cfg: CloudConfig) {
        cloudConfig = cfg
        cloudConfigStore.save(cfg)
    }

    fun updateAppSettings(settings: AppSettings) {
        appSettings = settings
        CloudSeparatorClient.useEnglish = settings.isEnglish
        appSettingsStore.save(settings)
    }

    fun onQrScanned(raw: String) {
        val pair = CloudConfig.parseQrPayload(raw)
        if (pair == null) {
            cloudTestMessage = if (isEn) "Invalid QR — scan the code from Kaggle" else "الـ QR غير صالح — امسح الكود من Kaggle"
            snackbarMessage = cloudTestMessage
        } else {
            val updated = cloudConfig.copy(serverUrl = pair.first, apiToken = pair.second)
            updateCloudConfig(updated)
            cloudTestMessage = if (isEn) "Paired — testing…" else "تم الربط — جاري الاختبار…"
            testCloudHealth()
        }
    }

    fun notifyQrError(msg: String) {
        cloudTestMessage = msg
        snackbarMessage = msg
    }

    fun refreshProjectsAndStorage() {
        viewModelScope.launch {
            val (list, sizes, thumbs, cache) = withContext(Dispatchers.IO) {
                val all = projectStore.listAll()
                val sz = all.associate { it.id to it.diskSizeBytes() }
                val th = buildMap<String, FloatArray> {
                    for (proj in all) {
                        val cacheF = proj.vocPeaksCache()
                        val cached = cacheF?.let { WaveformExtractor.loadPeaksCache(it) }
                        if (cached != null) put(proj.id, cached)
                    }
                }
                val c = AudioGainUtils.folderSizeBytes(appContext.cacheDir)
                Quad(all, sz, th, c)
            }
            savedProjects = list
            projectSizes = sizes
            projectThumbs = thumbs
            cacheSizeBytes = cache
        }
    }

    private data class Quad<A, B, C, D>(val a: A, val b: B, val c: C, val d: D)

    fun clearAppCache() {
        viewModelScope.launch {
            val freed = withContext(Dispatchers.IO) { AudioGainUtils.clearDirectoryContents(appContext.cacheDir) }
            cacheSizeBytes = 0L
            val msg = if (isEn) "Cleaned ${AudioGainUtils.formatSizeMb(freed)}" else "تم تنظيف ${AudioGainUtils.formatSizeMb(freed)}"
            cacheMessage = msg
            snackbarMessage = msg
        }
    }

    private fun autoMatchOutputFormatFor(displayName: String) {
        val ext = displayName.substringAfterLast('.', "").lowercase()
        val matched = when (ext) {
            "flac" -> CloudOutputFormat.FLAC
            "wav" -> CloudOutputFormat.WAV
            "m4a", "aac" -> CloudOutputFormat.M4A
            "ogg", "opus" -> CloudOutputFormat.OGG
            "mp3" -> CloudOutputFormat.MP3
            else -> null
        }
        if (matched != null && cloudConfig.selectedOutputFormatId != matched.id) {
            updateCloudConfig(cloudConfig.copy(selectedOutputFormatId = matched.id))
        }
    }

    fun inspectMediaUri(uri: Uri) {
        persistReadPermission(uri)
        batchItems = emptyList()
        isImporting = true
        importError = null
        viewModelScope.launch {
            runCatching { AudioImporter.inspect(appContext, uri) }
                .onSuccess {
                    importedMedia = it
                    trimStartMs = 0L
                    trimEndMs = it.durationMs
                    autoMatchOutputFormatFor(it.displayName)
                    selectedTab = 0
                }
                .onFailure {
                    importError = it.localizedMessage ?: it.javaClass.simpleName
                }
            isImporting = false
        }
    }

    fun loadBatchUris(uris: List<Uri>) {
        isImporting = true
        importedMedia = null
        viewModelScope.launch {
            val loaded = uris.mapNotNull { uri ->
                persistReadPermission(uri)
                runCatching {
                    val meta = AudioImporter.inspect(appContext, uri)
                    BatchQueueItem(uriString = meta.uriString, displayName = meta.displayName)
                }.getOrNull()
            }
            loaded.firstOrNull()?.let { autoMatchOutputFormatFor(it.displayName) }
            batchItems = loaded
            isImporting = false
        }
    }

    fun clearBatch() {
        batchItems = emptyList()
    }

    fun cancelBatch() {
        cancelBatchFlag.set(true)
    }

    fun cancelActiveCloudJob() {
        BatchQueueWorker.cancel(appContext)
        activeCloudTask?.cancel()
        activeCloudTask = null
        val snap = BatchQueueStore.load(appContext)
        val activeRemote = snap?.items?.firstOrNull { it.status == QueueItemStatus.RUNNING }?.remoteJobId
        val active = activeJobStore.load()
        val cfg = cloudConfig
        activeJobStore.clear()
        BatchQueueStore.update(appContext) {
            it.copy(isActive = false, finishedAtMs = System.currentTimeMillis(), summaryText = if (isEn) "Job cancelled" else "تم إلغاء المهمة")
        }
        separationState = SeparationUiState(isRunning = false, statusText = if (isEn) "Job cancelled" else "تم إلغاء المهمة")
        snackbarMessage = if (isEn) "Job cancelled" else "تم إلغاء المهمة"
        val jid = activeRemote ?: active?.jobId
        if (jid != null && cfg.isConfigured) {
            viewModelScope.launch {
                CloudSeparatorClient.cancelJob(cfg.serverUrl, cfg.apiToken, jid)
            }
        }
    }

    private fun persistReadPermission(uri: Uri) {
        runCatching {
            appContext.contentResolver.takePersistableUriPermission(
                uri,
                Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
        }
    }

    fun testCloudHealth() {
        isTestingHealth = true
        cloudTestMessage = if (isEn) "Connecting…" else "جاري الاتصال…"
        viewModelScope.launch {
            runCatching { CloudSeparatorClient.testHealth(cloudConfig.serverUrl) }
                .onSuccess {
                    cloudTestMessage = it
                    snackbarMessage = it
                }
                .onFailure {
                    cloudTestMessage = if (isEn) "Failed: ${it.localizedMessage}" else "فشل: ${it.localizedMessage}"
                    snackbarMessage = cloudTestMessage
                }
            isTestingHealth = false
        }
    }

    fun openProjectById(projectId: String) {
        viewModelScope.launch {
            val found = savedProjects.firstOrNull { it.id == projectId }
                ?: withContext(Dispatchers.IO) { projectStore.listAll().firstOrNull { it.id == projectId } }
            if (found != null) openProjectInStudio(found)
        }
    }

    fun resumeActiveJobIfNeeded() {
        val pending = activeJobStore.load() ?: return
        if (separationState.isRunning) return
        val cfg = cloudConfig
        if (!cfg.isConfigured || cfg.apiToken.isBlank()) return
        val started = pending.startedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        separationState = SeparationUiState(
            isRunning = true,
            progress = 0.28f,
            phaseIndex = 1,
            startedAtMs = started,
            statusText = if (isEn) "Resuming \"${pending.title}\"…" else "استئناف «${pending.title}»…"
        )
        activeCloudTask = viewModelScope.launch {
            runCatching {
                finalizeCloudJob(pending, cfg) { upd ->
                    val safeProgress = maxOf(separationState.progress, upd.progress.coerceIn(0f, 0.99f))
                    separationState = separationState.copy(
                        isRunning = true,
                        progress = safeProgress,
                        phaseIndex = upd.phaseIndex,
                        etaSeconds = upd.etaSeconds,
                        statusText = upd.statusText
                    )
                }
            }.onSuccess { (project, elapsedMs) ->
                activeJobStore.clear()
                separationState = SeparationUiState(isRunning = false, progress = 1f, statusText = if (isEn) "Done in ${"%.1f".format(elapsedMs / 1000f)}s" else "تم في ${"%.1f".format(elapsedMs / 1000f)} ثانية")
                snackbarMessage = if (isEn) "Separated \"${project.title}\"" else "تم فصل «${project.title}»"
                refreshProjectsAndStorage()
                openProjectInStudio(project)
            }.onFailure { err ->
                activeJobStore.clear()
                val msg = if (isEn) "Previous job ended: ${err.localizedMessage}" else "انتهت المهمة السابقة: ${err.localizedMessage}"
                separationState = SeparationUiState(isRunning = false, statusText = msg)
                snackbarMessage = msg
            }
        }
    }

    fun startCloudSeparation() {
        val media = importedMedia ?: return
        val cfg = cloudConfig
        val isTrimmed = media.durationMs > 2000L && (trimStartMs > 500L || (trimEndMs > 500L && trimEndMs < media.durationMs - 1000L))
        val started = System.currentTimeMillis()
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.US).format(java.util.Date(started))
        val snap = BatchQueueSnapshot(
            batchId = UUID.randomUUID().toString().take(8),
            folderName = "NaqiStudio",
            serverUrl = cfg.serverUrl,
            modelId = cfg.selectedModelId,
            presetId = cfg.selectedPresetId,
            qualityId = cfg.selectedQualityId,
            outputFormatId = cfg.selectedOutputFormatId,
            keepModeId = cfg.selectedKeepModeId,
            applyDereverb = cfg.applyDereverb,
            autoSaveToDevice = cfg.autoSaveToDevice,
            items = listOf(
                PersistedQueueItem(
                    id = UUID.randomUUID().toString().take(8),
                    uriString = media.uriString,
                    displayName = media.displayName,
                    hasVideoTrack = media.hasVideoTrack,
                    trimStartMs = if (isTrimmed) trimStartMs else 0L,
                    trimEndMs = if (isTrimmed) trimEndMs else null,
                    statusText = if (isEn) "Preparing file…" else "جاري تجهيز الملف…"
                )
            ),
            isActive = true,
            startedAtMs = started,
            currentIndex = 0
        )
        lastObservedBatchId = snap.batchId
        lastObservedBatchActive = true
        BatchQueueStore.save(appContext, snap)
        separationState = SeparationUiState(
            isRunning = true,
            progress = 0.01f,
            phaseIndex = 0,
            startedAtMs = started,
            statusText = if (isEn) "Running in background ($stamp)…" else "شغّال في الخلفية ($stamp)…"
        )
        BatchQueueWorker.enqueue(appContext)
    }

    fun startBatchSeparation() {
        if (batchItems.isEmpty()) return
        val cfg = cloudConfig
        val started = System.currentTimeMillis()
        val stamp = java.text.SimpleDateFormat("yyyyMMdd_HHmm", java.util.Locale.US).format(java.util.Date(started))
        val queued = batchItems.map { item ->
            PersistedQueueItem(
                id = UUID.randomUUID().toString().take(8),
                uriString = item.uriString,
                displayName = item.displayName,
                statusText = if (isEn) "Queued…" else "في الطابور…"
            )
        }
        val snap = BatchQueueSnapshot(
            batchId = UUID.randomUUID().toString().take(8),
            folderName = "NaqiStudio/Batch_$stamp",
            serverUrl = cfg.serverUrl,
            modelId = cfg.selectedModelId,
            presetId = cfg.selectedPresetId,
            qualityId = cfg.selectedQualityId,
            outputFormatId = cfg.selectedOutputFormatId,
            keepModeId = cfg.selectedKeepModeId,
            applyDereverb = cfg.applyDereverb,
            autoSaveToDevice = cfg.autoSaveToDevice,
            items = queued,
            isActive = true,
            startedAtMs = started,
            currentIndex = 0
        )
        lastObservedBatchId = snap.batchId
        lastObservedBatchActive = true
        BatchQueueStore.save(appContext, snap)
        separationState = SeparationUiState(
            isRunning = true,
            progress = 0.01f,
            phaseIndex = 0,
            startedAtMs = started,
            statusText = if (isEn) "Batch started (${queued.size} files) — you can close the app" else "بدأت الدفعة (${queued.size} ملفات) — تقدر تقفل التطبيق!"
        )
        snackbarMessage = if (isEn) "Running in background — you'll be notified when done" else "الدفعة شغالة في الخلفية — هيبعتلك إشعار لما تخلص"
        BatchQueueWorker.enqueue(appContext)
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
        onProgress: (CloudProgressUpdate) -> Unit
    ): Pair<StudioProject, Long> {
        val isTrimmed = endMs != null || startMs > 0L
        val unique = UUID.randomUUID().toString().replace("-", "").take(6)
        val projectId = "${safeStem(media.displayName).take(14)}_${System.currentTimeMillis().toString(36)}_$unique"
        val workDir = File(appContext.filesDir, "jobs/$projectId").apply { mkdirs() }
        val origWav = File(workDir, "original.wav")
        val wantsLossless = cfg.outputFormat == CloudOutputFormat.FLAC || cfg.outputFormat == CloudOutputFormat.WAV

        val uploadFile: File
        val uploadFilename: String
        var tempCopiedUpload: File? = null
        val ext = media.displayName.substringAfterLast('.', "").lowercase()
            .takeIf { it.isNotEmpty() && it.length <= 5 } ?: "mp3"
        val alreadyCompact = ext in setOf("mp3", "m4a", "aac", "ogg", "opus")

        if (!media.hasVideoTrack && !isTrimmed && (alreadyCompact || wantsLossless)) {
            onProgress(CloudProgressUpdate(0.02f, 0, if (isEn) "Preparing file for fast upload…" else "تجهيز الملف للرفع السريع…"))
            val copied = File(workDir, "source_upload.$ext")
            withContext(Dispatchers.IO) {
                appContext.contentResolver.openInputStream(Uri.parse(media.uriString))?.use { src ->
                    copied.outputStream().use { dst -> src.copyTo(dst, 256 * 1024) }
                } ?: error(if (isEn) "Could not read file." else "تعذّر قراءة الملف.")
            }
            val copiedMb = copied.length() / 1048576.0
            // Upload MP3/M4A/AAC/OGG/OPUS directly unless truly huge (>25 MB): re-encoding on phone CPU is slower than uploading!
            val shouldCompressLossy = !wantsLossless && alreadyCompact && copiedMb > 25.0 && ext != "opus" && ext != "ogg"
            val shouldCompressBigLossless = !wantsLossless && !alreadyCompact && copiedMb > 30.0
            if (shouldCompressBigLossless || shouldCompressLossy) {
                val targetBitrate = if (shouldCompressLossy) 160_000 else 192_000
                val tmpWav = File(workDir, "_up_tmp.wav")
                val outM4a = File(workDir, "_upload_fast.m4a")
                onProgress(CloudProgressUpdate(0.03f, 0, if (isEn) "Compressing (${"%.0f".format(copiedMb)} MB)…" else "ضغط سريع (${"%.0f".format(copiedMb)} MB)…"))
                val fastM4a = runCatching {
                    kotlinx.coroutines.withTimeoutOrNull(25_000L) {
                        MediaDecoder.decodeToPcm16WavDirect(appContext, Uri.fromFile(copied), tmpWav) { p ->
                            onProgress(CloudProgressUpdate(0.03f + p * 0.01f, 0, if (isEn) "Preparing (${(p * 100).toInt()}%)…" else "تجهيز (${(p * 100).toInt()}%)…"))
                        }
                        AacM4aExporter.exportFromWav(tmpWav, outM4a, bitrateBps = targetBitrate) { p ->
                            onProgress(CloudProgressUpdate(0.04f + p * 0.01f, 0, if (isEn) "Compressing (${(p * 100).toInt()}%)…" else "ضغط (${(p * 100).toInt()}%)…"))
                        }
                        outM4a
                    }
                }.getOrNull()
                tmpWav.delete()
                if (fastM4a != null && fastM4a.exists() && fastM4a.length() < (copied.length() * 0.80).toLong()) {
                    copied.delete()
                    uploadFile = fastM4a
                    tempCopiedUpload = fastM4a
                    uploadFilename = "${safeStem(media.displayName)}.m4a"
                } else {
                    outM4a.delete()
                    uploadFile = copied
                    tempCopiedUpload = copied
                    uploadFilename = "${safeStem(media.displayName)}.$ext"
                }
            } else {
                uploadFile = copied
                tempCopiedUpload = copied
                uploadFilename = "${safeStem(media.displayName)}.$ext"
            }
        } else {
            // Video / trimmed / big WAV: direct PCM_16 WAV (NO slow `.f32` temp file!), then compress to AAC 256k for fast upload!
            val decodedInfo = MediaDecoder.decodeToPcm16WavDirect(
                context = appContext,
                uri = Uri.parse(media.uriString),
                outputWavFile = origWav,
                trimStartMs = startMs,
                trimEndMs = endMs
            ) { p ->
                onProgress(CloudProgressUpdate(0.01f + p * 0.02f, 0, if (isEn) "Preparing audio: ${(p * 100).toInt()}%" else "تجهيز الصوت: ${(p * 100).toInt()}%"))
            }
            if (!wantsLossless && decodedInfo.totalFrames > 0L && origWav.length() > 25L * 1048576L) {
                onProgress(CloudProgressUpdate(0.035f, 0, if (isEn) "Compressing for fast upload…" else "ضغط سريع للرفع…"))
                val outM4a = File(workDir, "_upload_fast.m4a")
                val ok = runCatching {
                    kotlinx.coroutines.withTimeoutOrNull(25_000L) {
                        AacM4aExporter.exportFromWav(origWav, outM4a, bitrateBps = 192_000) { p ->
                            onProgress(CloudProgressUpdate(0.035f + p * 0.015f, 0, if (isEn) "Compressing (${(p * 100).toInt()}%)…" else "ضغط (${(p * 100).toInt()}%)…"))
                        }
                    } != null
                }.getOrDefault(false)
                if (ok && outM4a.exists() && outM4a.length() < origWav.length()) {
                    uploadFile = outM4a
                    tempCopiedUpload = outM4a
                    uploadFilename = "${safeStem(media.displayName)}.m4a"
                } else {
                    outM4a.delete()
                    uploadFile = origWav
                    uploadFilename = "${safeStem(media.displayName)}.wav"
                }
            } else {
                uploadFile = origWav
                uploadFilename = "${safeStem(media.displayName)}.wav"
            }
        }

        val tUploadStart = System.currentTimeMillis()
        val remoteJobId = try {
            CloudSeparatorClient.submitJob(cfg, uploadFile, uploadFilename, onProgress)
        } finally {
            // Reclaim temp upload immediately after upload finishes or fails!
            tempCopiedUpload?.delete()
        }
        val uploadMs = (System.currentTimeMillis() - tUploadStart).coerceAtLeast(0L)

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
            startedAtMs = separationState.startedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis()
        )
        activeJobStore.save(active)

        return finalizeCloudJob(active, cfg, uploadMs = uploadMs, onProgress = onProgress).also {
            activeJobStore.clear()
        }
    }

    private var lastTimingSummary: String? = null

    private suspend fun finalizeCloudJob(
        active: ActiveCloudJob,
        cfg: CloudConfig,
        uploadMs: Long = 0L,
        onProgress: (CloudProgressUpdate) -> Unit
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
            startedAtMs = System.currentTimeMillis(),
            onProgress = onProgress
        )

        val tDecodeStart = System.currentTimeMillis()
        onProgress(CloudProgressUpdate(0.92f, 3, if (isEn) "Preparing stems for playback…" else "تجهيز المسارات للتشغيل…"))
        var vocMp3: File? = null
        var instMp3: File? = null
        val extraWavs = linkedMapOf<String, String>()
        val extraMp3s = linkedMapOf<String, String>()
        coroutineScope {
            val vDef = res.vocalsFile?.let { vf ->
                async(Dispatchers.IO) {
                    AudioDecodeHelper.ensureWavStem(
                        appContext, vf, vocWav, workDir, "voc_tmp.f32",
                        keepRawMp3Path = File(workDir, "vocals_src.mp3"),
                        onProgress = { p ->
                            onProgress(CloudProgressUpdate(0.92f + p * 0.06f, 3, if (isEn) "Preparing audio: ${(p * 100).toInt()}%" else "تجهيز الصوت: ${(p * 100).toInt()}%"))
                        }
                    )
                }
            }
            val iDef = res.instrumentalFile?.let { inf ->
                async(Dispatchers.IO) {
                    AudioDecodeHelper.ensureWavStem(
                        appContext, inf, instWav, workDir, "inst_tmp.f32",
                        keepRawMp3Path = File(workDir, "instrumental_src.mp3")
                    )
                }
            }
            val extrasDef = res.extraStemFiles.map { (stemKey, file) ->
                async(Dispatchers.IO) {
                    val targetWav = File(workDir, "$stemKey.wav")
                    val savedMp3 = AudioDecodeHelper.ensureWavStem(
                        appContext, file, targetWav, workDir, "${stemKey}_tmp.f32",
                        keepRawMp3Path = File(workDir, "${stemKey}_src.mp3")
                    )
                    Triple(stemKey, targetWav.absolutePath, savedMp3?.absolutePath)
                }
            }
            vocMp3 = vDef?.await()
            instMp3 = iDef?.await()
            for (ed in extrasDef) {
                val (k, wp, mp) = ed.await()
                extraWavs[k] = wp
                if (mp != null) extraMp3s[k] = mp
            }
        }

        val detected = if (active.presetId == CloudPreset.PODCAST.id) {
            onProgress(CloudProgressUpdate(0.985f, 3, if (isEn) "Detecting gaps…" else "تحليل السكاتات تلقائياً…"))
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
            wasTrimmedVideo = active.hasVideoTrack && active.isTrimmed,
            modelId = active.modelId,
            presetId = active.presetId,
            vocalsWavPath = vocWav.absolutePath,
            instrumentalWavPath = instWav.absolutePath,
            originalWavPath = origWav.takeIf { it.exists() }?.absolutePath,
            segments = detected,
            extraStems = extraWavs,
            mp3VocalsPath = vocMp3?.absolutePath,
            mp3InstPath = instMp3?.absolutePath,
            extraStemsMp3 = extraMp3s,
            remoteJobId = res.jobId,
            musicalKey = res.musicalKey,
            bpm = res.bpm
        )
        withContext(Dispatchers.IO) {
            projectStore.save(project)
        }
        onProgress(CloudProgressUpdate(0.995f, 3, if (isEn) "Opening mixer…" else "فتح الميكسر…"))

        // Warm up peak cache asynchronously so Studio opens instantaneously!
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                WaveformExtractor.extractPeaks(vocWav, 240, project.vocPeaksCache())
                WaveformExtractor.extractPeaks(instWav, 240, project.instPeaksCache())
            }
        }

        if (!origWav.exists()) {
            scheduleBackgroundOriginalPrep(project, vocWav, origWav)
        }
        val decodeMs = (System.currentTimeMillis() - tDecodeStart).coerceAtLeast(0L)
        val totalMs = (System.currentTimeMillis() - active.startedAtMs).coerceAtLeast(1L)
        val gpuSec = res.serverGpuSeconds?.toInt() ?: (res.gpuWaitMs / 1000L).toInt()
        lastTimingSummary = buildString {
            append(if (isEn) "Done in ${totalMs / 1000}s" else "تم في ${totalMs / 1000}ث")
            if (uploadMs > 0L) append(if (isEn) " • up ${uploadMs / 1000}s" else " • رفع ${uploadMs / 1000}ث")
            append(if (isEn) " • GPU ${gpuSec}s" else " • GPU ${gpuSec}ث")
            append(if (isEn) " • dl ${res.downloadMs / 1000}s" else " • تحميل ${res.downloadMs / 1000}ث")
            append(if (isEn) " • dec ${decodeMs / 1000}s" else " • فك ${decodeMs / 1000}ث")
        }
        return project to totalMs
    }

    private fun scheduleBackgroundOriginalPrep(project: StudioProject, vocWav: File, origWav: File) {
        if (!preparingOrigIds.add(project.id)) return
        if (activeProject?.id == project.id) {
            isPreparingOriginal = true
            originalPrepError = null
        }
        viewModelScope.launch(Dispatchers.IO) {
            try {
                runCatching {
                    val decoded = MediaDecoder.decodeToPcm16WavDirect(appContext, Uri.parse(project.sourceUri), origWav)
                    val vocSr = AudioGainUtils.readWavHeader(vocWav).sampleRateHz
                    if (decoded.sampleRateHz != vocSr) {
                        val tmpPcm = File(origWav.parentFile, "orig_align.f32")
                        val alignedWav = File(origWav.parentFile, "orig_aligned.wav")
                        val info = MediaDecoder.decodeToFloatPcmFile(appContext, Uri.parse(project.sourceUri), tmpPcm)
                        AudioDecodeHelper.writeResampledWav(tmpPcm, alignedWav, info.sampleRateHz, info.channels, vocSr)
                        tmpPcm.delete()
                        origWav.delete()
                        alignedWav.renameTo(origWav)
                    }
                    check(origWav.exists() && origWav.length() > 44L) { if (isEn) "Could not prepare original audio" else "تعذّر تجهيز الصوت الأصلي" }
                    val latestProj = projectStore.listAll().firstOrNull { it.id == project.id } ?: project
                    projectStore.save(latestProj.copy(originalWavPath = origWav.absolutePath))
                    withContext(Dispatchers.Main) {
                        if (activeProject?.id == project.id) {
                            activeProject = activeProject?.copy(originalWavPath = origWav.absolutePath)
                            player?.setOriginalWav(origWav)
                            isPreparingOriginal = false
                            originalPrepError = null
                        }
                    }
                }.onFailure {
                    origWav.delete()
                    withContext(Dispatchers.Main) {
                        if (activeProject?.id == project.id) {
                            isPreparingOriginal = false
                            originalPrepError = if (isEn) "Original unavailable" else "الأصلي غير متاح"
                        }
                    }
                }
            } finally {
                preparingOrigIds.remove(project.id)
            }
        }
    }

    fun startJumpcutOnly() {
        val media = importedMedia ?: return
        val isTrimmed = media.durationMs > 2000L && (trimStartMs > 500L || (trimEndMs > 500L && trimEndMs < media.durationMs - 1000L))
        val unique = UUID.randomUUID().toString().replace("-", "").take(6)
        val projectId = "jc_${System.currentTimeMillis().toString(36)}_$unique"
        separationState = SeparationUiState(isRunning = true, progress = 0.2f, statusText = if (isEn) "Preparing file…" else "جاري تجهيز الملف…")

        viewModelScope.launch {
            runCatching {
                val workDir = File(appContext.filesDir, "jobs/$projectId").apply { mkdirs() }
                val pcmFile = File(workDir, "input.f32")
                val origWav = File(workDir, "original.wav")
                val silentWav = File(workDir, "instrumental.wav")

                val decoded = MediaDecoder.decodeToFloatPcmFile(
                    appContext, Uri.parse(media.uriString), pcmFile,
                    if (isTrimmed) trimStartMs else 0L,
                    if (isTrimmed) trimEndMs else null
                ) { p ->
                    separationState = SeparationUiState(isRunning = true, progress = p * 0.7f, statusText = if (isEn) "Preparing audio: ${(p * 100).toInt()}%" else "تجهيز الصوت: ${(p * 100).toInt()}%")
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
                    wasTrimmedVideo = media.hasVideoTrack && isTrimmed,
                    modelId = "jumpcut",
                    presetId = "jumpcut",
                    vocalsWavPath = origWav.absolutePath,
                    instrumentalWavPath = silentWav.absolutePath,
                    originalWavPath = origWav.absolutePath,
                    segments = detected,
                    isJumpcutOnly = true
                )
                withContext(Dispatchers.IO) {
                    projectStore.save(project)
                    WaveformExtractor.extractPeaks(origWav, 240, project.vocPeaksCache())
                }
                gapConfig = cfg
                project
            }.onSuccess { project ->
                separationState = SeparationUiState(isRunning = false)
                refreshProjectsAndStorage()
                openProjectInStudio(project)
            }.onFailure { err ->
                val msg = if (isEn) "Error: ${err.localizedMessage}" else "خطأ: ${err.localizedMessage}"
                separationState = SeparationUiState(isRunning = false, statusText = msg)
                snackbarMessage = msg
            }
        }
    }

    fun openProjectInStudio(project: StudioProject) {
        val rawVocFile = File(project.vocalsWavPath)
        val rawInstFile = File(project.instrumentalWavPath)
        val needsLazyDecode = (!rawVocFile.exists() && project.mp3VocalsPath?.let { File(it).exists() } == true) ||
            (!rawInstFile.exists() && project.mp3InstPath?.let { File(it).exists() } == true)
        if (needsLazyDecode) {
            snackbarMessage = if (isEn) "Preparing track for Studio…" else "جاري تجهيز المسار للاستوديو…"
            viewModelScope.launch {
                val prepared = withContext(Dispatchers.IO) {
                    val dir = (project.projectDir() ?: File(appContext.filesDir, "jobs/${project.id}")).apply { mkdirs() }
                    val vocTarget = File(dir, "vocals.wav")
                    val instTarget = File(dir, "instrumental.wav")
                    val vocSrc = project.mp3VocalsPath?.let { File(it) }?.takeIf { it.exists() }
                    val instSrc = project.mp3InstPath?.let { File(it) }?.takeIf { it.exists() }
                    if (!vocTarget.exists() && vocSrc != null) {
                        AudioDecodeHelper.ensureWavStem(appContext, vocSrc, vocTarget, dir, "voc_l.f32")
                    }
                    if (!instTarget.exists() && instSrc != null) {
                        AudioDecodeHelper.ensureWavStem(appContext, instSrc, instTarget, dir, "inst_l.f32")
                    }
                    val extraWavs = project.extraStems.toMutableMap()
                    for ((k, mp) in project.extraStemsMp3) {
                        val src = File(mp)
                        val dst = File(dir, "$k.wav")
                        if (src.exists() && !dst.exists()) {
                            AudioDecodeHelper.ensureWavStem(appContext, src, dst, dir, "${k}_l.f32")
                        }
                        if (dst.exists()) extraWavs[k] = dst.absolutePath
                    }
                    val resolvedVoc = if (vocTarget.exists()) vocTarget.absolutePath else instTarget.absolutePath
                    val resolvedInst = if (instTarget.exists()) instTarget.absolutePath else vocTarget.absolutePath
                    project.copy(vocalsWavPath = resolvedVoc, instrumentalWavPath = resolvedInst, extraStems = extraWavs).also {
                        projectStore.save(it)
                    }
                }
                openProjectInStudioReady(prepared)
            }
            return
        }
        openProjectInStudioReady(project)
    }

    private fun openProjectInStudioReady(project: StudioProject) {
        player?.close()
        activeProject = project
        selectedTab = 2
        exportMessage = null
        lastExport = null
        positionMs = 0L
        isPlaying = false
        loopStartMs = null
        loopEndMs = null
        stemLevels = emptyMap()
        extraStemPeaks = emptyMap()
        mixerState = when {
            project.isJumpcutOnly || project.keepModeId == CloudKeepMode.VOCALS.id -> {
                MixerState(vocalsGain = 1f, instrumentalGain = 0f, instrumentalMuted = true)
            }
            project.keepModeId == CloudKeepMode.INSTRUMENTAL.id -> {
                MixerState(vocalsGain = 0f, vocalsMuted = true, instrumentalGain = 1f)
            }
            project.extraStems.isNotEmpty() -> {
                MixerState(stemGains = project.extraStems.keys.associateWith { 1.0f })
            }
            else -> MixerState()
        }

        val vocFile = File(project.vocalsWavPath)
        val instFile = File(project.instrumentalWavPath)
        if (!vocFile.exists()) {
            snackbarMessage = if (isEn) "Audio file not found on device" else "ملف الصوت غير موجود على الجهاز"
            return
        }
        val origFile = project.originalWavPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 44L }
        isPreparingOriginal = false
        originalPrepError = null
        val extraFiles = project.extraStems.mapValues { File(it.value) }.filterValues { it.exists() }
        val newPlayer = MultiTrackPlayer(
            initialOriginalWav = origFile,
            vocalsWav = vocFile,
            instrumentalWav = instFile,
            extraStemWavs = extraFiles,
            appContext = appContext,
            onAutoPaused = {
                mainHandler.post {
                    isPlaying = false
                    stemLevels = emptyMap()
                    updateMediaSessionState(false)
                }
            }
        )
        newPlayer.updateMixer(mixerState)
        player = newPlayer
        durationMs = newPlayer.durationMs
        sampleRateHz = newPlayer.sampleRateHz
        // Automatically prepare aligned original.wav for A/B comparison (fixes batch & non-video songs!)
        if (!project.isJumpcutOnly && origFile == null && project.sourceUri.isNotBlank()) {
            val dir = project.projectDir() ?: File(appContext.filesDir, "jobs/${project.id}").apply { mkdirs() }
            scheduleBackgroundOriginalPrep(project, vocFile, File(dir, "original.wav"))
        }
        val subtitle = buildList {
            add(if (project.isJumpcutOnly) "Auto-Jumpcut" else project.modelId)
            project.bpm?.let { add("$it BPM") }
            project.musicalKey?.let { add(it) }
        }.joinToString(" • ")
        mediaController.updateMetadata(project.title, subtitle, newPlayer.durationMs)
        updateMediaSessionState(false)

        gapHistory.reset(project.segments)
        syncGapHistory(gapHistory.current, persist = false)

        viewModelScope.launch {
            val (vPeaks, iPeaks, ePeaks) = withContext(Dispatchers.IO) {
                val vp = WaveformExtractor.extractPeaks(vocFile, 240, project.vocPeaksCache())
                val ip = if (project.isJumpcutOnly) FloatArray(0) else WaveformExtractor.extractPeaks(instFile, 240, project.instPeaksCache())
                val ep = extraFiles.mapValues { (k, f) ->
                    WaveformExtractor.extractPeaks(f, 180, f.parentFile?.let { File(it, "${k}_peaks.bin") })
                }
                Triple(vp, ip, ep)
            }
            vocalsPeaks = vPeaks
            instrumentalPeaks = iPeaks
            extraStemPeaks = ePeaks
            projectThumbs = projectThumbs + (project.id to vPeaks)
        }
    }

    fun renameProject(project: StudioProject, newTitle: String) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) { projectStore.rename(project.id, newTitle) } ?: return@launch
            refreshProjectsAndStorage()
            if (activeProject?.id == project.id) activeProject = updated
            snackbarMessage = if (isEn) "Renamed" else "تم تغيير الاسم"
        }
    }

    fun deleteProject(project: StudioProject) {
        if (activeProject?.id == project.id) {
            player?.close()
            player = null
            activeProject = null
            vocalsPeaks = FloatArray(0)
            instrumentalPeaks = FloatArray(0)
            extraStemPeaks = emptyMap()
            stemLevels = emptyMap()
            segments = emptyList()
            updateMediaSessionState(false)
        }
        viewModelScope.launch(Dispatchers.IO) {
            projectStore.delete(project.id)
            File(appContext.filesDir, "jobs/${project.id}").deleteRecursively()
            withContext(Dispatchers.Main) {
                refreshProjectsAndStorage()
                snackbarMessage = if (isEn) "Project deleted" else "تم حذف المشروع"
            }
        }
    }

    fun togglePlayback() {
        val p = player ?: return
        if (isPlaying) {
            p.stop()
            isPlaying = false
            stemLevels = emptyMap()
            updateMediaSessionState(false)
        } else {
            val start = if (positionMs >= durationMs - 80L) 0L else positionMs
            val lA = loopStartMs
            val lB = loopEndMs
            val hasValidLoop = lA != null && lB != null && lB - lA >= 250L
            val hasCuts = segments.any { it.action == com.naqistudio.app.ml.vad.SegmentAction.CUT }
            isPlaying = true
            updateMediaSessionState(true)
            if (hasValidLoop) {
                p.play(
                    startMs = lA!!,
                    endMs = lB!!,
                    loop = true,
                    onPositionMs = { pos -> mainHandler.post { positionMs = pos } },
                    onStemLevels = { lvls -> mainHandler.post { stemLevels = lvls } },
                    onFinished = { mainHandler.post { isPlaying = false; stemLevels = emptyMap(); updateMediaSessionState(false) } }
                )
            } else if (skipGapsLive && hasCuts) {
                val keptRanges = GapRemoverEngine.keptPreviewSegments(segments)
                    .filter { it.endMs > start }
                    .map { maxOf(it.startMs, start) to it.endMs }
                if (keptRanges.isEmpty()) { isPlaying = false; updateMediaSessionState(false); return }
                p.playSequence(
                    ranges = keptRanges,
                    onPositionMs = { pos -> mainHandler.post { positionMs = pos } },
                    onStemLevels = { lvls -> mainHandler.post { stemLevels = lvls } },
                    onOriginalMismatch = { mainHandler.post { snackbarMessage = if (isEn) "Aligning original (A/B)…" else "جاري محاذاة الأصلي (A/B)…" } },
                    onFinished = { mainHandler.post { isPlaying = false; stemLevels = emptyMap(); updateMediaSessionState(false) } }
                )
            } else {
                p.play(
                    startMs = start,
                    onPositionMs = { pos -> mainHandler.post { positionMs = pos } },
                    onStemLevels = { lvls -> mainHandler.post { stemLevels = lvls } },
                    onFinished = { mainHandler.post { isPlaying = false; stemLevels = emptyMap(); updateMediaSessionState(false) } }
                )
            }
        }
    }

    fun seekToMs(ms: Long) {
        val target = ms.coerceIn(0L, durationMs)
        positionMs = target
        val p = player ?: return
        val hasCuts = segments.any { it.action == com.naqistudio.app.ml.vad.SegmentAction.CUT }
        val lA = loopStartMs
        val lB = loopEndMs
        val hasValidLoop = lA != null && lB != null && lB - lA >= 250L
        if (isPlaying && skipGapsLive && hasCuts && !hasValidLoop) {
            val keptRanges = GapRemoverEngine.keptPreviewSegments(segments)
                .filter { it.endMs > target }
                .map { maxOf(it.startMs, target) to it.endMs }
            if (keptRanges.isEmpty()) {
                p.stop()
                isPlaying = false
                stemLevels = emptyMap()
                updateMediaSessionState(false)
            } else {
                p.playSequence(
                    ranges = keptRanges,
                    onPositionMs = { pos -> mainHandler.post { positionMs = pos } },
                    onStemLevels = { lvls -> mainHandler.post { stemLevels = lvls } },
                    onOriginalMismatch = { mainHandler.post { snackbarMessage = if (isEn) "Aligning original (A/B)…" else "جاري محاذاة الأصلي (A/B)…" } },
                    onFinished = { mainHandler.post { isPlaying = false; stemLevels = emptyMap(); updateMediaSessionState(false) } }
                )
            }
        } else {
            p.seekToMs(target)
        }
        updateMediaSessionState(isPlaying)
    }

    fun updateMixer(state: MixerState) {
        mixerState = state
        player?.updateMixer(state)
    }

    fun updateGapConfig(cfg: GapDetectorConfig) {
        gapConfig = cfg
    }

    fun toggleMastering(enabled: Boolean) {
        masteringEnabled = enabled
    }

    fun updateMasterTarget(target: MasterTarget) {
        masterTarget = target
    }

    fun updateEqSettings(eq: EqSettings) {
        eqSettings = eq
    }

    fun toggleAutoDuck(enabled: Boolean) {
        autoDuckEnabled = enabled
    }

    fun setLoopA() {
        loopStartMs = positionMs.coerceIn(0L, durationMs)
        if (loopEndMs != null && loopEndMs!! <= loopStartMs!!) loopEndMs = null
        snackbarMessage = if (isEn) "Loop start (A): ${loopStartMs!! / 1000}s" else "بداية التكرار (A): ${loopStartMs!! / 1000}s"
    }

    fun setLoopB() {
        val a = loopStartMs ?: 0L
        if (positionMs > a + 250L) {
            loopStartMs = a
            loopEndMs = positionMs.coerceIn(a + 250L, durationMs)
            snackbarMessage = if (isEn) "A-B Loop active (${a / 1000}s → ${loopEndMs!! / 1000}s)" else "تم تفعيل A-B Loop (${a / 1000}s → ${loopEndMs!! / 1000}s)"
        }
    }

    fun clearLoop() {
        loopStartMs = null
        loopEndMs = null
    }

    fun applyExportProfile(profile: ExportProfile) {
        masteringEnabled = profile.enableMastering
        masterTarget = profile.masterTarget
        eqSettings = profile.eqSettings
        autoDuckEnabled = profile.enableAutoDuck
        if (profile.muteVocalsForKaraoke) {
            updateMixer(mixerState.copy(vocalsMuted = true, instrumentalMuted = false, abCompareOriginal = false))
        }
        exportAudio(profile.formatId)
    }

    fun toggleProjectSelection(projectId: String) {
        selectedProjectIds = if (projectId in selectedProjectIds) {
            selectedProjectIds - projectId
        } else {
            selectedProjectIds + projectId
        }
    }

    fun clearProjectSelection() {
        selectedProjectIds = emptySet()
    }

    fun deleteSelectedProjects() {
        val targets = savedProjects.filter { it.id in selectedProjectIds }
        if (targets.isEmpty()) return
        targets.forEach { deleteProject(it) }
        selectedProjectIds = emptySet()
    }

    fun compactProjectStorage(project: StudioProject) {
        viewModelScope.launch {
            val freed = withContext(Dispatchers.IO) {
                var bytes = 0L
                val dir = project.projectDir()
                if (dir != null && dir.exists()) {
                    val orig = File(dir, "original.wav")
                    if (orig.exists() && !project.isJumpcutOnly) {
                        bytes += orig.length()
                        orig.delete()
                        projectStore.save(project.copy(originalWavPath = null))
                    }
                    dir.listFiles { f -> f.name.endsWith(".tmp") || f.name.endsWith(".f32") }?.forEach {
                        bytes += it.length()
                        it.delete()
                    }
                }
                bytes
            }
            if (activeProject?.id == project.id && !project.isJumpcutOnly) {
                activeProject = activeProject?.copy(originalWavPath = null)
                player?.setOriginalWav(null)
            }
            refreshProjectsAndStorage()
            snackbarMessage = if (freed > 0L) { if (isEn) "Saved ${AudioGainUtils.formatSizeMb(freed)}" else "تم توفير ${AudioGainUtils.formatSizeMb(freed)}" } else { if (isEn) "Already compressed" else "المشروع مضغوط بالفعل" }
        }
    }

    fun exportSelectedAsZip() {
        val targets = savedProjects.filter { it.id in selectedProjectIds }
        if (targets.isEmpty()) return
        viewModelScope.launch {
            snackbarMessage = if (isEn) "Preparing ZIP archive…" else "جاري تجهيز ملف ZIP…"
            runCatching {
                val outZip = File(appContext.cacheDir, "exports/Naqi_Batch_${System.currentTimeMillis() / 1000}.zip")
                outZip.parentFile?.mkdirs()
                withContext(Dispatchers.IO) {
                    java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(outZip.outputStream(), 128 * 1024)).use { zos ->
                        val buf = ByteArray(128 * 1024)
                        for (proj in targets) {
                            val folder = safeStem(proj.title)
                            val rawFiles = listOfNotNull(
                                proj.mp3VocalsPath?.let { File(it) }?.takeIf { it.exists() }?.let { "${folder}/vocals.${it.extension}" to it },
                                proj.mp3InstPath?.let { File(it) }?.takeIf { it.exists() }?.let { "${folder}/instrumental.${it.extension}" to it }
                            )
                            val fallbackFiles = if (rawFiles.isEmpty()) {
                                listOfNotNull(
                                    File(proj.vocalsWavPath).takeIf { it.exists() }?.let { "${folder}/vocals.wav" to it },
                                    File(proj.instrumentalWavPath).takeIf { it.exists() }?.let { "${folder}/instrumental.wav" to it }
                                )
                            } else rawFiles
                            for ((entryName, file) in fallbackFiles) {
                                zos.putNextEntry(java.util.zip.ZipEntry(entryName))
                                file.inputStream().use { fis ->
                                    while (true) {
                                        val r = fis.read(buf)
                                        if (r <= 0) break
                                        zos.write(buf, 0, r)
                                    }
                                }
                                zos.closeEntry()
                            }
                        }
                    }
                }
                PublicExporter.saveToDownloads(appContext, outZip, outZip.name, "application/zip").also { outZip.delete() }
            }.onSuccess { res ->
                lastExport = res
                selectedProjectIds = emptySet()
                snackbarMessage = if (isEn) "Saved ${targets.size} projects to ${res.displayPath}" else "تم حفظ ${targets.size} مشاريع في ${res.displayPath}"
            }.onFailure { err ->
                snackbarMessage = if (isEn) "ZIP failed: ${err.localizedMessage}" else "فشل ZIP: ${err.localizedMessage}"
            }
        }
    }

    fun resizeSegmentEdge(index: Int, moveStart: Boolean, newMs: Long, recordUndo: Boolean = true) {
        syncGapHistory(gapHistory.resizeSegmentEdge(index, moveStart, newMs, minSegmentMs = 180L, recordUndo = recordUndo))
    }

    fun transcribeActiveProject(language: String = "auto") {
        val proj = activeProject ?: return
        val cfg = cloudConfig
        if (!cfg.isConfigured || cfg.apiToken.isBlank()) {
            snackbarMessage = if (isEn) "Connect server first" else "اربط السيرفر أولاً"
            return
        }
        val vocSrc = proj.mp3VocalsPath?.let(::File)?.takeIf { it.exists() }
            ?: File(proj.vocalsWavPath).takeIf { it.exists() }
            ?: return
        isTranscribing = true
        exportMessage = if (isEn) "Compressing vocals for fast upload…" else "تجهيز الصوت للرفع السريع…"
        viewModelScope.launch {
            val tStart = System.currentTimeMillis()
            runCatching {
                val extLower = vocSrc.extension.lowercase()
                val needsCompress = vocSrc.length() > 12L * 1048576L && (extLower == "wav" || extLower == "flac")
                val uploadFile = if (needsCompress) {
                    val tmpWav = if (extLower == "wav") vocSrc else File(appContext.cacheDir, "_tr_voc.wav")
                    val tmpM4a = File(appContext.cacheDir, "_tr_voc.m4a")
                    val compressed = runCatching {
                        kotlinx.coroutines.withTimeoutOrNull(20_000L) {
                            if (extLower != "wav") {
                                MediaDecoder.decodeToPcm16WavDirect(appContext, Uri.fromFile(vocSrc), tmpWav)
                            }
                            val hdr = runCatching { AudioGainUtils.readWavHeader(tmpWav) }.getOrNull()
                            if (hdr != null && hdr.audioFormat == 1 && hdr.bitsPerSample == 16) {
                                AacM4aExporter.exportFromWav(tmpWav, tmpM4a, bitrateBps = 64_000)
                                tmpM4a
                            } else null
                        }
                    }.getOrNull()
                    if (tmpWav !== vocSrc) tmpWav.delete()
                    if (compressed != null && compressed.exists() && compressed.length() in 1L until vocSrc.length()) {
                        compressed
                    } else {
                        tmpM4a.delete()
                        vocSrc
                    }
                } else {
                    vocSrc
                }
                mainHandler.post {
                    exportMessage = if (isEn) "Transcribing lyrics…" else "استخراج الكلمات…"
                }
                val tr = CloudSeparatorClient.transcribeVocals(cfg.serverUrl, cfg.apiToken, uploadFile, language)
                if (uploadFile !== vocSrc) uploadFile.delete()
                tr
            }.onSuccess { tr ->
                if (tr.srt.isBlank()) {
                    exportMessage = if (isEn) "No clear speech detected" else "لم يتم اكتشاف كلام واضح"
                    snackbarMessage = exportMessage
                } else {
                    val elapsedSec = ((System.currentTimeMillis() - tStart) / 1000L).coerceAtLeast(1L)
                    val updated = proj.copy(
                        transcriptSrt = tr.srt,
                        transcriptWordsJson = tr.linesJson,
                        updatedAtEpochMs = System.currentTimeMillis()
                    )
                    activeProject = updated
                    withContext(Dispatchers.IO) { projectStore.save(updated) }
                    exportMessage = if (isEn) "Lyrics ready (${tr.language} • ${elapsedSec}s)" else "تم استخراج الكلمات (${tr.language} • ${elapsedSec}ث)"
                    snackbarMessage = if (isEn) "Lyrics ready" else "تم استخراج الكلمات"
                }
            }.onFailure { err ->
                exportMessage = if (isEn) "Lyrics failed: ${err.localizedMessage}" else "فشل استخراج الكلمات: ${err.localizedMessage}"
                snackbarMessage = exportMessage
            }
            isTranscribing = false
        }
    }

    fun exportTranscriptSrt() {
        val proj = activeProject ?: return
        val srt = proj.transcriptSrt?.takeIf { it.isNotBlank() } ?: return
        isStudioBusy = true
        viewModelScope.launch {
            runCatching {
                val tmp = File(appContext.cacheDir, "exports/${safeStem(proj.title)}.srt")
                tmp.parentFile?.mkdirs()
                tmp.writeText(srt, Charsets.UTF_8)
                PublicExporter.saveToDownloads(appContext, tmp, "${safeStem(proj.title)}.srt", "application/x-subrip")
                    .also { tmp.delete() }
            }.onSuccess { res ->
                lastExport = res
                exportMessage = if (isEn) "Saved subtitles to ${res.displayPath}" else "تم حفظ ملف الترجمة في ${res.displayPath}"
                snackbarMessage = if (isEn) "SRT saved" else "تم حفظ ملف SRT"
            }.onFailure { err ->
                exportMessage = if (isEn) "SRT save failed: ${err.localizedMessage}" else "فشل حفظ SRT: ${err.localizedMessage}"
                snackbarMessage = exportMessage
            }
            isStudioBusy = false
        }
    }

    fun toggleSkipGapsLive() {
        skipGapsLive = !skipGapsLive
        if (isPlaying) {
            // Restart from current spot honoring new Skip Gaps toggle seamlessly
            togglePlayback()
            togglePlayback()
        }
    }

    fun updateSearchQuery(q: String) {
        searchQuery = q
    }

    fun updateLibraryFilter(filter: String) {
        libraryFilter = filter
    }

    fun analyzeGaps() {
        val proj = activeProject ?: return
        isStudioBusy = true
        exportMessage = if (isEn) "Analyzing…" else "جاري التحليل…"
        viewModelScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val inst = if (proj.isJumpcutOnly) null else File(proj.instrumentalWavPath)
                    GapRemoverEngine.analyzeDualStemsWav(File(proj.vocalsWavPath), inst, gapConfig)
                }
            }.onSuccess { detected ->
                gapHistory.reset(detected)
                syncGapHistory(detected)
                val stats = GapRemoverEngine.computeStats(detected, gapConfig.speedUpFactor)
                val msg = if (stats.gapCount == 0) { if (isEn) "No long gaps — lower threshold and retry" else "مفيش فراغات طويلة — قلّل الحد وجرّب" } else { if (isEn) "Found ${stats.gapCount} gaps" else "تم اكتشاف ${stats.gapCount} فراغ" }
                exportMessage = msg
                snackbarMessage = msg
            }.onFailure { err ->
                val msg = if (isEn) "Analysis failed: ${err.localizedMessage}" else "فشل التحليل: ${err.localizedMessage}"
                exportMessage = msg
                snackbarMessage = msg
            }
            isStudioBusy = false
        }
    }

    fun toggleSegment(index: Int) {
        syncGapHistory(gapHistory.toggleSegmentAt(index, gapConfig.defaultGapAction))
    }

    fun undoGapEdit() {
        syncGapHistory(gapHistory.undo())
    }

    fun redoGapEdit() {
        syncGapHistory(gapHistory.redo())
    }

    private fun syncGapHistory(list: List<KeepSegment>, persist: Boolean = true) {
        segments = list
        canUndo = gapHistory.canUndo
        canRedo = gapHistory.canRedo
        if (!persist) return
        val proj = activeProject ?: return
        val updated = proj.copy(segments = list, updatedAtEpochMs = System.currentTimeMillis())
        activeProject = updated
        viewModelScope.launch(Dispatchers.IO) {
            projectStore.save(updated)
        }
    }

    fun previewSelectedGaps() {
        val p = player ?: return
        val gapRanges = GapRemoverEngine.selectedGapSegments(segments).map { it.startMs to it.endMs }
        if (gapRanges.isEmpty()) return
        isPlaying = true
        p.playSequence(
            ranges = gapRanges,
            onPositionMs = { pos -> mainHandler.post { positionMs = pos } },
            onRangeChanged = { idx, s, e -> mainHandler.post { exportMessage = if (isEn) "Gap ${idx + 1}/${gapRanges.size}: ${s / 1000}s → ${e / 1000}s" else "فراغ ${idx + 1}/${gapRanges.size}: ${s / 1000}s → ${e / 1000}s" } },
            onStemLevels = { lvls -> mainHandler.post { stemLevels = lvls } },
            onOriginalMismatch = { mainHandler.post { snackbarMessage = if (isEn) "Aligning original (A/B)…" else "جاري محاذاة الأصلي (A/B)…" } },
            onFinished = { mainHandler.post { isPlaying = false; stemLevels = emptyMap() } }
        )
    }

    fun previewAfterCuts() {
        val p = player ?: return
        val keptRanges = GapRemoverEngine.keptPreviewSegments(segments).map { it.startMs to it.endMs }
        if (keptRanges.isEmpty()) return
        isPlaying = true
        exportMessage = if (isEn) "Previewing after cuts…" else "معاينة بعد القص…"
        p.playSequence(
            ranges = keptRanges,
            onPositionMs = { pos -> mainHandler.post { positionMs = pos } },
            onRangeChanged = { _, _, _ -> },
            onStemLevels = { lvls -> mainHandler.post { stemLevels = lvls } },
            onOriginalMismatch = { mainHandler.post { snackbarMessage = if (isEn) "Aligning original (A/B)…" else "جاري محاذاة الأصلي (A/B)…" } },
            onFinished = { mainHandler.post { isPlaying = false; stemLevels = emptyMap(); exportMessage = if (isEn) "Preview ended" else "انتهت المعاينة" } }
        )
    }

    fun exportRawStemMp3(rawPath: String?, suffix: String) {
        val proj = activeProject ?: return
        if (rawPath.isNullOrBlank()) return
        val src = File(rawPath)
        if (!src.exists()) return
        val ext = src.extension.lowercase().ifEmpty { "mp3" }
        val mime = when (ext) {
            "flac" -> "audio/flac"
            "m4a", "mp4" -> "audio/mp4"
            "ogg", "opus" -> "audio/ogg"
            "wav" -> "audio/wav"
            else -> "audio/mpeg"
        }
        isStudioBusy = true
        exportMessage = if (isEn) "Saving ${ext.uppercase()}…" else "حفظ ${ext.uppercase()}…"
        viewModelScope.launch {
            runCatching {
                PublicExporter.saveToDownloads(appContext, src, "${safeStem(proj.title)}_$suffix.$ext", mime)
            }.onSuccess { res ->
                lastExport = res
                exportMessage = if (isEn) "Saved to ${res.displayPath}" else "تم الحفظ في ${res.displayPath}"
                snackbarMessage = if (isEn) "Saved ${ext.uppercase()} to Downloads/NaqiStudio" else "تم حفظ ${ext.uppercase()} في Downloads/NaqiStudio"
            }.onFailure { err ->
                exportMessage = if (isEn) "Failed: ${err.localizedMessage}" else "فشل: ${err.localizedMessage}"
                snackbarMessage = exportMessage
            }
            isStudioBusy = false
        }
    }

    /** Only applies gap cuts on export when the user explicitly turned on Skip/Apply Gaps (`skipGapsLive`). */
    private fun effectiveExportSegments(): List<KeepSegment> =
        if (skipGapsLive && segments.isNotEmpty()) segments else listOf(KeepSegment(0L, durationMs))

    fun exportExtraStem(stemKey: String, asMp3: Boolean) {
        val proj = activeProject ?: return
        if (asMp3) {
            exportRawStemMp3(proj.extraStemsMp3[stemKey], stemKey)
            return
        }
        val wavPath = proj.extraStems[stemKey] ?: return
        isStudioBusy = true
        exportMessage = if (isEn) "Exporting $stemKey…" else "تصدير $stemKey…"
        viewModelScope.launch {
            runCatching {
                val stem = safeStem(proj.title)
                val tmpDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val segs = effectiveExportSegments()
                val tmpWav = File(tmpDir, "${stem}_$stemKey.wav")
                withContext(Dispatchers.IO) {
                    GapRemoverEngine.renderWavWithSegments(File(wavPath), tmpWav, segs, gapConfig.crossfadeMs, gapConfig.speedUpFactor)
                    applyPostMixMasterIfNeeded(tmpWav)
                }
                PublicExporter.saveToDownloads(appContext, tmpWav, "${stem}_$stemKey.wav", "audio/wav").also { tmpWav.delete() }
            }.onSuccess { res ->
                lastExport = res
                exportMessage = if (isEn) "Saved to ${res.displayPath}" else "تم الحفظ في ${res.displayPath}"
                snackbarMessage = if (isEn) "Exported to Downloads/NaqiStudio" else "تم التصدير إلى Downloads/NaqiStudio"
            }.onFailure { err ->
                exportMessage = if (isEn) "Failed: ${err.localizedMessage}" else "فشل: ${err.localizedMessage}"
                snackbarMessage = exportMessage
            }
            isStudioBusy = false
        }
    }

    private fun renderActiveMixToWav(
        proj: StudioProject,
        outWav: File,
        segs: List<KeepSegment>,
        outputFormat: WavWriter.Format = WavWriter.Format.PCM_16,
        speedFactor: Float = gapConfig.speedUpFactor
    ) {
        if (proj.extraStems.isNotEmpty() && mixerState.usesExtraStemMix(true)) {
            val stemList = buildList {
                add(File(proj.vocalsWavPath) to mixerState.effectiveVocalsGain())
                for ((k, p) in proj.extraStems) {
                    add(File(p) to mixerState.effectiveStemGain(k))
                }
            }
            GapRemoverEngine.renderSynchronizedMultiStemMix(
                stems = stemList,
                outputMixWav = outWav,
                segments = segs,
                crossfadeMs = gapConfig.crossfadeMs,
                speedUpFactor = speedFactor,
                outputFormat = outputFormat
            )
        } else {
            val instSource = if (autoDuckEnabled && !proj.isJumpcutOnly) {
                val ducked = File(outWav.parentFile, "_ducked_inst.wav")
                GapRemoverEngine.applyAutoDuckingWav(File(proj.vocalsWavPath), File(proj.instrumentalWavPath), ducked)
            } else {
                File(proj.instrumentalWavPath)
            }
            GapRemoverEngine.renderSynchronizedMix(
                File(proj.vocalsWavPath), instSource, outWav, segs,
                mixerState.effectiveVocalsGain(), mixerState.effectiveInstrumentalGain(),
                gapConfig.crossfadeMs, speedFactor,
                outputFormat = outputFormat
            )
            if (instSource.name == "_ducked_inst.wav") instSource.delete()
        }
    }

    private fun applyPostMixMasterIfNeeded(wavFile: File) {
        if (masteringEnabled || !eqSettings.isFlat) {
            GapRemoverEngine.applyMasteringToWavInPlace(
                wavFile = wavFile,
                targetRmsDb = masterTarget.targetLufs,
                eqSettings = eqSettings
            )
        }
    }

    private suspend fun applySonicToWav(
        wavFile: File,
        tmpDir: File,
        targetFmt: WavWriter.Format
    ) {
        val pcm16In = if (targetFmt == WavWriter.Format.PCM_16) {
            wavFile
        } else {
            val conv = File(tmpDir, "_sonic_p16.wav")
            withContext(Dispatchers.IO) {
                GapRemoverEngine.renderWavWithSegments(
                    wavFile, conv, listOf(KeepSegment(0L, AudioGainUtils.readWavHeader(wavFile).durationMs)),
                    crossfadeMs = 0L, applyHeadroom = false, outputFormat = WavWriter.Format.PCM_16
                )
            }
            conv
        }
        val rawM4a = File(tmpDir, "_pt_in.m4a")
        val ptM4a = File(tmpDir, "_pt_out.m4a")
        val ptPcm16 = File(tmpDir, "_pt_p16.wav")
        AacM4aExporter.exportFromWav(pcm16In, rawM4a, bitrateBps = 320_000)
        VideoSegmentCutter.exportPitchTempoM4a(appContext, rawM4a, ptM4a, mixerState.tempo, mixerState.pitch)
        MediaDecoder.decodeToPcm16WavDirect(appContext, Uri.fromFile(ptM4a), ptPcm16)
        rawM4a.delete(); ptM4a.delete()
        if (pcm16In !== wavFile) pcm16In.delete()
        if (targetFmt == WavWriter.Format.PCM_16) {
            wavFile.delete()
            if (!ptPcm16.renameTo(wavFile)) { ptPcm16.copyTo(wavFile, overwrite = true); ptPcm16.delete() }
        } else {
            withContext(Dispatchers.IO) {
                GapRemoverEngine.renderWavWithSegments(
                    ptPcm16, wavFile, listOf(KeepSegment(0L, AudioGainUtils.readWavHeader(ptPcm16).durationMs)),
                    crossfadeMs = 0L, applyHeadroom = false, outputFormat = targetFmt
                )
            }
            ptPcm16.delete()
        }
    }

    fun exportAudio(format: String) {
        val proj = activeProject ?: return
        isStudioBusy = true
        exportMessage = if (masteringEnabled) { if (isEn) "Exporting with Master…" else "تصدير مع الماستر…" } else { if (isEn) "Exporting…" else "جاري التصدير…" }
        viewModelScope.launch {
            runCatching {
                val stem = safeStem(proj.title)
                val tmpDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val segs = effectiveExportSegments()
                val needsSonic = mixerState.tempo != 1.0f || mixerState.pitch != 1.0f

                when (format) {
                    "mix_wav", "mix_wav_16", "mix_wav_24", "mix_wav_32f" -> {
                        val wavFmt = when (format) {
                            "mix_wav_24" -> WavWriter.Format.PCM_24
                            "mix_wav_32f" -> WavWriter.Format.FLOAT_32
                            else -> WavWriter.Format.PCM_16
                        }
                        val suffix = when (format) {
                            "mix_wav_24" -> "mix_24bit.wav"
                            "mix_wav_32f" -> "mix_32f.wav"
                            else -> "mix.wav"
                        }
                        val tmpWav = File(tmpDir, "${stem}_$suffix")
                        withContext(Dispatchers.IO) {
                            renderActiveMixToWav(proj, tmpWav, segs, wavFmt)
                            applyPostMixMasterIfNeeded(tmpWav)
                        }
                        if (needsSonic) {
                            applySonicToWav(tmpWav, tmpDir, wavFmt)
                        }
                        PublicExporter.saveToDownloads(appContext, tmpWav, "${stem}_$suffix", "audio/wav").also { tmpWav.delete() }
                    }
                    "mix_m4a", "mix_m4a_320", "mix_m4a_192", "mix_m4a_128" -> {
                        val bps = when (format) {
                            "mix_m4a_320" -> 320_000
                            "mix_m4a_128" -> 128_000
                            else -> 192_000
                        }
                        val tag = "${bps / 1000}k"
                        val tmpWav = File(tmpDir, "_tmp_mix.wav")
                        val rawM4a = File(tmpDir, "_raw_mix.m4a")
                        val finalM4a = File(tmpDir, "${stem}_mix_$tag.m4a")
                        withContext(Dispatchers.IO) {
                            renderActiveMixToWav(proj, tmpWav, segs, WavWriter.Format.PCM_16)
                            applyPostMixMasterIfNeeded(tmpWav)
                        }
                        AacM4aExporter.exportFromWav(tmpWav, rawM4a, bitrateBps = bps)
                        tmpWav.delete()
                        if (needsSonic) {
                            VideoSegmentCutter.exportPitchTempoM4a(appContext, rawM4a, finalM4a, mixerState.tempo, mixerState.pitch)
                            rawM4a.delete()
                        } else {
                            if (finalM4a.exists()) finalM4a.delete()
                            if (!rawM4a.renameTo(finalM4a)) { rawM4a.copyTo(finalM4a, overwrite = true); rawM4a.delete() }
                        }
                        PublicExporter.saveToDownloads(appContext, finalM4a, "${stem}_mix_$tag.m4a", "audio/mp4").also { finalM4a.delete() }
                    }
                    "mix_ogg", "mix_ogg_96", "mix_ogg_128", "mix_ogg_192" -> {
                        val bps = when (format) {
                            "mix_ogg_96" -> 96_000
                            "mix_ogg_192" -> 192_000
                            else -> 128_000
                        }
                        val tag = "${bps / 1000}k"
                        val tmpWav = File(tmpDir, "_tmp_ogg.wav")
                        val finalOgg = File(tmpDir, "${stem}_mix_$tag.ogg")
                        withContext(Dispatchers.IO) {
                            renderActiveMixToWav(proj, tmpWav, segs, WavWriter.Format.PCM_16)
                            applyPostMixMasterIfNeeded(tmpWav)
                        }
                        if (needsSonic) {
                            applySonicToWav(tmpWav, tmpDir, WavWriter.Format.PCM_16)
                        }
                        OggOpusExporter.exportFromWav(tmpWav, finalOgg, bitrateBps = bps)
                        tmpWav.delete()
                        PublicExporter.saveToDownloads(appContext, finalOgg, "${stem}_mix_$tag.ogg", "audio/ogg").also { finalOgg.delete() }
                    }
                    "vocals_wav" -> {
                        val tmpWav = File(tmpDir, "${stem}_vocals.wav")
                        withContext(Dispatchers.IO) {
                            GapRemoverEngine.renderWavWithSegments(File(proj.vocalsWavPath), tmpWav, segs, gapConfig.crossfadeMs, gapConfig.speedUpFactor)
                            applyPostMixMasterIfNeeded(tmpWav)
                        }
                        PublicExporter.saveToDownloads(appContext, tmpWav, "${stem}_vocals.wav", "audio/wav").also { tmpWav.delete() }
                    }
                    else -> {
                        val tmpWav = File(tmpDir, "${stem}_instrumental.wav")
                        withContext(Dispatchers.IO) {
                            GapRemoverEngine.renderWavWithSegments(File(proj.instrumentalWavPath), tmpWav, segs, gapConfig.crossfadeMs, gapConfig.speedUpFactor)
                            applyPostMixMasterIfNeeded(tmpWav)
                        }
                        PublicExporter.saveToDownloads(appContext, tmpWav, "${stem}_instrumental.wav", "audio/wav").also { tmpWav.delete() }
                    }
                }
            }.onSuccess { res ->
                lastExport = res
                exportMessage = if (isEn) "Saved to ${res.displayPath}" else "تم الحفظ في ${res.displayPath}"
                snackbarMessage = if (isEn) "Exported to Downloads/NaqiStudio" else "تم التصدير إلى Downloads/NaqiStudio"
            }.onFailure { err ->
                exportMessage = if (isEn) "Failed: ${err.localizedMessage}" else "فشل: ${err.localizedMessage}"
                snackbarMessage = exportMessage
            }
            isStudioBusy = false
        }
    }

    fun exportVideo() {
        val proj = activeProject ?: return
        isStudioBusy = true
        exportMessage = if (isEn) "Exporting video…" else "جاري تصدير الفيديو…"
        viewModelScope.launch {
            runCatching {
                val stem = safeStem(proj.title)
                val tmpDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val segs = effectiveExportSegments()
                val needsSyncCut = GapRemoverEngine.requiresVideoReencode(segs, mixerState.tempo, mixerState.pitch)

                val fullMuteOnlySegs = GapRemoverEngine.toFullDurationMuteOnly(segs)
                val tmpWav = File(tmpDir, "_tmp_vid.wav")
                val tmpM4a = File(tmpDir, "_tmp_vid.m4a")
                val muxedFullMp4 = File(tmpDir, "_tmp_full.mp4")
                val finalMp4 = File(tmpDir, "${stem}_out.mp4")

                withContext(Dispatchers.IO) {
                    renderActiveMixToWav(proj, tmpWav, fullMuteOnlySegs, WavWriter.Format.PCM_16, speedFactor = 1.0f)
                    applyPostMixMasterIfNeeded(tmpWav)
                }
                AacM4aExporter.exportFromWav(tmpWav, tmpM4a)
                VideoAudioReplacer.replaceAudioStreamCopy(appContext, Uri.parse(proj.sourceUri), tmpM4a, muxedFullMp4)
                tmpWav.delete(); tmpM4a.delete()

                val outputToSave = if (needsSyncCut) {
                    exportMessage = if (isEn) "Cutting & syncing video…" else "جاري قص ومزامنة الفيديو…"
                    VideoSegmentCutter.exportCutAndSpedVideo(
                        context = appContext,
                        fullLengthMp4 = muxedFullMp4,
                        segments = segs,
                        speedUpFactor = gapConfig.speedUpFactor,
                        outputMp4 = finalMp4,
                        pitch = mixerState.pitch,
                        tempo = mixerState.tempo,
                        onProgress = { pct -> exportMessage = if (isEn) "Exporting video: $pct%" else "تصدير الفيديو: $pct%" }
                    )
                    muxedFullMp4.delete()
                    finalMp4
                } else {
                    muxedFullMp4
                }

                PublicExporter.saveToDownloads(appContext, outputToSave, "${stem}_out.mp4", "video/mp4")
                    .also { outputToSave.delete() }
            }.onSuccess { res ->
                lastExport = res
                exportMessage = if (isEn) "Saved to ${res.displayPath}" else "تم الحفظ في ${res.displayPath}"
                snackbarMessage = if (isEn) "Video saved to Downloads/NaqiStudio" else "تم حفظ الفيديو في Downloads/NaqiStudio"
            }.onFailure { err ->
                exportMessage = if (isEn) "Video failed: ${err.localizedMessage}" else "فشل الفيديو: ${err.localizedMessage}"
                snackbarMessage = exportMessage
            }
            isStudioBusy = false
        }
    }

    private fun safeStem(name: String): String =
        name.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9\\u0600-\\u06FF._-]"), "_")
}
