package com.amapilot.navigation

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as GColor
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.amap.api.navi.AMapNavi
import com.amap.api.navi.AMapNaviView
import com.amap.api.navi.AMapNaviViewOptions
import com.amap.api.navi.AmapPageType
import com.amap.api.navi.SimpleNaviListener
import com.amap.api.navi.enums.NaviType
import com.amap.api.navi.model.AMapLaneInfo
import com.amap.api.navi.model.AMapNaviLocation
import com.amap.api.navi.model.NaviInfo
import com.amap.api.navi.model.NaviLatLng
import com.amap.api.navi.model.RouteOverlayOptions
import com.amap.api.maps.model.MyLocationStyle
import com.amapilot.map.observeIndoorBuilding
import com.amapilot.map.selectIndoorFloor
import com.amapilot.settings.Prefs
import com.amapilot.ui.components.GmFab
import com.amapilot.ui.components.LaneRow
import com.amapilot.ui.components.NavigationManeuverIcon
import com.amapilot.ui.components.SpeedRing
import com.amapilot.ui.theme.AmapilotTheme
import com.amapilot.ui.theme.GmIcons

/**
 * SDK 导航 View（[AMapNaviView]）可行性实验页（debug 专用，不进 release）。
 *
 * 模式（intent extra `mode`）：
 *  - 0：SDK 默认 UI 全量——参考基线；
 *  - 1：目标形态——`setLayoutVisible(false)` 削减内置组件 + 自绘卡（与
 *    PhoneDrivingScreen 同几何、**实时数据**）；
 *  - 2：同 1，但路口放大图不关闭，改 `setCrossLocation` 移到方向卡下方（实测：
 *    位置生效、尺寸不受控，SDK 默认近正方形 ~1020×1040）；
 *  - 3：同 2 但窄 rect（探面板尺寸是否随宽度缩放）。
 *
 * 数据链路（实时）：
 *  - [SimpleNaviListener.onNaviInfoUpdate] → [NaviState] → 方向卡（机动图标/距离/
 *    路名/沿路信息）+ 路程卡（剩余/时间/道路链）；
 *  - `showLaneInfo`/`hideLaneInfo`（与 SDK 车道条渲染无关的数据回调）→ 方向卡内
 *    [LaneRow]（复用真实组件与高亮语义）。
 *
 * 已落定的视觉裁剪（2026-12 实测）：
 *  - 车箭头 = `setCarBitmap` 自绘纸飞机（无白盘/光晕）；
 *  - 罗盘方位环 = `setCarOverlayVisible(false)`（环属于「车 overlay」装饰层，车标
 *    本体走定位图层不受影响；setCompassEnabled/DirectionView 均管不到）；
 *  - 路线白色鱼骨 = `setArrowOnTrafficRoute(透明位图)`（setArrowColor 无效）；
 *    已走段鱼骨 = `setPassRoute/setPassFairRoute(纯灰块)`；
 *  - 车↔终点白色直线 = `setLeaderLineEnabled(0)`；
 *  - 电子眼显示（路线图标+气泡）与「电子眼播报」设置联动（[Prefs.isVoiceCameraEnabled]）；
 *  - 路口放大图 mode 1 关闭（用户暂定），mode 2/3 移位对比。
 *
 * 进入：
 * ```
 * adb shell am start -n com.amapilot/.navigation.SdkNaviTestActivity --ei mode 1
 * ```
 */
class SdkNaviTestActivity : ComponentActivity() {

    companion object {
        const val TAG = "SdkNaviTest"

        /** 起点固定用模拟器北京种子位（王府井路口）；终点 = 王府井 apm（B3~6F，
         *  实测有室内数据）——导航进楼验地库平面图。 */
        const val FROM_LAT = 39.90923
        const val FROM_LNG = 116.397428
        const val TO_LAT = 39.9105
        const val TO_LNG = 116.4112
        const val EMUL_KMH = 45

        /** 相机三态（FAB 循环序）。 */
        const val CAM_FOLLOW = 0
        const val CAM_NORTH = 1
        const val CAM_OVERVIEW = 2
    }

