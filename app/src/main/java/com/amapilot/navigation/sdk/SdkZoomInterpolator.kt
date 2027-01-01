package com.amapilot.navigation.sdk

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.model.CameraPosition
import com.amap.api.maps.model.LatLng
import com.amap.api.navi.AMapNaviView
import com.amap.api.navi.enums.AMapNaviViewShowMode
import com.amapilot.navigation.AutoZoom
import com.amapilot.navigation.NaviSession

/** Applies fractional zoom, handing camera ownership back to SDK follow after each transition. */
internal class SdkZoomInterpolator(private val view: AMapNaviView) {
    private val handler = Handler(Looper.getMainLooper())
    private var target: Float? = null
    private var zoom = 0f
    private var lastFrameMs = 0L
    private var transitionTilt = 0f
    private var transitionBearing = 0f
    private var northUp = false
    private var resumeFollow = true

    val isRunning: Boolean
        get() = target != null

    private val tick = object : Runnable {
        override fun run() {
            val goal = target ?: return
            val map = view.map ?: run {
                cancel()
                return
            }
            if (!NaviSession.isActive) {
                cancel()
                return
            }
            val now = SystemClock.elapsedRealtime()
            val elapsed = (now - lastFrameMs).coerceIn(0L, 100L) / 1000f
            lastFrameMs = now
            zoom = approachCameraValue(zoom, goal, AutoZoom.STEP * elapsed)
            val location = NaviSession.currentLocation()
            val position = location?.coord?.let { LatLng(it.latitude, it.longitude) }
            val bearing = if (northUp) 0f else location?.roadBearing
                ?.takeIf { it.isFinite() && it in 0f..360f } ?: transitionBearing
            if (resumeFollow && position == null) {
                cancel()
                view.recoverLockMode()
                view.applyNavigationMapStyle(view.viewOptions.mapStyle ==
                    com.amap.api.navi.enums.MapStyle.NIGHT, reload = true)
                return
            }
            if (resumeFollow && position != null) {
                map.moveCamera(CameraUpdateFactory.newCameraPosition(
                    CameraPosition(position, zoom, transitionTilt, bearing)
                ))
            } else {
                map.moveCamera(CameraUpdateFactory.zoomTo(zoom))
            }
            if (zoom == goal) {
                target = null
                // Synchronize the SDK's lock scale once the rendered zoom has arrived.
                view.setLockZoom(kotlin.math.round(goal).toInt())
                if (resumeFollow) {
                    view.recoverLockMode()
                    view.applyNavigationMapStyle(view.viewOptions.mapStyle ==
                        com.amap.api.navi.enums.MapStyle.NIGHT, reload = true)
                }
            } else {
                handler.postDelayed(this, FRAME_MS)
            }
        }
    }

    /** Retargets from the in-flight value, or the actual rendered zoom after a user gesture. */
    fun setTarget(value: Int, follow: Boolean = true): Boolean {
        val goal = value.coerceIn(3, 20).toFloat()
        if (target == goal && resumeFollow == follow) return true
        if (target != null && resumeFollow != follow) cancel()
        resumeFollow = follow
        if (target == null) {
            val map = view.map ?: return false
            val camera = map.cameraPosition
            zoom = camera.zoom
            transitionTilt = camera.tilt
            transitionBearing = camera.bearing
            northUp = view.naviMode == AMapNaviView.NORTH_UP_MODE
            if (follow) {
                val location = NaviSession.currentLocation()?.coord ?: return false
                val expected = android.graphics.Point(
                    (view.anchorX * view.width).toInt(),
                    (view.anchorY * view.height).toInt(),
                )
                val projected = map.projection.toScreenLocation(LatLng(location.latitude, location.longitude))
                // A stale session fix must never relocate the zoom pivot to another street.
                if (kotlin.math.hypot((projected.x - expected.x).toDouble(),
                        (projected.y - expected.y).toDouble()) > 150.0) return false
                // Preserve the rendered vehicle position; SDK's declared anchor can differ
                // from the final lock placement because its internal viewport adds insets.
                map.setPointToCenter(projected.x, projected.y)
            }
            view.setShowMode(AMapNaviViewShowMode.SHOW_MODE_DEFAULT)
        }
        target = goal
        lastFrameMs = SystemClock.elapsedRealtime()
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, FRAME_MS)
        return true
    }

    /** Cancels pending zoom writes before gestures, mode changes or rendering suspension. */
    fun cancel() {
        handler.removeCallbacks(tick)
        target = null
    }

    private companion object {
        const val FRAME_MS = 33L
    }
}

/** Rate-limited scalar interpolation, including large speed-band changes. */
internal fun approachCameraValue(current: Float, target: Float, maxStep: Float): Float =
    current + (target - current).coerceIn(-maxStep, maxStep)
