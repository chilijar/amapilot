package com.amapilot.navigation

import kotlin.math.roundToInt

import android.widget.FrameLayout
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.MapView
import com.amap.api.maps.model.CameraPosition
import com.amap.api.maps.model.LatLng
import com.amap.api.maps.model.MyLocationStyle
import com.amap.api.maps.model.PolylineOptions
import com.amapilot.map.MapHolder
import com.amapilot.map.PhoneMapCamera
import com.amapilot.map.observeIndoorBuilding
import com.amapilot.map.selectIndoorFloor
import com.amapilot.ui.DebugGarageNavigation
import com.amapilot.navigation.sdk.PhoneCameraMode
import com.amapilot.navigation.sdk.PhoneSdkNaviView
import com.amapilot.ui.components.NavigationLaneVisibility
import com.amapilot.ui.components.NavigationManeuverIcon
import com.amapilot.ui.components.SpeedRing
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * 手机巡航与 TBT 共用的驾驶地图。切换模式只替换定位源、路线图层和界面叠加层。
 *
 * @param emulator 模拟器用模拟导航
 * @param destination 终点坐标（途经点/策略重算用）
 * @param initialPathId 地图页选中的路线 ID（导航开始前选中）
 * @param waypoints 途经点（策略重算沿用）
 * @param destinationName 终点展示名（车机仪表盘/HUD 行程用；空=未知）
 * @param planFromCruise 从巡航选定目的地后，在同一张地图上等待路线计算
 * @param onExit 手动退出当前模式
 * @param onArrived 通知调用方清空已完成路线；到达后的巡航移交由 [NaviSession] 调度
 */
