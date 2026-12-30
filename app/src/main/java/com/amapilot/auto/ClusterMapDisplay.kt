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
import com.amap.api.maps.AMapOptions
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.MapView
import com.amap.api.maps.model.CameraPosition
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.MyLocationStyle
import com.amap.api.maps.model.Polyline
import com.amap.api.maps.model.PolylineOptions
import com.amapilot.map.carAwareGpsSource
import com.amapilot.navigation.AutoZoom
import com.amapilot.navigation.CruiseSession
import com.amapilot.navigation.NaviSession
import com.amapilot.navigation.RouteSmoothing
import com.amapilot.navigation.USER_CAM_IDLE_MS
import com.amapilot.navigation.cumulativeMeters
import com.amapilot.navigation.arrowDescriptor
import com.amapilot.navigation.pinDescriptor
import com.amapilot.navigation.transparentDescriptor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.log2

private const val TAG = "ClusterMapDisplay"

/** 路线主线色（与主屏 [ROUTE_COLOR] 同值；主屏常量是文件私有）。
 *  纯字面量而非 [android.graphics.Color.rgb]：文件级初始化器会在 JVM 单测加载时执行，
 *  Color.* 无桩抛异常（见 ClusterMapDisplayTest）。 */
private val ROUTE_COLOR = 0xFF1A73E8.toInt()
private const val ROUTE_WIDTH_DP = 13f

/** 仪表屏俯仰恒 0（正上俯视 2D 跟随，2026-12 用户定稿）：箭头是 billboard
 *  （[updateArrow]，无贴地透视诉求），小屏一瞥 2D 上下文比 3D 透视更实用
 *  （沿革：55° → 70° 拉齐主屏 → 定稿正上）。 */
private const val CLUSTER_TILT = 0f

/** 跟随 zoom 相对 [AutoZoom] 目标的整体回退（级）：正上 2D 一瞥要更宽上下文
 *  （viewScale 已让同 zoom 视野翻倍，再退一级半）。 */
private const val CLUSTER_ZOOM_BACK = 1.5f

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

/**
 * 仪表板屏自绘管线（Cluster Display API，Car App API 6+）：宿主为仪表板显示屏派发
 * 独立 Surface，复用主屏的 VirtualDisplay + Presentation 通道挂**第二块**高德 MapView
 * （主屏 Presentation 本就是独立 MapView，与手机 MapHolder 互不共用）。
 *
 * 与主屏的差别：
 * - Only draws map tiles + current route + car arrow (quality standard NF-9; turn/lane info goes through `updateTrip`
 *   metadata rendered by the OEM themselves), **no Compose overlay layer attached**; host scale events apply to this map only;
 * - Visual density adaptive scaling [clusterViewScale] (width-anchored, see its KDoc)——small available regions shrink base map place names/POI to the
 *   main screen's look and feel; no traffic-color lines or route-selection layers;
 * - Rendering pause rules same as main screen (paused when phone is in foreground, to avoid multiple MapViews in the same process contending for the global rendering lock);
 * - Surface 热换走 VD.setSurface，Presentation/MapView 常驻；离屏绝不 onDestroy。
 */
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

/**
 * 仪表板 Presentation：整屏 MapView（地图 + 路线 + 车箭头），2Hz 跟随刷新。
 * 位置源：导航 → [NaviSession.location]，巡航 → [CruiseSession.location]，空闲 → 系统 GPS
 * （经 SDK 定位层监听缓存，图标透明化，箭头自绘）。
 */
