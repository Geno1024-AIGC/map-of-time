package com.geno1024.ai.mapoftime.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class TripSurgeryTest {
    @Test
    fun theCutFixBelongsToBothHalves() {
        val plan = splitTripPlan(cutIndex = 4, pointCount = 10)!!

        assertEquals(4, plan.cutIndex)
        assertEquals(5, plan.firstCount)
        assertEquals(6, plan.secondCount)
        // The shared fix is counted twice, once per trip.
        assertEquals(11, plan.firstCount + plan.secondCount)
    }

    @Test
    fun bothHalvesNeedAtLeastTwoFixes() {
        // The first and last fix cannot be the cut: one half would have a
        // single fix and the analyzer would refuse to build legs for it.
        assertNull(splitTripPlan(cutIndex = 0, pointCount = 10))
        assertNull(splitTripPlan(cutIndex = -1, pointCount = 10))
        assertNull(splitTripPlan(cutIndex = 9, pointCount = 10))
        assertNull(splitTripPlan(cutIndex = 10, pointCount = 10))
        assertNull(splitTripPlan(cutIndex = 1, pointCount = 2))
    }

    @Test
    fun theNeighboursOfTheEndsAreValidCuts() {
        assertEquals(2, splitTripPlan(cutIndex = 1, pointCount = 10)!!.firstCount)
        assertEquals(9, splitTripPlan(cutIndex = 1, pointCount = 10)!!.secondCount)
        assertEquals(9, splitTripPlan(cutIndex = 8, pointCount = 10)!!.firstCount)
        assertEquals(2, splitTripPlan(cutIndex = 8, pointCount = 10)!!.secondCount)
    }

    @Test
    fun tooFewFixesCannotBeSplit() {
        // Two fixes could only be cut at one of the ends, which is not a cut.
        assertNull(splitTripPlan(cutIndex = 1, pointCount = 2))
        assertNull(splitTripPlan(cutIndex = 1, pointCount = 1))
        assertNull(splitTripPlan(cutIndex = 0, pointCount = 0))
        // Three fixes leave exactly two per half.
        val three = splitTripPlan(cutIndex = 1, pointCount = 3)!!
        assertEquals(2, three.firstCount)
        assertEquals(2, three.secondCount)
    }
}
