package com.naqistudio.app

import android.content.Intent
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
import androidx.lifecycle.lifecycleScope
import com.naqistudio.app.core.audio.AacM4aExporter
import com.naqistudio.app.core.audio.AudioGainUtils
import com.naqistudio.app.core.audio.AudioImportMetadata
import com.naqistudio.app.core.audio.AudioImporter
import com.naqistudio.app.core.audio.MediaDecoder
import com.naqistudio.app.core.audio.MixerState
import com.naqistudio.app.core.audio.MultiTrackPlayer
import com.naqistudio.app.core.audio.WavWriter
import com.naqistudio.app.core.audio.WaveformExtractor
import com.naqistudio.app.core.util.CheckpointStore
import com.naqistudio.app.core.util.Sha256Verifier
import com.naqistudio.app.core.video.VideoAudioReplacer
import com.naqistudio.app.data.ProjectStore
import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.model.ModelRole
import com.naqistudio.app.ml.model.PinnedModelRegistry
import com.naqistudio.app.ml.ort.ChunkedMdxRunner
import com.naqistudio.app.ml.ort.OrtProviderChoice
import com.naqistudio.app.ml.vad.GapDetectorConfig
import com.naqistudio.app.ml.vad.GapHistory
import com.naqistudio.app.ml.vad.GapRemoverEngine
import com.naqistudio.app.ml.vad.KeepSegment
import com.naqistudio.app.ui.home.LocalOnnxInspection
import com.naqistudio.app.ui.home.MainScreen
import com.naqistudio.app.ui.home.SeparationUiState
import com.naqistudio.app.ui.theme.NaqiStudioTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.cancellation.CancellationException

class MainActivity : ComponentActivity() {

    private lateinit var projectStore: ProjectStore
    private lateinit var checkpointStore: CheckpointStore

    private var selectedTab by mutableIntStateOf(0)
    private var importedMedia by mutableStateOf<AudioImportMetadata?>(null)
    private var importError by mutableStateOf<String?>(null)
    private var isImporting by mutableStateOf(false)

    private var localOnnxResult by mutableStateOf<LocalOnnxInspection?>(null)
    private var onnxError by mutableStateOf<String?>(null)
    private var isHashingOnnx by mutableStateOf(false)

    private var preferredProvider by mutableStateOf(OrtProviderChoice.XNNPACK)
    private var separationState by mutableStateOf(SeparationUiState())
    private val cancelSeparationFlag = AtomicBoolean(false)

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
    private var isStudioBusy by mutableStateOf(false)

    private var player: MultiTrackPlayer? = null

