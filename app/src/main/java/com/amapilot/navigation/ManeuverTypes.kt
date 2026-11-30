package com.amapilot.navigation

import androidx.car.app.navigation.model.Lane
import androidx.car.app.navigation.model.LaneDirection
import androidx.car.app.navigation.model.Maneuver
import com.amap.api.navi.enums.IconType
import com.amap.api.navi.enums.LaneAction

/**
 * AMap [IconType] → Android Auto [Maneuver] 类型（仪表盘/HUD 行程推送用，见
 * [com.amapilot.auto.TripPusher]）。返回 null = 无机动可表达（NONE/DEFAULT/步行类），
 * 此时只发 cue 文本兜底——未知类型的机动部分车辆会整条跳过。
 *
 * 环岛：`ROUNDABOUT_ENTER_AND_EXIT_*` 强制要求出口序号（缺省时
 * `Maneuver.Builder.build` 抛 IllegalArgumentException），AMap 不提供出口数 →
 * 用 ENTER/EXIT 分离类型；中国靠右行驶 = 环岛逆时针（CCW）。
 */
internal fun carManeuverType(iconType: Int): Int? = when (iconType) {
    IconType.LEFT, IconType.TurnLeftAcross, IconType.AcrossTurnLeft ->
        Maneuver.TYPE_TURN_NORMAL_LEFT
    IconType.RIGHT, IconType.TurnRightAcross, IconType.AcrossTurnRight ->
        Maneuver.TYPE_TURN_NORMAL_RIGHT
    IconType.LEFT_FRONT, IconType.TurnLeftDiagonal -> Maneuver.TYPE_TURN_SLIGHT_LEFT
    IconType.RIGHT_FRONT, IconType.TurnRightDiagonal -> Maneuver.TYPE_TURN_SLIGHT_RIGHT
    IconType.LEFT_BACK -> Maneuver.TYPE_TURN_SHARP_LEFT
    IconType.RIGHT_BACK -> Maneuver.TYPE_TURN_SHARP_RIGHT
    IconType.LEFT_TURN_AROUND, IconType.ENTRY_RING_UTURN -> Maneuver.TYPE_U_TURN_LEFT
    IconType.U_TURN_RIGHT -> Maneuver.TYPE_U_TURN_RIGHT
    IconType.STRAIGHT, IconType.SPECIAL_CONTINUE, IconType.ARRIVED_TOLLGATE,
    IconType.ARRIVED_TUNNEL -> Maneuver.TYPE_STRAIGHT
    IconType.MERGE_LEFT -> Maneuver.TYPE_MERGE_LEFT
    IconType.MERGE_RIGHT -> Maneuver.TYPE_MERGE_RIGHT
    IconType.ENTER_ROUNDABOUT, IconType.ENTRY_LEFT_RING, IconType.ENTRY_RING_LEFT,
    IconType.ENTRY_RING_RIGHT, IconType.ENTRY_RING_CONTINUE, IconType.ENTRY_LEFTRINGU_TURN ->
        Maneuver.TYPE_ROUNDABOUT_ENTER_CCW
    IconType.OUT_ROUNDABOUT, IconType.LEAVE_LEFT_RING -> Maneuver.TYPE_ROUNDABOUT_EXIT_CCW
    IconType.ARRIVED_DESTINATION, IconType.ARRIVED_WAYPOINT, IconType.ARRIVED_SERVICE_AREA ->
        Maneuver.TYPE_DESTINATION
    IconType.FERRY -> Maneuver.TYPE_FERRY_BOAT
    else -> null
}

/** 单车道多方向时的展开顺序（直行 → 转向 → 掉头）。 */
private val LANE_DIR_ORDER = listOf(
    LaneDir.STRAIGHT, LaneDir.LEFT, LaneDir.RIGHT, LaneDir.UTURN_LEFT, LaneDir.UTURN_RIGHT
)

/**
 * 仪表盘/HUD 的 cue 兜底：手机卡片对部分 [IconType] 刻意只出图标不出文字
 * （[NaviSession.actionText] 返回空），但仪表盘/HUD 没有我们的图标，只能靠文本。
 * 按 [carManeuverType] 给一个与 [NaviSession.actionText] 同风格的短句；无机动时为空。
 */