    private var naviView: AMapNaviView? = null
    private val navi by lazy { AMapNavi.getInstance(applicationContext) }

    /** 0 = SDK 默认；1 = 目标形态；2/3 = 放大图移位对比。 */
    private var mode = 1

    /** 终点（intent 可覆盖）。 */
    private var toLat = TO_LAT
    private var toLng = TO_LNG

    // ---- 实时 UI 状态（引擎回调写入，Compose 读取）----
    var naviUi by mutableStateOf(NaviState())
    var laneUi by mutableStateOf<List<NaviSession.LaneCell>>(emptyList())

    /** 室内激活建筑（AMapNaviView 内部地图的视野驱动回调；null=未激活）。 */
    var indoorUi by mutableStateOf<com.amap.api.maps.model.IndoorBuildingInfo?>(null)
    private var pendingLaneBg: IntArray? = null

    private val engineListener = object : SimpleNaviListener() {
        override fun onCalculateRouteSuccess(ids: IntArray?) {
            Log.i(TAG, "calc success ids=${ids?.contentToString()}")
            if (!naviStarted) {
                naviStarted = true
                val started = runCatching { navi.startNavi(NaviType.EMULATOR) }.getOrDefault(false)
                runCatching { navi.setEmulatorNaviSpeed(EMUL_KMH) }
                Log.i(TAG, "startNavi(EMULATOR) returned=$started speed=$EMUL_KMH")
            } else {
                Log.i(TAG, "recalc success (navi keeps running)")
            }
        }

        override fun onCalculateRouteFailure(code: Int) {
            Log.w(TAG, "calc failure code=$code")
        }

        override fun onNaviInfoUpdate(info: NaviInfo?) {
            if (info == null) return
            naviUi = naviUi.copy(
                iconType = info.iconType,
                actionText = NaviSession.actionText(info.iconType),
                nextRoad = info.nextRoadName.orEmpty(),
                stepRemainMeters = info.curStepRetainDistance,
                routeRemainMeters = info.pathRetainDistance,
                routeRemainSeconds = info.pathRetainTime,
                currentRoad = info.currentRoadName.orEmpty(),
                linkRemainMeters = info.curLinkRetainDistance,
                lightCount = info.routeRemainLightCount
            )
        }

        // 前方路口车道引导（与 NaviSession 同归一化：数组版每车道 backgroundLane
        // 优先，单条版 backgroundLane 是整组方向按车道拆分）
        override fun showLaneInfo(
            laneInfo: Array<AMapLaneInfo>?,
            b: ByteArray?,
            b1: ByteArray?
        ) {
            val entries = laneInfo?.toList().orEmpty()
            if (entries.isEmpty()) return
            val groupBg = pendingLaneBg
            laneUi = entries.mapIndexed { i, l ->
                val actions = l.backgroundLane?.toList()
                    ?: groupBg?.getOrNull(i)?.let { listOf(it) }
                    ?: emptyList()
                NaviSession.LaneCell(actions, l.isRecommended)
            }
            Log.d(
                TAG,
                "showLaneInfo array n=${entries.size} rec=${entries.count { it.isRecommended }} " +
                    "bg=${entries.map { it.backgroundLane?.toList() }}"
            )
        }

        override fun showLaneInfo(laneInfo: AMapLaneInfo?) {
            if (laneInfo == null) return
            val bg = laneInfo.backgroundLane ?: return
            pendingLaneBg = bg
            laneUi = bg.map { NaviSession.LaneCell(listOf(it), laneInfo.isRecommended) }
            Log.d(TAG, "showLaneInfo single bg=${bg.toList()} rec=${laneInfo.isRecommended}")
        }

        override fun hideLaneInfo() {
            if (laneUi.isNotEmpty()) Log.d(TAG, "hideLaneInfo (lanes cleared)")
            pendingLaneBg = null
            laneUi = emptyList()
        }

        override fun onLocationChange(location: AMapNaviLocation?) {
            // 车速：EMULATOR 模式 speed 字段直接携带 km/h（实测车按配置速度移动，
            // 勿 ×3.6——那是显示侧错误）；真机 GPS 才是 m/s
            location ?: return
            lastFix = location.coord?.let { NaviLatLng(it.latitude, it.longitude) }
            naviUi = naviUi.copy(speedKmh = location.speed.toInt().coerceAtLeast(0))
        }
    }

