package com.amapilot.navigation

import kotlin.math.abs
import kotlin.math.max

/**
 * 导航跟随态自适应 zoom（手机 TBT / 车机 CarMapDisplay 单一来源）：
 * - **基础项（速度，连续线性）**：速度每增加 5km/h，zoom 按固定幅度变化，
 *   从低速细节视野连续过渡到高速端视野。
 * - **高速下探项（档位，2026-12 二次定稿）**：连续渐变在速度噪声/边界波动下蠕动
 *  不平滑（真车反馈），改为 **档位 + 稳定确认（dwell）**——速度须在新档区间稳定
 *  维持数秒才切换（[GearBox]），切换后由调用方平滑过渡。旧连续版 90km/h 以下
 *  逐点一致的语义由「档 0/1 dive=0」继承。真车起点：120km/h 巡航 ≈ 12.7
 *  （前方 ~600m→~1.5km，对齐 Google Maps AA 高速视野）。
 * - **机动项**：距下一机动 < [maneuverStartM] 起线性拉近、≤[MANEUVER_FULL_M] 到
 *  满格 [BOOST]，上限 [MANEUVER_MAX]。窗口起点**按接近时间换算**（2026-12 定稿）：
 *  `max(500m, 30s × 车速)`——固定 500m 在 120km/h 只有 15s 提前量就开始拉近压缩
 *  前视野；换算后 120km/h = 1km 起坡。低速（≤60km/h）与旧距离版行为重合。
 * - 巡航/无机动传 `Float.MAX_VALUE` → 纯速度曲线（基础 + 档位下探）。
 */
object AutoZoom {
    /** 高速端下限（再快不再缩）。 */
    const val MIN = 14.5f

    /** 常规上限（低速目标档）。 */
    const val MAX = 19.1f

    /** 线性缩放的低速起点。低于此速度保持最大基础 zoom。 */
    const val LINEAR_LOW_SPEED_KMH = 10f

    /** 线性缩放的高速端速度。110km/h 后保持高速端视野。 */
    const val LINEAR_HIGH_SPEED_KMH = 110f

    /** 线性缩放的速度校准步长。 */
    const val LINEAR_SPEED_STEP_KMH = 5f

    /** 机动细节档上限（临近机动最多拉到此级，恒高于 [MAX] 半级余量）。 */
    const val MANEUVER_MAX = 19.1f

    /** 机动拉近窗口下限（米）：时间换算结果低于此值时用此值（低速兜底）。 */
    const val MANEUVER_START_M = 500f

    /** 机动拉近提前量（秒）：窗口起点 = max([MANEUVER_START_M], 此秒数 × 车速)。 */
    const val MANEUVER_LEAD_S = 30f

    /** 机动拉近满格距离（米）：距机动低于此值拉满 [BOOST]。 */
    const val MANEUVER_FULL_M = 100f

    /** 机动项最大拉近量（zoom 级）。 */
    const val BOOST = 1.6f

    /** 每 tick 向目标的逼近步长（防跳变）。档位切换动画（跨档最多 1.5 级）
     *  约 5s 完成——车锚点恒定（[AHEAD_FRAC]），档位切换只有 zoom 一个动件。 */
    const val STEP = 0.16f

    /** 目标与当前差超此值直接吸附（远目标不慢慢爬）。 */
    const val SNAP_DIFF = 3f

    /** 死区：差值小于此不动（防微抖）。 */
    const val DEAD_ZONE = 0.05f

    // ── 高速视野档位（2026-12 用户定稿：60~120 连续渐变 → 稳定确认后分档切换） ──

    /** 档位速度上界（km/h，含）：档 0 = <60（城市）；档 1 = 60~80（快速路）；
     *  档 2 = 80~110；档 3 = >110（高速巡航）。 */
    val GEAR_SPEED_BOUNDS = listOf(60f, 80f, 110f)

    /** 各档高速下探量（zoom 级）：档 0/1 不下探（= 旧曲线低速行为），档 3 满格。 */
    val GEAR_DIVE = listOf(0f, 0f, 0f, 0.7f)