@Composable
fun PhoneDrivingScreen(
    navigating: Boolean,
    emulator: Boolean,
    destination: LatLng? = null,
    initialPathId: Int? = null,
    waypoints: List<NaviWaypoint> = emptyList(),
    destinationName: String = "",
    planFromCruise: Boolean,
    isNight: Boolean = false,
    onExit: () -> Unit,
    onArrived: () -> Unit,
    onCruiseSearch: () -> Unit,
    onPlanFinished: (Boolean) -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val navi by NaviSession.state.collectAsState()
    val indoorFix by IndoorFixSession.fix.collectAsState()
    val lanes by NaviSession.lanes.collectAsState()
    val mapView = remember { MapHolder.acquire(context) }
    // 算路前保留巡航最后一拍；离开巡航会清空会话位置。
    val lastCruisePosition = remember(planFromCruise) {
        if (planFromCruise) CruiseSession.location.value?.coord?.let { LatLng(it.latitude, it.longitude) }
        else null
    }
    val showingNavigation = navigating && !planFromCruise
    val showingNavigationNow by rememberUpdatedState(showingNavigation)
    val locationSource = remember(mapView) { drivingLocationSource { showingNavigationNow } }
    var indoorBuilding by remember(mapView) {
        androidx.compose.runtime.mutableStateOf<com.amap.api.maps.model.IndoorBuildingInfo?>(null)
    }
    var panelExpanded by remember(navigating) { androidx.compose.runtime.mutableStateOf(false) }
    var chromeShown by remember { androidx.compose.runtime.mutableStateOf(false) }
    LaunchedEffect(Unit) { chromeShown = true }

    DisposableEffect(navigating) {
        if (navigating && !planFromCruise && !NaviSession.isActive) {
            if (CruiseSession.isActive) CruiseSession.stop()
            NaviSession.start(context, emulator, destination, initialPathId, waypoints, destinationName)
        } else if (!navigating && !CruiseSession.isActive && !NaviSession.isActive) {
            CruiseSession.start(context, emulator)
        }
        onDispose {
            // 移交车机时仅让出显示；没有 Surface 也可能已接管会话。
            if (!com.amapilot.auto.CarMapControl.carConnected.value &&
                !com.amapilot.auto.CarMapControl.carSessionActive.value
            ) {
                if (navigating && NaviSession.isActive) NaviSession.stop()
                if (!navigating && CruiseSession.isActive) CruiseSession.stop()
            }
        }
    }

    LaunchedEffect(planFromCruise) {
        if (!planFromCruise) return@LaunchedEffect
        if (NaviSession.isActive) {
            onPlanFinished(true)
            return@LaunchedEffect
        }
        val from = lastCruisePosition ?: com.amapilot.map.SystemLocations.lastKnownGcj(context)
        if (CruiseSession.isActive) CruiseSession.stop()
        val route = try {
            if (from != null && destination != null) {
                kotlinx.coroutines.withTimeoutOrNull(15_000L) {
                    RoutePlanner(context).planDriveRoutes(from, destination).firstOrNull()
                }
            } else null
        } catch (e: RouteException) {
            android.util.Log.w("PhoneDrivingScreen", "Cruise route planning failed", e)
            null
        }
        if (route != null) {
            NaviSession.start(context, emulator, destination, route.pathId, destinationName = destinationName)
        } else {
            android.widget.Toast.makeText(
                context, "算路失败，已返回巡航", android.widget.Toast.LENGTH_SHORT
            ).show()
        }
        onPlanFinished(route != null)
    }

    LaunchedEffect(navigating, navi.arrived) {
        if (navigating && navi.arrived) onArrived()
    }

    LaunchedEffect(indoorFix?.floor, indoorBuilding?.poiid) {
        val fixFloor = indoorFix?.floor?.let(::parseIndoorFloorIndex) ?: return@LaunchedEffect
        val building = indoorBuilding ?: return@LaunchedEffect
        mapView.map.selectIndoorFloor(building, fixFloor)?.let { indoorBuilding = it }
    }

    LaunchedEffect(isNight) {
        mapView.map.setMapType(
            if (isNight) com.amap.api.maps.AMap.MAP_TYPE_NAVI_NIGHT
            else com.amap.api.maps.AMap.MAP_TYPE_NAVI
        )
    }

    if (showingNavigation) {
        PhoneSdkNavigationScreen(
            navi = navi,
            lanes = lanes,
            onExit = onExit,
            isNight = isNight,
        )
        return
    }

    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> {
                    if (!com.amapilot.auto.CarMapControl.carConnected.value &&
                        !com.amapilot.auto.CarMapControl.carSessionActive.value
                    ) mapView.onPause()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            // 共享 MapView：离屏只摘视图，不销毁引擎（销毁后重建需 40~90s）
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 相机三态（与车机 toggle 同语义）：FOLLOW=3D 车头朝上 / NORTH=2D 正北 /
        // OVERVIEW=全览；拖动 → followPaused，拖偏态再点 = 回当前态标准视角
        //（跟随=斜向跟随、北向上=正北、全览=重取景），第二激活才切换模式
        var cameraMode by remember { androidx.compose.runtime.mutableStateOf(TbtCameraMode.FOLLOW) }
        var followPaused by remember { androidx.compose.runtime.mutableStateOf(false) }
        // 最近一次地图手势时刻：拖偏/缩放后闲置满 [USER_CAM_IDLE_MS] 自动恢复跟随
        var lastTouchMs by remember { androidx.compose.runtime.mutableStateOf(0L) }
        val camera = remember(mapView) { PhoneMapCamera(mapView.map) }
        var lastPosition by remember { androidx.compose.runtime.mutableStateOf<LatLng?>(null) }
        var lastBearing by remember { androidx.compose.runtime.mutableStateOf(0f) }
        var viewport by remember { androidx.compose.runtime.mutableStateOf(IntSize.Zero) }
        var cardBottom by remember { androidx.compose.runtime.mutableStateOf(0) }
        var barTop by remember { androidx.compose.runtime.mutableStateOf(0) }
        // 跟随态自适应 zoom（与车机单一来源 [AutoZoom]；初值 = 常规上限档）
        var followZoom by remember {
            androidx.compose.runtime.mutableStateOf(com.amapilot.navigation.AutoZoom.MAX)
        }
        // 路线步骤预览模式：previewIndex 非空=预览该步（地图跳路口、顶部步骤卡、底部预览栏）
        var previewIndex by remember(navigating) { androidx.compose.runtime.mutableStateOf<Int?>(null) }
        val steps by NaviSession.routeSteps.collectAsState()
        val previewStep = previewIndex?.let { steps.getOrNull(it) }
        val previewActive by androidx.compose.runtime.rememberUpdatedState(previewStep != null)
        var showSteps by remember(navigating) { androidx.compose.runtime.mutableStateOf(false) }
        LaunchedEffect(viewport, cardBottom, barTop, cameraMode, previewActive, followPaused) {
            if (viewport.width <= 0 || viewport.height <= 0) return@LaunchedEffect
            if (followPaused && cameraMode == TbtCameraMode.FOLLOW && !previewActive) return@LaunchedEffect
            val y = if (cameraMode == TbtCameraMode.FOLLOW && !previewActive) {
                phoneFollowAnchorY(viewport.height, cardBottom, barTop)
            } else {
                viewport.height / 2
            }
            mapView.map.setPointToCenter(viewport.width / 2, y)
        }
        LaunchedEffect(previewStep) {
            val step = previewStep ?: return@LaunchedEffect
            camera.animate(
                com.amap.api.maps.CameraUpdateFactory.newLatLngZoom(LatLng(step.lat, step.lng), 17f),
                400
            )
        }
        AndroidView(
            factory = {
                MapHolder.reset(mapView).map.apply {
                    // Reset clears the map's global listeners, so attach the indoor observer here.
                    observeIndoorBuilding { info ->
                        indoorBuilding = info
                        val requestedFloor = DebugGarageNavigation.requestedFloor.value
                            ?: indoorFix?.floor?.let(::parseIndoorFloorIndex)
                        if (info != null && requestedFloor != null) {
                            selectIndoorFloor(info, requestedFloor)?.let { indoorBuilding = it }
                        }
                    }
                    uiSettings.isZoomControlsEnabled = false
                    showBuildings(false)
                    isTrafficEnabled = true
                    // 拖动地图：暂停当前态的相机跟随（箭头仍随定位更新）；
                    // 手势续期——闲置满 USER_CAM_IDLE_MS 自动恢复跟随（回中钮随时回正）
                    setOnMapTouchListener { event ->
                        if (event.action == android.view.MotionEvent.ACTION_MOVE) {
                            camera.cancel()
                            followPaused = true
                            lastTouchMs = android.os.SystemClock.elapsedRealtime()
                        }
                    }
                    if (!navigating) {
                        com.amapilot.map.SystemLocations.lastKnownGcj(context)?.let { seed ->
                            val target = cameraPosition?.target
                            if (target == null || com.amapilot.map.farApart(target, seed)) {
                                moveCamera(CameraUpdateFactory.newCameraPosition(
                                    CameraPosition(seed, CRUISE_ZOOM, 55f, 0f)
                                ))
                            }
                        }
                    }
                    setLocationSource(locationSource)
                    // SDK 图标/精度圈透明化，箭头与相机自控
                    myLocationStyle = MyLocationStyle()
                        .myLocationType(MyLocationStyle.LOCATION_TYPE_SHOW)
                        .myLocationIcon(transparentDescriptor(context))
                        .radiusFillColor(android.graphics.Color.TRANSPARENT)
                        .strokeColor(android.graphics.Color.TRANSPARENT)
                        .strokeWidth(0f)
                    isMyLocationEnabled = true
                }
                mapView
            },
            onRelease = { locationSource.deactivate() },
            modifier = Modifier.fillMaxSize().onSizeChanged { viewport = it }
        )
        var arrowMarker by remember { androidx.compose.runtime.mutableStateOf<com.amap.api.maps.model.Marker?>(null) }
        val arrowIcon = remember { arrowDescriptor(context) }
        var stepMarker by remember { androidx.compose.runtime.mutableStateOf<com.amap.api.maps.model.Marker?>(null) }
        val stepDotIcon = remember { com.amapilot.navigation.stepDotDescriptor() }
        // 把车位作为相机目标，交给引擎投影到可见地图区的锚点；缩放不改变锚点。
        fun followCamera(): com.amap.api.maps.model.CameraPosition? = lastPosition?.let { position ->
            if (cameraMode == TbtCameraMode.NORTH) {
                com.amap.api.maps.model.CameraPosition(position, 16f, 0f, 0f)
            } else {
                val zoom = if (showingNavigationNow) followZoom else CRUISE_ZOOM
                CameraPosition(position, zoom, 55f, lastBearing)
            }
        }

        fun recenter() {
            followPaused = false
            followCamera()?.let {
                camera.animate(com.amap.api.maps.CameraUpdateFactory.newCameraPosition(it), RECENTER_ANIM_MS)
            }
        }

        LaunchedEffect(followPaused, lastTouchMs, cameraMode, previewActive) {
            if (followPaused && !previewActive && cameraMode != TbtCameraMode.OVERVIEW) {
                val elapsed = android.os.SystemClock.elapsedRealtime() - lastTouchMs
                kotlinx.coroutines.delay((USER_CAM_IDLE_MS - elapsed).coerceAtLeast(0L))
                recenter()
            }
        }

        fun orientArrow(cameraBearing: Float) {
            arrowMarker?.rotateAngle = (cameraBearing - lastBearing + 360f) % 360f
        }

        DisposableEffect(mapView) {
            val listener = object : com.amap.api.maps.AMap.OnCameraChangeListener {
                override fun onCameraChange(position: com.amap.api.maps.model.CameraPosition) {
                    orientArrow(position.bearing)
                }
                override fun onCameraChangeFinish(position: com.amap.api.maps.model.CameraPosition) {
                    orientArrow(position.bearing)
                }
            }
            mapView.map.addOnCameraChangeListener(listener)
            onDispose {
                mapView.map.removeOnCameraChangeListener(listener)
                camera.cancel()
            }
        }

        fun fitOverviewCamera() {
            val pts = NaviSession.routePoints.value ?: return
            if (pts.size < 2) return
            // 2D 北向上：newLatLngBounds 保持当前 tilt/bearing——先显式归零
            mapView.map.moveCamera(com.amap.api.maps.CameraUpdateFactory.changeTilt(0f))
            mapView.map.moveCamera(com.amap.api.maps.CameraUpdateFactory.changeBearing(0f))
            val b = com.amap.api.maps.model.LatLngBounds.builder()
            pts.forEach { b.include(it) }
            camera.animate(
                com.amap.api.maps.CameraUpdateFactory.newLatLngBounds(
                    b.build(), TBT_OVERVIEW_PAD
                ),
                OVERVIEW_ANIM_MS
            )
        }

        LaunchedEffect(mapView, showingNavigation) {
            camera.cancel()
            // 全览依赖路线；巡航继续使用普通跟随或正北视角。
            if (!showingNavigation && cameraMode == TbtCameraMode.OVERVIEW) {
                cameraMode = TbtCameraMode.FOLLOW
                followPaused = false
            }
            val gearBox = AutoZoom.GearBox()
            var stopPosition: LatLng? = null
            var previousFix: LatLng? = null
            var firstFix = true
            val locations = if (showingNavigation) NaviSession.location else CruiseSession.location
            kotlinx.coroutines.flow.combine(locations, IndoorFixSession.fix) { loc, indoor ->
                loc to indoor
            }.collect { (l, sample) ->
                val indoor = sample?.takeIf {
                    android.os.SystemClock.elapsedRealtime() - it.timestampMs in 0L..5_000L
                }
                val coord = l?.coord
                val rawFix = coord?.let { LatLng(it.latitude, it.longitude) }
                if (rawFix == null && indoor == null) return@collect
                val fix = indoor?.position ?: rawFix ?: return@collect
                if (indoor != null) {
                    android.util.Log.d(
                        "IndoorFix",
                        "map consume source=${indoor.source} floor=${indoor.floor} " +
                            "pos=${indoor.position} acc=${indoor.accuracyMeters} " +
                            "nav=${rawFix?.latitude},${rawFix?.longitude}"
                    )
                }
                val navState = NaviSession.state.value
                val standstill = if (showingNavigation) navState.standstill else CruiseSession.state.value.standstill
                val held = stopPosition
                val position = held?.takeIf {
                    standstill && com.amap.api.maps.AMapUtils.calculateLineDistance(it, fix) <= 12f
                } ?: fix
                stopPosition = position.takeIf { standstill }
                lastBearing = when {
                    standstill && position === held -> lastBearing
                    indoor != null -> indoor.bearingDegrees ?: lastBearing
                    l?.roadBearing?.let { it in 0.1f..359.9f } == true -> l.roadBearing
                    l?.bearing?.let { it in 0.1f..359.9f } == true -> l.bearing
                    !showingNavigation -> cruiseBearing(previousFix, fix) ?: lastBearing
                    else -> lastBearing
                }
                previousFix = fix
                if (showingNavigation) {
                    val speed = navState.speedKmh.toFloat()
                    val gear = gearBox.update(speed, android.os.SystemClock.elapsedRealtime())
                    followZoom = AutoZoom.approach(
                        followZoom,
                        AutoZoom.target(speed, navState.stepRemainMeters.toFloat(), AutoZoom.GEAR_DIVE[gear])
                    )
                }
                lastPosition = position
                val marker = arrowMarker
                if (marker == null) {
                    arrowMarker = mapView.map.addMarker(
                        com.amap.api.maps.model.MarkerOptions()
                            .position(position)
                            .icon(arrowIcon)
                            .anchor(0.5f, 0.5f)
                            .setFlat(false)
                            .visible(!previewActive)
                    )
                } else {
                    marker.position = position
                }
                orientArrow(mapView.map.cameraPosition.bearing)
                if (cameraMode != TbtCameraMode.OVERVIEW && !followPaused && !previewActive) {
                    followCamera()?.let { target ->
                        val update = CameraUpdateFactory.newCameraPosition(target)
                        if (firstFix) camera.animate(update, DRIVING_ENTRY_ANIM_MS)
                        else camera.moveFollowing(update)
                    }
                }
                firstFix = false
            }
        }
        DisposableEffect(Unit) {
            onDispose {
                arrowMarker?.remove()
                stepMarker?.remove()
            }
        }
        androidx.compose.runtime.LaunchedEffect(previewStep) {
            arrowMarker?.isVisible = previewStep == null
        }
        androidx.compose.runtime.LaunchedEffect(previewStep) {
            stepMarker?.remove()
            stepMarker = previewStep?.let { s ->
                mapView.map.addMarker(
                    com.amap.api.maps.model.MarkerOptions()
                        .position(com.amap.api.maps.model.LatLng(s.lat, s.lng))
                        .icon(stepDotIcon)
                        .anchor(0.5f, 0.5f)
                )
            }
        }
        if (planFromCruise) {
            Surface(
                modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(12.dp),
                shape = RoundedCornerShape(24.dp),
            ) {
                Text("算路中…", Modifier.padding(horizontal = 20.dp, vertical = 12.dp))
            }
        } else if (!showingNavigation) {
            CruiseOverlay(
                chromeShown = chromeShown,
                following = !followPaused,
                onSearchClick = onCruiseSearch,
                onExit = onExit,
                onRecenter = ::recenter,
                onTopMeasured = { cardBottom = it },
                onBottomMeasured = { barTop = it },
            )
        }
        if (!showingNavigation) return@Box

        NavigationRouteOverlay(mapView, destination)
        indoorFix?.takeIf {
            android.os.SystemClock.elapsedRealtime() - it.timestampMs in 0L..5_000L
        }?.let { fix ->
            androidx.compose.material3.Surface(
                modifier = Modifier.align(Alignment.TopCenter).padding(top = 72.dp),
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.94f),
            ) {
                Text(
                    "室内样本 ${fix.floor} · ±${fix.accuracyMeters.toInt()}m",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                    style = MaterialTheme.typography.labelMedium,
                )
            }
        }
        indoorBuilding?.let { info ->
            val floors = com.amapilot.map.indoorFloors(info)
            if (floors.size > 1) {
                com.amapilot.ui.components.IndoorFloorPicker(
                    floors = floors,
                    activeIndex = info.activeFloorIndex,
                    onSelect = { floorIndex ->
                        mapView.map.selectIndoorFloor(info, floorIndex)
                            ?.let { indoorBuilding = it }
                    },
                    modifier = Modifier
                        .align(Alignment.CenterStart)
                        .padding(start = 12.dp)
                )
            }
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = chromeShown,
            enter = androidx.compose.animation.slideInVertically(
                androidx.compose.animation.core.tween(
                    com.amapilot.ui.theme.GmMotion.DurationLong,
                    easing = com.amapilot.ui.theme.GmMotion.EmphasizedDecelerate
                )
            ) { -it } + androidx.compose.animation.fadeIn(
                androidx.compose.animation.core.tween(com.amapilot.ui.theme.GmMotion.DurationMedium)
            ),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .onGloballyPositioned { cardBottom = it.boundsInParent().bottom.toInt() }
                .statusBarsPadding()
                .padding(
                    horizontal = PhoneNavigationLayout.overlayHorizontalPadding,
                    vertical = PhoneNavigationLayout.overlayVerticalPadding
                )
        ) {
            if (previewStep != null) StepPreviewCard(step = previewStep)
            else TurnCard(navi = navi, lanes = lanes)
        }
        // 左下角车速圆环：蓝环正常，红环超速；面板展开时淡出收起
        androidx.compose.animation.AnimatedVisibility(
            visible = chromeShown && !panelExpanded && previewStep == null,
            enter = androidx.compose.animation.fadeIn(
                androidx.compose.animation.core.tween(com.amapilot.ui.theme.GmMotion.DurationMedium)
            ) + androidx.compose.animation.slideInVertically(
                androidx.compose.animation.core.tween(
                    com.amapilot.ui.theme.GmMotion.DurationLong,
                    easing = com.amapilot.ui.theme.GmMotion.EmphasizedDecelerate
                )
            ) { it / 2 },
            exit = androidx.compose.animation.fadeOut(
                androidx.compose.animation.core.tween(com.amapilot.ui.theme.GmMotion.DurationShort)
            ) + androidx.compose.animation.slideOutVertically(
                androidx.compose.animation.core.tween(com.amapilot.ui.theme.GmMotion.DurationMedium)
            ) { it / 2 },
            modifier = Modifier
                .align(Alignment.BottomStart)
                .phoneSpeedRingPlacement()
        ) {
            SpeedRing(
                speedKmh = navi.speedKmh,
                limitKmh = navi.limitKmh
            )
        }
        // 预览态：地图区左右滑动切换上/下一步（置于底部栏前，避免盖住预览栏按钮）
        if (previewStep != null) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) {
                        var accum = 0f
                        detectHorizontalDragGestures(
                            onDragStart = { accum = 0f },
                            onHorizontalDrag = { change, d ->
                                change.consume()
                                accum += d
                            },
                            onDragEnd = {
                                if (accum < -120) {
                                    previewIndex = ((previewIndex ?: 0) + 1)
                                        .coerceAtMost(steps.lastIndex)
                                } else if (accum > 120) {
                                    previewIndex = ((previewIndex ?: 0) - 1).coerceAtLeast(0)
                                }
                            }
                        )
                    }
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = chromeShown,
            enter = androidx.compose.animation.slideInVertically(
                androidx.compose.animation.core.tween(
                    com.amapilot.ui.theme.GmMotion.DurationLong,
                    easing = com.amapilot.ui.theme.GmMotion.EmphasizedDecelerate
                )
            ) { it } + androidx.compose.animation.fadeIn(
                androidx.compose.animation.core.tween(com.amapilot.ui.theme.GmMotion.DurationMedium)
            ),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .onGloballyPositioned { barTop = it.boundsInParent().top.toInt() }
                .fillMaxWidth()
        ) {
            if (previewStep != null) {
                PreviewBar(
                    navi = navi,
                    index = previewIndex ?: 0,
                    total = steps.size,
                    step = previewStep,
                    onPrev = { previewIndex = ((previewIndex ?: 0) - 1).coerceAtLeast(0) },
                    onNext = {
                        previewIndex = ((previewIndex ?: 0) + 1).coerceAtMost(steps.lastIndex)
                    },
                    onExit = {
                        previewIndex = null
                        if (cameraMode == TbtCameraMode.OVERVIEW) fitOverviewCamera()
                        else recenter()
                    }
                )
            } else {
                BottomBar(
                    navi = navi,
                    onExit = onExit,
                    expanded = panelExpanded,
                    onExpandedChange = { panelExpanded = it },
                    onOpenSteps = {
                        panelExpanded = false
                        showSteps = true
                    }
                )
            }
        }
        // 路线步骤半屏 sheet：时间轴列表占下半屏，上半地图可见；点步骤收 sheet 进预览
        if (showSteps) {
            StepsSheet(
                modifier = Modifier.align(Alignment.BottomCenter),
                onBack = { showSteps = false },
                onStepTap = { step ->
                    showSteps = false
                    previewIndex = steps.indexOf(step)
                }
            )
        }
        // 相机三态 toggle（常驻右下，预览态隐藏）：跟随/北向上/全览循环；
        // FOLLOW 被拖偏时再点 = 回正（与车机相机钮同语义）
        androidx.compose.animation.AnimatedVisibility(
            visible = previewStep == null,
            enter = androidx.compose.animation.fadeIn(
                androidx.compose.animation.core.tween(com.amapilot.ui.theme.GmMotion.DurationShort)
            ) + androidx.compose.animation.scaleIn(
                com.amapilot.ui.theme.GmMotion.quickSpring()
            ),
            exit = androidx.compose.animation.fadeOut(
                androidx.compose.animation.core.tween(com.amapilot.ui.theme.GmMotion.DurationShort)
            ) + androidx.compose.animation.scaleOut(
                com.amapilot.ui.theme.GmMotion.quickSpring()
            ),
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .phoneCameraButtonPlacement()
        ) {
            val camIcon = when (cameraMode) {
                TbtCameraMode.FOLLOW -> com.amapilot.ui.theme.GmIcons.CameraFollow
                TbtCameraMode.NORTH -> com.amapilot.ui.theme.GmIcons.CameraNorth
                TbtCameraMode.OVERVIEW -> com.amapilot.ui.theme.GmIcons.CameraOverview
            }
            com.amapilot.ui.components.GmFab(
                icon = camIcon,
                contentDescription = "视角切换（跟随/北向上/全览）",
                onClick = {
                    when {
                        // 拖偏态：先回当前态标准视角（recenter 按 cameraMode 落位；
                        // 全览重取景），再次激活才切换——与车机 cycleCameraMode 同语义
                        followPaused -> {
                            followPaused = false
                            if (cameraMode == TbtCameraMode.OVERVIEW) {
                                fitOverviewCamera()
                            } else {
                                recenter()
                            }
                        }
                        cameraMode == TbtCameraMode.FOLLOW -> {
                            cameraMode = TbtCameraMode.NORTH
                            recenter()
                        }
                        cameraMode == TbtCameraMode.NORTH -> {
                            if (showingNavigationNow && NaviSession.routePoints.value.orEmpty().size >= 2) {
                                cameraMode = TbtCameraMode.OVERVIEW
                                fitOverviewCamera()
                            } else {
                                cameraMode = TbtCameraMode.FOLLOW
                                recenter()
                            }
                        }
                        else -> {
                            cameraMode = TbtCameraMode.FOLLOW
                            recenter()
                        }
                    }
                }
            )
        }
    }
}

