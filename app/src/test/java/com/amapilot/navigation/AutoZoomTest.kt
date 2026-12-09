package com.amapilot.navigation

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 导航跟随态自适应 zoom（手机 TBT / 车机单一来源 [AutoZoom]）：
 * 速度对数曲线（基础项，连续）+ 高速下探（**档位 + 稳定确认**，2026-12 二次定稿：
 * 连续渐变在速度噪声/边界波动下蠕动不平滑 → [AutoZoom.GearBox] dwell 分档）+
 * 机动拉近分带（窗口起点按接近时间换算：max(500m, 30s×v)）。
 *
 * 档位表：界 [60, 80, 100] → 档 0..3；dive [0, 0, 0.7, 1.5]；锚点（屏高分数）
 * [0.20, 0.2375, 0.275, 0.3125]（= 400 参考屏 80/95/110/125px，跨分辨率形态恒定）。
 * 基础曲线参考值（log₂ 斜率 1.2，夹 [12,18.5]）：v≤10→18.5；20→17.3；40→16.1；
 * 60→15.4；90→14.7；120→14.2；240+→13（夹底）。
 * 档位目标值：90km/h(档2)→14.0；120km/h(档3)→12.7（前方 ~600m→~1.5km）。
 * 机动分带：≥窗口起点无；起点→100m 线性 0→+1.6；≤100m 满格。
 * 窗口起点：0~60km/h→500m；90→750m；120→1000m。
 */
class AutoZoomTest {

    private fun diveFor(v: Float) = AutoZoom.GEAR_DIVE[AutoZoom.gearForSpeed(v)]

    @Test
    fun speedCurveMatchesCalibration() {
        // 纯速度曲线（无机动，档位 dive 按各自速度档）
        assertEquals(18.5f, AutoZoom.target(0f, Float.MAX_VALUE, 0f), 1e-3f)
        assertEquals(18.5f, AutoZoom.target(10f, Float.MAX_VALUE, 0f), 1e-3f)
        assertEquals(17.3f, AutoZoom.target(20f, Float.MAX_VALUE, 0f), 0.05f)
        assertEquals(16.1f, AutoZoom.target(40f, Float.MAX_VALUE, 0f), 0.05f)
        assertEquals(15.4f, AutoZoom.target(60f, Float.MAX_VALUE, 0f), 0.05f)
        // 高速封底 12（240 = 档 3 满格下探，base 13 − 1.5 → 夹 12）
        assertEquals(12f, AutoZoom.target(240f, Float.MAX_VALUE, diveFor(240f)), 1e-3f)
    }

    @Test
    fun gearLookupFollowsBounds() {
        // 边界值属于较低档（60 = 档 0 顶、100 = 档 2 顶）
        assertEquals(0, AutoZoom.gearForSpeed(0f))
        assertEquals(0, AutoZoom.gearForSpeed(60f))
        assertEquals(1, AutoZoom.gearForSpeed(61f))
        assertEquals(1, AutoZoom.gearForSpeed(80f))
        assertEquals(2, AutoZoom.gearForSpeed(81f))
        assertEquals(2, AutoZoom.gearForSpeed(100f))
        assertEquals(3, AutoZoom.gearForSpeed(101f))
        assertEquals(3, AutoZoom.gearForSpeed(240f))
    }

    @Test
    fun gearDiveExtendsLookahead() {
        // 档 0/1（≤80km/h）不下探 = 旧曲线低速行为继承
        assertEquals(15.26f, AutoZoom.target(65f, Float.MAX_VALUE, 0f), 0.05f)
        // 档 2（80~100）：base 14.7 − 0.7 = 14.0
        assertEquals(14.0f, AutoZoom.target(90f, Float.MAX_VALUE, diveFor(90f)), 0.05f)
        // 档 3（≥100）：base 14.2 − 1.5 = 12.7（前方 ~600m→~1.5km）
        assertEquals(12.7f, AutoZoom.target(120f, Float.MAX_VALUE, diveFor(120f)), 0.05f)
        // 101km/h 起即满格档（100 = 档 2 顶；101 → 12.99 ≈ 13.0）
        assertEquals(13.0f, AutoZoom.target(101f, Float.MAX_VALUE, diveFor(101f)), 0.05f)
        // 档位表完整：dive/锚点分数与档界一一对应
        assertEquals(4, AutoZoom.GEAR_DIVE.size)
        assertEquals(4, AutoZoom.GEAR_AHEAD_FRAC.size)
        assertEquals(3, AutoZoom.GEAR_SPEED_BOUNDS.size)
    }

