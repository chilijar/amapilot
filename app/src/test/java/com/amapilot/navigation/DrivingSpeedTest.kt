package com.amapilot.navigation

import com.amap.api.navi.model.NaviLatLng
import org.junit.Assert.assertEquals
import org.junit.Test

class DrivingSpeedTest {
    @Test
    fun wheelSpeedWinsEvenWhenLocationIsMissing() {
        val gate = StandstillGate()
        assertEquals(DrivingSpeed.Display(36, false),
            DrivingSpeed.display(gate, DrivingSpeed.toKmh(10f), 60f, null, nowMs = 1_000L))
        assertEquals(DrivingSpeed.Display(50, false),
            DrivingSpeed.display(gate, null, 50f, NaviLatLng(31.0, 121.0), nowMs = 2_000L))
    }

    @Test
    fun confirmedWheelStopOverridesNonzeroFallback() {
        val gate = StandstillGate()
        DrivingSpeed.display(gate, 0f, 3f, null, nowMs = 1_000L)
        assertEquals(DrivingSpeed.Display(0, true),
            DrivingSpeed.display(gate, 0f, 3f, null, nowMs = 3_000L))
        assertEquals(DrivingSpeed.Display(8, false),
            DrivingSpeed.display(gate, 8f, 0f, null, nowMs = 4_000L))
    }
}
