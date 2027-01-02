package com.amapilot.auto

import kotlin.math.roundToInt

import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.amap.api.maps.CameraUpdate
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.MapView
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.BitmapDescriptorFactory
import com.amap.api.maps.model.CameraPosition
import com.amap.api.maps.model.LatLngBounds
import com.amap.api.maps.model.Marker
import com.amap.api.maps.model.MarkerOptions
import com.amap.api.maps.model.MyLocationStyle
import com.amap.api.maps.model.Polyline
import com.amap.api.maps.model.PolylineOptions
import com.amapilot.map.DrivingLocation
import com.amapilot.map.carAwareGpsSource
import com.amapilot.map.observeIndoorBuilding
import com.amapilot.navigation.IndoorFixSession
import com.amapilot.navigation.ActiveDrivePreview
import com.amapilot.navigation.PlannedRoute
import com.amapilot.navigation.matches
import com.amapilot.navigation.AutoZoom
import com.amapilot.navigation.RouteEdge
import com.amapilot.navigation.RouteRoad
import com.amapilot.navigation.NaviSession
import com.amapilot.navigation.maneuverRemainMeters
import com.amapilot.navigation.RouteSmoothing
import com.amapilot.navigation.SDK_CAMERA_SETTLE_MS
import com.amapilot.navigation.SDK_ZOOM_TARGET_DWELL_MS
import com.amapilot.navigation.USER_CAM_IDLE_MS
import com.amapilot.navigation.sdk.createCarSdkNaviView
import com.amapilot.navigation.sdk.applyNavigationMapStyle
import com.amapilot.navigation.sdk.fixedSdkMapDensity
import com.amapilot.navigation.sdk.disableSdkNavigationLabels
import com.amapilot.navigation.sdk.disableSdkTrafficLights
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

// 车锚点比例修正增益（每帧消化的相对误差比例）：前馈逆投影已精确，修正只吸收
// 残差——慢速（~1.5s 收敛）保证 zoom 推拉期间不追踪、不抖；勿超 0.3。
private const val ANCHOR_SERVO_GAIN = 0.2f

// 相机前推偏移（**恒定屏高分数 + 逆投影前馈**，2026-12 定稿）：车恒在取景中心
// 下方 0.20 屏高（屏高 70% 位置，基线下移定稿）——车位置是驾驶空间参照，
// **zoom 缩放/俯仰上抬/机动拉近，一切相机变化都不动它**：前推米数每帧由
// fromScreenLocation(相机中心下方 aheadPx 处) 直接求出（zoom/tilt 不变的帧零误差，
// zoom 变化帧按 2^Δzoom 外推），[anchorCorr] 慢速比例修正只吸收残差（根因 =
// 相机绕 target 做 tilt 旋转、车箭头不在枢轴上，旧硬编码系数不含 tilt → 真车
// 调试观察到的「位置与倾角关联」）。分数基准跨分辨率形态恒定（绝对 px 只在
// 800×400 标定成立）。档位确认单一来源 =
// [com.amapilot.navigation.AutoZoom.GearBox]（dwell 稳定确认防速度噪声蠕动）。
// 取景中心避让（mapCenterY）按 [aheadPx]（分数×屏高）计算：车横向与底部卡片
// 不重叠（信息卡 x<360 / 车速环 x>640，车 x≈中心）。

/** 全览/选路做边界拟合时，在可见区内缩之外再加的留白（px）。 */
private const val OVERVIEW_PADDING = 80

/** 全览行驶中自动重取景阈值：剩余里程降到上次取景的该比例以下即重取景（半程一跳）。 */
private const val OVERVIEW_REFIT_FRAC = 0.5
private const val ROUTE_SEL_PADDING_DP = 48
private const val ROUTE_SEL_LANDSCAPE_PADDING_DP = 64

/** 路线颜色（Google 蓝，与手机端 TbtScreen 一致）。 */
private val ROUTE_COLOR = android.graphics.Color.rgb(0x1A, 0x73, 0xE8)

// ── 速度自适应缩放（低速放大看细节、高速缩小看前路；平滑逼近防跳变） ──
// 目标曲线与平滑参数单一来源 = [com.amapilot.navigation.AutoZoom]
// 每帧航向逼近步长（度；时间归一 = 1s 最多 32°）：低于城市弯道角速度会弯中落后。
private const val BEARING_STEP = 8f
// 稳态跟随相机 glide 时长 = **帧周期**（250ms）：每拍动画走完即被下一拍接续；
// 长于帧周期会在减速曲线中途重启 = 速度脉动。可用 amapilot_follow_anim_ms 覆盖。
private const val FOLLOW_ANIM_MS = 250L
private const val SDK_INITIAL_LOCK_DELAY_MS = 1_500L
private const val SDK_VIEWPORT_SETTLE_MS = 750L
private const val SDK_ANCHOR_UPDATE_MIN_PX = 8
private val TRANSPARENT_CAR_BITMAP = android.graphics.Bitmap.createBitmap(
    16, 16, android.graphics.Bitmap.Config.ARGB_8888
)
// SDK 跟随健康探针：锁车失效（引擎内部状态丢失等未建摸路径——v0.31.3 实证过
// 外部相机 poke 就能打断 SDK follow，无法穷举全部打断源）表现为车位屏幕坐标
// 持续偏离锁车锚点 = 「箭头脱离镜头独自前移、镜头留在原地」。阈值 150px 远大于
// 锁动画滞后（~10px），持续 5s 才重发锁车（recoverLockCar 幂等），1s 采样一次。
private const val SDK_FOLLOW_PROBE_INTERVAL_MS = 1_000L
private const val SDK_FOLLOW_DIVERGE_PX = 150
private const val SDK_FOLLOW_DIVERGE_MS = 5_000L

// 箭头 marker 引擎侧线性插值时长 = 帧周期（TranslateAnimation + Linear，
// 消 250ms 步进台阶；帧 N 目标 = 帧 N+1 起点）。
private const val ARROW_ANIM_MS = 250L

// ── 路线线宽体系（主信息=蓝线，路况=细彩线辅助）──
private const val ROUTE_WIDTH = 13f      // 蓝色主线（底）
private const val TRAFFIC_WIDTH = 6f     // 路况彩线（叠主线中央）
// 已走灰线（盖住主线+路况）：宽度必须与主线一致（覆盖要求），常量引用保证同步
private const val PASSED_WIDTH = ROUTE_WIDTH
private const val ALT_ROUTE_WIDTH = 11f  // 选路备选线
private const val ALT_HL_WIDTH = 19f     // 选路白描边（两侧各露 4px）

/** 车机 MapView 几何缩放：地名无公开字号 API → 按 1/SCALE 布局后 scaleX/Y=SCALE
 *  （pivot 0,0）；线宽/徽标/像素类相机 API 一律经 [glw]·[/SCALE] 补偿。 */
private const val MAP_VIEW_SCALE = 0.6f

/** 运行时缩放：GL 表面 ≤2048（SurfaceView buffer 上限，超出右侧裁切）→
 *  取 max(0.6, W/2048, H/2048)；像素换算一律用本值。 */
internal var mapViewScale: Float = MAP_VIEW_SCALE
    private set

/** 按表面尺寸计算安全缩放（GL 表面 ≤2048，车机 buffer 上限实测档）。 */
private fun safeMapScale(w: Int, h: Int): Float =
    maxOf(MAP_VIEW_SCALE, w / 2048f, h / 2048f)

/** 屏上设计 dp → GL 表面线宽（密度 × MapView 缩放双补偿）。 */
private fun glw(screenWidth: Float): Float = screenWidth * densityFactor / mapViewScale

/** 灰线重绘的最小边界推进（米）：小于此且 1s 内画过则跳过（setPoints 是整表 JNI 重建）。 */
private const val GRAY_REDRAW_ADVANCE_M = 1.0

/** 路况分段配色（AMap status：1畅通 2缓行 3拥堵 4严重拥堵；未知=与主线同蓝，视觉隐形）。 */
private fun trafficColorFor(status: Int): Int = when (status) {
    1 -> 0xFF00A850.toInt()
    2 -> 0xFFFFB300.toInt()
    3 -> 0xFFE53935.toInt()
    4 -> 0xFFB71C1C.toInt()
    else -> ROUTE_COLOR
}

/** 备选路线灰线（选路模式，半透明银灰适配夜间底图）。 */
private val ALT_ROUTE_COLOR = android.graphics.Color.argb(0xCC, 0x9A, 0xA3, 0xB2)

/** 搜索行（车机 SearchTemplate 结果行/收藏行共用模型；lat/lng 有效 = 可点行）。 */
data class SearchPanelRow(
    val title: String,
    val subtitle: String,
    val lat: Double = 0.0,
    val lng: Double = 0.0,
    /** 原 POI id（历史/收藏同 id 语义对齐用）。 */
    val id: String = "",
)

/** 选路浮动面板一行（overlay 渲染与 handleClick 命中共用；pathId 用于切换）。 */
data class RouteSelOption(
    val pathId: Int,
    val label: String,
    val timeText: String,
    val distText: String,
    val lightsText: String,
    val deltaText: String,
    val tollText: String = "",
)

/**
 * 车机地图自绘（VirtualDisplay 方案）：宿主 [Surface] 作为 VD 合成目标，其上跑高德
 * [MapView]（不经 SurfaceTexture，避免消费端所有权冲突）；相机/手势经本单例中转。
 */
object CarMapControl {
    @Volatile var presentation: CarMapPresentation? = null

    /** 车机会话是否活跃（手机端据此切换为「请使用车机端」辅助态）。 */
    val carSessionActive = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** 车机表面尺寸与可见区（**宿主多窗口/分屏切换时会变**）。Compose State：叠加层
     *  读取即订阅、自动重排，[handleClick] 读同一份值 → 绘制与命中永远一致。 */
    val metrics = androidx.compose.runtime.mutableStateOf(CarScreenMetrics())

    /** 右竖排避让宽度：[setVisibleArea] 经 [CarUiGeometry.learnedRailZone] 学习（只增不减）。 */
    @Volatile
    private var railZone: Int = CarUiGeometry.SELF_RAIL_ZONE_DEFAULT

    // The host reports a single left edge for the rail and trip card together.
    // Remember the rail-only edge from the same split layout before guidance starts.
    private var leadingRailArea: RouteSelectViewport? = null
    private var leftMediaArea: RouteSelectViewport? = null

    /** Wait for this host's viewport before inferring the driving side. */
    fun resetHostDrivingSide() {
        leadingRailArea = null
        leftMediaArea = null
        hostVisibleArea.value = null
        metrics.value = metrics.value.copy(rightHandDrive = false)
    }

    /** 宿主表面尺寸变化（`onSurfaceAvailable` 重派或 VD resize 后）；可见区未给过时按整屏处理。
     *
     *  @return 尺寸是否真的变了（调用方据此决定是否重解相机） */
    fun setSurfaceSize(width: Int, height: Int): Boolean {
        if (width <= 0 || height <= 0) return false
        val cur = metrics.value
        if (cur.width == width && cur.height == height) return false
        leadingRailArea = null
        leftMediaArea = null
        // 保留宿主上次给的可见区内缩（按新尺寸重新夹取），别一 resize 就丢掉副窗口让位
        metrics.value = hostVisibleArea.value?.let { r ->
            CarScreenMetrics.of(
                width, height, r.left, r.top, r.right, r.bottom, railZone,
                rightHandDrive = cur.rightHandDrive,
            )
        } ?: CarScreenMetrics(width, height, railZone = railZone, rightHandDrive = cur.rightHandDrive)
        Log.i(TAG, "car surface ${cur.width}x${cur.height} -> ${width}x${height}")
        return true
    }

    /** 宿主可见区（`onVisibleAreaChanged`）→ 内容区内缩。**必须参与布局**：忽略它会让
     *  卡片左缘插进 chrome、右竖排压在媒体副窗口下（逐边策略见 [CarScreenMetrics.of]）。 */
    internal val hostVisibleArea = androidx.compose.runtime.mutableStateOf<RouteSelectViewport?>(null)

    fun setVisibleArea(left: Int, top: Int, right: Int, bottom: Int) {
        val r = RouteSelectViewport(left, top, right, bottom)
        val cur = metrics.value
        if (right - left < 40 || bottom - top < 40) {
            Log.w(TAG, "ignore degenerate visible area $r")
            return
        }
        val areaChanged = hostVisibleArea.value != r
        hostVisibleArea.value = r
        val leftInset = left - CarScreenMetrics.HOST_BASELINE_INSET
        val rightInset = cur.width - right - CarScreenMetrics.HOST_BASELINE_INSET
        val splitLayout = rightInset >= CarScreenMetrics.RIGHT_INSET_APPLY_MIN
        val browsing = !NaviSession.isActive && routeSelect.value == null
        if (browsing && splitLayout &&
            leftInset in CarUiGeometry.SELF_RAIL_ZONE_DEFAULT..CarScreenMetrics.HOST_CARD_LEFT_MIN
        ) {
            leadingRailArea = r
        }
        // In the mirrored media split, the map starts partway across the surface.
        // Keep that edge through guidance and dock show/hide; it is the trip-card baseline.
        val leftMediaSplit = cur.width > cur.height &&
            left >= cur.width / 4 && right > cur.width - (right - left) / 2 &&
            bottom > cur.height - cur.height / 8
        // A full-width host frame invalidates the split's card baseline, not the
        // driving side. The next navigation rectangle may only exclude the trip card.
        if (left < cur.width / 8 && right > cur.width * 3 / 4) leftMediaArea = null
        // During guidance the trip card can narrow the rectangle from the left too.
        // Infer the host's driver-side layout only from an unambiguous dashboard split.
        val rightHandDrive = if (browsing && searchStatus.value == null) {
            when {
                leftMediaSplit && left < cur.width / 2 -> {
                    leftMediaArea = r
                    true
                }
                cur.width > cur.height && splitLayout && bottom > cur.height * 7 / 8 &&
                    left < cur.width / 4 && right in cur.width / 2..cur.width * 3 / 4 -> false
                else -> cur.rightHandDrive
            }
        } else cur.rightHandDrive
        if (rightHandDrive != cur.rightHandDrive) Log.i(TAG, "host dashboard rightHandDrive=$rightHandDrive")
        val leadingArea = if (rightHandDrive && leftMediaSplit) leftMediaArea
            else leadingRailArea?.takeIf { splitLayout && it.right == right }
        val leadingInset = leadingArea?.let { it.left - CarScreenMetrics.HOST_BASELINE_INSET } ?: 0
        // rail 宽度自学习：右内缩（宿主原始值）落在 rail 区间则采纳较大者
        val prevZone = railZone
        railZone = CarUiGeometry.learnedRailZone(railZone, cur.width - right)
        if (railZone != prevZone) {
            Log.i(TAG, "rail zone learned: $prevZone -> $railZone (right inset ${cur.width - right})")
        }
        val next = CarScreenMetrics.of(
            cur.width, cur.height, left, top, right, bottom, railZone, leadingInset, rightHandDrive,
        )
        if (!areaChanged && next == cur) return
        Log.i(
            TAG, "host visible area $r -> insets L${next.insetLeft} T${next.insetTop} " +
                "R${next.insetRight} B${next.insetBottom} " +
                "(content ${next.contentWidth}x${next.contentHeight} center ${next.centerX},${next.centerY})"
        )
        if (next == cur && routeSelect.value == null) return
        metrics.value = next
        // 取景中心/边界拟合都要跟着可见区走（箭头不能被副窗口盖住）
        presentation?.onViewportChanged()
    }

    /** 由 NavigationScreen 注入：搜索按钮推入宿主 SearchTemplate 屏。 */
    @Volatile var onSearch: (() -> Unit)? = null

    /** 由 NavigationScreen 注入：备选路线（宿主）入口。 */
    @Volatile var onAlternates: (() -> Unit)? = null

    /** 由 NavigationScreen 注入：取消导航（卡片按钮行潜在通道用）。 */
    @Volatile var onCancelNavi: (() -> Unit)? = null

    /** 由 NavigationScreen 注入：全览/回导航视角切换（宿主顶栏文字动作通道）。 */
    @Volatile var onOverview: (() -> Unit)? = null

    /** 由 NavigationScreen 注入：打开选路 pushed 屏（back = pop 回栈下屏）。 */
    @Volatile var onOpenRouteSelect: (() -> Unit)? = null

    /** 由 [CarRouteSelectScreen] 注入：选路收尾（提交/直选/back 退出）后关屏。 */
    @Volatile var onRouteSelectClosed: (() -> Unit)? = null

    /** 车辆昼夜态（宿主经 Configuration uiMode 派发；null = 未连接/未派发）。 */
    val carDarkMode = kotlinx.coroutines.flow.MutableStateFlow<Boolean?>(null)

    /** 昼夜设置变更 tick（设置页切换后全局重应用底图样式）。 */
    val dayNightTick = kotlinx.coroutines.flow.MutableStateFlow(0)

    /**
     * [resolveNight] 的解析结果流（null = 尚未解析）：底图样式与叠加层卡片配色
     * 的**单一昼夜源**——[CarMapDisplay.applyMapDayNight] 每次重算时落点于此，
     * 保证卡片与底图永不同步漂移。
     */
    val resolvedNight = kotlinx.coroutines.flow.MutableStateFlow<Boolean?>(null)

    /** 昼夜解析优先级：设置覆盖（白天/夜间）> 车连时车辆态 > 手机系统 uiMode。 */
    fun resolveNight(context: android.content.Context): Boolean =
        when (com.amapilot.settings.Prefs.dayNightMode(context)) {
            com.amapilot.settings.Prefs.DAY_NIGHT_NIGHT -> true
            com.amapilot.settings.Prefs.DAY_NIGHT_DAY -> false
            else -> carDarkMode.value ?: (
                (context.resources.configuration.uiMode and
                    android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
                    android.content.res.Configuration.UI_MODE_NIGHT_YES
                )
        }

    /** 选路模式状态：null=关闭；列表=浮动面板行（overlay 渲染与命中测试共用）。 */
    val routeSelect = kotlinx.coroutines.flow.MutableStateFlow<List<RouteSelOption>?>(null)

    /** 选路图形缓存：新 Presentation 在 mapLoaded 后据此重绘备选线/徽标（Surface 重建会清覆盖物）。 */
    @Volatile var selPaths: Map<Int, List<LatLng>> = emptyMap()

    /** 用户明确选中的预览路线；空表示三条路线等权展示。 */
    val previewRouteId = kotlinx.coroutines.flow.MutableStateFlow<Int?>(null)

    /** 车机 Surface 附着态（地图/叠加层存活）。 */
    val carConnected = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** 跟随本次算路结果的 SDK 道路属性与绘制快照。 */
    internal var selectionRoads: Map<Int, Map<RouteEdge, RouteRoad>> = emptyMap()
    internal val selectGraphics = kotlinx.coroutines.flow.MutableStateFlow<RouteSelectGraphics?>(null)

    /** 相机变化计数（自绘选路层逐帧重投影触发）。 */
    val cameraTick = kotlinx.coroutines.flow.MutableStateFlow(0L)

    /** 取得本帧投影，换算 MapView 像素到车机表面像素。 */
    internal fun routeProjection(): ((LatLng) -> androidx.compose.ui.geometry.Offset?)? {
        val projection = runCatching { presentation?.aMapForProject()?.projection }.getOrNull()
            ?: return null
        val scale = mapViewScale
        return { point ->
            runCatching {
                val pixel = projection.toScreenLocation(point)
                androidx.compose.ui.geometry.Offset(pixel.x * scale, pixel.y * scale)
            }.getOrNull()
        }
    }

    /** 旋钮/宿主 chip 选中同步高亮：key=自绘按钮标识，对应按钮点亮 600ms。 */
    val actionFlash = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)
    private val flashHandler = android.os.Handler(android.os.Looper.getMainLooper())

    /** 点亮自绘按钮 [key] 600ms（宿主 chip 点击与自绘触摸共用）。 */
    fun flashAction(key: String) {
        android.util.Log.i("CarMapDisplay", "action flash: $key")
        actionFlash.value = key
        flashHandler.removeCallbacksAndMessages(null)
        flashHandler.postDelayed({ actionFlash.value = null }, 600)
    }

    /** 导航前选路模式：routeSelect 行来自算路结果（非导航中引擎备选）。 */
    @Volatile var preNavSelectMode: Boolean = false

    private var confirmPreNavRoute: ((Int) -> Unit)? = null

    /** 导航前选路：先展示全部备选，明确选中后才可确认发起导航。 */
    internal fun openPreNavSelect(
        rows: List<RouteSelOption>,
        paths: Map<Int, List<LatLng>>,
        roads: Map<Int, Map<RouteEdge, RouteRoad>>,
        onConfirm: (Int) -> Unit,
        preparedGraphics: RouteSelectGraphics,
    ) {
        selectionRoads = roads
        confirmPreNavRoute = onConfirm
        preNavSelectMode = true
        previewRouteId.value = null
        routeSelect.value = rows
        // 备选线 + 序号徽标上图。select 早于地图就绪时 enterRouteSelect 会早退，
        // 先落 selPaths 缓存供 mapLoaded 重入
        selPaths = paths
        selectGraphics.value = preparedGraphics
        if (paths.isNotEmpty()) {
            presentation?.enterRouteSelect(paths, rows)
        }
        onOpenRouteSelect?.invoke()
    }

    /** 搜索状态反馈（算路中…/搜索中…）：overlay 顶部 pill；替代旧搜索卡 header。 */
    val searchStatus = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** 设置/清除搜索状态 pill 文本。 */
    fun setSearchStatus(text: String?) {
        searchStatus.value = text
    }

    /** 由 NavigationScreen 注入：收藏列表加载。 */
    @Volatile
    var favoritesLoader: (() -> List<com.amapilot.data.FavoritePlace>)? = null

    /** 由 NavigationScreen 注入：搜索行选中（发起导航或加途经点）。 */
    @Volatile
    var onSearchSelect: ((row: SearchPanelRow, asWaypoint: Boolean) -> Unit)? = null

    /** 收藏原始数据（车机搜索屏默认态快捷行/收藏展开用）。 */
    fun favoritePlaces(): List<com.amapilot.data.FavoritePlace> =
        favoritesLoader?.invoke().orEmpty()

