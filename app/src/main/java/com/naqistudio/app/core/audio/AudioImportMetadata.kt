package com.naqistudio.app.core.audio

data class AudioImportMetadata(
    val uriString: String,
    val displayName: String,
    val mimeType: String,
    val sizeBytes: Long,
    val durationMs: Long,
    val sampleRateHz: Int?,
    val channelCount: Int?,
    val hasVideoTrack: Boolean
)
