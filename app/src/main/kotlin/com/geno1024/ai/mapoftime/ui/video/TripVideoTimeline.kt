package com.geno1024.ai.mapoftime.ui.video

internal const val TRIP_VIDEO_FPS = 30

/** A share target chokes on minute-long clips; this is the window we allow. */
internal const val TRIP_VIDEO_MIN_DURATION_MS = 3_000L
internal const val TRIP_VIDEO_MAX_DURATION_MS = 120_000L

internal const val TRIP_VIDEO_DEFAULT_DURATION_MS = 12_000L

/** Each end of the clip is held still so the start and the arrival can be read. */
internal const val TRIP_VIDEO_HOLD_MS = 2_000L

internal val TRIP_VIDEO_DURATION_PRESETS_MS = listOf(6_000L, 12_000L, 30_000L, 60_000L)

internal val TRIP_VIDEO_SPEED_PRESETS = listOf(10, 30, 60, 120, 300)

internal const val TRIP_VIDEO_DEFAULT_SPEED = 30

/** Whether the user picked a fixed clip length or a time-lapse multiplier. */
internal enum class TripVideoLengthMode { DURATION, SPEED }

/** Export happens in two visible stages so a long download is not a freeze. */
internal enum class TripVideoPhase { TILES, FRAMES }

internal data class TripVideoProgress(
    val phase: TripVideoPhase,
    /** Completion within [phase], 0..1. */
    val fraction: Float,
) {
    /** One bar for both stages; tiles are the cheaper but less predictable half. */
    val overall: Float
        get() {
            val clamped = fraction.coerceIn(0f, 1f)
            return when (phase) {
                TripVideoPhase.TILES -> clamped * TILE_SHARE
                TripVideoPhase.FRAMES -> TILE_SHARE + clamped * (1f - TILE_SHARE)
            }
        }

    private companion object {
        const val TILE_SHARE = 0.35f
    }
}

internal fun clampTripVideoDuration(durationMs: Long): Long =
    durationMs.coerceIn(TRIP_VIDEO_MIN_DURATION_MS, TRIP_VIDEO_MAX_DURATION_MS)

/** A trip of [tripMs] played at [speed]x, held inside the allowed window. */
internal fun tripVideoDurationForSpeed(tripMs: Long, speed: Int): Long =
    clampTripVideoDuration(tripMs.coerceAtLeast(0L) / speed.coerceAtLeast(1))

internal fun tripVideoFrameCount(durationMs: Long): Int =
    ((clampTripVideoDuration(durationMs) + 2 * TRIP_VIDEO_HOLD_MS) * TRIP_VIDEO_FPS / 1000L)
        .toInt()
        .coerceAtLeast(2)

/** Full length of the exported clip, including the two held ends. */
internal fun tripVideoTotalDurationMs(durationMs: Long): Long =
    clampTripVideoDuration(durationMs) + 2 * TRIP_VIDEO_HOLD_MS

/**
 * Maps a video frame back to the moment on the trip. The clip opens on the
 * first fix and holds it, then follows the recording, then holds the last fix
 * before the file ends, so neither end flashes past.
 */
internal fun tripVideoAtMs(startMs: Long, endMs: Long, frame: Int, frameCount: Int): Long {
    if (frameCount <= 1) return endMs
    val hold = minOf(
        (TRIP_VIDEO_HOLD_MS * TRIP_VIDEO_FPS / 1000L).toInt(),
        (frameCount - 1) / 2,
    )
    val index = frame.coerceIn(0, frameCount - 1)
    if (index < hold) return startMs
    if (index >= frameCount - hold) return endMs
    val movingFrames = frameCount - 2 * hold
    val movingIndex = index - hold
    val span = (endMs - startMs).coerceAtLeast(0L)
    return startMs + span * movingIndex / (movingFrames - 1).coerceAtLeast(1)
}
