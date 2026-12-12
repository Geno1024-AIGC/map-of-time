package com.geno1024.ai.mapoftime.ui.video

internal const val TRIP_VIDEO_FPS = 30

/** A share target chokes on minute-long clips; this is the window we allow. */
internal const val TRIP_VIDEO_MIN_DURATION_MS = 3_000L
internal const val TRIP_VIDEO_MAX_DURATION_MS = 120_000L

internal const val TRIP_VIDEO_DEFAULT_DURATION_MS = 12_000L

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
    (clampTripVideoDuration(durationMs) * TRIP_VIDEO_FPS / 1000L).toInt().coerceAtLeast(2)

/**
 * Maps a video frame back to the moment on the trip. The first frame is the
 * first fix and the last frame is the last fix, so the clip never cuts off
 * either end of the recording.
 */
internal fun tripVideoAtMs(startMs: Long, endMs: Long, frame: Int, frameCount: Int): Long {
    if (frameCount <= 1) return endMs
    val span = (endMs - startMs).coerceAtLeast(0L)
    val index = frame.coerceIn(0, frameCount - 1)
    return startMs + span * index / (frameCount - 1)
}
