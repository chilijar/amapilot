package com.amapilot.auto

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Star
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amapilot.R
import com.amapilot.navigation.CruiseState
import com.amap.api.maps.model.LatLng
import com.amapilot.navigation.IndoorFixSession
import com.amapilot.navigation.NaviSession
import com.amapilot.navigation.NaviState
import com.amapilot.navigation.alongLine
import com.amapilot.navigation.maneuverLine
import com.amapilot.navigation.maneuverRemainMeters
import com.amapilot.navigation.naviDistanceText
import com.amapilot.navigation.naviDurationText
import com.amapilot.ui.components.NavigationLaneVisibility
import com.amapilot.ui.components.NavigationManeuverIcon

/**
 * 车机 UI 叠加层（VirtualDisplay Presentation 内，地图之上）：转向卡 / 复合行程卡 /
 * 车速环。**只做展示**：交互走宿主图标，[CarMapControl.handleClick] 为潜在表面
 * 点击通道保留（当前宿主不触发）。
 */
/** 车机叠加层配色（昼夜双 palette）：accent/路线色两态通用，卡片底与文字随昼夜。
 *  夜间 = 历史观感（深底浅字）；日间 = 白底深字（对齐底图日间样式）。 */
private data class CarPalette(
    /** 卡片/胶囊/pill 底色 */
    val bg: Color,
    /** 主文字（动作/路名/车速） */
    val textPrimary: Color,
    /** 副文字（沿 X / 距离·ETA） */
    val textSecondary: Color,
    /** 车道未高亮箭头/分隔条 */
    val laneGray: Color,
    /** 按钮行未选中底（深底=白透、白底=黑透） */
    val btnIdle: Color,
    /** 选路备选序号徽标底（Canvas 用 ARGB int） */
    val badgeBg: Int,
    /** 徽标数字色（Canvas 用 ARGB int） */
    val badgeText: Int,
)

private val CarAccent = Color(0xFF4EA0FF)

private val NightPalette = CarPalette(
    bg = Color(0xF2111114),
    textPrimary = Color(0xFFF4F6FB),
    textSecondary = Color(0xFF9AA3B2),
    laneGray = Color(0xFF6B7280),
    btnIdle = Color.White.copy(alpha = 0.14f),
    badgeBg = 0xF2111114.toInt(),
    badgeText = 0xFFFFFFFF.toInt(),
)

private val DayPalette = CarPalette(
    bg = Color(0xF2FFFFFF),
    textPrimary = Color(0xFF1F232B),
    textSecondary = Color(0xFF5B6572),
    laneGray = Color(0xFF9AA3B2),
    btnIdle = Color.Black.copy(alpha = 0.08f),
    badgeBg = 0xF2FFFFFF.toInt(),
    badgeText = 0xFF1F232B.toInt(),
)

/** 车道条位图配色（与叠加层车道行同值）：accent + 昼夜 laneGray；未派发时维持夜间观感。 */
internal fun laneBarColorsArgb(): Pair<Int, Int> {
    val p = if (CarMapControl.resolvedNight.value ?: true) NightPalette else DayPalette
    return CarAccent.toArgb() to p.laneGray.toArgb()
}

/** 叠加层配色解析：与底图同源（[CarMapControl.resolvedNight]）；未派发时维持
 *  夜间观感（车机连接前不闪白）。 */
@Composable
private fun carPalette(): CarPalette {
    val night by CarMapControl.resolvedNight.collectAsState()
    return if (night ?: true) NightPalette else DayPalette
}

// ── 转向卡 UI 缩放（宿主密度补偿 + 真车手动覆盖）──

private var manualScaleCache = -1f
private var manualScaleCheckedAt = 0L

/** 手动覆盖档（Settings.Global amapilot_car_ui_scale，10s 缓存；0/缺省 = 自动）。 */
private fun manualCarUiScale(context: android.content.Context): Float {
    val now = android.os.SystemClock.elapsedRealtime()
    if (manualScaleCache < 0f || now - manualScaleCheckedAt > 10_000L) {
        manualScaleCheckedAt = now
        manualScaleCache = runCatching {
            android.provider.Settings.Global.getFloat(
                context.contentResolver, "amapilot_car_ui_scale", 0f
            )
        }.getOrDefault(0f)
    }
    return manualScaleCache
}

