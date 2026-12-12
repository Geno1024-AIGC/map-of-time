package com.geno1024.ai.mapoftime.ui

import com.geno1024.ai.mapoftime.core.LatLon
import com.geno1024.ai.mapoftime.core.TrackPoint
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackTest {

    @Test
    fun emptyOrMissingGivesNoFrame() {
        assertNull(playbackFrame(emptyList(), atMs = 0L))
    }

    @Test
    fun beforeStartClampsToTheFirstFix() {
        val points = points()

        val frame = playbackFrame(points, atMs = -1L)!!

        assertEquals(points.first().at, frame.at)
        assertEquals(points.first().t, frame.t)
        assertEquals(listOf(points.first().at), frame.path)
    }

    @Test
    fun afterEndClampsToTheLastFix() {
        val points = points()

        val frame = playbackFrame(points, atMs = 9_999L)!!

        assertEquals(points.last().at, frame.at)
        assertEquals(points.last().t, frame.t)
        assertEquals(points.map { it.at }, frame.path)
    }

    @Test
    fun betweenFixesInterpolatesPositionAndPath() {
        val points = points()

        val frame = playbackFrame(points, atMs = 1_500L)!!

        assertEquals(30.0015, frame.at.lat, 1e-9)
        assertEquals(120.0015, frame.at.lon, 1e-9)
        assertEquals(1_500L, frame.t)
        // Path runs through the passed fixes and ends at the interpolated point.
        assertEquals(listOf(points[0].at, points[1].at, frame.at), frame.path)
    }

    @Test
    fun exactlyOnAFixLandsOnThatFix() {
        val points = points()

        val frame = playbackFrame(points, atMs = 2_000L)!!

        assertEquals(points[2].at, frame.at)
        assertEquals(listOf(points[0].at, points[1].at, points[2].at), frame.path)
    }

    @Test
    fun frameCarriesTheInterpolatedSpeed() {
        val points = points()
        val speeds = doubleArrayOf(10.0, 10.0, 20.0, 30.0)

        assertEquals(15.0, playbackFrame(points, atMs = 1_500L, speeds = speeds)!!.speedMps, 1e-9)
        assertEquals(10.0, playbackFrame(points, atMs = -1L, speeds = speeds)!!.speedMps, 1e-9)
        assertEquals(30.0, playbackFrame(points, atMs = 9_999L, speeds = speeds)!!.speedMps, 1e-9)
    }

    @Test
    fun advanceScalesWithSpeedButNeverStalls() {        assertEquals(1000L, playbackAdvance(1000L, 1f))
        assertEquals(5000L, playbackAdvance(1000L, 5f))
        assertTrue(playbackAdvance(0L, 1f) >= 1L)
    }

    @Test
    fun focusWindowCentresOnTheMarker() {
        val at = LatLon(30.5, 120.2)

        val window = playbackFocusWindow(at)

        assertEquals(at.lat, window.center.lat, 1e-9)
        assertEquals(at.lon, window.center.lon, 1e-9)
    }

    @Test
    fun gaugeRoundsUpToTheNextFamiliarStep() {
        // 0 m/s still gets a 10 km/h dial; 36 km/h fits the 50 step, not 30.
        assertEquals(10.0, speedGaugeMaxKmh(0.0), 1e-9)
        assertEquals(30.0, speedGaugeMaxKmh(29.9 / 3.6), 1e-9)
        assertEquals(50.0, speedGaugeMaxKmh(10.0), 1e-9)
        assertEquals(120.0, speedGaugeMaxKmh(33.0), 1e-9)
    }

    @Test
    fun gaugeBeyondTheLastStepUsesHundreds() {
        // 299 km/h still fits 300; anything faster rounds up by 100.
        assertEquals(300.0, speedGaugeMaxKmh(299.0 / 3.6), 1e-9)
        assertEquals(400.0, speedGaugeMaxKmh(301.0 / 3.6), 1e-9)
    }

    private fun points(): List<TrackPoint> = listOf(
        TrackPoint(0L, LatLon(30.0, 120.0)),
        TrackPoint(1_000L, LatLon(30.001, 120.001)),
        TrackPoint(2_000L, LatLon(30.002, 120.002)),
        TrackPoint(3_000L, LatLon(30.003, 120.003)),
    )
}
