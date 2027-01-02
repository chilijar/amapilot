package com.amapilot.auto

import android.os.Bundle
import android.content.Context
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.location.Location
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import android.widget.FrameLayout
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.model.CameraPosition
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.MyLocationStyle
import com.amap.api.navi.AMapNaviView
import com.amap.api.navi.enums.AMapNaviViewShowMode
import com.amapilot.map.carAwareGpsSource
import com.amapilot.navigation.AutoZoom
import com.amapilot.navigation.CruiseSession
import com.amapilot.navigation.NaviSession
import com.amapilot.navigation.USER_CAM_IDLE_MS
import com.amapilot.navigation.arrowDescriptor
import com.amapilot.navigation.transparentDescriptor
import com.amapilot.navigation.sdk.createCarSdkNaviView
import com.amapilot.navigation.sdk.fixedSdkMapDensity
import com.amapilot.navigation.sdk.applyNavigationMapStyle
import com.amapilot.navigation.sdk.disableSdkNavigationLabels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.log2

private const val TAG = "ClusterMapDisplay"

/** 相对 [AutoZoom] 回退半级；仪表屏仍留有 2D 路线前方视野。 */
private const val CLUSTER_ZOOM_BACK = 0.5f

/** 空闲态缩放（导航/巡航走 [AutoZoom]）。 */
private const val IDLE_ZOOM = 16f

/** 车位在屏幕的纵向锚点（0.5 = 居中；下移多看前方）。 */
private const val CAR_ANCHOR_Y_FRAC = 0.62f

/** 跟随刷新周期：仪表屏无需主屏 250ms 的外推平滑，2Hz 足够且省电。 */
private const val FOLLOW_TICK_MS = 500L

/**
 * 仪表屏视觉密度缩放（主屏 `mapViewScale` 的自适应版）：底图地名/POI 字号无公开 API，
 * 只随 VD density 渲染——宿主给 app 的可用区常是仪表板面板的子区域（小到 400px），
 * 引擎自然字号在小画布上相对占比失衡（400px 区上 POI 字占宽 ~9.5%，主屏 0.6 缩放后
 * 仅 ~3%）。走主屏同构补偿：MapView 按 1/scale 布局 + pivot(0,0) scaleX/Y=scale，
 * 线宽/箭头/pin 位图 ×1/scale、取景锚点 px ÷scale——dp 语义恒定（箭头/路线屏上
 * 尺寸不变），仅引擎底图内容（地名/POI 图标/路网）相对缩小。
 *
 * 宽度锚定：≤800px 线性递减（下限 0.5），≥800px 不干预（与旧观感一致）；
 * 2048 GL 表面上限同主屏 `safeMapScale`（超限抬 scale 防右侧裁切）。
 */
internal fun clusterViewScale(surfaceW: Int, surfaceH: Int): Float {
    if (surfaceW <= 0 || surfaceH <= 0) return 1f
    return maxOf((surfaceW / 800f).coerceIn(0.5f, 1f), surfaceW / 2048f, surfaceH / 2048f)
}

/** 独立仪表 Surface 与持久 VirtualDisplay；导航会话和宿主所有权由主屏管理。 */
object ClusterMapDisplay {

    private var sharedVirtualDisplay: VirtualDisplay? = null
    private var sharedPresentation: ClusterMapPresentation? = null
    private var sharedW = 0
    private var sharedH = 0

    /** 仪表屏 VD 密度（独立于主屏的 [vdDensityDpi]，后者驱动主屏线宽/缩放补偿）。 */
    private var clusterDpi = 160

    private val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val handler = Handler(Looper.getMainLooper())
    private var pendingSurface: Surface? = null
    private var pendingW = 0
    private var pendingH = 0
    private var pendingDpi = 160

    @Volatile
    var running = false
        private set

    /**
     * 宿主仪表板 Surface 就绪（binder 线程，必须毫秒级返回）：已持久 → 热换；冷启动 →
     * 按 [CarBootPace] 分级延迟建 VD（MapView 创建是主线程重活，须错开宿主回调风暴）。
     */
    fun start(context: Context, surface: Surface, width: Int, height: Int, hostDpi: Int) {
        Log.i(
            TAG, "cluster surface ready ${width}x$height dpi=$hostDpi " +
                "valid=${surface.isValid} warm=${sharedVirtualDisplay != null}"
        )
        val attachedAt = SystemClock.elapsedRealtime()
        pendingSurface = surface
        pendingW = width
        pendingH = height
        pendingDpi = hostDpi
        handler.removeCallbacksAndMessages(null)
        if (sharedVirtualDisplay != null && sharedPresentation != null) {
            handler.post { attachSurface(surface, width, height, attachedAt) }
        } else {
            val appContext = context.applicationContext
            handler.postDelayed({
                executor.execute { startInternal(appContext, attachedAt) }
            }, CarBootPace.startDelayMs(appContext))
        }
    }

