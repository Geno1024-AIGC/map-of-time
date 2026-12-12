package com.geno1024.ai.mapoftime.ui.video

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TripVideoTimelineTest {

    @Test
    fun firstFrameIsTheFirstFix() {
        assertEquals(1_000L, tripVideoAtMs(startMs = 1_000L, endMs = 9_000L, frame = 0, frameCount = 360))
    }

    @Test
    fun lastFrameIsTheLastFix() {
        assertEquals(
            9_000L,
            tripVideoAtMs(startMs = 1_000L, endMs = 9_000L, frame = 359, frameCount = 360),
        )
    }

    @Test
    fun framesAreMonotonic() {
        val frames = tripVideoFrameCount(60_000L)
        var previous = Long.MIN_VALUE
        for (frame in 0 until frames) {
            val at = tripVideoAtMs(1_000L, 9_000L, frame, frames)
            assertTrue("frame $frame went backwards", at >= previous)
            previous = at
        }
    }

    @Test
    fun outOfRangeFramesClamp() {
        assertEquals(1_000L, tripVideoAtMs(1_000L, 9_000L, frame = -5, frameCount = 360))
        assertEquals(9_000L, tripVideoAtMs(1_000L, 9_000L, frame = 999, frameCount = 360))
    }

    @Test
    fun zeroLengthTripStaysAtOneMoment() {
        assertEquals(5_000L, tripVideoAtMs(5_000L, 5_000L, frame = 42, frameCount = 360))
    }

    @Test
    fun frameCountFollowsTheChosenLength() {
        // The chosen length is the moving part; each end adds a held 2 s.
        assertEquals(300, tripVideoFrameCount(6_000L))
        assertEquals(480, tripVideoFrameCount(12_000L))
        assertEquals(3_720, tripVideoFrameCount(120_000L))
    }

    @Test
    fun totalDurationIncludesBothHolds() {
        assertEquals(10_000L, tripVideoTotalDurationMs(6_000L))
        assertEquals(16_000L, tripVideoTotalDurationMs(12_000L))
        assertEquals(124_000L, tripVideoTotalDurationMs(120_000L))
        // Even the shortest clip keeps room for the holds.
        assertEquals(7_000L, tripVideoTotalDurationMs(500L))
    }

    @Test
    fun clipHoldsTheStartAndTheArrival() {
        val frames = tripVideoFrameCount(12_000L)
        val hold = (TRIP_VIDEO_HOLD_MS * TRIP_VIDEO_FPS / 1000L).toInt()

        // The first and last frames are motionless runs, not single stills.
        assertEquals(1_000L, tripVideoAtMs(1_000L, 9_000L, frame = 0, frameCount = frames))
        assertEquals(1_000L, tripVideoAtMs(1_000L, 9_000L, frame = hold - 1, frameCount = frames))
        assertEquals(9_000L, tripVideoAtMs(1_000L, 9_000L, frame = frames - hold, frameCount = frames))
        assertEquals(9_000L, tripVideoAtMs(1_000L, 9_000L, frame = frames - 1, frameCount = frames))

        // Between the holds the clock still advances.
        val middle = tripVideoAtMs(1_000L, 9_000L, frame = frames / 2, frameCount = frames)
        assertTrue(middle > 1_000L && middle < 9_000L)
    }

    @Test
    fun fixedLengthsAreClampedToTheWindow() {
        assertEquals(TRIP_VIDEO_MIN_DURATION_MS, clampTripVideoDuration(500L))
        assertEquals(TRIP_VIDEO_MAX_DURATION_MS, clampTripVideoDuration(600_000L))
        assertEquals(12_000L, clampTripVideoDuration(12_000L))
        assertEquals(TRIP_VIDEO_MIN_DURATION_MS, clampTripVideoDuration(0L))
    }

    @Test
    fun speedDividesTheTripLength() {
        assertEquals(60_000L, tripVideoDurationForSpeed(600_000L, 10))
        assertEquals(20_000L, tripVideoDurationForSpeed(600_000L, 30))
        assertEquals(12_000L, tripVideoDurationForSpeed(3_600_000L, 300))
    }

    @Test
    fun speedNeverEscapesTheWindow() {
        // A very long trip at a slow speed would be minutes long.
        assertEquals(TRIP_VIDEO_MAX_DURATION_MS, tripVideoDurationForSpeed(36_000_000L, 10))
        // A very short trip at a fast speed would be a blink.
        assertEquals(TRIP_VIDEO_MIN_DURATION_MS, tripVideoDurationForSpeed(1_000L, 300))
        // Zero-length and zero-speed inputs stay valid.
        assertEquals(TRIP_VIDEO_MIN_DURATION_MS, tripVideoDurationForSpeed(0L, 30))
        assertEquals(TRIP_VIDEO_MAX_DURATION_MS, tripVideoDurationForSpeed(36_000_000L, 0))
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
