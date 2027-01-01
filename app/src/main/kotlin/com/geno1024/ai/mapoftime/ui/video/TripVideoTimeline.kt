package com.geno1024.ai.mapoftime.ui.video

import kotlin.math.roundToInt

internal const val TRIP_VIDEO_FPS = 30

/** The allowed window when length limiting is on. */
internal const val TRIP_VIDEO_MIN_DURATION_MS = 3_000L
internal const val TRIP_VIDEO_MAX_DURATION_MS = 120_000L

/** Floor when the limit is off, just to avoid a zero-length clip. */
internal const val TRIP_VIDEO_FREE_MIN_DURATION_MS = 1_000L

internal const val TRIP_VIDEO_DEFAULT_DURATION_MS = 12_000L

/** Default still at each end so the start and the arrival can be read. */
internal const val TRIP_VIDEO_DEFAULT_HOLD_MS = 2_000L

/** Longest still the config page offers; longer would make the clip drag. */
internal const val TRIP_VIDEO_MAX_HOLD_MS = 6_000L

/** The closing zoom-out to the whole route. */
internal const val TRIP_VIDEO_OVERVIEW_MS = 3_000L

/** Rest on the full-route shot before the clip ends. */
internal const val TRIP_VIDEO_OVERVIEW_HOLD_MS = 2_000L

internal val TRIP_VIDEO_DURATION_PRESETS_MS = listOf(6_000L, 12_000L, 30_000L, 60_000L)

internal val TRIP_VIDEO_SPEED_PRESETS = listOf(10, 30, 60, 120, 300)

/** 0 means no still at that end. */
internal val TRIP_VIDEO_HOLD_PRESETS_MS = listOf(0L, 1_000L, 2_000L, 3_000L, 5_000L)

internal const val TRIP_VIDEO_DEFAULT_SPEED = 30

/** Whether the user picked a fixed clip length or a time-lapse multiplier. */
internal enum class TripVideoLengthMode { DURATION, SPEED }

/** Export happens in two visible stages so a long download is not a freeze. */
internal enum class TripVideoPhase { TILES, FRAMES }

/**
 * Everything that decides the shape of an exported clip. The middle follows
 * the recording; each end can be held still, and the clip can finish with a
 * zoom-out that shows the whole route.
 */
internal data class TripVideoPlan(
    val movingMs: Long,
    val startHoldMs: Long,
    val endHoldMs: Long,
    val overviewMs: Long,
    val overviewHoldMs: Long,
    val showMultiplier: Boolean = false,
) {
    val totalMs: Long = movingMs + startHoldMs + endHoldMs + overviewMs + overviewHoldMs
    val frameCount: Int = (totalMs * TRIP_VIDEO_FPS / 1000L).toInt().coerceAtLeast(2)
    val overviewStartMs: Long = startHoldMs + movingMs + endHoldMs

    /** Video time at [frame], clamped to the last frame. */
    private fun elapsedMs(frame: Int): Long {
        val clamped = frame.coerceIn(0, frameCount - 1)
        // Land exactly on the end so the last frame is the arrival (and the
        // overview is complete) instead of stopping one frame short.
        return if (clamped == frameCount - 1) {
            totalMs
        } else {
            clamped * 1000L / TRIP_VIDEO_FPS
        }
    }

    /**
     * The moment on the trip that [frame] shows. Holds and the overview all
     * sit on the last fix, so the clock freezes while the camera is still.
     */
    fun atMs(startMs: Long, endMs: Long, frame: Int): Long {
        val elapsed = elapsedMs(frame)
        val span = (endMs - startMs).coerceAtLeast(0L)
        return when {
            elapsed <= startHoldMs -> startMs
            elapsed >= startHoldMs + movingMs -> endMs
            else -> startMs + span * (elapsed - startHoldMs) / movingMs.coerceAtLeast(1L)
        }
    }

    /**
     * 0..1 while the closing zoom-out runs, then 1 for the closing hold, or
     * null when the overview is off or has not started.
     */
    fun overviewProgress(frame: Int): Float? {
        if (overviewMs <= 0L) return null
        val elapsed = elapsedMs(frame)
        if (elapsed < overviewStartMs) return null
        val fraction = (elapsed - overviewStartMs).toFloat() / overviewMs.toFloat()
        return fraction.coerceIn(0f, 1f)
    }

    companion object {
        fun of(
            movingMs: Long,
            startHoldMs: Long,
            endHoldMs: Long,
            overview: Boolean,
            limitDuration: Boolean,
            showMultiplier: Boolean = false,
        ): TripVideoPlan = TripVideoPlan(
            movingMs = clampTripVideoDuration(movingMs, limitDuration),
            startHoldMs = clampTripVideoHold(startHoldMs),
            endHoldMs = clampTripVideoHold(endHoldMs),
            overviewMs = if (overview) TRIP_VIDEO_OVERVIEW_MS else 0L,
            overviewHoldMs = if (overview) TRIP_VIDEO_OVERVIEW_HOLD_MS else 0L,
            showMultiplier = showMultiplier,
        )
    }
}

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

