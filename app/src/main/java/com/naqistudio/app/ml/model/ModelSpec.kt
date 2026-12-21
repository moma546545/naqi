package com.naqistudio.app.ml.model

import kotlinx.serialization.Serializable

@Serializable
enum class ModelRole {
    /** Separates singing/speech vocals from instrumental music. */
    VOCAL_SEPARATION,

    /** Speech enhancement / denoising only — NOT music-from-vocal separation. */
    SPEECH_ENHANCEMENT,

    /** Voice Activity Detection used by Smart Gap Remover. */
    VAD
}

@Serializable
enum class ModelPrecision {
    FP32,
    FP16
}

@Serializable
enum class PrimaryStem {
    VOCALS,
    INSTRUMENTAL,
    SPEECH,
    NONE
}

/**
 * Immutable technical specification for every ONNX model accepted by Naqi Studio.
 * Floating branches (like raw `main` URLs) are intentionally disallowed by policy.
 */
@Serializable
data class ModelSpec(
    val id: String,
    val version: String,
    val displayName: String,
    val role: ModelRole,
    val sampleRate: Int,
    val inputShape: List<Int>,
    val outputShape: List<Int>,
    val normalization: String,
    val chunkFrames: Int,
    val overlapRatio: Float,
    val nFft: Int? = null,
    val hopLength: Int? = null,
    val dimF: Int? = null,
    val compensate: Float = 1.0f,
    val primaryStem: PrimaryStem,
    val precision: ModelPrecision,
    /** Immutable URL pinned to a specific commit SHA or release tag (null until verified in Phase 0). */
    val pinnedUrl: String? = null,
    /** Real lowercase hex SHA-256 checksum (null until verified in Phase 0). */
    val sha256: String? = null,
    val license: String,
    val licenseVerified: Boolean,
    val isExperimental: Boolean = false,
    val notes: String = ""
) {
    /** Returns true only when URL is pinned (non-floating) and SHA-256 is verified. */
    val isDownloadReady: Boolean
        get() = !pinnedUrl.isNullOrBlank() &&
            !pinnedUrl.contains("/main/") &&
            !pinnedUrl.contains("/master/") &&
            !sha256.isNullOrBlank() &&
            sha256.length == 64 &&
            licenseVerified
}