    /** 收藏 → 搜索行（车机 SearchTemplate 屏初始行；宿主键盘输入前的快捷入口）。 */
    fun favoriteRows(): List<SearchPanelRow> =
        favoritesLoader?.invoke().orEmpty().take(8).map { f ->
            SearchPanelRow(
                when (f.kind) {
                    com.amapilot.data.FavoritePlace.Kind.HOME -> "家 · ${f.name}"
                    com.amapilot.data.FavoritePlace.Kind.WORK -> "公司 · ${f.name}"
                    else -> f.name
                },
                f.address, f.lat, f.lng
            )
        }

    /** 完整路线全览中（overlay 显示"返回导航视角"胶囊；空点地图/⌖/再按⛶均返回）。 */
    val overviewActive = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** 相机三态（顶栏/右竖排 toggle 循环：跟随 → 北向上 → 全览）。 */
    enum class CameraMode { FOLLOW, NORTH, OVERVIEW }

    val cameraMode = kotlinx.coroutines.flow.MutableStateFlow(CameraMode.FOLLOW)

    /** 跟随被拖偏/全览暂停（FOLLOW/NORTH 态再点 toggle = 回当前态而非切态）。 */
    val followPaused = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** 全览被用户拖图/缩放偏离标准取景（OVERVIEW 态再点 toggle = 重取景而非切态）。 */
    val overviewPanned = kotlinx.coroutines.flow.MutableStateFlow(false)

    /**
     * 相机 toggle（2026-12 用户定稿，三态统一「先回默认视角」）：当前态被用户
     * 拖偏（拖图/缩放偏离该态标准视角）→ 第一次激活回到该态的标准视角、第二次
     * 激活才切换——跟随 = 斜向车锚点跟随；北向上 = 正北车锚点；全览 = 重取剩余
     * 路线取景。未拖偏 → 循环 跟随→北向上→全览。手机端 FAB 同语义
     * （[com.amapilot.navigation.PhoneDrivingScreen] 相机按钮）。
     */
    fun cycleCameraMode() {
        if (cameraMode.value == CameraMode.OVERVIEW) {
            if (overviewPanned.value) {
                android.util.Log.i("CarMapDisplay", "camera toggle -> refit overview (panned)")
                refitOverview()
                return
            }
        } else if (followPaused.value || presentation?.hasManualZoom() == true) {
            android.util.Log.i(
                "CarMapDisplay",
                "camera toggle -> recenter ${cameraMode.value} (panned)"
            )
            if (cameraMode.value == CameraMode.NORTH) enterNorthUp(relocate = true) else recenter()
            return
        }
        val next = when (cameraMode.value) {
            CameraMode.FOLLOW -> CameraMode.NORTH
            CameraMode.NORTH -> if (NaviSession.isActive) CameraMode.OVERVIEW else CameraMode.FOLLOW
            CameraMode.OVERVIEW -> CameraMode.FOLLOW
        }
        android.util.Log.i("CarMapDisplay", "camera mode -> $next")
        when (next) {
            CameraMode.OVERVIEW -> showOverview()
            CameraMode.FOLLOW -> recenter()
            // 跟随中切北向上 = 仅切模式：位置/zoom 不动，ticker 下一拍 250ms 平滑
            // 转正北（箭头随地图同步渐转）；从全览切入才需要跳回车位（relocate）
            CameraMode.NORTH -> enterNorthUp(relocate = cameraMode.value == CameraMode.OVERVIEW)
        }
    }

    /** 宿主复合行程卡开关。**启用**：数据/✕ 由宿主渲染（旋钮可焦），自绘卡退为按钮行
     *  微档与宿主卡共存；false = 自绘整卡四钮兜底（真车形态不可控，仅保底）。 */
    const val hostTripCard = true

    /** 途经点模式（卡内 📍 钮 / 搜索屏开关行共享；ON 时结果行点击 = 加途经点）。 */
    val waypointMode = kotlinx.coroutines.flow.MutableStateFlow(false)

    /** 卡内 📍 钮：途经点模式切换（与搜索屏开关行同状态）。 */
    fun toggleWaypoint() {
        waypointMode.value = !waypointMode.value
        flashAction("waypoint")
    }

    private var activeDrivePreview: ActiveDrivePreview? = null
    private var independentRoutes: com.amap.api.navi.model.AMapNaviPathGroup? = null
    private var previewJob: kotlinx.coroutines.Job? = null
    internal val routeSelectStatus = kotlinx.coroutines.flow.MutableStateFlow<String?>(null)

    /** Keep current guidance while obtaining candidates for the selection screen. */
    fun toggleRouteSelect(scope: CoroutineScope) {
        if (routeSelect.value != null) {
            exitRouteSelect()
            return
        }
        val snapshot = NaviSession.currentDrivePreview() ?: return
        activeDrivePreview = snapshot
        previewRouteId.value = null
        showDrivePreview(snapshot, null)
        routeSelectStatus.value = "正在查找备选路线…"
        onOpenRouteSelect?.invoke()
        previewJob = scope.launch {
            val group = kotlinx.coroutines.withTimeoutOrNull(15_000L) { NaviSession.previewRoutes(snapshot) }
            if (activeDrivePreview !== snapshot) return@launch
            if (!NaviSession.isCurrentPreview(snapshot)) {
                exitRouteSelect()
                return@launch
            }
            independentRoutes = group
            showDrivePreview(snapshot, group)
            routeSelectStatus.value = if (group == null) "未能获取备选路线" else
                if (routeSelect.value?.size == 1) "暂无其他路线" else null
        }
    }

    private fun showDrivePreview(snapshot: ActiveDrivePreview, group: com.amap.api.navi.model.AMapNaviPathGroup?) {
        val candidates = (0 until (group?.pathCount ?: 0)).mapNotNull { index ->
            val path = group?.getPath(index) ?: return@mapNotNull null
            val route = PlannedRoute(12 + index, path, includeRoads = true)
            route.takeUnless { snapshot.matches(it.points, it.roads, path.steps.orEmpty().map { step -> step.iconType }) }
        }
        val routes = listOf(snapshot.current) + candidates
        val rows = routes.mapIndexed { index, route ->
            RouteSelOption(
                pathId = route.pathId,
                label = if (index == 0) "当前路线" else "路线 ${index + 1}",
                timeText = if (route.durationSeconds > 0) fmtDuration(route.durationSeconds) else "",
                distText = if (route.lengthMeters > 0) com.amapilot.navigation.compactDistanceText(route.lengthMeters) else "",
                tollText = if (index == 0) "" else com.amapilot.navigation.routeTollText(route.tollYuan),
                lightsText = if (route.trafficLights > 0) "${route.trafficLights} 红绿灯" else "",
                deltaText = if (group != null && route.pathId == 12 + group.mainPathIndex) "推荐" else "",
            )
        }
        selectionRoads = routes.associate { it.pathId to if (it.pathId == 0) snapshot.roads else it.roads }
        selPaths = routes.associate { it.pathId to it.points }
        routeSelect.value = rows
        presentation?.enterRouteSelect(selPaths, rows)
        if (group != null) Log.i(TAG, "independent preview ready: active=${snapshot.pathId} " +
            "candidateCount=${group.pathCount} shown=${candidates.map { it.pathId }}")
    }

    /** Engine-initiated reroutes invalidate the snapshot instead of replacing preview rows. */
    internal fun closeObsoleteDrivePreview() {
        activeDrivePreview?.let { if (!NaviSession.isCurrentPreview(it)) exitRouteSelect() }
    }

    /** 只预览该路线，确认前不触发导航或重算。 */
    fun previewRoute(pathId: Int) {
        if (routeSelect.value?.none { it.pathId == pathId } != false) return
        previewRouteId.value = pathId
        Log.i(TAG, "route preview: pathId=$pathId")
    }

    /** 首次激活路线行只预览；再次激活同一行才提交。 */
    fun selectRouteRow(pathId: Int) {
        if (routeSelect.value?.none { it.pathId == pathId } != false) return
        if (previewRouteId.value != pathId) {
            previewRoute(pathId)
            return
        }
        if (preNavSelectMode) {
            val confirm = confirmPreNavRoute ?: return
            exitRouteSelect()
            confirm(pathId)
            return
        } else if (pathId != 0) {
            val snapshot = activeDrivePreview ?: return
            val group = independentRoutes ?: return
            if (!NaviSession.applyRoutePreview(snapshot, group, pathId)) {
                routeSelectStatus.value = "未能切换路线，请返回后重试"
                previewRouteId.value = null
                return
            }
        }
        if (routeSelect.value != null) exitRouteSelect()
    }

    /** 清除预览，关闭选路页并恢复跟随。 */
    fun exitRouteSelect() {
        previewJob?.cancel()
        previewJob = null
        activeDrivePreview = null
        independentRoutes = null
        routeSelectStatus.value = null
        previewRouteId.value = null
        preNavSelectMode = false
        confirmPreNavRoute = null
        routeSelect.value = null
        selPaths = emptyMap()
        selectionRoads = emptyMap()
        selectGraphics.value = null
        presentation?.exitRouteSelect()
        onRouteSelectClosed?.invoke()
    }

    private fun fmtDuration(seconds: Int): String = when {
        seconds >= 3600 -> String.format("%.1f 小时", seconds / 3600.0)
        else -> "${maxOf(1, seconds / 60)} 分钟"
    }

    /** 手机端是否前台（Surface 重挂时据此决定是否恢复车机渲染）。 */
    @Volatile
    var phoneForeground = false
        private set

    /** 手机端前台时暂停车机地图渲染（双引擎串行，避免全局渲染锁争抢）。 */
    fun pauseCarRendering() {
        phoneForeground = true
        presentation?.pauseRendering()
        ClusterMapDisplay.pauseRendering()
    }

    /** 手机端退到后台后恢复车机地图渲染。 */
    fun resumeCarRendering() {
        phoneForeground = false
        presentation?.resumeRendering()
        ClusterMapDisplay.resumeRendering()
    }

    /** 车机表面点击命中：宿主经 `onClick` 派发，坐标是**表面像素**；叠加层几何在
     *  **dp 空间**（[CarScreenMetrics.scaledBy]）→ 事件 ×(160/D) 归一后比较。
     *  例外：[hitRouteLine] 走引擎投影，原值直用。 */
    fun handleClick(x: Int, y: Int) {
        val f = 160f / vdDensityDpi
        val m = metrics.value.scaledBy(f)
        val xd = (x * f).toInt()
        val yd = (y * f).toInt()
        val g = CarUiGeometry
        // 宿主负责侧栏命中；若地图触摸被宿主派发，也仅切换预览。
        if (routeSelect.value != null) {
            presentation?.hitRouteLine(x, y)?.let(::previewRoute)
            return
        }
        // 复合行程卡内嵌按钮行（命中矩形与卡内绘制锚点同源；宿主卡模式 = 微档
        // [选路/途经点/搜索/全览]，自绘卡模式 = Maps 序 [取消/选路/途经点/搜索]）
        if (com.amapilot.navigation.NaviSession.isActive) {
            // 自绘整卡按钮行命中（仅宿主卡关闭的兜底态；Maps 序 取消/选路/途经点/搜索）
            if (!CarMapControl.hostTripCard) {
                val btnY = g.navCardBtnY(m)
                if (yd in btnY..(btnY + g.NAV_BTN_ROW)) {
                    for (i in 0 until g.NAV_BTN_ROW_COUNT) {
                        val bx = g.navCardBtnX(m, i)
                        if (xd in bx..(bx + g.NAV_BTN_ROW)) {
                            Log.i(TAG, "nav card button hit: $i")
                            when (i) {
                                0 -> { flashAction("cancel"); onCancelNavi?.invoke() }
                                1 -> { flashAction("routes"); onAlternates?.invoke() }
                                2 -> toggleWaypoint()
                                3 -> { flashAction("search"); onSearch?.invoke() }
                            }
                            return
                        }
                    }
                }
            }
            // 拖偏态：胶囊命中 = 返回导航视角；地图空点 = 回当前态标准视角
            //（全览空点保持退出全览；跟随/北向上空点 = 各自回正，不切换模式）
            if (followPaused.value) {
                val pillX = g.overviewPillX(m)
                val pillTop = g.overviewPillTop(m)
                if (xd in pillX..(pillX + g.OVERVIEW_PILL_W) &&
                    yd in pillTop..(pillTop + g.OVERVIEW_PILL_H)
                ) {
                    Log.i(TAG, "overview pill hit -> back to navi view")
                    recenter()
                    return
                }
                when (cameraMode.value) {
                    CameraMode.OVERVIEW -> {
                        Log.i(TAG, "overview blank tap -> back to navi view")
                        recenter()
                    }
                    CameraMode.NORTH -> {
                        Log.i(TAG, "blank tap -> recenter north-up")
                        enterNorthUp(relocate = true)
                    }
                    else -> {
                        Log.i(TAG, "blank tap -> recenter")
                        recenter()
                    }
                }
                return
            }
        }
        // 空闲/巡航：自绘搜索胶囊已删（入口 = 宿主 rail 搜索 chip），无自绘命中
    }

    /** 完整路线视图（切换式）：全览中再按 = 返回导航视角。 */
    fun showOverview() {
        if (!NaviSession.isActive || NaviSession.routePoints.value.orEmpty().size < 2) return
        if (overviewActive.value) {
            Log.i(TAG, "CarMapControl.showOverview -> toggle back to navi view")
            recenter()
            return
        }
        Log.i(TAG, "CarMapControl.showOverview")
        presentation?.showOverview()
        overviewActive.value = true
        followPaused.value = true
        overviewPanned.value = false
        cameraMode.value = CameraMode.OVERVIEW
    }

    /** 北向上视角：恢复跟随并按正北 2D 车锚点落位（切态与 NORTH 拖偏回正共用；
     *  与 [recenter] 同构但保持北向上模式，不落回斜向跟随）。
     *  [relocate]=true 直接落位（拖偏回正/闲置回正/空点回正/从全览切入——相机
     *  不在车位需要跳回）；false 仅切模式（跟随中切态：位置/zoom 不动，由
     *  ticker 下一拍 250ms 平滑转正北，箭头随地图同步渐转）。 */
    fun enterNorthUp(relocate: Boolean) {
        Log.i(TAG, "CarMapControl.enterNorthUp relocate=$relocate presentation=${presentation != null}")
        if (routeSelect.value != null) exitRouteSelect()
        overviewActive.value = false
        followPaused.value = false
        overviewPanned.value = false
        cameraMode.value = CameraMode.NORTH
        if (relocate) presentation?.recenterToLast(northUp = true)
        else presentation?.syncSdkCamera()
    }

    /** 无 fix 导航态的 SDK 相机武装重试（地库/隧道启动导航的白屏根因：ticker
     *  无定位不驱动相机，activeFlow 首调又早于 mapLoaded）。幂等——已武装早退；
     *  武装种子在无活定位时回退算路起点，底图+路线立即可见。 */
    fun retrySdkCamera() {
        presentation?.syncSdkCamera()
    }

    /** 全览态回标准取景：重新按剩余路线取景（OVERVIEW 拖偏后 toggle 回正；
     *  模式保持全览，不退出）。 */
    fun refitOverview() {
        Log.i(TAG, "CarMapControl.refitOverview presentation=${presentation != null}")
        overviewPanned.value = false
        presentation?.showOverview()
    }

    /** 定位回正：恢复跟随并回到最近位置（ActionStrip 图标动作调用）。 */
    fun recenter() {
        Log.i(TAG, "CarMapControl.recenter presentation=${presentation != null}")
        if (routeSelect.value != null) exitRouteSelect()
        overviewActive.value = false
        followPaused.value = false
        overviewPanned.value = false
        cameraMode.value = CameraMode.FOLLOW
        presentation?.recenterToLast()
    }

    /** 相机跟随（由屏幕 ticker 250ms 外推帧驱动：3D 航向 + 速度/机动自适应缩放）。 */
    fun moveCamera(
        latitude: Double,
        longitude: Double,
        bearing: Float = 0f,
        speedKmh: Float = 0f,
        /** 距下一机动米数（导航态；巡航省略 = 纯速度曲线）。 */
        maneuverRemainMeters: Float = Float.MAX_VALUE,
        holdHeading: Boolean = false,
        stopped: Boolean = false,
        relocalized: Boolean = false,
    ) {
        presentation?.moveCamera(
            latitude, longitude, bearing, speedKmh, maneuverRemainMeters,
            holdHeading = holdHeading, stopped = stopped, relocalized = relocalized
        )
    }

    /** 宿主手势：拖动（拖偏 = 跟随暂停，FOLLOW 态 toggle 变回正语义）。 */
    fun scrollBy(dx: Float, dy: Float) {
        presentation?.scrollBy(dx, dy)
    }

    /** 宿主手势：缩放（factor>1 放大）。 */
    fun zoomBy(factor: Float) {
        Log.i(TAG, "CarMapControl.zoomBy($factor) presentation=${presentation != null}")
        presentation?.zoomBy(factor)
    }
}

/**
 * 车机地图宿主（**持久化单例**，对齐手机端 MapHolder 模式）：Surface 到来 →
 * [attachSurface] 热换（状态保留）；销毁 → 仅摘除目标 + 暂停渲染，**绝不
 * onDestroy 引擎**（冷重建 4~6s、状态全丢）。真正销毁只经 [destroy]。
 */
class CarMapDisplay(private val context: Context) {

    companion object {
        private var sharedVirtualDisplay: android.hardware.display.VirtualDisplay? = null
        private var sharedPresentation: CarMapPresentation? = null
        private var sharedW = 0
        private var sharedH = 0

        /** 负载门阈值（CPU 利用率 %）与最长等待。 */
        private const val LOAD_GATE_THRESHOLD = 70
        private const val LOAD_GATE_MAX_MS = 20_000L
    }

    private val executor = java.util.concurrent.Executors.newSingleThreadExecutor()
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private class SurfaceRequest(
        val surface: Surface,
        val width: Int,
        val height: Int,
        val hostDpi: Int,
        val receivedAt: Long,
    ) {
        fun elapsedMs(): Long = SystemClock.elapsedRealtime() - receivedAt
    }

    @Volatile
    private var pendingSurface: SurfaceRequest? = null

    @Volatile
    var running = false
        private set

    /** 宿主 Surface 回调只登记目标；VD 在后台准备，窗口仍在主线程挂载。 */
    fun start(carSurface: Surface, width: Int, height: Int, hostDpi: Int) {
        val request = SurfaceRequest(carSurface, width, height, hostDpi, SystemClock.elapsedRealtime())
        pendingSurface = request
        handler.post {
            if (pendingSurface !== request) return@post
            val warm = sharedVirtualDisplay != null && sharedPresentation != null
            Log.i(TAG, "host surface ready ${width}x${height} dpi=$hostDpi valid=${carSurface.isValid} warm=$warm")
            if (warm) {
                attachSurface(carSurface, width, height)
            } else {
                // 真机立即准备 VD；MapView 仍单独错峰挂载。模拟器保留宿主回调保护窗口。
                val delay = if (CarBootPace.isFast(context)) 0L else CarBootPace.startDelayMs(context)
                handler.postDelayed({
                    if (pendingSurface === request) executor.execute { startInternal(request) }
                }, delay)
            }
        }
    }

    /** 热换 Surface：VD 重定向 + 恢复渲染 + 刷新一帧相机/箭头（毫秒级）。 */
    private fun attachSurface(surface: Surface, width: Int, height: Int) {
        val vd = sharedVirtualDisplay ?: return
        if (!surface.isValid) {
            Log.w(TAG, "attach: surface already invalid"); return
        }
        // 宿主多窗口/分屏切换会以新尺寸重新派发 Surface：VD 必须同步 resize，
        // 否则旧的 800x400 内容被合成器拉伸到新表面 = 地图宽度/比例失真
        val sizeChanged = width != sharedW || height != sharedH
        runCatching {
            if (sizeChanged) {
                vd.resize(width, height, vdDensityDpi)
                sharedW = width
                sharedH = height
            }
            vd.setSurface(surface)
        }.onFailure { Log.e(TAG, "surface re-attach failed", it) }
        running = true
        CarMapControl.carSessionActive.value = true
        val metricsChanged = CarMapControl.setSurfaceSize(width, height)
        Log.i(
            TAG, "surface re-attached (persistent map kept" +
                (if (sizeChanged) ", resized to ${width}x${height}" else "") + ")"
        )
        sharedPresentation?.onSurfaceReattached()
        // 尺寸变了（宿主多窗口/分屏切换）：重解相机，箭头重新居中
        if (sizeChanged || metricsChanged) sharedPresentation?.onSurfaceResized()
    }

