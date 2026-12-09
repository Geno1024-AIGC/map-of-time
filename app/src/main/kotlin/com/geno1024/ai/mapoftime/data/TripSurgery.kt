package com.geno1024.ai.mapoftime.data

/**
 * Where one recorded trip is cut into two.
 *
 * The fix at [cutIndex] is kept in both halves: the first ends there and the
 * second starts there. That keeps the timeline continuous and means neither
 * trip loses the moment of the cut. Both halves therefore need at least two
 * fixes, which puts the cut strictly between the first and last fix.
 */
internal data class SplitTripPlan(
    val cutIndex: Int,
    /** Fixes in the first trip, including the cut fix. */
    val firstCount: Int,
    /** Fixes in the second trip, including the cut fix. */
    val secondCount: Int,
)

internal fun splitTripPlan(cutIndex: Int, pointCount: Int): SplitTripPlan? {
    if (cutIndex < 1 || cutIndex > pointCount - 2) return null
    return SplitTripPlan(
        cutIndex = cutIndex,
        firstCount = cutIndex + 1,
        secondCount = pointCount - cutIndex,
    )
}
