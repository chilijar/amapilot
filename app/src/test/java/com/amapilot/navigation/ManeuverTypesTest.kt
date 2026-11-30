package com.amapilot.navigation

import androidx.car.app.navigation.model.LaneDirection
import androidx.car.app.navigation.model.Maneuver
import com.amap.api.navi.enums.IconType
import com.amap.api.navi.enums.LaneAction
import com.amapilot.navigation.NaviSession.LaneCell
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** AMap → AA 机动类型映射与结构化车道（仪表盘/HUD 行程推送模型）。 */
class ManeuverTypesTest {

    private fun cell(vararg actions: Int, recommended: Boolean = false) =
        LaneCell(actions.toList(), recommended)

    private fun shapes(lane: androidx.car.app.navigation.model.Lane) =
        lane.directions.map { it.shape }

    private fun recs(lane: androidx.car.app.navigation.model.Lane) =
        lane.directions.map { it.isRecommended }

    @Test
    fun turnsMapToConcreteManeuverTypes() {
        assertEquals(Maneuver.TYPE_TURN_NORMAL_LEFT, carManeuverType(IconType.LEFT))
        assertEquals(Maneuver.TYPE_TURN_NORMAL_RIGHT, carManeuverType(IconType.RIGHT))
        assertEquals(Maneuver.TYPE_TURN_SLIGHT_LEFT, carManeuverType(IconType.LEFT_FRONT))
        assertEquals(Maneuver.TYPE_TURN_SLIGHT_RIGHT, carManeuverType(IconType.RIGHT_FRONT))
        assertEquals(Maneuver.TYPE_TURN_SHARP_LEFT, carManeuverType(IconType.LEFT_BACK))
        assertEquals(Maneuver.TYPE_TURN_SHARP_RIGHT, carManeuverType(IconType.RIGHT_BACK))
        assertEquals(Maneuver.TYPE_U_TURN_LEFT, carManeuverType(IconType.LEFT_TURN_AROUND))
        assertEquals(Maneuver.TYPE_U_TURN_RIGHT, carManeuverType(IconType.U_TURN_RIGHT))
        assertEquals(Maneuver.TYPE_STRAIGHT, carManeuverType(IconType.STRAIGHT))
        assertEquals(Maneuver.TYPE_MERGE_LEFT, carManeuverType(IconType.MERGE_LEFT))
        assertEquals(Maneuver.TYPE_MERGE_RIGHT, carManeuverType(IconType.MERGE_RIGHT))
        assertEquals(Maneuver.TYPE_DESTINATION, carManeuverType(IconType.ARRIVED_DESTINATION))
    }

    @Test
    fun roundaboutUsesTypesWithoutExitNumber() {
        // ENTER_AND_EXIT_* 强制出口序号（AMap 无此数据，缺省会抛）→ 分离类型
        assertEquals(Maneuver.TYPE_ROUNDABOUT_ENTER_CCW, carManeuverType(IconType.ENTER_ROUNDABOUT))
        assertEquals(Maneuver.TYPE_ROUNDABOUT_EXIT_CCW, carManeuverType(IconType.OUT_ROUNDABOUT))
    }

    @Test
    fun noManeuverForNoneDefaultAndPedestrianIcons() {
        assertNull(carManeuverType(IconType.NONE))
        assertNull(carManeuverType(IconType.DEFAULT))
        assertNull(carManeuverType(IconType.CROSSWALK))
    }

    @Test
    fun cueFallsBackToManeuverVerbWhenPhoneCardIsTextless() {
        assertEquals("直行", carManeuverCue(IconType.STRAIGHT))
        assertEquals("左转", carManeuverCue(IconType.LEFT))
        assertEquals("左前方", carManeuverCue(IconType.LEFT_FRONT))
        assertEquals("掉头", carManeuverCue(IconType.U_TURN_RIGHT))
        assertEquals("向左并线", carManeuverCue(IconType.MERGE_LEFT))
        assertEquals("进入环岛", carManeuverCue(IconType.ENTER_ROUNDABOUT))
        assertEquals("", carManeuverCue(IconType.NONE))
    }