/**
 * 车机 UI 缩放因子（当前作用于转向卡内容：字号/图标/内边距/车道行；**卡宽不缩放**，
 * 恒等于路程卡/宿主卡宽——宽度一致优先，用户定稿 2026-12）：
 * - **自动档（默认）**：宿主 dpi 低于 160 时按 160/D 补偿——宿主上报的 dpi 常是
 *   逻辑密度而非物理密度（实车观感偏小的根因），补偿后卡片/字号的**表面像素数**
 *   与 160dpi 模拟器基准一致（D=120 → ×1.33；≥160 不缩），cap 1.6 防极端宿主值。
 * - **手动覆盖**：`adb shell settings put global amapilot_car_ui_scale <0.8~2.0>`
 *   真车按喜好微调（缺省 0 = 自动档；仿 amapilot_car_tilt 的 10s 缓存）。
 * - 取景中心避让（mapCenterX 的 overlayColumnWidth 估算）与卡宽锁定后恒精确
 *   （估算用 navCardWidth，与转向卡实际宽度同源同值）。
 */
internal fun carUiScale(context: android.content.Context): Float {
    val manual = manualCarUiScale(context)
    if (manual in 0.8f..2.0f) return manual
    return (160f / vdDensityDpi).coerceIn(1f, 1.6f)
}

