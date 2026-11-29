package com.geno1024.ai.mapoftime.ui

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