    /** 升档确认时长：速度稳定在新档区间该时长才切换（提前量方向，快确认）。 */
    const val GEAR_UP_DWELL_MS = 5_000L

    /** 降档确认时长：更长 = 边界防抖 + 出高速减速时看远无害（视野晚收）。 */
    const val GEAR_DOWN_DWELL_MS = 8_000L

    /** 速度 → 档位（纯查表，无状态）。边界值属于较低档（110 = 档 2 顶）。 */
    fun gearForSpeed(speedKmh: Float): Int {
        var g = 0
        while (g < GEAR_SPEED_BOUNDS.size && speedKmh > GEAR_SPEED_BOUNDS[g]) g++
        return g
    }

    /** 机动拉近窗口起点（米）：max([MANEUVER_START_M], [MANEUVER_LEAD_S] × 车速)。 */
    fun maneuverStartM(speedKmh: Float): Float =
        max(MANEUVER_START_M, speedKmh / 3.6f * MANEUVER_LEAD_S)

    /** 目标 zoom：速度线性项 − 档位下探 + 机动拉近分带，夹 [MIN, MANEUVER_MAX]。
     *  [highwayDive] 由调用方从 [GearBox] 当前档查 [GEAR_DIVE] 传入（显式必传：
     *  防漏传静默回退连续语义）。[maneuverRemainMeters] 为 [Float.MAX_VALUE]
     *  （巡航/无机动）= 纯速度曲线。 */
    fun target(
        speedKmh: Float,
        maneuverRemainMeters: Float,
        highwayDive: Float,
    ): Float {
        val v = speedKmh.coerceAtLeast(0f)
        // 10~110km/h 每跨一个 5km/h 校准步长，线性减少固定 zoom。
        // 低于 10km/h 保持低速基础视野，超过 110km/h 保持高速端视野。
        val linearSpeed = (v - LINEAR_LOW_SPEED_KMH)
            .coerceIn(0f, LINEAR_HIGH_SPEED_KMH - LINEAR_LOW_SPEED_KMH)
        val linearSteps = linearSpeed / LINEAR_SPEED_STEP_KMH
        val zoomDropPerStep = (MAX - MIN) /
            ((LINEAR_HIGH_SPEED_KMH - LINEAR_LOW_SPEED_KMH) / LINEAR_SPEED_STEP_KMH)
        val base = (MAX - linearSteps * zoomDropPerStep).coerceIn(MIN, MAX)
        val startM = maneuverStartM(speedKmh)
        val inWindow = maneuverRemainMeters.isFinite() &&
            maneuverRemainMeters < startM
        val boost = if (inWindow) {
            val ramp = ((startM - maneuverRemainMeters) /
                (startM - MANEUVER_FULL_M)).coerceIn(0f, 1f)
            ramp * BOOST
        } else {
            0f
        }
        return (base - highwayDive + boost).coerceIn(MIN, MANEUVER_MAX)
    }

    /** 平滑逼近：一步 [STEP]，超 [SNAP_DIFF] 吸附，进 [DEAD_ZONE] 不动。
     *  [step] 供非 1Hz 调用方做时间归一（车机 250ms 帧 = [STEP]/4）。 */
    fun approach(current: Float, target: Float, step: Float = STEP): Float {
        val diff = target - current
        return when {
            abs(diff) > SNAP_DIFF -> target
            abs(diff) < DEAD_ZONE -> current
            else -> current + diff.coerceIn(-step, step)
        }
    }

