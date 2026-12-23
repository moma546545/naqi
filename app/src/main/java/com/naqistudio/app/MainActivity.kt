package com.naqistudio.app

import android.content.Intent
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
import androidx.lifecycle.lifecycleScope
import com.naqistudio.app.core.audio.AacM4aExporter
import com.naqistudio.app.core.audio.AudioGainUtils
import com.naqistudio.app.core.audio.AudioImportMetadata
import com.naqistudio.app.core.audio.AudioImporter
import com.naqistudio.app.core.audio.ExportedMediaResult
import com.naqistudio.app.core.audio.MediaDecoder
import com.naqistudio.app.core.audio.MixerState
import com.naqistudio.app.core.audio.MultiTrackPlayer
import com.naqistudio.app.core.audio.PublicExporter
import com.naqistudio.app.core.audio.Resampler
import com.naqistudio.app.core.audio.WavWriter
import com.naqistudio.app.core.audio.WaveformExtractor
import com.naqistudio.app.core.video.VideoAudioReplacer
import com.naqistudio.app.core.video.VideoSegmentCutter
import com.naqistudio.app.data.ProjectStore
import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.cloud.CloudConfig
import com.naqistudio.app.ml.cloud.CloudConfigStore
import com.naqistudio.app.ml.cloud.CloudSeparatorClient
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
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

class MainActivity : ComponentActivity() {

    private lateinit var projectStore: ProjectStore
    private lateinit var cloudConfigStore: CloudConfigStore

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
    private var separationState by mutableStateOf(SeparationUiState())

    private var savedProjects by mutableStateOf<List<StudioProject>>(emptyList())
    private var activeProject by mutableStateOf<StudioProject?>(null)
    private var waveformPeaks by mutableStateOf(FloatArray(0))
    private var durationMs by mutableLongStateOf(0L)
    private var positionMs by mutableLongStateOf(0L)
    private var isPlaying by mutableStateOf(false)
    private var mixerState by mutableStateOf(MixerState())
    private var gapConfig by mutableStateOf(GapDetectorConfig())
    private val gapHistory = GapHistory(emptyList())
    private var segments by mutableStateOf<List<KeepSegment>>(emptyList())
    private var canUndo by mutableStateOf(false)
    private var canRedo by mutableStateOf(false)
    private var exportMessage by mutableStateOf<String?>(null)
    private var lastExport by mutableStateOf<ExportedMediaResult?>(null)
    private var isStudioBusy by mutableStateOf(false)

    private var player: MultiTrackPlayer? = null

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
        cloudConfig = cloudConfigStore.load()
        savedProjects = projectStore.listAll()

