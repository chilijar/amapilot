package com.amapilot.navigation

import kotlin.math.cos
import kotlin.math.hypot

/**
 * 停车态判定（单一来源，[NaviSession]/[CruiseSession] 共用；2026-12 真车反馈：
 * 停车时车速环冒 2/5km/h 极低速、车位小范围抖动）。
 *
 * 根因：静止时引擎/GPS 速度冒 2~5km/h 噪声（多普勒/地图匹配），GPS fix 在
 * ±3~15m 内游走——外推与残差吸收都追着噪声跑 = 显示位抖动、车速环不归零。
 *
 * **速度证据优先级 = 车表原始速度（轮速/脉冲）→ 引擎/GPS 速度**：
 * - **车表路径**（`authoritative=true`，[com.amapilot.auto.CarSensorRelay.speedMps]
 *   活跃时）：部分盒子停车仍回报 3.x km/h，按原始值做低速确认——低速门槛（< [AUTH_MOTION_KMH]
 *   持续 [confirmMs] 进入、≥ [AUTH_MOTION_KMH] 立即退出）+ 确认期防让行/点刹瞬时
 *   零速翻转。**不做锚点逃逸**：轮速无"噪声掩盖低速蠕行"的盲区，且静止 GPS
 *   游走会误触逃逸；
 * - **引擎/GPS 路径**（兜底：车表逐车型可用性不齐——很多车 UNIMPLEMENTED，
 *   DHU 实测 Speed 通道不推数据；纯手机导航无车源）：双证据 = **速度 EMA 迟滞**
 *   （非对称系数：升快降稳——起步 ~2 拍退出不拖显示，静止噪声压得住）+
 *   **停车锚点逃逸**（离锚点 > [anchorEscapeM] = 实际在动，速度噪声掩盖的
 *   低速蠕行由此兜底）。
 *
 * 判定只影响**显示语义**（speedKmh 归零 + 显示位冻结死区），位置流本身保持
 * 引擎/GPS 原值——灰线边界、到达检测、LocFix 诊断等消费方不受污染。
 */
class StandstillGate(
    /** 引擎/GPS 路径：进入停车态的速度 EMA 上限（km/h）。取实测静止噪声上限 5：
     *  持续 ≥5 的蠕行（EMA 收敛到速度值）永不进停车态；噪声序列（0~5 闪、
     *  EMA ~2-3）正常进入。 */
    private val enterKmh: Float = 5f,
    /** 引擎/GPS 路径：退出停车态的速度 EMA 下限（km/h，迟滞带防边界抖动）。 */
    private val exitKmh: Float = 8f,
    /** 引擎/GPS 路径：离锚点超过该距离（米）= 实际在动（低速蠕行兜底）。 */
    private val anchorEscapeM: Double = 15.0,
    /** 停车确认时长（ms）：低速/零速状态须持续本时长才冻结（车表路径同样
     *  适用——防让行/点刹等瞬时零速翻转）。 */
    private val confirmMs: Long = CONFIRM_MS,
    /** EMA 上升系数（速度增大方向）：起步快速跟上。 */
    private val emaUpAlpha: Float = 0.7f,
    /** EMA 下降系数（速度减小方向）：静止噪声段平稳下行。 */
    private val emaDownAlpha: Float = 0.4f,
) {
    /** 当前判定为停车态。 */
    var stopped = false
        private set

    private var speedEma = Float.NaN
    private var candSinceMs = 0L
    private var anchorLat = 0.0
    private var anchorLng = 0.0

    /**
     * 喂一帧位置+速度（导航态 = NaviInfo 节拍 + 最近 fix；巡航态 = GPS fix）。
     *
     * @param authoritative 本帧速度为车表原始值（轮速，m/s×3.6 且夹 ≥0）：原始值
     *   即判据，跳过锚点逃逸——静止 GPS 游走反会误触逃逸
     * @return 当前 [stopped]
     */
    fun update(
        lat: Double,
        lng: Double,
        speedKmh: Float,
        nowMs: Long,
        authoritative: Boolean = false,
    ): Boolean {
        if (authoritative) {
            speedEma = Float.NaN
            // 锚点仍逐帧刷新：车表通道断供回落引擎/GPS 路径时锚不过期
            anchorLat = lat
            anchorLng = lng
            if (stopped) {
                if (speedKmh >= AUTH_MOTION_KMH) stopped = false
            } else if (speedKmh < AUTH_MOTION_KMH) {
                if (candSinceMs == 0L) {
                    candSinceMs = nowMs
                } else if (nowMs - candSinceMs >= confirmMs) {
                    stopped = true
                    candSinceMs = 0L
                }
            } else {
                candSinceMs = 0L
            }
            return stopped
        }
        speedEma = if (speedEma.isNaN()) speedKmh
        else {
            val alpha = if (speedKmh > speedEma) emaUpAlpha else emaDownAlpha
            speedEma + (speedKmh - speedEma) * alpha
        }
        if (stopped) {
            if (speedEma >= exitKmh ||
                metersFromAnchor(lat, lng) > anchorEscapeM
            ) {
                stopped = false
                candSinceMs = 0L
            }
            return stopped
        }
        if (speedEma >= enterKmh) {
            candSinceMs = 0L
            return false
        }
        if (candSinceMs == 0L) {
            candSinceMs = nowMs
            anchorLat = lat
            anchorLng = lng
        } else if (nowMs - candSinceMs >= confirmMs) {
            if (metersFromAnchor(lat, lng) > anchorEscapeM) {
                // 低速蠕行（速度不达退出线）：重锚重新确认
                candSinceMs = nowMs
                anchorLat = lat
                anchorLng = lng
            } else {
                stopped = true
            }
        }
        return stopped
    }

    /** 会话结束复位。 */
    fun reset() {
        stopped = false
        speedEma = Float.NaN
        candSinceMs = 0L
        anchorLat = 0.0
        anchorLng = 0.0
    }

    private fun metersFromAnchor(lat: Double, lng: Double): Double {
        val dLat = (lat - anchorLat) * 111_320.0
        val dLng = (lng - anchorLng) * 111_320.0 *
            cos(Math.toRadians((lat + anchorLat) / 2))
        return hypot(dLat, dLng)
    }

    companion object {
        /** 低于 4 km/h 持续确认才归零；读数达到 4 km/h 时立即显示车速。 */
        internal const val AUTH_MOTION_KMH = 4f
        internal const val CONFIRM_MS = 2_000L
    }
}
