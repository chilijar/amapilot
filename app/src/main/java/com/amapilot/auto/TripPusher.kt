package com.amapilot.auto

import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.car.app.model.CarIcon
import androidx.car.app.model.DateTimeWithZone
import androidx.car.app.model.Distance
import androidx.car.app.navigation.NavigationManager
import androidx.car.app.navigation.model.Destination
import androidx.car.app.navigation.model.Lane
import androidx.car.app.navigation.model.Maneuver
import androidx.car.app.navigation.model.Step
import androidx.car.app.navigation.model.TravelEstimate
import androidx.car.app.navigation.model.Trip
import androidx.core.graphics.drawable.IconCompat
import com.amapilot.navigation.NaviSession
import com.amapilot.navigation.NaviState
import com.amapilot.navigation.activeLaneDir
import com.amapilot.navigation.carLanesOf
import com.amapilot.navigation.carManeuverCue
import com.amapilot.navigation.carManeuverType
import com.amapilot.navigation.isSlightManeuver
import com.amapilot.navigation.maneuverRemainMeters
import com.amapilot.ui.components.renderLaneBarBitmap
import java.util.TimeZone

private const val TAG = "TripPusher"
private const val TICK_MS = 250L
private const val FAIL_BACKOFF_MS = 2_000L

/** 宿主 Distance：≥1km 一位小数公里档，否则米档。 */
internal fun hostDistance(m: Int): Distance =
    if (m >= 1000) {
        Distance.create(
            Math.round(m / 100.0) / 10.0,
            Distance.UNIT_KILOMETERS_P1
        )
    } else {
        Distance.create(m.toDouble(), Distance.UNIT_METERS)
    }

/**
 * 到下一机动距离的推送档位（米）：远处按公里（官方建议 >10km 约每公里更新一次），
 * 越近越细，近距 10m 档保证路口前转向距离跟手。
 */
internal fun stepDistanceBucket(m: Int): Int = when {
    m >= 10_000 -> m / 1000
    m >= 1_000 -> m / 100
    m >= 200 -> m / 50
    else -> m / 10
}

/**
 * 仪表盘/HUD 行程推送：把导航状态经 [NavigationManager.updateTrip] 喂给宿主。
 * 官方契约：该数据"可渲染在仪表板屏幕或平视显示器"，车端是否显示取决于车辆能力
 * （部分车辆什么都不显示，宿主静默接收，app 无感）。
 *
 * 车道 = 结构化 [Lane]（`addLane` javadoc：车道信息的**主要**消费方就是仪表盘/HUD）
 * **加**车道条位图 `setLanesImage`（富显示优先消费位图，受限显示用结构化数据；两者同发
 * = 覆盖两端，与 Google Maps 同策略）。位图与主屏车道行像素级同源（同一套判定/配色/
 * 字形），API 硬约束"设图必须同时挂结构化车道"天然满足。
 *
 * **进程级单例**（自带 250ms 节拍）：会话屏 `attach` 自己的 NavigationManager，推送给最新
 * 挂载的那个。当前只有主屏 [NavigationScreen] 挂载——仪表会话**不得**挂载（它的 manager
 * 未调用 navigationStarted，客户端校验会抛；且仪表会话不得触碰导航所有权，见
 * [ClusterNavigationSession]）。`updateTrip` 的"已 navigationStarted"校验按 manager 实例
 * 记账，失败不记账 + 2s 退避，宿主未 ready 时下一窗口自动重试。
 *
 * 节流：仅"显示上会变"的内容变化才推（机动/道路/车道高亮/取整距离·时间档）。
 * 调用方须保证已 `navigationStarted()`（否则宿主丢弃），无会话挂载时停节拍并清节流键。
 */
internal object TripPusher {

    /** 节流键：任一字段变化才重推（车道列表按结构化内容比较，含高亮；夜间态影响车道位图配色）。 */
    private data class Key(
        val loading: Boolean,
        val iconType: Int,
        val cue: String,
        val nextRoad: String,
        val currentRoad: String,
        val stepIndex: Int,
        val stepBucket: Int,
        val stepSeconds: Int,
        val routeBucket: Int,
        val routeSeconds: Int,
        val lanes: List<Lane>,
        val destName: String,
        val night: Boolean?,
    )

