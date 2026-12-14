package com.amapilot.navigation

import kotlin.math.roundToInt

/**
 * 方向卡文案层（手机 TBT / 车机 CarTurnCard / AmapNaviPage 备用入口共用）：
 * 单位统一为中文（`x.x 公里 / x 米`、`x 小时 x 分 / x 分钟 / 1 分钟内`），
 * 三处共用一份实现，勿再复制。
 */

/**
 * 距离报告取整（Google Maps 粒度对齐，向下取整）：`<10m` 保留精确 /
 * `<100m` 10 米级 / `<1km` 50 米级 / `<10km` 100 米级 / `≥10km` 整公里。
 * floor = 倒计时语义：显示值恒 ≤ 实际剩余，不虚报更远的机动距离；显示
 * （转向卡/路程卡）与简洁播报（`GuidanceController.fmtDist`）共用本函数。
 */
fun naviRoundMeters(meters: Int): Int = when {
    meters < 10 -> meters
    meters < 100 -> meters / 10 * 10
    meters < 1000 -> meters / 50 * 50
    meters < 10000 -> meters / 100 * 100
    else -> meters / 1000 * 1000
}

/**
 * 机动参照点前移量（米，2026-12 真车反馈定稿）：引擎机动点 ≈ 路口**中心**，
 * 而驾驶空间语义的转向发生在**停止线**（进口道边缘、人行横道前）——"距机动"
 * 统一按停止线口径提前本量，方向卡倒计时、简洁播报与仪表盘行程和用户预期一致
 * （"30米后右转"时人车已在停止线附近）。典型城市路口中心→停止线 ≈ 8~20m，
 * 基础值取 15m；大路口/左转按路线几何自动加大（见 [maneuverLeadMeters]，2026-12
 * 用户定稿「自动调整」：引擎不提供停止线位置，只能用几何近似）。
 *
 * **只在消费层换算**（[maneuverRemainMeters]）：[com.amapilot.navigation.NaviSession]
 * 的 state 保持引擎原值——车道条 `stepRemain−linkRemain` 差值判定（车道高亮
 * 主判据）、内部道路/到达等引擎自洽逻辑不动。详细模式的引擎播报时序 SDK 不
 * 开放播报距离配置，保持原样（该模式只有方向卡距离走停止线口径）。
 */
const val MANEUVER_LEAD_M = 15

/** 停止线口径的机动剩余米数（引擎机动点口径 − 前移量，负值归 0）。前移量取
 *  [NaviState.maneuverLeadM]（按路口自动调整，见 [maneuverLeadMeters]）。 */
fun NaviState.maneuverRemainMeters(): Int =
    (stepRemainMeters - maneuverLeadM).coerceAtLeast(0)

/** 转弯段判定：机动点之前、显著性不低于此的折点视为「转弯开始处」。 */
const val TURN_ZONE_MIN_DEG = 30.0

/** 转弯段起点到机动点的最大间距（米）：更早的折点属于别的弯，不计入。 */
const val TURN_ZONE_MAX_GAP_M = 60.0

/** 转弯段最短间距（米）：更短的间距只是普通路口的曲线细节，不额外提前。 */
const val TURN_ZONE_MIN_GAP_M = 15.0

/** 折点到机动点之间允许的最大折角（度）：超过即视为途中有别的弯。 */
const val TURN_ZONE_STRAIGHT_MAX_DEG = 12.0

/**
 * 按路口自动调整的机动提前量（米，2026-12 用户定稿「自动调整」）。
 *
 * 引擎不提供停止线位置（红绿灯坐标与机动点重合、道路等级区分不出大路口），
 * 可用的是路线几何：普通路口的转向就发生在机动点上；**大路口与左转**的路线在
 * 到达机动点之前就已开始转弯（实测：世纪大道路口提前 45m 折 45°，普通左转提前
 * 28~52m 到达转弯顶点，机动点在路口驶出侧）。车从停止线之后开始转弯，倒计时
 * 却以机动点归零 = 这类路口播报偏晚。
 *
 * 规则：从机动点沿路线向前找最近的显著折点（≥[TURN_ZONE_MIN_DEG]），要求折点到
 * 机动点之间基本顺直（同一转弯段）；间距在 [TURN_ZONE_MIN_GAP_M]~
 * [TURN_ZONE_MAX_GAP_M] 内时，提前量 = [MANEUVER_LEAD_M] + 间距，使「0 米」落在
 * 车辆开始转弯处之前。其余情况保持 [MANEUVER_LEAD_M]。属于近似规则，无法在模拟器
 * 上对齐真实停止线，真车反馈再校准阈值。
 *
 * @param cumMeters 路线各顶点的累计弧长（[cumulativeMeters]）
 * @param turnDeg 各顶点处的折角（[turnDegrees]，度，罗盘方位增量：右转为正、左转为负）
 * @param maneuverIdx 机动点（引擎 step 的 endIndex）在路线坐标中的下标
 */
