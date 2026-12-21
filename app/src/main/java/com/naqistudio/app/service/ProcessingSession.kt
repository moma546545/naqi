package com.naqistudio.app.service

import com.naqistudio.app.data.StudioProject
import com.naqistudio.app.ml.ort.OrtProviderChoice
import com.naqistudio.app.ml.ort.SeparationPreset
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

data class SeparationUiState(
    val isRunning: Boolean = false,
    val statusText: String = "",
    val progress: Float = 0f,
    val completedChunks: Int = 0,
    val totalChunks: Int = 0,
    val activeProvider: OrtProviderChoice? = null
)

data class SeparationJobRequest(
    val jobId: String,
    val displayName: String,
    val sourceUri: String,
    val hasVideoTrack: Boolean,
    val modelId: String,
    val modelPath: String,
    val preferredProvider: OrtProviderChoice,
    val preset: SeparationPreset = SeparationPreset.BALANCED,
    val trimStartMs: Long = 0L,
    val trimEndMs: Long? = null
)

/**
 * In-process state bridge between [ProcessingService] (`mediaProcessing` Foreground Service)
 * and the Compose UI so separation keeps running safely even when the screen turns off or
 * the activity is recreated.
 */
object ProcessingSession {

    private val _state = MutableStateFlow(SeparationUiState())
    val state: StateFlow<SeparationUiState> = _state.asStateFlow()

    private val _completedProjects = MutableSharedFlow<StudioProject>(extraBufferCapacity = 4)
    val completedProjects: SharedFlow<StudioProject> = _completedProjects.asSharedFlow()

    val cancelRequested = AtomicBoolean(false)

    @Volatile
    var pendingRequest: SeparationJobRequest? = null

    fun updateState(newState: SeparationUiState) {
        _state.value = newState
    }

    fun emitCompleted(project: StudioProject) {
        _completedProjects.tryEmit(project)
    }

    fun requestCancel() {
        cancelRequested.set(true)
    }

    fun clearCancel() {
        cancelRequested.set(false)
    }
}
