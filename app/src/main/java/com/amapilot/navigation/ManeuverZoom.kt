package com.amapilot.navigation

/** Stable SDK road-scale targets that preserve city framing through junctions. */
internal class ManeuverZoom {
    private val gears = AutoZoom.GearBox()
    private var lastZoom: Int? = null
    private var lastChangeMs = 0L

    /** Keeps city framing stable through slowing, stops and consecutive maneuvers. */
    fun update(speedKmh: Float, nowMs: Long, stopped: Boolean = false): Int {
        if (stopped || !speedKmh.isFinite() || speedKmh <= 0f) return lastZoom ?: CITY_ZOOM
        val gear = gears.update(speedKmh, nowMs)
        val target = CITY_ZOOM - gear
        val current = lastZoom
        val zoom = when {
            current == null -> target
            nowMs - lastChangeMs < MIN_ZOOM_CHANGE_MS -> current
            else -> current + (target - current).coerceIn(-1, 1)
        }
        if (zoom != current) lastChangeMs = nowMs
        lastZoom = zoom
        return zoom
    }

    companion object {
        private const val CITY_ZOOM = 16
        private const val MIN_ZOOM_CHANGE_MS = 5_000L
    }
}
