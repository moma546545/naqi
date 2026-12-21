package com.naqistudio.app.ml.vad

import kotlinx.serialization.Serializable

@Serializable
enum class GapDetectionMode {
    /** Uses RMS energy hysteresis tuned for singing vocals & music gaps. */
    SONGS,

    /** Fuses Silero VAD (when loaded) + RMS energy for speech/video clips. */
    SPEECH_VIDEO
}

@Serializable
enum class SegmentAction {
    KEEP,
    CUT,
    MUTE,
    SPEED_UP
}

@Serializable
data class KeepSegment(
    val startMs: Long,
    val endMs: Long,
    val action: SegmentAction = SegmentAction.KEEP
) {
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

@Serializable
data class GapDetectorConfig(
    val mode: GapDetectionMode = GapDetectionMode.SONGS,
    /** Energy threshold (dBFS) to enter active vocal state. */
    val openDb: Float = -34f,
    /** Lower energy threshold (dBFS) to exit active vocal state (hysteresis). */
    val closeDb: Float = -42f,
    /** Minimum contiguous silence/music-only duration to mark as a removable gap. */
    val minGapMs: Long = 2000L,
    /** Safety padding preserved before each active vocal phrase. */
    val paddingBeforeMs: Long = 180L,
    /** Safety padding preserved after each active vocal phrase. */
    val paddingAfterMs: Long = 220L,
    /** Crossfade duration applied at every cut boundary to prevent clicks/pops. */
    val crossfadeMs: Long = 35L,
    /** Preserves brief natural breath pauses inside phrases instead of chopping them. */
    val preserveBreaths: Boolean = true,
    val maxBreathMs: Long = 650L,
    /** Speech probability threshold used when Silero VAD is attached in SPEECH_VIDEO mode. */
    val vadSpeechThreshold: Float = 0.5f,
    /** Default action applied to newly detected gaps. */
    val defaultGapAction: SegmentAction = SegmentAction.CUT,
    /** Speed multiplier used when action is SPEED_UP (synced audio+video in Phase 5). */
    val speedUpFactor: Float = 2.0f
)

data class GapStats(
    val gapCount: Int,
    val totalRemovedMs: Long,
    val keptDurationMs: Long,
    val originalDurationMs: Long
)
