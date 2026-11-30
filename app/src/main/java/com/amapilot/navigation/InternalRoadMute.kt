package com.amapilot.navigation

/**
 * 内部道路播报降噪（小区/园区内部路、县乡村内部路、无名路兜底；无距离门控——
 * 任何时候在内部道路都降噪，用户定稿）：
 *
 * - 区内**重算类**引擎文本（偏航/重新规划/新路线/改道）只放第一次（引擎原文照播），
 *   之后静音到出区——被占道堵死的内部路让引擎反复重算同一条路，重算播报随之循环。
 * - 区内**转向类**播报（引擎详细模式原文 + [GuidanceController] 简洁合成）共用
 *   [TURN_THROTTLE_MS] 节流锁——密集短 step 引导价值低，降频不减引导。
 * - **出区**（[ZoneEvent.EXITED]）由 [NaviSession] 强制播报当前机动
 *   （[GuidanceController.exitGuideText]）＝「出小区后的第一个操作」。
 *
 * 进区 = 任一信号命中（link `ownershipType`≠0 / `roadClass`==5 / 路名空或「无名道路」）；
 * 出区 = 信号全部转正（link 可读且公共 && `roadClass`≠5 && 路名非空）——非对称防
 * 门禁边界抖动（GPS 在门口摆动不会反复进出触发出区播报）。偏航到重算完成之间
 * `curLink` 是旧路线残影 = 盲窗（link 读不到不退出，路名兜底维持判定）。
 *
 * 纯逻辑状态机（时钟可注入），每帧由 [NaviSession.onNaviInfoUpdate] 喂 [onFrame]；
 * 引擎文本经 [filterEngineText] 过滤；会话 start/stop 调 [reset]。
 */
internal object InternalRoadMute {

    /** 区内转向类播报节流间隔（ms）。 */
    const val TURN_THROTTLE_MS = 10_000L

    /** 出区强制播报的最小区内时长（ms；GPS 毛刺闪进闪出不复读）。 */
    const val EXIT_ANNOUNCE_MIN_ZONE_MS = 5_000L

    /** 重算类引擎文本关键词（到达/安全类不含于此，不受影响）。 */
    private val REROUTE_KEYWORDS = listOf("偏航", "重新规划", "新路线", "改道")

    /** 转向类文本关键词（区内节流；重算关键词优先判定）。 */
    private val TURN_KEYWORDS = listOf("左转", "右转", "掉头", "转弯", "直行")

    /** 每帧信号（[NaviSession] 由路线 link 属性 + 当前路名合成）。 */
    data class FrameSignals(
        /** 当前 link 可读（索引越界/路线模型缺失 = false，如偏航盲窗）。 */
        val linkReadable: Boolean,
        /** link 为内部道路（`ownershipType`≠0 或 `roadClass`==5）。 */
        val linkInternal: Boolean,
        /** 当前路名有效（非空且非「无名道路」）。 */
        val roadNamed: Boolean,
    )

    /** 帧事件：出区事件（≥[EXIT_ANNOUNCE_MIN_ZONE_MS]，驱动强制播报）与进区（日志用）。 */
    enum class ZoneEvent { NONE, ENTERED, EXITED }

    /** 时钟（uptime ms）；单测注入。 */
    internal var timeSource: () -> Long = { android.os.SystemClock.elapsedRealtime() }

    private var inZone = false
    private var zoneEnteredAt = 0L
    private var reroutePlayed = false
    private var lastTurnAt = 0L

    /** 导航会话开始/结束时复位（与 [GuidanceController.reset] 并排调用）。 */
    fun reset() {
        inZone = false
        zoneEnteredAt = 0L
        reroutePlayed = false
        lastTurnAt = 0L
    }

    /**
     * 每帧喂信号。进区 = 任一内部信号命中（重置重算首播锁）；出区 = 全部转正且区内
     * 时长 ≥ [EXIT_ANNOUNCE_MIN_ZONE_MS]（不足则静默出区，不触发强制播报）。
     */
    fun onFrame(s: FrameSignals): ZoneEvent {
        val internal = s.linkInternal || !s.roadNamed
        if (!inZone) {
            if (!internal) return ZoneEvent.NONE
            inZone = true
            zoneEnteredAt = timeSource()
            reroutePlayed = false
            return ZoneEvent.ENTERED
        }
        val confidentPublic = s.linkReadable && !s.linkInternal && s.roadNamed
        if (internal || !confidentPublic) return ZoneEvent.NONE
        val announce = timeSource() - zoneEnteredAt >= EXIT_ANNOUNCE_MIN_ZONE_MS
        inZone = false
        return if (announce) ZoneEvent.EXITED else ZoneEvent.NONE
    }

    /**
     * 引擎文本过滤（onGetNavigationText 双回调共用）：区内重算类只放第一次；
     * 区内转向类走 [allowTurn] 节流；其余（到达/安全/电子眼/限速）与区外一切照播。
     * 返回 null = 丢弃。
     */
    fun filterEngineText(text: String?): String? {
        if (text.isNullOrBlank() || !inZone) return text
        return when {
            REROUTE_KEYWORDS.any { text.contains(it) } ->
                if (reroutePlayed) null else { reroutePlayed = true; text }
            TURN_KEYWORDS.any { text.contains(it) } && !allowTurn() -> null
            else -> text
        }
    }

    /**
     * 转向类播报节流锁（引擎原文与 [GuidanceController] 合成共用一把）。区外恒
     * true（不节流）；区内命中即消耗本句额度（出区强制播报后 [markTurn] 同锁压制
     * 紧邻复读）。
     */
    fun allowTurn(): Boolean {
        if (!inZone) return true
        val now = timeSource()
        if (now - lastTurnAt < TURN_THROTTLE_MS) return false
        lastTurnAt = now
        return true
    }

    /** 手动消耗转向额度（出区强制播报后调用）。 */
    fun markTurn() {
        lastTurnAt = timeSource()
    }
}
