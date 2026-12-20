package com.amapilot.auto

import android.content.Context
import android.location.LocationListener
import android.os.SystemClock
import android.util.Log
import com.amap.api.maps.model.LatLng
import com.amapilot.map.SystemLocations
import com.amapilot.map.DrivingLocation
import com.amapilot.navigation.CruiseSession
import com.amapilot.navigation.NaviSession
import com.amap.api.navi.AMapNavi
import com.amap.api.navi.model.AMapNaviPathGroup
import com.amapilot.navigation.PlannedRoute
import com.amapilot.navigation.cumulativeMeters
import com.amapilot.navigation.previewDriveRoutes
import com.amapilot.settings.Prefs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** 车机搜索、分享地点：先独立算出有效路线，确认后才交接导航。 */
object CarRouteStarter {
    private const val PLAN_ORIGIN_MAX_DRIFT_M = 100.0
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var planning: Job? = null
    private var statusReset: Job? = null

    /** 使用最新车位规划；正在进行的巡航/导航继续提供定位。 */
    fun start(context: Context, dest: LatLng, name: String? = null) {
        plan(context.applicationContext, dest, name, refreshAllowed = true)
    }

    private fun plan(ctx: Context, dest: LatLng, name: String?, refreshAllowed: Boolean) {
        planning?.cancel()
        statusReset?.cancel()
        if (CarMapControl.routeSelect.value != null) CarMapControl.exitRouteSelect()
        CarMapControl.setSearchStatus("算路中…")
        planning = scope.launch {
            val begin = SystemClock.elapsedRealtime()
            val origin = awaitOrigin(ctx)
            if (origin == null) {
                showFailure(ctx, "尚未获取当前位置，请稍后重试")
                return@launch
            }
            Log.i("CarRouteStarter", "route origin (${origin.source}): ${origin.point}")
            val engine = AMapNavi.getInstance(ctx)
            val strategy = Prefs.routeStrategyInt(ctx)
            val group = withTimeoutOrNull(12_000L) {
                engine.previewDriveRoutes(origin.point, dest, emptyList(), strategy)
            }
            val routes = group?.let { validRoutes(it) }.orEmpty()
            Log.i("CarRouteStarter", "route plan completed in ${SystemClock.elapsedRealtime() - begin}ms " +
                "options=${routes.size}")
            if (group == null || routes.isEmpty()) {
                showFailure(ctx, "未找到可导航路线，请重试")
                return@launch
            }
            CarMapControl.setSearchStatus(null)
            val recommended = 12 + group.mainPathIndex
            val commit: (Int) -> Unit = { pathId ->
                val latest = currentOrigin(ctx)
                if (latest == null || cumulativeMeters(listOf(origin.point, latest.point)).last() >
                    PLAN_ORIGIN_MAX_DRIFT_M
                ) {
                    Log.i("CarRouteStarter", "route origin expired or moved before confirmation")
                    if (refreshAllowed) plan(ctx, dest, name, refreshAllowed = false)
                    else showFailure(ctx, "当前位置已变化，请重新算路")
                } else {
                    startSelected(ctx, dest, name, group, pathId)
                }
            }
            if (routes.size > 1 && CarMapControl.onOpenRouteSelect != null) {
                val rows = routes.mapIndexed { i, r ->
                    RouteSelOption(
                        pathId = r.pathId,
                        label = "路线 ${i + 1}",
                        timeText = "${kotlin.math.round(r.durationSeconds / 60.0).toInt().coerceAtLeast(1)} 分钟",
                        distText = com.amapilot.navigation.compactDistanceText(r.lengthMeters),
                        tollText = com.amapilot.navigation.routeTollText(r.tollYuan),
                        lightsText = "红绿灯 ${r.trafficLights}",
                        deltaText = if (r.pathId == recommended) "推荐" else "",
                    )
                }
                CarMapControl.openPreNavSelect(rows, routes.associate { it.pathId to it.points },
                    routes.associate { it.pathId to it.roads }, commit)
            } else {
                val route = routes.firstOrNull { it.pathId == recommended } ?: routes.first()
                commit(route.pathId)
            }
        }
    }