/** Phone navigation chrome over the AMap-owned navigation renderer. */
@Composable
private fun PhoneSdkNavigationScreen(
    navi: NaviState,
    lanes: List<NaviSession.LaneCell>,
    onExit: () -> Unit,
    isNight: Boolean,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    var cameraMode by remember { mutableStateOf(PhoneCameraMode.FOLLOW) }
    var panelExpanded by remember { mutableStateOf(false) }
    var showSteps by remember { mutableStateOf(false) }
    var viewHost by remember { mutableStateOf<PhoneSdkNaviView?>(null) }
    // SDK 视图引擎 warm-up 遮罩：新 GL 表面冷启为黑屏、引擎默认相机不在车位，
    // 就绪（onMapLoaded + 相机种子落位）后淡出——进场只剩一次「预览→跟随」切换
    var mapReady by remember { mutableStateOf(false) }
    var appliedZoom by remember { mutableStateOf<Float?>(null) }
    var userCameraPaused by remember { mutableStateOf(false) }
    var mapTouchActive by remember { mutableStateOf(false) }
    var lastGestureMs by remember { mutableStateOf(0L) }
    val steps by NaviSession.routeSteps.collectAsState()
    var previewIndex by remember { mutableStateOf<Int?>(null) }
    val preview = previewIndex?.let(steps::getOrNull)

    DisposableEffect(context, lifecycleOwner) {
        android.util.Log.i("PhoneNavScreen", "effect enter (navigating screen composed)")
        val activity = context.findActivityForNavi()
            ?: error("PhoneSdkNavigationScreen requires an Activity context")
        val root = activity.findViewById<FrameLayout>(android.R.id.content)
            ?: error("Activity content root is not a FrameLayout")
        val host = FrameLayout(activity).apply {
            id = android.view.View.generateViewId()
            layoutParams = FrameLayout.LayoutParams(-1, -1)
        }
        root.addView(host, 0)
        // AMapNaviView 构造会在主线程同步初始化 native 引擎（真机 ~1s，慢设备更久）。
        // DisposableEffect 里同步创建会挡住首帧：用户先看到冻结的路线预览，随后才
        // 黑屏/跳变。改为 post 到下一轮消息：Compose 重组/effect 在帧回调内执行，
        // 该消息必然排在本帧 draw 之后——遮罩先绘制、引擎初始化冻结的是纯色遮罩。
        //（勿用 Choreographer 帧回调门控：UI 空闲后无新帧，回调永不触发 = 引擎
        // 不创建、导航卡在遮罩——模拟器实测实录。）
        var sdkView: PhoneSdkNaviView? = null
        var lifecycleObserver: LifecycleEventObserver? = null
        var disposed = false
        val main = android.os.Handler(android.os.Looper.getMainLooper())
        val initEngine = Runnable {
            android.util.Log.i("PhoneNavScreen", "initEngine run (disposed=$disposed)")
            if (disposed) return@Runnable
            // 进场种子：优先引擎定位（重进/接管导航时已有流），否则系统 GPS
            // lastKnown（浏览态地图显示的就是它）——SDK 首帧即落位当前车位
            val seed = NaviSession.location.value?.coord?.let { LatLng(it.latitude, it.longitude) }
                ?: com.amapilot.map.SystemLocations.lastKnownGcj(activity)
            val entry = NaviSession.state.value
            val entryZoom = AutoZoom.target(
                entry.speedKmh.toFloat(),
                entry.maneuverRemainMeters().toFloat(),
                AutoZoom.GEAR_DIVE[AutoZoom.gearForSpeed(entry.speedKmh.toFloat())],
            )
            appliedZoom = entryZoom
            val created = PhoneSdkNaviView(
                context = activity,
                parent = host,
                seedPosition = seed,
                seedZoom = entryZoom.roundToInt(),
                initialNight = isNight,
                onMapReady = { mapReady = true },
                onUserGesture = { touching ->
                    // Native gestures change the rendered zoom without updating our target cache.
                    appliedZoom = null
                    userCameraPaused = true
                    mapTouchActive = touching
                    lastGestureMs = android.os.SystemClock.elapsedRealtime()
                },
            ).also { it.setCameraMode(cameraMode) }
            sdkView = created
            viewHost = created
            created.setNightMode(isNight)
            val observer = LifecycleEventObserver { _, event ->
                when (event) {
                    Lifecycle.Event.ON_RESUME -> created.resume()
                    Lifecycle.Event.ON_PAUSE -> {
                        created.pause()
                        appliedZoom = null
                    }
                    else -> Unit
                }
            }
            lifecycleObserver = observer
            lifecycleOwner.lifecycle.addObserver(observer)
            if (lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                created.resume()
            } else {
                created.pause()
            }
        }
        main.post(initEngine)
        onDispose {
            android.util.Log.i("PhoneNavScreen", "effect dispose")
            disposed = true
            main.removeCallbacks(initEngine)
            lifecycleObserver?.let { lifecycleOwner.lifecycle.removeObserver(it) }
            sdkView?.release()
            root.removeView(host)
            viewHost = null
        }
    }
    // setCameraMode 兼任进场武装兜底：构造期发出时引擎 map 可能尚未就绪（SDK 内部
    // 排队或丢弃，锁未武装 = 箭头随首定位前移而镜头留在种子位）。mapReady 翻转后
    // 按当前模式重发一次——与车机 syncSdkCamera 的 mapLoaded 门控同语义。
    LaunchedEffect(viewHost, cameraMode, mapReady, preview, userCameraPaused) {
        if (mapReady && preview == null && !userCameraPaused) {
            viewHost?.setCameraMode(cameraMode)
            appliedZoom = null
        }
    }
    LaunchedEffect(userCameraPaused, lastGestureMs, mapTouchActive, cameraMode, preview) {
        if (userCameraPaused && !mapTouchActive &&
            cameraMode != PhoneCameraMode.OVERVIEW && preview == null
        ) {
            val elapsed = android.os.SystemClock.elapsedRealtime() - lastGestureMs
            kotlinx.coroutines.delay((USER_CAM_IDLE_MS - elapsed).coerceAtLeast(0L))
            userCameraPaused = false
        }
    }
    // 昼夜热切换：SDK 视图 mapType 随 uiMode 更新（原自绘版同语义，迁移时曾丢失）
    LaunchedEffect(viewHost, isNight) {
        viewHost?.setNightMode(isNight)
    }
    // Match the car's settling, target dwell and user-camera protection windows.
    LaunchedEffect(viewHost, mapReady, cameraMode, preview, userCameraPaused) {
        val host = viewHost ?: return@LaunchedEffect
        val settleUntil = android.os.SystemClock.elapsedRealtime() + SDK_CAMERA_SETTLE_MS
        var pendingZoom: Float? = null
        var pendingSinceMs = 0L
        while (true) {
            val now = android.os.SystemClock.elapsedRealtime()
            val state = NaviSession.state.value
            val zoom = AutoZoom.target(
                state.speedKmh.toFloat(),
                state.maneuverRemainMeters().toFloat(),
                AutoZoom.GEAR_DIVE[AutoZoom.gearForSpeed(state.speedKmh.toFloat())],
            )
            if (mapReady && host.resumed && cameraMode != PhoneCameraMode.OVERVIEW &&
                preview == null && !userCameraPaused && now >= settleUntil
            ) {
                if (zoom != pendingZoom) {
                    pendingZoom = zoom
                    pendingSinceMs = now
                }
                if (zoom != appliedZoom && now - pendingSinceMs >= SDK_ZOOM_TARGET_DWELL_MS) {
                    val sdkZoom = zoom.roundToInt().coerceIn(3, 20)
                    host.setZoom(sdkZoom)
                    appliedZoom = zoom
                    android.util.Log.i("PhoneNavScreen", "auto zoom target=$zoom sdk=$sdkZoom speed=${state.speedKmh} stable=true")
                }
            } else {
                pendingZoom = null
                pendingSinceMs = 0L
            }
            kotlinx.coroutines.delay(250L)
        }
    }
    // onMapLoaded 回调丢失时的兜底：8s 后强制解除进场遮罩（与 MapScreen 冷启
    // 占位同档；勿让导航卡在纯色）
    LaunchedEffect(Unit) {
        kotlinx.coroutines.delay(8_000L)
        if (!mapReady) {
            android.util.Log.w("PhoneNavScreen", "mapReady timeout, lifting scrim")
            mapReady = true
        }
    }
    LaunchedEffect(preview, viewHost, mapReady) {
        preview?.let { step ->
            viewHost?.preserveUserCamera()
            viewHost?.view?.map?.moveCamera(
                CameraUpdateFactory.newLatLngZoom(LatLng(step.lat, step.lng), 17f)
            )
        }
    }

    Box(Modifier.fillMaxSize()) {
        // 引擎 warm-up 遮罩：底色与窗口背景一致（day/night），就绪后 240ms 淡出。
        // 放在 chrome 之下——转向卡/底部栏随状态流立即就位，地图在其后渐显
        androidx.compose.animation.AnimatedVisibility(
            visible = !mapReady,
            exit = androidx.compose.animation.fadeOut(
                androidx.compose.animation.core.tween(240)
            ),
        ) {
            Box(
                Modifier
                    .fillMaxSize()
                    .background(
                        androidx.compose.ui.res.colorResource(
                            if (isNight) com.amapilot.R.color.window_background_night
                            else com.amapilot.R.color.window_background_day
                        )
                    )
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = preview == null,
            modifier = Modifier.align(Alignment.TopCenter).statusBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            if (preview != null) StepPreviewCard(preview) else TurnCard(navi, lanes)
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = !panelExpanded && preview == null,
            modifier = Modifier.align(Alignment.BottomStart).phoneSpeedRingPlacement()
        ) { SpeedRing(speedKmh = navi.speedKmh, limitKmh = navi.limitKmh) }

        if (preview != null) {
            PreviewBar(
                navi = navi,
                index = previewIndex ?: 0,
                total = steps.size,
                step = preview,
                onPrev = { previewIndex = ((previewIndex ?: 0) - 1).coerceAtLeast(0) },
                onNext = { previewIndex = ((previewIndex ?: 0) + 1).coerceAtMost(steps.lastIndex) },
                onExit = {
                    previewIndex = null
                    userCameraPaused = false
                    cameraMode = PhoneCameraMode.FOLLOW
                },
            )
        } else {
            BottomBar(
                navi = navi,
                onExit = onExit,
                expanded = panelExpanded,
                onExpandedChange = { panelExpanded = it },
                onOpenSteps = { panelExpanded = false; showSteps = true },
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
        if (showSteps) {
            StepsSheet(
                modifier = Modifier.align(Alignment.BottomCenter),
                onBack = { showSteps = false },
                onStepTap = { step ->
                    showSteps = false
                    previewIndex = steps.indexOf(step)
                },
            )
        }
        androidx.compose.animation.AnimatedVisibility(
            visible = preview == null,
            modifier = Modifier.align(Alignment.BottomEnd).phoneCameraButtonPlacement(),
        ) {
            val icon = when (cameraMode) {
                PhoneCameraMode.FOLLOW -> com.amapilot.ui.theme.GmIcons.CameraFollow
                PhoneCameraMode.NORTH -> com.amapilot.ui.theme.GmIcons.CameraNorth
                PhoneCameraMode.OVERVIEW -> com.amapilot.ui.theme.GmIcons.CameraOverview
            }
            com.amapilot.ui.components.GmFab(
                icon = icon,
                contentDescription = "视角切换（跟随/北向上/全览）",
                onClick = {
                    if (userCameraPaused) {
                        userCameraPaused = false
                        return@GmFab
                    }
                    cameraMode = when (cameraMode) {
                        PhoneCameraMode.FOLLOW -> PhoneCameraMode.NORTH
                        PhoneCameraMode.NORTH -> if (NaviSession.routePoints.value.orEmpty().size >= 2)
                            PhoneCameraMode.OVERVIEW else PhoneCameraMode.FOLLOW
                        PhoneCameraMode.OVERVIEW -> PhoneCameraMode.FOLLOW
                    }
                },
            )
        }
    }
}

/** 导航路线图层独立于底图，退出导航时逐一移除。 */
@Composable
private fun NavigationRouteOverlay(mapView: MapView, destination: LatLng?) {
    val context = LocalContext.current
    var routePolyline by remember {
        androidx.compose.runtime.mutableStateOf<com.amap.api.maps.model.Polyline?>(null)
    }
    LaunchedEffect(Unit) {
        NaviSession.routePoints.collect { pts ->
            routePolyline?.remove()
            routePolyline = null
            val points = pts.orEmpty()
            if (points.isNotEmpty()) {
                // 转角圆滑（与车机三层线同源 RouteSmoothing）；join/cap 圆化
                routePolyline = mapView.map.addPolyline(
                    PolylineOptions()
                        .addAll(RouteSmoothing.smoothPoints(points))
                        .width(18f).color(ROUTE_COLOR)
                        .lineJoinType(PolylineOptions.LineJoinType.LineJoinRound)
                        .lineCapType(PolylineOptions.LineCapType.LineCapRound)
                )
                android.util.Log.d(
                    "TbtOverlay", "polyline added pts=${points.size} map=${System.identityHashCode(mapView.map)}"
                )
            }
        }
    }
    DisposableEffect(Unit) { onDispose { routePolyline?.remove() } }

    // 终点/途经点标记：导航中保持可见；途经点观察 NaviSession 实时上图
    val naviWaypoints by NaviSession.waypoints.collectAsState()
    var destMarker by remember {
        androidx.compose.runtime.mutableStateOf<com.amap.api.maps.model.Marker?>(null)
    }
    var waypointMarkers by remember {
        androidx.compose.runtime.mutableStateOf<List<com.amap.api.maps.model.Marker>>(emptyList())
    }
    val destPinIcon = remember { pinDescriptor(context) }
    LaunchedEffect(destination, naviWaypoints) {
        destMarker?.remove()
        destMarker = destination?.let { dest ->
            mapView.map.addMarker(
                com.amap.api.maps.model.MarkerOptions().position(dest).icon(destPinIcon)
            )
        }
        waypointMarkers.forEach { it.remove() }
        waypointMarkers = naviWaypoints.mapIndexed { index, wp ->
            mapView.map.addMarker(
                com.amap.api.maps.model.MarkerOptions()
                    .position(LatLng(wp.lat, wp.lng))
                    .icon(waypointDescriptor(context, index + 1))
                    .anchor(0.5f, 0.5f)
                    .zIndex(1500f)
            )
        }
    }
    DisposableEffect(Unit) {
        onDispose {
            destMarker?.remove()
            waypointMarkers.forEach { it.remove() }
        }
    }

}

/** 顶部转向卡：转向图标 + 大字距离 + 道路名；下方内嵌车道抽屉（有车道信息时下展）。 */
@Composable
private fun TurnCard(
    navi: NaviState,
    lanes: List<NaviSession.LaneCell>,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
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
                Column(modifier = Modifier.weight(1f)) {
                    // 距离独立占行：长路名或大字号不会把转向动作挤到下一列。
                    Text(
                        text = naviDistanceText(navi.maneuverRemainMeters()),
                        style = MaterialTheme.typography.displaySmall,
                        color = ACCENT
                    )
                    navi.maneuverLine()?.let { line ->
                        Text(
                            text = line,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    navi.alongLine()?.let { along ->
                        Text(
                            text = along,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            // 车道抽屉：距 maneuver 过远不展示；机动点路口但车道组无人能执行机动
            // 方向（窄路借道）时照常显示但全灰（[laneBarMisleadsManeuver]）
            NavigationLaneVisibility(navi, lanes) { laneState, visibleLanes ->
                // 共用车道行（与车机同实现）：主题色 30dp/54dp + 顶部分割线
                com.amapilot.ui.components.LaneRow(
                    lanes = visibleLanes,
                    active = activeLaneDir(laneState.iconType),
                    slight = isSlightManeuver(laneState.iconType),
                    linksToManeuver = laneState.linksToManeuver,
                    stepRemainMeters = laneState.stepRemainMeters,
                    linkRemainMeters = laneState.linkRemainMeters,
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
    }
}

private enum class PanelTab { NONE, SEARCH, WAYPOINT, SETTINGS }

private val ALONG_CATEGORIES = listOf("加油站", "充电桩", "洗手间")

/**
 * 底部信息栏：单张卡片。收起态 = 退出 / 剩余信息 / 切换路线；展开态 = 横滑
 * 路线卡片 + 功能列表（添加途经点 / 管理途经点[有途经点时] / 路线步骤 / 设置）。
 */
@Composable
@kotlin.OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
private fun BottomBar(
    navi: NaviState,
    onExit: () -> Unit,
    expanded: Boolean,
    onExpandedChange: (Boolean) -> Unit,
    onOpenSteps: () -> Unit,
    modifier: Modifier = Modifier
) {
    var tab by remember { androidx.compose.runtime.mutableStateOf(PanelTab.NONE) }
    val panelWaypoints by NaviSession.waypoints.collectAsState()
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        // 系统导航栏 inset 放在 Surface 内部：背景延伸到屏幕底边（与展开态 sheet 一致）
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
                            onExpandedChange(true)
                        } else if (expanded && accum >= swipeThreshold) {
                            onExpandedChange(false)
                            tab = PanelTab.NONE
                        }
                    }
                }
            ) {
                Column {
                    Box(
                        modifier = Modifier
                            .align(androidx.compose.ui.Alignment.CenterHorizontally)
                            .padding(top = 6.dp, bottom = 2.dp)
                            .width(36.dp)
                            .height(4.dp)
                            .background(
                                MaterialTheme.colorScheme.outline.copy(alpha = 0.4f),
                                androidx.compose.foundation.shape.CircleShape
                            )
                            .clickable {
                                onExpandedChange(!expanded)
                                if (!expanded) tab = PanelTab.NONE
                            }
                    )
                    Row(
                        modifier = Modifier.padding(start = 8.dp, end = 8.dp, top = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!expanded) {
                            IconButton(onClick = onExit) {
                                Icon(
                                    Icons.Default.Close,
                                    contentDescription = "退出导航",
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
                            IconButton(onClick = { onExpandedChange(true) }) {
                                Icon(
                                    com.amapilot.ui.theme.GmIcons.AltRoute,
                                    contentDescription = "切换路线",
                                    tint = ACCENT
                                )
                            }
                        }
                    }
                }
            }
            if (expanded) {
                androidx.compose.material3.ModalBottomSheet(
                    onDismissRequest = {
                        onExpandedChange(false)
                        tab = PanelTab.NONE
                    },
                    sheetState = androidx.compose.material3.rememberModalBottomSheetState(),
                    containerColor = MaterialTheme.colorScheme.surface,
                    // 仅顶部圆角：贴屏幕底的全宽底部面板（底部圆角会透出遮罩）
                    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
                    modifier = Modifier.fillMaxWidth(),
                    contentWindowInsets = { androidx.compose.foundation.layout.WindowInsets(0) }
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .navigationBarsPadding()
                    ) {
                        RouteCardsRow()
                        ListEntry(
                            // 添加途经点 = 走廊搜索（即添加入口）
                            icon = { Icon(Icons.Default.Add, contentDescription = null, tint = ACCENT) },
                            label = "添加途经点",
                            active = tab == PanelTab.SEARCH,
                            onClick = { tab = if (tab == PanelTab.SEARCH) PanelTab.NONE else PanelTab.SEARCH }
                        )
                        if (tab == PanelTab.SEARCH) AlongSearchPanel()
                        if (panelWaypoints.isNotEmpty()) {
                            ListEntry(
                                icon = { Icon(Icons.Default.Place, contentDescription = null, tint = ACCENT) },
                                label = "管理途经点",
                                active = tab == PanelTab.WAYPOINT,
                                onClick = { tab = if (tab == PanelTab.WAYPOINT) PanelTab.NONE else PanelTab.WAYPOINT }
                            )
                            if (tab == PanelTab.WAYPOINT) WaypointPanel()
                        }
                        ListEntry(
                            icon = { Icon(com.amapilot.ui.theme.GmIcons.ListIcon, contentDescription = null, tint = ACCENT) },
                            label = "路线步骤",
                            active = false,
                            onClick = onOpenSteps
                        )
                        ListEntry(
                            icon = { Icon(Icons.Default.Settings, contentDescription = null, tint = ACCENT) },
                            label = "路线设置",
                            active = tab == PanelTab.SETTINGS,
                            onClick = { tab = if (tab == PanelTab.SETTINGS) PanelTab.NONE else PanelTab.SETTINGS }
                        )
                        if (tab == PanelTab.SETTINGS) SettingsPanel()
                    }
                }
            }
        }
    }
}

/** 横滑路线卡片：切换备选路线，居中吸附；选中路线排首位并自动滚到选中页。 */
@Composable
private fun RouteCardsRow() {
    val options by NaviSession.routeOptions.collectAsState()
    val selectedId by NaviSession.selectedPathId.collectAsState()
    if (options.size < 2) return
    // 仅随 options 变化重排（运行中重映射页索引会误切换）
    val ordered = remember(options) { options.sortedByDescending { it.pathId == selectedId } }
    val selectedIndex = ordered.indexOfFirst { it.pathId == selectedId }.takeIf { it >= 0 } ?: 0
    val pagerState = rememberPagerState(initialPage = selectedIndex) { ordered.size }
    // 勿按 settledPage collect 换路（userScrollEnabled=false 后会自我回声，
    // 一次点击触发两次 selectRoute）；换路唯一入口 = 卡片 onClick
    LaunchedEffect(selectedId, ordered) {
        if (!pagerState.isScrollInProgress && pagerState.settledPage != selectedIndex) {
            pagerState.scrollToPage(selectedIndex)
        }
    }
    // 固定卡片宽度 + contentPadding：吸附位恒左对齐；userScrollEnabled=false
    // 避开 sheet 拖拽拦截
    Box(modifier = Modifier.padding(bottom = 4.dp)) {
        HorizontalPager(
            state = pagerState,
            userScrollEnabled = false,
            pageSize = PageSize.Fixed(TBT_ROUTE_CARD_WIDTH),
            pageSpacing = 10.dp,
            contentPadding = PaddingValues(horizontal = 12.dp)
        ) { page ->
            val option = ordered[page]
            val selected = option.pathId == selectedId
            Surface(
                onClick = { NaviSession.selectRoute(option.pathId) },
                modifier = Modifier.width(TBT_ROUTE_CARD_WIDTH),
                shape = MaterialTheme.shapes.medium,
                color = if (selected) MaterialTheme.colorScheme.primaryContainer
                else MaterialTheme.colorScheme.surfaceVariant,
                shadowElevation = if (selected) 0.dp else 1.dp,
                border = if (selected) androidx.compose.foundation.BorderStroke(
                    2.dp,
                    MaterialTheme.colorScheme.primary
                ) else null
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = naviDurationText(option.durationSeconds),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = buildString {
                            append(compactDistanceText(option.lengthMeters))
                            val toll = routeTollText(option.tollYuan)
                            if (toll.isNotEmpty()) append(" · $toll")
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        text = "红绿灯 ${option.trafficLights}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** TBT 面板路线卡片宽度（横滑吸附页宽）。 */
private val TBT_ROUTE_CARD_WIDTH = 180.dp

@Composable
private fun ListEntry(
    icon: @Composable () -> Unit,
    label: String,
    active: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        icon()
        Text(
            text = label,
            modifier = Modifier
                .weight(1f)
                .padding(start = 14.dp),
            color = if (active) ACCENT else MaterialTheme.colorScheme.onSurface,
            fontWeight = if (active) FontWeight.Bold else FontWeight.Normal
        )
        Text("›", color = MaterialTheme.colorScheme.outline)
    }
}

/**
 * 走廊搜索：剩余路线取 4 个采样点并行搜索、按路线序合并去重
 * （单点搜索 = 周边语义，覆盖不到前方沿途）。
 *
 * @param searcher 搜索封装
 * @param keyword 类别或自定义关键词
 */
private suspend fun alongRouteSearch(
    context: android.content.Context,
    searcher: com.amapilot.map.PoiSearcher,
    keyword: String
): List<com.amapilot.map.SearchedPoi> {
    val route = NaviSession.routePoints.value.orEmpty()
    // 位置链：引擎位置 → 巡航 → 系统 GPS last-known（避免退化为无位置全国搜）
    val cur = (
        NaviSession.location.value?.coord
            ?: com.amapilot.navigation.CruiseSession.location.value?.coord
        )?.let { com.amap.api.maps.model.LatLng(it.latitude, it.longitude) }
        ?: com.amapilot.map.SystemLocations.lastKnownGcj(context)
    // 剩余路线：从距车最近坐标截断（已走过部分不参与采样）
    val remaining = if (cur != null && route.size > 8) {
        var bi = 0
        var bd = Double.MAX_VALUE
        route.forEachIndexed { i, p ->
            val dlat = p.latitude - cur.latitude
            val dlng = p.longitude - cur.longitude
            val d = dlat * dlat + dlng * dlng
            if (d < bd) {
                bd = d
                bi = i
            }
        }
        route.subList(bi, route.size)
    } else {
        route
    }
    val samples = when {
        remaining.size >= 4 -> listOf(
            remaining[remaining.size / 4],
            remaining[remaining.size / 2],
            remaining[remaining.size * 3 / 4],
            remaining.last()
        )
        remaining.isNotEmpty() -> listOf(remaining.last())
        cur != null -> listOf(cur)
        else -> emptyList()
    }
    if (samples.isEmpty()) return emptyList()
    val per = coroutineScope {
        samples.map { s ->
            async {
                runCatching {
                    searcher.searchPoi(
                        keyword,
                        location = com.amap.api.maps.model.LatLng(s.latitude, s.longitude)
                    )
                }.getOrDefault(emptyList())
            }
        }.awaitAll()
    }
    val seen = mutableSetOf<String>()
    val out = mutableListOf<com.amapilot.map.SearchedPoi>()
    per.forEach { list ->
        list.forEach { p ->
            val k = p.id.ifBlank { "${p.lat}_${p.lng}" }
            if (seen.add(k)) out += p
        }
    }
    return out
}

/**
 * 沿途搜索面板：预设类别 chips + 自定义关键词（未选未输入不发起搜索）；
 * 结果按走廊序排列，点击加入途经点并重算（添加途经点的唯一入口）。
 */
@Composable
private fun AlongSearchPanel() {
    val context = LocalContext.current
    val searcher = remember { com.amapilot.map.PoiSearcher(context) }
    var category by remember { androidx.compose.runtime.mutableStateOf<String?>(null) }
    var customQuery by remember { androidx.compose.runtime.mutableStateOf("") }
    var results by remember { androidx.compose.runtime.mutableStateOf<List<com.amapilot.map.SearchedPoi>>(emptyList()) }
    var loading by remember { androidx.compose.runtime.mutableStateOf(false) }
    val naviLocation by NaviSession.location.collectAsState()

    val keyword = if (customQuery.isNotBlank()) customQuery else category ?: ""

    LaunchedEffect(keyword) {
        if (keyword.isBlank()) {
            results = emptyList()
            return@LaunchedEffect
        }
        loading = true
        kotlinx.coroutines.delay(300)
        val res = runCatching { alongRouteSearch(context, searcher, keyword) }
            .getOrDefault(emptyList())
        results = res
        loading = false
    }

    Column(modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ALONG_CATEGORIES.forEach { c ->
                androidx.compose.material3.FilterChip(
                    selected = category == c && customQuery.isBlank(),
                    onClick = {
                        customQuery = ""
                        category = c
                    },
                    label = { Text(c) }
                )
            }
        }
        androidx.compose.material3.OutlinedTextField(
            value = customQuery,
            onValueChange = { customQuery = it },
            placeholder = { Text("自定义搜索") },
            singleLine = true,
            shape = RoundedCornerShape(20.dp),
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
        )
        if (loading) {
            Text(
                "搜索中…",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.outline,
                modifier = Modifier.padding(top = 8.dp)
            )
        } else {
            val loc = naviLocation?.coord
            results.take(5).forEach { poi ->
                val dist = loc?.let {
                    val dx = (it.longitude - poi.lng) * 85.0
                    val dy = (it.latitude - poi.lat) * 111.0
                    kotlin.math.sqrt(dx * dx + dy * dy) * 1000
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            NaviSession.addWaypoint(
                                poi.name,
                                com.amap.api.maps.model.LatLng(poi.lat, poi.lng)
                            )
                        },
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(poi.name, fontSize = 14.sp, modifier = Modifier.weight(1f), maxLines = 1)
                    Text(
                        text = dist?.let { String.format("%.1f km", it / 1000) } ?: "",
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.outline
                    )
                    Text("  +", color = ACCENT, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

/**
 * 途经点管理面板：途经点 chips（点 × 删除并即刻重算）；有途经点时才展开。
 */
@Composable
private fun WaypointPanel() {
    val waypoints by NaviSession.waypoints.collectAsState()

    Column(modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp)) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(bottom = 8.dp)
        ) {
            waypoints.forEach { wp ->
                androidx.compose.material3.AssistChip(
                    onClick = { NaviSession.removeWaypoint(wp) },
                    label = { Text(wp.name, maxLines = 1) },
                    trailingIcon = { Text("×", color = MaterialTheme.colorScheme.outline) }
                )
            }
        }
    }
}

/** 路线设置面板：策略切换后重算路线并持久化为默认偏好（与设置页同源）。 */
@Composable
private fun SettingsPanel() {
    val context = LocalContext.current
    val current by NaviSession.strategy.collectAsState()
    Column(modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 12.dp)) {
        DriveStrategy.entries.forEach { s ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        com.amapilot.settings.Prefs.setDefaultStrategy(context, s.label)
                        NaviSession.recalculate(strategy = s.naviStrategy)
                    }
                    .padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    s.label,
                    fontSize = 14.sp,
                    modifier = Modifier.weight(1f),
                    color = if (s.naviStrategy == current) ACCENT else MaterialTheme.colorScheme.onSurface
                )
                if (s.naviStrategy == current) {
                    Text("当前", fontSize = 12.sp, color = ACCENT)
                }
            }
        }
    }
}

/** 路线步骤二级页：全屏时间轴列表（竖连接线+节点箭头+路名+距离）；点步骤回主图并跳该路口。 */
@Composable
private fun StepsSheet(
    onBack: () -> Unit,
    onStepTap: (NaviSession.RouteStep) -> Unit,
    modifier: Modifier = Modifier
) {
    val steps by NaviSession.routeSteps.collectAsState()
    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val sheetHeight = (config.screenHeightDp * 0.55f).dp
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .height(sheetHeight),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "路线步骤",
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface
                )
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.Default.Close,
                        contentDescription = "关闭",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            if (steps.isEmpty()) {
                Text(
                    text = "暂无路线步骤",
                    modifier = Modifier.padding(16.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(horizontal = 16.dp)
                ) {
                    steps.forEachIndexed { index, s ->
                        StepTimelineRow(
                            step = s,
                            isFirst = index == 0,
                            isLast = index == steps.lastIndex,
                            onClick = { onStepTap(s) }
                        )
                    }
                }
            }
        }
    }
}

/** 时间轴步骤行：左竖连接线+节点转向箭头，右路名+距离。 */
@Composable
private fun StepTimelineRow(
    step: NaviSession.RouteStep,
    isFirst: Boolean,
    isLast: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier
                    .width(2.dp)
                    .height(12.dp)
                    .background(
                        if (isFirst) Color.Transparent
                        else MaterialTheme.colorScheme.outlineVariant
                    )
            )
            Box(
                modifier = Modifier
                    .size(28.dp)
                    .background(
                        MaterialTheme.colorScheme.surfaceVariant,
                        androidx.compose.foundation.shape.CircleShape
                    ),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = ManeuverIcons.maneuverIcon(step.iconType),
                    contentDescription = null,
                    tint = ACCENT,
                    modifier = Modifier.size(16.dp)
                )
            }
            Box(
                Modifier
                    .width(2.dp)
                    .height(24.dp)
                    .background(
                        if (isLast) Color.Transparent
                        else MaterialTheme.colorScheme.outlineVariant
                    )
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 8.dp)
        ) {
            Text(
                text = step.roadName.ifBlank { "路口" },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurface
            )
            Text(
                text = naviDistanceText(step.lengthMeters),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** 主色：主题令牌（浅色=Google Blue 与地图页一致，夜间=Blue300 保证暗底对比度）。 */
private val ACCENT: Color
    @Composable get() = MaterialTheme.colorScheme.primary

/** 相机动画时长（毫秒）：进入导航视角飞行 / 回中 / 全览取景。 */
private const val DRIVING_ENTRY_ANIM_MS = 600L
private const val CRUISE_ZOOM = 15.5f
private const val RECENTER_ANIM_MS = 300L
private const val OVERVIEW_ANIM_MS = 600L

/** 全览取景留白（像素）：与 MapScreen 路线预览同源（200px）。 */
private const val TBT_OVERVIEW_PAD = 200

/** Convert common B1/B2/1F labels into AMap indoor floor indexes. */
private fun parseIndoorFloorIndex(floor: String): Int? {
    val normalized = floor.trim().uppercase()
    val basement = Regex("B(\\d+)").matchEntire(normalized)?.groupValues?.get(1)?.toIntOrNull()
    if (basement != null) return -basement
    val above = Regex("(\\d+)F").matchEntire(normalized)?.groupValues?.get(1)?.toIntOrNull()
    return above?.minus(1)
}

/** TBT 相机三态：跟随/北向上/全览（与车机右竖排 toggle 同语义）。 */
private enum class TbtCameraMode { FOLLOW, NORTH, OVERVIEW }



/** 路线线色。 */
private val ROUTE_COLOR = android.graphics.Color.rgb(0x1A, 0x73, 0xE8)

/** 巡航无航向时只用相邻定位间的明显位移估计方向。 */
private fun cruiseBearing(previous: LatLng?, fix: LatLng): Float? {
    previous ?: return null
    val dx = (fix.longitude - previous.longitude) * kotlin.math.cos(Math.toRadians(fix.latitude))
    val dy = fix.latitude - previous.latitude
    if (dx * dx + dy * dy <= 5e-9) return null
    return ((Math.toDegrees(kotlin.math.atan2(dx, dy)) + 360.0) % 360.0).toFloat()
}

/** 将当前驾驶会话的位置转发给地图的透明定位层。 */
private fun drivingLocationSource(navigating: () -> Boolean): com.amap.api.maps.LocationSource =
    object : com.amap.api.maps.LocationSource {
        private var listener: com.amap.api.maps.LocationSource.OnLocationChangedListener? = null
        private var scope: kotlinx.coroutines.CoroutineScope? = null

        override fun activate(onLocationChangedListener: com.amap.api.maps.LocationSource.OnLocationChangedListener) {
            deactivate()
            listener = onLocationChangedListener
            scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).also {
                it.launch {
                    snapshotFlow { navigating() }.collectLatest { navi ->
                        val locations = if (navi) NaviSession.location else CruiseSession.location
                        locations.collect { loc ->
                            val coord = loc?.coord ?: return@collect
                            listener?.onLocationChanged(
                                com.amap.api.location.AMapLocation(if (navi) "navi" else "cruise").apply {
                                    latitude = coord.latitude
                                    longitude = coord.longitude
                                    speed = loc.speed
                                    bearing = when {
                                        loc.roadBearing in 0.1f..359.9f -> loc.roadBearing
                                        loc.bearing in 0.1f..359.9f -> loc.bearing
                                        else -> 0f
                                    }
                                    locationType = com.amap.api.location.AMapLocation.LOCATION_TYPE_GPS
                                }
                            )
                        }
                    }
                }
            }
        }

        override fun deactivate() {
            scope?.cancel()
            scope = null
            listener = null
        }
    }

/** 步骤预览顶卡：当前预览步骤的转向箭头+路名+距离（同导航转向卡风格）。 */
@Composable
private fun StepPreviewCard(step: NaviSession.RouteStep) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = ManeuverIcons.maneuverIcon(step.iconType),
                contentDescription = null,
                tint = ACCENT,
                modifier = Modifier.size(56.dp)
            )
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = step.roadName.ifBlank { "路口" },
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = naviDistanceText(step.lengthMeters),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

/** 步骤预览底栏：上排=左/右靠边切换+中间大字总时间/距离+小字步骤；底部退出预览单独居中。 */
@Composable
private fun PreviewBar(
    navi: NaviState,
    index: Int,
    total: Int,
    step: NaviSession.RouteStep,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onExit: () -> Unit
) {
    Surface(
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(horizontal = 8.dp, vertical = 8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onPrev, enabled = index > 0) {
                    Icon(
                        com.amapilot.ui.theme.GmIcons.ArrowBack,
                        contentDescription = "上一步",
                        tint = ACCENT
                    )
                }
                Column(
                    modifier = Modifier.weight(1f),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = buildString {
                            append(naviDurationText(navi.routeRemainSeconds))
                            append(" · ")
                            append(naviDistanceText(navi.routeRemainMeters))
                        },
                        style = MaterialTheme.typography.headlineMedium,
                        color = ACCENT
                    )
                    Text(
                        text = "步骤 ${index + 1}/$total · ${step.roadName.ifBlank { "路口" }}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(onClick = onNext, enabled = index < total - 1) {
                    Icon(
                        com.amapilot.ui.theme.GmIcons.ArrowForward,
                        contentDescription = "下一步",
                        tint = ACCENT
                    )
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Center
            ) {
                androidx.compose.material3.TextButton(onClick = onExit) {
                    Text(
                        text = "退出预览",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

private tailrec fun android.content.Context.findActivityForNavi(): android.app.Activity? = when (this) {
    is android.app.Activity -> this
    is android.content.ContextWrapper -> baseContext.findActivityForNavi()
    else -> null
}
