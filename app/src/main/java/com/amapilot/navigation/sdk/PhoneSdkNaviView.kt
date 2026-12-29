package com.amapilot.navigation.sdk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.widget.FrameLayout
import com.amap.api.navi.AMapNaviView
import com.amap.api.navi.AMapNaviViewOptions
import com.amap.api.navi.enums.AMapNaviViewShowMode
import com.amap.api.navi.model.RouteOverlayOptions
import com.amapilot.auto.CarMapControl
import com.amapilot.settings.Prefs

/** Owns the phone navigation map renderer while NaviSession remains the navigation authority. */
internal class PhoneSdkNaviView(
    private val context: Context,
    private val parent: FrameLayout,
) {
    private val transparent = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
    private val passed = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.rgb(0x9F, 0xB3, 0xC4))
    }
    val view = AMapNaviView(context, options())
    private var resumed = false

    init {
        view.onCreate(null)
        view.setOnMapLoadedListener {
            view.map.showIndoorMap(true)
        }
        parent.addView(view, 0, FrameLayout.LayoutParams(-1, -1))
    }

    /** Applies the SDK camera mode used by the phone camera button. */
    fun setCameraMode(mode: PhoneCameraMode) {
        when (mode) {
            PhoneCameraMode.FOLLOW -> {
                view.setNaviMode(AMapNaviView.CAR_UP_MODE)
                view.recoverLockMode()
            }
            PhoneCameraMode.NORTH -> {
                view.setNaviMode(AMapNaviView.NORTH_UP_MODE)
                view.recoverLockMode()
            }
            PhoneCameraMode.OVERVIEW -> view.displayOverview()
        }
    }

    /** Sets an SDK zoom level while preserving SDK ownership of navigation position updates. */
    fun setZoom(zoom: Int) {
        view.setLockZoom(zoom.coerceIn(3, 20))
    }

    /** Prevents the navigation view from replacing user gesture framing. */
    fun preserveUserCamera() {
        view.setShowMode(AMapNaviViewShowMode.SHOW_MODE_DEFAULT)
    }

    /** Resumes the view when the phone owns rendering. */
    fun resume() {
        if (!resumed && !CarMapControl.carConnected.value) {
            view.onResume()
            resumed = true
        }
    }

    /** Pauses the view when the phone leaves the foreground. */
    fun pause() {
        if (resumed) {
            view.onPause()
            resumed = false
        }
    }

    /** Releases this view without stopping the shared navigation session. */
    fun release() {
        pause()
        runCatching { view.onDestroy() }
        (view.parent as? android.view.ViewGroup)?.removeView(view)
    }

    private fun options() = AMapNaviViewOptions().apply {
        setLayoutVisible(false)
        setCarBitmap(com.amapilot.navigation.arrowDescriptor(context).bitmap)
        setFourCornersBitmap(transparent)
        setLeaderLineEnabled(0)
        setLaneInfoShow(false)
        setTrafficBarEnabled(false)
        setRealCrossDisplayShow(false)
        setModeCrossDisplayShow(false)
        setEyrieCrossDisplay(false)
        setAutoChangeZoom(false)
        setAutoZoomRange(12.7f, 19f)
        setAutoDisplayOverview(false)
        setAutoLockCar(false)
        setAfterRouteAutoGray(true)
        val cameraOn = Prefs.isVoiceCameraEnabled(context)
        setCameraBubbleShow(cameraOn)
        if (!cameraOn) {
            setShowCameraDistance(false)
            setMonitorCameraBitmap(transparent)
        }
        setRouteOverlayOptions(RouteOverlayOptions().apply {
            setOnRouteCameShow(cameraOn)
            setArrowOnTrafficRoute(transparent)
            setPassRoute(passed)
            setPassFairRoute(passed)
            setTurnArrowWidth(12)
            setArrowColor(Color.WHITE)
        })
    }
}

/** Camera modes exposed by the phone navigation chrome. */
internal enum class PhoneCameraMode { FOLLOW, NORTH, OVERVIEW }
