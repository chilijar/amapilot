package com.amapilot.navigation

/** 巡航位置源滞回：引擎断流才回退 GPS，恢复后须稳定一段时间才接回。 */
internal class CruiseFixSource {
    private var usingEngine = false
    private var systemPublished = false
    private var lastEngineMs: Long? = null
    private var engineRunStartMs = 0L

    fun acceptEngine(nowMs: Long, agreesWithGps: Boolean = true): Boolean {
        if (!agreesWithGps) {
            // 回放旧位或吸到远处道路时立刻让 GPS 接管，重新累计引擎恢复窗口。
            usingEngine = false
            lastEngineMs = null
            return false
        }
        val last = lastEngineMs
        if (last == null || nowMs - last >= ENGINE_STALE_MS) usingEngine = false
        if (last == null || nowMs - last > ENGINE_RECOVERY_GAP_MS) engineRunStartMs = nowMs
        lastEngineMs = nowMs
        if (!systemPublished || nowMs - engineRunStartMs >= ENGINE_RECOVERY_MS) {
            usingEngine = true
        }
        return usingEngine
    }

    fun acceptSystem(nowMs: Long, replacesEngine: Boolean = false): Boolean {
        if (replacesEngine) {
            usingEngine = false
            lastEngineMs = null
        }
        if (usingEngine && lastEngineMs?.let { nowMs - it < ENGINE_STALE_MS } == true) {
            return false
        }
        usingEngine = false
        systemPublished = true
        return true
    }

    private companion object {
        const val ENGINE_STALE_MS = 3_000L
        const val ENGINE_RECOVERY_GAP_MS = 2_000L
        const val ENGINE_RECOVERY_MS = 4_000L
    }
}