    private fun validRoutes(group: AMapNaviPathGroup): List<PlannedRoute> =
        (0 until group.pathCount).mapNotNull { index ->
            val path = group.getPath(index) ?: return@mapNotNull null
            if (path.allLength <= 0 || path.allTime <= 0 || path.coordList.orEmpty().size < 2) {
                return@mapNotNull null
            }
            PlannedRoute(12 + index, path, includeRoads = true)
        }

    private fun startSelected(ctx: Context, dest: LatLng, name: String?, group: AMapNaviPathGroup, id: Int) {
        val wasCruising = CruiseSession.isActive
        if (wasCruising) CruiseSession.stop()
        val started = NaviSession.start(ctx, naviEmulatorMode(ctx), dest, initialPathId = id,
            destinationName = name.orEmpty(), plannedGroup = group)
        Log.i("CarRouteStarter", "commitPreNav pathId=$id started=$started")
        if (!started) {
            if (wasCruising) CruiseSession.start(ctx)
            showFailure(ctx, "未能启动导航，请重试")
        }
    }

    private fun showFailure(ctx: Context, message: String) {
        CarMapControl.setSearchStatus(message)
        if (!CarMapControl.carConnected.value) {
            android.widget.Toast.makeText(ctx, message, android.widget.Toast.LENGTH_SHORT).show()
        }
        statusReset = scope.launch {
            delay(3_000L)
            if (CarMapControl.searchStatus.value == message) CarMapControl.setSearchStatus(null)
        }
    }

    private data class Origin(val point: LatLng, val source: String)

    private suspend fun awaitOrigin(context: Context): Origin? {
        currentOrigin(context)?.let { return it }
        // 首次启动或定位断流时，主动短暂请求定位；不能用无时效限制的启动缓存。
        val listener = LocationListener { }
        SystemLocations.request(context, listener, seed = false, minDistanceMeters = 0f)
        return try {
            withTimeoutOrNull(4_000L) {
                var origin = currentOrigin(context)
                while (origin == null) {
                    delay(250L)
                    origin = currentOrigin(context)
                }
                origin
            }
        } finally {
            SystemLocations.cancel(context, listener)
        }
    }

    private fun currentOrigin(context: Context): Origin? {
        CruiseSession.currentLocation()?.coord?.let { fix ->
            val live = LatLng(fix.latitude, fix.longitude)
            val shown = CarMapControl.presentation?.displayedCruisePosition()
            if (shown != null && cumulativeMeters(listOf(live, shown)).last() <= 20.0) {
                return Origin(shown, "cruise-display")
            }
            return Origin(live, "cruise-fix")
        }
        NaviSession.currentLocation()?.coord?.let {
            return Origin(LatLng(it.latitude, it.longitude), "navigation-fix")
        }
        DrivingLocation.freshCarFix()?.takeIf { DrivingLocation.isPrecise(it) }?.let {
            return Origin(DrivingLocation.toMapPoint(it), "car-gps")
        }
        return DrivingLocation.freshSystemPosition(context)?.let { Origin(it, "system-gps") }
    }

    internal fun isEmulatorDevice(): Boolean =
        android.os.Build.FINGERPRINT.contains("generic") ||
            android.os.Build.MODEL.contains("Emulator") ||
            android.os.Build.PRODUCT.contains("sdk") ||
            android.os.Build.HARDWARE.contains("ranchu")

    /**
     * 导航采用 EMULATOR 模拟模式还是 GPS 实驱。真机恒 GPS；模拟器默认 EMULATOR，
     * `amapilot_force_gps_navi` 置 1 强制 GPS（配合 `adb emu geo fix` 注入）。
     */
    internal fun naviEmulatorMode(context: android.content.Context): Boolean {
        val forced = runCatching {
            android.provider.Settings.Global.getInt(
                context.contentResolver, "amapilot_force_gps_navi", 0
            )
        }.getOrDefault(0) == 1
        return !forced && isEmulatorDevice()
    }
}
