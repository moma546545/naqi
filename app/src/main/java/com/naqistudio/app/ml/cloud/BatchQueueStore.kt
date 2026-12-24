package com.naqistudio.app.ml.cloud

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
enum class QueueItemStatus { QUEUED, RUNNING, DONE, FAILED }

@Serializable
data class PersistedQueueItem(
    val id: String,
    val uriString: String,
    val displayName: String,
    val hasVideoTrack: Boolean = false,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long? = null,
    val status: QueueItemStatus = QueueItemStatus.QUEUED,
    val progress: Float = 0f,
    val phaseIndex: Int = 0,
    val etaSeconds: Int? = null,
    val statusText: String = "",
    val error: String? = null,
    val remoteJobId: String? = null,
    val projectId: String? = null,
    val workDirPath: String? = null,
    val savedFilesCount: Int = 0
)

/**
 * Persisted queue state (token intentionally excluded; always read from encrypted `CloudConfigStore`).
 */
@Serializable
data class BatchQueueSnapshot(
    val batchId: String,
    val folderName: String,
    val serverUrl: String,
    val modelId: String,
    val presetId: String,
    val qualityId: String,
    val outputFormatId: String,
    val keepModeId: String = CloudKeepMode.BOTH.id,
    val applyDereverb: Boolean = false,
    val autoSaveToDevice: Boolean = true,
    val items: List<PersistedQueueItem> = emptyList(),
    val isActive: Boolean = false,
    val startedAtMs: Long = 0L,
    val finishedAtMs: Long = 0L,
    val currentIndex: Int = 0,
    val summaryText: String? = null
) {
    val isBatch: Boolean get() = items.size > 1
    val doneCount: Int get() = items.count { it.status == QueueItemStatus.DONE }
    val failedCount: Int get() = items.count { it.status == QueueItemStatus.FAILED }
}

/**
 * Thread-safe atomic JSON queue store + in-process `StateFlow` so the UI stays live while open
 * and seamlessly resumes state after the app is swiped away and reopened.
 */
object BatchQueueStore {
    private val json = Json {
        prettyPrint = false
        ignoreUnknownKeys = true
    }
    private val lock = Any()
    private val _state = MutableStateFlow<BatchQueueSnapshot?>(null)
    val state: StateFlow<BatchQueueSnapshot?> = _state.asStateFlow()

    private fun fileFor(context: Context): File = File(context.filesDir, "batch_queue.json")

    fun load(context: Context): BatchQueueSnapshot? {
        synchronized(lock) {
            _state.value?.let { return it }
            val f = fileFor(context)
            if (!f.exists()) return null
            val loaded = runCatching {
                json.decodeFromString<BatchQueueSnapshot>(f.readText(Charsets.UTF_8))
            }.getOrNull()
            _state.value = loaded
            return loaded
        }
    }

    fun save(context: Context, snapshot: BatchQueueSnapshot) {
        synchronized(lock) {
            val target = fileFor(context)
            val tmp = File(context.filesDir, "batch_queue.json.tmp")
            tmp.writeText(json.encodeToString(snapshot), Charsets.UTF_8)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                tmp.copyTo(target, overwrite = true)
                tmp.delete()
            }
            _state.value = snapshot
        }
    }

    fun update(context: Context, transform: (BatchQueueSnapshot) -> BatchQueueSnapshot): BatchQueueSnapshot? {
        synchronized(lock) {
            val current = _state.value ?: load(context) ?: return null
            val next = transform(current)
            save(context, next)
            return next
        }
    }

    fun clear(context: Context) {
        synchronized(lock) {
            fileFor(context).delete()
            _state.value = null
        }
    }
}