    private val handler = Handler(Looper.getMainLooper())

    /** 已挂载的会话 manager（尾 = 当前推送源）。 */
    private val managers = ArrayDeque<NavigationManager>()

    /** 车道位图渲染用的 app context（取自任一会话的 carContext）。 */
    private var appContext: Context? = null

    private var ticking = false
    private var lastKey: Key? = null

    /** 推送失败退避截止（宿主拒绝/未 ready 时 2s 内不重试，防 250ms 日志风暴）。 */
    private var backoffUntilMs = 0L

    private val tick = object : Runnable {
        override fun run() {
            runCatching { tickOnce() }.onFailure { Log.w(TAG, "tick failed", it) }
            handler.postDelayed(this, TICK_MS)
        }
    }

    /** 会话屏创建时挂载（主线程）；首个挂载者启动节拍。[context] 供车道位图渲染取色。 */
    fun attach(context: Context, navManager: NavigationManager) {
        if (appContext == null) appContext = context.applicationContext
        if (managers.none { it === navManager }) managers.addLast(navManager)
        if (!ticking) {
            ticking = true
            handler.post(tick)
        }
    }

    /** 会话屏销毁时摘除；无人挂载则停节拍并清节流键（下次导航首帧必推）。 */
    fun detach(navManager: NavigationManager) {
        managers.removeAll { it === navManager }
        if (managers.isEmpty()) {
            ticking = false
            handler.removeCallbacks(tick)
            lastKey = null
        }
    }

    private fun tickOnce() {
        val nm = managers.lastOrNull() ?: return
        if (!NaviSession.isActive) {
            lastKey = null
            return
        }
        if (android.os.SystemClock.elapsedRealtime() < backoffUntilMs) return
        val ctx = appContext ?: return
        push(
            nm, ctx, NaviSession.state.value, NaviSession.lanes.value,
            NaviSession.recalculating.value, NaviSession.destinationName
        )
    }

