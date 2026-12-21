package com.naqistudio.app.core.util

import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class ProcessingCheckpoint(
    val jobId: String,
    val sourceUri: String,
    val modelId: String,
    val modelSha256: String,
    val totalChunks: Int,
    val lastCompletedChunkIndex: Int, // -1 if none completed yet
    val sampleRateHz: Int,
    val channels: Int,
    val totalFrames: Long,
    val updatedAtEpochMs: Long
) {
    val isComplete: Boolean
        get() = totalChunks > 0 && lastCompletedChunkIndex >= totalChunks - 1
}

/**
 * Atomic disk-backed checkpoint store for Android 15/16 `mediaProcessing`
 * `onTimeout()` handling and crash-safe resume.
 */
class CheckpointStore(private val directory: File) {

    private val json = Json {
        prettyPrint = true
        ignoreUnknownKeys = true
    }

    init {
        directory.mkdirs()
    }

    fun save(checkpoint: ProcessingCheckpoint) {
        val target = fileFor(checkpoint.jobId)
        val tmp = File(directory, "${checkpoint.jobId}.checkpoint.tmp")
        tmp.writeText(json.encodeToString(checkpoint), Charsets.UTF_8)
        if (target.exists()) target.delete()
        if (!tmp.renameTo(target)) {
            tmp.copyTo(target, overwrite = true)
            tmp.delete()
        }
    }

    fun load(jobId: String): ProcessingCheckpoint? {
        val file = fileFor(jobId)
        if (!file.exists()) return null
        return runCatching {
            json.decodeFromString<ProcessingCheckpoint>(file.readText(Charsets.UTF_8))
        }.getOrNull()
    }

    fun clear(jobId: String) {
        fileFor(jobId).delete()
    }

    private fun fileFor(jobId: String): File {
        val safe = jobId.replace(Regex("[^a-zA-Z0-9._-]"), "_")
        return File(directory, "$safe.checkpoint.json")
    }
}