@Composable
fun CarMapOverlay(
    navi: NaviState?,
    cruise: CruiseState?,
    lanes: List<NaviSession.LaneCell>,
    metrics: CarScreenMetrics,
    logoSize: IntSize,
) {
    // 选路模式面板（CarMapControl 状态流驱动；展开时隐藏路程卡/按钮行）
    val routeSel by CarMapControl.routeSelect.collectAsState()
    // 搜索状态 pill（算路中/搜索中反馈）
    val searchStatus by CarMapControl.searchStatus.collectAsState()
    val routeSelectStatus by CarMapControl.routeSelectStatus.collectAsState()
    val indoorFix by IndoorFixSession.fix.collectAsState()
    val cameraTick by CarMapControl.cameraTick.collectAsState()
    val trafficLights by NaviSession.trafficLightPoints.collectAsState()
    val routeSteps by NaviSession.routeSteps.collectAsState()
    val naviLocation by NaviSession.location.collectAsState()
    val routePoints by NaviSession.routePoints.collectAsState()
    // 退场动画快照：exit 期间 navi/cruise 已 null，!! 会 NPE；留住最后非空值
    var lastNavi by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(navi)
    }
    if (navi != null) lastNavi = navi
    var lastCruise by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf(cruise)
    }
    if (cruise != null) lastCruise = cruise
    // 车速环数据源（导航/巡航两态统一右下）；同样需要退场快照
    var lastSpeed by androidx.compose.runtime.remember {
        androidx.compose.runtime.mutableStateOf<Pair<Int, Int>?>(null)
    }
    val speedNow: Pair<Int, Int>? = navi?.let { it.speedKmh to it.limitKmh }
        ?: cruise?.let { it.speedKmh to it.limitKmh }
    if (speedNow != null) lastSpeed = speedNow
    val naviActive = navi != null
    // 全览态：显示「返回导航视角」胶囊
    val showReturnToNavigation by CarMapControl.followPaused.collectAsState()
    val g = CarUiGeometry
    // 转向卡 UI 缩放：宿主 dpi 补偿（<160 时对齐模拟器表面像素观感）/ 真车手动
    // 覆盖（amapilot_car_ui_scale，10s 缓存）；见 carUiScale KDoc
    val uiScale = carUiScale(androidx.compose.ui.platform.LocalContext.current)
    // ── 尺寸/可见区变化平滑过渡：动画化 metrics 本身，派生位置协同滑动 ──
    val spec = tween<Int>(CarUiGeometry.RESIZE_ANIM_MS, easing = FastOutSlowInEasing)
    val animW by animateIntAsState(metrics.width, spec, label = "carSurfaceW")
    val animH by animateIntAsState(metrics.height, spec, label = "carSurfaceH")
    val animL by animateIntAsState(metrics.insetLeft, spec, label = "carInsetL")
    val animT by animateIntAsState(metrics.insetTop, spec, label = "carInsetT")
    val animR by animateIntAsState(metrics.insetRight, spec, label = "carInsetR")
    val animB by animateIntAsState(metrics.insetBottom, spec, label = "carInsetB")
    val m = if (animW == metrics.width && animH == metrics.height &&
        animL == metrics.insetLeft && animT == metrics.insetTop &&
        animR == metrics.insetRight && animB == metrics.insetBottom
    ) {
        metrics
    } else {
        metrics.copy(
            width = animW, height = animH,
            insetLeft = animL, insetTop = animT,
            insetRight = animR, insetBottom = animB
        )
    }
    val cardW = g.navCardWidth(m).dp

    Box(Modifier.fillMaxSize()) {
        // 叠加层配色（与底图昼夜同源）
        val c = carPalette()
        indoorFix?.takeIf {
            android.os.SystemClock.elapsedRealtime() - it.timestampMs in 0L..5_000L
        }?.let { fix ->
            Surface(
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp),
                shape = RoundedCornerShape(12.dp),
                color = c.bg,
            ) {
                Text(
                    "${if (fix.source == "debug-replay") "INDOOR SAMPLE" else "室内"} ${fix.floor} · ±${fix.accuracyMeters.toInt()}m",
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                    color = c.textPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        if (navi != null && routeSel == null) {
            // Read the camera tick so every camera movement reprojects the fixed-size layer.
            cameraTick
            FixedNavigationMapElements(
                state = navi,
                routeSteps = routeSteps,
                trafficLights = trafficLights,
                routePoints = routePoints,
                currentLocation = naviLocation?.coord?.let { LatLng(it.latitude, it.longitude) },
                project = CarMapControl.routeProjection(),
                modifier = Modifier.fillMaxSize(),
            )
        }

        // ── 搜索入口 = 宿主 rail 搜索 chip（旋钮/触摸共通道）；只留状态 pill ──

        // ── 搜索状态 pill（算路中…/搜索中…/重新算路中… 反馈；顶部水平居中） ──
        val pillText = searchStatus ?: routeSelectStatus
        if (pillText != null) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = c.bg,
                modifier = Modifier
                    .offset(
                        x = ((m.left + m.right) / 2 - 90).dp,
                        y = g.searchPillY(m).dp
                    )
                    .width(180.dp)
                    .height(32.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text(
                        pillText,
                        color = c.textSecondary,
                        fontSize = 12.sp,
                        maxLines = 1
                    )
                }
            }
        }

        // ── 选路自绘层（路线线/序号徽标：投影 Canvas 跟相机） ──
        if (routeSel != null) {
            SelectGraphicsLayer(c.badgeBg, c.badgeText)
        }

        // ── 车速环（展示；导航+巡航统一右下·竖排左侧。选路态隐藏，与卡片一致） ──
        AnimatedVisibility(
            visible = speedNow != null && routeSel == null && g.speedBadgeFits(m, logoSize.width, logoSize.height),
            enter = fadeIn(androidx.compose.animation.core.tween(220)) + slideInVertically(androidx.compose.animation.core.tween(220)) { it / 4 },
            exit = fadeOut(androidx.compose.animation.core.tween(160)) + slideOutVertically(androidx.compose.animation.core.tween(160)) { it / 4 }
        ) {
            lastSpeed?.let { (speed, limit) ->
                CarSpeedBadge(
                    speed, limit,
                    modifier = Modifier.offset(
                        x = g.speedBadgeX(m).dp,
                        y = g.speedBadgeY(m, logoSize.width, logoSize.height).dp
                    )
                )
            }
        }

        // ── 转向卡（导航态，左上；车道条同自绘。选路态隐藏：路线信息优先） ──
        AnimatedVisibility(
            visible = navi != null && routeSel == null,
            enter = fadeIn(androidx.compose.animation.core.tween(220)) + slideInVertically(androidx.compose.animation.core.tween(220)) { it / 4 },
            exit = fadeOut(androidx.compose.animation.core.tween(160)) + slideOutVertically(androidx.compose.animation.core.tween(160)) { it / 4 }
        ) {
            lastNavi?.let { nv ->
            CarTurnCard(
                nv, lanes,
                // 宽度不随 uiScale：恒等于路程卡/宿主卡宽（宽度一致优先，用户定稿），
                // 只有字号/图标/内边距随 uiScale 放大
                cardWidth = g.turnCardWidth(m).dp,
                uiScale = uiScale,
                modifier = Modifier.offset(
                    x = g.turnCardX(m).dp,
                    y = g.turnCardTop(m).dp
                )
            )
            }
        }

        // ── 复合行程卡：宿主渲染（自带 ✕ 且旋钮可焦）；自绘整卡仅兜底 ──
        AnimatedVisibility(
            visible = navi != null && routeSel == null && !CarMapControl.hostTripCard,
            enter = fadeIn(androidx.compose.animation.core.tween(220)) + slideInVertically(androidx.compose.animation.core.tween(220)) { it / 4 },
            exit = fadeOut(androidx.compose.animation.core.tween(160)) + slideOutVertically(androidx.compose.animation.core.tween(160)) { it / 4 }
        ) {
            lastNavi?.let { nv ->
            val cardH = g.navCardHeight(m)
            CarNaviCard(
                nv,
                cardWidth = cardW,
                cardHeight = cardH.dp,
                showSub = cardH == CarUiGeometry.NAV_CARD_H_FULL,
                showTime = cardH != CarUiGeometry.NAV_CARD_H_MICRO,
                btnGap = g.navCardBtnGap(m).dp,
                modifier = Modifier.offset(
                    x = g.navCardX(m).dp,
                    y = g.navCardTop(m).dp
                )
            )
            }
        }

        // ── 全览返回胶囊（底部水平居中；点击/空点地图/⌖/再按⛶ 均返回导航视角） ──
        AnimatedVisibility(
            visible = showReturnToNavigation && navi != null && routeSel == null,
            enter = fadeIn(androidx.compose.animation.core.tween(220)) + slideInVertically(androidx.compose.animation.core.tween(220)) { it / 4 },
            exit = fadeOut(androidx.compose.animation.core.tween(160)) + slideOutVertically(androidx.compose.animation.core.tween(160)) { it / 4 }
        ) {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = c.bg,
                modifier = Modifier
                    .offset(
                        x = g.overviewPillX(m).dp,
                        y = g.overviewPillTop(m).dp
                    )
                    .width(g.OVERVIEW_PILL_W.dp)
                    .height(g.OVERVIEW_PILL_H.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        androidx.compose.ui.res.painterResource(R.drawable.ic_car_recenter),
                        contentDescription = null,
                        tint = CarAccent,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("返回导航视角", color = c.textPrimary, fontSize = 13.sp)
                }
            }
        }

        // ── 搜索弹出卡片：状态行 + 模式行(导航态) + 网格；窄窗降单列 ──
        // 选路面板已迁宿主 MWCT 侧栏 ListTemplate（旋钮可焦、触摸可点；自绘表面
        // 进不了宿主焦点系统）
    }
}

