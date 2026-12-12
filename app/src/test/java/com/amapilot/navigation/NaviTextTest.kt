package com.amapilot.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 方向卡共用文案层（手机 TBT / 车机 / AmapNaviPage 备用入口单一来源）。 */
class NaviTextTest {

    @Test
    fun distanceFormats() {
        assertEquals("0 米", naviDistanceText(0))
        assertEquals("9 米", naviDistanceText(9))      // <10m 保留精确（floor 会归 0）
        assertEquals("40 米", naviDistanceText(49))     // <100m 10 米级
        assertEquals("60 米", naviDistanceText(64))
        assertEquals("90 米", naviDistanceText(99))
        assertEquals("200 米", naviDistanceText(243))   // <1km 50 米级（Google 梯级）
        assertEquals("950 米", naviDistanceText(999))
        assertEquals("1.0 公里", naviDistanceText(1000))
        assertEquals("2.4 公里", naviDistanceText(2430)) // <10km 100 米级一位小数
        assertEquals("12 公里", naviDistanceText(12340)) // ≥10km 整公里
    }

    @Test
    fun durationFormats() {
        assertEquals("1 分钟内", naviDurationText(30))   // 原车机 "<1 min" 语义
        assertEquals("1 分钟", naviDurationText(60))
        assertEquals("59 分钟", naviDurationText(3599))
        assertEquals("1 小时 0 分", naviDurationText(3600))
        assertEquals("2 小时 5 分", naviDurationText(7500))
    }

    @Test
    fun maneuverLineJoinsActionAndRoad() {
        assertEquals("左转进入南京西路", NaviState(actionText = "左转进入", nextRoad = "南京西路").maneuverLine())
        assertEquals("直行", NaviState(actionText = "直行").maneuverLine())
        assertNull(NaviState(actionText = "", nextRoad = "").maneuverLine())
    }

    /** 左后方/右后方（急转）按左转/右转播报（用户定稿 2026-11，与图标侧同步）。 */
    @Test
    fun sharpTurnVerbsCollapseToRegularTurns() {
        assertEquals("左转", NaviSession.actionText(com.amap.api.navi.enums.IconType.LEFT_BACK))
        assertEquals("右转", NaviSession.actionText(com.amap.api.navi.enums.IconType.RIGHT_BACK))
        // 相邻档位不受影响
        assertEquals("左前方", NaviSession.actionText(com.amap.api.navi.enums.IconType.LEFT_FRONT))
        assertEquals("掉头", NaviSession.actionText(com.amap.api.navi.enums.IconType.LEFT_TURN_AROUND))
    }

    @Test
    fun alongLineHidesWhenBlank() {
        assertEquals("沿 建国路", NaviState(currentRoad = "建国路").alongLine())
        assertNull(NaviState(currentRoad = "").alongLine())
    }

    /** 停止线口径（基础 MANEUVER_LEAD_M=15）：引擎机动点 ≈ 路口中心，转向语义在停止线。 */
    @Test
    fun maneuverRemainUsesStopLineReference() {
        assertEquals(85, NaviState(stepRemainMeters = 100).maneuverRemainMeters())
        assertEquals(0, NaviState(stepRemainMeters = 15).maneuverRemainMeters())
        // 负值归 0（引擎口径 < 前移量 = 人车已在停止线）
        assertEquals(0, NaviState(stepRemainMeters = 3).maneuverRemainMeters())
        assertEquals(0, NaviState(stepRemainMeters = 0).maneuverRemainMeters())
        // 提前量按路口自动调整时随之变化
        assertEquals(40, NaviState(stepRemainMeters = 100, maneuverLeadM = 60).maneuverRemainMeters())
    }

    private val latM = 1.0 / 111_320.0
    private val lngM = 1.0 / (111_320.0 * 0.857)

    /** (北向米, 东向米) → 经纬点。 */
    private fun ne(northM: Double, eastM: Double) =
        com.amap.api.maps.model.LatLng(31.0 + northM * latM, 121.0 + eastM * lngM)

    private fun lead(pts: List<com.amap.api.maps.model.LatLng>, maneuverIdx: Int): Int {
        return maneuverLeadMeters(cumulativeMeters(pts), turnDegrees(pts), maneuverIdx)
    }

