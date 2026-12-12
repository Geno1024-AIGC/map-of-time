package com.geno1024.ai.mapoftime.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedFormatTest {

    @Test
    fun fastSpeedsRoundToWholeKilometres() {
        assertEquals("36 km/h", formatSpeedKmh(10.0))
        assertEquals("194 km/h", formatSpeedKmh(54.0))
    }
}