@Composable
private fun FixedNavigationMapElements(
    state: NaviState,
    routeSteps: List<NaviSession.RouteStep>,
    trafficLights: List<LatLng>,
    routePoints: List<LatLng>?,
    currentLocation: LatLng?,
    project: ((LatLng) -> androidx.compose.ui.geometry.Offset?)?,
    modifier: Modifier,
) {
    if (project == null) return

    val route = routePoints.orEmpty()
    val currentIndex = currentLocation?.let { nearestRoutePointIndex(route, it) } ?: 0
    val currentRoad = state.currentRoad.trim()
    val upcomingRoadLabels = buildList {
        var previousRoad = currentRoad
        routeSteps.drop((state.stepIndex + 1).coerceAtMost(routeSteps.size)).forEach { step ->
            val road = step.roadName.trim()
            if (road.isNotEmpty() && road != previousRoad && step.labelLat != 0.0 && step.labelLng != 0.0) {
                add(road to LatLng(step.labelLat, step.labelLng))
                previousRoad = road
            }
        }
        val nextRoad = state.nextRoad.trim()
        if (nextRoad.isNotEmpty() && nextRoad != currentRoad && none { it.first == nextRoad }) {
            routeSteps.getOrNull(state.stepIndex + 1)?.let { step ->
                if (step.labelLat != 0.0 && step.labelLng != 0.0) {
                    add(nextRoad to LatLng(step.labelLat, step.labelLng))
                }
            }
        }
    }
    val palette = carPalette()
    val density = androidx.compose.ui.platform.LocalDensity.current

    Canvas(modifier) {
        drawIntoCanvas { canvas ->
        val labelPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            // Match the SDK road-label treatment: dark gray glyphs with a light
            // outline that stays readable over roads and building fills.
            color = android.graphics.Color.rgb(92, 101, 112)
            textSize = with(density) { 14.dp.toPx() }
            typeface = android.graphics.Typeface.DEFAULT
            style = android.graphics.Paint.Style.FILL
        }
        val labelOutlinePaint = android.graphics.Paint(labelPaint).apply {
            color = android.graphics.Color.argb(235, 255, 255, 255)
            style = android.graphics.Paint.Style.STROKE
            strokeWidth = with(density) { 3.dp.toPx() }
            strokeJoin = android.graphics.Paint.Join.ROUND
        }
        val lightHousingPaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
            color = android.graphics.Color.argb(220, 35, 35, 35)
            style = android.graphics.Paint.Style.FILL
        }
        val lightColors = intArrayOf(
            android.graphics.Color.rgb(220, 65, 65),
            android.graphics.Color.rgb(220, 175, 55),
            android.graphics.Color.rgb(70, 190, 105),
        )

        fun drawRoadLabel(name: String, point: LatLng, baselineOffset: Float) {
            if (name.isBlank() || route.isEmpty()) return
            val routeIndex = nearestRoutePointIndex(route, point)
            val offset = project(route[routeIndex]) ?: return
            if (offset.x !in 0f..size.width || offset.y !in 0f..size.height) return
            val angle = routeBearingOnScreen(route, routeIndex, project)
            val readableAngle = if (angle > 90f || angle < -90f) angle + 180f else angle
            val nativeCanvas = canvas.nativeCanvas
            nativeCanvas.save()
            nativeCanvas.rotate(readableAngle, offset.x, offset.y)
            val x = offset.x + with(density) { 12.dp.toPx() }
            val y = offset.y + with(density) { baselineOffset.dp.toPx() }
            nativeCanvas.drawText(name, x, y, labelOutlinePaint)
            nativeCanvas.drawText(name, x, y, labelPaint)
            nativeCanvas.restore()
        }

        // The app-owned route labels can replace SDK route text when an exported
        // custom map style hides base-map labels. They use route step coordinates
        // and remain fixed-size in screen space.
        if (currentLocation != null && currentRoad.isNotEmpty()) {
            drawRoadLabel(currentRoad, currentLocation, -18f)
        }
        upcomingRoadLabels.forEach { (name, point) ->
            drawRoadLabel(name, point, -18f)
        }

        val maxLightDistanceMeters = 900.0
        trafficLights.forEach { point ->
            val lightIndex = nearestRoutePointIndex(route, point)
            if (route.isNotEmpty() && lightIndex < currentIndex) return@forEach
            if (route.isNotEmpty() && routeDistanceMeters(route, currentIndex, lightIndex) > maxLightDistanceMeters) {
                return@forEach
            }
            val routePoint = route.getOrNull(lightIndex) ?: return@forEach
            // SDK lightList coordinates can be several meters off the route centerline.
            // Draw the indicator on the route point after rejecting clearly unrelated points.
            if (distanceMeters(point, routePoint) > 35.0) return@forEach
            val offset = project(routePoint) ?: return@forEach
            val horizontalPadding = with(density) { 24.dp.toPx() }
            val verticalPadding = with(density) { 12.dp.toPx() }
            if (offset.x !in -horizontalPadding..size.width + horizontalPadding ||
                offset.y !in -verticalPadding..size.height + verticalPadding
            ) return@forEach

            canvas.nativeCanvas.drawRoundRect(
                offset.x - with(density) { 18.dp.toPx() },
                offset.y - with(density) { 6.dp.toPx() },
                offset.x + with(density) { 18.dp.toPx() },
                offset.y + with(density) { 6.dp.toPx() },
                with(density) { 6.dp.toPx() },
                with(density) { 6.dp.toPx() },
                lightHousingPaint
            )
            lightColors.forEachIndexed { index, color ->
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    this.color = color
                    alpha = 210
                }
                val lightSpacing = with(density) { 10.dp.toPx() }
                canvas.nativeCanvas.drawCircle(
                    offset.x - lightSpacing + index * lightSpacing,
                    offset.y,
                    with(density) { 3.5.dp.toPx() },
                    paint,
                )
            }
        }
        }
    }
}

