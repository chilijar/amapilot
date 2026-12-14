package com.amapilot.map

import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdate

/** 手机地图的相机交接：切态动画期间只保留最新跟随目标。由主线程使用。 */
internal class PhoneMapCamera(private val map: AMap) {
    private var generation = 0L
    private var animating = false
    private var pendingFollow: CameraUpdate? = null

    fun moveFollowing(update: CameraUpdate) {
        if (animating) pendingFollow = update else map.moveCamera(update)
    }

    fun animate(update: CameraUpdate, durationMs: Long) {
        cancel()
        val id = generation
        animating = true
        map.animateCamera(update, durationMs, object : AMap.CancelableCallback {
            override fun onFinish() {
                if (id != generation) return
                animating = false
                val latest = pendingFollow
                pendingFollow = null
                if (latest != null) map.moveCamera(latest)
            }

            override fun onCancel() {
                if (id != generation) return
                animating = false
                pendingFollow = null
            }
        })
    }

    fun cancel() {
        generation++
        pendingFollow = null
        if (animating) {
            animating = false
            map.stopAnimation()
        }
    }
}