    /** 普通路口：转向就发生在机动点上 → 保持基础提前量。 */
    @Test
    fun leadStaysBaseWhenTurnIsAtManeuverPoint() {
        // 北行 150m → 机动点(idx 3) 右转东行
        val pts = listOf(ne(0.0, 0.0), ne(50.0, 0.0), ne(100.0, 0.0), ne(150.0, 0.0),
            ne(150.0, 50.0), ne(150.0, 100.0))
        assertEquals(MANEUVER_LEAD_M, lead(pts, 3))
    }

    /** 大路口形态（世纪大道实测）：机动点前 45m 处折 45°、其后顺直 → 提前量 = 基础 + 45。 */
    @Test
    fun leadGrowsWhenTurnStartsBeforeManeuverPoint() {
        val d = 45.0
        val dx = d * 0.7071
        val pts = listOf(ne(0.0, 0.0), ne(100.0, 0.0), ne(150.0, 0.0),      // idx 2：折 45°
            ne(150.0 + dx, dx),                                            // idx 3：机动点
            ne(150.0 + 2 * dx, 2 * dx), ne(150.0 + 3 * dx, 3 * dx))
        assertEquals(MANEUVER_LEAD_M + 45, lead(pts, 3))
    }

    /** 左转形态：转弯顶点在机动点前 30m → 提前量 = 基础 + 30。 */
    @Test
    fun leadGrowsForLeftTurnApexBeforeManeuverPoint() {
        val pts = listOf(ne(0.0, 0.0), ne(100.0, 0.0), ne(130.0, 0.0),   // idx 2：左转 90°
            ne(130.0, -30.0),                                            // idx 3：机动点
            ne(130.0, -80.0))
        assertEquals(MANEUVER_LEAD_M + 30, lead(pts, 3))
    }

    /** 折点离机动点太远（>60m，属于别的弯）或太近（<15m，曲线细节）→ 不提前。 */
    @Test
    fun leadIgnoresDistantOrTinyKinks() {
        val dx = 150.0 * 0.7071
        val far = listOf(ne(0.0, 0.0), ne(50.0, 0.0), ne(50.0 + dx, dx),
            ne(50.0 + 2 * dx, 2 * dx))
        assertEquals(MANEUVER_LEAD_M, lead(far, 3))
        val tiny = listOf(ne(0.0, 0.0), ne(100.0, 0.0), ne(108.0, 0.0),
            ne(108.0 + 8 * 0.7071, 8 * 0.7071), ne(108.0 + 58 * 0.7071, 58 * 0.7071))
        assertEquals(MANEUVER_LEAD_M, lead(tiny, 3))
    }

    /** 机动点之前是缓弯/连续弯（折角 12°~30°）→ 不属于同一转弯段，不提前。 */
    @Test
    fun leadIgnoresGentleCurvesBeforeManeuverPoint() {
        // idx 2 折 20°，再行 40m 到机动点
        val a = Math.toRadians(20.0)
        val pts = listOf(ne(0.0, 0.0), ne(100.0, 0.0),
            ne(100.0 + 40 * Math.cos(a), 40 * Math.sin(a)), ne(140.0, 20.0), ne(180.0, 20.0))
        assertEquals(MANEUVER_LEAD_M, lead(pts, 3))
    }

    /** 非法下标（越界/数组不一致）→ 基础提前量，不崩。 */
    @Test
    fun leadIsBaseForInvalidInput() {
        val pts = listOf(ne(0.0, 0.0), ne(50.0, 0.0), ne(100.0, 0.0))
        val cum = cumulativeMeters(pts)
        val turn = turnDegrees(pts)
        assertEquals(MANEUVER_LEAD_M, maneuverLeadMeters(cum, turn, -1))
        assertEquals(MANEUVER_LEAD_M, maneuverLeadMeters(cum, turn, 3))
        assertEquals(MANEUVER_LEAD_M, maneuverLeadMeters(cum, DoubleArray(1), 1))
    }

    /** 折角符号：罗盘方位增量，右转为正、左转为负。 */
    @Test
    fun turnDegreesSignMatchesTurnDirection() {
        val right = listOf(ne(0.0, 0.0), ne(50.0, 0.0), ne(50.0, 50.0))
        assertEquals(90.0, turnDegrees(right)[1], 0.5)
        val left = listOf(ne(0.0, 0.0), ne(50.0, 0.0), ne(50.0, -50.0))
        assertEquals(-90.0, turnDegrees(left)[1], 0.5)
    }
}