private fun routeBearingOnScreen(
    route: List<LatLng>,
    index: Int,
    project: (LatLng) -> androidx.compose.ui.geometry.Offset?,
): Float {
    if (route.size < 2) return 0f
    val fromIndex = (index - 1).coerceAtLeast(0)
    val toIndex = (index + 1).coerceAtMost(route.lastIndex)
    val from = project(route[fromIndex]) ?: return 0f
    val to = project(route[toIndex]) ?: return 0f
    return Math.toDegrees(kotlin.math.atan2((to.y - from.y).toDouble(), (to.x - from.x).toDouble())).toFloat()
}

private fun nearestRoutePointIndex(route: List<LatLng>, point: LatLng): Int {
    if (route.isEmpty()) return 0
    var bestIndex = 0
    var bestDistance = Double.POSITIVE_INFINITY
    route.forEachIndexed { index, candidate ->
        val lat = candidate.latitude - point.latitude
        val lng = (candidate.longitude - point.longitude) * kotlin.math.cos(Math.toRadians(point.latitude))
        val distance = lat * lat + lng * lng
        if (distance < bestDistance) {
            bestDistance = distance
            bestIndex = index
        }
    }
    return bestIndex
}

private fun distanceMeters(a: LatLng, b: LatLng): Double {
    val lat = Math.toRadians(b.latitude - a.latitude)
    val lng = Math.toRadians(b.longitude - a.longitude)
    val h = kotlin.math.sin(lat / 2) * kotlin.math.sin(lat / 2) +
        kotlin.math.cos(Math.toRadians(a.latitude)) *
        kotlin.math.cos(Math.toRadians(b.latitude)) *
        kotlin.math.sin(lng / 2) * kotlin.math.sin(lng / 2)
    return 6_371_000.0 * 2.0 * kotlin.math.atan2(kotlin.math.sqrt(h), kotlin.math.sqrt(1.0 - h))
}