    /** 热换 Surface：VD 重定向 + 恢复渲染。 */
    private fun attachSurface(surface: Surface, width: Int, height: Int, attachedAt: Long) {
        val vd = sharedVirtualDisplay ?: return
        if (!surface.isValid) {
            Log.w(TAG, "attach: surface already invalid"); return
        }
        runCatching {
            if (width != sharedW || height != sharedH) {
                vd.resize(width, height, clusterDpi)
                sharedW = width
                sharedH = height
            }
            vd.setSurface(surface)
        }.onFailure { Log.e(TAG, "cluster surface re-attach failed", it) }.getOrElse { return }
        running = true
        sharedPresentation?.onSurfaceReattached(attachedAt)
        Log.i(TAG, "cluster surface re-attached (${width}x$height)")
    }

    private fun startInternal(appContext: Context, attachedAt: Long) {
        val surface = pendingSurface ?: return
        val width = pendingW
        val height = pendingH
        if (!surface.isValid || width <= 0 || height <= 0) {
            Log.w(TAG, "cluster surface gone before start"); return
        }
        val density = sanitizeDensity(pendingDpi)
        val dm = appContext.getSystemService(DisplayManager::class.java) ?: return
        val vd = dm.createVirtualDisplay(
            "amapilot-cluster", width, height, density, surface,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
            null, null
        ) ?: run {
            Log.e(TAG, "cluster createVirtualDisplay failed"); return
        }
        sharedVirtualDisplay = vd
        sharedW = width
        sharedH = height
        clusterDpi = density
        running = true
        Log.i(TAG, "cluster virtual display ${vd.display.displayId} created (${width}x$height @${density}dpi)")
        handler.post {
            sharedPresentation = ClusterMapPresentation(appContext, vd.display, attachedAt).also { p ->
                runCatching { p.show() }
                    .onFailure { Log.e(TAG, "cluster presentation show failed", it) }
            }
        }
    }

    /** 宿主仪表板 Surface 销毁（binder 线程）：摘除 VD 目标 + 暂停渲染，地图常驻。 */
    fun stop() {
        pendingSurface = null
        handler.removeCallbacksAndMessages(null)
        running = false
        handler.post {
            runCatching { sharedVirtualDisplay?.setSurface(null) }
            sharedPresentation?.onSurfaceDetached()
            Log.i(TAG, "cluster surface detached (map kept alive)")
        }
    }

    /** Forward a host scale event on the main thread, while its Surface is still attached. */
    fun zoomBy(factor: Float) {
        val surface = pendingSurface ?: return
        handler.post {
            if (running && pendingSurface === surface) sharedPresentation?.zoomBy(factor)
        }
    }

    /** 进程级收尾。 */
    fun destroy() {
        pendingSurface = null
        handler.removeCallbacksAndMessages(null)
        running = false
        handler.post {
            sharedPresentation?.dismiss()
            sharedPresentation = null
            sharedVirtualDisplay?.let { runCatching { it.release() } }
            sharedVirtualDisplay = null
        }
    }

    /** 手机前台 ↔ 后台的渲染暂停/恢复（经 [CarMapControl]），仅在有 Presentation 时生效。 */
    fun pauseRendering() {
        sharedPresentation?.pauseRendering()
    }

    fun resumeRendering() {
        sharedPresentation?.resumeRendering()
    }

    /** Reapplies vehicle day/night changes on the cluster display. */
    fun refreshDayNight() {
        sharedPresentation?.refreshDayNight()
    }
}

