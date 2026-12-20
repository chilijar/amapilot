package com.amapilot.map

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DrivingLocationTest {
    @Test
    fun timestampsMustBePresentAndWithinTheFreshnessWindow() {
        val now = 10_000L
        assertTrue(DrivingLocation.isRecent(5_000L, now))
        assertFalse(DrivingLocation.isRecent(4_999L, now))
        assertFalse(DrivingLocation.isRecent(0L, now))
        assertFalse(DrivingLocation.isRecent(10_001L, now))
    }
}
