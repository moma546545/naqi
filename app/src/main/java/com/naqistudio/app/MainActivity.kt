package com.naqistudio.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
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
import com.naqistudio.app.core.util.Sha256Verifier
import com.naqistudio.app.core.video.VideoAudioReplacer
import com.naqistudio.app.data.ProjectStore
import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.cloud.CloudConfig
import com.naqistudio.app.ml.cloud.CloudConfigStore
import com.naqistudio.app.ml.cloud.CloudSeparatorClient
import com.naqistudio.app.ml.model.ModelRole
import com.naqistudio.app.ml.model.PinnedModelRegistry
import com.naqistudio.app.ml.ort.OrtProviderChoice
import com.naqistudio.app.ml.ort.SeparationPreset
import com.naqistudio.app.ml.vad.GapDetectorConfig
import com.naqistudio.app.ml.vad.GapHistory
import com.naqistudio.app.ml.vad.GapRemoverEngine
import com.naqistudio.app.ml.vad.KeepSegment
import com.naqistudio.app.service.ProcessingService
import com.naqistudio.app.service.ProcessingSession
import com.naqistudio.app.service.SeparationJobRequest
import com.naqistudio.app.service.SeparationUiState
import com.naqistudio.app.ui.home.LocalOnnxInspection
import com.naqistudio.app.ui.home.MainScreen
import com.naqistudio.app.ui.theme.NaqiStudioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

class MainActivity : ComponentActivity() {

    private lateinit var projectStore: ProjectStore
    private lateinit var cloudConfigStore: CloudConfigStore

    private var selectedTab by mutableIntStateOf(0)
    private var importedMedia by mutableStateOf<AudioImportMetadata?>(null)
    private var importError by mutableStateOf<String?>(null)
    private var isImporting by mutableStateOf(false)
    private var trimStartMs by mutableLongStateOf(0L)
    private var trimEndMs by mutableLongStateOf(0L)

    private var localOnnxResult by mutableStateOf<LocalOnnxInspection?>(null)
    private var sileroVadPath by mutableStateOf<String?>(null)
    private var onnxError by mutableStateOf<String?>(null)
    private var isHashingOnnx by mutableStateOf(false)

    private var preferredProvider by mutableStateOf(OrtProviderChoice.XNNPACK)
    private var separationPreset by mutableStateOf(SeparationPreset.FAST)
    private var useCloudMode by mutableStateOf(false)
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

    private val notifPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { launchProcessingService() }