    @Test
    fun gearBoxConfirmsAfterDwell() {
        val gb = AutoZoom.GearBox()
        // 首帧按速度直定（导航中途接入无冷启动窄视野）
        assertEquals(3, gb.update(120f, 0L))
        assertEquals(3, gb.gear)

        // 升档 dwell 5s：城市档起步提速进快速路档
        val gb2 = AutoZoom.GearBox()
        assertEquals(0, gb2.update(50f, 0L))
        assertEquals(0, gb2.update(65f, 1_000L))      // 候选档 1，计时开始
        assertEquals(0, gb2.update(65f, 5_999L))      // 差 1ms 未满 dwell
        assertEquals(1, gb2.update(65f, 6_000L))      // 稳定 5s → 切档

        // 降档 dwell 8s（非对称：出高速视野晚收无害）
        assertEquals(3, gb.update(120f, 10_000L))
        assertEquals(3, gb.update(50f, 11_000L))      // 候选档 0，计时开始
        assertEquals(3, gb.update(50f, 18_999L))
        assertEquals(0, gb.update(50f, 19_000L))      // 稳定 8s → 降档

        // 跨档直跳：提速穿越中间档不逐档切换（ dwell 内候选持续变化即重置）
        val gb3 = AutoZoom.GearBox()
        assertEquals(0, gb3.update(50f, 0L))
        assertEquals(0, gb3.update(120f, 1_000L))     // 候选直接档 3
        assertEquals(3, gb3.update(120f, 6_000L))     // 5s 后直跳档 3

        // 候选抖动重置：速度回落清候选，再上来须重新计满 dwell
        val gb4 = AutoZoom.GearBox()
        assertEquals(0, gb4.update(50f, 0L))
        assertEquals(0, gb4.update(65f, 1_000L))      // 候选 1 since=1000
        assertEquals(0, gb4.update(50f, 2_000L))      // 回落 → 清候选
        assertEquals(0, gb4.update(65f, 3_000L))      // 重新计 since=3000
        assertEquals(0, gb4.update(65f, 7_000L))      // 4000ms < 5s 不切
        assertEquals(1, gb4.update(65f, 8_000L))      // 5000ms → 切
    }

    @Test
    fun gearAheadFracAndSmoothApproach() {
        // 档位锚点查表（屏高分数，400 参考屏 = 80/95/110/125px；车屏高 70%→78%）：
        // 分数基准跨分辨率形态恒定——1920×720 上 0.20×720=144px，绝不漂回居中
        assertEquals(0.20f, AutoZoom.gearAheadFrac(0), 1e-4f)
        assertEquals(0.2375f, AutoZoom.gearAheadFrac(1), 1e-4f)
        assertEquals(0.275f, AutoZoom.gearAheadFrac(2), 1e-4f)
        assertEquals(0.3125f, AutoZoom.gearAheadFrac(3), 1e-4f)

        // 锚点平滑 = 纯步进（勿用 approach：SNAP_DIFF 会把 0.0375 档位差瞬跳）
        assertEquals(0.20625f, AutoZoom.approachAheadFrac(0.20f, 0.2375f), 1e-4f)
        assertEquals(0.23125f, AutoZoom.approachAheadFrac(0.2375f, 0.20f), 1e-4f)
        assertEquals(0.201f, AutoZoom.approachAheadFrac(0.20f, 0.201f), 1e-4f)      // 差<步长直达
        assertEquals(0.20625f, AutoZoom.approachAheadFrac(0.20f, 0.3125f), 1e-4f)   // 大差不 snap
    }

    @Test
    fun maneuverProximityAtCitySpeed() {
        // 60km/h 窗口 = 500m（30s×60/3.6 = 500，与旧距离版完全重合）：
        // ≥500m 无机动项；500→100m 线性；≤100m 满格 +1.6
        val far = AutoZoom.target(60f, 1_000f, 0f)
        val atStart = AutoZoom.target(60f, 500f, 0f)
        val mid = AutoZoom.target(60f, 300f, 0f)
        val near = AutoZoom.target(60f, 100f, 0f)
        val atManeuver = AutoZoom.target(60f, 5f, 0f)
        assertEquals("500m 处应无机动项", far, atStart, 1e-3f)
        assertTrue("越近越拉近", atStart < mid && mid < near)
        assertEquals("100m 内满格", near, atManeuver, 1e-3f)
        // 60km/h 基线 15.4 + 1.6 = 17.0
        assertEquals(17.0f, atManeuver, 0.05f)
        // 低速 + 贴近：夹在细节档上限 19.1（18.5 + 1.6 = 20.1 超限）
        assertEquals(19.1f, AutoZoom.target(15f, 5f, 0f), 0.05f)
    }