private fun routeDistanceMeters(route: List<LatLng>, fromIndex: Int, toIndex: Int): Double {
    if (route.size < 2 || toIndex <= fromIndex) return 0.0
    var distance = 0.0
    for (index in fromIndex until toIndex.coerceAtMost(route.lastIndex)) {
        val from = route[index]
        val to = route[index + 1]
        val lat = Math.toRadians(to.latitude - from.latitude)
        val lng = Math.toRadians(to.longitude - from.longitude)
        val a = kotlin.math.sin(lat / 2) * kotlin.math.sin(lat / 2) +
            kotlin.math.cos(Math.toRadians(from.latitude)) *
            kotlin.math.cos(Math.toRadians(to.latitude)) *
            kotlin.math.sin(lng / 2) * kotlin.math.sin(lng / 2)
        distance += 6_371_000.0 * 2.0 * kotlin.math.atan2(kotlin.math.sqrt(a), kotlin.math.sqrt(1.0 - a))
    }
    return distance
}

/** 导航按钮行单钮（圆形底 + accent 图标，与卡片同风格、随昼夜）。 */
@Composable
private fun NavActionButton(
    painter: androidx.compose.ui.graphics.painter.Painter,
    key: String,
    active: Boolean = false,
) {
    val c = carPalette()
    // 旋钮/宿主 chip 选中同步高亮（按下点亮 600ms）；[active] = 模式态常亮
    val flash by CarMapControl.actionFlash.collectAsState()
    val lit = flash == key || active
    // 半透明圆底；选中/焦点 = accent 圆环 + 浅染底（实心填充会吞掉圆形轮廓）
    Surface(
        shape = androidx.compose.foundation.shape.CircleShape,
        color = if (lit) CarAccent.copy(alpha = 0.22f)
        else c.btnIdle,
        border = androidx.compose.foundation.BorderStroke(
            if (lit) 2.dp else 0.dp,
            if (lit) CarAccent else androidx.compose.ui.graphics.Color.Transparent
        ),
        modifier = Modifier.size(CarUiGeometry.NAV_BTN_ROW.dp)
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter,
                contentDescription = null,
                tint = if (lit) CarAccent else c.textPrimary,
                modifier = Modifier.size(22.dp)
            )
        }
    }
}