internal fun carManeuverCue(iconType: Int): String = when (carManeuverType(iconType)) {
    null -> ""
    Maneuver.TYPE_TURN_NORMAL_LEFT, Maneuver.TYPE_TURN_SHARP_LEFT -> "左转"
    Maneuver.TYPE_TURN_NORMAL_RIGHT, Maneuver.TYPE_TURN_SHARP_RIGHT -> "右转"
    Maneuver.TYPE_TURN_SLIGHT_LEFT -> "左前方"
    Maneuver.TYPE_TURN_SLIGHT_RIGHT -> "右前方"
    Maneuver.TYPE_U_TURN_LEFT, Maneuver.TYPE_U_TURN_RIGHT -> "掉头"
    Maneuver.TYPE_STRAIGHT -> "直行"
    Maneuver.TYPE_MERGE_LEFT -> "向左并线"
    Maneuver.TYPE_MERGE_RIGHT -> "向右并线"
    Maneuver.TYPE_ROUNDABOUT_ENTER_CCW -> "进入环岛"
    Maneuver.TYPE_ROUNDABOUT_EXIT_CCW -> "驶出环岛"
    Maneuver.TYPE_DESTINATION -> "到达终点"
    Maneuver.TYPE_FERRY_BOAT -> "乘轮渡"
    else -> ""
}

/** [LaneDir] → AA [LaneDirection] 形状常量。 */
private fun laneShapeOf(dir: LaneDir): Int = when (dir) {
    LaneDir.STRAIGHT -> LaneDirection.SHAPE_STRAIGHT
    LaneDir.LEFT -> LaneDirection.SHAPE_NORMAL_LEFT
    LaneDir.RIGHT -> LaneDirection.SHAPE_NORMAL_RIGHT
    LaneDir.UTURN_LEFT -> LaneDirection.SHAPE_U_TURN_LEFT
    LaneDir.UTURN_RIGHT -> LaneDirection.SHAPE_U_TURN_RIGHT
}

/** 特殊车道（公交/潮汐/可变/空位）：无方向箭头（与 [com.amapilot.ui.components.LaneRow] 判定一致）。 */
private fun isSpecialLane(actions: IntArray): Boolean = actions.any {
    it == LaneAction.LANE_ACTION_BUS || it == LaneAction.LANE_ACTION_TIDAL ||
        it == LaneAction.LANE_ACTION_VARIABLE || it == LaneAction.LANE_ACTION_EMPTY ||
        it == LaneAction.LANE_ACTION_NULL
}

/**
 * 车道条 → AA 结构化车道（仪表盘/HUD 的主要消费形态：`Step.Builder.addLane` javadoc
 * 明示车道信息主要用于车辆仪表盘和平视显示器）。方向展开与高亮语义与
 * [com.amapilot.ui.components.LaneRow] 完全同源（[laneDirsOf] + [resolveLaneHighlight]）：
 * 该车道推荐走的方向 `isRecommended=true`，其余 false。车道按 AMap 顺序左→右。
 *
 * 特殊车道以 `SHAPE_UNKNOWN` 占位保持车道数（空位不推荐；公交/潮汐/可变沿用引擎
 * 推荐标记，与 LaneRowCell 着色一致）。
 */
internal fun carLanesOf(
    lanes: List<NaviSession.LaneCell>,
    active: LaneDir,
    linksToManeuver: Int,
    stepRemainMeters: Int,
    linkRemainMeters: Int,
): List<Lane> {
    val highlight = resolveLaneHighlight(
        lanes.map { it.actions }, active, lanes.map { it.recommended },
        linksToManeuver, stepRemainMeters, linkRemainMeters
    )
    return lanes.mapIndexed { i, cell ->
        val actions = cell.actions.toIntArray()
        val activeDirs = highlight.laneDirs.getOrElse(i) { emptySet() }
        val b = Lane.Builder()
        if (actions.isEmpty() || isSpecialLane(actions)) {
            b.addDirection(LaneDirection.create(LaneDirection.SHAPE_UNKNOWN, cell.recommended))
        } else {
            val dirs = laneDirsOf(actions)
            LANE_DIR_ORDER.filter { dirs.has(it) }.forEach { dir ->
                b.addDirection(LaneDirection.create(laneShapeOf(dir), dir in activeDirs))
            }
        }
        b.build()
    }
}