    @Test
    fun maneuverWindowScalesWithSpeed() {
        // 窗口起点 = max(500m, 30s×v)：低速兜底、高速按时间提前预告
        assertEquals(500f, AutoZoom.maneuverStartM(0f), 1e-3f)
        assertEquals(500f, AutoZoom.maneuverStartM(60f), 1e-3f)
        assertEquals(750f, AutoZoom.maneuverStartM(90f), 1e-3f)
        assertEquals(1000f, AutoZoom.maneuverStartM(120f), 1e-3f)
        // 120km/h：800m 已进窗口开始拉近（旧距离版 500m 才开始）
        assertTrue(
            "高速 800m 应开始拉近",
            AutoZoom.target(120f, 800f, 1.5f) > AutoZoom.target(120f, 1_500f, 1.5f)
        )
        // 90km/h：800m 仍在窗口外（750m 起）= 纯巡航值
        assertEquals(
            AutoZoom.target(90f, Float.MAX_VALUE, 0.7f),
            AutoZoom.target(90f, 800f, 0.7f), 1e-3f
        )
    }

    @Test
    fun maneuverFullBoostIsSpeedInvariant() {
        // 窗口起点随速度，但满格拉近幅度恒 = BOOST（100m 在任何速度都满格）
        for (v in listOf(20f, 30f, 60f, 90f, 120f)) {
            val d = diveFor(v)
            val delta = AutoZoom.target(v, 100f, d) - AutoZoom.target(v, 1_000f, d)
            assertEquals("v=$v 机动项应等幅", AutoZoom.BOOST, delta, 0.05f)
        }
    }

    @Test
    fun stoppedNearManeuverStillZoomsIn() {
        // 静止（v=0）：纯距离判定天然覆盖——500m 外无、100m 内满格
        assertEquals(18.5f, AutoZoom.target(0f, 600f, 0f), 0.05f)
        assertTrue("停在机动跟前应拉近", AutoZoom.target(0f, 50f, 0f) > 18.5f)
        assertEquals(19.1f, AutoZoom.target(0f, 50f, 0f), 0.05f) // 夹在细节档上限
    }

    @Test
    fun approachSmoothsAndSnaps() {
        // 步长 0.3（2026-12 提速：跨档 1.5 级 ≈ 5s 与锚点时标同步）、死区 0.05、差>3 吸附
        assertEquals(15.0f, AutoZoom.approach(15.2f, 15.0f), 1e-3f)   // 差 0.2 < 步长直达
        assertEquals(15.2f, AutoZoom.approach(15.2f, 15.22f), 1e-3f) // 死区不动
        assertEquals(14.9f, AutoZoom.approach(15.2f, 13.5f), 1e-3f)  // 差 1.7 = 步进 −0.3
        assertEquals(14.9f, AutoZoom.approach(15.2f, 12.5f), 1e-3f)  // 差 2.7 仍步进
        assertEquals(16.6f, AutoZoom.approach(13.0f, 16.6f), 1e-3f)  // 差 3.6 吸附直达目标
    }

    @Test
    fun tiltStaysAtBaseOutsideManeuverWindow() {
        // 巡航/无机动（MAX_VALUE）、远机动、速度门之上：恒基准 70°
        assertEquals(70f, AutoZoom.maneuverLiftTilt(0f, Float.MAX_VALUE), 1e-3f)
        assertEquals(70f, AutoZoom.maneuverLiftTilt(80f, 50f), 1e-3f)
        assertEquals(70f, AutoZoom.maneuverLiftTilt(10f, 600f), 1e-3f)
    }

    @Test
    fun tiltLiftsNearManeuverAtLowSpeed() {
        // 500→100m 线性上抬到 55°（速度门 30km/h 内窗口恒 500m，与机动拉近同带）
        assertEquals(70f, AutoZoom.maneuverLiftTilt(10f, 500f), 1e-3f)
        val mid = AutoZoom.maneuverLiftTilt(10f, 300f)
        assertEquals(55f, AutoZoom.maneuverLiftTilt(10f, 100f), 1e-3f)
        assertEquals(55f, AutoZoom.maneuverLiftTilt(0f, 5f), 1e-3f)
        assertTrue("坡道单调", 55f < mid && mid < 70f)
        assertEquals("300m 处半坡", 62.5f, mid, 0.01f)
    }

    @Test
    fun tiltRampRespectsCustomBase() {
        // 主屏 amapilot_car_tilt 覆盖作 base：低于 55 的 base 不被抬高
        assertEquals(45f, AutoZoom.maneuverLiftTilt(10f, 100f, 45f), 1e-3f)
        assertEquals(45f, AutoZoom.maneuverLiftTilt(80f, 50f, 45f), 1e-3f)
    }
}