/** 转向卡（方向信息）：距离 24sp / 路名 24sp / 「沿 X」12sp——**字号与路程卡对齐**
 *  （多车型约定，2026-12 三轮定稿）：对齐宿主 title 的 **sp 档位**而非固定 px——
 *  宿主卡字体随车型（屏幕密度/宿主版本/OEM）变化且无 API 可探测，但按 car-app
 *  密度契约宿主 chrome 与 app surface 共用同一 dp 标尺；D=160 校准点（DHU）宿主
 *  title ≈24sp 档（墨迹 22px），路名 24sp 同档复现。上报失真（逻辑密度 < 物理，
 *  789d7ea 实车"偏小"根因）的车型由 carUiScale=160/D 补偿；个别车型再经
 *  amapilot_car_ui_scale 手动档微调。字形差异：CJK 墨迹 ≈0.92em（路名与 title
 *  同高）、数字 ≈0.72em 天然偏矮（距离行靠蓝色 accent 维持主视觉）；「沿 X」
 *  12sp = 路程卡副行档。28/19/14 一瞥可读档实车偏大已废。
 *  [cardWidth] 恒等于路程卡/宿主卡宽（宽度一致优先，不随 uiScale 缩放；宽度本就
 *  运行时跟踪宿主卡列宽 = insetLeft−10，逐车型自适应）。
 *  注：卡实际高度随 uiScale 增长，矮窗下行程卡三档判断（TURN_CARD_H 常量）保守
 *  低估 ~30dp；hostTripCard=true 定稿后自绘行程卡仅兜底，矮窗+兜底+放大三条件
 *  叠加才可能贴边，可接受。 */
