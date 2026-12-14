package com.amapilot.auto

import org.junit.Assert.assertEquals
import org.junit.Test

class CarBearingTest {
    @Test
    fun medianRejectsAnOutlierAcrossNorth() {
        assertEquals(359f, medianBearing(listOf(358f, 359f, 1f, 92f, 357f), 359f), 0.01f)
        assertEquals(2f, shortestBearingDelta(359f, 1f), 0.01f)
        assertEquals(-2f, shortestBearingDelta(1f, 359f), 0.01f)
    }
}