    private val audioPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) handleMediaUri(uri)
    }
    private val videoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) handleMediaUri(uri)
    }
    private val onnxPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importAndVerifyOnnx(uri)
    }
    private val sileroPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importSileroVad(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        projectStore = ProjectStore(File(filesDir, "projects"))
        cloudConfigStore = CloudConfigStore(this)
        cloudConfig = cloudConfigStore.load()
        savedProjects = projectStore.listAll()
        val existingVad = File(filesDir, "models/silero_vad.onnx")
        if (existingVad.exists()) sileroVadPath = existingVad.absolutePath

        // Observe live state from the Android 15/16 mediaProcessing Foreground Service.
        lifecycleScope.launch {
            ProcessingSession.state.collect { separationState = it }
        }
        lifecycleScope.launch {
            ProcessingSession.completedProjects.collect { project ->
                savedProjects = projectStore.listAll()
                openProjectInStudio(project)
            }
        }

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
                        onTrimChange = { s, e ->
                            trimStartMs = s
                            trimEndMs = e
                        },
                        localOnnxResult = localOnnxResult,
                        sileroVadPath = sileroVadPath,
                        onnxError = onnxError,
                        isHashingOnnx = isHashingOnnx,
                        preferredProvider = preferredProvider,
                        onSelectProvider = { preferredProvider = it },
                        separationPreset = separationPreset,
                        onSelectPreset = { separationPreset = it },
                        useCloudMode = useCloudMode,
                        onToggleCloudMode = { useCloudMode = it },
                        cloudConfig = cloudConfig,
                        onCloudConfigChange = { cfg ->
                            cloudConfig = cfg
                            cloudConfigStore.save(cfg)
                        },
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
                        onImportLocalOnnx = { onnxPicker.launch(arrayOf("*/*")) },
                        onImportSileroVad = { sileroPicker.launch(arrayOf("*/*")) },
                        onStartSeparation = ::requestStartSeparation,
                        onCancelSeparation = { ProcessingSession.requestCancel() },
                        onOpenProject = ::openProjectInStudio,
                        onTogglePlay = ::togglePlayback,
                        onSeekMs = ::seekToMs,
                        onMixerChange = { state ->
                            mixerState = state
                            player?.updateMixer(state)
                        },
                        onGapConfigChange = { gapConfig = it },
                        onAnalyzeGaps = ::analyzeGaps,
                        onTapSegmentIndex = ::toggleSegment,
                        onUndo = { syncGapHistory(gapHistory.undo()) },
                        onRedo = { syncGapHistory(gapHistory.redo()) },
                        onPreviewSelectedGaps = ::previewSelectedGaps,
                        onExportWav = { exportAudio(format = "mix_wav") },
                        onExportM4a = { exportAudio(format = "mix_m4a") },
                        onExportVocalsOnly = { exportAudio(format = "vocals_wav") },
                        onExportInstrumentalOnly = { exportAudio(format = "inst_wav") },
                        onExportVideoStreamCopy = ::exportVideoStreamCopy,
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
        if (uri != null) handleMediaUri(uri)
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
                }
                .onFailure { importError = it.localizedMessage ?: it.javaClass.simpleName }
            isImporting = false
        }
    }

    private fun importAndVerifyOnnx(uri: Uri) {
        isHashingOnnx = true
        onnxError = null
        localOnnxResult = null
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val (fileName, sizeBytes) = queryDisplayNameAndSize(uri, "model.onnx")
                    val modelsDir = File(filesDir, "models").apply { mkdirs() }
                    val safeName = fileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
                    val localFile = File(modelsDir, safeName)
                    val input = contentResolver.openInputStream(uri) ?: error("Cannot open file")
                    input.use { src ->
                        FileOutputStream(localFile).use { dst -> src.copyTo(dst, 64 * 1024) }
                    }
                    val sha = localFile.inputStream().use { Sha256Verifier.computeHex(it) }
                    val matched = PinnedModelRegistry.catalog.firstOrNull { spec ->
                        spec.role == ModelRole.VOCAL_SEPARATION &&
                            spec.sha256 != null &&
                            Sha256Verifier.matches(sha, spec.sha256)
                    }
                    LocalOnnxInspection(
                        fileName = fileName,
                        localPath = localFile.absolutePath,
                        sha256 = sha,
                        sizeBytes = if (sizeBytes > 0) sizeBytes else localFile.length(),
                        matchedSpec = matched
                    )
                }
            }.onSuccess { localOnnxResult = it }
                .onFailure { onnxError = it.localizedMessage ?: it.javaClass.simpleName }
            isHashingOnnx = false
        }
    }

    private fun importSileroVad(uri: Uri) {
        isHashingOnnx = true
        onnxError = null
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val modelsDir = File(filesDir, "models").apply { mkdirs() }
                    val localFile = File(modelsDir, "silero_vad.onnx")
                    val input = contentResolver.openInputStream(uri) ?: error("Cannot open file")
                    input.use { src ->
                        FileOutputStream(localFile).use { dst -> src.copyTo(dst, 64 * 1024) }
                    }
                    localFile.absolutePath
                }
            }.onSuccess { sileroVadPath = it }
                .onFailure { onnxError = it.localizedMessage ?: it.javaClass.simpleName }
            isHashingOnnx = false
        }
    }

    private fun queryDisplayNameAndSize(uri: Uri, fallbackName: String): Pair<String, Long> {
        var fileName = uri.lastPathSegment ?: fallbackName
        var sizeBytes = 0L
        contentResolver.query(
            uri,
            arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
            null, null, null
        )?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nIdx >= 0 && !cursor.isNull(nIdx)) fileName = cursor.getString(nIdx)
                if (sIdx >= 0 && !cursor.isNull(sIdx)) sizeBytes = cursor.getLong(sIdx)
            }
        }
        return fileName to sizeBytes
    }

    private fun requestStartSeparation() {
        if (useCloudMode) {
            startCloudSeparation()
            return
        }
        val media = importedMedia ?: return
        val model = localOnnxResult ?: return
        val spec = model.matchedSpec ?: return
        val isTrimmed = media.durationMs > 2000L && (trimStartMs > 0L || trimEndMs < media.durationMs - 200L)
        val jobId = "${media.displayName.hashCode()}_${spec.id}_${if (isTrimmed) "${trimStartMs}_${trimEndMs}" else "full"}"

        ProcessingSession.pendingRequest = SeparationJobRequest(
            jobId = jobId,
            displayName = media.displayName,
            sourceUri = media.uriString,
            hasVideoTrack = media.hasVideoTrack,
            modelId = spec.id,
            modelPath = model.localPath,
            preferredProvider = preferredProvider,
            preset = separationPreset,
            trimStartMs = if (isTrimmed) trimStartMs else 0L,
            trimEndMs = if (isTrimmed) trimEndMs else null
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            launchProcessingService()
        }
    }

    private fun testCloudHealth() {
        cloudTestMessage = "جاري اختبار الاتصال…"
        lifecycleScope.launch {
            runCatching { CloudSeparatorClient.testHealth(cloudConfig.serverUrl) }
                .onSuccess { cloudTestMessage = it }
                .onFailure { cloudTestMessage = "فشل الاتصال: ${it.localizedMessage}" }
        }
    }

    private fun startCloudSeparation() {
        val media = importedMedia ?: return
        val cfg = cloudConfig
        val isTrimmed = media.durationMs > 2000L && (trimStartMs > 0L || trimEndMs < media.durationMs - 200L)
        val jobId = "${media.displayName.hashCode()}_cloud_${cfg.selectedModelId}_${if (isTrimmed) "${trimStartMs}_${trimEndMs}" else "full"}"

        ProcessingSession.updateState(SeparationUiState(isRunning = true, progress = 0.08f, statusText = "جاري تجهيز الملف للرفع…"))
        lifecycleScope.launch {
            runCatching {
                val workDir = File(filesDir, "jobs/$jobId").apply { mkdirs() }
                val pcmFile = File(workDir, "input.f32")
                val uploadWav = File(workDir, "original.wav")
                val vocWav = File(workDir, "vocals.wav")
                val instWav = File(workDir, "instrumental.wav")

                // Decode/trim to 44.1 kHz stereo WAV so video/trimmed clips upload compactly and match A/B.
                val decoded = MediaDecoder.decodeToFloatPcmFile(
                    context = this@MainActivity,
                    uri = Uri.parse(media.uriString),
                    outputPcmFile = pcmFile,
                    trimStartMs = if (isTrimmed) trimStartMs else 0L,
                    trimEndMs = if (isTrimmed) trimEndMs else null
                )
                withContext(Dispatchers.IO) {
                    writeResampledWav(pcmFile, uploadWav, decoded.sampleRateHz, decoded.channels, 44100)
                }

                val res = CloudSeparatorClient.separateOnline(
                    config = cfg,
                    audioFile = uploadWav,
                    uploadFilename = "${safeStem(media.displayName)}.wav",
                    outVocalsWav = vocWav,
                    outInstrumentalWav = instWav
                ) { status ->
                    ProcessingSession.updateState(SeparationUiState(isRunning = true, progress = 0.55f, statusText = status))
                }

                val project = StudioProject(
                    id = jobId,
                    title = media.displayName,
                    sourceUri = media.uriString,
                    hasVideoTrack = media.hasVideoTrack && !isTrimmed,
                    modelId = "cloud:${cfg.selectedModelId}",
                    vocalsWavPath = res.vocalsWav.absolutePath,
                    instrumentalWavPath = res.instrumentalWav.absolutePath,
                    originalWavPath = uploadWav.absolutePath
                )
                withContext(Dispatchers.IO) { projectStore.save(project) }
                project to res
            }.onSuccess { (project, res) ->
                ProcessingSession.updateState(
                    SeparationUiState(
                        isRunning = false,
                        progress = 1f,
                        statusText = "اكتمل الفصل السحابي في ${"%.1f".format(res.elapsedMs / 1000f)} ثانية!"
                    )
                )
                savedProjects = projectStore.listAll()
                openProjectInStudio(project)
            }.onFailure { err ->
                ProcessingSession.updateState(
                    SeparationUiState(
                        isRunning = false,
                        statusText = "فشل الفصل السحابي: ${err.localizedMessage ?: err.javaClass.simpleName}"
                    )
                )
            }
        }
    }

    private fun writeResampledWav(
        pcmFile: File,
        outWav: File,
        sourceSampleRate: Int,
        sourceChannels: Int,
        targetSampleRate: Int
    ) {
        val blockFrames = 16 * 1024
        val buf = ByteArray(blockFrames * sourceChannels * 4)
        WavWriter(outWav, targetSampleRate, channels = 2, WavWriter.Format.PCM_16).use { writer ->
            java.io.RandomAccessFile(pcmFile, "r").use { raf ->
                while (true) {
                    val read = raf.read(buf)
                    if (read <= 0) break
                    val floats = FloatArray(read / 4)
                    java.nio.ByteBuffer.wrap(buf, 0, read).order(java.nio.ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
                    val frames = floats.size / sourceChannels
                    val stereo = if (sourceChannels == 2) floats else FloatArray(frames * 2).also { out ->
                        for (f in 0 until frames) {
                            if (sourceChannels == 1) {
                                val s = floats[f]
                                out[f * 2] = s; out[f * 2 + 1] = s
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

    private fun launchProcessingService() {
        val intent = Intent(this, ProcessingService::class.java).apply {
            action = ProcessingService.ACTION_START
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun openProjectInStudio(project: StudioProject) {
        player?.close()
        activeProject = project
        selectedTab = 1
        exportMessage = null
        lastExport = null
        positionMs = 0L
        isPlaying = false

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
            val peaks = withContext(Dispatchers.IO) { WaveformExtractor.extractPeaks(vocFile, targetBars = 180) }
            waveformPeaks = peaks
        }
    }

    private fun togglePlayback() {
        val p = player ?: return
        if (isPlaying) {
            p.stop()
            isPlaying = false
        } else {
            isPlaying = true
            p.play(
                startMs = positionMs,
                onPositionMs = { positionMs = it },
                onFinished = { isPlaying = false }
            )
        }
    }

    private fun seekToMs(ms: Long) {
        positionMs = ms.coerceIn(0L, durationMs)
        player?.seekToMs(positionMs)
    }

    private fun analyzeGaps() {
        val proj = activeProject ?: return
        isStudioBusy = true
        exportMessage = "جاري تحليل الفراغات على مسار Vocals…"
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val vadFile = sileroVadPath?.let { File(it) }?.takeIf { it.exists() }
                    GapRemoverEngine.analyzeVocalsWav(
                        vocalsWav = File(proj.vocalsWavPath),
                        config = gapConfig,
                        sileroVadModelFile = vadFile
                    )
                }
            }.onSuccess { detected ->
                gapHistory.reset(detected)
                syncGapHistory(detected)
                val stats = GapRemoverEngine.computeStats(detected, gapConfig.speedUpFactor)
                exportMessage = "تم اكتشاف ${stats.gapCount} فراغ."
            }.onFailure { err ->
                exportMessage = "فشل التحليل: ${err.localizedMessage}"
            }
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
            onRangeChanged = { idx, s, e ->
                exportMessage = "معاينة فراغ ${idx + 1}/${gapRanges.size}: ${s / 1000}s → ${e / 1000}s"
            },
            onFinished = { isPlaying = false }
        )
    }

    private fun exportAudio(format: String) {
        val proj = activeProject ?: return
        isStudioBusy = true
        exportMessage = "جاري التصدير إلى Downloads/NaqiStudio…"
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
                        PublicExporter.saveToDownloads(this@MainActivity, tmpWav, "${stem}_mix.wav", "audio/wav")
                            .also { tmpWav.delete() }
                    }
                    "mix_m4a" -> {
                        val tmpWav = File(tmpDir, "_tmp_mix.wav")
                        val tmpM4a = File(tmpDir, "${stem}_mix.m4a")
                        withContext(Dispatchers.IO) {
                            GapRemoverEngine.renderSynchronizedMix(
                                File(proj.vocalsWavPath), File(proj.instrumentalWavPath), tmpWav, segs,
                                mixerState.effectiveVocalsGain(), mixerState.effectiveInstrumentalGain(),
                                gapConfig.crossfadeMs, gapConfig.speedUpFactor
                            )
                        }
                        AacM4aExporter.exportFromWav(tmpWav, tmpM4a)
                        tmpWav.delete()
                        PublicExporter.saveToDownloads(this@MainActivity, tmpM4a, "${stem}_mix.m4a", "audio/mp4")
                            .also { tmpM4a.delete() }
                    }
                    "vocals_wav" -> {
                        val tmpWav = File(tmpDir, "${stem}_vocals.wav")
                        withContext(Dispatchers.IO) {
                            GapRemoverEngine.renderWavWithSegments(
                                File(proj.vocalsWavPath), tmpWav, segs, gapConfig.crossfadeMs, gapConfig.speedUpFactor
                            )
                        }
                        PublicExporter.saveToDownloads(this@MainActivity, tmpWav, "${stem}_vocals.wav", "audio/wav")
                            .also { tmpWav.delete() }
                    }
                    else -> {
                        val tmpWav = File(tmpDir, "${stem}_instrumental.wav")
                        withContext(Dispatchers.IO) {
                            GapRemoverEngine.renderWavWithSegments(
                                File(proj.instrumentalWavPath), tmpWav, segs, gapConfig.crossfadeMs, gapConfig.speedUpFactor
                            )
                        }
                        PublicExporter.saveToDownloads(this@MainActivity, tmpWav, "${stem}_instrumental.wav", "audio/wav")
                            .also { tmpWav.delete() }
                    }
                }
            }.onSuccess { res ->
                lastExport = res
                exportMessage = "تم الحفظ في ${res.displayPath}"
            }.onFailure { err ->
                exportMessage = "فشل التصدير: ${err.localizedMessage}"
            }
            isStudioBusy = false
        }
    }

    private fun exportVideoStreamCopy() {
        val proj = activeProject ?: return
        isStudioBusy = true
        exportMessage = "جاري استبدال صوت الفيديو (Stream Copy)…"
        lifecycleScope.launch {
            runCatching {
                val stem = safeStem(proj.title)
                val tmpDir = File(cacheDir, "exports").apply { mkdirs() }
                val tmpWav = File(tmpDir, "_tmp_vid.wav")
                val tmpM4a = File(tmpDir, "_tmp_vid.m4a")
                val tmpMp4 = File(tmpDir, "${stem}_clean.mp4")
                withContext(Dispatchers.IO) {
                    GapRemoverEngine.renderSynchronizedMix(
                        File(proj.vocalsWavPath), File(proj.instrumentalWavPath), tmpWav,
                        listOf(KeepSegment(0L, durationMs)),
                        mixerState.effectiveVocalsGain(), mixerState.effectiveInstrumentalGain()
                    )
                }
                AacM4aExporter.exportFromWav(tmpWav, tmpM4a)
                VideoAudioReplacer.replaceAudioStreamCopy(
                    context = this@MainActivity,
                    sourceVideoUri = Uri.parse(proj.sourceUri),
                    replacementM4aFile = tmpM4a,
                    outputMp4File = tmpMp4
                )
                tmpWav.delete()
                tmpM4a.delete()
                PublicExporter.saveToDownloads(this@MainActivity, tmpMp4, "${stem}_clean.mp4", "video/mp4")
                    .also { tmpMp4.delete() }
            }.onSuccess { res ->
                lastExport = res
                exportMessage = "تم حفظ الفيديو في ${res.displayPath}"
            }.onFailure { err ->
                exportMessage = "فشل تصدير الفيديو: ${err.localizedMessage}"
            }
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
        startActivity(Intent.createChooser(shareIntent, "مشاركة الملف"))
    }

    private fun safeStem(name: String): String {
        return name.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9\\u0600-\\u06FF._-]"), "_")
    }
}
