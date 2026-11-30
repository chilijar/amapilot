package com.amapilot.navigation

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** 内部道路播报降噪状态机：进区（任一信号）/出区（全部转正 + 最短时长）、
 *  重算类首播后静音、转向 10s 节流、新进区复位首播锁。 */
class InternalRoadMuteTest {

    private var now = 0L

    @Before
    fun setUp() {
        now = 0L
        InternalRoadMute.reset()
        InternalRoadMute.timeSource = { now }
    }

    @After
    fun tearDown() {
        InternalRoadMute.reset()
    }

    /** link 可读且内部（ownershipType≠0）。 */
    private fun internalLink() = InternalRoadMute.FrameSignals(true, true, true)

    /** link 可读且公共、路名有效（出区判定基准帧）。 */
    private fun publicNamed() = InternalRoadMute.FrameSignals(true, false, true)

    /** link 公共但路名空/无名道路（路名兜底进区）。 */
    private fun unnamedRoad() = InternalRoadMute.FrameSignals(true, false, false)

    /** link 读不到（偏航盲窗）。 */
    private fun unreadable() = InternalRoadMute.FrameSignals(false, false, true)

    // ── 进区/出区判定 ──

    @Test
    fun entersOnInternalLinkSignal() {
        assertEquals(InternalRoadMute.ZoneEvent.ENTERED, InternalRoadMute.onFrame(internalLink()))
    }

    @Test
    fun entersOnUnnamedRoadFallback() {
        assertEquals(InternalRoadMute.ZoneEvent.ENTERED, InternalRoadMute.onFrame(unnamedRoad()))
    }

    @Test
    fun noEnterOnPublicNamedRoad() {
        assertEquals(InternalRoadMute.ZoneEvent.NONE, InternalRoadMute.onFrame(publicNamed()))
    }

    @Test
    fun blindWindowHoldsZoneWithoutExit() {
        InternalRoadMute.onFrame(internalLink())
        now = 20_000
        // link 读不到（偏航盲窗）：不出区
        assertEquals(InternalRoadMute.ZoneEvent.NONE, InternalRoadMute.onFrame(unreadable()))
        // 仍在区内：重算文本首播放行、第二次起静音
        assertEquals("已重新规划路线", InternalRoadMute.filterEngineText("已重新规划路线"))
        assertNull(InternalRoadMute.filterEngineText("已重新规划路线"))
    }

    @Test
    fun noExitWhileRoadStillUnnamed() {
        InternalRoadMute.onFrame(internalLink())
        now = 20_000
        // 公共 link + 无名路 = 兜底平级 OR：仍在区内
        assertEquals(InternalRoadMute.ZoneEvent.NONE, InternalRoadMute.onFrame(unnamedRoad()))
    }

    @Test
    fun exitNeedsAllThreePositiveAndMinDuration() {
        InternalRoadMute.onFrame(internalLink())
        // 区内 3s < 5s：静默出区（无事件）
        now = 3_000
        assertEquals(InternalRoadMute.ZoneEvent.NONE, InternalRoadMute.onFrame(publicNamed()))
        // 重新进区后住满 5s：出区事件（驱动强制播报）
        InternalRoadMute.onFrame(internalLink())
        now = 9_000
        assertEquals(InternalRoadMute.ZoneEvent.EXITED, InternalRoadMute.onFrame(publicNamed()))
    }

    // ── 重算类文本：区内首播后静音 ──

    @Test
    fun rerouteFirstPlaysThenMutedUntilExit() {
        InternalRoadMute.onFrame(internalLink())
        val t = "已重新规划路线"
        assertEquals(t, InternalRoadMute.filterEngineText(t))
        assertNull(InternalRoadMute.filterEngineText(t))
        assertNull(InternalRoadMute.filterEngineText("您已偏航"))
        // 出区后照播（区外一切透传）
        now = 10_000
        InternalRoadMute.onFrame(publicNamed())
        assertEquals(t, InternalRoadMute.filterEngineText(t))
    }

    @Test
    fun newZoneInstanceReplaysFirstReroute() {
        InternalRoadMute.onFrame(internalLink())
        assertEquals("偏航", InternalRoadMute.filterEngineText("偏航"))
        assertNull(InternalRoadMute.filterEngineText("偏航"))
        // 出区再进区：新实例，首播锁复位
        now = 10_000
        InternalRoadMute.onFrame(publicNamed())
        InternalRoadMute.onFrame(internalLink())
        assertEquals("偏航", InternalRoadMute.filterEngineText("偏航"))
    }

    @Test
    fun outOfZoneEverythingPasses() {
        val reroute = "已重新规划路线"
        assertEquals(reroute, InternalRoadMute.filterEngineText(reroute))
        assertEquals(reroute, InternalRoadMute.filterEngineText(reroute))
        assertNull(InternalRoadMute.filterEngineText(null))
    }

    // ── 安全/到达类不静音 ──

    @Test
    fun safetyAndArrivalTextsAlwaysPass() {
        InternalRoadMute.onFrame(internalLink())
        now = 60_000
        assertEquals("到达目的地，本次导航结束", InternalRoadMute.filterEngineText("到达目的地，本次导航结束"))
        assertEquals("前方500米有限速60", InternalRoadMute.filterEngineText("前方500米有限速60"))
    }

    // ── 转向类节流（引擎文本与合成共用一把锁） ──

    @Test
    fun turnThrottledInZoneAndRecoversAfterInterval() {
        InternalRoadMute.onFrame(internalLink())
        now = 30_000
        assertTrue(InternalRoadMute.allowTurn()) // t=30s 消耗额度
        now = 35_000
        assertNull(InternalRoadMute.filterEngineText("100米后左转"))
        now = 41_000
        assertEquals("100米后左转", InternalRoadMute.filterEngineText("100米后左转"))
    }

    @Test
    fun turnUnlimitedOutOfZone() {
        assertTrue(InternalRoadMute.allowTurn())
        assertTrue(InternalRoadMute.allowTurn())
        assertEquals("100米后左转", InternalRoadMute.filterEngineText("100米后左转"))
    }

    @Test
    fun markTurnSuppressesImmediateEngineEcho() {
        InternalRoadMute.onFrame(internalLink())
        now = 30_000
        InternalRoadMute.markTurn() // 出区强制播报后的锁
        now = 33_000
        assertNull(InternalRoadMute.filterEngineText("200米后右转"))
    }

    @Test
    fun rerouteKeywordWinsOverTurnKeyword() {
        InternalRoadMute.onFrame(internalLink())
        // 同时含重算与转向词：归重算（首播放行，第二次静音）
        val t = "已重新规划路线，前方200米右转"
        assertEquals(t, InternalRoadMute.filterEngineText(t))
        assertNull(InternalRoadMute.filterEngineText(t))
    }

    // ── 复位 ──

    @Test
    fun resetClearsZoneAndLocks() {
        InternalRoadMute.onFrame(internalLink())
        InternalRoadMute.reset()
        // 复位后区外透传（重算可重复通过 = 不在区内）
        assertEquals("偏航", InternalRoadMute.filterEngineText("偏航"))
        assertEquals("偏航", InternalRoadMute.filterEngineText("偏航"))
        assertEquals(InternalRoadMute.ZoneEvent.NONE, InternalRoadMute.onFrame(publicNamed()))
    }
}
