package com.geno1024.ai.mapoftime.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class SpeedFormatTest {

    @Test
    fun fastSpeedsRoundToWholeKilometres() {
        assertEquals("36 km/h", formatSpeedKmh(10.0))
        assertEquals("194 km/h", formatSpeedKmh(54.0))
    }

    @Test
    fun slowSpeedsKeepOneDecimal() {
        assertEquals("4.8", formatSpeedValueKmh(1.333))
        assertEquals("4.8 km/h", formatSpeedKmh(1.333))
        assertEquals("9.9 km/h", formatSpeedKmh(2.75))
    }

    @Test
    fun negativeSpeedReadsAsZero() {
        assertEquals("0.0 km/h", formatSpeedKmh(-5.0))
    }
}
