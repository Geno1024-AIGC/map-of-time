package com.geno1024.ai.mapoftime.ui.video

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The last video-export choices, shared by every trip. These are preferences
 * rather than per-trip data: once a user likes a 30 s clip with a 3 s arrival
 * hold and a route overview, the next export should start from that.
 */
internal data class TripVideoConfig(
    val lengthMode: TripVideoLengthMode = TripVideoLengthMode.DURATION,
    val durationMs: Long = TRIP_VIDEO_DEFAULT_DURATION_MS,
    val speed: Int = TRIP_VIDEO_DEFAULT_SPEED,
    val startHoldMs: Long = TRIP_VIDEO_DEFAULT_HOLD_MS,
    val endHoldMs: Long = TRIP_VIDEO_DEFAULT_HOLD_MS,
    val overviewOutro: Boolean = true,
    /** When off, speed/duration are not clamped to the 3–120 s window. */
    val limitDuration: Boolean = false,
    /** Draw the moving part's playback multiplier on the clip. */
    val showSpeedMultiplier: Boolean = false,
) {
    /** The middle section length for a trip that lasts [tripMs]. */
    fun movingMs(tripMs: Long): Long = when (lengthMode) {
        TripVideoLengthMode.DURATION -> clampTripVideoDuration(durationMs, limitDuration)
        TripVideoLengthMode.SPEED -> tripVideoDurationForSpeed(tripMs, speed, limitDuration)
    }

    fun plan(tripMs: Long): TripVideoPlan = TripVideoPlan.of(
        movingMs = movingMs(tripMs),
        startHoldMs = startHoldMs,
        endHoldMs = endHoldMs,
        overview = overviewOutro,
        limitDuration = limitDuration,
        showMultiplier = showSpeedMultiplier,
    )

    /** True when the chosen value was held back by the allowed window. */
    fun durationClamped(tripMs: Long): Boolean {
        if (!limitDuration) return false
        return when (lengthMode) {
            TripVideoLengthMode.DURATION ->
                durationMs !in TRIP_VIDEO_MIN_DURATION_MS..TRIP_VIDEO_MAX_DURATION_MS
            TripVideoLengthMode.SPEED ->
                tripMs / speed.coerceAtLeast(1) !in
                    TRIP_VIDEO_MIN_DURATION_MS..TRIP_VIDEO_MAX_DURATION_MS
        }
    }
}

internal class TripVideoSettings(context: Context) {
    private val prefs = context.getSharedPreferences("map-of-time-video", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(read())
    val state: StateFlow<TripVideoConfig> = _state.asStateFlow()

    fun update(transform: (TripVideoConfig) -> TripVideoConfig) {
        val next = transform(_state.value)
        prefs.edit {
            putString(KEY_MODE, next.lengthMode.name)
            putLong(KEY_DURATION, clampTripVideoDuration(next.durationMs, next.limitDuration))
            putInt(KEY_SPEED, next.speed)
            putLong(KEY_START_HOLD, clampTripVideoHold(next.startHoldMs))
            putLong(KEY_END_HOLD, clampTripVideoHold(next.endHoldMs))
            putBoolean(KEY_OVERVIEW, next.overviewOutro)
            putBoolean(KEY_LIMIT, next.limitDuration)
            putBoolean(KEY_SHOW_MULTIPLIER, next.showSpeedMultiplier)
        }
        _state.value = read()
    }

    private fun read(): TripVideoConfig {
        val mode = prefs.getString(KEY_MODE, null)?.let { stored ->
            TripVideoLengthMode.entries.firstOrNull { it.name == stored }
        } ?: TripVideoLengthMode.DURATION
        val speed = prefs.getInt(KEY_SPEED, TRIP_VIDEO_DEFAULT_SPEED)
            .takeIf { it in TRIP_VIDEO_SPEED_PRESETS }
            ?: TRIP_VIDEO_DEFAULT_SPEED
        val limit = prefs.getBoolean(KEY_LIMIT, false)
        return TripVideoConfig(
            lengthMode = mode,
            durationMs = clampTripVideoDuration(
                prefs.getLong(KEY_DURATION, TRIP_VIDEO_DEFAULT_DURATION_MS),
                limit,
            ),
            speed = speed,
            startHoldMs = clampTripVideoHold(
                prefs.getLong(KEY_START_HOLD, TRIP_VIDEO_DEFAULT_HOLD_MS),
            ),
            endHoldMs = clampTripVideoHold(
                prefs.getLong(KEY_END_HOLD, TRIP_VIDEO_DEFAULT_HOLD_MS),
            ),
            overviewOutro = prefs.getBoolean(KEY_OVERVIEW, true),
            limitDuration = limit,
            showSpeedMultiplier = prefs.getBoolean(KEY_SHOW_MULTIPLIER, false),
        )
    }

    private companion object {
        const val KEY_MODE = "mode"
        const val KEY_DURATION = "duration_ms"
        const val KEY_SPEED = "speed"
        const val KEY_START_HOLD = "start_hold_ms"
        const val KEY_END_HOLD = "end_hold_ms"
        const val KEY_OVERVIEW = "overview_outro"
        const val KEY_LIMIT = "limit_duration"
        const val KEY_SHOW_MULTIPLIER = "show_speed_multiplier"
    }
}
