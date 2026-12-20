package com.amapilot.navigation

import android.os.SystemClock
import com.amap.api.navi.model.NaviLatLng
import com.amapilot.auto.CarSensorRelay

/** Share wheel-speed priority and the parking display rule; each mode supplies its own fallback. */
internal object DrivingSpeed {
    val wheelKmh: Float? get() = CarSensorRelay.speedMps.value?.let(::toKmh)

    fun toKmh(mps: Float): Float = (mps * 3.6f).coerceAtLeast(0f)

    data class Display(val kmh: Int, val standstill: Boolean)

    fun display(
        gate: StandstillGate,
        wheelKmh: Float?,
        fallbackKmh: Float,
        coord: NaviLatLng?,
        nowMs: Long = SystemClock.elapsedRealtime(),
    ): Display {
        val speed = wheelKmh ?: fallbackKmh
        val stopped = if (coord != null || wheelKmh != null) {
            gate.update(coord?.latitude ?: 0.0, coord?.longitude ?: 0.0, speed, nowMs,
                authoritative = wheelKmh != null)
        } else {
            gate.stopped
        }
        return Display(if (stopped) 0 else speed.toInt(), stopped)
    }
}