class ClusterMapPresentation(
    outerContext: Context,
    display: android.view.Display,
    attachedAt: Long,
) :
    android.app.Presentation(outerContext, display) {

    private var mapView: MapView? = null
    private var aMap: AMap? = null
    private var surfaceAttachedAt = attachedAt
    private var firstFollowPending = true
    private var warmSurface = false

    @Volatile
    private var mapLoaded = false

    /** Presentation dismiss 后延迟任务不得再挂 MapView。 */
    private var deferredDead = false

    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var routePolyline: Polyline? = null
    private var passedPolyline: Polyline? = null
    private var routePoints = emptyList<LatLng>()
    private var routeLats = DoubleArray(0)
    private var routeLngs = DoubleArray(0)
    private var routeRemaining = DoubleArray(0)
    private var lastBoundary = -1.0
    private var lastProgressAt = 0L
    private var drawnBoundary = -1.0
    private var destMarker: Marker? = null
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
    private val pinIcon by lazy { pinDescriptor(context, 1f / viewScale) }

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

    private fun initMapView(savedInstanceState: Bundle?, root: FrameLayout) {
        val view = MapView(
            context,
            AMapOptions().logoPosition(AMapOptions.LOGO_POSITION_BOTTOM_RIGHT)
        )
        mapView = view
        // 必须在 Presentation 窗口 attach 后再 onCreate（无 window 时真机引擎不 load）
        view.onCreate(savedInstanceState)
        forceSurfaceBelow(view)
        // 模器不切连续渲染（主屏的冻帧对策）：仪表屏相机 2Hz 在动，按需重绘足够；
        // 两块 MapView 连续渲染 + 双路编码会把模拟器 system_server 压死（实测 loadavg 35+）
        val map = view.map
        aMap = map
        rendering = false
        if (CarMapControl.phoneForeground) pauseRendering() else resumeRendering()
        map.setOnMapLoadedListener {
            mapLoaded = true
            Log.i(TAG, "cluster SDK map loaded after ${SystemClock.elapsedRealtime() - surfaceAttachedAt}ms (warm=$warmSurface)")
            applyMapDayNight()
            redrawRoute()
        }
        runCatching {
            map.uiSettings.isZoomControlsEnabled = false
            map.uiSettings.isMyLocationButtonEnabled = false
            map.uiSettings.isCompassEnabled = false
            map.uiSettings.isScaleControlsEnabled = false
        }
        runCatching { map.setLocationSource(carAwareGpsSource(context)) }
        map.myLocationStyle = MyLocationStyle()
            .myLocationType(MyLocationStyle.LOCATION_TYPE_SHOW)
            .myLocationIcon(transparentDescriptor(context))
            .radiusFillColor(android.graphics.Color.TRANSPARENT)
            .strokeColor(android.graphics.Color.TRANSPARENT)
            .strokeWidth(0f)
        map.isMyLocationEnabled = true
        map.setOnMyLocationChangeListener { loc -> if (loc != null) lastFix = loc }
        runCatching { map.isTrafficEnabled = true }
        map.moveCamera(CameraUpdateFactory.zoomTo(IDLE_ZOOM))
        // 视觉密度缩放（主屏 mapViewScale 同构自适应版）：1/scale 尺寸布局 + pivot(0,0)
        // 缩放，小可用区把底图地名/POI 相对压回大屏观感（箭头/路线/锚点走补偿链不变）
        val dm = context.resources.displayMetrics
        val scaled = dm.widthPixels > 0 && dm.heightPixels > 0
        if (scaled) viewScale = clusterViewScale(dm.widthPixels, dm.heightPixels)
        if (scaled) {
            view.pivotX = 0f
            view.pivotY = 0f
            view.scaleX = viewScale
            view.scaleY = viewScale
        }
        // 取景中心下移：车头朝上时多看前方（引擎像素 API，GL 表面 = 屏 / viewScale）
        if (scaled) {
            map.setPointToCenter(
                (dm.widthPixels / 2 / viewScale).toInt(),
                (dm.heightPixels * CAR_ANCHOR_Y_FRAC / viewScale).toInt()
            )
        }
        root.addView(
            view,
            FrameLayout.LayoutParams(
                if (scaled) (dm.widthPixels / viewScale).toInt() else -1,
                if (scaled) (dm.heightPixels / viewScale).toInt() else -1
            )
        )
        Log.i(TAG, "cluster viewScale=$viewScale (${dm.widthPixels}x${dm.heightPixels})")
        scope.launch {
            NaviSession.routePoints.collect {
                runCatching { redrawRoute() }
                    .onFailure { Log.e(TAG, "cluster redrawRoute failed", it) }
            }
        }
        applyMapDayNight()
        scope.launch { CarMapControl.carDarkMode.collect { applyMapDayNight() } }
        scope.launch { CarMapControl.dayNightTick.collect { applyMapDayNight() } }
        handler.postDelayed(followTick, FOLLOW_TICK_MS)
    }

    private fun applyMapDayNight() {
        val night = CarMapControl.resolveNight(context)
        runCatching {
            aMap?.mapType = if (night) AMap.MAP_TYPE_NIGHT else AMap.MAP_TYPE_NORMAL
        }.onFailure { Log.w(TAG, "cluster applyMapDayNight failed", it) }
    }

    /** 路线主线 + 终点图钉（flow 驱动；导航结束 routePoints 置 null 自动清除）。 */
    private fun redrawRoute() {
        val a = aMap ?: return
        routePolyline?.remove()
        routePolyline = null
        passedPolyline?.remove()
        passedPolyline = null
        lastBoundary = -1.0
        drawnBoundary = -1.0
        lastProgressAt = 0L
        routePoints = emptyList()
        destMarker?.remove()
        destMarker = null
        if (!NaviSession.isActive) return
        val pts = NaviSession.routePoints.value.orEmpty()
        if (pts.size < 2) return
        routePoints = RouteSmoothing.smoothPoints(pts)
        routeLats = DoubleArray(routePoints.size) { routePoints[it].latitude }
        routeLngs = DoubleArray(routePoints.size) { routePoints[it].longitude }
        val distance = cumulativeMeters(routePoints)
        val totalDistance = distance.last()
        routeRemaining = DoubleArray(distance.size) { totalDistance - distance[it] }
        // 线宽走 GL 表面像素（= 屏上 px / viewScale）：dp 语义屏上恒定；
        // 转角圆滑与主屏同源（RouteSmoothing）
        val density = context.resources.displayMetrics.density
        routePolyline = runCatching {
            a.addPolyline(
                PolylineOptions()
                    .addAll(routePoints)
                    .width(ROUTE_WIDTH_DP * density / viewScale)
                    .color(ROUTE_COLOR).zIndex(10f)
                    .lineJoinType(PolylineOptions.LineJoinType.LineJoinRound)
                    .lineCapType(PolylineOptions.LineCapType.LineCapRound)
            )
        }.onFailure { Log.e(TAG, "cluster route polyline add failed", it) }.getOrNull()
        destMarker = runCatching {
            a.addMarker(
                MarkerOptions().position(pts.last()).icon(pinIcon)
                    .anchor(0.5f, 1f).zIndex(30f)
            )
        }.getOrNull()
        Log.i(TAG, "cluster route drawn: ${pts.size} points")
    }

    /** Project the instrument arrow onto the same smoothed geometry as the blue line. */
    private fun updatePassedRoute(map: AMap, fix: LatLng) {
        if (routePoints.size < 2) return
        val now = SystemClock.elapsedRealtime()
        val dt = if (lastProgressAt == 0L) 0.0 else (now - lastProgressAt) / 1000.0
        lastProgressAt = now
        val projection = projectOnRoute(
            routeLats, routeLngs, routeRemaining, fix.latitude, fix.longitude, lastBoundary,
        ) ?: return
        if (projection.second > GRAY_PROJ_MAX_OFFSET_M) return
        lastBoundary = ratchetBoundary(lastBoundary, projection.first, dt)
        if (drawnBoundary >= 0 && drawnBoundary - lastBoundary < 1.0) return
        val points = passedRoutePoints(routePoints, routeRemaining, lastBoundary)
        if (points.size < 2) return
        val line = passedPolyline
        if (line == null) {
            passedPolyline = map.addPolyline(
                PolylineOptions().addAll(points).color(PASSED_ROUTE_COLOR).zIndex(12f)
                    .width(ROUTE_WIDTH_DP * context.resources.displayMetrics.density / viewScale)
                    .lineJoinType(PolylineOptions.LineJoinType.LineJoinRound)
                    .lineCapType(PolylineOptions.LineCapType.LineCapRound)
            ) ?: return
            Log.i(TAG, "cluster passed route drawn: ${points.size} points")
        } else {
            line.setPoints(points)
        }
        drawnBoundary = lastBoundary
    }

    /** 一拍跟随：解车位/航向/缩放 → 相机（车头向上）+ 箭头。 */
    private fun followOnce() {
        val map = aMap ?: return
        if (!mapLoaded || !rendering) return
        val navi = NaviSession.isActive
        val cruise = CruiseSession.isActive
        val loc = when {
            navi -> NaviSession.location.value
            cruise -> CruiseSession.currentLocation()
            else -> null
        }
        val fix = loc?.coord?.let { LatLng(it.latitude, it.longitude) }
            ?: lastFix?.let { LatLng(it.latitude, it.longitude) }
            ?: return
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
        // 目标整体回退一级半：正上 2D 一瞥要更宽的上下文
        val target = (if (navi || cruise)
            AutoZoom.target(speedKmh, maneuverRemain, AutoZoom.GEAR_DIVE[gear])
        else IDLE_ZOOM) -
            CLUSTER_ZOOM_BACK
        val zoom = if (now < manualZoomUntilMs) manualZoomTarget
            else AutoZoom.approach(map.cameraPosition.zoom, target)
        diag(navi, cruise, map, fix, loc != null)
        map.moveCamera(
            CameraUpdateFactory.newCameraPosition(
                CameraPosition(fix, zoom, CLUSTER_TILT, lastBearing)
            )
        )
        if (navi && loc?.coord != null) updatePassedRoute(map, fix)
        updateArrow(map, fix.latitude, fix.longitude, lastBearing, lastBearing)
        if (firstFollowPending) {
            firstFollowPending = false
            Log.i(TAG, "cluster first follow update after ${SystemClock.elapsedRealtime() - surfaceAttachedAt}ms " +
                "(warm=$warmSurface navi=$navi route=${routePolyline != null})")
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
        routePolyline = null
        passedPolyline = null
        destMarker = null
        arrowMarker = null
        // 离屏绝不 onDestroy（引擎重建极慢）：仅暂停渲染
        runCatching { mapView?.onPause() }
        mapView = null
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
        runCatching { mapView?.onPause() }
        Log.i(TAG, "cluster map rendering paused")
    }

    fun resumeRendering() {
        if (rendering) return
        rendering = true
        runCatching { mapView?.onResume() }
        Log.i(TAG, "cluster map rendering resumed")
    }
}
