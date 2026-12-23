package com.naqistudio.app.ml.cloud

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

@Serializable
data class ActiveCloudJob(
    val jobId: String,
    val projectId: String,
    val title: String,
    val sourceUri: String,
    val hasVideoTrack: Boolean,
    val modelId: String,
    val presetId: String,
    val qualityId: String,
    val workDirPath: String,
    val origWavPath: String,
    val isTrimmed: Boolean,
    val startedAtMs: Long
)

/**
 * Persists the latest in-flight cloud separation job so polling can seamlessly resume
 * in-app or complete in the background via `JobWatchWorker` with a completion notification.
 */
class ActiveJobStore(context: Context) {
    private val prefs = context.getSharedPreferences("naqi_active_job", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun save(job: ActiveCloudJob) {
        prefs.edit().putString(KEY_JOB, json.encodeToString(job)).apply()
    }

    fun load(): ActiveCloudJob? {
        val raw = prefs.getString(KEY_JOB, null) ?: return null
        return runCatching { json.decodeFromString<ActiveCloudJob>(raw) }.getOrNull()
    }

    fun clear() {
        prefs.edit().remove(KEY_JOB).apply()
    }

    companion object {
        private const val KEY_JOB = "last_active_job"
    }
}
