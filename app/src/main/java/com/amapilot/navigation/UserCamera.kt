package com.amapilot.navigation

/**
 * 用户相机（拖动/缩放）闲置自动恢复跟随的窗口（ms），手机 TBT / 手机巡航 / 车机
 * 同值（单一来源）。
 *
 * 2026-12 真车反馈：导航中拖动/缩放后视角被自动拽回，希望更持久——用户自己看完
 * 点回中钮，或连续闲置满本时长后自动回到跟随。每次手势续期；显式全览/步骤预览
 * 是用户主动进入的形态，不参与超时。
 */
const val USER_CAM_IDLE_MS = 30_000L

/** Allow SDK camera mode transitions to settle before automatic zoom updates. */
internal const val SDK_CAMERA_SETTLE_MS = 2_000L

/** Require a stable automatic zoom target before applying it on either display. */
internal const val SDK_ZOOM_TARGET_DWELL_MS = 1_500L

/** 车位在顶部卡片和底栏之间的 70% 处；测量未到或极端矮窗口时使用全屏比例。 */
internal fun phoneFollowAnchorY(height: Int, cardBottom: Int, barTop: Int): Int {
    if (height <= 0) return 0
    val top = cardBottom.coerceIn(0, height)
    val bottom = if (barTop > 0) barTop.coerceAtMost(height) else height
    return if (bottom - top >= height / 5) top + ((bottom - top) * 0.70f).toInt()
    else (height * 0.70f).toInt()
}

/** Width of the SDK's large on-map maneuver arrow, shared across navigation displays. */
internal const val SDK_TURN_ARROW_WIDTH = 6