internal fun clampTripVideoDuration(durationMs: Long, limited: Boolean): Long =
    if (limited) {
        durationMs.coerceIn(TRIP_VIDEO_MIN_DURATION_MS, TRIP_VIDEO_MAX_DURATION_MS)
    } else {
        durationMs.coerceAtLeast(TRIP_VIDEO_FREE_MIN_DURATION_MS)
    }

internal fun clampTripVideoHold(holdMs: Long): Long =
    holdMs.coerceIn(0L, TRIP_VIDEO_MAX_HOLD_MS)

/** A trip of [tripMs] played at [speed]x. */
internal fun tripVideoDurationForSpeed(tripMs: Long, speed: Int, limited: Boolean): Long =
    clampTripVideoDuration(tripMs.coerceAtLeast(0L) / speed.coerceAtLeast(1), limited)

/**
 * Playback rate of the moving part: recorded seconds per video second. It
 * matches what is on screen even when the length limit trimmed the speed.
 */
internal fun tripVideoPlaybackMultiplier(tripMs: Long, movingMs: Long): Double =
    tripMs.coerceAtLeast(0L).toDouble() / movingMs.coerceAtLeast(1L).toDouble()

/**
 * Label for [multiplier]: whole numbers stay whole (30 -> "30"), fractions get
 * one decimal place (2.14 -> "2.1"), locale-independent.
 */
internal fun formatTripVideoMultiplier(multiplier: Double): String {
    val tenths = (multiplier.coerceAtLeast(0.0) * 10.0).roundToInt()
    return if (tenths % 10 == 0) {
        (tenths / 10).toString()
    } else {
        "${tenths / 10}.${tenths % 10}"
    }
}

/**
 * Smoothstep shared by the pan and the zoom of the closing shot, so the two
 * stay on the same timeline. [progress] is clamped to 0..1.
 */
internal fun tripVideoOverviewEase(progress: Float): Double {
    val clamped = progress.coerceIn(0f, 1f).toDouble()
    return clamped * clamped * (3.0 - 2.0 * clamped)
}

/**
 * Blends the world window rather than the zoom level: the viewport's bounds
 * move linearly from the follow shot to the full-route shot. A point that is
 * visible before and after the move therefore stays visible throughout, which
 * keeps the arrival segment on screen while the camera pulls back.
 */
internal fun tripVideoOverviewScale(eased: Double, finalScale: Double): Double {
    val progress = eased.coerceIn(0.0, 1.0)
    return 1.0 / (1.0 + progress * (1.0 / finalScale - 1.0))
}

/**
 * The integer tile zoom whose viewport can fit a route [spanXPx] by [spanYPx]
 * across, measured in pixels at [maxZoom]. Flooring keeps the whole route
 * inside the frame instead of clipping its corners.
 */
internal fun tripVideoOverviewZoom(
    maxZoom: Int,
    spanXPx: Double,
    spanYPx: Double,
    halfWidthPx: Double,
    halfHeightPx: Double,
): Int {
    val spanX = spanXPx.coerceAtLeast(1.0)
    val spanY = spanYPx.coerceAtLeast(1.0)
    val fit = minOf(
        halfWidthPx * 2.0 / spanX,
        halfHeightPx * 2.0 / spanY,
        1.0,
    ).coerceAtLeast(1e-9)
    val zoom = maxZoom + kotlin.math.log2(fit)
    return kotlin.math.floor(zoom).toInt().coerceIn(0, maxZoom)
}
