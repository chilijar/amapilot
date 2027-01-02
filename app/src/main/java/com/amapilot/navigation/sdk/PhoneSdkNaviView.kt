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
import com.amap.api.maps.model.LatLng
import com.amapilot.auto.CarMapControl
import com.amapilot.settings.Prefs
import com.amapilot.navigation.sdk.disableSdkNavigationLabels
import com.amapilot.navigation.sdk.disableSdkTrafficLights

/** Owns the phone navigation map renderer while NaviSession remains the navigation authority. */
internal class PhoneSdkNaviView(
    private val context: Context,
    private val parent: FrameLayout,
    /** 进场相机种子（当前已知车位）：地图就绪即落位，消除「引擎默认位 → 锁车」的地理跳变。 */
    private val seedPosition: LatLng? = null,
    /** 与种子一致的锁相 zoom（引擎锁车时不再发生缩放跳变）。 */
    private val seedZoom: Int = 16,
    private val initialNight: Boolean = false,
    /** 引擎首帧就绪回调（解除进场遮罩）。 */
    private val onMapReady: () -> Unit = {},
    /** Reports map drag/pinch activity without consuming SDK touch events. */
    private val onUserGesture: (Boolean) -> Unit = {},
) {
    private val transparent = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
    private val passed = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.rgb(0x9F, 0xB3, 0xC4))
    }
    // 引擎初始化计时探针：init 块与属性按声明顺序执行，须在 view 构造前
    init {
        android.util.Log.i("PhoneSdkNaviView", "creating AMapNaviView (engine init begins)")
    }
    val view = AMapNaviView(context, options())
    private var night = initialNight
    var resumed = false
        private set

    init {
        val activity = context.findActivity()
            ?: error("PhoneSdkNaviView requires an Activity-backed context")
        view.onCreate(null, activity, AmapPageType.NAVI)
        // AMapNaviView.onCreate may reset the host window's system-bar policy.
        // Reapply the app-wide edge-to-edge contract after SDK initialization.
        (activity as? ComponentActivity)?.enableEdgeToEdge()
        applyTransparentSystemBars(activity)
        // 锁车 zoom 与种子一致：引擎首定位锁车时相机只做微调，不再全幅缩放跳变
        runCatching { view.setLockZoom(seedZoom) }
        // Apply the fixed map-element density as early as the SDK exposes its map.
        runCatching { view.map?.setCustomScreenDensity(fixedSdkMapDensity(context)) }
        // 引擎未就绪时的种子（可能被排队、也可能被内部初始化覆盖，onMapLoaded 再种一次）
        seedCamera()
        view.setOnCameraChangeListener(object : com.amap.api.maps.AMap.OnCameraChangeListener {
            override fun onCameraChange(position: com.amap.api.maps.model.CameraPosition?) {
                view.applyNavigationMapStyle(night)
            }

            override fun onCameraChangeFinish(position: com.amap.api.maps.model.CameraPosition?) {
                view.applyNavigationMapStyle(night)
            }
        })
        view.setOnMapLoadedListener {
            android.util.Log.i("PhoneSdkNaviView", "AMapNaviView map loaded")
            view.map.showIndoorMap(true)
            // The app-owned overlay supplies fixed-size road labels and route lights.
            view.map.disableSdkNavigationLabels()
            view.disableSdkTrafficLights()
            seedCamera()
            // Camera zoom scales the road network. Keep labels, traffic lights,
            // and POI markers at a fixed screen size for the navigation session.
            view.map.setCustomScreenDensity(fixedSdkMapDensity(context))
            setNightMode(night)
            onMapReady()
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
        observeMapGestures()
        ViewCompat.requestApplyInsets(view)
        android.util.Log.i("PhoneSdkNaviView", "AMapNaviView initialized with Activity/NAVI")
    }

    /** Observe actual drags and pinches while leaving map input with the SDK. */
    private fun observeMapGestures() {
        val slop = android.view.ViewConfiguration.get(context).scaledTouchSlop
        var downX = 0f
        var downY = 0f
        var gesturing = false
        view.setOnMapTouchListener { event ->
            when (event.actionMasked) {
                android.view.MotionEvent.ACTION_DOWN -> {
                    downX = event.x
                    downY = event.y
                    gesturing = false
                }
                android.view.MotionEvent.ACTION_POINTER_DOWN,
                android.view.MotionEvent.ACTION_MOVE -> {
                    val moved = kotlin.math.hypot(event.x - downX, event.y - downY) > slop
                    if (gesturing || event.pointerCount > 1 || moved) {
                        if (!gesturing) preserveUserCamera()
                        gesturing = true
                        onUserGesture(true)
                    }
                }
                android.view.MotionEvent.ACTION_UP,
                android.view.MotionEvent.ACTION_CANCEL -> {
                    if (gesturing) onUserGesture(false)
                    gesturing = false
                }
            }
        }
    }

    /** 把相机种子到当前车位（未就绪时排队、就绪后立刻生效；调用幂等）。 */
    private fun seedCamera() {
        val target = seedPosition ?: return
        runCatching {
            view.map.moveCamera(
                com.amap.api.maps.CameraUpdateFactory.newLatLngZoom(target, seedZoom.toFloat())
            )
        }.onSuccess {
            android.util.Log.i(
                "PhoneSdkNaviView",
                "entry camera seeded to (${target.latitude},${target.longitude}) zoom=$seedZoom"
            )
        }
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
        view.removeCallbacks(refreshMapStyle)
        view.post(refreshMapStyle)
    }

    private val refreshMapStyle = Runnable { view.applyNavigationMapStyle(night, reload = true) }

    /** Synchronizes the SDK's persistent style and the base map on theme changes. */
    fun setNightMode(value: Boolean) {
        night = value
        view.applyNavigationMapStyle(value, reload = true)
    }

    /** Sets an SDK zoom level while preserving SDK ownership of navigation position updates. */
    fun setZoom(zoom: Int) {
        val clamped = zoom.coerceIn(3, 20)
        android.util.Log.i("PhoneSdkNaviView", "lock zoom -> $clamped")
        view.setLockZoom(clamped)
    }

    /** Prevents the navigation view from replacing user gesture framing. */
    fun preserveUserCamera() {
        view.setShowMode(AMapNaviViewShowMode.SHOW_MODE_DEFAULT)
    }

    /** Resumes the view when the phone owns rendering. */
    fun resume() {
        if (!resumed && !CarMapControl.carConnected.value) {
            view.onResume()
            setNightMode(night)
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
        view.removeCallbacks(refreshMapStyle)
        view.setOnMapTouchListener(null)
        runCatching { view.onDestroy() }
        (view.parent as? android.view.ViewGroup)?.removeView(view)
    }

    private fun options() = AMapNaviViewOptions().apply {
        setMapStyle(if (initialNight) com.amap.api.navi.enums.MapStyle.NIGHT
            else com.amap.api.navi.enums.MapStyle.DAY, "")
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
            setTurnArrowWidth(com.amapilot.navigation.SDK_TURN_ARROW_WIDTH)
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
