package com.geno1024.ai.mapoftime.ui

import com.geno1024.ai.mapoftime.core.Bounds
import com.geno1024.ai.mapoftime.core.LatLon
import com.geno1024.ai.mapoftime.core.Segmenter
import com.geno1024.ai.mapoftime.core.TrackPoint

/** One frame of the trip replay: where the traveller is, and the trail so far. */
internal data class PlaybackFrame(
    val at: LatLon,
    val t: Long,
    /** The recorded track up to the current position, ready for the map highlight. */
    val path: List<LatLon>,
    /** Smoothed speed at the marker, in metres per second. */
    val speedMps: Double,
)

/**
 * Speed at each fix, in metres per second. Reuses the segmenter's median
 * smoothing so the replay and the exported video show the same number the trip
 * analysis was based on, and so one noisy fix cannot spike the readout.
 */
internal fun tripSpeedsMps(points: List<TrackPoint>): DoubleArray = Segmenter.speedsOf(points)

/**
 * Where the recording was at [atMs], with the speed there. Times between fixes
 * are interpolated linearly so the marker moves continuously instead of hopping
 * from dot to dot. Before the first fix it sits at the start; after the last it
 * sits at the end.
 *
 * [speeds] can be passed in when the caller already computed [tripSpeedsMps];
 * recomputing it per replay tick would walk the whole trip every frame.
 */
internal fun playbackFrame(
    points: List<TrackPoint>,
    atMs: Long,
    speeds: DoubleArray = tripSpeedsMps(points),
): PlaybackFrame? {
    if (points.isEmpty()) return null
    fun speedAt(index: Int): Double = speeds.getOrElse(index) { 0.0 }
    if (points.size == 1 || atMs <= points.first().t) {
        val first = points.first()
        return PlaybackFrame(first.at, first.t, listOf(first.at), speedAt(0))
    }
    if (atMs >= points.last().t) {
        val last = points.last()
        return PlaybackFrame(last.at, last.t, points.map { it.at }, speedAt(points.lastIndex))
    }
    // points are in time order; walk forward to the segment that contains atMs.
    var i = 0
    while (i < points.lastIndex && points[i + 1].t < atMs) i++
    val a = points[i]
    val b = points[i + 1]
    val span = (b.t - a.t).coerceAtLeast(1L)
    val f = ((atMs - a.t).toDouble() / span.toDouble()).coerceIn(0.0, 1.0)
    val at = LatLon(
        a.at.lat + (b.at.lat - a.at.lat) * f,
        a.at.lon + (b.at.lon - a.at.lon) * f,
    )
    val path = ArrayList<LatLon>(i + 2)
    for (k in 0..i) path.add(points[k].at)
    path.add(at)
    val speed = speedAt(i) + (speedAt(i + 1) - speedAt(i)) * f
    return PlaybackFrame(at = at, t = atMs, path = path, speedMps = speed)
}

/** A tight window around the playback marker, same size as the trim focus. */
internal fun playbackFocusWindow(at: LatLon): Bounds {
    val d = TRIM_FOCUS_HALF_DEGREES
    return Bounds(at.lat - d, at.lon - d, at.lat + d, at.lon + d)
}

/** Speeds the replay can run at; 1x is real time. */
internal val PLAYBACK_SPEEDS = listOf(1f, 2f, 5f, 10f, 30f, 60f, 120f)

/**
 * A stable ceiling for a speed dial: the trip's fastest smoothed speed rounded
 * up through familiar steps, so the needle uses most of the dial without the
 * scale jumping from frame to frame.
 */
internal fun speedGaugeMaxKmh(maxMetersPerSecond: Double): Double {
    val kmh = maxMetersPerSecond.coerceAtLeast(0.0) * 3.6
    val steps = doubleArrayOf(10.0, 20.0, 30.0, 50.0, 80.0, 120.0, 160.0, 200.0, 300.0)
    return steps.firstOrNull { kmh <= it } ?: (kotlin.math.ceil(kmh / 100.0) * 100.0)
}

/** Real milliseconds advanced per tick at [speed] over [tickMs] of wall time. */
internal fun playbackAdvance(tickMs: Long, speed: Float): Long =
    (tickMs * speed).toLong().coerceAtLeast(1L)
