package com.amapilot.navigation.sdk

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.amap.api.navi.AMapNaviView
import com.amap.api.navi.AMapNaviViewOptions
import com.amap.api.navi.AmapPageType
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
        val activity = context.findActivity()
            ?: error("PhoneSdkNaviView requires an Activity-backed context")
        view.onCreate(null, activity, AmapPageType.NAVI)
        // AMapNaviView.onCreate may reset the host window's system-bar policy.
        // Reapply the app-wide edge-to-edge contract after SDK initialization.
        (activity as? ComponentActivity)?.enableEdgeToEdge()
        applyTransparentSystemBars(activity)
        view.setOnMapLoadedListener {
            android.util.Log.i("PhoneSdkNaviView", "AMapNaviView map loaded")
            view.map.showIndoorMap(true)
        }
        com.amapilot.auto.forceSurfaceBelow(view)
        if (com.amapilot.auto.CarRouteStarter.isEmulatorDevice()) {
            com.amapilot.auto.forceContinuousRender(view)
        }
        parent.addView(view, 0, FrameLayout.LayoutParams(-1, -1))
        // The SDK applies status/navigation-bar insets as content padding even though
        // the host is already edge-to-edge. Keep the map canvas behind both system bars.
        view.setFitsSystemWindows(false)
        ViewCompat.setOnApplyWindowInsetsListener(view) { target, _ ->
            target.setPadding(0, 0, 0, 0)
            WindowInsetsCompat.CONSUMED
        }
        view.setPadding(0, 0, 0, 0)
        ViewCompat.requestApplyInsets(view)
        android.util.Log.i("PhoneSdkNaviView", "AMapNaviView initialized with Activity/NAVI")
    }

    /** Restores the activity edge-to-edge contract after the SDK creates its internal view tree. */
    private fun applyTransparentSystemBars(activity: Activity) {
        WindowCompat.setDecorFitsSystemWindows(activity.window, false)
        activity.window.statusBarColor = Color.TRANSPARENT
        activity.window.navigationBarColor = Color.TRANSPARENT
        WindowInsetsControllerCompat(activity.window, view).apply {
            isAppearanceLightStatusBars = true
            isAppearanceLightNavigationBars = true
        }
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

/** Finds the owning Activity through the wrappers used by Compose AndroidView. */
private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivity()
    else -> null
}
