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
        var previous = Long.MIN_VALUE
        for (frame in 0 until tripVideoFrameCount()) {
            val at = tripVideoAtMs(1_000L, 9_000L, frame, tripVideoFrameCount())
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
}
