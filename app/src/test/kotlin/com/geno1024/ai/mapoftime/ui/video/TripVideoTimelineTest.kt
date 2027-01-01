package com.geno1024.ai.mapoftime.ui.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TripVideoTimelineTest {

    @Test
    fun firstFrameIsTheFirstFix() {
        val plan = TripVideoPlan.of(12_000L, startHoldMs = 0L, endHoldMs = 0L, overview = false, limitDuration = true)
        assertEquals(1_000L, plan.atMs(startMs = 1_000L, endMs = 9_000L, frame = 0))
    }

    @Test
    fun lastFrameIsTheLastFix() {
        val plan = TripVideoPlan.of(12_000L, startHoldMs = 0L, endHoldMs = 0L, overview = false, limitDuration = true)
        assertEquals(9_000L, plan.atMs(startMs = 1_000L, endMs = 9_000L, frame = plan.frameCount - 1))
    }

    @Test
    fun framesAreMonotonic() {
        val plan = TripVideoPlan.of(60_000L, startHoldMs = 2_000L, endHoldMs = 2_000L, overview = false, limitDuration = true)
        var previous = Long.MIN_VALUE
        for (frame in 0 until plan.frameCount) {
            val at = plan.atMs(1_000L, 9_000L, frame)
            assertTrue("frame $frame went backwards", at >= previous)
            previous = at
        }
    }

    @Test
    fun outOfRangeFramesClamp() {
        val plan = TripVideoPlan.of(12_000L, startHoldMs = 0L, endHoldMs = 0L, overview = false, limitDuration = true)
        assertEquals(1_000L, plan.atMs(1_000L, 9_000L, frame = -5))
        assertEquals(9_000L, plan.atMs(1_000L, 9_000L, frame = 999_999))
    }

    @Test
    fun zeroLengthTripStaysAtOneMoment() {
        val plan = TripVideoPlan.of(12_000L, startHoldMs = 2_000L, endHoldMs = 2_000L, overview = false, limitDuration = true)
        assertEquals(5_000L, plan.atMs(5_000L, 5_000L, frame = 42))
    }

    @Test
    fun frameCountFollowsTheChosenLength() {
        // The chosen length is the moving part; each end adds a held 2 s.
        assertEquals(300, TripVideoPlan.of(6_000L, 2_000L, 2_000L, overview = false, limitDuration = true).frameCount)
        assertEquals(480, TripVideoPlan.of(12_000L, 2_000L, 2_000L, overview = false, limitDuration = true).frameCount)
        assertEquals(3_720, TripVideoPlan.of(120_000L, 2_000L, 2_000L, overview = false, limitDuration = true).frameCount)
    }

    @Test
    fun totalDurationIncludesBothHolds() {
        assertEquals(10_000L, TripVideoPlan.of(6_000L, 2_000L, 2_000L, false, true).totalMs)
        assertEquals(16_000L, TripVideoPlan.of(12_000L, 2_000L, 2_000L, false, true).totalMs)
        assertEquals(124_000L, TripVideoPlan.of(120_000L, 2_000L, 2_000L, false, true).totalMs)
        // Even the shortest clip keeps room for the holds when limited.
        assertEquals(7_000L, TripVideoPlan.of(500L, 2_000L, 2_000L, false, true).totalMs)
    }

    @Test
    fun clipHoldsTheStartAndTheArrival() {
        val plan = TripVideoPlan.of(12_000L, startHoldMs = 2_000L, endHoldMs = 2_000L, overview = false, limitDuration = true)
        val frames = plan.frameCount
        val hold = (TRIP_VIDEO_DEFAULT_HOLD_MS * TRIP_VIDEO_FPS / 1000L).toInt()

        // The first and last frames are motionless runs, not single stills.
        assertEquals(1_000L, plan.atMs(1_000L, 9_000L, frame = 0))
        assertEquals(1_000L, plan.atMs(1_000L, 9_000L, frame = hold - 1))
        assertEquals(9_000L, plan.atMs(1_000L, 9_000L, frame = frames - hold))
        assertEquals(9_000L, plan.atMs(1_000L, 9_000L, frame = frames - 1))

        // Between the holds the clock still advances.
        val middle = plan.atMs(1_000L, 9_000L, frame = frames / 2)
        assertTrue(middle > 1_000L && middle < 9_000L)
    }

    @Test
    fun fixedLengthsAreClampedToTheWindowWhenLimited() {
        assertEquals(TRIP_VIDEO_MIN_DURATION_MS, clampTripVideoDuration(500L, limited = true))
        assertEquals(TRIP_VIDEO_MAX_DURATION_MS, clampTripVideoDuration(600_000L, limited = true))
        assertEquals(12_000L, clampTripVideoDuration(12_000L, limited = true))
        assertEquals(TRIP_VIDEO_MIN_DURATION_MS, clampTripVideoDuration(0L, limited = true))
    }

    @Test
    fun fixedLengthsCanExceedWindowWhenUnlimited() {
        assertEquals(600_000L, clampTripVideoDuration(600_000L, limited = false))
        assertEquals(TRIP_VIDEO_FREE_MIN_DURATION_MS, clampTripVideoDuration(0L, limited = false))
    }

    @Test
    fun speedDividesTheTripLength() {
        assertEquals(60_000L, tripVideoDurationForSpeed(600_000L, 10, limited = true))
        assertEquals(20_000L, tripVideoDurationForSpeed(600_000L, 30, limited = true))
        assertEquals(12_000L, tripVideoDurationForSpeed(3_600_000L, 300, limited = true))
    }

    @Test
    fun speedNeverEscapesTheWindowWhenLimited() {
        // A very long trip at a slow speed would be minutes long.
        assertEquals(TRIP_VIDEO_MAX_DURATION_MS, tripVideoDurationForSpeed(36_000_000L, 10, limited = true))
        // A very short trip at a fast speed would be a blink.
        assertEquals(TRIP_VIDEO_MIN_DURATION_MS, tripVideoDurationForSpeed(1_000L, 300, limited = true))
        // Zero-length and zero-speed inputs stay valid.
        assertEquals(TRIP_VIDEO_MIN_DURATION_MS, tripVideoDurationForSpeed(0L, 30, limited = true))
        assertEquals(TRIP_VIDEO_MAX_DURATION_MS, tripVideoDurationForSpeed(36_000_000L, 0, limited = true))
    }

    @Test
    fun speedIsNotClampedWhenUnlimited() {
        assertEquals(3_600_000L, tripVideoDurationForSpeed(36_000_000L, 10, limited = false))
    }

    @Test
    fun overviewAddsFramesAndKeepsTimeAtTheEnd() {
        val plan = TripVideoPlan.of(12_000L, 2_000L, 2_000L, overview = true, limitDuration = true)
        assertEquals(21_000L, plan.totalMs)
        assertNull(plan.overviewProgress(0))
        // The overview is a camera move, not a time move.
        val overviewStartFrame = ((2_000L + 12_000L + 2_000L) * TRIP_VIDEO_FPS / 1000L).toInt()
        assertEquals(9_000L, plan.atMs(1_000L, 9_000L, overviewStartFrame))
        assertEquals(9_000L, plan.atMs(1_000L, 9_000L, plan.frameCount - 1))
    }

    @Test
    fun overviewHoldsOnTheFullRouteBeforeEnding() {
        val plan = TripVideoPlan.of(12_000L, 2_000L, 2_000L, overview = true, limitDuration = true)
        val zoomDoneMs = 2_000L + 12_000L + 2_000L + TRIP_VIDEO_OVERVIEW_MS
        val zoomDoneFrame = (zoomDoneMs * TRIP_VIDEO_FPS / 1000L).toInt()
        // The zoom is complete at the start of the hold and stays there.
        assertEquals(1f, plan.overviewProgress(zoomDoneFrame) ?: -1f, 0.001f)
        assertEquals(1f, plan.overviewProgress(plan.frameCount - 1) ?: -1f, 0.001f)
        assertTrue(zoomDoneMs < plan.totalMs)
    }

    @Test
    fun playbackMultiplierMatchesTheMovingSection() {
        assertEquals(30.0, tripVideoPlaybackMultiplier(600_000L, 20_000L), 1e-9)
        assertEquals(6.0, tripVideoPlaybackMultiplier(60_000L, 10_000L), 1e-9)
        assertEquals(10.0 / 3.0, tripVideoPlaybackMultiplier(10_000L, 3_000L), 1e-9)
        assertEquals(1000.0, tripVideoPlaybackMultiplier(1_000L, 0L), 1e-9)
    }

    @Test
    fun multiplierLabelsStayCompact() {
        assertEquals("30", formatTripVideoMultiplier(30.0))
        assertEquals("30", formatTripVideoMultiplier(30.001))
        assertEquals("2.1", formatTripVideoMultiplier(2.14))
        assertEquals("12.5", formatTripVideoMultiplier(12.5))
        assertEquals("0", formatTripVideoMultiplier(0.0))
    }

    @Test
    fun planCarriesTheMultiplierBadgeChoice() {
        val plan = TripVideoPlan.of(
            12_000L,
            2_000L,
            2_000L,
            overview = true,
            limitDuration = true,
            showMultiplier = true,
        )
        assertTrue(plan.showMultiplier)
        assertTrue(!TripVideoPlan.of(12_000L, 2_000L, 2_000L, true, true).showMultiplier)
    }

    @Test
    fun overviewEaseRunsFromZeroToOne() {
        assertEquals(0.0, tripVideoOverviewEase(0f), 1e-9)
        assertEquals(0.5, tripVideoOverviewEase(0.5f), 1e-9)
        assertEquals(1.0, tripVideoOverviewEase(1f), 1e-9)
    }

    @Test
    fun overviewScaleBlendsTheWorldWindow() {
        val finalScale = 1.0 / 16.0
        assertEquals(1.0, tripVideoOverviewScale(0.0, finalScale), 1e-9)
        assertEquals(finalScale, tripVideoOverviewScale(1.0, finalScale), 1e-9)
        val mid = tripVideoOverviewScale(0.5, finalScale)
        assertTrue(mid > finalScale && mid < 1.0)
    }

    @Test
    fun overviewKeepsTheArrivalInsideEveryIntermediateFrame() {
        // Start viewport: half-width 200 around the arrival. Final viewport:
        // half-width 6400 around a point 3000 away. The arrival is in both.
        val startHalf = 200.0
        val finalHalf = 6_400.0
        val startCenter = 0.0
        val finalCenter = 3_000.0
        val finalScale = startHalf / finalHalf
        for (step in 0..100) {
            val eased = tripVideoOverviewEase(step / 100f)
            val scale = tripVideoOverviewScale(eased, finalScale)
            val center = startCenter + (finalCenter - startCenter) * eased
            val half = startHalf / scale
            assertTrue(
                "arrival left the frame at $step%",
                kotlin.math.abs(startCenter - center) <= half,
            )
        }
    }

    @Test
    fun overviewZoomFitsTheWholeRoute() {
        // A span that fills max zoom exactly still fits at max zoom.
        assertEquals(18, tripVideoOverviewZoom(18, 720.0 - 112.0, 380.0, 304.0, 380.0))
        // A span twice as wide needs one zoom level out.
        assertEquals(17, tripVideoOverviewZoom(18, (720.0 - 112.0) * 2.0, 380.0, 304.0, 380.0))
    }

    @Test
    fun progressCoversBothStages() {
        assertEquals(0f, TripVideoProgress(TripVideoPhase.TILES, 0f).overall, 0.0001f)
        assertEquals(1f, TripVideoProgress(TripVideoPhase.FRAMES, 1f).overall, 0.0001f)
        val tilesDone = TripVideoProgress(TripVideoPhase.TILES, 1f).overall
        val framesStart = TripVideoProgress(TripVideoPhase.FRAMES, 0f).overall
        assertEquals(tilesDone, framesStart, 0.0001f)
        assertTrue(tilesDone in 0f..1f)
    }
}
