package com.geno1024.ai.mapoftime.ui

import com.geno1024.ai.mapoftime.core.Bounds
import com.geno1024.ai.mapoftime.core.LatLon
import com.geno1024.ai.mapoftime.core.TrackPoint

/** One frame of the trip replay: where the traveller is, and the trail so far. */
internal data class PlaybackFrame(
    val at: LatLon,
    val t: Long,
    /** The recorded track up to the current position, ready for the map highlight. */
    val path: List<LatLon>,
)

/**
 * Where the recording was at [atMs]. Times between fixes are interpolated
 * linearly so the marker moves continuously instead of hopping from dot to dot.
 * Before the first fix it sits at the start; after the last it sits at the end.
 */
internal fun playbackFrame(points: List<TrackPoint>, atMs: Long): PlaybackFrame? {
    if (points.isEmpty()) return null
    if (points.size == 1 || atMs <= points.first().t) {
        val first = points.first()
        return PlaybackFrame(first.at, first.t, listOf(first.at))
    }
    if (atMs >= points.last().t) {
        val last = points.last()
        return PlaybackFrame(last.at, last.t, points.map { it.at })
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
    return PlaybackFrame(at = at, t = atMs, path = path)
}

/** A tight window around the playback marker, same size as the trim focus. */
internal fun playbackFocusWindow(at: LatLon): Bounds {
    val d = TRIM_FOCUS_HALF_DEGREES
    return Bounds(at.lat - d, at.lon - d, at.lat + d, at.lon + d)
}

/** Speeds the replay can run at; 1x is real time. */
internal val PLAYBACK_SPEEDS = listOf(1f, 2f, 5f, 10f, 30f, 60f, 120f)

/** Real milliseconds advanced per tick at [speed] over [tickMs] of wall time. */
internal fun playbackAdvance(tickMs: Long, speed: Float): Long =
    (tickMs * speed).toLong().coerceAtLeast(1L)
