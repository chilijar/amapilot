package com.amapilot.navigation

import org.junit.Assert.assertEquals
import org.junit.Test

/** Regressions for speed-driven SDK zoom jumps and junction framing. */
class ManeuverZoomTest {
    @Test fun slowingAndStartingKeepCityScale() {
        val zoom = ManeuverZoom()
        for ((index, speed) in listOf(60f, 20f, 12f, 45f, 25f).withIndex()) {
            for (second in 0..20) {
                assertEquals(16, zoom.update(speed, (index * 21L + second) * 1000))
            }
        }
    }

    @Test fun speedNoiseDoesNotChangeCruisingZoom() {
        val zoom = ManeuverZoom()
        assertEquals(15, zoom.update(70f, 1000))
        for (i in 1..20) {
            assertEquals(15, zoom.update(if (i % 2 == 0) 79f else 82f, 1000L + i * 1000))
        }
    }

    @Test fun stopAndMissingSpeedHoldPreviousScale() {
        val zoom = ManeuverZoom()
        assertEquals(14, zoom.update(90f, 1000))
        for (i in 2..20) assertEquals(14, zoom.update(0f, i * 1000L, stopped = true))
        assertEquals(14, zoom.update(Float.NaN, 21000))
        assertEquals(16, ManeuverZoom().update(0f, 1000, stopped = true))
    }

    @Test fun speedBandsStillRequireConfirmation() {
        val zoom = ManeuverZoom()
        assertEquals(16, zoom.update(45f, 1000))
        assertEquals(16, zoom.update(90f, 2000))
        assertEquals(16, zoom.update(90f, 6000))
        assertEquals(15, zoom.update(90f, 7000))
        assertEquals(15, zoom.update(90f, 11000))
        assertEquals(14, zoom.update(90f, 12000))
    }

    @Test fun crossBandDecelerationNeverJumpsSeveralLevels() {
        val zoom = ManeuverZoom()
        assertEquals(13, zoom.update(110f, 1000))
        assertEquals(13, zoom.update(25f, 2000))
        assertEquals(14, zoom.update(25f, 10000))
        assertEquals(14, zoom.update(25f, 14000))
        assertEquals(15, zoom.update(25f, 15000))
        assertEquals(16, zoom.update(25f, 20000))
        assertEquals(16, zoom.update(25f, 40000))
    }
}