/** 仪表地图：SDK 绘制导航路线与车标；巡航和空闲沿用本屏的定位相机。 */
class ClusterMapPresentation(
    outerContext: Context,
    display: android.view.Display,
    attachedAt: Long,
) :
    android.app.Presentation(outerContext, display) {

    private var sdkView: AMapNaviView? = null
    private var aMap: AMap? = null
    private var surfaceAttachedAt = attachedAt
    private var firstFollowPending = true
    private var warmSurface = false

    @Volatile
    private var mapLoaded = false

    /** Presentation dismiss 后延迟任务不得再挂 SDK view。 */
    private var deferredDead = false

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var sdkNavigating = false
    private var arrowMarker: Marker? = null

    /** 空闲态车位缓存（SDK 定位层回调）。 */
    @Volatile
    private var lastFix: Location? = null

    /** 最近一次有效航向（无效/静止帧沿用，避免视角甩回正北）。 */
    private var lastBearing = 0f

    /** 速度档位状态机（dive 分级确认；仪表屏独立实例，与主屏各持状态）。 */
    private val gearBox = AutoZoom.GearBox()

    private var manualZoomTarget = 0f
    private var manualZoomUntilMs = 0L

    /** Keep the follow anchor and change only this display's zoom. */
    fun zoomBy(factor: Float) {
        val map = aMap ?: return
        if (!mapLoaded || !rendering || !factor.isFinite() || factor <= 0f || factor == 1f) return
        val now = SystemClock.elapsedRealtime()
        val base = if (now < manualZoomUntilMs) manualZoomTarget else map.cameraPosition.zoom
        manualZoomTarget = (base + log2(factor)).coerceIn(map.minZoomLevel, map.maxZoomLevel)
        manualZoomUntilMs = now + USER_CAM_IDLE_MS
        map.moveCamera(CameraUpdateFactory.zoomTo(manualZoomTarget))
        Log.i(TAG, "cluster manual zoom: $base -> $manualZoomTarget (scale=$factor)")
    }

    /** Reapplies the host's latest day/night mode after a vehicle configuration change. */
    fun refreshDayNight() {
        applyMapDayNight()
    }

    /** 视觉密度缩放（见 [clusterViewScale]）：1/scale 布局 + pivot(0,0) 缩放。 */
    private var viewScale = 1f

    private val arrowIcon by lazy { arrowDescriptor(context, 1f / viewScale) }

    /** 跟随节拍：2Hz 重解相机 + 箭头。 */
    private val followTick = object : Runnable {
        override fun run() {
            runCatching { followOnce() }.onFailure { Log.w(TAG, "cluster follow failed", it) }
            handler.postDelayed(this, FOLLOW_TICK_MS)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 先挂空容器：MapView 创建（主线程重活）延后，错开宿主回调风暴（同主屏策略）
        val root = FrameLayout(context)
        setContentView(root)
        Log.i(TAG, "ClusterMapPresentation created @${System.identityHashCode(this)}")
        handler.postDelayed({
            if (!deferredDead) initMapView(savedInstanceState, root)
        }, CarBootPace.mapviewDelayMs(context))
    }

    /** Mount the SDK view before waiting for its asynchronous map instance. */
    private fun initMapView(savedInstanceState: Bundle?, root: FrameLayout) {
        val view = createCarSdkNaviView(context, cluster = true)
        sdkView = view
        val dm = context.resources.displayMetrics
        viewScale = clusterViewScale(dm.widthPixels, dm.heightPixels)
        view.pivotX = 0f
        view.pivotY = 0f
        view.scaleX = viewScale
        view.scaleY = viewScale
        root.addView(view, FrameLayout.LayoutParams(
            (dm.widthPixels / viewScale).toInt().takeIf { it > 0 } ?: -1,
            (dm.heightPixels / viewScale).toInt().takeIf { it > 0 } ?: -1,
        ))
        view.onCreate(savedInstanceState)
        view.onResume()
        forceSurfaceBelow(view)
        if (!ClusterMapDisplay.running || CarMapControl.phoneForeground) pauseRendering()
        val deadline = SystemClock.elapsedRealtime() + 10_000L
        handler.post(object : Runnable {
            override fun run() {
                val map = view.map
                if (map != null) configureMap(view, map)
                else if (SystemClock.elapsedRealtime() < deadline) handler.postDelayed(this, 100L)
                else Log.e(TAG, "cluster AMapNaviView map unavailable")
            }
        })
    }

    /** Configure the SDK map before its first frame, then start the shared-session observer. */
    private fun configureMap(view: AMapNaviView, map: AMap) {
        // The view is scaled for the small cluster surface, so compensate the
        // SDK density and keep labels and symbols fixed on the rendered screen.
        map.setCustomScreenDensity(fixedSdkMapDensity(context, viewScale))
        aMap = map
        map.disableSdkNavigationLabels()
        view.setTrafficLightsVisible(false)
        view.setShowTrafficLightView(false)
        view.setOnMapLoadedListener {
            mapLoaded = true
            Log.i(TAG, "cluster AMapNaviView loaded after ${SystemClock.elapsedRealtime() - surfaceAttachedAt}ms (warm=$warmSurface)")
            applyMapDayNight()
            followOnce()
        }
        with(map.uiSettings) {
            isZoomControlsEnabled = false
            isMyLocationButtonEnabled = false
            isCompassEnabled = false
            isScaleControlsEnabled = false
        }
        map.isTrafficEnabled = true
        map.moveCamera(CameraUpdateFactory.zoomTo(IDLE_ZOOM))
        scope.launch { NaviSession.activeFlow.collect { applyNavigationMode(view, map, it) } }
        scope.launch { CarMapControl.carDarkMode.collect { applyMapDayNight() } }
        scope.launch { CarMapControl.dayNightTick.collect { applyMapDayNight() } }
        handler.postDelayed(followTick, FOLLOW_TICK_MS)
    }

    /** Switch between SDK guidance and the cluster's idle/cruise position layer. */
    private fun applyNavigationMode(view: AMapNaviView, map: AMap, active: Boolean) {
        val wasNavigating = sdkNavigating
        sdkNavigating = active
        manualZoomUntilMs = 0L
        firstFollowPending = true
        val options = view.viewOptions
        options.setAutoDrawRoute(active)
        options.setAutoLockCar(false)
        options.setCarBitmap(if (active) arrowIcon.bitmap else transparentDescriptor(context).bitmap)
        view.setViewOptions(options)
        // SDK 锁车会按道路调整俯仰；仪表保持正上 2D，由本屏相机跟随。
        view.setShowMode(AMapNaviViewShowMode.SHOW_MODE_DEFAULT)
        if (active) {
            arrowMarker?.remove()
            arrowMarker = null
            map.isMyLocationEnabled = false
        } else {
            if (wasNavigating) map.clear()
            map.setLocationSource(carAwareGpsSource(context))
            map.myLocationStyle = MyLocationStyle()
                .myLocationType(MyLocationStyle.LOCATION_TYPE_SHOW)
                .myLocationIcon(transparentDescriptor(context))
                .radiusFillColor(android.graphics.Color.TRANSPARENT)
                .strokeColor(android.graphics.Color.TRANSPARENT)
                .strokeWidth(0f)
            map.setOnMyLocationChangeListener { loc -> if (loc != null) lastFix = loc }
            map.isMyLocationEnabled = true
        }
        applyMapDayNight()
        Log.i(TAG, "cluster renderer mode: ${if (active) "SDK navigation" else "idle/cruise"}")
        followOnce()
    }

    private fun applyMapDayNight() {
        val night = CarMapControl.resolveNight(context)
        runCatching {
            sdkView?.applyNavigationMapStyle(night, navigating = sdkNavigating)
        }.onFailure { Log.w(TAG, "cluster applyMapDayNight failed", it) }
    }

    /** 一拍跟随：解车位/航向/缩放 → 相机（车头向上）+ 箭头。 */
    private fun followOnce() {
        val map = aMap ?: return
        if (!mapLoaded || !rendering) return
        applyMapDayNight()
        val navi = sdkNavigating
        val cruise = CruiseSession.isActive
        val loc = when {
            navi -> NaviSession.currentLocation()
            cruise -> CruiseSession.currentLocation()
            else -> null
        }
        val fix = loc?.coord?.let { LatLng(it.latitude, it.longitude) }
            ?: if (navi) NaviSession.routePoints.value?.firstOrNull()
            else lastFix?.let { LatLng(it.latitude, it.longitude) }
        if (fix == null) return
        val speedKmh = when {
            navi -> NaviSession.state.value.speedKmh.toFloat()
            cruise -> CruiseSession.state.value.speedKmh.toFloat()
            else -> ((lastFix?.speed ?: 0f) * 3.6f)
        }
        // 航向：引擎路匹配航向优先；GPS 航向仅行驶中可信；无效帧沿用上次
        val cand = loc?.roadBearing?.takeIf { it in 0.1f..359.9f }
            ?: loc?.bearing?.takeIf { speedKmh > 5f && it in 0.1f..359.9f }
            ?: lastFix?.bearing?.takeIf { speedKmh > 5f && it in 0.1f..359.9f }
        if (cand != null) lastBearing = cand
        val maneuverRemain = if (navi) {
            NaviSession.state.value.stepRemainMeters.toFloat()
        } else {
            Float.MAX_VALUE
        }
        // 速度档位推进（与主屏同源 GearBox；各屏独立实例，会话级状态）
        val now = SystemClock.elapsedRealtime()
        val gear = gearBox.update(speedKmh, now)
        val target = (if (navi || cruise)
            AutoZoom.target(speedKmh, maneuverRemain, AutoZoom.GEAR_DIVE[gear])
        else IDLE_ZOOM) -
            CLUSTER_ZOOM_BACK
        val zoom = if (now < manualZoomUntilMs) manualZoomTarget
            else AutoZoom.approach(map.cameraPosition.zoom, target)
        val view = sdkView ?: return
        if (view.width > 0 && view.height > 0 && firstFollowPending) {
            map.setPointToCenter(view.width / 2, (view.height * CAR_ANCHOR_Y_FRAC).toInt())
        }
        map.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition(fix, zoom, 0f, lastBearing)))
        if (!navi || loc?.coord == null) {
            updateArrow(map, fix.latitude, fix.longitude, lastBearing, lastBearing)
        } else if (arrowMarker != null) {
            arrowMarker?.remove()
            arrowMarker = null
        }
        diag(navi, cruise, map, fix, loc != null)
        if (firstFollowPending) {
            firstFollowPending = false
            Log.i(TAG, "cluster first follow update after ${SystemClock.elapsedRealtime() - surfaceAttachedAt}ms " +
                "(warm=$warmSurface sdkNavi=$navi)")
        }
    }

    /**
     * 车箭头。**billboard（不贴地）**：贴地 flat marker 在加路线 polyline 后不再出帧
     * （DHU 2.1 实证：空闲态可见、导航态同一位置只剩路线线），且小屏仪表无需透视贴地
     * 效果。非 flat marker 的屏幕角 = rotateAngle（不叠加 cameraBearing），期望屏幕角 =
     * 航向 − cameraBearing（车头向上时 = 0）。
     */
    private fun updateArrow(a: AMap, latitude: Double, longitude: Double, heading: Float, cameraBearing: Float) {
        val angle = ((heading - cameraBearing) % 360f + 360f) % 360f
        val pos = LatLng(latitude, longitude)
        val m = arrowMarker
        if (m == null) {
            arrowMarker = a.addMarker(
                MarkerOptions().position(pos).icon(arrowIcon)
                    .anchor(0.5f, 0.5f).setFlat(false).rotateAngle(angle).zIndex(999f)
            )
            return
        }
        m.position = pos
        m.rotateAngle = angle
    }

    /** 诊断日志（每 10 拍一条）：车位源/相机/箭头状态，供 adb 排查"箭头不出帧"类问题。 */
    private var diagTick = 0

    private fun diag(navi: Boolean, cruise: Boolean, map: AMap, fix: LatLng, locSrc: Boolean) {
        if (++diagTick % 10 != 0) return
        val cam = map.cameraPosition
        val m = arrowMarker
        Log.d(
            TAG,
            "follow: navi=$navi cruise=$cruise locSrc=$locSrc fix=(${fix.latitude},${fix.longitude}) " +
                "cam=${cam.target.latitude},${cam.target.longitude} z=${cam.zoom} tilt=${cam.tilt} b=${cam.bearing} " +
                "arrow=${m?.position?.latitude},${m?.position?.longitude} vis=${m?.isVisible ?: false} " +
                "flat=${m?.isFlat ?: false} rendering=$rendering loaded=$mapLoaded"
        )
    }

    override fun dismiss() {
        deferredDead = true
        handler.removeCallbacksAndMessages(null)
        scope.cancel()
        arrowMarker = null
        // 离屏绝不 onDestroy（引擎重建极慢）：仅暂停渲染
        runCatching { sdkView?.onPause() }
        sdkView = null
        aMap = null
        Log.i(TAG, "ClusterMapPresentation dismissed @${System.identityHashCode(this)}")
        super.dismiss()
    }

    /** Surface 摘除：暂停渲染（引擎/覆盖物全保留）。 */
    fun onSurfaceDetached() {
        pauseRendering()
    }

    /** Surface 重挂：恢复渲染（手机前台态除外）。 */
    fun onSurfaceReattached(attachedAt: Long) {
        surfaceAttachedAt = attachedAt
        warmSurface = true
        firstFollowPending = true
        Log.i(TAG, "cluster surface bound after ${SystemClock.elapsedRealtime() - attachedAt}ms (sdkLoaded=$mapLoaded)")
        if (!CarMapControl.phoneForeground) resumeRendering()
    }

    /** 暂停/恢复仪表屏地图渲染（与主屏同规则：手机前台时暂停，避免多 MapView 争抢全局渲染锁）。 */
    @Volatile
    private var rendering = true

    fun pauseRendering() {
        if (!rendering) return
        rendering = false
        runCatching { sdkView?.onPause() }
        Log.i(TAG, "cluster map rendering paused")
    }

    fun resumeRendering() {
        if (rendering || !ClusterMapDisplay.running) return
        rendering = true
        runCatching { sdkView?.onResume() }
        Log.i(TAG, "cluster map rendering resumed")
    }
}
