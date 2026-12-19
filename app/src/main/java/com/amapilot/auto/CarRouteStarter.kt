package com.amapilot.auto

import android.content.Context
import android.util.Log
import com.amap.api.maps.model.LatLng
import com.amapilot.map.SystemLocations
import com.amapilot.navigation.CruiseSession
import com.amapilot.navigation.NaviSession
import com.amapilot.navigation.RoutePlanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 车机端发起导航（与手机端同语义）：先 RoutePlanner 算路 → NaviSession.start。
 * 直接 start 时引擎无路线数据（导航卡 0 m / 0 min）；算路失败仍继续 start 由引擎自算。
 */
object CarRouteStarter {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var appContext: Context? = null

    /**
     * @param dest 终点坐标
     * @param name 终点展示名（仪表盘/HUD 行程用；null=未知）
     */
    fun start(context: Context, dest: LatLng, name: String? = null) {
        appContext = context.applicationContext
        // stop() 会清空会话位置。先取车机正在显示的巡航位置，避免切到另一条路做起点。
        val cruising = CruiseSession.isActive
        val shownOrigin = if (cruising) CarMapControl.presentation?.displayedCruisePosition() else null
        val sessionFix = when {
            cruising -> CruiseSession.currentLocation()
            NaviSession.isActive -> NaviSession.location.value
            else -> null
        }
        val sessionOrigin = sessionFix?.coord?.let { LatLng(it.latitude, it.longitude) }
        val origin = shownOrigin ?: sessionOrigin
        val originSource = when {
            shownOrigin != null -> "cruise-display"
            sessionOrigin != null && cruising -> "cruise-fix"
            sessionOrigin != null -> "navigation-fix"
            else -> "live-fallback"
        }
        if (cruising) CruiseSession.stop()
        // 重导航必须先整体收掉旧会话：引擎导航中会吞掉 calculateDriveRoute 回调
        // （协程挂死），且 startNavi 在导航中会被忽略——旧路线/路程/方向全部残留
        if (NaviSession.isActive) NaviSession.stop()
        // 保留搜索卡显示算路中（先关卡再异步算 = 期间无反馈）
        CarMapControl.setSearchStatus("算路中…")
        scope.launch {
            // 算路超时兜底 + 冷启动重试：AMapNavi native 未就绪时 calculateDriveRoute
            // 内部 NPE（被 RoutePlanner 捕获返回 null）——桌面快捷方式冷启动直达此
            // 路径必撞；失败延迟 2s 重试直到成功/超时（引擎 init 4~6s 内就绪）
            val routes = kotlinx.coroutines.withTimeoutOrNull(15_000L) {
                var result: List<com.amapilot.navigation.PlannedRoute>? = null
                var attempt = 0
                while (result == null && attempt < 4) {
                    result = runCatching {
                        val from = origin ?: currentLocation(context) ?: return@runCatching null
                        Log.i("CarRouteStarter", "route origin ($originSource): ${from.latitude},${from.longitude}")
                        RoutePlanner(context.applicationContext)
                            .planDriveRoutes(from, dest, includeRoads = true)
                    }.getOrNull()
                    if (result == null) {
                        attempt++
                        Log.i("CarRouteStarter", "route plan retry #$attempt (cold engine?)")
                        kotlinx.coroutines.delay(2_000L)
                    }
                }
                result
            }
            CarMapControl.setSearchStatus(null)
            if (routes != null && routes.size > 1) {
                // 多路线先选后启（selectRouteId 仅导航前生效，先 start 再切会被拒）
                val rows = routes.mapIndexed { i, r ->
                    RouteSelOption(
                        pathId = r.pathId,
                        label = "路线 ${i + 1}",
                        timeText = "${kotlin.math.round(r.durationSeconds / 60.0)} 分钟",
                        distText = com.amapilot.navigation.compactDistanceText(r.lengthMeters),
                        tollText = com.amapilot.navigation.routeTollText(r.tollYuan),
                        lightsText = "红绿灯 ${r.trafficLights}",
                        deltaText = if (i == 0) "推荐" else "",
                    )
                }
                if (CarMapControl.onOpenRouteSelect != null) {
                    CarMapControl.openPreNavSelect(
                        rows, dest, routes.associate { it.pathId to it.points }, name,
                        routes.associate { it.pathId to it.roads }
                    )
                    Log.i("CarRouteStarter", "pre-nav select: ${rows.size} routes")
                } else {
                    // 无选路屏钩子（手机独立）：直接采纳推荐路线，避免静默挂起
                    Log.i(
                        "CarRouteStarter",
                        "phone fallback: auto-commit recommended route ${routes[0].pathId}"
                    )
                    NaviSession.start(
                        context, naviEmulatorMode(context), dest, initialPathId = routes[0].pathId,
                        destinationName = name.orEmpty()
                    )
                }
            } else {
                NaviSession.start(
                    context, naviEmulatorMode(context), dest,
                    initialPathId = routes?.firstOrNull()?.pathId,
                    destinationName = name.orEmpty()
                )
            }
        }
    }

    /** 导航前选路行点击：以对应路线发起导航（引擎导航前 selectRouteId 生效）。 */
    fun commitPreNav(pathId: Int) {
        val ctx = appContext ?: return
        val dest = CarMapControl.preNavDest ?: return
        val name = CarMapControl.preNavDestName
        Log.i("CarRouteStarter", "commitPreNav pathId=$pathId")
        NaviSession.start(
            ctx, naviEmulatorMode(ctx), dest, initialPathId = pathId,
            destinationName = name.orEmpty()
        )
    }

    /** 无会话位置时取车机 GPS，再退回已转换为 GCJ-02 的系统最近定位。 */
    private fun currentLocation(context: Context): LatLng? {
        CarSensorRelay.location.value?.let { fix ->
            val gcj = com.amapilot.share.CoordConverter.wgs84ToGcj02(fix.latitude, fix.longitude)
            return LatLng(gcj.lat, gcj.lng)
        }
        return SystemLocations.lastKnownGcj(context)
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
