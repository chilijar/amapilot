package com.amapilot.navigation

import com.amap.api.navi.enums.IconType
import org.junit.Assert.assertEquals
import org.junit.Test

class ManeuverZoomTest {
    @Test fun straightIntersectionsDoNotZoom() {
        val zoom = ManeuverZoom()
        for (step in 0..10) {
            assertEquals(16, zoom.update(45f, step, IconType.STRAIGHT, 20f, step * 1000L))
        }
    }

    @Test fun turnWindowLatchesAndConsecutiveTurnsRetainDetail() {
        val zoom = ManeuverZoom()
        assertEquals(16, zoom.update(45f, 0, IconType.RIGHT, 900f, 1000))
        assertEquals(17, zoom.update(45f, 0, IconType.RIGHT, 490f, 2000))
        assertEquals(17, zoom.update(45f, 0, IconType.RIGHT, 510f, 3000))
        assertEquals(17, zoom.update(45f, 1, IconType.LEFT, 200f, 4000))
        assertEquals(16, zoom.update(45f, 2, IconType.RIGHT, 1500f, 5000))
    }

    @Test fun noisySpeedDoesNotChangeCruisingZoom() {
        val zoom = ManeuverZoom()
        assertEquals(15, zoom.update(70f, 0, IconType.STRAIGHT, 10f, 1000))
        for (i in 1..20) {
            assertEquals(15, zoom.update(if (i % 2 == 0) 79f else 82f,
                0, IconType.STRAIGHT, 10f, 1000L + i * 1000))
        }
    }

    @Test fun lowSpeedUses18WithDwellAndExitHysteresis() {
        val zoom = ManeuverZoom()
        assertEquals(16, zoom.update(20f, 0, IconType.STRAIGHT, 900f, 1000))
        assertEquals(16, zoom.update(20f, 0, IconType.STRAIGHT, 900f, 8000))
        assertEquals(18, zoom.update(20f, 0, IconType.STRAIGHT, 900f, 9000))
        assertEquals(18, zoom.update(33f, 0, IconType.STRAIGHT, 900f, 10000))
        assertEquals(18, zoom.update(36f, 0, IconType.STRAIGHT, 900f, 11000))
        assertEquals(16, zoom.update(36f, 0, IconType.STRAIGHT, 900f, 16000))
    }

    @Test fun stopDoesNotEnterLowSpeedAndLowSpeedTurnIsCappedAt18() {
        val zoom = ManeuverZoom()
        assertEquals(16, zoom.update(45f, 0, IconType.STRAIGHT, 900f, 1000))
        for (i in 2..15) assertEquals(16,
            zoom.update(0f, 0, IconType.STRAIGHT, 900f, i * 1000L, stopped = true))
        for (i in 16..24) zoom.update(20f, 0, IconType.STRAIGHT, 900f, i * 1000L)
        assertEquals(18, zoom.update(20f, 1, IconType.RIGHT, 100f, 25000))
        assertEquals(18, zoom.update(0f, 1, IconType.RIGHT, 100f, 26000, stopped = true))
    }
}