    @Test
    fun everyMappedTypePassesManeuverBuilderValidation() {
        listOf(
            IconType.LEFT, IconType.RIGHT, IconType.LEFT_FRONT, IconType.RIGHT_FRONT,
            IconType.LEFT_BACK, IconType.RIGHT_BACK, IconType.LEFT_TURN_AROUND,
            IconType.U_TURN_RIGHT, IconType.STRAIGHT, IconType.MERGE_LEFT, IconType.MERGE_RIGHT,
            IconType.ENTER_ROUNDABOUT, IconType.ENTRY_RING_UTURN, IconType.OUT_ROUNDABOUT,
            IconType.ARRIVED_DESTINATION, IconType.FERRY
        ).forEach { icon ->
            carManeuverType(icon)?.let { Maneuver.Builder(it).build() }
        }
    }

    @Test
    fun lanesKeepOrderAndMarkRecommendedBranchAtManeuverJunction() {
        val lanes = listOf(
            cell(LaneAction.LANE_ACTION_LEFT),
            cell(LaneAction.LANE_ACTION_AHEAD_LEFT, recommended = true),
            cell(LaneAction.LANE_ACTION_AHEAD, recommended = true)
        )
        val out = carLanesOf(
            lanes, LaneDir.LEFT, linksToManeuver = 1, stepRemainMeters = 100, linkRemainMeters = -1
        )
        assertEquals(3, out.size)
        // 左→右顺序保持；非推荐车道全部 false
        assertEquals(listOf(LaneDirection.SHAPE_NORMAL_LEFT), shapes(out[0]))
        assertEquals(listOf(false), recs(out[0]))
        // 机动点路口：推荐车道含机动方向 → 仅左转分支推荐（与 LaneRow 同源）
        assertEquals(
            listOf(LaneDirection.SHAPE_STRAIGHT, LaneDirection.SHAPE_NORMAL_LEFT), shapes(out[1])
        )
        assertEquals(listOf(false, true), recs(out[1]))
        // 引擎推荐的直行车道整箭头高亮
        assertEquals(listOf(LaneDirection.SHAPE_STRAIGHT), shapes(out[2]))
        assertEquals(listOf(true), recs(out[2]))
    }

    @Test
    fun lanesWithoutEngineRecommendationFallBackToManeuverDirection() {
        val lanes = listOf(
            cell(LaneAction.LANE_ACTION_AHEAD),
            cell(LaneAction.LANE_ACTION_LEFT),
            cell(LaneAction.LANE_ACTION_AHEAD_RIGHT)
        )
        val out = carLanesOf(
            lanes, LaneDir.LEFT, linksToManeuver = 1, stepRemainMeters = 100, linkRemainMeters = -1
        )
        assertEquals(listOf(false), recs(out[0]))
        assertEquals(listOf(true), recs(out[1]))
        assertEquals(
            listOf(LaneDirection.SHAPE_STRAIGHT, LaneDirection.SHAPE_NORMAL_RIGHT), shapes(out[2])
        )
        assertEquals(listOf(false, false), recs(out[2]))
    }

    @Test
    fun intermediateJunctionHighlightsStraight() {
        val lanes = listOf(cell(LaneAction.LANE_ACTION_LEFT), cell(LaneAction.LANE_ACTION_AHEAD))
        val out = carLanesOf(
            lanes, LaneDir.LEFT, linksToManeuver = 3, stepRemainMeters = 800, linkRemainMeters = -1
        )
        assertEquals(listOf(false), recs(out[0]))
        assertEquals(listOf(true), recs(out[1]))
    }

    @Test
    fun specialLanesKeepCountWithUnknownShape() {
        val lanes = listOf(
            cell(LaneAction.LANE_ACTION_BUS, recommended = true),
            cell(LaneAction.LANE_ACTION_AHEAD)
        )
        val out = carLanesOf(
            lanes, LaneDir.STRAIGHT, linksToManeuver = 1, stepRemainMeters = 100, linkRemainMeters = -1
        )
        assertEquals(2, out.size)
        assertEquals(listOf(LaneDirection.SHAPE_UNKNOWN), shapes(out[0]))
        assertEquals(listOf(true), recs(out[0]))
        assertEquals(listOf(LaneDirection.SHAPE_STRAIGHT), shapes(out[1]))
    }
}
