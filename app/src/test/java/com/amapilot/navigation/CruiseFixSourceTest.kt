package com.amapilot.navigation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CruiseFixSourceTest {
    @Test
    fun sporadicEngineFixesCannotTakeOverFromSystem() {
        val source = CruiseFixSource()
        assertTrue(source.acceptEngine(0))
        assertFalse(source.acceptSystem(2_999))
        assertTrue(source.acceptSystem(3_000))
        assertFalse(source.acceptEngine(3_000))
        assertFalse(source.acceptEngine(5_500))
        assertFalse(source.acceptEngine(8_000))
        assertTrue(source.acceptSystem(8_100))
    }

    @Test
    fun sustainedEngineRecoveryTakesOverOnce() {
        val source = CruiseFixSource()
        assertTrue(source.acceptSystem(0))
        for (now in 1_000L..4_000L step 1_000) {
            assertFalse(source.acceptEngine(now))
            assertTrue(source.acceptSystem(now + 10))
        }
        assertTrue(source.acceptEngine(5_000))
        assertFalse(source.acceptSystem(5_010))
    }

    @Test
    fun preciseGpsReplacesWrongRoadAndEngineMustRecoverContinuously() {
        val source = CruiseFixSource()
        assertTrue(source.acceptEngine(1_000))
        assertTrue(source.acceptSystem(1_500, replacesEngine = true))
        assertFalse(source.acceptEngine(2_000))
        assertFalse(source.acceptEngine(3_000))
        assertFalse(source.acceptEngine(4_000, agreesWithGps = false))
        for (now in 5_000L..8_000L step 1_000) {
            assertFalse(source.acceptEngine(now))
            assertTrue(source.acceptSystem(now + 10))
        }
        assertTrue(source.acceptEngine(9_000))
    }
}