    /** 最近一拍位置（换路重算起点；null = 用固定种子位）。 */
    private var lastFix: NaviLatLng? = null

    /** 首次算路成功才启动模拟；后续算路（换路重算）不打断引导。 */
    private var naviStarted = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        mode = intent.getIntExtra("mode", 1)
        // 终点可经 intent 覆盖（--ed to_lat ... --ed to_lng ...）：楼内坐标探出来后
        // 直接重跑，不用改代码
        toLat = intent.getDoubleExtra("to_lat", TO_LAT)
        toLng = intent.getDoubleExtra("to_lng", TO_LNG)
        enableEdgeToEdge()
        setContent {
            AmapilotTheme {
                Box(Modifier.fillMaxSize()) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            AMapNaviView(ctx, buildOptions()).also { view ->
                                // 罗盘方位环 = SDK「车 overlay」装饰层（诊断实锤：关掉后
                                // 环消失、纸飞机车标仍在——车标走定位图层/setCarBitmap）
                                if (mode != 0) view.setCarOverlayVisible(false)
                                view.onCreate(null, this@SdkNaviTestActivity, AmapPageType.NAVI)
                                // 室内图两连：① 地图就绪后重挂（factory 时挂会被早期
                                // 初始化吞掉——浏览态经验：挂载须在地图就绪后）；
                                // ② 室内评估武装（v0.31.0 机制：从未 FOLLOW 过的地图
                                // 室内监听死寂）——FOLLOW 4s 再回 SHOW，车标图标全程
                                // 用同一张纸飞机防样式被冲
                                view.setOnMapLoadedListener {
                                    val map = view.getMap()
                                    map.showIndoorMap(true)
                                    map.observeIndoorBuilding { info -> indoorUi = info }
                                    // 激活瞬间相机中心 ≈ 楼体中心：把坐标带出来（扫楼探针）
                                    map.addOnIndoorBuildingActiveListener { info ->
                                        if (!info?.poiid.isNullOrEmpty()) {
                                            map.cameraPosition?.target?.let { t ->
                                                Log.i(
                                                    TAG,
                                                    "indoor hit poiid=${info?.poiid} " +
                                                        "camera=(${t.latitude},${t.longitude}) zoom=${map.cameraPosition?.zoom}"
                                                )
                                            }
                                        }
                                    }
                                    Log.i(TAG, "map loaded: indoor hooks armed")
                                    if (mode != 0) {
                                        // 室内评估武装 v2：持续 FOLLOW（4s 窗实测不够——
                                        // 浏览态铁证是 FOLLOW 一段时间才武装；行驶中的活
                                        // 定位流最贴近该条件）。相机与 navi lock 的竞争
                                        // 观察项：抖动/ANR 则回退窗口式
                                        val plane = com.amap.api.maps.model.BitmapDescriptorFactory
                                            .fromBitmap(carArrowBitmap(applicationContext))
                                        runCatching {
                                            map.isMyLocationEnabled = true
                                            map.myLocationStyle = MyLocationStyle()
                                                .myLocationType(MyLocationStyle.LOCATION_TYPE_FOLLOW)
                                                .myLocationIcon(plane)
                                                .radiusFillColor(GColor.TRANSPARENT)
                                                .strokeColor(GColor.TRANSPARENT)
                                                .strokeWidth(0f)
                                        }
                                        Log.i(TAG, "indoor arm: persistent FOLLOW")
                                    }
                                }
                                naviView = view
                                Log.i(TAG, "AMapNaviView created (mode=$mode) indoor=armed")
                            }
                        }
                    )
                    if (mode != 0) OurOverlays()
                }
            }
        }
        navi.addAMapNaviListener(engineListener)
        val accepted = runCatching {
            navi.calculateDriveRoute(
                listOf(NaviLatLng(FROM_LAT, FROM_LNG)),
                listOf(NaviLatLng(toLat, toLng)),
                emptyList<NaviLatLng>(),
                Prefs.routeStrategyInt(applicationContext)
            )
        }.getOrDefault(false)
        Log.i(TAG, "calculateDriveRoute returned=$accepted (mode=$mode)")
    }

    private fun buildOptions(): AMapNaviViewOptions = AMapNaviViewOptions().apply {
        if (mode == 0) return@apply // SDK 默认基线
        setLayoutVisible(false)

        // 电子眼显示与「电子眼播报」设置联动：同一开关管显示与播报。
        // 实测（camoff 轮）：setCameraBubbleShow/setOnRouteCameShow 都压不住路线旁的
        // 红环气泡——正主是 monitorCamera 标记位图 → 关=换透明位图（同罗盘字标手法）
        val cameraOn = Prefs.isVoiceCameraEnabled(applicationContext)
        if (cameraOn) {
            setCameraBubbleShow(true)
        } else {
            setCameraBubbleShow(false)
            setShowCameraDistance(false)
            setMonitorCameraBitmap(transparentTile())
        }

        // 车箭头：换自绘纸飞机（无白盘/光晕/罗盘环）
        setCarBitmap(carArrowBitmap(applicationContext))

        setRouteOverlayOptions(RouteOverlayOptions().apply {
            setOnRouteCameShow(cameraOn)
            // 路线白色鱼骨小箭头：箭头是覆盖在路线上的纹理位图（arrowOnTrafficRoute），
            // setArrowColor 只改色不隐藏（实测无效）→ 整纹理换透明位图；
            // 已走灰带的鱼骨在 passRoute 纹理里 → 换纯灰块（保线去箭头）
            // ⑤ 路线白色鱼骨小箭头 = arrowOnTrafficRoute 纹理（setArrowColor 管不到它）
            setArrowOnTrafficRoute(transparentTile())
            setPassRoute(plainTile(GColor.rgb(0x9F, 0xB3, 0xC4)))
            setPassFairRoute(plainTile(GColor.rgb(0x9F, 0xB3, 0xC4)))
            // 路口大转向箭头（用户定稿保留、缩到路线宽）：自定义宽度模式下
            // setArrowWidth 是箭身宽（≈dp，0=SDK 默认白填充 ~44px），setArrowColor
            // 是该模式下的填充色（TRANSPARENT 会空心——宽 30 时实测）；12dp×3≈36px
            // ≈ 路线宽。白色填充 + 默认描边 = 用户要的「默认白色箭头、小一号」
            setTurnArrowWidth(12)
            setArrowColor(GColor.WHITE)
            Log.i(TAG, "turnArrowWidth set=12 arrowColor=white")
        })

        // 车↔终点白色直线关掉
        setLeaderLineEnabled(0)
        // 罗盘环的字标层（东南西北方位字）：fourCorners 位图透明化（二分定位中——
        // carOverlayVisible(false) 只杀环圈层，字标层是另一个开关）
        setFourCornersBitmap(transparentTile(16))

        // 路口放大图：用户定稿——关闭，只留自绘方向卡（三个 cross 开关全关才彻底
        // 不显示：RealCross/ModeCross 关掉后 EyrieCross 仍会在默认位置冒面板）；
        // mode 2/3 移位对比保留（setCrossLocation 只控位置不控尺寸）
        when (mode) {
            2 -> {
                setCrossLocation(Rect(28, 560, 1052, 1075), Rect(28, 560, 1052, 1075))
                Log.i(TAG, "options: cross repositioned below turn card")
            }
            3 -> {
                setCrossLocation(Rect(28, 560, 508, 1075), Rect(28, 560, 508, 1075))
                Log.i(TAG, "options: cross narrow rect (width 480)")
            }
            else -> {
                setRealCrossDisplayShow(false)
                setModeCrossDisplayShow(false)
                setEyrieCrossDisplay(false)
                Log.i(TAG, "options: cross views disabled (real+mode+eyrie)")
            }
        }
        Log.i(TAG, "options: layoutVisible=false car=custom carOverlay=off camera=$cameraOn arrow=transparent")
    }

    /** 室内切层（SDK 不反向回调，副本回写选中态；与 MapScreen 同语义）。 */
    fun selectIndoorFloor(floorIndex: Int) {
        val info = indoorUi ?: return
        indoorUi = naviView?.getMap()?.selectIndoorFloor(info, floorIndex) ?: info
    }

    /** 相机三态：FAB 循环调用 SDK 能力。 */
    fun applyCameraMode(target: Int) {
        val v = naviView ?: return
        when (target) {
            CAM_FOLLOW -> {
                v.setNaviMode(AMapNaviView.CAR_UP_MODE)
                v.recoverLockMode()
            }
            CAM_NORTH -> {
                v.setNaviMode(AMapNaviView.NORTH_UP_MODE)
                v.recoverLockMode()
            }
            CAM_OVERVIEW -> v.displayOverview()
        }
        Log.i(TAG, "applyCameraMode($target)")
    }

    /** 换路：以当前位置为起点轮换策略重算（与手机 TBT recalculate 同语义）。
     *  策略在「偏好策略」与「躲避拥堵」间轮换——多路线引擎会给出不同备选。 */
    private var avoidCongestion = false
    fun switchRoute() {
        avoidCongestion = !avoidCongestion
        val strategy = if (avoidCongestion) {
            com.amap.api.navi.enums.PathPlanningStrategy.DRIVING_AVOID_CONGESTION
        } else {
            Prefs.routeStrategyInt(applicationContext)
        }
        val from = lastFix ?: NaviLatLng(FROM_LAT, FROM_LNG)
        val accepted = runCatching {
            navi.calculateDriveRoute(
                listOf(from),
                listOf(NaviLatLng(toLat, toLng)),
                emptyList<NaviLatLng>(),
                strategy
            )
        }.getOrDefault(false)
        Log.i(TAG, "switchRoute from=(${from.latitude},${from.longitude}) strategy=$strategy accepted=$accepted")
    }

    override fun onResume() {
        super.onResume()
        naviView?.onResume()
    }

    override fun onPause() {
        naviView?.onPause()
        super.onPause()
    }

    override fun onDestroy() {
        runCatching { naviView?.onDestroy() }
        runCatching { navi.stopNavi() }
        runCatching { navi.removeAMapNaviListener(engineListener) }
        super.onDestroy()
    }
}

