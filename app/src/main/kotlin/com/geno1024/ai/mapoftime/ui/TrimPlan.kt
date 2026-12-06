package com.geno1024.ai.mapoftime.ui

import com.geno1024.ai.mapoftime.core.Bounds
import com.geno1024.ai.mapoftime.core.TrackPoint

/** Which end of a recording the trim picker is about to discard. */
internal enum class TrimSide { TAIL, HEAD }

internal data class TrimPlan(
    /** Fixes that survive, and fixes that go. */
    val keepCount: Int,
    val dropCount: Int,
    /** Index of the fix whose time becomes the new start/end of the trip. */
    val boundaryIndex: Int,
    /** The count handed to the repository: keep for tail, drop for head. */
    val repositoryCount: Int,
)

/**
 * Both directions need at least one fix removed and two fixes left, otherwise
 * there is nothing (or nothing analysable) after the cut.
 */
internal fun trimPlan(side: TrimSide, cut: Int, pointCount: Int): TrimPlan? {
    if (cut < 1 || cut >= pointCount - 1) return null
    return when (side) {
        TrimSide.TAIL -> TrimPlan(cut + 1, pointCount - cut - 1, cut, cut + 1)
        TrimSide.HEAD -> TrimPlan(pointCount - cut, cut, cut, cut)
    }
}

/**
 * Half-size of the map window used while trimming, in degrees: roughly 40 m
 * north/south, tight enough to pick individual fixes apart at maximum zoom.
 */
internal const val TRIM_FOCUS_HALF_DEGREES = 0.00035

/**
 * The map window for the trim picker. Before a cut is chosen it sits on the end
 * being trimmed — the first fix for a head trim, the last for a tail trim — and
 * once one is chosen it follows the cut, so dragging the scrubber pans the
 * maximised window along the stretch being removed.
 */
internal fun trimFocusWindow(points: List<TrackPoint>, cut: Int?, side: TrimSide): Bounds? {
    val anchor = if (cut != null) {
        points.getOrNull(cut)?.at
    } else {
        when (side) {
            TrimSide.HEAD -> points.firstOrNull()?.at
            TrimSide.TAIL -> points.lastOrNull()?.at
        }
    } ?: return null
    val d = TRIM_FOCUS_HALF_DEGREES
    return Bounds(anchor.lat - d, anchor.lon - d, anchor.lat + d, anchor.lon + d)
}