    /** 负载门：/proc/stat 双采样利用率 < [LOAD_GATE_THRESHOLD] 放行，否则 2s 一拍，
     *  最多 [LOAD_GATE_MAX_MS]（超时仍挂载）。/proc/loadavg 被 SELinux 挡故用利用率。 */
    private fun waitForLoadOrTimeout(request: SurfaceRequest): Boolean {
        val deadline = android.os.SystemClock.elapsedRealtime() + LOAD_GATE_MAX_MS
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            val util = readCpuUtilPercent()
            if (pendingSurface !== request) return false
            if (util < LOAD_GATE_THRESHOLD) {
                Log.i(TAG, "load gate pass: cpu=${util}%")
                return true
            }
            Log.i(TAG, "load gate wait: cpu=${util}%")
            Thread.sleep(2000)
        }
        Log.w(TAG, "load gate timeout (cpu still busy), proceeding")
        return pendingSurface === request
    }

    /** 双采样 /proc/stat 首行求 200ms 窗口 CPU 利用率（0-100）。 */
    private fun readCpuUtilPercent(): Int = runCatching {
        fun snap(): LongArray =
            java.io.File("/proc/stat").readLines().first()
                .split(Regex("\\s+")).drop(1).take(7).map { it.toLong() }.toLongArray()
        val a = snap()
        Thread.sleep(200)
        val b = snap()
        var total = 0L
        var idle = 0L
        for (i in a.indices) {
            total += b[i] - a[i]
            if (i == 3 || i == 4) idle += b[i] - a[i] // idle + iowait
        }
        if (total <= 0) 0 else ((total - idle) * 100 / total).toInt()
    }.getOrDefault(0)

    private fun startInternal(request: SurfaceRequest) {
        if (pendingSurface !== request || !request.surface.isValid) return
        // 后台负载门保留；旧 Surface 在等待期间失效时不再挂窗。
        if (!waitForLoadOrTimeout(request) || !request.surface.isValid) return
        val density = sanitizeDensity(request.hostDpi)
        val dm = context.getSystemService(DisplayManager::class.java) ?: return
        val vd = runCatching {
            dm.createVirtualDisplay(
                "amapilot-car", request.width, request.height, density, request.surface,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_OWN_CONTENT_ONLY,
                null, null
            )
        }.onFailure { Log.e(TAG, "createVirtualDisplay failed", it) }.getOrNull() ?: return
        Log.i(TAG, "virtual display ${vd.display.displayId} created after ${request.elapsedMs()}ms " +
            "(${request.width}x${request.height} dpi=$density)")
        handler.post {
            if (pendingSurface !== request || !request.surface.isValid) {
                vd.release()
                return@post
            }
            vdDensityDpi = density
            CarMapControl.setSurfaceSize(request.width, request.height)
            val presentation = CarMapPresentation(context.applicationContext, vd.display, request.receivedAt)
            runCatching { presentation.show() }.onFailure {
                Log.e(TAG, "presentation show failed", it)
                presentation.dismiss()
                vd.release()
                return@post
            }
            sharedVirtualDisplay = vd
            sharedPresentation = presentation
            sharedW = request.width
            sharedH = request.height
            running = true
        }
    }

    /** 宿主 Surface 销毁（binder 线程）：摘除 VD 目标 + 暂停渲染，地图常驻。 */
    fun stop() {
        pendingSurface = null
        running = false
        // 会话视觉结束：手机端退出"已连接车机"辅助态（地图本体保留）
        CarMapControl.carSessionActive.value = false
        handler.post {
            runCatching { sharedVirtualDisplay?.setSurface(null) }
            sharedPresentation?.onSurfaceDetached()
            Log.i(TAG, "surface detached (map kept alive)")
        }
    }

    /** 进程级收尾（真正销毁引擎；日常 Surface/会话切换绝不走到这里）。 */
    fun destroy() {
        pendingSurface = null
        running = false
        handler.post {
            sharedPresentation?.dismiss()
            sharedPresentation = null
            CarMapControl.presentation = null
            sharedVirtualDisplay?.let { runCatching { it.release() } }
            sharedVirtualDisplay = null
        }
    }
}

private const val TAG = "CarMapDisplay"

/**
 * VirtualDisplay 密度：**跟随宿主上报的 [androidx.car.app.SurfaceContainer.getDpi]**
 * （宿主 chrome 按宿主 dpi 渲染，引擎地名/Compose dp·sp 按 VD 密度渲染，错位 =
 * 全部偏大）；异常值兜底 160。
 * px↔dp 三处边界：① 叠加层 metrics 经 [CarScreenMetrics.scaledBy] ×(160/D) 归一到
 * dp 空间；② 点击命中（[CarMapControl.handleClick]）表面 px ×(160/D) 转 dp 比较
 * （hitRouteLine 例外）；③ 引擎像素类 API（相机/取景/投影）恒表面 px。
 * 线宽/徽标/箭头位图 = dp 语义（设计值 ×[densityFactor] 再 ÷mapViewScale）。
 */
internal var vdDensityDpi: Int = 160
    private set

/** 宿主 dpi → VD 密度（越界/未上报兜底 160 = 旧基准，行为与历史版本一致）。 */
internal fun sanitizeDensity(dpi: Int): Int = if (dpi in 80..640) dpi else 160

/** 遍历视图树，把内部 SurfaceView 的 z-order 全部压回窗口之下（主屏/仪表屏 MapView 共用）。 */
internal fun forceSurfaceBelow(v: android.view.View) {
    if (v is android.view.SurfaceView) {
        runCatching {
            v.setZOrderOnTop(false)
            v.setZOrderMediaOverlay(false)
        }
    }
    if (v is android.view.ViewGroup) {
        for (i in 0 until v.childCount) forceSurfaceBelow(v.getChildAt(i))
    }
}

/** 递归找高德内部 GLSurfaceView 切连续渲染（模拟器 VD 冻帧对策；主屏/仪表屏共用）。 */
internal fun forceContinuousRender(v: android.view.View) {
    if (v is android.opengl.GLSurfaceView) {
        runCatching {
            v.setRenderMode(android.opengl.GLSurfaceView.RENDERMODE_CONTINUOUSLY)
        }.onSuccess {
            Log.i(TAG, "GLSurfaceView -> RENDERMODE_CONTINUOUSLY (emulator VD workaround)")
        }
    }
    if (v is android.view.ViewGroup) {
        for (i in 0 until v.childCount) forceContinuousRender(v.getChildAt(i))
    }
}

/** VD 密度因子：dp → 表面像素（px = dp × D/160；dp = px × 160/D）。 */
internal val densityFactor: Float get() = vdDensityDpi / 160f

// ── 车机冷会话启动分级（见 [CarBootPace]）──
// 长档 = 原 anti-ANR 定档：模拟器/DHU 是转译 + 软渲染 + 宿主回调风暴的最差环境，
// 重活必须错峰避开宿主 5s binder 回调时限；短档 = 真机（宿主在车机侧、渲染在手机
// 端、引擎初始化 <1s），长档在真车上只是纯黑屏时间（~13s → ~2s）。
/** Surface 就绪 → VD/Activity 启动延迟：让宿主先跑完回调风暴。 */
private const val START_DELAY_SLOW_MS = 8_000L
private const val START_DELAY_FAST_MS = 1_200L

/** 冷会话 MapView 延后挂载（错开宿主回调风暴，防主线程排队 ANR）。 */
private const val MAPVIEW_DELAY_SLOW_MS = 3_000L
private const val MAPVIEW_DELAY_FAST_MS = 400L

/** Compose 叠加层挂载延迟（错峰；创建后先挂一次，onMapLoaded 路径幂等兜底）。 */
private const val OVERLAY_DELAY_SLOW_MS = 1_500L
private const val OVERLAY_DELAY_FAST_MS = 500L

/**
 * 车机冷会话启动分级：错峰延迟按设备环境取档——模拟器/DHU 用长档（转译 + 软渲染
 * 须避开宿主 5s 回调时限），真机用短档消黑屏。Settings.Global `amapilot_car_boot_pace`
 * （10s 缓存）可强制：1=短档、2=长档，缺省/0=按设备判定（仿 amapilot_car_tilt 先例）。
 */
internal object CarBootPace {
    private var cachedFast: Boolean = false
    private var checkedAt = 0L

    /** 是否走短档（真机/强制 1）。 */
    fun isFast(context: Context): Boolean {
        val now = android.os.SystemClock.elapsedRealtime()
        if (checkedAt == 0L || now - checkedAt > 10_000L) {
            checkedAt = now
            val prev = cachedFast
            val override = runCatching {
                android.provider.Settings.Global.getInt(
                    context.contentResolver, "amapilot_car_boot_pace", 0
                )
            }.getOrDefault(0)
            cachedFast = when (override) {
                1 -> true
                2 -> false
                else -> !CarRouteStarter.isEmulatorDevice()
            }
            if (cachedFast != prev) {
                android.util.Log.i(
                    TAG, "car boot pace -> ${if (cachedFast) "fast" else "slow"} " +
                        "(override=$override)"
                )
            }
        }
        return cachedFast
    }

    fun startDelayMs(context: Context): Long =
        if (isFast(context)) START_DELAY_FAST_MS else START_DELAY_SLOW_MS

    fun mapviewDelayMs(context: Context): Long =
        if (isFast(context)) MAPVIEW_DELAY_FAST_MS else MAPVIEW_DELAY_SLOW_MS

    fun overlayDelayMs(context: Context): Long =
        if (isFast(context)) OVERLAY_DELAY_FAST_MS else OVERLAY_DELAY_SLOW_MS
}

