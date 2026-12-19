package com.amapilot.navigation

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 停车态判定：车表轮速路径（紧迟滞，原始值即判据）+ 引擎/GPS 兜底路径
 *  （EMA 迟滞 + 锚点逃逸）双路径覆盖。 */
class StandstillGateTest {

    private val t0 = 1_000_000L

    /** 真车停车实录形态：fix 游走 ±5m、引擎速度在 0~5 间闪。 */
    @Test
    fun engineNoiseWithJitterEntersStandstillAndStays() {
        val g = StandstillGate()
        val speeds = listOf(2, 0, 5, 1, 0, 3, 2, 0, 4, 0, 2, 5, 0, 1, 0)
        val wobble = listOf(
            0.0 to 0.0, 2.0 to -1.0, -3.0 to 2.0, 4.0 to 0.0, -1.0 to -4.0,
            2.0 to 3.0, 0.0 to 0.0, -4.0 to 1.0, 3.0 to -2.0, 0.0 to 0.0,
            1.0 to 2.0, -2.0 to 0.0, 3.0 to 1.0, 0.0 to -3.0, 1.0 to 0.0
        )
        var stopped = false
        speeds.indices.forEach { i ->
            // 1m ≈ 1e-5 度
            val lat = 31.0 + wobble[i].first * 1e-5
            val lng = 121.0 + wobble[i].second * 1e-5
            stopped = g.update(lat, lng, speeds[i].toFloat(), t0 + i * 1_000L)
        }
        assertTrue("噪声序列 15s 后应判停车", stopped)
        // 再喂 5s 噪声：保持停车（游走 <15m 锚点、EMA < 退出线）
        for (i in 0 until 5) {
            stopped = g.update(
                31.0 + (i % 3 - 1) * 3e-5, 121.0 + (i % 2) * 4e-5,
                (i % 3).toFloat(), t0 + 15_000L + i * 1_000L
            )
        }
        assertTrue(stopped)
    }

    /** 起步（引擎速度 10+）：非对称 EMA 快速跟上，~2 拍退出。 */
    @Test
    fun launchExitsPromptly() {
        val g = StandstillGate()
        g.update(31.0, 121.0, 0f, t0)
        g.update(31.0, 121.0, 0f, t0 + 1_000L)
        g.update(31.0, 121.0, 0f, t0 + 2_000L)
        g.update(31.0, 121.0, 0f, t0 + 3_000L)
        // 起步 12km/h：EMA 升系数 0.7 → 8.4 ≥ 8 退出
        assertFalse(g.update(31.0, 121.0, 12f, t0 + 4_000L))
    }

    /** 蠕行（速度不达退出线）由锚点逃逸兜底退出；持续 6km/h（≥进入线 5）的
     *  EMA 恒在进入线上 → 逃逸后不再重进停车态。 */
    @Test
    fun slowCreepExitsViaAnchorEscape() {
        val g = StandstillGate()
        // 停住
        g.update(31.0, 121.0, 0f, t0)
        assertTrue(g.update(31.0, 121.0, 0f, t0 + 2_000L))
        // 6km/h 蠕行：每秒 ~1.7m，锚点逃逸 ~9s 退出；此后 EMA ≈6 ≥ 进入线 5，
        // 候选不再重启（速度显示/位置跟随恢复）
        var stopped = true
        for (i in 1..12) {
            stopped = g.update(
                31.0 + i * 1.5e-5, 121.0, 6f, t0 + 3_000L + i * 1_000L
            )
        }
        assertFalse("蠕行 18m 应经锚点逃逸退出且不再重进", stopped)
    }

    /** 行驶中：EMA 恒高于进入线，永不进停车态。 */
    @Test
    fun steadyDrivingNeverStops() {
        val g = StandstillGate()
        var stopped = false
        for (i in 0 until 30) {
            stopped = g.update(
                31.0 + i * 4.5e-4, 121.0, 40f, t0 + i * 1_000L
            )
        }
        assertFalse(stopped)
    }

    /** 红灯停车→绿灯起步：进入/退出往返无粘滞。 */
    @Test
    fun stopAndGoCyclesCleanly() {
        val g = StandstillGate()
        // 行驶
        assertFalse(g.update(31.0, 121.0, 40f, t0))
        // 刹停（速度穿 8→3→0，非对称 EMA 下行）
        g.update(31.0, 121.0, 8f, t0 + 1_000L)
        g.update(31.0, 121.0, 3f, t0 + 2_000L)
        g.update(31.0, 121.0, 0f, t0 + 3_000L)
        g.update(31.0, 121.0, 0f, t0 + 4_000L)
        g.update(31.0, 121.0, 0f, t0 + 5_000L)
        g.update(31.0, 121.0, 0f, t0 + 6_000L)
        val stoppedAtRed = g.update(31.0, 121.0, 0f, t0 + 7_000L)
        assertTrue(stoppedAtRed)
        // 起步
        assertFalse(g.update(31.0, 121.0, 15f, t0 + 8_000L))
        assertFalse(g.update(31.0, 121.0, 30f, t0 + 9_000L))
    }

