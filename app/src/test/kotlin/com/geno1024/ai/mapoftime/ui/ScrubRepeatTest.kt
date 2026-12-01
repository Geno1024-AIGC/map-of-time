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
}
