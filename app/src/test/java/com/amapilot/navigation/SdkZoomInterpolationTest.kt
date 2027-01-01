package com.amapilot.navigation

import com.amapilot.navigation.sdk.approachCameraValue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ensures large zoom differences retain fractional intermediate frames. */
class SdkZoomInterpolationTest {
    @Test fun zoomChangesStayRateLimitedInBothDirections() {
        var zoom = 16f
        repeat(100) {
            val next = approachCameraValue(zoom, 14f, 0.01f)
            assertTrue(zoom - next in 0f..0.01001f)
            zoom = next
        }
        assertEquals(15f, zoom, 0.001f)
        repeat(100) { zoom = approachCameraValue(zoom, 16f, 0.01f) }
        assertEquals(16f, zoom, 0.001f)
    }

    @Test fun interpolationStopsAtTargetAndDoesNotMoveWithoutElapsedTime() {
        assertEquals(16f, approachCameraValue(15.99f, 16f, 0.1f), 0f)
        assertEquals(14f, approachCameraValue(14.01f, 14f, 0.1f), 0f)
        assertEquals(15f, approachCameraValue(15f, 16f, 0f), 0f)
    }
}