    // ── 车表轮速路径（authoritative）──

    /** 车表路径：轮速 0 持续确认期即停车；GPS 游走不误触退出。 */
    @Test
    fun carSpeedPathIgnoresGpsWander() {
        val g = StandstillGate()
        g.update(31.0, 121.0, 0f, t0, authoritative = true)
        g.update(31.0, 121.0, 0f, t0 + 1_000L, authoritative = true)
        var stopped = g.update(31.0, 121.0, 0f, t0 + 2_000L, authoritative = true)
        assertTrue(stopped)
        // GPS 游走 ±40m（引擎路径会误触锚点逃逸）：车表路径不受影响
        for (i in 1..5) {
            stopped = g.update(
                31.0 + i * 4e-4, 121.0, 0f,
                t0 + 3_000L + i * 1_000L, authoritative = true
            )
        }
        assertTrue("车表速度 0 = 轮子不转，GPS 游走不得破坏停车判定", stopped)
    }

    @Test
    fun persistentThreePointNineFromCarSpeedSettlesAtStandstill() {
        val gate = StandstillGate()
        assertFalse(gate.update(31.0, 121.0, 3.9f, t0, authoritative = true))
        assertFalse(gate.update(31.0, 121.0, 3.9f, t0 + 1_999L, authoritative = true))
        assertTrue(gate.update(31.0, 121.0, 3.9f, t0 + 2_000L, authoritative = true))
        assertTrue(gate.update(31.0, 121.0, 3.9f, t0 + 3_000L, authoritative = true))
        assertFalse(gate.update(31.0, 121.0, 4f, t0 + 4_000L, authoritative = true))
    }

    /** 车表路径：轮速 ≥4km/h 立即退出（蠕行可见，无 EMA 滞后）。 */
    @Test
    fun carSpeedPathExitsImmediatelyOnWheelMotion() {
        val g = StandstillGate()
        g.update(31.0, 121.0, 0f, t0, authoritative = true)
        g.update(31.0, 121.0, 0f, t0 + 1_000L, authoritative = true)
        assertTrue(g.update(31.0, 121.0, 0f, t0 + 2_000L, authoritative = true))
        // 5km/h 蠕行：直接退出（紧迟滞退出线 4）
        assertFalse(g.update(31.0, 121.0, 5f, t0 + 3_000L, authoritative = true))
    }

    /** 车表路径：瞬时零速（点刹/让行）不足确认期，不进停车态。 */
    @Test
    fun carSpeedPathMomentaryZeroDoesNotStop() {
        val g = StandstillGate()
        assertFalse(g.update(31.0, 121.0, 0f, t0, authoritative = true))
        assertFalse(g.update(31.0, 121.0, 10f, t0 + 1_500L, authoritative = true))
        assertFalse(g.update(31.0, 121.0, 0f, t0 + 1_800L, authoritative = true))
        assertFalse(g.update(31.0, 121.0, 12f, t0 + 2_500L, authoritative = true))
    }

    /** 通道切换：车表停车期间断供回落引擎路径，锚点已逐帧刷新不误退出。 */
    @Test
    fun channelSwitchKeepsAnchorFresh() {
        val g = StandstillGate()
        g.update(31.0, 121.0, 0f, t0, authoritative = true)
        g.update(31.1, 121.1, 0f, t0 + 1_000L, authoritative = true)
        assertTrue(g.update(31.2, 121.2, 0f, t0 + 2_000L, authoritative = true))
        // 断供：引擎路径接手（速度噪声 2~5、位置继续游走）——锚已是 (31.2,121.2)
        var stopped = true
        for (i in 1..3) {
            stopped = g.update(
                31.2 + i * 2e-5, 121.2, (i % 4).toFloat(), t0 + 3_000L + i * 1_000L
            )
        }
        assertTrue("引擎路径接手后不应因陈旧锚点误退出", stopped)
    }

    /** reset 清状态。 */
    @Test
    fun resetClearsState() {
        val g = StandstillGate()
        g.update(31.0, 121.0, 0f, t0)
        g.update(31.0, 121.0, 0f, t0 + 2_000L)
        g.reset()
        assertFalse(g.update(31.0, 121.0, 0f, t0 + 3_000L))
    }
}