@Composable
private fun CarTurnCard(
    navi: NaviState,
    lanes: List<NaviSession.LaneCell>,
    cardWidth: Dp,
    uiScale: Float,
    modifier: Modifier = Modifier,
) {
    val c = carPalette()
    Surface(
        shape = RoundedCornerShape(20.dp),
        color = c.bg,
        // 与路程卡同宽同左缘（Google 式上下对齐）
        modifier = modifier.width(cardWidth)
    ) {
        Column(Modifier.padding(horizontal = (14 * uiScale).dp, vertical = (10 * uiScale).dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                NavigationManeuverIcon(navi, CarAccent, Modifier.size((46 * uiScale).dp))
                Spacer(Modifier.width((10 * uiScale).dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        // 停止线口径（MANEUVER_LEAD_M）：引擎机动点 ≈ 路口中心，
                        // 驾驶语义的转向在停止线——倒计时与用户空间预期一致
                        text = naviDistanceText(navi.maneuverRemainMeters()),
                        color = CarAccent,
                        fontSize = (24 * uiScale).sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1
                    )
                    // 动作+下一路名；两者皆空时整行隐藏（卡片本身已表达导航态）
                    // 字号 24sp = 宿主 title 的 sp 档（多车型约定：非固定 px，按密度
                    // 契约对齐档位；D=160 校准点 CJK 墨迹 22px = title 实测，
                    // 2026-12 定稿"路名行对齐 title"）
                    navi.maneuverLine()?.let { line ->
                        Text(
                            text = line,
                            color = c.textPrimary,
                            fontSize = (24 * uiScale).sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    navi.alongLine()?.let { along ->
                        Text(
                            text = along,
                            color = c.textSecondary,
                            fontSize = (12 * uiScale).sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            // 车道行：距 maneuver 过远不展示（提前推送的匝道车道与路面标线不符）；
            // 车道组无人能执行机动方向（窄路借道）照常显示但全灰。判定同源 LaneDirections
            NavigationLaneVisibility(navi, lanes) { laneState, visibleLanes ->
                com.amapilot.ui.components.LaneRow(
                    lanes = visibleLanes,
                    active = com.amapilot.navigation.activeLaneDir(laneState.iconType),
                    slight = com.amapilot.navigation.isSlightManeuver(laneState.iconType),
                    linksToManeuver = laneState.linksToManeuver,
                    stepRemainMeters = laneState.stepRemainMeters,
                    linkRemainMeters = laneState.linkRemainMeters,
                    iconSize = (26 * uiScale).dp,
                    separatorHeight = (46 * uiScale).dp,
                    accent = CarAccent,
                    inactive = c.laneGray,
                    separatorColor = c.laneGray,
                    horizontalPadding = 0.dp,
                    verticalPadding = 6.dp
                )
            }
        }
    }
}

/**
 * 复合行程卡：剩余时间大字 + 距离·ETA 行 + 卡内嵌按钮行（矮窗简档隐藏距离·ETA 行
 * 但保留按钮行）。
 */
@Composable
private fun CarNaviCard(
    navi: NaviState,
    cardWidth: Dp,
    cardHeight: Dp,
    showSub: Boolean,
    showTime: Boolean,
    btnGap: Dp,
    modifier: Modifier = Modifier,
) {
    val c = carPalette()
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = c.bg,
        modifier = modifier.size(cardWidth, cardHeight)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(
                    horizontal = 12.dp,
                    vertical = CarUiGeometry.NAV_CARD_PAD.dp
                )
        ) {
            if (showTime) {
                // 时间大字 = 卡片主视觉（accent 色）
                Text(
                    text = naviDurationText(navi.routeRemainSeconds),
                    color = CarAccent,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            if (showSub) {
                Text(
                    text = "${naviDistanceText(navi.routeRemainMeters)} · " +
                        formatCarEta(navi.routeRemainSeconds),
                    color = c.textSecondary,
                    fontSize = 12.sp
                )
            }
            Spacer(Modifier.weight(1f))
            // 卡内四圆钮：✕ 取消 / ⑂ 选路 / 📍 途经点 / 🔍 搜索（仅兜底态用整卡四钮）
            val wp by CarMapControl.waypointMode.collectAsState()
            Row(horizontalArrangement = Arrangement.spacedBy(btnGap)) {
                NavActionButton(androidx.compose.ui.res.painterResource(R.drawable.ic_car_close), "cancel")
                NavActionButton(androidx.compose.ui.res.painterResource(R.drawable.ic_car_routes), "routes")
                NavActionButton(
                    androidx.compose.ui.res.painterResource(R.drawable.ic_car_waypoint),
                    "waypoint",
                    active = wp
                )
                NavActionButton(androidx.compose.ui.res.painterResource(R.drawable.ic_car_search), "search")
            }
        }
    }
}

/** 预计到达时刻（HH:MM，本地时区）：复合卡距离·ETA 行用。 */
private fun formatCarEta(remainSeconds: Int): String {
    val cal = java.util.Calendar.getInstance()
        .apply { add(java.util.Calendar.SECOND, remainSeconds) }
    return String.format(
        "%02d:%02d",
        cal.get(java.util.Calendar.HOUR_OF_DAY),
        cal.get(java.util.Calendar.MINUTE)
    )
}

/** 车机车速环 = 共用 [com.amapilot.ui.components.SpeedRing] 的车机配色封装：
 *  尺寸同源 [CarUiGeometry.SPEED_BADGE_SIZE]；底/文字随昼夜（与卡片同源），
 *  仅显示当前车速，超速分档变色。 */
@Composable
private fun CarSpeedBadge(speedKmh: Int, limitKmh: Int, modifier: Modifier = Modifier) {
    val c = carPalette()
    com.amapilot.ui.components.SpeedRing(
        speedKmh = speedKmh,
        limitKmh = limitKmh,
        modifier = modifier,
        size = CarUiGeometry.SPEED_BADGE_SIZE.dp,
        ringColor = CarAccent,
        bgColor = c.bg,
        textColor = c.textPrimary,
        subTextColor = c.textSecondary,
        speedFontSize = 20.sp,
        unitFontSize = 8.sp,
        stackLabels = true
    )
}
