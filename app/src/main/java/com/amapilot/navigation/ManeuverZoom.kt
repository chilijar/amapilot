package com.amapilot.navigation

import com.amap.api.navi.enums.IconType

/** Stable SDK zoom targets driven by speed bands and actionable navigation steps. */
internal class ManeuverZoom {
    private val gears = AutoZoom.GearBox()
    private var lowSpeed = false
    private var lowSpeedCandidateSince: Long? = null
    private var step = -1
    private var enteredWindow = false
    private var baseAtEntry = 16
    private var lastZoom: Int? = null
    private var lastUpdateMs = 0L

    /** Emits a new lock zoom only when a stable speed band or maneuver window changes. */
    fun update(speedKmh: Float, stepIndex: Int, icon: Int, distanceM: Float, nowMs: Long, stopped: Boolean = false): Int {
        if (lastUpdateMs != 0L && nowMs - lastUpdateMs > 8_000L) {
            lowSpeedCandidateSince = null
        }
        val moving = !stopped && speedKmh > 0f
        val candidate = moving && if (lowSpeed) speedKmh > 35f else speedKmh < 30f
        if (candidate) {
            val since = lowSpeedCandidateSince ?: nowMs.also { lowSpeedCandidateSince = it }
            val dwell = if (lowSpeed) 5_000L else 8_000L
            if (nowMs - since >= dwell) {
                lowSpeed = !lowSpeed
                lowSpeedCandidateSince = null
            }
        } else {
            lowSpeedCandidateSince = null
        }
        val gear = if (moving) gears.update(speedKmh, nowMs) else gears.gear
        val base = if (lowSpeed) 18 else listOf(16, 15, 14, 13)[gear]
        // After a data gap, start from current guidance instead of retaining a stale maneuver.
        if (lastUpdateMs != 0L && nowMs - lastUpdateMs > 8_000L) {
            step = -1
            enteredWindow = false
            lastZoom = null
        }
        lastUpdateMs = nowMs
        if (step != stepIndex) {
            step = stepIndex
            enteredWindow = false
        }
        val actionable = requiresZoom(icon)
        val approaching = actionable && distanceM.isFinite() && distanceM >= 0f &&
            distanceM <= AutoZoom.maneuverStartM(speedKmh)
        if (approaching && !enteredWindow) {
            enteredWindow = true
            baseAtEntry = base
        }
        // Latch through this maneuver. Consecutive actionable steps already in their
        // approach window retain the closer view without an intermediate zoom-out.
        val zoom = if (actionable && enteredWindow) {
            maxOf(base, baseAtEntry + 1, lastZoom ?: 0).coerceAtMost(18)
        } else base
        lastZoom = zoom
        return zoom
    }

    companion object {
        /** Straight intersections, toll gates and tunnels do not require a zoom change. */
        fun requiresZoom(icon: Int): Boolean = when (icon) {
            IconType.LEFT, IconType.RIGHT, IconType.LEFT_FRONT, IconType.RIGHT_FRONT,
            IconType.LEFT_BACK, IconType.RIGHT_BACK, IconType.LEFT_TURN_AROUND,
            IconType.U_TURN_RIGHT, IconType.ENTER_ROUNDABOUT, IconType.OUT_ROUNDABOUT,
            IconType.ENTRY_LEFT_RING, IconType.LEAVE_LEFT_RING, IconType.ENTRY_RING_LEFT,
            IconType.ENTRY_RING_RIGHT, IconType.ENTRY_RING_CONTINUE, IconType.ENTRY_RING_UTURN,
            IconType.ENTRY_LEFT_RING_LEFT, IconType.ENTRY_LEFT_RING_RIGHT,
            IconType.ENTRY_LEFT_RING_CONTINUE, IconType.ENTRY_LEFTRINGU_TURN,
            IconType.TurnLeftDiagonal, IconType.TurnRightDiagonal, IconType.TurnLeftAcross,
            IconType.TurnRightAcross, IconType.AcrossTurnLeft, IconType.AcrossTurnRight,
            IconType.MERGE_LEFT, IconType.MERGE_RIGHT -> true
            else -> false
        }
    }
}