        handleIncomingShareIntent(intent)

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
                        separationState = separationState,
                        savedProjects = savedProjects,
                        activeProject = activeProject,
                        waveformPeaks = waveformPeaks,
                        durationMs = durationMs,
                        positionMs = positionMs,
                        isPlaying = isPlaying,
                        mixerState = mixerState,
                        segments = segments,
                        gapConfig = gapConfig,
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
                        onAnalyzeGaps = ::analyzeGaps,
                        onTapSegmentIndex = ::toggleSegment,
                        onUndo = { syncGapHistory(gapHistory.undo()) },
                        onRedo = { syncGapHistory(gapHistory.redo()) },
                        onPreviewSelectedGaps = ::previewSelectedGaps,
                        onExportWav = { exportAudio("mix_wav") },
                        onExportM4a = { exportAudio("mix_m4a") },
                        onExportVocalsOnly = { exportAudio("vocals_wav") },
                        onExportInstrumentalOnly = { exportAudio("inst_wav") },
                        onExportVideo = ::exportVideo,
                        onShareLastExport = ::shareLastExport
                    )
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingShareIntent(intent)
    }

    override fun onDestroy() {
        cancelBatchFlag.set(true)
        player?.close()
        player = null
        super.onDestroy()
    }

    private fun handleIncomingShareIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(Intent.EXTRA_STREAM)
        }
        if (uri != null) { batchItems = emptyList(); handleMediaUri(uri) }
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

        separationState = SeparationUiState(isRunning = true, progress = 0.1f, statusText = "جاري التجهيز…")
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
                savedProjects = projectStore.listAll()
                openProjectInStudio(project)
            }.onFailure { err ->
                separationState = SeparationUiState(isRunning = false, statusText = "خطأ: ${err.localizedMessage ?: err.javaClass.simpleName}")
            }
        }
    }

    private fun startBatchSeparation() {
        if (batchItems.isEmpty()) return
        val cfg = cloudConfig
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
                    updateBatchItem(i, BatchStatus.FAILED, err.localizedMessage)
                }
            }
            savedProjects = projectStore.listAll()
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
        val jobId = "${media.displayName.hashCode()}_${cfg.selectedModelId}_${if (isTrimmed) "${startMs}_${endMs ?: "end"}" else "full"}"
        val workDir = File(filesDir, "jobs/$jobId").apply { mkdirs() }
        val vocWav = File(workDir, "vocals.wav")
        val instWav = File(workDir, "instrumental.wav")
        val origWav = File(workDir, "original.wav")

        // Fast path: for untrimmed audio files, upload the original compressed MP3/M4A directly!
        // Skips heavy full-track decoding + shrinks upload size ~10x (e.g. 4 MB instead of 40 MB).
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
                writeResampledWav(pcmFile, origWav, decoded.sampleRateHz, decoded.channels, 44100)
                pcmFile.delete()
            }
            uploadFile = origWav
            uploadFilename = "${safeStem(media.displayName)}.wav"
        }

        val res = CloudSeparatorClient.separateOnline(
            config = cfg,
            audioFile = uploadFile,
            uploadFilename = uploadFilename,
            outVocalsWav = vocWav,
            outInstrumentalWav = instWav,
            onStatus = onStatus
        )

        // Decode compressed MP3/M4A stems returned by server into local PCM_16 WAVs (fast, ~1s).
        ensureWavStem(res.vocalsWav, vocWav, workDir, "voc_tmp.f32", onStatus)
        ensureWavStem(res.instrumentalWav, instWav, workDir, "inst_tmp.f32", onStatus)

        // Ensure original.wav exists for A/B comparison on the fast compressed-upload path.
        if (!origWav.exists()) {
            onStatus("تجهيز مقارنة الأصلي (A/B)…")
            runCatching {
                val pcmFile = File(workDir, "input.f32")
                val decoded = MediaDecoder.decodeToFloatPcmFile(this, Uri.parse(media.uriString), pcmFile)
                withContext(Dispatchers.IO) {
                    val vocSr = AudioGainUtils.readWavHeader(vocWav).sampleRateHz
                    writeResampledWav(pcmFile, origWav, decoded.sampleRateHz, decoded.channels, vocSr)
                    pcmFile.delete()
                }
            }
        }

        val project = StudioProject(
            id = jobId,
            title = media.displayName,
            sourceUri = media.uriString,
            hasVideoTrack = media.hasVideoTrack && !isTrimmed,
            modelId = cfg.selectedModelId,
            vocalsWavPath = vocWav.absolutePath,
            instrumentalWavPath = instWav.absolutePath,
            originalWavPath = origWav.takeIf { it.exists() }?.absolutePath
        )
        withContext(Dispatchers.IO) { projectStore.save(project) }
        return project to res.elapsedMs
    }

    private suspend fun ensureWavStem(
        downloaded: File,
        targetWav: File,
        workDir: File,
        tempPcmName: String,
        onStatus: (String) -> Unit
    ) {
        if (downloaded.extension.equals("wav", ignoreCase = true)) {
            if (downloaded.absolutePath != targetWav.absolutePath) {
                downloaded.copyTo(targetWav, overwrite = true)
                downloaded.delete()
            }
            return
        }
        onStatus("فك ضغط ${downloaded.name}…")
        val tmpPcm = File(workDir, tempPcmName)
        val decoded = MediaDecoder.decodeToFloatPcmFile(this, Uri.fromFile(downloaded), tmpPcm)
        withContext(Dispatchers.IO) {
            writeResampledWav(tmpPcm, targetWav, decoded.sampleRateHz, decoded.channels, decoded.sampleRateHz)
            tmpPcm.delete()
            downloaded.delete()
        }
    }

    /** Standalone Auto-Jumpcut — removes silences directly on device without contacting the server. */
    private fun startJumpcutOnly() {
        val media = importedMedia ?: return
        val isTrimmed = media.durationMs > 2000L && (trimStartMs > 0L || trimEndMs < media.durationMs - 200L)
        val jobId = "${media.displayName.hashCode()}_jumpcut_${if (isTrimmed) "${trimStartMs}_${trimEndMs}" else "full"}"
        separationState = SeparationUiState(isRunning = true, progress = 0.2f, statusText = "جاري تجهيز الملف…")

        lifecycleScope.launch {
            runCatching {
                val workDir = File(filesDir, "jobs/$jobId").apply { mkdirs() }
                val pcmFile = File(workDir, "input.f32")
                val origWav = File(workDir, "original.wav")
                val silentWav = File(workDir, "instrumental.wav")

                val decoded = MediaDecoder.decodeToFloatPcmFile(
                    this@MainActivity, Uri.parse(media.uriString), pcmFile,
                    if (isTrimmed) trimStartMs else 0L,
                    if (isTrimmed) trimEndMs else null
                ) { p ->
                    separationState = SeparationUiState(
                        isRunning = true,
                        progress = p * 0.7f,
                        statusText = "تجهيز الصوت: ${(p * 100).toInt()}%"
                    )
                }
                withContext(Dispatchers.IO) {
                    writeResampledWav(pcmFile, origWav, decoded.sampleRateHz, decoded.channels, 44100)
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

                val cfg = GapDetectorConfig(mode = GapDetectionMode.SPEECH_VIDEO, minGapMs = 800L)
                val detected = withContext(Dispatchers.IO) { GapRemoverEngine.analyzeVocalsWav(origWav, cfg) }
                val project = StudioProject(
                    id = jobId,
                    title = media.displayName,
                    sourceUri = media.uriString,
                    hasVideoTrack = media.hasVideoTrack && !isTrimmed,
                    modelId = "jumpcut",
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
                savedProjects = projectStore.listAll()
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
            waveformPeaks = withContext(Dispatchers.IO) { WaveformExtractor.extractPeaks(vocFile, targetBars = 180) }
        }
    }

    private fun renameProject(project: StudioProject, newTitle: String) {
        val updated = projectStore.rename(project.id, newTitle) ?: return
        savedProjects = projectStore.listAll()
        if (activeProject?.id == project.id) activeProject = updated
    }

    private fun deleteProject(project: StudioProject) {
        if (activeProject?.id == project.id) {
            player?.close(); player = null; activeProject = null
            waveformPeaks = FloatArray(0); segments = emptyList()
        }
        projectStore.delete(project.id)
        File(filesDir, "jobs/${project.id}").deleteRecursively()
        savedProjects = projectStore.listAll()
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
                withContext(Dispatchers.IO) { GapRemoverEngine.analyzeVocalsWav(File(proj.vocalsWavPath), gapConfig) }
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
            onRangeChanged = { idx, s, e -> exportMessage = "معاينة ${idx + 1}/${gapRanges.size}: ${s / 1000}s → ${e / 1000}s" },
            onFinished = { isPlaying = false }
        )
    }

    private fun exportAudio(format: String) {
        val proj = activeProject ?: return
        isStudioBusy = true
        exportMessage = "جاري التصدير…"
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
                        withContext(Dispatchers.IO) { GapRemoverEngine.renderWavWithSegments(File(proj.vocalsWavPath), tmpWav, segs, gapConfig.crossfadeMs, gapConfig.speedUpFactor) }
                        PublicExporter.saveToDownloads(this@MainActivity, tmpWav, "${stem}_vocals.wav", "audio/wav").also { tmpWav.delete() }
                    }
                    else -> {
                        val tmpWav = File(tmpDir, "${stem}_instrumental.wav")
                        withContext(Dispatchers.IO) { GapRemoverEngine.renderWavWithSegments(File(proj.instrumentalWavPath), tmpWav, segs, gapConfig.crossfadeMs, gapConfig.speedUpFactor) }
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

    private fun writeResampledWav(pcmFile: File, outWav: File, sourceSampleRate: Int, sourceChannels: Int, targetSampleRate: Int) {
        val blockFrames = 16 * 1024
        val buf = ByteArray(blockFrames * sourceChannels * 4)
        WavWriter(outWav, targetSampleRate, channels = 2, WavWriter.Format.PCM_16).use { writer ->
            RandomAccessFile(pcmFile, "r").use { raf ->
                while (true) {
                    val read = raf.read(buf)
                    if (read <= 0) break
                    val floats = FloatArray(read / 4)
                    ByteBuffer.wrap(buf, 0, read).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
                    val frames = floats.size / sourceChannels
                    val stereo = if (sourceChannels == 2) floats else FloatArray(frames * 2).also { out ->
                        for (f in 0 until frames) {
                            if (sourceChannels == 1) {
                                val s = floats[f]; out[f * 2] = s; out[f * 2 + 1] = s
                            } else {
                                out[f * 2] = floats[f * sourceChannels]
                                out[f * 2 + 1] = floats[f * sourceChannels + 1]
                            }
                        }
                    }
                    val aligned = if (sourceSampleRate == targetSampleRate) stereo else Resampler.resampleInterleaved(stereo, 2, sourceSampleRate, targetSampleRate)
                    val peak = AudioGainUtils.measurePeak(aligned)
                    if (peak > 0.99f) AudioGainUtils.applyGainInPlace(aligned, AudioGainUtils.computeHeadroomGain(peak))
                    writer.writeSamples(aligned)
                }
            }
        }
    }

    private fun safeStem(name: String): String = name.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9\\u0600-\\u06FF._-]"), "_")
}
