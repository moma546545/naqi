package com.naqistudio.app.data

import com.naqistudio.app.core.audio.AudioGainUtils
import com.naqistudio.app.ml.vad.KeepSegment
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class StudioProject(
    val id: String,
    val title: String,
    val sourceUri: String,
    val hasVideoTrack: Boolean,
    val modelId: String,
    val vocalsWavPath: String,
    val instrumentalWavPath: String,
    val originalWavPath: String? = null,
    val segments: List<KeepSegment> = emptyList(),
    val isJumpcutOnly: Boolean = false,
    val presetId: String = "standard",
    val extraStems: Map<String, String> = emptyMap(),
    val mp3VocalsPath: String? = null,
    val mp3InstPath: String? = null,
    val extraStemsMp3: Map<String, String> = emptyMap(),
    val wasTrimmedVideo: Boolean = false,
    val remoteJobId: String? = null,
    val musicalKey: String? = null,
    val bpm: Int? = null,
    val transcriptSrt: String? = null,
    val transcriptWordsJson: String? = null,
    val keepModeId: String = "both",
    val savedDisplayPath: String? = null,
    val updatedAtEpochMs: Long = System.currentTimeMillis()
) {
    fun projectDir(): File? = File(vocalsWavPath).parentFile
    fun vocPeaksCache(): File? = projectDir()?.let { File(it, "voc_peaks.bin") }
    fun instPeaksCache(): File? = projectDir()?.let { File(it, "inst_peaks.bin") }

    fun diskSizeBytes(): Long {
        val dir = File(vocalsWavPath).parentFile
        return if (dir != null && dir.exists()) {
            AudioGainUtils.folderSizeBytes(dir)
        } else {
            listOfNotNull(vocalsWavPath, instrumentalWavPath, originalWavPath, mp3VocalsPath, mp3InstPath)
                .sumOf { File(it).takeIf(File::exists)?.length() ?: 0L }
        }
    }
}

/**
 * Lightweight atomic JSON project store (Phase 3).
 * Keeps zero extra annotation-processor dependencies while staying cleanly
 * swappable for Room Database in a future release.
 */
class ProjectStore(private val projectsDir: File) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    init {
        projectsDir.mkdirs()
    }

    fun save(project: StudioProject) {
        val target = fileFor(project.id)
        val tmp = File(projectsDir, "${project.id}.json.tmp")
        tmp.writeText(json.encodeToString(project), Charsets.UTF_8)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    fun listAll(): List<StudioProject> {
        return projectsDir.listFiles { f -> f.extension == "json" }
            ?.mapNotNull { file ->
                runCatching { json.decodeFromString<StudioProject>(file.readText(Charsets.UTF_8)) }.getOrNull()
            }
            ?.sortedByDescending { it.updatedAtEpochMs }
            .orEmpty()
    }

    fun delete(projectId: String) {
        fileFor(projectId).delete()
    }

    fun rename(projectId: String, newTitle: String): StudioProject? {
        val target = fileFor(projectId)
        if (!target.exists()) return null
        val existing = runCatching { json.decodeFromString<StudioProject>(target.readText(Charsets.UTF_8)) }.getOrNull()
            ?: return null
        val cleaned = newTitle.trim()
        if (cleaned.isEmpty()) return existing
        val updated = existing.copy(title = cleaned, updatedAtEpochMs = System.currentTimeMillis())
        save(updated)
        return updated
    }

    private fun fileFor(id: String): File {
        val safe = id.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(projectsDir, "$safe.json")
    }
}