fun maneuverLeadMeters(cumMeters: DoubleArray, turnDeg: DoubleArray, maneuverIdx: Int): Int {
    val n = cumMeters.size
    if (maneuverIdx <= 0 || maneuverIdx >= n || turnDeg.size != n) return MANEUVER_LEAD_M
    val end = cumMeters[maneuverIdx]
    var k = maneuverIdx - 1
    while (k >= 1 && end - cumMeters[k] <= TURN_ZONE_MAX_GAP_M) {
        val t = kotlin.math.abs(turnDeg[k])
        if (t >= TURN_ZONE_MIN_DEG) {
            val gap = end - cumMeters[k]
            return if (gap >= TURN_ZONE_MIN_GAP_M) {
                (MANEUVER_LEAD_M + gap).roundToInt()
            } else {
                MANEUVER_LEAD_M
            }
        }
        // 中间有别的弯（缓弯/连续弯）：不属于同一转弯段，不提前
        if (t > TURN_ZONE_STRAIGHT_MAX_DEG) break
        k--
    }
    return MANEUVER_LEAD_M
}

/** 路线各顶点的累计弧长（米，局部平面近似）。 */
internal fun cumulativeMeters(pts: List<com.amap.api.maps.model.LatLng>): DoubleArray {
    val cum = DoubleArray(pts.size)
    for (i in 1 until pts.size) {
        val dLat = (pts[i].latitude - pts[i - 1].latitude) * 111_320.0
        val dLng = (pts[i].longitude - pts[i - 1].longitude) * 111_320.0 *
            kotlin.math.cos(Math.toRadians((pts[i].latitude + pts[i - 1].latitude) / 2))
        cum[i] = cum[i - 1] + kotlin.math.hypot(dLat, dLng)
    }
    return cum
}

/** 路线各顶点处的折角（度；首尾为 0）：入向→出向的最小有向角，罗盘方位增量
 *  （右转为正、左转为负）。 */
internal fun turnDegrees(pts: List<com.amap.api.maps.model.LatLng>): DoubleArray {
    val turn = DoubleArray(pts.size)
    fun bearing(a: com.amap.api.maps.model.LatLng, b: com.amap.api.maps.model.LatLng): Double {
        val dLat = (b.latitude - a.latitude) * 111_320.0
        val dLng = (b.longitude - a.longitude) * 111_320.0 *
            kotlin.math.cos(Math.toRadians(a.latitude))
        return Math.toDegrees(kotlin.math.atan2(dLng, dLat))
    }
    for (i in 1 until pts.size - 1) {
        turn[i] = (bearing(pts[i], pts[i + 1]) - bearing(pts[i - 1], pts[i]) + 540.0) % 360.0 - 180.0
    }
    return turn
}

/** 距离文本：`x.x 公里` / `x 公里`（≥10km）/ `x 米`（[naviRoundMeters] 取整后）。 */
fun naviDistanceText(meters: Int): String {
    val m = naviRoundMeters(meters)
    return when {
        m >= 10000 -> "${m / 1000} 公里"
        m >= 1000 -> String.format("%.1f 公里", m / 1000.0)
        else -> "$m 米"
    }
}

/** 选路和地点列表用的紧凑距离，如「550米」或「18公里」。 */
internal fun compactDistanceText(meters: Int): String = naviDistanceText(meters).replace(" ", "")

/** 高德驾车路线预估过路费，单位为元。 */
internal fun routeTollText(tollYuan: Int?): String = when (tollYuan) {
    null -> "过路费未知"
    0 -> ""
    else -> "${tollYuan}元"
}

/** 时长文本：`x 小时 x 分` / `x 分钟` / `1 分钟内`（<60s，原车机 `<1 min` 语义）。 */
fun naviDurationText(seconds: Int): String {
    val minutes = seconds / 60
    return when {
        seconds < 60 -> "1 分钟内"
        minutes >= 60 -> "${minutes / 60} 小时 ${minutes % 60} 分"
        else -> "$minutes 分钟"
    }
}

/** 机动行：`动作+下一路名`（两者皆空 → null = 整行隐藏，车机既有语义）。 */
fun NaviState.maneuverLine(): String? = buildString {
    append(actionText)
    if (nextRoad.isNotBlank()) append(nextRoad)
}.takeIf { it.isNotBlank() }

/** 沿路行：`沿 当前路名`（空 → null）。 */
fun NaviState.alongLine(): String? =
    currentRoad.takeIf { it.isNotBlank() }?.let { "沿 $it" }
