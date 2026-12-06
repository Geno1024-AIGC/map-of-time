package com.geno1024.ai.mapoftime.ui

import com.geno1024.ai.mapoftime.core.LatLon
import com.geno1024.ai.mapoftime.core.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TrimPlanTest {
    @Test
    fun tailKeepsEverythingThroughTheCut() {
        val plan = trimPlan(TrimSide.TAIL, cut = 3, pointCount = 10)!!

        assertEquals(4, plan.keepCount)
        assertEquals(6, plan.dropCount)
        assertEquals(3, plan.boundaryIndex)
        assertEquals(4, plan.repositoryCount)
    }

    @Test
    fun headKeepsEverythingFromTheCutOnwards() {
        val plan = trimPlan(TrimSide.HEAD, cut = 3, pointCount = 10)!!

        assertEquals(7, plan.keepCount)
        assertEquals(3, plan.dropCount)
        assertEquals(3, plan.boundaryIndex)
        assertEquals(3, plan.repositoryCount)
    }

    @Test
    fun bothSidesNeedSomethingToRemoveAndTwoFixesToKeep() {
        assertNull(trimPlan(TrimSide.TAIL, cut = 0, pointCount = 10))
        assertNull(trimPlan(TrimSide.HEAD, cut = 0, pointCount = 10))
        assertNull(trimPlan(TrimSide.TAIL, cut = 9, pointCount = 10))
        assertNull(trimPlan(TrimSide.HEAD, cut = 9, pointCount = 10))
        // Cutting the second-to-last fix leaves exactly two fixes: allowed.
        assertEquals(9, trimPlan(TrimSide.TAIL, cut = 8, pointCount = 10)!!.keepCount)
        assertEquals(2, trimPlan(TrimSide.HEAD, cut = 8, pointCount = 10)!!.keepCount)
    }

    @Test
    fun theTrimWindowStartsAtTheEndBeingTrimmed() {
        val points = points()

        val head = trimFocusWindow(points, cut = null, side = TrimSide.HEAD)!!
        assertEquals(points.first().at.lat, head.center.lat, 1e-9)
        assertEquals(points.first().at.lon, head.center.lon, 1e-9)

        val tail = trimFocusWindow(points, cut = null, side = TrimSide.TAIL)!!
        assertEquals(points.last().at.lat, tail.center.lat, 1e-9)
        assertEquals(points.last().at.lon, tail.center.lon, 1e-9)
    }

    @Test
    fun theTrimWindowFollowsTheCut() {
        val points = points()

        val window = trimFocusWindow(points, cut = 4, side = TrimSide.HEAD)!!
        assertEquals(points[4].at.lat, window.center.lat, 1e-9)
        assertEquals(points[4].at.lon, window.center.lon, 1e-9)
        // A tight window means maximum zoom, not the whole trip.
        assertEquals(2 * TRIM_FOCUS_HALF_DEGREES, window.maxLat - window.minLat, 1e-12)
    }

    @Test
    fun noPointsMeansNoWindow() {
        assertNull(trimFocusWindow(emptyList(), cut = null, side = TrimSide.HEAD))
        // An out-of-range cut is not a focus target either.
        assertNull(trimFocusWindow(points(), cut = 99, side = TrimSide.TAIL))
    }

    private fun points(): List<TrackPoint> =
        (0..9).map { i -> TrackPoint(i * 1_000L, LatLon(30.0 + i * 0.001, 120.0 + i * 0.001)) }
}
