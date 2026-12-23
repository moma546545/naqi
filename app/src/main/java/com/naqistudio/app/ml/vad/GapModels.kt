package com.naqistudio.app.ml.vad

import kotlinx.serialization.Serializable

@Serializable
enum class GapDetectionMode {
    /** Tuned for singing vocals & longer music-only breaks. */
    SONGS,

    /** Tighter thresholds tuned for speech/video clips. */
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
    val openDb: Float = -34f,
    val closeDb: Float = -42f,
    val minGapMs: Long = 2000L,
    val paddingBeforeMs: Long = 180L,
    val paddingAfterMs: Long = 220L,
    val crossfadeMs: Long = 35L,
    val preserveBreaths: Boolean = true,
    val maxBreathMs: Long = 650L,
    val defaultGapAction: SegmentAction = SegmentAction.CUT,
    val speedUpFactor: Float = 2.0f,
    /** Dual stem detection: compares `Vocals` energy against `Instrumental` to catch reverb-bleed interludes. */
    val useDualStemRatio: Boolean = true,
    /** Minimum `vocalsDb - instDb` ratio (dB) required when music is active (`instDb > -45 dB`). */
    val vocalOverInstMinDb: Float = -6f
)

data class GapStats(
    val gapCount: Int,
    val totalRemovedMs: Long,
    val keptDurationMs: Long,
    val originalDurationMs: Long
)