    private val audioPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) handleMediaUri(uri)
    }
    private val videoPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) handleMediaUri(uri)
    }
    private val onnxPicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) importAndVerifyOnnx(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        projectStore = ProjectStore(File(filesDir, "projects"))
        checkpointStore = CheckpointStore(File(filesDir, "checkpoints"))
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
                        localOnnxResult = localOnnxResult,
                        onnxError = onnxError,
                        isHashingOnnx = isHashingOnnx,
                        preferredProvider = preferredProvider,
                        onSelectProvider = { preferredProvider = it },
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
                        isStudioBusy = isStudioBusy,
                        onPickAudio = { audioPicker.launch(arrayOf("audio/*")) },
                        onPickVideo = { videoPicker.launch(arrayOf("video/*")) },
                        onImportLocalOnnx = { onnxPicker.launch(arrayOf("*/*")) },
                        onStartSeparation = ::startOfflineSeparation,
                        onCancelSeparation = { cancelSeparationFlag.set(true) },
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
                        onExportWav = ::exportWav,
                        onExportM4a = ::exportM4a,
                        onExportVideoStreamCopy = ::exportVideoStreamCopy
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
        cancelSeparationFlag.set(true)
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
                .onSuccess { importedMedia = it }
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
                    var fileName = uri.lastPathSegment ?: "model.onnx"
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

    private fun startOfflineSeparation() {
        val media = importedMedia ?: return
        val model = localOnnxResult ?: return
        val spec = model.matchedSpec ?: return
        val modelFile = File(model.localPath)
        if (!modelFile.exists()) {
            importError = "ملف الموديل غير موجود — أعد استيراده."
            return
        }

        cancelSeparationFlag.set(false)
        separationState = SeparationUiState(isRunning = true, statusText = "جاري فك ترميز الصوت إلى PCM…")

        lifecycleScope.launch {
            runCatching {
                val jobId = "${media.displayName.hashCode()}_${spec.id}"
                val workDir = File(filesDir, "jobs/$jobId").apply { mkdirs() }
                val pcmFile = File(workDir, "input.f32")
                val origWav = File(workDir, "original.wav")
                val vocWav = File(workDir, "vocals.wav")
                val instWav = File(workDir, "instrumental.wav")

                val decoded = MediaDecoder.decodeToFloatPcmFile(
                    context = this@MainActivity,
                    uri = Uri.parse(media.uriString),
                    outputPcmFile = pcmFile
                ) { p ->
                    separationState = separationState.copy(
                        progress = p * 0.1f,
                        statusText = "فك الترميز: ${(p * 100).toInt()}%"
                    )
                }

                withContext(Dispatchers.IO) {
                    writePcmToWav(decoded.pcmFile, origWav, decoded.sampleRateHz, decoded.channels)
                    val runner = ChunkedMdxRunner(checkpointStore)
                    val result = runner.run(
                        jobId = jobId,
                        sourceUri = media.uriString,
                        inputPcmFile = decoded.pcmFile,
                        inputSampleRateHz = decoded.sampleRateHz,
                        inputChannels = decoded.channels,
                        inputTotalFrames = decoded.totalFrames,
                        modelFile = modelFile,
                        spec = spec,
                        workDir = workDir,
                        outVocalsWav = vocWav,
                        outInstrumentalWav = instWav,
                        preferredProvider = preferredProvider,
                        shouldStop = { cancelSeparationFlag.get() }
                    ) { done, total, provider ->
                        val frac = 0.1f + 0.9f * (done.toFloat() / maxOf(1, total))
                        separationState = SeparationUiState(
                            isRunning = true,
                            progress = frac,
                            completedChunks = done,
                            totalChunks = total,
                            activeProvider = provider,
                            statusText = "Chunk $done/$total (${provider.name})"
                        )
                    }

                    val project = StudioProject(
                        id = jobId,
                        title = media.displayName,
                        sourceUri = media.uriString,
                        hasVideoTrack = media.hasVideoTrack,
                        modelId = spec.id,
                        vocalsWavPath = result.vocalsWav.absolutePath,
                        instrumentalWavPath = result.instrumentalWav.absolutePath,
                        originalWavPath = origWav.absolutePath
                    )
                    projectStore.save(project)
                    project to result
                }
            }.onSuccess { (project, result) ->
                savedProjects = projectStore.listAll()
                separationState = SeparationUiState(
                    isRunning = false,
                    progress = 1f,
                    completedChunks = result.chunksCompleted,
                    totalChunks = result.totalChunks,
                    activeProvider = result.activeProvider,
                    statusText = "اكتمل الفصل في ${"%.1f".format(result.elapsedMs / 1000f)} ثانية (${result.activeProvider.name})"
                )
                openProjectInStudio(project)
            }.onFailure { err ->
                val msg = if (err is CancellationException) {
                    "تم الإيقاف وحفظ التقدم — يمكنك الاستئناف لاحقاً."
                } else {
                    "خطأ: ${err.localizedMessage ?: err.javaClass.simpleName}"
                }
                separationState = SeparationUiState(isRunning = false, statusText = msg)
            }
        }
    }

    private fun openProjectInStudio(project: StudioProject) {
        player?.close()
        activeProject = project
        selectedTab = 1
        exportMessage = null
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
                    GapRemoverEngine.analyzeVocalsWav(File(proj.vocalsWavPath), gapConfig)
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
        val firstGap = GapRemoverEngine.selectedGapSegments(segments).firstOrNull() ?: return
        isPlaying = true
        exportMessage = "معاينة أول فراغ محدد: ${firstGap.startMs / 1000}s → ${firstGap.endMs / 1000}s"
        p.play(
            startMs = firstGap.startMs,
            endMs = firstGap.endMs,
            onPositionMs = { positionMs = it },
            onFinished = { isPlaying = false }
        )
    }

    private fun exportWav() {
        val proj = activeProject ?: return
        isStudioBusy = true
        exportMessage = "جاري تصدير WAV (مع Auto-Headroom ومزامنة المسارات)…"
        lifecycleScope.launch {
            runCatching {
                withContext(Dispatchers.IO) {
                    val outDir = File(getExternalFilesDir(null) ?: filesDir, "exports").apply { mkdirs() }
                    val outFile = File(outDir, "${safeStem(proj.title)}_mix.wav")
                    val segs = segments.ifEmpty { listOf(KeepSegment(0L, durationMs)) }
                    GapRemoverEngine.renderSynchronizedMix(
                        vocalsWav = File(proj.vocalsWavPath),
                        instrumentalWav = File(proj.instrumentalWavPath),
                        outputMixWav = outFile,
                        segments = segs,
                        vocalsGain = mixerState.effectiveVocalsGain(),
                        instrumentalGain = mixerState.effectiveInstrumentalGain(),
                        crossfadeMs = gapConfig.crossfadeMs,
                        speedUpFactor = gapConfig.speedUpFactor
                    )
                    outFile
                }
            }.onSuccess { exportMessage = "تم حفظ WAV: ${it.absolutePath}" }
                .onFailure { exportMessage = "فشل التصدير: ${it.localizedMessage}" }
            isStudioBusy = false
        }
    }

    private fun exportM4a() {
        val proj = activeProject ?: return
        isStudioBusy = true
        exportMessage = "جاري تصدير M4A (AAC)…"
        lifecycleScope.launch {
            runCatching {
                val outDir = File(getExternalFilesDir(null) ?: filesDir, "exports").apply { mkdirs() }
                val tmpWav = File(outDir, "_tmp_export.wav")
                val outM4a = File(outDir, "${safeStem(proj.title)}_mix.m4a")
                withContext(Dispatchers.IO) {
                    val segs = segments.ifEmpty { listOf(KeepSegment(0L, durationMs)) }
                    GapRemoverEngine.renderSynchronizedMix(
                        vocalsWav = File(proj.vocalsWavPath),
                        instrumentalWav = File(proj.instrumentalWavPath),
                        outputMixWav = tmpWav,
                        segments = segs,
                        vocalsGain = mixerState.effectiveVocalsGain(),
                        instrumentalGain = mixerState.effectiveInstrumentalGain(),
                        crossfadeMs = gapConfig.crossfadeMs,
                        speedUpFactor = gapConfig.speedUpFactor
                    )
                }
                AacM4aExporter.exportFromWav(tmpWav, outM4a)
                tmpWav.delete()
                outM4a
            }.onSuccess { exportMessage = "تم حفظ M4A: ${it.absolutePath}" }
                .onFailure { exportMessage = "فشل تصدير M4A: ${it.localizedMessage}" }
            isStudioBusy = false
        }
    }

    private fun exportVideoStreamCopy() {
        val proj = activeProject ?: return
        isStudioBusy = true
        exportMessage = "جاري استبدال صوت الفيديو (Stream Copy)…"
        lifecycleScope.launch {
            runCatching {
                val outDir = File(getExternalFilesDir(null) ?: filesDir, "exports").apply { mkdirs() }
                val tmpWav = File(outDir, "_tmp_vid.wav")
                val tmpM4a = File(outDir, "_tmp_vid.m4a")
                val outMp4 = File(outDir, "${safeStem(proj.title)}_clean.mp4")
                withContext(Dispatchers.IO) {
                    val fullKeep = listOf(KeepSegment(0L, durationMs))
                    GapRemoverEngine.renderSynchronizedMix(
                        vocalsWav = File(proj.vocalsWavPath),
                        instrumentalWav = File(proj.instrumentalWavPath),
                        outputMixWav = tmpWav,
                        segments = fullKeep,
                        vocalsGain = mixerState.effectiveVocalsGain(),
                        instrumentalGain = mixerState.effectiveInstrumentalGain()
                    )
                }
                AacM4aExporter.exportFromWav(tmpWav, tmpM4a)
                VideoAudioReplacer.replaceAudioStreamCopy(
                    context = this@MainActivity,
                    sourceVideoUri = Uri.parse(proj.sourceUri),
                    replacementM4aFile = tmpM4a,
                    outputMp4File = outMp4
                )
                tmpWav.delete()
                tmpM4a.delete()
                outMp4
            }.onSuccess { exportMessage = "تم حفظ الفيديو (Stream Copy): ${it.absolutePath}" }
                .onFailure { exportMessage = "فشل تصدير الفيديو: ${it.localizedMessage}" }
            isStudioBusy = false
        }
    }

    private fun writePcmToWav(pcmFile: File, wavFile: File, sampleRate: Int, channels: Int) {
        WavWriter(wavFile, sampleRate, channels, WavWriter.Format.PCM_16).use { writer ->
            val buf = ByteArray(64 * 1024)
            RandomAccessFile(pcmFile, "r").use { raf ->
                while (true) {
                    val read = raf.read(buf)
                    if (read <= 0) break
                    val floats = FloatArray(read / 4)
                    ByteBuffer.wrap(buf, 0, read).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(floats)
                    val peak = AudioGainUtils.measurePeak(floats)
                    if (peak > 0.99f) {
                        AudioGainUtils.applyGainInPlace(floats, AudioGainUtils.computeHeadroomGain(peak))
                    }
                    writer.writeSamples(floats)
                }
            }
        }
    }

    private fun safeStem(name: String): String {
        return name.substringBeforeLast('.').replace(Regex("[^a-zA-Z0-9\\u0600-\\u06FF._-]"), "_")
    }
}