    private fun push(
        nm: NavigationManager,
        ctx: Context,
        s: NaviState,
        lanes: List<NaviSession.LaneCell>,
        recalculating: Boolean,
        destName: String,
    ) {
        // 车道条展示门槛与手机/车机自绘一致（引擎提前数公里推匝道车道易误导）
        val showLanes = lanes.isNotEmpty() && s.stepRemainMeters <= NaviSession.LANE_PANEL_MAX_METERS
        val structured = if (showLanes) {
            carLanesOf(
                lanes, activeLaneDir(s.iconType),
                s.linksToManeuver, s.stepRemainMeters, s.linkRemainMeters
            )
        } else {
            emptyList()
        }
        val night = CarMapControl.resolvedNight.value
        val key = Key(
            loading = recalculating,
            iconType = s.iconType,
            cue = s.actionText,
            nextRoad = s.nextRoad,
            currentRoad = s.currentRoad,
            stepIndex = s.stepIndex,
            stepBucket = stepDistanceBucket(s.stepRemainMeters),
            stepSeconds = s.stepRemainSeconds / 30,
            routeBucket = s.routeRemainMeters / 100,
            routeSeconds = s.routeRemainSeconds / 60,
            lanes = structured,
            destName = destName,
            night = night,
        )
        if (key == lastKey) return
        // 车道位图（lanesImage）：富显示优先消费的形态；只在内容变化时重渲染（节流键含车道/昼夜）
        val lanesImage = if (structured.isEmpty()) {
            null
        } else {
            runCatching { renderLanesImage(ctx, lanes, s) }
                .onFailure { Log.w(TAG, "lanesImage render failed", it) }
                .getOrNull()
        }
        val trip = runCatching { buildTrip(s, structured, lanesImage, recalculating, destName) }
            .onFailure { Log.w(TAG, "trip build failed", it) }
            .getOrNull() ?: return
        runCatching { nm.updateTrip(trip) }
            .onSuccess {
                // 仅成功才记账：宿主未 ready（本会话尚未 navigationStarted）时下一拍重试
                lastKey = key
                val cue = s.actionText.ifBlank { carManeuverCue(s.iconType) }
                Log.i(
                    TAG,
                    "updateTrip ${if (recalculating) "loading" else "cue='$cue' " +
                        "road='${s.nextRoad}' step=${s.stepRemainMeters}m lanes=${structured.size}" +
                        (if (lanesImage != null) " +img" else "")}"
                )
            }
            .onFailure {
                backoffUntilMs = android.os.SystemClock.elapsedRealtime() + FAIL_BACKOFF_MS
                Log.w(TAG, "updateTrip failed", it)
            }
    }

    private fun buildTrip(
        s: NaviState,
        lanes: List<Lane>,
        lanesImage: CarIcon?,
        loading: Boolean,
        destName: String,
    ): Trip {
        val b = Trip.Builder()
        // 途中重算：官方约定不 end/start，改发加载态（加载态下不得挂 step）
        if (loading) return b.setLoading(true).build()
        if (s.currentRoad.isNotBlank()) b.setCurrentRoad(s.currentRoad)
        // 机动剩余 = 停止线口径（与方向卡/简洁播报一致，MANEUVER_LEAD_M）
        buildStep(s, lanes, lanesImage)?.let {
            b.addStep(it, estimate(s.maneuverRemainMeters(), s.stepRemainSeconds))
        }
        if (destName.isNotBlank()) {
            b.addDestination(
                Destination.Builder().setName(destName).build(),
                estimate(s.routeRemainMeters, s.routeRemainSeconds)
            )
        }
        return b.build()
    }

    /**
     * 车道条位图 → [CarIcon]（`Step.setLanesImage`，富显示优先消费；必须同时挂结构化
     * 车道——[buildStep] 已保证）。配色/层序与主屏车道行同源；debug 包落盘
     * `cacheDir/lanes-image.png` 供 adb 取证（DHU 2.x 仪表窗不渲染位图，只能看落盘）。
     */
    private fun renderLanesImage(
        ctx: Context,
        lanes: List<NaviSession.LaneCell>,
        s: NaviState,
    ): CarIcon {
        val (accent, inactive) = laneBarColorsArgb()
        val bmp = renderLaneBarBitmap(
            lanes, activeLaneDir(s.iconType), isSlightManeuver(s.iconType),
            s.linksToManeuver, s.stepRemainMeters, s.linkRemainMeters, accent, inactive
        )
        if (ctx.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0) {
            runCatching {
                java.io.File(ctx.cacheDir, "lanes-image.png").outputStream().use {
                    bmp.compress(Bitmap.CompressFormat.PNG, 100, it)
                }
            }
        }
        return CarIcon.Builder(IconCompat.createWithBitmap(bmp)).build()
    }

    private fun buildStep(s: NaviState, lanes: List<Lane>, lanesImage: CarIcon?): Step? {
        val maneuver = carManeuverType(s.iconType)?.let { Maneuver.Builder(it).build() }
        // 仪表盘/HUD 没有我们的图标：手机卡片刻意不出文字的机动也要有 cue 兜底
        val cue = s.actionText.ifBlank { carManeuverCue(s.iconType) }
        if (maneuver == null && cue.isBlank() && s.nextRoad.isBlank() && lanes.isEmpty()) {
            return null
        }
        val b = Step.Builder()
        if (cue.isNotBlank()) b.setCue(cue)
        if (s.nextRoad.isNotBlank()) b.setRoad(s.nextRoad)
        if (maneuver != null) b.setManeuver(maneuver)
        lanes.forEach { b.addLane(it) }
        if (lanesImage != null && lanes.isNotEmpty()) b.setLanesImage(lanesImage)
        return b.build()
    }

    private fun estimate(meters: Int, seconds: Int): TravelEstimate {
        val eta = System.currentTimeMillis() + seconds * 1000L
        val b = TravelEstimate.Builder(
            hostDistance(meters.coerceAtLeast(0)),
            DateTimeWithZone.create(eta, TimeZone.getDefault())
        )
        if (seconds > 0) b.setRemainingTimeSeconds(seconds.toLong())
        return b.build()
    }
}