/** Debug-only opt-in for the archived MapView base with a transparent SDK route overlay. */
internal object DualMapOverlayExperiment {
    fun enabled(context: Context): Boolean {
        val debuggable = (context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return false
        return runCatching {
            android.provider.Settings.Global.getInt(
                context.contentResolver, "amapilot_car_dual_map_overlay", 0
            ) == 1
        }.getOrDefault(false)
    }
}

/**
 * 车机地图 Presentation：显示在以宿主 Surface 为目标的 VirtualDisplay 上；高德
 * [MapView] + 系统 GPS 定位源，相机跟随/手势经 [CarMapControl] 中转。
 */

class CarMapPresentation(
    outerContext: Context,
    display: android.view.Display,
    private val surfaceReceivedAt: Long,
) :
    android.app.Presentation(outerContext, display),
    androidx.lifecycle.LifecycleOwner,
    androidx.savedstate.SavedStateRegistryOwner {

    /** Presentation 视图树无生命周期宿主——Compose 需要手动注入。 */
    private val lifecycleRegistry = androidx.lifecycle.LifecycleRegistry(this)
    private val savedStateRegistryController =
        androidx.savedstate.SavedStateRegistryController.create(this)

    override val lifecycle: androidx.lifecycle.Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: androidx.savedstate.SavedStateRegistry
        get() = savedStateRegistryController.savedStateRegistry

    private var mapView: MapView? = null
    private var sdkNaviView: com.amap.api.navi.AMapNaviView? = null
    private var dualMapOverlayView: com.amap.api.navi.AMapNaviView? = null
    private var dualMapOverlaySyncAtMs = 0L
    private var sdkMapPoll: Runnable? = null
    private var sdkCameraMode: CarMapControl.CameraMode? = null
    private var sdkCameraModeChangedAtMs = 0L
    private var sdkNavigationStartedAtMs = 0L
    private var sdkViewportChangedAtMs = 0L
    private var pendingSdkZoom: Float? = null
    private var pendingSdkZoomSinceMs = 0L
    private var sdkFollowProbeAtMs = 0L
    private var sdkFollowDivergeSinceMs = 0L
    /** 地库/隧道无 fix 窗口的占位车标（引擎定位流到达即移除，SDK 真车标接管）。 */
    private var pendingCarMarker: Marker? = null

    /** SDK 视图（mapViewScale=1）上的箭头图标：与 SDK 车标 setCarBitmap 同尺寸。
     *  [arrowIcon] 是 idle MapView 的 0.6 缩放补偿版，用在 SDK 视图会显大。 */
    private val sdkArrowIcon by lazy { com.amapilot.navigation.arrowDescriptor(context) }
    private var indoorMap: CarIndoorMap? = null
    private var indoorVisible = false
    private var indoorBuildingId: String? = null

    /** Ends the indoor display session so the next building starts with no retained floor. */
    private fun clearIndoorDisplay() {
        if (!indoorVisible && indoorMap == null) return
        indoorMap?.destroy()
        indoorMap = null
        indoorBuildingId = null
        indoorVisible = false
        sdkNaviView?.visibility = android.view.View.VISIBLE
        if (rendering) sdkNaviView?.onResume()
        sdkCameraMode = null
        syncSdkCamera()
        Log.i(TAG, "indoor exit: old building and floor cleared; SDK renderer restored")
    }
    private var appliedSdkZoom: Float? = null

    /** SDK owns navigation camera updates, while the ticker retains live position bookkeeping. */
    fun syncSdkCamera(force: Boolean = false) {
        val view = sdkNaviView ?: return
        // AMapNaviView.map may exist before its first rendered map frame. Starting the SDK lock
        // during that interval races onMapLoaded/engine's first navigation fix and can leave the
        // camera behind while the car marker advances. The navigation ticker retries after ready.
        if (!mapLoaded || !NaviSession.isActive || CarMapControl.routeSelect.value != null) return
        val mode = CarMapControl.cameraMode.value
        if (mode == sdkCameraMode && !force) return
        when (mode) {
            CarMapControl.CameraMode.OVERVIEW -> {
                sdkCameraMode = mode
                showOverview()
            }
            else -> {
                // On navigation entry, activeFlow can arrive before NaviSession has its first
                // location. Do not mark the camera mode synchronized or arm SDK lock without a
                // map and live vehicle fix; the next location tick retries this transition.
                val now = android.os.SystemClock.elapsedRealtime()
                val initialLockDelay = !force && sdkCameraMode == null &&
                    now - sdkNavigationStartedAtMs < SDK_INITIAL_LOCK_DELAY_MS
                val viewportStillChanging = !force && sdkCameraMode == null &&
                    now - sdkViewportChangedAtMs < SDK_VIEWPORT_SETTLE_MS
                if (initialLockDelay || viewportStillChanging) {
                    Log.d(
                        TAG,
                        "SDK camera mode=$mode waiting for startup layout " +
                            "(nav=${now - sdkNavigationStartedAtMs}ms " +
                            "viewport=${now - sdkViewportChangedAtMs}ms)"
                    )
                    return
                }
                // 地库/隧道启动导航（2026-12-31 真车实录）：引擎无定位，
                // liveFollowFix 三级回退全部落空（freshness 窗口仅 5s），且 ticker
                // 无 fix 不驱动相机 → 相机停在 SDK 默认位 = 白屏，直到露天首定位。
                // 种子回退到算路起点（= 最近可信车位：算路时刚过 60s/精度门控），
                // 底图+路线立即可见；锁武装后由引擎首定位无缝接管（起点≈车位）。
                val liveFix = liveFollowFix()
                val seed = liveFix?.let { LatLng(it.lat, it.lng) }
                    ?: NaviSession.routePoints.value?.firstOrNull()
                    ?: run {
                        Log.d(TAG, "SDK camera mode=$mode waiting for live fix")
                        return
                    }
                val map = view.map ?: run {
                    Log.d(TAG, "SDK camera mode=$mode waiting for map")
                    return
                }
                // Overview framing moves the camera away from the vehicle. Seed it back at
                // (the live fix, or the route origin in a garage) before asking the navigation
                // renderer to resume its lock; otherwise the first lock frame can retain the
                // overview target and leave the car off-screen.
                val northUp = mode == CarMapControl.CameraMode.NORTH
                val guidance = NaviSession.state.value
                val zoom = manualSdkZoomTarget?.takeIf { hasManualZoom() }?.toFloat()
                    ?: autoZoomFor(
                        guidance.speedKmh.toFloat(),
                        guidance.maneuverRemainMeters().toFloat(),
                        com.amapilot.navigation.AutoZoom.GEAR_DIVE[
                            com.amapilot.navigation.AutoZoom.gearForSpeed(guidance.speedKmh.toFloat())
                        ],
                    )
                val options = view.viewOptions
                options.setAutoLockCar(true)
                options.setZoom(zoom.roundToInt().coerceIn(3, 20))
                val metrics = CarMapControl.metrics.value
                val x = CarUiGeometry.sdkAnchorX(metrics, overlayColumnWidth(metrics))
                val y = metrics.top + (metrics.contentHeight * 0.70f).toInt()
                options.setPointToCenter(x.toDouble() / metrics.width, y.toDouble() / metrics.height)
                setCenterPoint(map, x, y)
                lastCenterX = x
                lastCenterY = y
                view.setViewOptions(options)
                view.setNaviMode(if (northUp) com.amap.api.navi.AMapNaviView.NORTH_UP_MODE
                    else com.amap.api.navi.AMapNaviView.CAR_UP_MODE)
                // Seed before restoring the lock so the SDK owns the final camera update.
                // Moving or stopping the camera after recoverLockMode can interrupt follow.
                runCatching {
                    map.stopAnimation()
                    val bearing = if (northUp) 0f else liveFix?.bearing ?: routeDepartureBearing()
                    val tilt = if (northUp) 0f else view.lockTilt.toFloat()
                    map.moveCamera(CameraUpdateFactory.newCameraPosition(
                        CameraPosition(seed, zoom.toFloat(), tilt, bearing)
                    ))
                }.onFailure { Log.w(TAG, "SDK camera reseed failed", it) }
                view.recoverLockMode()
                sdkCameraMode = mode
                sdkCameraModeChangedAtMs = SystemClock.elapsedRealtime()
                appliedSdkZoom = zoom
                pendingSdkZoom = null
                pendingSdkZoomSinceMs = 0L
                // 地库占位车标：SDK 车标只在引擎有定位流时渲染，无 fix 的窗口期用
                // 自绘 marker 在种子位给出「车在此」的低精度显示（自绘时代语义，
                // 位置源同为算路起点）。首 fix 到达由 moveCamera 移除、真车标同帧
                // 接管；模式切换重进本分支时同步位置与朝向（相机 bearing 可能已变）。
                if (liveFix == null) ensurePendingCarMarker(map, seed)
            }
        }
        Log.i(TAG, "SDK camera mode=$mode")
    }

    /** Syncs the transparent SDK route renderer to the archived base-map camera. */
    private fun syncDualMapOverlayCamera(now: Long, force: Boolean = false) {
        val overlay = dualMapOverlayView ?: return
        if (!DualMapOverlayExperiment.enabled(context) || !mapLoaded) return
        if (!force && now - dualMapOverlaySyncAtMs < 250L) return
        val baseMap = mapView?.map ?: return
        val overlayMap = overlay.map ?: return
        dualMapOverlaySyncAtMs = now
        runCatching {
            val cameraSource = if (NaviSession.isActive) overlayMap else baseMap
            val cameraTarget = if (NaviSession.isActive) baseMap else overlayMap
            cameraTarget.moveCamera(CameraUpdateFactory.newCameraPosition(cameraSource.cameraPosition))
        }.onFailure { Log.w(TAG, "dual map camera sync failed", it) }
    }

    /** 地库/隧道无 fix 窗口的占位车标（billboard：屏幕角 = 航向 − cameraBearing，
     *  与 SDK 车标同形态）。朝向取路线首段行进方向——无定位时唯一诚实的方向线索。 */
    private fun ensurePendingCarMarker(
        map: com.amap.api.maps.AMap,
        seed: LatLng,
    ) {
        Log.d(TAG, "ensurePendingCarMarker seed=(${seed.latitude},${seed.longitude}) existing=${pendingCarMarker != null}")
        val camBearing = runCatching { map.cameraPosition?.bearing }.getOrNull() ?: 0f
        val angle = (routeDepartureBearing() - camBearing + 360f) % 360f
        val existing = pendingCarMarker
        if (existing != null) {
            runCatching {
                existing.position = seed
                existing.rotateAngle = angle
            }
            return
        }
        runCatching {
            pendingCarMarker = map.addMarker(
                MarkerOptions().position(seed).icon(sdkArrowIcon)
                    .anchor(0.5f, 0.5f)
                    .zIndex(999f)
                    .rotateAngle(angle)
            )
            Log.i(
                TAG,
                "pending car marker at (${seed.latitude},${seed.longitude}) rot=${angle.toInt()}"
            )
        }.onFailure { Log.w(TAG, "pending car marker failed", it) }
    }

    /** 占位车标清理：首 fix（真车标由 SDK 渲染）/ 停止导航时调用。 */
    private fun removePendingCarMarker() {
        pendingCarMarker?.let { runCatching { it.remove() } }
        pendingCarMarker = null
    }

    /** 路线首段行进方向（度，正北起顺时针）：占位车标的朝向来源。 */
    private fun routeDepartureBearing(): Float {
        val pts = NaviSession.routePoints.value ?: return 0f
        if (pts.size < 2) return 0f
        val from = pts.first()
        val to = pts.drop(1).firstOrNull {
            it.latitude != from.latitude || it.longitude != from.longitude
        } ?: return 0f
        val lat1 = Math.toRadians(from.latitude)
        val lat2 = Math.toRadians(to.latitude)
        val dLng = Math.toRadians(to.longitude - from.longitude)
        val y = kotlin.math.sin(dLng) * kotlin.math.cos(lat2)
        val x = kotlin.math.cos(lat1) * kotlin.math.sin(lat2) -
            kotlin.math.sin(lat1) * kotlin.math.cos(lat2) * kotlin.math.cos(dLng)
        return ((Math.toDegrees(kotlin.math.atan2(y, x)) + 360.0) % 360.0).toFloat()
    }

    /** SDK 跟随健康探针：锁健康时车位屏幕坐标恒在锚点（±锁动画滞后）；箭头脱离
     *  镜头独自前移在此表现为锚点偏差持续增长——超阈值持续 [SDK_FOLLOW_DIVERGE_MS]
     *  判定锁失效，重发锁车自愈（把「镜头留在原地」从不可恢复态变成秒级自愈 + 日志
     *  留痕）。渲染暂停（surface 断开/手机前台）时相机合法冻结，不判；用户拖偏
     *  （followPaused）、全览、选路、进场 settle 窗口同样不判。 */
    private fun sdkFollowHealthProbe(now: Long) {
        if (now - sdkFollowProbeAtMs < SDK_FOLLOW_PROBE_INTERVAL_MS) return
        sdkFollowProbeAtMs = now
        val view = sdkNaviView
        if (view == null || !rendering || !surfaceAttached ||
            sdkCameraMode == null ||
            now - sdkCameraModeChangedAtMs < SDK_CAMERA_SETTLE_MS ||
            CarMapControl.routeSelect.value != null ||
            CarMapControl.cameraMode.value == CarMapControl.CameraMode.OVERVIEW ||
            CarMapControl.followPaused.value ||
            lastLat == 0.0 || lastLng == 0.0
        ) {
            sdkFollowDivergeSinceMs = 0L
            return
        }
        val map = runCatching { view.map }.getOrNull()
        if (map == null) {
            sdkFollowDivergeSinceMs = 0L
            return
        }
        val pt = runCatching {
            map.projection.toScreenLocation(LatLng(lastLat, lastLng))
        }.getOrNull() ?: run {
            sdkFollowDivergeSinceMs = 0L
            return
        }
        val dist = kotlin.math.hypot(
            pt.x * mapViewScale - lastCenterX,
            pt.y * mapViewScale - lastCenterY
        ).toInt()
        if (dist < SDK_FOLLOW_DIVERGE_PX) {
            sdkFollowDivergeSinceMs = 0L
            return
        }
        if (sdkFollowDivergeSinceMs == 0L) {
            sdkFollowDivergeSinceMs = now
            Log.w(TAG, "SDK follow diverged ${dist}px from anchor ($lastCenterX,$lastCenterY)")
            return
        }
        if (now - sdkFollowDivergeSinceMs < SDK_FOLLOW_DIVERGE_MS) return
        Log.w(
            TAG,
            "SDK follow diverged ${dist}px for ${now - sdkFollowDivergeSinceMs}ms -> re-arm car lock"
        )
        sdkFollowDivergeSinceMs = 0L
        runCatching {
            val options = view.viewOptions
            options.setAutoLockCar(true)
            view.setViewOptions(options)
            view.setNaviMode(
                if (CarMapControl.cameraMode.value == CarMapControl.CameraMode.NORTH)
                    com.amap.api.navi.AMapNaviView.NORTH_UP_MODE
                else com.amap.api.navi.AMapNaviView.CAR_UP_MODE
            )
            view.recoverLockMode()
        }.onFailure { Log.w(TAG, "SDK follow re-arm failed", it) }
    }
    private var aMap: com.amap.api.maps.AMap? = null
    private var composeView: androidx.compose.ui.platform.ComposeView? = null
    private var presentationRoot: android.widget.FrameLayout? = null

    /** onMapLoaded 前静默相机/手势（初始化期锁竞争会卡车机模板线程）。 */
    @Volatile
    private var mapLoaded = false

    /** 搜索气泡是否展开（气泡栏；Compose State 驱动重组）。 */
    val searchExpandedState = androidx.compose.runtime.mutableStateOf(false)

    val searchExpanded: Boolean
        get() = searchExpandedState.value

    fun toggleSearch() {
        searchExpandedState.value = !searchExpandedState.value
        if (!searchExpandedState.value) CarSearchRelay.reset()
    }

    private var appliedMapType: Int? = null
    private val logoSize = androidx.compose.runtime.mutableStateOf(
        androidx.compose.ui.unit.IntSize(CarUiGeometry.LOGO_FALLBACK_WIDTH, CarUiGeometry.LOGO_FALLBACK_HEIGHT)
    )

    fun refreshDayNight() {
        appliedMapType = null
        applyMapDayNight()
    }

    /** 用车机解析出的昼夜状态直接更新当前渲染器的底图。 */
    private fun applyMapDayNight() {
        val night = CarMapControl.resolveNight(context)
        CarMapControl.resolvedNight.value = night
        val map = aMap ?: return
        val mapType = when {
            sdkNaviView != null && night -> com.amap.api.maps.AMap.MAP_TYPE_NAVI_NIGHT
            sdkNaviView != null -> com.amap.api.maps.AMap.MAP_TYPE_NAVI
            night -> com.amap.api.maps.AMap.MAP_TYPE_NIGHT
            else -> com.amap.api.maps.AMap.MAP_TYPE_NORMAL
        }
        val view = sdkNaviView
        val style = if (night) com.amap.api.navi.enums.MapStyle.NIGHT
            else com.amap.api.navi.enums.MapStyle.DAY
        val sdkStyleMatches = view == null ||
            (view.viewOptions.mapStyle == style && !view.viewOptions.isAutoNaviViewNightMode)
        if (appliedMapType == mapType && map.mapType == mapType && sdkStyleMatches) return
        runCatching {
            if (view != null) {
                view.applyNavigationMapStyle(night)
            } else {
                map.mapType = mapType
            }
            map.showBuildings(true)
            appliedMapType = mapType
            updateLogoSize()
        }.onFailure { Log.w(TAG, "applyMapDayNight failed", it) }
    }

    /** 标识尺寸是引擎像素，按 MapView 缩放和 VD 密度换成叠加层 dp。 */
    private fun updateLogoSize() {
        val settings = aMap?.uiSettings ?: return
        settings.logoPosition = com.amap.api.maps.AMapOptions.LOGO_POSITION_BOTTOM_LEFT
        val size = settings.logoSize ?: return
        if (size.x <= 0 || size.y <= 0) return
        val scale = mapViewScale * 160f / vdDensityDpi
        logoSize.value = androidx.compose.ui.unit.IntSize(
            kotlin.math.ceil(size.x * scale).toInt(), kotlin.math.ceil(size.y * scale).toInt()
        )
    }

    /** 气泡栏行数据：收藏（家/公司/普通）+ 手机输入的结果。 */
    fun searchRows(): List<CarSearchRow> {
        val rows = mutableListOf<CarSearchRow>()
        CarSearchRelay.results.value.take(4).forEach {
            rows.add(CarSearchRow(it.name, it.address, it.lat, it.lng))
        }
        val favs = com.amapilot.data.FavoriteRepository(context).load()
        favs.take(4).forEach { f ->
            val label = when (f.kind) {
                com.amapilot.data.FavoritePlace.Kind.HOME -> "家 · ${f.name}"
                com.amapilot.data.FavoritePlace.Kind.WORK -> "公司 · ${f.name}"
                else -> f.name
            }
            rows.add(CarSearchRow(label, f.address, f.lat, f.lng))
        }
        return rows
    }

    /** 从气泡栏行发起导航（巡航中先退出巡航）；[name] = 终点展示名（null=未知）。 */
    fun startNavigationFromRow(lat: Double, lng: Double, name: String? = null) {
        if (lat == 0.0 && lng == 0.0) return
        CarRouteStarter.start(context, com.amap.api.maps.model.LatLng(lat, lng), name)
        searchExpandedState.value = false
        CarSearchRelay.reset()
    }

    /** 相机跟随开关：用户拖动后关闭，点定位按钮恢复。 */
    @Volatile
    private var follow = true

    /** 最近一次用户相机手势（拖动/拖偏后缩放）时刻（0=未拖偏）：闲置满
     *  [USER_CAM_IDLE_MS] 自动恢复跟随（见 [resumeFollowIfIdle]）。 */
    private var userCamLastGestureMs = 0L

    /** 用户拖偏态闲置超时 → 自动回正（点回中钮随时回正；全览/选路是显式态，
     *  不参与超时）。2026-12 真车反馈：导航中拖动/缩放后被自动拖回，希望更持久。 */
    private fun resumeFollowIfIdle(now: Long): Boolean {
        if (userCamLastGestureMs == 0L) return false
        if (CarMapControl.cameraMode.value == CarMapControl.CameraMode.OVERVIEW) return false
        if (CarMapControl.routeSelect.value != null) return false
        if (now - userCamLastGestureMs < USER_CAM_IDLE_MS) return false
        Log.i(TAG, "user camera idle ${now - userCamLastGestureMs}ms -> auto recenter")
        // 回当前态的标准视角（北向上拖偏闲置后仍是正北，不降级回斜向跟随）
        if (CarMapControl.cameraMode.value == CarMapControl.CameraMode.NORTH) {
            CarMapControl.enterNorthUp(relocate = true)
        } else {
            CarMapControl.recenter()
        }
        return true
    }

    @Volatile
    private var lastLat = 0.0
    @Volatile
    private var lastLng = 0.0

    /** 按键事件探针：真车旋钮可能以 KeyEvent 进入自有窗口（DHU dpad 走宿主路径，
     *  不代表真旋钮）；收到即日志，供取证后决定是否实现自绘焦点遍历。 */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean {
        android.util.Log.i(
            "CarMapDisplay",
            "KEY probe: code=${event.keyCode} action=${event.action} " +
                "src=${event.source} repeat=${event.repeatCount}"
        )
        return super.dispatchKeyEvent(event)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        savedStateRegistryController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_CREATE)
        lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_START)
        lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_RESUME)
        // 注入视图树生命周期宿主（Presentation 自身不提供，Compose 必需）
        window?.decorView?.let { decor ->
            decor.setViewTreeLifecycleOwner(this)
            decor.setViewTreeSavedStateRegistryOwner(this)
            // 尺寸安全网：宿主未重派 onSurfaceAvailable 就改尺寸时从视图树布局感知
            decor.addOnLayoutChangeListener { _, l, t, r, b, ol, ot, orr, ob ->
                val w = r - l
                val h = b - t
                if (w <= 0 || h <= 0) return@addOnLayoutChangeListener
                if (w == orr - ol && h == ob - ot) return@addOnLayoutChangeListener
                Log.i(TAG, "presentation layout ${orr - ol}x${ob - ot} -> ${w}x${h}")
                if (CarMapControl.setSurfaceSize(w, h)) onSurfaceResized()
            }
        }
        // 先挂空容器：MapView 初始化（引擎 load）是主线程重活，过载时会把宿主回调
        // 排到 5s 时限外 = ANR。延后挂载（[CarBootPace.mapviewDelayMs]）让回调风暴先过
        val root = android.widget.FrameLayout(context)
        presentationRoot = root
        setContentView(root)
        CarMapControl.presentation = this
        CarMapControl.carSessionActive.value = true
        Log.i(
            TAG, "CarMapPresentation created @${System.identityHashCode(this)} " +
                "after ${SystemClock.elapsedRealtime() - surfaceReceivedAt}ms (MapView deferred)"
        )
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (!deferredMapDead) initMapView(savedInstanceState, root)
        }, CarBootPace.mapviewDelayMs(context))
    }

    /** Presentation dismiss 后延迟任务不得再挂 MapView。 */
    private var deferredMapDead = false
    private var surfaceAttached = true

    /** 延后挂载 AMap MapView（主线程重活，错开宿主回调风暴）。 */
    private fun initMapView(
        savedInstanceState: Bundle?,
        root: android.widget.FrameLayout,
    ) {
        val startedAt = SystemClock.elapsedRealtime()
        val initialFix = liveFollowFix()
        val dualMapExperiment = DualMapOverlayExperiment.enabled(context)
        val metrics = CarMapControl.metrics.value
        val view = createCarSdkNaviView(context, transparentRouteOverlay = dualMapExperiment)
        sdkNaviView = view
        mapViewScale = 1f
        if (dualMapExperiment) {
            mountArchivedMapBase(root, savedInstanceState, initialFix, metrics)
            view.pivotX = 0f
            view.pivotY = 0f
            view.scaleX = 1f
            view.scaleY = 1f
            view.setBackgroundColor(android.graphics.Color.TRANSPARENT)
            root.addView(
                view,
                root.childCount,
                android.widget.FrameLayout.LayoutParams(metrics.width, metrics.height)
            )
        } else {
            view.pivotX = 0f
            view.pivotY = 0f
            view.scaleX = mapViewScale
            view.scaleY = mapViewScale
            root.addView(
                view, 0,
                android.widget.FrameLayout.LayoutParams(
                    if (metrics.width > 0) (metrics.width / mapViewScale).toInt() else -1,
                    if (metrics.height > 0) (metrics.height / mapViewScale).toInt() else -1
                )
            )
        }
        // The renderer's map is created asynchronously after the view is attached/resumed.
        view.onCreate(savedInstanceState)
        view.onResume()
        forceSurfaceBelow(view)
        if (dualMapExperiment) {
            dualMapOverlayView = view
            view.alpha = 1f
            view.translationZ = 1f
            Log.w(TAG, "DUAL MAP EXPERIMENT enabled: archived MapView base + transparent SDK route layer")
        }
        if (CarRouteStarter.isEmulatorDevice()) forceContinuousRender(view)
        awaitSdkMap(view, root, metrics, initialFix, startedAt)
    }

    /** Mounts the archived renderer as the lower base layer for the debug experiment. */
    private fun mountArchivedMapBase(
        root: android.widget.FrameLayout,
        savedInstanceState: Bundle?,
        initialFix: FollowFix?,
        metrics: CarScreenMetrics,
    ) {
        val options = com.amap.api.maps.AMapOptions()
            .logoPosition(com.amap.api.maps.AMapOptions.LOGO_POSITION_BOTTOM_RIGHT)
            .mapType(if (CarMapControl.resolveNight(context))
                com.amap.api.maps.AMap.MAP_TYPE_NIGHT else com.amap.api.maps.AMap.MAP_TYPE_NORMAL)
        initialFix?.let { fix ->
            options.camera(CameraPosition(LatLng(fix.lat, fix.lng), 16f, 70f, fix.bearing))
        }
        val base = MapView(context, options)
        mapView = base
        base.onCreate(savedInstanceState)
        forceSurfaceBelow(base)
        if (CarRouteStarter.isEmulatorDevice()) forceContinuousRender(base)
        val baseMap = base.map
        mapViewScale = safeMapScale(metrics.width, metrics.height)
        baseMap.setCustomScreenDensity(fixedSdkMapDensity(context, mapViewScale))
        baseMap.isTrafficEnabled = true
        baseMap.showBuildings(true)
        baseMap.uiSettings.isZoomControlsEnabled = false
        baseMap.uiSettings.isMyLocationButtonEnabled = false
        baseMap.uiSettings.isCompassEnabled = false
        baseMap.uiSettings.isScaleControlsEnabled = false
        forceBaseMapLayerOrder(base)
        root.addView(
            base, 0,
            android.widget.FrameLayout.LayoutParams(
                (metrics.width / mapViewScale).toInt(),
                (metrics.height / mapViewScale).toInt(),
            )
        )
        base.onResume()
        base.pivotX = 0f
        base.pivotY = 0f
        base.scaleX = mapViewScale
        base.scaleY = mapViewScale
        baseMap.setOnCameraChangeListener(object : com.amap.api.maps.AMap.OnCameraChangeListener {
            override fun onCameraChange(position: CameraPosition?) {
                syncDualMapOverlayCamera(SystemClock.elapsedRealtime(), force = true)
                CarMapControl.cameraTick.value++
            }

            override fun onCameraChangeFinish(position: CameraPosition?) {
                syncDualMapOverlayCamera(SystemClock.elapsedRealtime(), force = true)
            }
        })
        Log.w(TAG, "DUAL MAP BASE mounted ${metrics.width}x${metrics.height} scale=$mapViewScale")
    }

    /** Keeps the SDK TextureView above the archived MapView SurfaceView. */
    private fun forceBaseMapLayerOrder(base: MapView) {
        val surfaces = mutableListOf<android.view.SurfaceView>()
        fun collect(view: android.view.View) {
            if (view is android.view.SurfaceView) surfaces += view
            if (view is android.view.ViewGroup) {
                for (index in 0 until view.childCount) collect(view.getChildAt(index))
            }
        }
        collect(base)
        surfaces.forEach { it.setZOrderOnTop(false) }
    }

    /** Waits for AMapNaviView's TextureMapView to publish its AMap instance. */
    private fun awaitSdkMap(
        view: com.amap.api.navi.AMapNaviView,
        root: android.widget.FrameLayout,
        metrics: CarScreenMetrics,
        initialFix: FollowFix?,
        startedAt: Long,
    ) {
        val handler = android.os.Handler(android.os.Looper.getMainLooper())
        val deadline = SystemClock.elapsedRealtime() + 10_000L
        sdkMapPoll?.let(handler::removeCallbacks)
        val poll = object : Runnable {
            override fun run() {
                if (deferredMapDead || sdkNaviView !== view) return
                val map = view.map
                if (map != null) {
                    configureSdkMap(view, map, root, metrics, initialFix, startedAt)
                    return
                }
                if (SystemClock.elapsedRealtime() >= deadline) {
                    Log.e(TAG, "AMapNaviView map did not become available after 10s")
                    return
                }
                handler.postDelayed(this, 100L)
            }
        }
        sdkMapPoll = poll
        handler.post(poll)
    }

    /** Installs map listeners and navigation overlays after the SDK map is ready. */
    private fun configureSdkMap(
        view: com.amap.api.navi.AMapNaviView,
        map: com.amap.api.maps.AMap,
        root: android.widget.FrameLayout,
        metrics: CarScreenMetrics,
        initialFix: FollowFix?,
        startedAt: Long,
    ) {
        // SDK 只在 GL 引擎创建时读取密度，必须在 Surface 挂载前下发。
        // Keep SDK labels and map symbols at a fixed screen size. Camera zoom still
        // scales the road network, while text, traffic lights, and POI markers use
        // this one density for the whole navigation session.
        val mapDensity = fixedSdkMapDensity(context)
        map.setCustomScreenDensity(mapDensity)
        Log.i(TAG, "fixed map element density: ${metrics.width}x${metrics.height} density=$mapDensity")
        aMap = map
        // Disable SDK navigation labels. CarMapOverlay redraws the selected road
        // names and route traffic lights at fixed screen sizes.
        map.disableSdkNavigationLabels()
        applyMapDayNight()
        // 同步渲染暂停态：共享 MapView 可能被上一 Presentation/手机前台暂停留在
        // onPause；新实例 rendering 初值 true 会让 resumeRendering 空跳 = 永久黑屏
        rendering = false
        if (surfaceAttached && !CarMapControl.phoneForeground) resumeRendering() else view.onPause()
        view.setOnCameraChangeListener(object : com.amap.api.maps.AMap.OnCameraChangeListener {
            override fun onCameraChange(p: com.amap.api.maps.model.CameraPosition?) {
                applyMapDayNight()
                CarMapControl.cameraTick.value++
            }

            override fun onCameraChangeFinish(p: com.amap.api.maps.model.CameraPosition?) {
                CarMapControl.cameraTick.value++
            }
        })
        view.setOnMapLoadedListener {
            if (dualMapOverlayView === view) {
                var textureCount = 0
                fun makeTransparent(child: android.view.View) {
                    if (child is android.view.TextureView) {
                        child.isOpaque = false
                        textureCount++
                        child.postDelayed({
                            if (deferredMapDead || dualMapOverlayView !== view) return@postDelayed
                            val bitmap = child.bitmap
                            if (bitmap != null) {
                                var transparentPixels = 0
                                var samples = 0
                                for (y in 0 until bitmap.height step 16) {
                                    for (x in 0 until bitmap.width step 16) {
                                        if (android.graphics.Color.alpha(bitmap.getPixel(x, y)) < 255) {
                                            transparentPixels++
                                        }
                                        samples++
                                    }
                                }
                                Log.i(TAG, "DUAL MAP texture alpha: nonOpaque=$transparentPixels/$samples")
                                bitmap.recycle()
                            }
                        }, 10_000L)
                    } else {
                        child.setBackgroundColor(android.graphics.Color.TRANSPARENT)
                    }
                    if (child is android.view.ViewGroup) {
                        for (index in 0 until child.childCount) makeTransparent(child.getChildAt(index))
                    }
                }
                makeTransparent(view)
                Log.i(TAG, "DUAL MAP transparent textures=$textureCount")
            }
            // AMapNaviView.getMap() can be null before its GL map finishes loading.
            // Arm indoor rendering and listeners only after this callback.
            view.map?.let { loadedMap ->
                runCatching { loadedMap.showIndoorMap(true) }
                runCatching {
                    loadedMap.observeIndoorBuilding { info ->
                        Log.i(
                            TAG,
                            "indoor building activate poiid=${info?.poiid} " +
                                "floors=${info?.floor_names?.contentToString()} " +
                                "indexes=${info?.floor_indexs?.contentToString()} " +
                                "active=${info?.activeFloorIndex}/${info?.activeFloorName}"
                        )
                    }
                }.onFailure { Log.w(TAG, "indoor building listener unavailable", it) }
            }
            updateLogoSize()
            mapLoaded = true
            mapView?.map?.let { baseMap ->
                mapLoaded = true
                applyViewportCenter(CarMapControl.metrics.value)
                liveFollowFix()?.let { fix ->
                    moveCamera(fix.lat, fix.lng, fix.bearing, fix.speedKmh, fix.maneuverRemain)
                }
                baseMap.mapType = if (CarMapControl.resolveNight(context))
                    com.amap.api.maps.AMap.MAP_TYPE_NIGHT else com.amap.api.maps.AMap.MAP_TYPE_NORMAL
            }
            refreshDayNight()
            Log.i(TAG, "AMap engine loaded (car display) after ${SystemClock.elapsedRealtime() - surfaceReceivedAt}ms")
            // 地图就绪即尝试武装 SDK 相机（地库无 fix 时 ticker 不会驱动——
            // activeFlow 首调早于 mapLoaded 的那次早退后就无人重试）
            syncSdkCamera()
            // 取景中心对齐可见区（副窗口态下不是表面中心）
            applyViewportCenter(CarMapControl.metrics.value)
            // 首帧定位：会话位置/系统 lastKnown(GCJ) 兜底，消灭"先北京默认中心再跳回"
            liveFollowFix()?.let { fix ->
                moveCamera(fix.lat, fix.lng, fix.bearing, fix.speedKmh, fix.maneuverRemain)
            }
            syncDualMapOverlayCamera(SystemClock.elapsedRealtime(), force = true)
            redrawRoute()
            // Surface 重建后覆盖物被清：选路仍开着则从控制层缓存重绘备选线/徽标
            CarMapControl.routeSelect.value?.let { rows ->
                // 已算路线由控制层缓存，地图加载后可直接重绘。
                val paths = CarMapControl.selPaths
                if (paths.isNotEmpty()) {
                    enterRouteSelect(paths, rows)
                }
            }
            // 引擎就绪后再挂一次 UI 叠加层（错峰主线程重活，防宿主回调 ANR；延迟按
            // 启动分级，attachOverlay 幂等）
            android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({ attachOverlay() }, CarBootPace.overlayDelayMs(context))
        }
        // 路线/途经点数据流 → 重绘（发起导航/切路线/加途经点/取消 全由 flow 驱动）；
        // 收集器防猝死：裸抛会永久终止 collect（逐次兜底 + 日志）
        scope.launch {
            IndoorFixSession.fix.collectLatest { fix ->
                val ageMs = fix?.let { SystemClock.elapsedRealtime() - it.timestampMs }
                if (fix == null || ageMs == null || ageMs !in 0L..5_000L) {
                    clearIndoorDisplay()
                    return@collectLatest
                }
                runCatching {
                    if (indoorVisible && indoorBuildingId != fix.buildingId) clearIndoorDisplay()
                    indoorBuildingId = fix.buildingId
                    val renderer = indoorMap ?: CarIndoorMap(context, root).also {
                        indoorMap = it
                        forceSurfaceBelow(it.view)
                        if (CarRouteStarter.isEmulatorDevice()) forceContinuousRender(it.view)
                    }
                    if (!indoorVisible) sdkNaviView?.onPause()
                    sdkNaviView?.visibility = android.view.View.INVISIBLE
                    indoorVisible = true
                    renderer.show(fix)
                    if (!rendering) renderer.pause()
                }.onFailure {
                    Log.w(TAG, "indoor renderer failed", it)
                    clearIndoorDisplay()
                }
                // StateFlow does not emit when a provider silently stops. Expire the
                // displayed sample even if no explicit exit event arrives.
                kotlinx.coroutines.delay((5_001L - ageMs).coerceAtLeast(1L))
                clearIndoorDisplay()
            }
        }
        scope.launch {
            NaviSession.routePoints.collect {
                runCatching { redrawRoute() }
                    .onFailure { Log.e(TAG, "redrawRoute failed", it) }
            }
        }
        scope.launch {
            NaviSession.waypoints.collect {
                runCatching { redrawEndpoints() }
                    .onFailure { Log.e(TAG, "redrawEndpoints failed", it) }
            }
        }
        // 当前导航路径变动后，关闭已经过期的途中选路面板。
        scope.launch {
            NaviSession.routePoints.collect { CarMapControl.closeObsoleteDrivePreview() }
        }
        // 底图昼夜：车连跟车辆态，未连回退手机系统；设置页可覆盖（[CarMapControl.resolveNight]）
        scope.launch { CarMapControl.carDarkMode.collect { applyMapDayNight() } }
        scope.launch { CarMapControl.dayNightTick.collect { applyMapDayNight() } }
        // 实时路况层（与手机端 MapScreen/TbtScreen/CruiseScreen 一致）
        runCatching { map.isTrafficEnabled = true }
        // 关闭高德 SDK 自带 UI 控件（缩放/定位/指南针/比例尺），logo 保留（合规）
        runCatching {
            map.uiSettings.isZoomControlsEnabled = false
            map.uiSettings.isMyLocationButtonEnabled = false
            map.uiSettings.isCompassEnabled = false
            map.uiSettings.isScaleControlsEnabled = false
        }
        // Navigation location and marker belong to the SDK renderer. Idle/cruise retain
        // the app's location source until a navigation session takes over.
        scope.launch {
            NaviSession.activeFlow.collect { active ->
                sdkNavigationStartedAtMs = if (active) {
                    SystemClock.elapsedRealtime()
                } else {
                    0L
                }
                sdkCameraMode = null
                sdkFollowDivergeSinceMs = 0L
                sdkFollowProbeAtMs = 0L
                appliedSdkZoom = null
                manualSdkZoomTarget = null
                manualZoomUntilMs = 0L
                sdkNaviView?.viewOptions?.let { options ->
                    options.setNaviArrowVisible(active)
                    options.setCarBitmap(
                        if (active) com.amapilot.navigation.arrowDescriptor(context).bitmap
                        else TRANSPARENT_CAR_BITMAP
                    )
                    options.setAutoDrawRoute(active)
                    sdkNaviView?.setViewOptions(options)
                }
                if (active) {
                    arrowMarker?.isVisible = false
                } else {
                    removePendingCarMarker()
                    clearStoppedSdkRoute(map)
                    arrowMarker = null
                    map.setLocationSource(carAwareGpsSource(context))
                    map.myLocationStyle = MyLocationStyle()
                        .myLocationType(MyLocationStyle.LOCATION_TYPE_SHOW)
                        .myLocationIcon(com.amapilot.navigation.transparentDescriptor(context))
                        .radiusFillColor(android.graphics.Color.TRANSPARENT)
                        .strokeColor(android.graphics.Color.TRANSPARENT)
                    map.isMyLocationEnabled = true
                }
                syncSdkCamera()
            }
        }
        // 空闲态箭头由 SDK 定位层驱动，导航/巡航由 ticker 接管。跳变过滤：陈旧缓存/
        // 网络定位与实时 GPS 交错会 km 级回跳；>300m 且 <10s 丢弃，连丢 3 次放行
        map.setOnMyLocationChangeListener { loc ->
            if (loc != null &&
                surfaceAttached && !NaviSession.isActive &&
                !com.amapilot.navigation.CruiseSession.isActive &&
                System.currentTimeMillis() - loc.time in 0L..5_000L &&
                // 预导航选路态：空闲 GPS 锚定会每 10s 把全览取景拽回车位街道级
                // （打断 refit 动画 = 选路屏无全览/无路线图形）
                CarMapControl.routeSelect.value == null && CarMapControl.searchStatus.value == null
            ) {
                val prev = lastIdleFix
                if (prev != null) {
                    val dt = loc.time - prev.time
                    val dist = prev.distanceTo(loc).toDouble()
                    if (dt in 0..10_000L && dist > 300.0 && idleSkipStreak < 3) {
                        idleSkipStreak++
                        Log.i(
                            TAG, "idle fix skipped: jump ${dist.toInt()}m " +
                                "dt=${dt}ms (stale/network provider)"
                        )
                        return@setOnMyLocationChangeListener
                    }
                }
                idleSkipStreak = 0
                lastIdleFix = loc
                Log.i(
                    TAG, "idle fix: (${loc.latitude}, ${loc.longitude}) " +
                        "bearing=${loc.bearing} speed=${loc.speed}"
                )
                moveCamera(loc.latitude, loc.longitude, loc.bearing)
            }
        }
        if (initialFix == null) map.moveCamera(CameraUpdateFactory.zoomTo(14.5f))

        Log.i(TAG, "AMapNaviView mounted after ${SystemClock.elapsedRealtime() - surfaceReceivedAt}ms " +
            "(init=${SystemClock.elapsedRealtime() - startedAt}ms)")
        updateLogoSize()
        // 叠加层与引擎加载解耦：真机 VD 上 onMapLoaded 可能分钟级才到，门控其上会让
        // 整屏黑到引擎就绪；创建后先挂 overlay（延迟按启动分级），onMapLoaded 路径作
        // 兜底（幂等）
        android.os.Handler(android.os.Looper.getMainLooper())
            .postDelayed({ attachOverlay() }, CarBootPace.overlayDelayMs(context))
    }

    /** 独立于地图加载回调挂载叠加层；延迟任务可安全重复执行。 */
    private fun attachOverlay() {
        if (composeView != null || deferredMapDead) return
        val compose = androidx.compose.ui.platform.ComposeView(context).apply {
            setContent {
                val navi by com.amapilot.navigation.NaviSession.state.collectAsState()
                val cruise by com.amapilot.navigation.CruiseSession.state.collectAsState()
                val lanes by com.amapilot.navigation.NaviSession.lanes.collectAsState()
                // 激活态用专用流：state 流同值合流会让卡片迟到（start/stop 即时发射）
                val naviActive by com.amapilot.navigation.NaviSession.activeFlow.collectAsState()
                val cruiseActive by com.amapilot.navigation.CruiseSession.activeFlow.collectAsState()
                MaterialTheme {
                    CarMapOverlay(
                        navi = navi.takeIf { naviActive },
                        cruise = cruise.takeIf { cruiseActive },
                        lanes = lanes,
                        // Compose State 读取即订阅：宿主改窗口尺寸自动重排。px→dp
                        // 归一（VD 密度对齐）：几何函数输出 dp 空间，与宿主 chrome 同基准
                        metrics = CarMapControl.metrics.value.scaledBy(160f / vdDensityDpi),
                        logoSize = logoSize.value,
                    )
                }
            }
        }
        composeView = compose
        (compose.parent as? android.view.ViewGroup)?.removeView(compose)
        val root = presentationRoot
        if (root == null) {
            composeView = null
        presentationRoot = null
            return
        }
        root.addView(compose, android.widget.FrameLayout.LayoutParams(-1, -1))
        compose.bringToFront()
        compose.translationZ = 10f
        Log.i(TAG, "overlay attached after ${SystemClock.elapsedRealtime() - surfaceReceivedAt}ms")
    }

    /** 投影通道暴露给选路自绘层（CarMapControl.projectToScreen）。 */
    fun aMapForProject(): com.amap.api.maps.AMap? = aMap

    override fun onStop() {
        // Surface 失效/显示切换时 Presentation 自动走 dismiss 流程
        super.onStop()
    }

    override fun onDetachedFromWindow() {
        if (CarMapControl.presentation === this) CarMapControl.presentation = null
        super.onDetachedFromWindow()
    }

    override fun dismiss() {
        panTarget = null
        deferredMapDead = true
        sdkMapPoll?.let { android.os.Handler(android.os.Looper.getMainLooper()).removeCallbacks(it) }
        sdkMapPoll = null
        if (CarMapControl.presentation === this) {
            CarMapControl.presentation = null
            CarMapControl.carSessionActive.value = false
        }
        runCatching {
            lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_STOP)
            lifecycleRegistry.handleLifecycleEvent(androidx.lifecycle.Lifecycle.Event.ON_DESTROY)
            savedStateRegistryController.performSave(android.os.Bundle())
        }
        composeView = null
        presentationRoot = null
        scope.cancel()
        routePolyline = null
        passedPolyline = null
        trafficPolyline = null
        routePts = emptyList()
        routeSegOrig = IntArray(0)
        cumFromEnd = DoubleArray(0)
        routeLats = DoubleArray(0)
        routeLngs = DoubleArray(0)
        lastEffPosCum = -1.0
        destMarker = null
        waypointMarkers = emptyList()
        arrowMarker = null
        altLinePoints = emptyMap()
        // 共享 MapHolder 单例：离屏绝不可 onDestroy（引擎死后下一个 Presentation
        // 拿到死 MapView = 黑屏）——仅暂停渲染，覆盖物由 MapHolder.reset 清
        runCatching { indoorMap?.destroy() }
        indoorMap = null
        runCatching { sdkNaviView?.onPause() }
        sdkNaviView = null
        runCatching { mapView?.onPause() }
        mapView = null
        aMap = null
        Log.i(TAG, "CarMapPresentation dismissed @${System.identityHashCode(this)}")
        super.dismiss()
    }

    /** Clears SDK-owned navigation overlays when the shared renderer returns to idle mode. */
    private fun clearStoppedSdkRoute(map: com.amap.api.maps.AMap) {
        if (sdkNaviView == null) return
        runCatching {
            map.isMyLocationEnabled = false
            map.clear()
            map.isMyLocationEnabled = true
            runCatching { map.showIndoorMap(true) }
            runCatching { map.isTrafficEnabled = true }
            runCatching {
                map.uiSettings.isZoomControlsEnabled = false
                map.uiSettings.isMyLocationButtonEnabled = false
                map.uiSettings.isCompassEnabled = false
                map.uiSettings.isScaleControlsEnabled = false
            }
            map.setOnCameraChangeListener(object : com.amap.api.maps.AMap.OnCameraChangeListener {
                override fun onCameraChange(position: com.amap.api.maps.model.CameraPosition?) {
                    CarMapControl.cameraTick.value++
                }

                override fun onCameraChangeFinish(position: com.amap.api.maps.model.CameraPosition?) {
                    CarMapControl.cameraTick.value++
                }
            })
            applyMapDayNight()
            Log.i(TAG, "stopped SDK route overlays cleared")
        }.onFailure { Log.w(TAG, "failed to clear stopped SDK route overlays", it) }
    }

    // ── 路线绘制 + 3D 跟随相机（对齐手机端 TbtScreen 实现） ──

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var routePolyline: Polyline? = null
    private var destMarker: Marker? = null
    private var waypointMarkers: List<Marker> = emptyList()

    /** 路线线 + 终点/途经点标记（flow 驱动；取消导航后 routePoints 置 null 自动清除）。 */
    private fun redrawRoute() {
        if (sdkNaviView != null) return
        val a = aMap ?: return
        routePolyline?.remove()
        routePolyline = null
        // 转角圆滑（2026-12 真车反馈）：引擎路线在路口只有 1 个顶点 ≈ 路口中心，
        // 描边 join 圆化不了几何硬折角。三层线（蓝主线/路况彩线/灰线）统一用
        // 平滑点集——同几何保持"转角处灰线精确覆盖蓝线"的层叠不变量；灰线投影/
        // 弧长表也随之建在平滑点集上。引擎数据不动（车道判定/外推/选路命中）。
        val original = if (NaviSession.isActive) NaviSession.routePoints.value.orEmpty() else emptyList()
        val smoothed = RouteSmoothing.smooth(original)
        val points = smoothed.points
        routePts = points
        routeSegOrig = smoothed.segOrig
        lastGrayRemain = 0
        lastGrayTickMs = 0L
        lastGrayDrawCum = -1.0
        lastGrayDrawMs = 0L
        grayRemain0 = 0
        grayTotal0 = 0.0
        cumFromEnd = buildCumFromEnd(points)
        routeLats = DoubleArray(points.size) { points[it].latitude }
        routeLngs = DoubleArray(points.size) { points[it].longitude }
        lastEffPosCum = -1.0
        runCatching { passedPolyline?.remove() }
        passedPolyline = null
        runCatching { trafficPolyline?.remove() }
        trafficPolyline = null
        if (points.isNotEmpty()) {
            // 蓝色主线（底，z10）：路线是主信息；加兜底防单次异常杀死收集器
            routePolyline = runCatching {
                a.addPolyline(
                    PolylineOptions().addAll(points).width(glw(ROUTE_WIDTH))
                        .color(ROUTE_COLOR).zIndex(10f)
                        // 圆角连接/端帽：与灰线完全一致（同宽同几何同 join → 转角处灰线精确覆盖蓝线）
                        .lineJoinType(PolylineOptions.LineJoinType.LineJoinRound)
                        .lineCapType(PolylineOptions.LineCapType.LineCapRound)
                )
            }.onFailure { Log.e(TAG, "route polyline add failed", it) }.getOrNull()
            // 路况细彩线（主线中央，z11；辅助信息，未知段同蓝隐形）
            buildTrafficColors()?.let { colors ->
                trafficPolyline = runCatching {
                    a.addPolyline(
                        PolylineOptions().addAll(points).width(glw(TRAFFIC_WIDTH))
                            .zIndex(11f).colorValues(colors)
                            // 圆角连接/端帽：转角不伸出灰线覆盖范围（灰线更宽且同 join）
                            .lineJoinType(PolylineOptions.LineJoinType.LineJoinRound)
                            .lineCapType(PolylineOptions.LineCapType.LineCapRound)
                    )
                }.getOrNull()
            }
        }
        setGuidanceLinesVisible(CarMapControl.routeSelect.value == null)
        Log.i(TAG, "route redrawn: ${points.size} points, active=${NaviSession.isActive}")
        if (!NaviSession.isActive && !CarMapControl.preNavSelectMode) {
            // 导航结束：选路/全览/灰线一并清除。preNavSelectMode 必须豁免——预导航
            // 窗口期 isActive 同样为 false，地图晚加载的 redrawRoute 会清掉刚打开的选路
            altLinePoints = emptyMap()
            if (CarMapControl.routeSelect.value != null) CarMapControl.exitRouteSelect()
            if (CarMapControl.cameraMode.value == CarMapControl.CameraMode.OVERVIEW) {
                CarMapControl.recenter()
            }
        }
        redrawEndpoints()
    }

    private fun redrawEndpoints() {
        if (sdkNaviView != null) return
        val a = aMap ?: return
        destMarker?.remove()
        destMarker = null
        waypointMarkers.forEach { it.remove() }
        waypointMarkers = emptyList()
        if (!NaviSession.isActive) return
        destMarker = NaviSession.destination?.let {
            a.addMarker(
                MarkerOptions().position(it)
                    .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_RED))
                    // 抬到路线线（z10~12）上方，pin 底座不被线盖住
                    .zIndex(30f)
            )
        }
        waypointMarkers = NaviSession.waypoints.value.map { wp ->
            a.addMarker(
                MarkerOptions().position(LatLng(wp.lat, wp.lng))
                    .icon(BitmapDescriptorFactory.defaultMarker(BitmapDescriptorFactory.HUE_AZURE))
                    .zIndex(31f)
            )
        }
    }

    /** 自绘蓝箭头（与手机 TBT/巡航同款 NavigationIcons.arrowDescriptor）。 */
    private var arrowMarker: Marker? = null
    private var passedPolyline: Polyline? = null
    private var routePts: List<LatLng> = emptyList()

    /** 平滑线段 → 原始线段映射（`RouteSmoothing.smooth`；路况配色 link 定位用）。 */
    private var routeSegOrig: IntArray = IntArray(0)
    private var lastGrayRemain = 0
    private var lastGrayTickMs = 0L
    // 灰线重绘节流账本（见 GRAY_REDRAW_ADVANCE_M）：-1 = 尚未画过（必画）
    private var lastGrayDrawCum = -1.0
    private var lastGrayDrawMs = 0L
    // traveled-based 边界基准：首帧锁存（引擎 t=0 remain 比几何总长短 ~300m）
    private var grayRemain0 = 0
    private var grayTotal0 = 0.0
    private var cumFromEnd: DoubleArray = DoubleArray(0)
    // GPS 投影主通道（灰线随进度连续推进；引擎 remain 离散台阶 = "一段一段跳"根因）
    private var routeLats: DoubleArray = DoubleArray(0)
    private var routeLngs: DoubleArray = DoubleArray(0)
    private var lastEffPosCum = -1.0
    private val bearingHist = ArrayDeque<Float>()
    private var lastLoggedBearing = -999f
    private var lastIdleFix: android.location.Location? = null
    private var idleSkipStreak = 0
    private val arrowIcon by lazy {
        // 车机 MapView 几何缩放（mapViewScale=0.6）补偿：位图放大 1/SCALE 保持屏上尺寸
        com.amapilot.navigation.arrowDescriptor(context, densityFactor / mapViewScale)
    }

    private var lastPosTimeMs = 0L
    private var lastCruiseFrameAt = 0L
    /** 首次从导航相机切入巡航时，强制按当前车位重建跟随视角。 */
    private var cruiseCameraActive = false
    private var posSkipStreak = 0
    private var lastSpeedKmh = 0f
    private var lastManeuverRemain = Float.MAX_VALUE
    private var lastStopped = false

    /** 速度档位状态机（dive 分级确认；会话级状态，presentation 私有）。 */
    private val gearBox = com.amapilot.navigation.AutoZoom.GearBox()

    /** 车锚点比例修正系数（慢变，初值 1.0）：前馈逆投影已精确，此处仅吸收
     *  tilt/zoom 交互的一阶残差——增益 0.2/帧、仅稳态窗口更新，不追踪不抖。 */
    private var anchorCorr = 1.0

    /** 车锚点（屏幕 px，[CarUiGeometry.mapCenterY] 避让参数；恒定分数 × **可见区高**，
     *  跨分辨率/跨遮挡形态语义恒定——见 [CarUiGeometry.aheadPx]，勿用表面高）。 */
    private fun aheadPx(m: CarScreenMetrics): Int = CarUiGeometry.aheadPx(m)

    /** 最近解算航向（中值滤波+平滑后）。Surface 重挂后要用它重解相机——传 0 会把
     *  视角甩回正北，箭头朝向跟着错。 */
    private var lastHeading = 0f

    /** 最近一拍已下发相机的目标（稳态短路：全部未变则不重启动画/不动箭头）。 */
    private var issuedTgtLat = 0.0
    private var issuedTgtLng = 0.0
    private var issuedZoom = -99f
    private var issuedBearing = -999f
    private var issuedNorthUp = false
    private var issuedTilt = -1f

    /** 当前巡航箭头坐标，与算路使用同一 GCJ-02 基准；没有新鲜巡航画面则由会话兜底。 */
    internal fun displayedCruisePosition(): LatLng? {
        if (com.amapilot.navigation.CruiseSession.currentLocation() == null ||
            !surfaceAttached || !mapLoaded || !CarMapControl.carSessionActive.value ||
            lastCruiseFrameAt == 0L || SystemClock.elapsedRealtime() - lastCruiseFrameAt > 3_000L
        ) return null
        return arrowMarker?.position
    }

    /** 最近实际绘制的车标；搜索模板暂时收回 Surface 时仍可用。 */
    internal fun recentDisplayedPosition(maxAgeMs: Long): LatLng? {
        if (!mapLoaded || !CarMapControl.carConnected.value || NaviSession.isActive ||
            lastPosTimeMs == 0L || SystemClock.elapsedRealtime() - lastPosTimeMs !in 0L..maxAgeMs
        ) return null
        return arrowMarker?.position
    }

    private var lastLoggedZoom = -99f
    private var lastLoggedTilt = -1f
    private var manualZoomUntilMs = 0L
    private var manualZoomTarget = 0f
    private var manualSdkZoomTarget: Int? = null

    // ── 箭头屏幕位探针账本（`arrow screen:` 日志判读用）──
    private var lastArrowProbeMs = 0L
    private var lastArrowProbeX = Int.MIN_VALUE
    private var lastArrowProbeY = Int.MIN_VALUE

    /**
     * 更新蓝箭头（flat 贴地，随俯仰透视压缩）。AMap flat Marker 的屏幕角 =
     * rotateAngle **+** cameraBearing（加法语义，与文档相反；**勿改回减法**，否则
     * 箭头指向反转）。期望屏幕角 = heading − cameraBearing，故 rotateAngle =
     * heading − 2 × cameraBearing。
     *
     * **cameraBearing 必须传引擎实际值（cam.bearing），勿传下发目标 b**：相机动画
     * 250ms 渐进/被中断（surface 闪断、ticker 断流、模式切换跳变）时目标与实际
     * 脱节，按目标算会让箭头以“相机已到位”的假象渲染——错向可达 2×差值（实测
     * 样本：heading=58、相机停 6°、箭头 308°≈反向）。用实际值则屏显恒等于
     * heading − cam.bearing，箭头任何时刻与地图同步（动画中随地图渐转）。
     */
    private fun updateArrow(
        a: com.amap.api.maps.AMap,
        latitude: Double,
        longitude: Double,
        heading: Float,
        cameraBearing: Float,
        snap: Boolean = false,
    ) {
        if (sdkNaviView != null && NaviSession.isActive) return
        val markerAngle =
            ((heading - 2f * cameraBearing) % 360f + 360f) % 360f
        val pos = LatLng(latitude, longitude)
        val m = arrowMarker
        if (m == null) {
            arrowMarker = a.addMarker(
                MarkerOptions().position(pos).icon(arrowIcon)
                    .anchor(0.5f, 0.5f)
                    .setFlat(true)
                    .rotateAngle(markerAngle)
                    // v11 按 zIndex 排序：路线/路况/灰线 10~12，marker 默认更低会被压住
                    .zIndex(999f)
            )
            return
        }
        if (m.rotateAngle != markerAngle) m.rotateAngle = markerAngle
        if (snap) {
            m.setAnimation(null)
            m.position = pos
            return
        }
        if (m.position == pos) return
        // 位置：引擎侧 **Linear** 插值（marker 可选插值器，animateCamera 不可）。
        // 链式衔接：帧 N 目标即帧 N+1 起点，消 250ms 台阶；异常回退直设。
        runCatching {
            val anim = com.amap.api.maps.model.animation.TranslateAnimation(pos)
            anim.setDuration(ARROW_ANIM_MS)
            anim.setInterpolator(android.view.animation.LinearInterpolator())
            m.setAnimation(anim)
            m.startAnimation()
        }.onFailure {
            m.position = pos
        }
    }

    /** 速度 + 机动距离 + 档位 → 目标缩放：单一来源
     *  [com.amapilot.navigation.AutoZoom.target]（[highwayDive] 查 [GearBox] 当前档）。 */
    private fun autoZoomFor(
        speedKmh: Float,
        maneuverRemainMeters: Float,
        highwayDive: Float = com.amapilot.navigation.AutoZoom.GEAR_DIVE[gearBox.gear],
    ): Float = com.amapilot.navigation.AutoZoom.target(speedKmh, maneuverRemainMeters, highwayDive)

    /** 相机跟随（3D 车头向上；缩放 = 速度/机动自适应，手动缩放后保持 [USER_CAM_IDLE_MS]）。 */
    fun moveCamera(
        latitude: Double,
        longitude: Double,
        bearing: Float = 0f,
        speedKmh: Float = 0f,
        /** 距下一机动米数（导航态；巡航/无机动省略 = 纯速度曲线）。 */
        maneuverRemainMeters: Float = Float.MAX_VALUE,
        /** >0 = 用动画过渡到目标取景（尺寸变化时用；常规跟随为 0 = 瞬移）。 */
        smoothMs: Long = 0L,
        holdHeading: Boolean = false,
        stopped: Boolean = false,
        relocalized: Boolean = false,
    ) {
        // 跳变过滤（全来源）：多 provider 与缓存/网络定位交错会造成 km 级回跳
        // （箭头瞬移 + 航向翻转）；10s 内 >300m 丢弃，连丢 3 次放行真实重定位
        val now = android.os.SystemClock.elapsedRealtime()
        if (!relocalized && lastLat != 0.0 && lastPosTimeMs != 0L) {
            val dt = now - lastPosTimeMs
            val mLat = (latitude - lastLat) * 111_320.0
            val mLng = (longitude - lastLng) * 111_320.0 *
                kotlin.math.cos(Math.toRadians(latitude))
            val dist = kotlin.math.hypot(mLat, mLng)
            if (dt in 0..10_000L && dist > 300.0 && posSkipStreak < 3) {
                posSkipStreak++
                Log.i(TAG, "pos fix skipped: jump ${dist.toInt()}m dt=${dt}ms")
                return
            }
        }
        posSkipStreak = 0
        lastPosTimeMs = now
        lastSpeedKmh = speedKmh
        val justStopped = stopped && !lastStopped
        lastStopped = stopped
        lastManeuverRemain = maneuverRemainMeters
        // 上一次位置（航向兜底用位移推算，须在覆盖前读取）
        val prevLat = lastLat
        val prevLng = lastLng
        lastLat = latitude
        lastLng = longitude
        if (!mapLoaded) return
        val cruiseActive = !NaviSession.isActive &&
            com.amapilot.navigation.CruiseSession.isActive
        if (!cruiseActive) {
            cruiseCameraActive = false
        } else if (!cruiseCameraActive) {
            cruiseCameraActive = true
            // 巡航首帧通常承接导航结束时的停车位置，先按停车态接管相机，
            // 防止 recenterToLast 重新计算低速近景并把箭头压到屏幕边缘。
            lastStopped = true
            follow = true
            panTarget = null
            userCamLastGestureMs = 0L
            anchorCorr = 1.0
            issuedZoom = -99f
            issuedBearing = -999f
            issuedTilt = -1f
            issuedNorthUp = false
            viewportSettleUntilMs = now + FOLLOW_ANIM_MS * 2
            Log.i(TAG, "cruise camera handoff -> recenter current fix")
            recenterToLast()
            return
        }
        if (sdkNaviView != null && NaviSession.isActive) {
            // 首 fix 到达：清占位车标，SDK 真车标随即渲染（同帧交接）
            if (pendingCarMarker != null && latitude != 0.0 && longitude != 0.0) {
                removePendingCarMarker()
                Log.i(TAG, "pending car marker cleared by first fix")
            }
            resumeFollowIfIdle(now)
            if (manualZoomUntilMs != 0L && now >= manualZoomUntilMs) {
                manualZoomUntilMs = 0L
                manualSdkZoomTarget = null
            }
            syncSdkCamera()
            sdkFollowHealthProbe(now)
            val guidance = NaviSession.state.value
            val zoom = autoZoomFor(
                speedKmh,
                guidance.maneuverRemainMeters().toFloat(),
                com.amapilot.navigation.AutoZoom.GEAR_DIVE[gearBox.gear],
            )
            val cameraModeSettled = now - sdkCameraModeChangedAtMs >= SDK_CAMERA_SETTLE_MS
            if (rendering && surfaceAttached && sdkCameraMode != null &&
                CarMapControl.cameraMode.value != CarMapControl.CameraMode.OVERVIEW &&
                CarMapControl.routeSelect.value == null && !CarMapControl.followPaused.value &&
                cameraModeSettled && now >= manualZoomUntilMs
            ) {
                if (zoom != pendingSdkZoom) {
                    pendingSdkZoom = zoom
                    pendingSdkZoomSinceMs = now
                }
                if (zoom != appliedSdkZoom && now - pendingSdkZoomSinceMs >= SDK_ZOOM_TARGET_DWELL_MS) {
                    val sdkZoom = zoom.roundToInt().coerceIn(3, 20)
                    sdkNaviView?.setLockZoom(sdkZoom)
                    appliedSdkZoom = zoom
                    Log.i(
                        TAG,
                        "auto zoom target=$zoom sdk=$sdkZoom speed=$speedKmh " +
                            "step=${guidance.stepIndex} distance=${guidance.stepRemainMeters} stable=true",
                    )
                }
            } else {
                pendingSdkZoom = null
                pendingSdkZoomSinceMs = 0L
            }
            applyViewportCenter(CarMapControl.metrics.value)
            maybeRefitOverview(now)
            syncDualMapOverlayCamera(now)
            return
        }
        val a = aMap ?: return
        lastCruiseFrameAt = if (!NaviSession.isActive && com.amapilot.navigation.CruiseSession.isActive) now else 0L
        // 取景中心跟随 UI 态：窄屏箭头要避开左侧卡片列（内部按 lastCenter 去重）
        applyViewportCenter(CarMapControl.metrics.value)
        val cam = a.cameraPosition
        // 箭头屏幕位探针（箭头锚定稳定性回归判读器）：投影箭头当前位到表面 px。
        // 采样时机 = 下发本帧新动画**之前**——上一拍 250ms 相机/箭头动画已走完，
        // 读到的是渲染稳态位（跟随相机正确时行驶中箭头屏幕位恒定 = 日志静默，
        // 抖动/漂移以 Δ 列暴露）。DHU 2.0 覆盖物渲染不可靠，箭头位回归以此为准。
        arrowMarker?.let { mk ->
            val probeNow = android.os.SystemClock.elapsedRealtime()
            if (probeNow - lastArrowProbeMs >= 250L) {
                lastArrowProbeMs = probeNow
                runCatching {
                    val pt = a.projection.toScreenLocation(mk.position)
                    val sx = (pt.x * mapViewScale).toInt()
                    val sy = (pt.y * mapViewScale).toInt()
                    val first = lastArrowProbeX == Int.MIN_VALUE
                    if (first || kotlin.math.abs(sx - lastArrowProbeX) >= 1 ||
                        kotlin.math.abs(sy - lastArrowProbeY) >= 1
                    ) {
                        Log.i(
                            TAG,
                            "arrow screen: ($sx,$sy)" +
                                (if (first) "" else
                                    " d=(${sx - lastArrowProbeX},${sy - lastArrowProbeY})")
                        )
                        lastArrowProbeX = sx
                        lastArrowProbeY = sy
                    }
                }
            }
        }
        // 航向目标：bearing（2s 中值滤波去尖峰）→ 位移推算（>15m）→ **保持最近解算
        // 航向**（sticky）。兜底勿用 cam.bearing：北向上/全览态为 0，停车后箭头会甩向正北。
        val wantB = if (holdHeading || stopped) {
            bearingHist.clear()
            lastHeading
        } else {
            bearingHist.addLast(bearing)
            // 8 样本 = 2s；再长会让持续转弯滞后。
            while (bearingHist.size > 8) bearingHist.removeFirst()
            val valid = bearingHist.filter { it in 0.1f..359.9f }
            val mLat = (latitude - prevLat) * 111_320.0
            val mLng = (longitude - prevLng) * 111_320.0 *
                kotlin.math.cos(Math.toRadians(latitude))
            when {
                valid.isNotEmpty() -> medianBearing(valid, lastHeading)
                prevLat != 0.0 && kotlin.math.hypot(mLat, mLng) > 15.0 -> {
                    val brg = Math.toDegrees(kotlin.math.atan2(mLng, mLat)).toFloat()
                    (brg + 360f) % 360f
                }
                else -> lastHeading
            }
        }
        lastHeading = wantB
        updatePassedRoute(latitude, longitude)
        // 北向上模式：bearing 恒 0、tilt 0（2D 正北），位置仍跟随
        val northUp = CarMapControl.cameraMode.value == CarMapControl.CameraMode.NORTH
        val selecting = CarMapControl.routeSelect.value != null
        if (!follow && !selecting && resumeFollowIfIdle(now)) return
        if (selecting || !follow) {
            // 北向上视角（全览/选路/手拖压平）：相机 bearing 即当前值；
            // 用户拖偏态闲置超时则回正并落回下方常规跟随
            if (!selecting) maybeRefitOverview(now)
            updateArrow(a, latitude, longitude, wantB, cam.bearing, snap = justStopped)
            return
        }
        // 速度档位推进（dive/锚点分级确认：稳定 dwell 后切档，目标值不随速度噪声抖）
        val gear = gearBox.update(speedKmh, android.os.SystemClock.elapsedRealtime())
        // 缩放：手动保持期用当前值，否则向目标平滑逼近（单一来源 AutoZoom，步长 STEP/4）
        val targetZoom = autoZoomFor(speedKmh, maneuverRemainMeters,
            com.amapilot.navigation.AutoZoom.GEAR_DIVE[gear])
        val zoom = if (now < manualZoomUntilMs) {
            manualZoomTarget
        } else if (stopped) {
            // 停车态保持当前视野。低速目标本身是近景上限，继续逼近会让初始停车画面放大。
            cam.zoom
        } else {
            com.amapilot.navigation.AutoZoom.approach(
                cam.zoom,
                targetZoom,
                com.amapilot.navigation.AutoZoom.STEP / 4f
            )
        }
        // 巡航没有路线约束，路匹配航向可能翻向邻路；大角度也按最短弧平滑过渡。
        val db = shortestBearingDelta(cam.bearing, wantB)
        val cruise = !NaviSession.isActive && com.amapilot.navigation.CruiseSession.isActive
        val b = if (northUp) {
            0f
        } else if (stopped || (!cruise && kotlin.math.abs(db) > 60f)) {
            wantB
        } else {
            (cam.bearing + db.coerceIn(-BEARING_STEP, BEARING_STEP) + 360f) % 360f
        }
        // 俯仰：amapilot_car_tilt 基准 + 低速临近机动的坡道上抬（单一来源 AutoZoom.maneuverLiftTilt，
        // 仪表屏同曲线拉齐）
        val tilt = if (northUp) 0f else
            com.amapilot.navigation.AutoZoom.maneuverLiftTilt(speedKmh, maneuverRemainMeters, carTilt())
        if (kotlin.math.abs(b - lastLoggedBearing) > 8f ||
            kotlin.math.abs(zoom - lastLoggedZoom) > 0.4f ||
            kotlin.math.abs(tilt - lastLoggedTilt) > 1f
        ) {
            lastLoggedBearing = b
            lastLoggedZoom = zoom
            lastLoggedTilt = tilt
            Log.i(TAG, "camera: v=${speedKmh.toInt()}km/h zoom=$zoom tilt=$tilt heading=$b")
        }
        val rad = Math.toRadians(b.toDouble())
        // 车锚点 = 恒定可见区高分数（2026-12 用户定稿：车位置是驾驶参照，zoom 缩放/
        // 俯仰上抬/机动拉近，一切相机变化都不动它）× **可见区高**（可见区 70% 不变量，
        // 勿用表面高——竖屏底部真遮挡下表面基准把锚点沉进媒体卡后面）
        val aheadPx = CarUiGeometry.aheadPx(CarMapControl.metrics.value).toFloat()
        // 从当前相机中心向下测量车锚点，不把拖偏后的离屏车位送进逆投影。
        val positionChanged = latitude != prevLat || longitude != prevLng
        if (stopped && !justStopped && !positionChanged && now >= viewportSettleUntilMs && smoothMs <= 0L &&
            zoom == issuedZoom && tilt == issuedTilt && b == issuedBearing && northUp == issuedNorthUp
        ) {
            // 动画落定后再同步实际朝向；位置不变时不会重启动画。
            updateArrow(a, latitude, longitude, wantB, cam.bearing)
            return
        }
        val mAhead = cameraAheadMeters(a, cam, aheadPx, zoom)
        if (mAhead == null || !mAhead.isFinite()) return
        val settledNow = smoothMs <= 0L &&
            android.os.SystemClock.elapsedRealtime() >= viewportSettleUntilMs
        if (!cruise && !stopped && aheadPx > 0f && lastCenterY >= 0 && settledNow &&
            kotlin.math.abs(cam.zoom - zoom) < 0.02f && kotlin.math.abs(cam.tilt - tilt) < 0.1f &&
            kotlin.math.abs(db) < 1f
        ) {
            // 比例修正（屏幕系误差 → 相对量）：取景中心过渡窗口内不测——center 仍在
            // 280ms 插值中途，过渡量会被误当成锚点误差
            runCatching {
                val carScreenY = a.projection.toScreenLocation(
                    LatLng(latitude, longitude)
                ).y * mapViewScale
                val relErr = ((carScreenY - (lastCenterY + aheadPx)) / aheadPx).toFloat()
                if (kotlin.math.abs(relErr * aheadPx) in 1f..(aheadPx / 3f)) {
                    // 仅学习稳态的小残差；大误差通常是切换姿态或重定位，不进入反馈。
                    val step = (ANCHOR_SERVO_GAIN * relErr).coerceIn(-0.1f, 0.1f)
                    anchorCorr = (anchorCorr * (1.0 - step)).coerceIn(0.5, 1.5)
                }
            }
        }
        val offsetDeg = (if (cruise) mAhead else anchorCorr * mAhead) / 111_320.0
        val aheadLat = latitude + offsetDeg * kotlin.math.cos(rad)
        val aheadLng = longitude +
            offsetDeg / kotlin.math.cos(Math.toRadians(latitude)) * kotlin.math.sin(rad)
        // 稳态短路：目标位/zoom/bearing/朝向/俯仰全未变 = 重复 animateCamera 只空转重启
        val settled = android.os.SystemClock.elapsedRealtime() >= viewportSettleUntilMs
        if (!justStopped && arrowMarker != null && settled && smoothMs <= 0L &&
            kotlin.math.abs(aheadLat - issuedTgtLat) < 1e-7 &&
            kotlin.math.abs(aheadLng - issuedTgtLng) < 1e-7 &&
            kotlin.math.abs(zoom - issuedZoom) < 0.01f &&
            kotlin.math.abs(b - issuedBearing) < 0.05f &&
            northUp == issuedNorthUp &&
            kotlin.math.abs(tilt - issuedTilt) < 0.01f
        ) {
            return
        }
        issuedTgtLat = aheadLat
        issuedTgtLng = aheadLng
        issuedZoom = zoom
        issuedBearing = b
        issuedNorthUp = northUp
        issuedTilt = tilt
        // 跟随态：用引擎实际相机 bearing 解算箭头角（勿用下发目标 b——见 updateArrow
        // KDoc：动画中断/断流时两者脱节，箭头会按“相机已到位”渲染而错向甚至反向）
        val reanchorCruise = cruise &&
            (relocalized || meterBetween(cam.target, LatLng(aheadLat, aheadLng)) > 300.0)
        updateArrow(a, latitude, longitude, wantB, if (reanchorCruise) b else cam.bearing,
            snap = justStopped || reanchorCruise || (stopped && positionChanged))
        val update = CameraUpdateFactory.newCameraPosition(
            CameraPosition(LatLng(aheadLat, aheadLng), zoom, tilt, b)
        )
        // smoothMs>0：尺寸变化后平滑过渡；窗口内的常规跟随帧也走动画（否则下一帧会
        // 打断）。稳态走 FOLLOW_ANIM_MS(=帧周期)，amapilot_follow_anim_ms 可覆盖
        val nowMs = android.os.SystemClock.elapsedRealtime()
        val effectiveSmooth = when {
            smoothMs > 0L -> smoothMs
            nowMs < viewportSettleUntilMs -> CarUiGeometry.RESIZE_ANIM_MS.toLong()
            else -> followAnimMs()
        }
        if (reanchorCruise) {
            // 大幅重定位无需追逐旧镜头；箭头与相机在同一拍落到新位置。
            a.moveCamera(update)
        } else {
            a.animateCamera(update, effectiveSmooth, null)
        }
        syncDualMapOverlayCamera(now)
    }

    /** 地图中心下方的地面距离，按目标缩放换算到下一帧。 */
    private fun cameraAheadMeters(
        map: com.amap.api.maps.AMap, camera: CameraPosition, ahead: Float, zoom: Float,
    ): Double? = runCatching {
        val projection = map.projection
        val center = projection.toScreenLocation(camera.target)
        val anchor = projection.fromScreenLocation(
            android.graphics.Point(center.x, center.y + (ahead / mapViewScale).toInt())
        )
        (meterBetween(camera.target, anchor) * Math.pow(2.0, (camera.zoom - zoom).toDouble()))
            .takeIf { it.isFinite() }
    }.getOrNull()

    private var lastTrafficHash = 0
    private var trafficPolyline: Polyline? = null

    /** 逐段路况色表（未知段=主线蓝，视觉隐形）；无路况数据返回 null。
     *  平滑线段经 [routeSegOrig] 映射回原始线段定位 link（引擎 starts 是原始
     *  坐标索引——色带边界仅在转角内 ≤ 一两个采样点漂移）。 */
    private fun buildTrafficColors(): List<Int>? {
        val traffic = NaviSession.routeTraffic.value
        val starts = NaviSession.routeLinkStarts.value
        if (traffic.isEmpty() || routePts.size < 2 || starts.size < 2 ||
            routeSegOrig.size != routePts.size - 1
        ) return null
        // 每 link 的路况：traffic 段按 linkIndex 升序给出（"自该 link 起 status"）
        val linkStatus = IntArray(starts.size - 1)
        var ti = 0
        var cur = 0
        for (li in linkStatus.indices) {
            while (ti < traffic.size && traffic[ti].linkIndex <= li) {
                cur = traffic[ti].status
                ti++
            }
            linkStatus[li] = cur
        }
        // 平滑线段 → 原始线段 → link（starts 为缩放后坐标起点，末元素=哨兵）
        val colors = ArrayList<Int>(routePts.size - 1)
        var li = 0
        for (i in 0 until routePts.size - 1) {
            while (li + 1 < linkStatus.size && starts[li + 1] <= routeSegOrig[i]) li++
            colors.add(trafficColorFor(linkStatus[li]))
        }
        lastTrafficHash = colors.hashCode()
        return colors
    }

    /** 路况变化检测（1Hz 轻扫；仅哈希变化才重建**细彩线**，主线不动）。 */
    private fun refreshTrafficColorsIfNeeded() {
        if (routePts.size < 2 || !NaviSession.isActive) return
        val colors = buildTrafficColors() ?: return
        if (colors.hashCode() == lastTrafficHash && trafficPolyline != null) return
        val a = aMap ?: return
        Log.i(TAG, "traffic colors refreshed")
        runCatching { trafficPolyline?.remove() }
        trafficPolyline = runCatching {
            a.addPolyline(
                PolylineOptions().addAll(routePts).width(glw(TRAFFIC_WIDTH))
                    .zIndex(11f).colorValues(colors)
            )
        }.getOrNull()
        trafficPolyline?.isVisible = CarMapControl.routeSelect.value == null
    }

    /** 路线各点到终点的弧长（米），与 routePts 同长；弧长切分用。 */
    private fun buildCumFromEnd(pts: List<LatLng>): DoubleArray {
        val n = pts.size
        val arr = DoubleArray(n)
        var acc = 0.0
        for (i in n - 2 downTo 0) {
            val dLat = (pts[i + 1].latitude - pts[i].latitude) * 111_320.0
            val dLng = (pts[i + 1].longitude - pts[i].longitude) * 111_320.0 *
                kotlin.math.cos(Math.toRadians((pts[i].latitude + pts[i + 1].latitude) / 2))
            acc += kotlin.math.hypot(dLat, dLng)
            arr[i] = acc
        }
        return arr
    }

    /**
     * 已走过路段置灰：**GPS 位置窗口化投影 → 弧长边界**（主）+ 引擎剩余里程
     * traveled-based 换算（fallback），统一单调棘轮收尾。
     *
     * 投影沿上一拍边界 ±[GRAY_PROJ_WINDOW_M] 弧长窗口搜索——全局最近点在掉头处
     * 有歧义（会吸到对向段、灰线提前盖住回程）；偏离路线退回引擎 remain。
     */
    private fun updatePassedRoute(latitude: Double, longitude: Double) {
        if (routePts.size < 2 || !NaviSession.isActive) return
        val a = aMap ?: return
        refreshTrafficColorsIfNeeded()
        if (cumFromEnd.size != routePts.size || cumFromEnd[0] <= 0) return
        val now = android.os.SystemClock.elapsedRealtime()
        val dt = if (lastGrayTickMs > 0) (now - lastGrayTickMs) / 1000.0 else 0.0
        lastGrayTickMs = now
        val proj = projectOnRoute(
            routeLats, routeLngs, cumFromEnd, latitude, longitude,
            lastCum = lastEffPosCum
        )
        val raw: Double
        val src: String
        if (proj != null && proj.second <= GRAY_PROJ_MAX_OFFSET_M) {
            raw = proj.first
            src = "proj(off=${proj.second.toInt()}m)"
        } else {
            raw = engineGrayBoundary(dt) ?: return
            src = "engine(remain=${NaviSession.state.value.routeRemainMeters}m)"
        }
        val effPos = ratchetBoundary(lastEffPosCum, raw, dt)
        lastEffPosCum = effPos
        // 节流：棘轮状态已更新，几何重绘推迟到推进 ≥1m 或距上次 ≥1s
        if (lastGrayDrawCum >= 0.0 &&
            lastGrayDrawCum - effPos < GRAY_REDRAW_ADVANCE_M &&
            now - lastGrayDrawMs < 1_000L
        ) return
        lastGrayDrawCum = effPos
        lastGrayDrawMs = now
        // 诊断（实车灰线取证）：边界/来源/总长
        Log.d(
            TAG, "gray effPos=${effPos.toInt()}m src=$src " +
                "total=${cumFromEnd[0].toInt()}m remain0=$grayRemain0"
        )
        val grayPts = passedRoutePoints(routePts, cumFromEnd, effPos)
        if (grayPts.size < 2) return
        val pl = passedPolyline
        if (pl == null) {
            passedPolyline = runCatching {
                a.addPolyline(
                    PolylineOptions().addAll(grayPts).width(glw(PASSED_WIDTH))
                        .color(PASSED_ROUTE_COLOR).zIndex(12f)
                        // 圆角连接/端帽：与主线完全一致（同宽同几何同 join → 精确覆盖）
                        .lineJoinType(PolylineOptions.LineJoinType.LineJoinRound)
                        .lineCapType(PolylineOptions.LineCapType.LineCapRound)
                )
            }.getOrNull()
            passedPolyline?.isVisible = CarMapControl.routeSelect.value == null
        } else {
            // 原地换点（1Hz 连续推进，无 remove+add 闪烁）
            runCatching { pl.setPoints(grayPts) }
        }
    }

    /**
     * 引擎剩余里程 → traveled 边界（投影不可用/偏离路线时的 fallback）。
     *
     * 含路线归属过滤：选路/重算后 1~2s 内引擎仍上报旧路线 remain，消费它会让只减不增
     * 的棘轮把一次性窗口错误永久放大。返回 null = 本拍不可用，调用方跳过。
     */
    private fun engineGrayBoundary(dtSeconds: Double): Double? {
        val st = NaviSession.state.value
        val remain = st.routeRemainMeters
        if (remain <= 0) return null
        val selInternal = NaviSession.selectedInternalPathId
        if (selInternal != 0L && st.remainPathId != 0L && st.remainPathId != selInternal) {
            return null
        }
        if (remain.toDouble() > cumFromEnd[0] + 50.0) {
            Log.w(
                TAG, "gray INCONSISTENT: remain=${remain}m > routeTotal=" +
                    "${cumFromEnd[0].toInt()}m (引擎路线与坐标快照不一致)"
            )
        }
        // 单调棘轮 + 速度帽：remain 只减不增；超物理上限的骤降（毛刺/重算）不锁存
        lastGrayRemain = advanceGrayRemain(lastGrayRemain, remain, dtSeconds)
        val eff = lastGrayRemain
        // traveled-based：首帧锁存 remain0/total0，边界只随已走里程推进——引擎 t=0
        // remain 比几何总长短 ~300m（仅近出发锁存，见 grayBaselineRemain0）
        if (grayRemain0 <= 0) {
            grayRemain0 = grayBaselineRemain0(cumFromEnd[0], eff)
            grayTotal0 = cumFromEnd[0]
        }
        return grayTraveledBoundary(grayTotal0, grayRemain0, eff)
    }

    /** 上次全览取景时的剩余弧长（米；-1 = 取的是全程/无投影）。 */
    private var overviewFitRemain = -1.0

    /** 上次全览取景时刻（重取景节流）。 */
    private var overviewFitAtMs = 0L

    /** 全览态行驶中：剩余里程缩短到不足上次取景的一半、且用户未拖图 → 重取景，
     *  全览始终是「当前位置→目的地」（显式全览才参与；拖偏态见 [resumeFollowIfIdle]）。 */
    private fun maybeRefitOverview(now: Long) {
        if (CarMapControl.cameraMode.value != CarMapControl.CameraMode.OVERVIEW) return
        if (CarMapControl.overviewPanned.value) return
        val fit = overviewFitRemain
        val remain = lastEffPosCum
        if (fit <= 0.0 || remain <= 0.0 || remain > fit * OVERVIEW_REFIT_FRAC) return
        if (now - overviewFitAtMs < 3_000L) return
        Log.i(TAG, "overview refit: remain ${remain.toInt()}m (was ${fit.toInt()}m)")
        showOverview()
    }

    private var panTarget: LatLng? = null

    /** 将每笔宿主位移换算为地图平移，从已提交的目标继续移动。 */
    fun scrollBy(dx: Float, dy: Float) {
        if (!surfaceAttached || !mapLoaded || !dx.isFinite() || !dy.isFinite() ||
            (dx == 0f && dy == 0f)
        ) return
        val map = aMap ?: return
        if (sdkNaviView != null && NaviSession.isActive) {
            appliedSdkZoom = null
            sdkNaviView?.setShowMode(com.amap.api.navi.enums.AMapNaviViewShowMode.SHOW_MODE_DEFAULT)
        }
        if (panTarget == null) {
            map.stopAnimation()
            centerAnim?.cancel()
        }
        val camera = map.cameraPosition
        val projection = map.projection
        // 宿主不给触点，3D 下用车位所在的近处地面作为参照，避免从远处取景中心
        // 换算时把近处地图的位移放大。俯视时沿用取景中心。
        val anchor = projection.toScreenLocation(camera.target)
        if (camera.tilt > 0f) {
            anchor.y += (aheadPx(CarMapControl.metrics.value) / mapViewScale).toInt()
        }
        val from = projection.fromScreenLocation(anchor) ?: return
        val to = projection.fromScreenLocation(android.graphics.Point(
            anchor.x + kotlin.math.round(dx / mapViewScale).toInt(),
            anchor.y + kotlin.math.round(dy / mapViewScale).toInt(),
        )) ?: return
        // GL 可能尚未显示上一笔。投影只负责换算位移，目标从上一笔提交的位置继续。
        val base = panTarget ?: camera.target
        val target = LatLng(base.latitude + (to.latitude - from.latitude),
            base.longitude + (to.longitude - from.longitude))
        panTarget = target
        follow = false
        CarMapControl.followPaused.value = true
        if (CarMapControl.cameraMode.value == CarMapControl.CameraMode.OVERVIEW) {
            // 全览被拖图 = 偏离标准取景（toggle 优先重取景回正）
            CarMapControl.overviewPanned.value = true
        }
        userCamLastGestureMs = SystemClock.elapsedRealtime()
        map.moveCamera(CameraUpdateFactory.newLatLng(target))
    }

    /** 用户的临时缩放仍生效时，相机键先恢复当前模式的缩放。 */
    fun hasManualZoom(): Boolean = SystemClock.elapsedRealtime() < manualZoomUntilMs

    /** 手动缩放：跟随态由同一相机更新位置和缩放，拖偏态保留当前取景中心。 */
    fun zoomBy(factor: Float) {
        if (!mapLoaded || !factor.isFinite() || factor <= 0f || factor == 1f) return
        val map = aMap ?: return
        val now = SystemClock.elapsedRealtime()
        if (sdkNaviView != null && NaviSession.isActive) {
            val view = sdkNaviView!!
            val overview = CarMapControl.cameraMode.value == CarMapControl.CameraMode.OVERVIEW
            val step = if (factor > 1f) 1 else -1
            if (overview) {
                val base = if (hasManualZoom()) manualZoomTarget else map.cameraPosition.zoom
                manualZoomTarget = (base + step).coerceIn(map.minZoomLevel, map.maxZoomLevel)
                manualZoomUntilMs = now + USER_CAM_IDLE_MS
                CarMapControl.overviewPanned.value = true
                map.moveCamera(CameraUpdateFactory.zoomTo(manualZoomTarget))
                return
            }
            val base = manualSdkZoomTarget?.takeIf { hasManualZoom() } ?: view.lockZoom
            val target = (base + step).coerceIn(3, 20)
            manualSdkZoomTarget = target
            view.setLockZoom(target)
            map.moveCamera(CameraUpdateFactory.zoomTo(target.toFloat()))
            appliedSdkZoom = target.toFloat()
            pendingSdkZoom = null
            pendingSdkZoomSinceMs = 0L
            manualZoomUntilMs = now + USER_CAM_IDLE_MS
            Log.i(TAG, "manual SDK zoom: $base -> $target")
            if (userCamLastGestureMs != 0L) userCamLastGestureMs = now
            return
        }
        val camera = map.cameraPosition
        // 连按时从上一次目标累加，避免引擎动画尚未到位时吞掉按键。
        val base = if (now < manualZoomUntilMs) manualZoomTarget else camera.zoom
        val step = if (factor > 1f) 1f else -1f
        val target = (base + step).coerceIn(map.minZoomLevel, map.maxZoomLevel)
        if (target == base) return
        manualZoomTarget = target
        manualZoomUntilMs = now + USER_CAM_IDLE_MS
        if (userCamLastGestureMs != 0L) userCamLastGestureMs = now
        // 全览缩放 = 偏离标准取景（无自动恢复机制，toggle 优先重取景回正）
        if (CarMapControl.cameraMode.value == CarMapControl.CameraMode.OVERVIEW) {
            CarMapControl.overviewPanned.value = true
        }
        Log.i(TAG, "manual zoom: $base -> $manualZoomTarget follow=$follow")

        if (follow && (NaviSession.isActive || com.amapilot.navigation.CruiseSession.isActive) &&
            (lastLat != 0.0 || lastLng != 0.0)
        ) {
            moveCamera(lastLat, lastLng, lastHeading, lastSpeedKmh, lastManeuverRemain,
                holdHeading = true, stopped = lastStopped)
        } else {
            map.moveCamera(CameraUpdateFactory.zoomTo(manualZoomTarget))
        }
    }

    // ── 选路模式：备选路线灰线 + 2D 北向上全程视野 ──

    private var altLinePoints: Map<Int, List<LatLng>> = emptyMap()

    /** 进入选路：相机 2D 北向上容纳全部路线；高亮由用户预览状态控制。 */
    fun enterRouteSelect(
        paths: Map<Int, List<LatLng>>,
        opts: List<RouteSelOption>,
    ) {
        if (!mapLoaded) return
        val a = aMap ?: return
        // 预导航态引擎无路线：refit 回调带空 paths 会清掉缓存（自绘层消失根因）
        if (paths.isEmpty()) return
        follow = false
        sdkNaviView?.let { view ->
            val options = view.viewOptions
            options.setAutoLockCar(false)
            view.setViewOptions(options)
            view.setShowMode(com.amap.api.navi.enums.AMapNaviViewShowMode.SHOW_MODE_DEFAULT)
            view.setNaviMode(com.amap.api.navi.AMapNaviView.NORTH_UP_MODE)
        }
        setGuidanceLinesVisible(false)
        drawSelectGraphics(paths, opts)
        fitRouteSelection(a, paths.values, opts.size)
        Log.i(TAG, "route select view: ${paths.size} paths (compose-drawn)")
    }

    /** Surface 或真实可见边界变化时，用同一批路线和新视口重取景。 */
    private fun fitRouteSelection(a: com.amap.api.maps.AMap, paths: Collection<List<LatLng>>, count: Int) {
        val metrics = CarMapControl.metrics.value
        val viewport = routeSelectViewport(metrics, count, densityFactor, CarMapControl.hostVisibleArea.value)
        val paddingDp = if (metrics.width > metrics.height) {
            ROUTE_SEL_LANDSCAPE_PADDING_DP
        } else {
            ROUTE_SEL_PADDING_DP
        }
        val padding = minOf((paddingDp * densityFactor).toInt(), viewport.width / 5, viewport.height / 5)
        // 宿主展开列表时可能再次缩窄可见区；即时取景，避免两次动画互相打断。
        centerAnim?.cancel()
        fitPathsToVisible(
            a, paths, padding, viewport.centerX, viewport.centerY,
            fallbackZoom = 12.5f, routeViewport = viewport,
        )
    }

    private fun drawSelectGraphics(
        paths: Map<Int, List<LatLng>>,
        opts: List<RouteSelOption>,
    ) {
        // 选路图形 = Compose Canvas 自绘（见 CarMapUi.SelectGraphicsLayer）：MWCT 态
        // 引擎覆盖物新增不进渲染层，故引擎层只留数据缓存供自绘/命中
        altLinePoints = paths
        CarMapControl.selPaths = paths
        val previous = CarMapControl.selectGraphics.value
        val routeIds = opts.map { it.pathId }
        val visiblePaths = paths.filterKeys { it in routeIds }
        if (previous?.paths == visiblePaths && previous.routeIds == routeIds) return
        val roads = CarMapControl.selectionRoads
        val runs = routeSelectRuns(visiblePaths, roads)
        CarMapControl.selectGraphics.value = RouteSelectGraphics(visiblePaths, routeIds, runs)
        Log.d(TAG, "route graphics: ${runs.count { it.routeIds.size > 1 }} shared / ${runs.size} runs")
    }

    /** 选路 Canvas 自绘剩余路线，隐藏常规引导线，避免旧路线在底图上重复出现。 */
    private fun setGuidanceLinesVisible(visible: Boolean) {
        routePolyline?.isVisible = visible
        trafficPolyline?.isVisible = visible
        passedPolyline?.isVisible = visible
    }

    /** 退出选路：灰线清除，回跟随并飞回车位（ticker ≤1s 内恢复 3D 车头向上）。 */
    fun exitRouteSelect() {
        panTarget = null
        sdkCameraMode = null
        syncSdkCamera()
        setGuidanceLinesVisible(true)
        altLinePoints = emptyMap()
        follow = true
        manualZoomUntilMs = 0L
        manualSdkZoomTarget = null
        if (mapLoaded && lastLat != 0.0) {
            aMap?.animateCamera(CameraUpdateFactory.newLatLng(LatLng(lastLat, lastLng)))
            // 缩放由下一 tick 速度自适应吸附恢复
        }
    }

    /** 两经纬度点大圆距离（米，haversine）。 */
    private fun meterBetween(
        p0: com.amap.api.maps.model.LatLng,
        p1: com.amap.api.maps.model.LatLng,
    ): Double {
        val r = 6_371_000.0
        val dLat = Math.toRadians(p1.latitude - p0.latitude)
        val dLng = Math.toRadians(p1.longitude - p0.longitude)
        val s = Math.sin(dLat / 2) * Math.sin(dLat / 2) +
            Math.cos(Math.toRadians(p0.latitude)) *
            Math.cos(Math.toRadians(p1.latitude)) *
            Math.sin(dLng / 2) * Math.sin(dLng / 2)
        return 2 * r * Math.asin(Math.sqrt(s))
    }

    /** 路线点集 bbox 的取景要素：中心 + 米跨度（等距圆柱，经度按 cos(midLat) 修正）。 */
    private class FrameSpan(
        val center: LatLng,
        val latM: Double,
        val lngM: Double,
    )

    /** 多路径点集合并 bbox（空/单点退化为 null——单点无拟合意义）。 */
    private fun frameSpanOf(paths: Collection<List<LatLng>>): FrameSpan? {
        var minLat = 90.0; var maxLat = -90.0; var minLng = 180.0; var maxLng = -180.0
        paths.forEach { pts ->
            pts.forEach { p ->
                if (p.latitude < minLat) minLat = p.latitude
                if (p.latitude > maxLat) maxLat = p.latitude
                if (p.longitude < minLng) minLng = p.longitude
                if (p.longitude > maxLng) maxLng = p.longitude
            }
        }
        if (minLat >= maxLat && minLng >= maxLng) return null
        val midLat = (minLat + maxLat) / 2.0
        return FrameSpan(
            LatLng(midLat, (minLng + maxLng) / 2.0),
            (maxLat - minLat) * 111_320.0,
            (maxLng - minLng) * 111_320.0 * Math.cos(Math.toRadians(midLat)),
        )
    }

    /**
     * 统一取景原语（**全览 + 选路共用**）：按**可见区**宽高拟合 + bbox 中心锚到屏像素
     * [anchorX]/[anchorY]。不走引擎 `newLatLngBounds`（MWCT 态不可靠）；zoom 用引擎
     * 投影实测米/像素按 ∝ 2^-zoom 推导。选路即时取景先设锚点再移动相机；
     * 全览动画沿用动画下发后设置锚点的顺序。
     *
     * @param padPx 屏像素四周留白
     * @param fallbackZoom 投影实测失败时的兜底 zoom；null = 不动相机并返回 false
     * @return 是否成功发起取景（失败时不触碰锚点账本）
     */
    private fun fitPathsToVisible(
        a: com.amap.api.maps.AMap,
        paths: Collection<List<LatLng>>,
        padPx: Int,
        anchorX: Int,
        anchorY: Int,
        fallbackZoom: Float? = null,
        routeViewport: RouteSelectViewport? = null,
    ): Boolean {
        val animate = routeViewport == null && sdkNaviView == null
        val span = frameSpanOf(paths) ?: return false
        panTarget = null
        val m = CarMapControl.metrics.value
        val padView = padPx / mapViewScale
        val width = routeViewport?.width ?: 2 * minOf(anchorX - m.left, m.right - anchorX)
        val height = routeViewport?.height ?: 2 * minOf(anchorY - m.top, m.bottom - anchorY)
        val availW = (width / mapViewScale - 2 * padView).coerceAtLeast(60f)
        val availH = (height / mapViewScale - 2 * padView).coerceAtLeast(60f)
        val mPerPxNeed = maxOf(span.latM / availH, span.lngM / availW).coerceAtLeast(0.01)
        // 宽取景区按 SDK 比例尺估算时仍可能裁掉路线端点，再留一档余量。
        val wideRouteViewport = routeViewport != null &&
            ((m.height > m.width && routeViewport.left < m.left) ||
                routeViewport.width >= 600 * densityFactor)
        val zoomMargin = if (wideRouteViewport) 0.4f else 0f
        val zoom = runCatching {
            val camera = a.cameraPosition
            val measured = if (animate) {
                val proj = a.projection
                val midY = (m.contentHeight / mapViewScale / 2).toInt()
                val p0 = proj.fromScreenLocation(android.graphics.Point(0, midY))
                val p1 = proj.fromScreenLocation(android.graphics.Point(100, midY))
                meterBetween(p0, p1) / 100.0
            } else {
                // SDK 比例尺与相机俯仰无关；从巡航 3D 切到选路 2D 时不能拿透视探针外推。
                a.scalePerPixel.toDouble()
            }
            (camera.zoom + kotlin.math.log2(measured / mPerPxNeed) - zoomMargin).toFloat()
                .takeIf { it.isFinite() }
        }.getOrNull() ?: fallbackZoom
        if (zoom == null) return false
        val ok = runCatching {
            val update = CameraUpdateFactory.newCameraPosition(CameraPosition(span.center, zoom, 0f, 0f))
            if (animate) {
                a.animateCamera(update)
            } else {
                a.stopAnimation()
                setCenterPoint(a, anchorX, anchorY)
                a.moveCamera(update)
            }
        }.isSuccess
        if (!ok) {
            Log.e(TAG, "fit visible camera failed: zoom=$zoom")
            return false
        }
        Log.i(
            TAG, "fit visible: zoom=$zoom span=${span.latM.toInt()}x${span.lngM.toInt()}m " +
                "avail=${availW.toInt()}x${availH.toInt()}vp anchor=($anchorX,$anchorY)"
        )
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            Log.i(TAG, "fit visible result: cam=${a.cameraPosition.zoom} @${a.cameraPosition.target}")
        }, 800)
        if (animate) setCenterPoint(a, anchorX, anchorY)
        lastCenterX = anchorX
        lastCenterY = anchorY
        return true
    }

    /** 灰线命中：采样点屏幕像素距离最小者 < 阈值 → 返回 pathId。 */
    fun hitRouteLine(x: Int, y: Int): Int? {
        val proj = aMap?.projection ?: return null
        val th = CarUiGeometry.ROUTE_LINE_HIT_PX
        for ((id, pts) in altLinePoints) {
            val step = maxOf(1, pts.size / 80)
            var i = 0
            while (i < pts.size) {
                val sp = runCatching { proj.toScreenLocation(pts[i]) }.getOrNull()
                if (sp != null) {
                    // toScreenLocation 返回 GL 表面像素，换算回屏坐标再比阈值
                    val dx = sp.x * mapViewScale - x.toFloat()
                    val dy = sp.y * mapViewScale - y.toFloat()
                    if (dx * dx + dy * dy < th * th) return id
                }
                i += step
            }
        }
        return null
    }

    /** 完整路线：2D 俯视缩放到路线边界（退出跟随；回正钮恢复 3D 跟随）。取景与选路共用
     *  [fitPathsToVisible]；投影失败兜底 plain `newLatLngBounds`（先归零成 2D）。
     *  取景点集 = [overviewRemaining]（剩余路线）；行驶中剩余里程过半且用户未拖图时
     *  自动重取景（见 [maybeRefitOverview]），全览始终是「当前位置→目的地」。 */
    fun showOverview() {
        if (!mapLoaded) return
        val full = NaviSession.routePoints.value ?: return
        if (full.size < 2) return
        panTarget = null
        follow = false
        manualSdkZoomTarget = null
        manualZoomUntilMs = 0L
        val a = aMap ?: return
        // 锚点与 applyViewportCenter 同参数（hasBottomCards=isActive）→ 账本一致
        val m = CarMapControl.metrics.value
        val cx = CarUiGeometry.mapCenterX(m, overlayColumnWidth(m))
        val cy = CarUiGeometry.mapCenterY(
            m, aheadPx(m),
            hasBottomCards = com.amapilot.navigation.NaviSession.isActive
        )
        // 展示层路线已圆滑（点数 ≠ 原始）：弧长表 cumFromEnd 与棘轮 lastEffPosCum
        // 都建在展示层点集上，三者自洽 → 用展示层点集切片（与画面上的线同几何）
        val pts = if (routePts.size >= 2 && cumFromEnd.size == routePts.size) {
            overviewRemaining(routePts, cumFromEnd, lastEffPosCum)
        } else {
            full
        }
        overviewFitRemain = if (lastEffPosCum > 0) lastEffPosCum else -1.0
        overviewFitAtMs = android.os.SystemClock.elapsedRealtime()
        // 诊断：取景点集应为剩余路线（行驶后 N < 全程 M）
        Log.i(
            TAG, "overview fit: ${pts.size}/${routePts.size} pts " +
                "remain=${if (lastEffPosCum > 0) "${lastEffPosCum.toInt()}m" else "n/a"}"
        )
        sdkNaviView?.let { view ->
            val options = view.viewOptions
            options.setAutoLockCar(false)
            view.setViewOptions(options)
            view.setShowMode(com.amap.api.navi.enums.AMapNaviViewShowMode.SHOW_MODE_DEFAULT)
            sdkCameraMode = CarMapControl.CameraMode.OVERVIEW
        }
        if (fitPathsToVisible(a, listOf(pts), OVERVIEW_PADDING, cx, cy, fallbackZoom = 12.5f)) return
        val builder = LatLngBounds.builder()
        pts.forEach { builder.include(it) }
        runCatching {
            a.animateCamera(
                CameraUpdateFactory.newLatLngBounds(
                    builder.build(), (OVERVIEW_PADDING / mapViewScale).toInt()
                )
            )
        }
        Log.i(TAG, "overview fit fallback: plain newLatLngBounds")
    }

    /** 回正到最近位置并恢复跟随（新 presentation 未收过定位时兜底取已知位置）。
     *  [northUp]=true 按北向上 2D 落位（bearing/tilt 归零，箭头随真实航向）；
     *  缺省斜向跟随（bearing=航向、tilt=机动曲线）。 */
    fun recenterToLast(northUp: Boolean = false) {
        if (sdkNaviView != null && NaviSession.isActive) {
            panTarget = null
            follow = true
            manualZoomUntilMs = 0L
            manualSdkZoomTarget = null
            appliedSdkZoom = null
            userCamLastGestureMs = 0L
            syncSdkCamera(force = true)
            return
        }
        panTarget = null
        follow = true
        manualZoomUntilMs = 0L
        userCamLastGestureMs = 0L
        if (lastLat == 0.0 && lastLng == 0.0) {
            // Surface 重建后的新实例还没有定位历史：取会话/系统 lastKnown
            val fb = liveFollowFix()?.let { LatLng(it.lat, it.lng) }
            Log.i(TAG, "recenterToLast fallback=$fb")
            if (fb != null) {
                lastLat = fb.latitude
                lastLng = fb.longitude
            }
        } else {
            Log.i(TAG, "recenterToLast ($lastLat,$lastLng)")
        }
        if (!mapLoaded || (lastLat == 0.0 && lastLng == 0.0)) return
        val map = aMap ?: return
        val metrics = CarMapControl.metrics.value
        applyViewportCenter(metrics)
        centerAnim?.cancel()
        setCenterPoint(map, lastCenterX, lastCenterY)
        map.stopAnimation()
        anchorCorr = 1.0
        // 锁定期间继续跟随位置，但不从回中尚未落定的画面学习新的锚点修正。
        viewportSettleUntilMs = SystemClock.elapsedRealtime() + FOLLOW_ANIM_MS * 2
        val position = LatLng(lastLat, lastLng)
        val zoom = if (lastStopped) {
            // 巡航接管沿用当前屏幕视野，停车期间不触发低速近景目标。
            map.cameraPosition.zoom
        } else {
            autoZoomFor(lastSpeedKmh, lastManeuverRemain,
                com.amapilot.navigation.AutoZoom.GEAR_DIVE[gearBox.gear])
        }
        val bearing = if (northUp) 0f else lastHeading
        val tilt = if (northUp) 0f else
            com.amapilot.navigation.AutoZoom.maneuverLiftTilt(lastSpeedKmh, lastManeuverRemain, carTilt())
        val pose = CameraPosition(position, zoom, tilt, bearing)
        map.moveCamera(CameraUpdateFactory.newCameraPosition(pose))
        val ahead = cameraAheadMeters(map, map.cameraPosition, aheadPx(metrics).toFloat(), zoom) ?: 0.0
        val rad = Math.toRadians(bearing.toDouble())
        val target = LatLng(
            lastLat + ahead * kotlin.math.cos(rad) / 111_320.0,
            lastLng + ahead * kotlin.math.sin(rad) / (111_320.0 * kotlin.math.cos(Math.toRadians(lastLat)))
        )
        map.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition(target, zoom, tilt, bearing)))
        updateArrow(map, lastLat, lastLng, lastHeading, bearing, snap = true)
        issuedZoom = zoom
        issuedBearing = bearing
        issuedTilt = tilt
        issuedNorthUp = northUp
        issuedTgtLat = target.latitude
        issuedTgtLng = target.longitude
        Log.i(TAG, "recenter anchored: zoom=$zoom tilt=$tilt bearing=$bearing ahead=${ahead.toInt()}m")
    }

    /** 跟随开关：关闭后锁定视角，重新开启时回正到最近位置。 */
    fun toggleFollow() {
        follow = !follow
        if (follow) panTarget = null
        if (follow && (lastLat != 0.0 || lastLng != 0.0)) {
            aMap?.animateCamera(CameraUpdateFactory.newLatLng(LatLng(lastLat, lastLng)))
        }
    }

    /** Surface 摘除：暂停渲染（引擎/状态全保留）。 */
    fun onSurfaceDetached() {
        panTarget = null
        surfaceAttached = false
        lastCruiseFrameAt = 0L
        pauseRendering()
    }

    /** Surface 重挂：恢复渲染并把相机**瞬移吸附到活位置**（状态即拿即用，无冷启动）。
     *  断开期间 [pauseRendering] 的 mapView.onPause() 会把引擎相机冻结在断开瞬间——
     *  若直接刷冻结的 [lastLat]（软闪断：恰为当前，仅闪一帧旧位）尚可；硬闪断（宿主
     *  重 bind 重建 CarAppService）时新 Presentation 的 lastLat=0 干脆不刷，旧画面要
     *  挂到新屏 ticker 首拍（还有 1.5s 启动延迟）才跳 = 真车「回到断开前位置再跳
     *  到当前位置」的根因。活位置优先级：导航/巡航会话（进程级，断开期间仍在跑）
     *  → AA 车机 GPS（[CarSensorRelay]，WGS84）→ 新鲜的系统缓存。 */
    fun onSurfaceReattached() {
        surfaceAttached = true
        if (!CarMapControl.phoneForeground) resumeRendering()
        if (mapLoaded) {
            val live = liveFollowFix()
            if (live != null) {
                // 重连吸附 = 真实重定位：重置跳变过滤器（断流恢复语义，勿让 300m/10s
                // 规则把吸附拍丢掉——高速短断连可超阈值）
                posSkipStreak = 0
                lastPosTimeMs = 0L
                moveCamera(live.lat, live.lng, live.bearing, live.speedKmh, live.maneuverRemain,
                    relocalized = true)
                Log.i(TAG, "reattach snap to live fix (${live.lat},${live.lng})")
            } else {
                // 保留底图视角，等新一拍定位；旧箭头不能在重连时冒充当前位置。
                arrowMarker?.remove()
                arrowMarker = null
                lastLat = 0.0
                lastLng = 0.0
                lastPosTimeMs = 0L
                lastIdleFix = null
            }
        }
        Log.i(TAG, "presentation reattached, rendering=${!CarMapControl.phoneForeground}")
    }

    /** 重连吸附位（与 ticker 同源语义）：**活跃**会话位置（GCJ，断开期间持续更新；
     *  须按 isActive 门控——stop 后 StateFlow 残留断开前旧值，直接取会复现「回旧
     *  位再跳当前」）→ 新鲜车机 GPS（WGS84 → GCJ-02）→ 新鲜且精确的系统缓存。 */
    private fun liveFollowFix(): FollowFix? {
        val navi = NaviSession.isActive
        val cruise = com.amapilot.navigation.CruiseSession.isActive
        val loc = when {
            navi -> NaviSession.currentLocation()
            cruise -> com.amapilot.navigation.CruiseSession.currentLocation()
            else -> null
        }
        if (loc?.coord != null) {
            val c = loc.coord!!
            val speedKmh = when {
                navi -> NaviSession.state.value.speedKmh.toFloat()
                cruise -> com.amapilot.navigation.CruiseSession.state.value.speedKmh.toFloat()
                else -> 0f
            }
            val maneuverRemain = if (navi) {
                NaviSession.state.value.stepRemainMeters.toFloat()
            } else {
                Float.MAX_VALUE
            }
            // 航向：引擎路匹配优先（与 ticker 取值一致），兜底最近解算航向
            val bearing = when {
                loc.roadBearing in 0.1f..359.9f -> loc.roadBearing
                loc.bearing in 0.1f..359.9f -> loc.bearing
                else -> lastHeading
            }
            return FollowFix(c.latitude, c.longitude, bearing, speedKmh, maneuverRemain)
        }
        DrivingLocation.freshCarFix()?.let { fix ->
            val point = DrivingLocation.toMapPoint(fix)
            val bearing = if (fix.bearing in 0.1f..359.9f) fix.bearing else lastHeading
            return FollowFix(point.latitude, point.longitude, bearing, 0f, Float.MAX_VALUE)
        }
        // 系统 GPS lastKnown（GCJ）：硬闪断路径的兜底——宿主销毁链已停巡航/中继，
        // 会话 StateFlow 冻结在断开前位置（P1），而手机 GPS 期间仍在走（lastKnown=
        // 当前位 P2）。取 stale 会话值会精确复现「回旧位再跳当前」。
        runCatching {
            DrivingLocation.freshSystemPosition(context)
        }.getOrNull()?.let { gcj ->
            return FollowFix(gcj.latitude, gcj.longitude, lastHeading, lastSpeedKmh, Float.MAX_VALUE)
        }
        return null
    }

    /** 相机吸附参数包。 */
    private data class FollowFix(
        val lat: Double,
        val lng: Double,
        val bearing: Float,
        val speedKmh: Float,
        val maneuverRemain: Float
    )

    /** **宿主表面尺寸变化**（多窗口/分屏切换）后的重新取景：VD 已 resize，但相机取景
     *  仍是旧宽高比下解算的结果。跟随态重跑 [moveCamera]（前推量与锚点随新尺寸重算）；
     *  全览/选路态重新拟合边界；手拖压平态保持北向上，仅重贴箭头。 */
    /** 可见区变化（宿主展开/收起副窗口）：与尺寸变化同一套处理。 */
    fun onViewportChanged() {
        sdkViewportChangedAtMs = SystemClock.elapsedRealtime()
        Log.i(TAG, "viewport changed -> re-anchor map center + camera")
        updateViewport()
    }

    fun onSurfaceResized() {
        sdkViewportChangedAtMs = SystemClock.elapsedRealtime()
        panTarget = null
        // 超宽屏/宿主多窗口：MapView 布局尺寸在 onCreate 定死，resize 后不重布局则露窗底灰边。
        // **尺寸取权威值 [CarMapControl.metrics]**（attachSurface 在 VD resize 后、本方法前
        // 已写入新表面尺寸；安全网调用方同序）——勿读 context.resources.displayMetrics：
        // vd.resize() 后 Display 指标/Resources 缓存异步更新，同步读拿到旧值 → 按旧值
        // 重排 = 地图仍渲染旧尺寸横带（2026-12 竖屏冒烟实录：700x1190 表面上残留
        // 800x400 横带，而 MATCH_PARENT 的 Compose 叠加层随窗口正常自适应 = 单证）。
        runCatching {
            val m = CarMapControl.metrics.value
            if (m.width > 0 && m.height > 0) {
                mapViewScale = if (sdkNaviView != null) 1f else safeMapScale(m.width, m.height)
                sdkNaviView?.layoutParams = android.widget.FrameLayout.LayoutParams(m.width, m.height)
                updateLogoSize()
                mapView?.scaleX = mapViewScale
                mapView?.scaleY = mapViewScale
                mapView?.layoutParams = android.widget.FrameLayout.LayoutParams(
                    (m.width / mapViewScale).toInt(),
                    (m.height / mapViewScale).toInt()
                )
            }
        }
        // 缩放后的 MapView 像素锚点需要重新下发，即使表面坐标没变。
        appliedCenterX = -1
        appliedCenterY = -1
        lastCenterX = -1
        lastCenterY = -1
        updateViewport()
    }

    /** 宿主可见区变化不需要重排底图表面。 */
    private fun updateViewport() {
        if (!mapLoaded) {
            Log.i(TAG, "viewport changed before map load (camera seeds on load)")
            return
        }
        val m = CarMapControl.metrics.value
        // 取景中心挪到可见区中央：副窗口盖住右侧时，车头箭头不会被压在面板下
        applyViewportCenter(m)
        when {
            CarMapControl.routeSelect.value != null -> {
                val a = aMap ?: return
                val paths = CarMapControl.selPaths
                fitRouteSelection(a, paths.values, CarMapControl.routeSelect.value.orEmpty().size)
            }

            !follow -> {
                val a = aMap ?: return
                if (CarMapControl.cameraMode.value == CarMapControl.CameraMode.OVERVIEW &&
                    !CarMapControl.overviewPanned.value
                ) {
                    // 显式全览：可见区变了按新宽高比重取景（剩余路线）；
                    // 用户在全览里拖过图或缩放则保持其视角
                    Log.i(TAG, "viewport ${m.contentWidth}x${m.contentHeight}: refit overview")
                    showOverview()
                } else {
                    // 用户拖偏态：保持用户摆好的相机（2026-12 真车反馈「拖动后被自动
                    // 拖回」根因——宿主顶栏隐/显触发可见区变化，旧逻辑此处无条件
                    // showOverview() = 跳到整条路线取景；拖偏态只在闲置超时/点回中
                    // 时回正，见 resumeFollowIfIdle）
                    Log.i(TAG, "viewport ${m.contentWidth}x${m.contentHeight}: keep panned camera")
                }
                if (lastLat != 0.0 || lastLng != 0.0) {
                    updateArrow(a, lastLat, lastLng, lastHeading, a.cameraPosition.bearing)
                }
            }

            else -> {
                Log.i(
                    TAG, "viewport ${m.contentWidth}x${m.contentHeight}: " +
                        "recenter follow camera (arrow re-anchored, ${CarUiGeometry.RESIZE_ANIM_MS}ms)"
                )
                if (lastLat != 0.0 || lastLng != 0.0) {
                    // 与叠加层布局动画同长：地图取景与卡片同时落位
                    moveCamera(
                        lastLat, lastLng, lastHeading, lastSpeedKmh, lastManeuverRemain,
                        smoothMs = CarUiGeometry.RESIZE_ANIM_MS.toLong(), stopped = lastStopped
                    )
                } else {
                    recenterToLast()
                }
            }
        }
    }

    /** 把相机目标点映射到**可见区里没有被自绘覆盖物占用的中心**：常态 = (400,200)；
     *  副窗口压窄时右移让开卡片列，矮窗时上移防车头落到按钮行下（[CarUiGeometry]）。 */
    private var lastCenterX = -1
    private var lastCenterY = -1
    private var appliedCenterX = -1
    private var appliedCenterY = -1
    private var centerAnim: android.animation.ValueAnimator? = null

    /** 视角过渡窗口截止时刻：期间常规跟随也用动画，避免瞬移打断 resize 过渡。 */
    private var viewportSettleUntilMs = 0L

    private fun applyViewportCenter(m: CarScreenMetrics) {
        if (CarMapControl.routeSelect.value != null ||
            CarMapControl.cameraMode.value == CarMapControl.CameraMode.OVERVIEW
        ) return
        // 拖图时宿主工具条显隐不能移动相机锚点；Surface 改尺寸仍需初始化锚点。
        if (!follow && userCamLastGestureMs != 0L && appliedCenterX >= 0) return
        val a = aMap ?: return
        val g = CarUiGeometry
        sdkNaviView?.takeIf { NaviSession.isActive }?.let { view ->
            val x = g.sdkAnchorX(m, overlayColumnWidth(m))
            val y = m.top + (m.contentHeight * 0.70f).toInt()
            val anchorDelta = maxOf(kotlin.math.abs(x - lastCenterX), kotlin.math.abs(y - lastCenterY))
            if ((lastCenterX < 0 || anchorDelta >= SDK_ANCHOR_UPDATE_MIN_PX) &&
                (x != lastCenterX || y != lastCenterY)
            ) {
                lastCenterX = x
                lastCenterY = y
                val options = view.viewOptions
                options.setPointToCenter(x.toDouble() / m.width, y.toDouble() / m.height)
                view.setViewOptions(options)
                Log.i(TAG, "SDK anchor ($x,$y) delta=$anchorDelta surface=${m.width}x${m.height}")
            }
            return
        }
        val cx = g.mapCenterX(m, overlayColumnWidth(m))
        val cy = g.mapCenterY(
            m, aheadPx(m),
            hasBottomCards = com.amapilot.navigation.NaviSession.isActive
        )
        if (cx == lastCenterX && cy == lastCenterY) return
        val fromX = if (appliedCenterX < 0) cx else appliedCenterX
        val fromY = if (appliedCenterY < 0) cy else appliedCenterY
        lastCenterX = cx
        lastCenterY = cy
        viewportSettleUntilMs = android.os.SystemClock.elapsedRealtime() +
            CarUiGeometry.RESIZE_ANIM_MS + 120L
        Log.i(
            TAG, "map center ($fromX,$fromY) -> ($cx,$cy) for content " +
                "${m.contentWidth}x${m.contentHeight} " +
                "(overlay column ${overlayColumnWidth(m)})"
        )
        centerAnim?.cancel()
        if (fromX == cx && fromY == cy) {
            setCenterPoint(a, cx, cy)
            return
        }
        // setPointToCenter 瞬时生效：直接换会让地图横向闪一下 → 逐帧插值（同 RESIZE_ANIM_MS）
        centerAnim = android.animation.ValueAnimator.ofFloat(0f, 1f).apply {
            duration = CarUiGeometry.RESIZE_ANIM_MS.toLong()
            interpolator = android.view.animation.PathInterpolator(0.4f, 0f, 0.2f, 1f)
            addUpdateListener { v ->
                val f = v.animatedValue as Float
                setCenterPoint(
                    a,
                    (fromX + (cx - fromX) * f).toInt(),
                    (fromY + (cy - fromY) * f).toInt()
                )
            }
            start()
        }
    }

    private fun setCenterPoint(a: com.amap.api.maps.AMap, x: Int, y: Int) {
        if (x == appliedCenterX && y == appliedCenterY) return
        appliedCenterX = x
        appliedCenterY = y
        // setPointToCenter 收 MapView 像素（GL 表面 = 屏 / mapViewScale）
        runCatching {
            a.setPointToCenter(
                (x / mapViewScale).toInt(),
                (y / mapViewScale).toInt()
            )
        }
            .onFailure { Log.w(TAG, "setPointToCenter failed", it) }
    }

    // ── 跟随动画时长调试覆盖（仿 amapilot_force_gps_navi 先例）──
    // `amapilot_follow_anim_ms` <50..5000>；缺省/越界 = FOLLOW_ANIM_MS，10s 缓存。
    private var animOverrideCacheMs = 0L
    private var animOverrideCheckedAt = 0L

    /** 当前生效的跟随相机动画时长（调试覆盖 > FOLLOW_ANIM_MS 默认）。 */
    private fun followAnimMs(): Long {
        val now = android.os.SystemClock.elapsedRealtime()
        if (animOverrideCacheMs == 0L || now - animOverrideCheckedAt > 10_000L) {
            animOverrideCheckedAt = now
            val prev = animOverrideCacheMs
            animOverrideCacheMs = runCatching {
                val v = android.provider.Settings.Global.getInt(
                    context.contentResolver, "amapilot_follow_anim_ms", 0
                )
                if (v in 50..5_000) v.toLong() else FOLLOW_ANIM_MS
            }.getOrDefault(FOLLOW_ANIM_MS)
            if (animOverrideCacheMs != prev) {
                Log.i(TAG, "follow anim duration -> ${animOverrideCacheMs}ms (A/B override)")
            }
        }
        return animOverrideCacheMs
    }

    // ── 跟随俯仰角调试覆盖（与 followAnimMs 同款；用户实调视角用）──
    private var tiltOverrideCache = -1f
    private var tiltCheckedAt = 0L

    /** 当前生效的 3D 俯仰角（amapilot_car_tilt 覆盖 > [com.amapilot.navigation.AutoZoom.TILT] 默认）。
     *  覆盖作为 [com.amapilot.navigation.AutoZoom.maneuverLiftTilt] 的 base 注入。 */
    private fun carTilt(): Float {
        val now = android.os.SystemClock.elapsedRealtime()
        if (tiltOverrideCache < 0f || now - tiltCheckedAt > 10_000L) {
            tiltCheckedAt = now
            tiltOverrideCache = runCatching {
                val v = android.provider.Settings.Global.getInt(
                    context.contentResolver, "amapilot_car_tilt", 0
                )
                if (v in 30..70) v.toFloat() else com.amapilot.navigation.AutoZoom.TILT
            }.getOrDefault(com.amapilot.navigation.AutoZoom.TILT)
        }
        return tiltOverrideCache
    }

    /** 当前 UI 态下左侧**常驻**覆盖物列的宽度（含边距）：导航态 = 转向卡列；巡航车速环
     *  在右下、空闲态入口在宿主 rail → 其余态仅边距。弹出面板**不计入**（瞬态浮层本就
     *  盖住地图，挤走取景中心会让箭头在开合时突跳）。 */
    private fun overlayColumnWidth(m: CarScreenMetrics): Int {
        val g = CarUiGeometry
        return when {
            com.amapilot.navigation.NaviSession.isActive ->
                g.navCardWidth(m) + g.EDGE_MARGIN
            else -> g.EDGE_MARGIN
        }
    }

    /** 暂停/恢复车机地图渲染（手机前台时暂停，避免同进程双引擎抢全局渲染锁）。 */
    @Volatile
    private var rendering = true

    fun pauseRendering() {
        appliedSdkZoom = null
        if (!rendering) return
        rendering = false
        runCatching { mapView?.onPause() }
        runCatching { sdkNaviView?.onPause() }
        indoorMap?.pause()
        Log.i(TAG, "car map rendering paused")
    }

    fun resumeRendering() {
        if (rendering || !surfaceAttached) return
        rendering = true
        runCatching { mapView?.onResume() }
        if (indoorVisible) indoorMap?.resume()
        else runCatching { sdkNaviView?.onResume() }
        Log.i(TAG, "car map rendering resumed")
    }
}
