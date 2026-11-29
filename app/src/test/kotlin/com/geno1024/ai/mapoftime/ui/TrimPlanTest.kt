package com.geno1024.ai.mapoftime.ui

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
}
