package com.geno1024.ai.mapoftime.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ScrubRepeatTest {

    @Test
    fun eachRepeatGetsQuicker() {
        assertEquals(90L, nextScrubInterval(120L))
        assertEquals(67L, nextScrubInterval(90L))
    }

    @Test
    fun theRepeatStopsAcceleratingAtTheFloor() {
        assertEquals(25L, nextScrubInterval(25L))
        assertEquals(25L, nextScrubInterval(30L))
        assertEquals(25L, nextScrubInterval(1L))
    }

    @Test
    fun onlyTheClickThatEndsAHoldIsSwallowed() {
        // A full tap before any hold still steps.
        assertEquals(false, isHeldRelease(lastRepeatAt = 0L, now = 10_000L))
        // The release right after a held step is the end of that hold.
        assertEquals(true, isHeldRelease(lastRepeatAt = 10_000L, now = 10_080L))
        // Once the grace passes, the arrow is a normal tap button again — this
        // is the regression: a stale flag used to swallow every later tap.
        assertEquals(false, isHeldRelease(lastRepeatAt = 10_000L, now = 10_161L))
        assertEquals(false, isHeldRelease(lastRepeatAt = 10_000L, now = 60_000L))
    }
}