    /**
     * 速度档位状态机：高速下探的**分级确认**（2026-12 真车反馈定稿）。
     * 连续渐变把 GPS/引擎速度噪声（±2~5km/h）与边界波动直通成相机蠕动；
     * 档位 + dwell 后目标值只在「稳定维持数秒」后跳档，配合调用方
     * zoom [approach] 平滑过渡 = 干净的一次切换动画。
     * - 升档 [GEAR_UP_DWELL_MS] / 降档 [GEAR_DOWN_DWELL_MS] 非对称：出高速
     *   视野晚收无害，进高速提前量快确认。
     * - 候选档变化即重置计时（速度在档间震荡 = 不稳定 = 不切）。
     * - 首帧按速度直定（导航中途接入无冷启动窄视野窗口）。
     * - 状态有会话语义：跟随相机持有者各建一个实例（车机 presentation /
     *   仪表屏 / 手机 TBT 各一），勿跨线程共享。
     */
    class GearBox(
        private val upDwellMs: Long = GEAR_UP_DWELL_MS,
        private val downDwellMs: Long = GEAR_DOWN_DWELL_MS,
    ) {
        private var initialized = false
        private var current = 0
        private var candidate = 0
        private var candidateSinceMs = 0L

        /** 推进状态机并返回当前生效档位（0..[GEAR_DIVE].size-1）。 */
        fun update(speedKmh: Float, nowMs: Long): Int {
            val want = gearForSpeed(speedKmh)
            if (!initialized) {
                initialized = true
                current = want
                candidate = want
                candidateSinceMs = nowMs
                return current
            }
            if (want == current) {
                // 稳定回当前档：清候选（此前累积的切换计时作废）
                candidate = current
                candidateSinceMs = nowMs
                return current
            }
            if (want != candidate) {
                // 新候选（含跨档直跳）：重置计时
                candidate = want
                candidateSinceMs = nowMs
                return current
            }
            val dwell = if (want > current) upDwellMs else downDwellMs
            if (nowMs - candidateSinceMs >= dwell) {
                current = want
                candidate = want
                candidateSinceMs = nowMs
            }
            return current
        }

        /** 当前档（只读，不推进状态机；resize 重解相机等场景）。 */
        val gear: Int get() = current
    }

    // ── 跟随相机车锚点前推（**恒定**，2026-12 用户定稿） ──
    // 档位只作用 zoom（相机拉远）：车位置是驾驶空间参照，档位间移动会破坏参照
    // 稳定性——高速提前量全部由 zoom 下探承担（档 3 视野 ×2.8 ≈ 600m→1.7km）。

    /** 车锚点前推（**屏高分数**，恒定不随档位/速度变化）：车恒在取景中心下方
     *  0.20 屏高（屏高 70% 位置，2026-12 基线下移定稿）。分数基准跨分辨率形态
     *  恒定（绝对 px 只在 800×400 标定成立）；亦为取景中心避让（mapCenterY）的
     *  参数基准。调用方乘屏幕像素高。 */
    const val AHEAD_FRAC = 0.20f

    /** 跟随态俯仰基准（度；0=正上俯视）。车机主屏与仪表屏共用。 */
    const val TILT = 70f

    /** 临近机动的上抬目标俯仰角（度）。 */
    const val TILT_NEAR_MANEUVER = 55f

    /** 俯仰上抬速度门（km/h）：高于此保持 [TILT] 贴地。 */
    const val TILT_LIFT_MAX_KMH = 30f

    /** 临近机动的俯仰上抬：低速接近转向点上抬看路口。坡道与机动拉近**同带**
     *  （[maneuverStartM] 起坡、[MANEUVER_FULL_M] 满格）；速度门之上或无机动
     *  （巡航传 [Float.MAX_VALUE]）恒 [base]。速度门 30km/h 内 `30s×v ≤ 500m`，
     *  窗口恒 [MANEUVER_START_M]，与旧距离版行为一致。车机主屏消费（仪表屏
     *  2026-12 定稿正上 2D 跟随，不消费俯仰曲线）。 */
    fun maneuverLiftTilt(
        speedKmh: Float,
        maneuverRemainMeters: Float,
        base: Float = TILT,
    ): Float {
        if (speedKmh >= TILT_LIFT_MAX_KMH ||
            !maneuverRemainMeters.isFinite() ||
            maneuverRemainMeters >= maneuverStartM(speedKmh)
        ) {
            return base
        }
        val startM = maneuverStartM(speedKmh)
        val ramp = ((startM - maneuverRemainMeters) /
            (startM - MANEUVER_FULL_M)).coerceIn(0f, 1f)
        val target = kotlin.math.min(base, TILT_NEAR_MANEUVER)
        return base - (base - target) * ramp
    }
}