/** 官方 Material navigation 纸飞机路径（24x24 viewport，0° 指北）。 */
private const val NAV_ARROW_PATH = "M12,2L4.5,20.29l0.71,0.71L12,18l6.79,3 0.71,-0.71z"

/** 与 [NavigationIcons.arrowDescriptor] 同画法的纸飞机，返回原始 Bitmap（setCarBitmap 用）。 */
private fun carArrowBitmap(context: Context): Bitmap {
    val density = context.resources.displayMetrics.density
    val size = (52 * density).toInt().coerceAtLeast(52)
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    val path = androidx.core.graphics.PathParser.createPathFromPathData(NAV_ARROW_PATH)
    val scale = size * 0.88f / 19f
    path.transform(
        Matrix().apply {
            setScale(scale, scale)
            postTranslate(size / 2f - 12f * scale, size / 2f - 11.5f * scale)
        }
    )
    val blue = GColor.rgb(0x1A, 0x73, 0xE8)
    val whiteStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = GColor.WHITE
        style = Paint.Style.STROKE
        strokeWidth = size * 0.05f
        strokeJoin = Paint.Join.ROUND
    }
    val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = blue }
    canvas.drawPath(path, fill)
    canvas.drawPath(path, whiteStroke)
    return bitmap
}

/** 透明纹理块（路线箭头纹理替换用）。 */
private fun transparentTile(size: Int = 64): Bitmap {
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(GColor.TRANSPARENT)
    return bitmap
}

