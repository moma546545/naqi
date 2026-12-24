package com.naqistudio.app.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.naqistudio.app.core.audio.AacM4aExporter
import com.naqistudio.app.core.audio.OggOpusExporter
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
    private val cloudConfigStore = CloudConfigStore(app)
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

    var cloudConfig by mutableStateOf(cloudConfigStore.load())
        private set
    var cloudTestMessage by mutableStateOf<String?>(null)
        private set
    var isTestingHealth by mutableStateOf(false)
        private set
    var cacheSizeBytes by mutableLongStateOf(0L)
        private set
    var cacheMessage by mutableStateOf<String?>(null)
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
    var skipGapsLive by mutableStateOf(true)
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

    init {
        refreshProjectsAndStorage()
    }

    override fun onCleared() {
        cancelBatchFlag.set(true)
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

    fun onQrScanned(raw: String) {
        val pair = CloudConfig.parseQrPayload(raw)
        if (pair == null) {
            cloudTestMessage = "الـ QR غير صالح — امسح الكود من Kaggle"
            snackbarMessage = cloudTestMessage
        } else {
            val updated = cloudConfig.copy(serverUrl = pair.first, apiToken = pair.second)
            updateCloudConfig(updated)
            cloudTestMessage = "تم الربط — جاري الاختبار…"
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
            val msg = "تم تنظيف ${AudioGainUtils.formatSizeMb(freed)}"
            cacheMessage = msg
            snackbarMessage = msg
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
        activeCloudTask?.cancel()
        activeCloudTask = null
        val active = activeJobStore.load()
        val cfg = cloudConfig
        activeJobStore.clear()
        separationState = SeparationUiState(isRunning = false, statusText = "تم إلغاء المهمة")
        snackbarMessage = "تم إلغاء المهمة"
        if (active != null && cfg.isConfigured) {
            viewModelScope.launch {
                CloudSeparatorClient.cancelJob(cfg.serverUrl, cfg.apiToken, active.jobId)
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
        cloudTestMessage = "جاري الاتصال…"
        viewModelScope.launch {
            runCatching { CloudSeparatorClient.testHealth(cloudConfig.serverUrl) }
                .onSuccess {
                    cloudTestMessage = it
                    snackbarMessage = it
                }
                .onFailure {
                    cloudTestMessage = "فشل: ${it.localizedMessage}"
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
        separationState = SeparationUiState(isRunning = true, progress = 0.5f, statusText = "استئناف «${pending.title}»…")
        activeCloudTask = viewModelScope.launch {
            runCatching {
                finalizeCloudJob(pending, cfg) { status ->
                    separationState = SeparationUiState(isRunning = true, progress = 0.6f, statusText = status)
                }
            }.onSuccess { (project, elapsedMs) ->
                activeJobStore.clear()
                separationState = SeparationUiState(isRunning = false, progress = 1f, statusText = "تم في ${"%.1f".format(elapsedMs / 1000f)} ثانية")
                snackbarMessage = "تم فصل «${project.title}»"
                refreshProjectsAndStorage()
                openProjectInStudio(project)
            }.onFailure { err ->
                activeJobStore.clear()
                val msg = "انتهت المهمة السابقة: ${err.localizedMessage}"
                separationState = SeparationUiState(isRunning = false, statusText = msg)
                snackbarMessage = msg
            }
        }
    }

    fun startCloudSeparation() {
        val media = importedMedia ?: return
        val cfg = cloudConfig
        val isTrimmed = media.durationMs > 2000L && (trimStartMs > 0L || trimEndMs < media.durationMs - 200L)

        separationState = SeparationUiState(isRunning = true, progress = 0.08f, statusText = "جاري التجهيز…")
        activeCloudTask = viewModelScope.launch {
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
                snackbarMessage = "اكتمل الفصل في ${"%.1f".format(elapsedMs / 1000f)} ث"
                refreshProjectsAndStorage()
                openProjectInStudio(project)
            }.onFailure { err ->
                activeJobStore.clear()
                val msg = "خطأ: ${err.localizedMessage ?: err.javaClass.simpleName}"
                separationState = SeparationUiState(isRunning = false, statusText = msg)
                snackbarMessage = msg
            }
        }
    }

    fun startBatchSeparation() {
        if (batchItems.isEmpty()) return
        val cfg = cloudConfig
        cancelBatchFlag.set(false)
        separationState = SeparationUiState(isRunning = true, progress = 0f, statusText = "بدء الدفعة…")

        activeCloudTask = viewModelScope.launch {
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
                    val meta = AudioImporter.inspect(appContext, Uri.parse(item.uriString))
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
            val msg = "اكتملت الدفعة: $succeeded/$total"
            separationState = SeparationUiState(isRunning = false, progress = 1f, statusText = msg)
            snackbarMessage = msg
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
        val unique = UUID.randomUUID().toString().replace("-", "").take(6)
        val projectId = "${safeStem(media.displayName).take(14)}_${System.currentTimeMillis().toString(36)}_$unique"
        val workDir = File(appContext.filesDir, "jobs/$projectId").apply { mkdirs() }
        val origWav = File(workDir, "original.wav")

        val uploadFile: File
        val uploadFilename: String
        var tempCopiedUpload: File? = null
        if (!media.hasVideoTrack && !isTrimmed) {
            onStatus("تجهيز الملف للرفع السريع…")
            val ext = media.displayName.substringAfterLast('.', "").lowercase()
                .takeIf { it.isNotEmpty() && it.length <= 5 } ?: "mp3"
            val copied = File(workDir, "source_upload.$ext")
            withContext(Dispatchers.IO) {
                appContext.contentResolver.openInputStream(Uri.parse(media.uriString))?.use { src ->
                    copied.outputStream().use { dst -> src.copyTo(dst, 64 * 1024) }
                } ?: error("تعذّر قراءة الملف.")
            }
            uploadFile = copied
            tempCopiedUpload = copied
            uploadFilename = "${safeStem(media.displayName)}.$ext"
        } else {
            val pcmFile = File(workDir, "input.f32")
            val decoded = MediaDecoder.decodeToFloatPcmFile(
                context = appContext,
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

        val remoteJobId = try {
            CloudSeparatorClient.submitJob(cfg, uploadFile, uploadFilename, onStatus)
        } finally {
            // Reclaim ~40 MB immediately after upload finishes or fails!
            tempCopiedUpload?.delete()
        }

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

        onStatus("فك ضغط المسارات…")
        var vocMp3: File? = null
        var instMp3: File? = null
        val extraWavs = linkedMapOf<String, String>()
        val extraMp3s = linkedMapOf<String, String>()
        coroutineScope {
            val vDef = async(Dispatchers.IO) {
                AudioDecodeHelper.ensureWavStem(
                    appContext, res.vocalsFile, vocWav, workDir, "voc_tmp.f32",
                    keepRawMp3Path = File(workDir, "vocals_src.mp3")
                )
            }
            val iDef = async(Dispatchers.IO) {
                AudioDecodeHelper.ensureWavStem(
                    appContext, res.instrumentalFile, instWav, workDir, "inst_tmp.f32",
                    keepRawMp3Path = File(workDir, "instrumental_src.mp3")
                )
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
            vocMp3 = vDef.await()
            instMp3 = iDef.await()
            for (ed in extrasDef) {
                val (k, wp, mp) = ed.await()
                extraWavs[k] = wp
                if (mp != null) extraMp3s[k] = mp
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
            extraStemsMp3 = extraMp3s
        )
        withContext(Dispatchers.IO) {
            projectStore.save(project)
            // Warm up tiny peak cache files right away for instant Library thumbs.
            WaveformExtractor.extractPeaks(vocWav, 240, project.vocPeaksCache())
            WaveformExtractor.extractPeaks(instWav, 240, project.instPeaksCache())
        }

        if (!origWav.exists()) {
            scheduleBackgroundOriginalPrep(project, vocWav, origWav)
        }
        return project to res.elapsedMs
    }

    private fun scheduleBackgroundOriginalPrep(project: StudioProject, vocWav: File, origWav: File) {
        viewModelScope.launch(Dispatchers.IO) {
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
                if (origWav.exists() && origWav.parentFile?.exists() == true) {
                    projectStore.save(project.copy(originalWavPath = origWav.absolutePath))
                    withContext(Dispatchers.Main) {
                        if (activeProject?.id == project.id) {
                            activeProject = activeProject?.copy(originalWavPath = origWav.absolutePath)
                            player?.setOriginalWav(origWav)
                        }
                    }
                }
            }
        }
    }

    fun startJumpcutOnly() {
        val media = importedMedia ?: return
        val isTrimmed = media.durationMs > 2000L && (trimStartMs > 0L || trimEndMs < media.durationMs - 200L)
        val unique = UUID.randomUUID().toString().replace("-", "").take(6)
        val projectId = "jc_${System.currentTimeMillis().toString(36)}_$unique"
        separationState = SeparationUiState(isRunning = true, progress = 0.2f, statusText = "جاري تجهيز الملف…")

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
                val msg = "خطأ: ${err.localizedMessage}"
                separationState = SeparationUiState(isRunning = false, statusText = msg)
                snackbarMessage = msg
            }
        }
    }

    fun openProjectInStudio(project: StudioProject) {
        player?.close()
        activeProject = project
        selectedTab = 2
        exportMessage = null
        lastExport = null
        positionMs = 0L
        isPlaying = false
        mixerState = if (project.isJumpcutOnly) {
            MixerState(vocalsGain = 1f, instrumentalGain = 0f, instrumentalMuted = true)
        } else {
            MixerState()
        }

        val vocFile = File(project.vocalsWavPath)
        val instFile = File(project.instrumentalWavPath)
        if (!vocFile.exists()) {
            snackbarMessage = "ملف الصوت غير موجود على الجهاز"
            return
        }
        val origFile = project.originalWavPath?.let { File(it) }
        val newPlayer = MultiTrackPlayer(origFile, vocFile, instFile)
        newPlayer.updateMixer(mixerState)
        player = newPlayer
        durationMs = newPlayer.durationMs

        gapHistory.reset(project.segments)
        syncGapHistory(gapHistory.current, persist = false)

        viewModelScope.launch {
            val (vPeaks, iPeaks) = withContext(Dispatchers.IO) {
                val vp = WaveformExtractor.extractPeaks(vocFile, 240, project.vocPeaksCache())
                val ip = if (project.isJumpcutOnly) FloatArray(0) else WaveformExtractor.extractPeaks(instFile, 240, project.instPeaksCache())
                vp to ip
            }
            vocalsPeaks = vPeaks
            instrumentalPeaks = iPeaks
            projectThumbs = projectThumbs + (project.id to vPeaks)
        }
    }

    fun renameProject(project: StudioProject, newTitle: String) {
        viewModelScope.launch {
            val updated = withContext(Dispatchers.IO) { projectStore.rename(project.id, newTitle) } ?: return@launch
            refreshProjectsAndStorage()
            if (activeProject?.id == project.id) activeProject = updated
            snackbarMessage = "تم تغيير الاسم"
        }
    }

    fun deleteProject(project: StudioProject) {
        if (activeProject?.id == project.id) {
            player?.close()
            player = null
            activeProject = null
            vocalsPeaks = FloatArray(0)
            instrumentalPeaks = FloatArray(0)
            segments = emptyList()
        }
        viewModelScope.launch(Dispatchers.IO) {
            projectStore.delete(project.id)
            File(appContext.filesDir, "jobs/${project.id}").deleteRecursively()
            withContext(Dispatchers.Main) {
                refreshProjectsAndStorage()
                snackbarMessage = "تم حذف المشروع"
            }
        }
    }

    fun togglePlayback() {
        val p = player ?: return
        if (isPlaying) {
            p.stop()
            isPlaying = false
        } else {
            val start = if (positionMs >= durationMs - 80L) 0L else positionMs
            val hasCuts = segments.any { it.action == com.naqistudio.app.ml.vad.SegmentAction.CUT }
            isPlaying = true
            if (skipGapsLive && hasCuts) {
                val keptRanges = GapRemoverEngine.keptPreviewSegments(segments)
                    .filter { it.endMs > start }
                    .map { maxOf(it.startMs, start) to it.endMs }
                if (keptRanges.isEmpty()) { isPlaying = false; return }
                p.playSequence(
                    ranges = keptRanges,
                    onPositionMs = { positionMs = it },
                    onOriginalMismatch = { snackbarMessage = "جاري محاذاة الأصلي (A/B)…" },
                    onFinished = { isPlaying = false }
                )
            } else {
                p.play(
                    startMs = start,
                    onPositionMs = { positionMs = it },
                    onFinished = { isPlaying = false }
                )
            }
        }
    }

    fun seekToMs(ms: Long) {
        positionMs = ms.coerceIn(0L, durationMs)
        player?.seekToMs(positionMs)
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
        exportMessage = "جاري التحليل…"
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
                val msg = if (stats.gapCount == 0) "مفيش فراغات طويلة — قلّل الحد وجرّب" else "تم اكتشاف ${stats.gapCount} فراغ"
                exportMessage = msg
                snackbarMessage = msg
            }.onFailure { err ->
                val msg = "فشل التحليل: ${err.localizedMessage}"
                exportMessage = msg
                snackbarMessage = msg
            }
            isStudioBusy = false
        }
    }

    fun toggleSegment(index: Int) {
        syncGapHistory(gapHistory.toggleSegmentAt(index, gapConfig.defaultGapAction))
    }

    fun resizeSegmentEdge(index: Int, moveStart: Boolean, newMs: Long, recordUndo: Boolean) {
        syncGapHistory(gapHistory.resizeSegmentEdge(index, moveStart, newMs, recordUndo = recordUndo))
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
            onPositionMs = { positionMs = it },
            onRangeChanged = { idx, s, e -> exportMessage = "فراغ ${idx + 1}/${gapRanges.size}: ${s / 1000}s → ${e / 1000}s" },
            onOriginalMismatch = { snackbarMessage = "جاري محاذاة الأصلي (A/B)…" },
            onFinished = { isPlaying = false }
        )
    }

    fun previewAfterCuts() {
        val p = player ?: return
        val keptRanges = GapRemoverEngine.keptPreviewSegments(segments).map { it.startMs to it.endMs }
        if (keptRanges.isEmpty()) return
        isPlaying = true
        exportMessage = "معاينة بعد القص…"
        p.playSequence(
            ranges = keptRanges,
            onPositionMs = { positionMs = it },
            onRangeChanged = { _, _, _ -> },
            onOriginalMismatch = { snackbarMessage = "جاري محاذاة الأصلي (A/B)…" },
            onFinished = { isPlaying = false; exportMessage = "انتهت المعاينة" }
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
        exportMessage = "حفظ ${ext.uppercase()}…"
        viewModelScope.launch {
            runCatching {
                PublicExporter.saveToDownloads(appContext, src, "${safeStem(proj.title)}_$suffix.$ext", mime)
            }.onSuccess { res ->
                lastExport = res
                exportMessage = "تم الحفظ في ${res.displayPath}"
                snackbarMessage = "تم حفظ ${ext.uppercase()} في Downloads/NaqiStudio"
            }.onFailure { err ->
                exportMessage = "فشل: ${err.localizedMessage}"
                snackbarMessage = exportMessage
            }
            isStudioBusy = false
        }
    }

    fun exportExtraStem(stemKey: String, asMp3: Boolean) {
        val proj = activeProject ?: return
        if (asMp3) {
            exportRawStemMp3(proj.extraStemsMp3[stemKey], stemKey)
            return
        }
        val wavPath = proj.extraStems[stemKey] ?: return
        isStudioBusy = true
        exportMessage = "تصدير $stemKey…"
        viewModelScope.launch {
            runCatching {
                val stem = safeStem(proj.title)
                val tmpDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val segs = segments.ifEmpty { listOf(KeepSegment(0L, durationMs)) }
                val tmpWav = File(tmpDir, "${stem}_$stemKey.wav")
                withContext(Dispatchers.IO) {
                    GapRemoverEngine.renderWavWithSegments(File(wavPath), tmpWav, segs, gapConfig.crossfadeMs, gapConfig.speedUpFactor)
                    if (masteringEnabled) GapRemoverEngine.applyMasteringToWavInPlace(tmpWav)
                }
                PublicExporter.saveToDownloads(appContext, tmpWav, "${stem}_$stemKey.wav", "audio/wav").also { tmpWav.delete() }
            }.onSuccess { res ->
                lastExport = res
                exportMessage = "تم الحفظ في ${res.displayPath}"
                snackbarMessage = "تم التصدير إلى Downloads/NaqiStudio"
            }.onFailure { err ->
                exportMessage = "فشل: ${err.localizedMessage}"
                snackbarMessage = exportMessage
            }
            isStudioBusy = false
        }
    }

    fun exportAudio(format: String) {
        val proj = activeProject ?: return
        isStudioBusy = true
        exportMessage = if (masteringEnabled) "تصدير مع الماستر…" else "جاري التصدير…"
        viewModelScope.launch {
            runCatching {
                val stem = safeStem(proj.title)
                val tmpDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
                val segs = segments.ifEmpty { listOf(KeepSegment(0L, durationMs)) }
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
                            GapRemoverEngine.renderSynchronizedMix(
                                File(proj.vocalsWavPath), File(proj.instrumentalWavPath), tmpWav, segs,
                                mixerState.effectiveVocalsGain(), mixerState.effectiveInstrumentalGain(),
                                gapConfig.crossfadeMs, gapConfig.speedUpFactor,
                                outputFormat = wavFmt
                            )
                            if (masteringEnabled) GapRemoverEngine.applyMasteringToWavInPlace(tmpWav)
                        }
                        if (needsSonic && wavFmt == WavWriter.Format.PCM_16) {
                            val rawM4a = File(tmpDir, "_pt_in.m4a")
                            val ptM4a = File(tmpDir, "_pt_out.m4a")
                            AacM4aExporter.exportFromWav(tmpWav, rawM4a, bitrateBps = 320_000)
                            VideoSegmentCutter.exportPitchTempoM4a(appContext, rawM4a, ptM4a, mixerState.tempo, mixerState.pitch)
                            MediaDecoder.decodeToPcm16WavDirect(appContext, Uri.fromFile(ptM4a), tmpWav)
                            rawM4a.delete(); ptM4a.delete()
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
                            GapRemoverEngine.renderSynchronizedMix(
                                File(proj.vocalsWavPath), File(proj.instrumentalWavPath), tmpWav, segs,
                                mixerState.effectiveVocalsGain(), mixerState.effectiveInstrumentalGain(),
                                gapConfig.crossfadeMs, gapConfig.speedUpFactor
                            )
                            if (masteringEnabled) GapRemoverEngine.applyMasteringToWavInPlace(tmpWav)
                        }
                        AacM4aExporter.exportFromWav(tmpWav, rawM4a, bitrateBps = bps)
                        tmpWav.delete()
                        if (needsSonic) {
                            VideoSegmentCutter.exportPitchTempoM4a(appContext, rawM4a, finalM4a, mixerState.tempo, mixerState.pitch)
                            rawM4a.delete()
                        } else {
                            rawM4a.renameTo(finalM4a)
                        }
                        PublicExporter.saveToDownloads(appContext, finalM4a, "${stem}_mix_$tag.m4a", "audio/mp4").also { finalM4a.delete() }
                    }
                    "mix_ogg" -> {
                        val tmpWav = File(tmpDir, "_tmp_ogg.wav")
                        val finalOgg = File(tmpDir, "${stem}_mix.ogg")
                        withContext(Dispatchers.IO) {
                            GapRemoverEngine.renderSynchronizedMix(
                                File(proj.vocalsWavPath), File(proj.instrumentalWavPath), tmpWav, segs,
                                mixerState.effectiveVocalsGain(), mixerState.effectiveInstrumentalGain(),
                                gapConfig.crossfadeMs, gapConfig.speedUpFactor
                            )
                            if (masteringEnabled) GapRemoverEngine.applyMasteringToWavInPlace(tmpWav)
                        }
                        OggOpusExporter.exportFromWav(tmpWav, finalOgg, bitrateBps = 128_000)
                        tmpWav.delete()
                        PublicExporter.saveToDownloads(appContext, finalOgg, "${stem}_mix.ogg", "audio/ogg").also { finalOgg.delete() }
                    }
                    "vocals_wav" -> {
                        val tmpWav = File(tmpDir, "${stem}_vocals.wav")
                        withContext(Dispatchers.IO) {
                            GapRemoverEngine.renderWavWithSegments(File(proj.vocalsWavPath), tmpWav, segs, gapConfig.crossfadeMs, gapConfig.speedUpFactor)
                            if (masteringEnabled) GapRemoverEngine.applyMasteringToWavInPlace(tmpWav)
                        }
                        PublicExporter.saveToDownloads(appContext, tmpWav, "${stem}_vocals.wav", "audio/wav").also { tmpWav.delete() }
                    }
                    else -> {
                        val tmpWav = File(tmpDir, "${stem}_instrumental.wav")
                        withContext(Dispatchers.IO) {
                            GapRemoverEngine.renderWavWithSegments(File(proj.instrumentalWavPath), tmpWav, segs, gapConfig.crossfadeMs, gapConfig.speedUpFactor)
                            if (masteringEnabled) GapRemoverEngine.applyMasteringToWavInPlace(tmpWav)
                        }
                        PublicExporter.saveToDownloads(appContext, tmpWav, "${stem}_instrumental.wav", "audio/wav").also { tmpWav.delete() }
                    }
                }
            }.onSuccess { res ->
                lastExport = res
                exportMessage = "تم الحفظ في ${res.displayPath}"
                snackbarMessage = "تم التصدير إلى Downloads/NaqiStudio"
            }.onFailure { err ->
                exportMessage = "فشل: ${err.localizedMessage}"
                snackbarMessage = exportMessage
            }
            isStudioBusy = false
        }
    }

    fun exportVideo() {
        val proj = activeProject ?: return
        isStudioBusy = true
        exportMessage = "جاري تصدير الفيديو…"
        viewModelScope.launch {
            runCatching {
                val stem = safeStem(proj.title)
                val tmpDir = File(appContext.cacheDir, "exports").apply { mkdirs() }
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
                VideoAudioReplacer.replaceAudioStreamCopy(appContext, Uri.parse(proj.sourceUri), tmpM4a, muxedFullMp4)
                tmpWav.delete(); tmpM4a.delete()

                val outputToSave = if (needsSyncCut) {
                    exportMessage = "جاري قص ومزامنة الفيديو…"
                    VideoSegmentCutter.exportCutAndSpedVideo(
                        context = appContext,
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

                PublicExporter.saveToDownloads(appContext, outputToSave, "${stem}_out.mp4", "video/mp4")
                    .also { outputToSave.delete() }
            }.onSuccess { res ->
                lastExport = res
                exportMessage = "تم الحفظ في ${res.displayPath}"
                snackbarMessage = "تم حفظ الفيديو في Downloads/NaqiStudio"
            }.onFailure { err ->
                exportMessage = "فشل الفيديو: ${err.localizedMessage}"
                snackbarMessage = exportMessage
            }
            isStudioBusy = false
        }
    }

    private fun safeStem(name: String): String =
        name.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9\\u0600-\\u06FF._-]"), "_")
}