/** 纯色纹理块（已走段替换用：保灰色线、去鱼骨箭头）。 */
private fun plainTile(color: Int, size: Int = 8): Bitmap {
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
    bitmap.eraseColor(color)
    return bitmap
}

private val ACCENT = Color(0xFF1E88E5)

/**
 * 自绘叠加层：与 [PhoneDrivingScreen] 的 TBT 布局同几何，数据实时（[NaviState] +
 * 车道流）。相机 FAB 接 SDK 三态（跟随 → 北向上 → 全览循环）。
 */
@Composable
private fun BoxScope.OurOverlays() {
    val activity = LocalContext.current as SdkNaviTestActivity
    val navi = activity.naviUi
    val lanes = activity.laneUi
    var camMode by remember { mutableIntStateOf(0) }
    // 顶部方向卡（TurnCard 同构：机动图标 + 距离 + 路名 + 车道行）
    Surface(
        modifier = Modifier
            .align(Alignment.TopCenter)
            .statusBarsPadding()
            .padding(
                horizontal = PhoneNavigationLayout.overlayHorizontalPadding,
                vertical = PhoneNavigationLayout.overlayVerticalPadding
            )
            .fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp
    ) {
        Column {
            Row(
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NavigationManeuverIcon(navi, ACCENT, Modifier.size(56.dp))
                Spacer(Modifier.width(16.dp))
                Column {
                    Text(
                        text = naviDistanceText(navi.maneuverRemainMeters()),
                        style = MaterialTheme.typography.displaySmall,
                        color = ACCENT
                    )
                    navi.maneuverLine()?.let { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    navi.alongLine()?.let { along ->
                        Text(
                            text = along,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
            // 车道行（与自绘 TBT 同实现同参数）
            LaneRow(
                lanes = lanes,
                active = activeLaneDir(navi.iconType),
                slight = isSlightManeuver(navi.iconType),
                linksToManeuver = navi.linksToManeuver,
                stepRemainMeters = navi.stepRemainMeters,
                linkRemainMeters = navi.linkRemainMeters,
                iconSize = 30.dp,
                separatorHeight = 54.dp,
                accent = ACCENT,
                inactive = MaterialTheme.colorScheme.onSurfaceVariant,
                separatorColor = MaterialTheme.colorScheme.outlineVariant,
                topDividerColor = MaterialTheme.colorScheme.outlineVariant,
                horizontalPadding = 20.dp,
                verticalPadding = 10.dp
            )
        }
    }
    // 左侧室内楼层选择器（激活时出现；与浏览态 MapScreen 同款同位同语义）
    activity.indoorUi?.let { info ->
        com.amapilot.ui.components.IndoorFloorPicker(
            floors = com.amapilot.map.indoorFloors(info),
            activeIndex = info.activeFloorIndex,
            onSelect = { idx -> activity.selectIndoorFloor(idx) },
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 12.dp)
        )
    }
    // 左下车速环（真实组件、真实位置；速度 = 引擎 onLocationChange 实时值）
    SpeedRing(
        speedKmh = navi.speedKmh,
        limitKmh = 60,
        modifier = Modifier
            .align(Alignment.BottomStart)
            .phoneSpeedRingPlacement()
    )
    // 右下相机 FAB：三态循环接 SDK（setNaviMode / displayOverview / recoverLockMode）
    GmFab(
        icon = when (camMode) {
            SdkNaviTestActivity.CAM_FOLLOW -> GmIcons.CameraFollow
            SdkNaviTestActivity.CAM_NORTH -> GmIcons.CameraNorth
            else -> GmIcons.CameraOverview
        },
        contentDescription = "视角切换（跟随/北向上/全览）",
        onClick = {
            camMode = (camMode + 1) % 3
            activity.applyCameraMode(camMode)
        },
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .phoneCameraButtonPlacement()
    )
    // 底部路程卡（PhoneDrivingScreen.BottomBar 移植：上拉展开 + 取消导航/换路双侧钮）
    TestBottomBar(activity = activity, navi = navi)
}

/**
 * 底部信息栏移植（与 [PhoneDrivingScreen] 的 BottomBar 同构）：
 * 收起态 = 拖把手 + 左「取消导航」/ 中剩余信息（ETA + 到达时间·距离·红绿灯）/ 右「换路」；
 * 上拉 ≥24dp（或点把手）展开 ModalBottomSheet = 路线步骤（引擎实时数据）。
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun BoxScope.TestBottomBar(activity: SdkNaviTestActivity, navi: NaviState) {
    var expanded by remember { androidx.compose.runtime.mutableStateOf(false) }
    val context = LocalContext.current
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp,
        modifier = Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
    ) {
        Column(modifier = Modifier.navigationBarsPadding()) {
            val density = LocalDensity.current
            val swipeThreshold = with(density) { 24.dp.toPx() }
            Box(
                modifier = Modifier.pointerInput(expanded) {
                    var accum = 0f
                    detectVerticalDragGestures(
                        onDragStart = { accum = 0f }
                    ) { _, dragAmount ->
                        accum += dragAmount
                        if (!expanded && accum <= -swipeThreshold) {
                            expanded = true
                        } else if (expanded && accum >= swipeThreshold) {
                            expanded = false
                        }
                    }
                }
            ) {
                Column {
                    // 拖把手（点击 = 展开/收起）
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .padding(top = 6.dp, bottom = 2.dp)
                            .width(36.dp)
                            .height(4.dp)
                            .background(
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                                androidx.compose.foundation.shape.CircleShape
                            )
                            .clickable { expanded = !expanded }
                    )
                    Row(
                        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!expanded) {
                            IconButton(onClick = { activity.finish() }) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "取消导航",
                                    tint = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .padding(start = 8.dp)
                        ) {
                            Text(
                                text = naviDurationText(navi.routeRemainSeconds),
                                style = MaterialTheme.typography.headlineMedium,
                                color = ACCENT
                            )
                            Text(
                                text = buildString {
                                    val arrival = java.time.LocalTime.now()
                                        .plusSeconds(navi.routeRemainSeconds.toLong())
                                    append(String.format("%02d:%02d", arrival.hour, arrival.minute))
                                    append(" 到达 · ")
                                    append(naviDistanceText(navi.routeRemainMeters))
                                    if (navi.lightCount > 0) append(" · 红绿灯 ${navi.lightCount}")
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        if (!expanded) {
                            IconButton(onClick = { activity.switchRoute() }) {
                                Icon(
                                    GmIcons.AltRoute,
                                    contentDescription = "换路",
                                    tint = ACCENT
                                )
                            }
                        }
                    }
                }
            }
            if (expanded) {
                androidx.compose.material3.ModalBottomSheet(
                    onDismissRequest = { expanded = false },
                    sheetState = androidx.compose.material3.rememberModalBottomSheetState(),
                    containerColor = MaterialTheme.colorScheme.surface,
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    modifier = Modifier.fillMaxWidth(),
                    contentWindowInsets = { androidx.compose.foundation.layout.WindowInsets(0) }
                ) {
                    val steps = remember(expanded) {
                        runCatching {
                            AMapNavi.getInstance(context).naviPath?.steps.orEmpty()
                        }.getOrDefault(emptyList())
                    }
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                            .padding(horizontal = 20.dp)
                    ) {
                        Text(
                            text = "路线步骤（${steps.size} 段）",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        androidx.compose.foundation.lazy.LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 8.dp)
                        ) {
                            itemsIndexed(steps) { i, step ->
                                Text(
                                    text = "第 ${i + 1} 段 · ${naviDistanceText(step.length)} · ${naviDurationText(step.time)}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.padding(vertical = 6.dp)
                                )
                            }
                        }
                        Text(
                            text = "添加途经点 / 路线设置面板 = 应用 Compose 层，真迁移时直接挂载",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(bottom = 12.dp)
                        )
                    }
                }
            }
        }
    }
}
