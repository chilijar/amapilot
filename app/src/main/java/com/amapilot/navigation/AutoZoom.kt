package com.amapilot.navigation

import kotlin.math.abs
import kotlin.math.log
import kotlin.math.max

/**
 * 导航跟随态自适应 zoom（手机 TBT / 车机 CarMapDisplay 单一来源）：
 * - **基础项（速度，连续）**：`MAX − 1.2·log₂(max(v,8)/10)`，夹在 [MIN, MAX]；
 *   低速放大看细节、高速缩小看前路。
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
    /** 高速下限（再快不再缩）。 */
    const val MIN = 12f

    /** 常规上限（低速/静止的目标档）。 */
    const val MAX = 18.5f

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

    /** 每 tick 向目标的逼近步长（防跳变）。2026-12 提速 0.2→0.3：档位切换动画
     *  （跨档最多 1.5 级）约 5s 完成，与锚点步长 [AHEAD_STEP_FRAC] 同量级时标。 */
    const val STEP = 0.3f

    /** 目标与当前差超此值直接吸附（远目标不慢慢爬）。 */
    const val SNAP_DIFF = 3f

    /** 死区：差值小于此不动（防微抖）。 */
    const val DEAD_ZONE = 0.05f

    // ── 高速视野档位（2026-12 用户定稿：60~120 连续渐变 → 稳定确认后分档切换） ──

    /** 档位速度上界（km/h，含）：档 0 = <60（城市）；档 1 = 60~80（快速路）；
     *  档 2 = 80~100；档 3 = ≥100（高速巡航）。 */
    val GEAR_SPEED_BOUNDS = listOf(60f, 80f, 100f)

    /** 各档高速下探量（zoom 级）：档 0/1 不下探（= 旧曲线低速行为），档 3 满格。 */
    val GEAR_DIVE = listOf(0f, 0f, 0.7f, 1.5f)

    /** 升档确认时长：速度稳定在新档区间该时长才切换（提前量方向，快确认）。 */
    const val GEAR_UP_DWELL_MS = 5_000L

    /** 降档确认时长：更长 = 边界防抖 + 出高速减速时看远无害（视野晚收）。 */
    const val GEAR_DOWN_DWELL_MS = 8_000L

    /** 速度 → 档位（纯查表，无状态）。边界值属于较低档（60 = 档 0 顶）。 */
    fun gearForSpeed(speedKmh: Float): Int {
        var g = 0
        while (g < GEAR_SPEED_BOUNDS.size && speedKmh > GEAR_SPEED_BOUNDS[g]) g++
        return g
    }

    /** 机动拉近窗口起点（米）：max([MANEUVER_START_M], [MANEUVER_LEAD_S] × 车速)。 */
    fun maneuverStartM(speedKmh: Float): Float =
        max(MANEUVER_START_M, speedKmh / 3.6f * MANEUVER_LEAD_S)

    /** 目标 zoom：速度基础项 − 档位下探 + 机动拉近分带，夹 [MIN, MANEUVER_MAX]。
     *  [highwayDive] 由调用方从 [GearBox] 当前档查 [GEAR_DIVE] 传入（显式必传：
     *  防漏传静默回退连续语义）。[maneuverRemainMeters] 为 [Float.MAX_VALUE]
     *  （巡航/无机动）= 纯速度曲线。 */
    fun target(
        speedKmh: Float,
        maneuverRemainMeters: Float,
        highwayDive: Float,
    ): Float {
        val v = speedKmh.coerceAtLeast(8f)
        // 基础项先夹 [MIN, MAX]：v<10 的对数外插会超出 MAX，机动项叠加后才能到 MANEUVER_MAX
        val base = (MAX - 1.2f * log(v / 10f, 2f)).coerceIn(MIN, MAX)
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
     * 速度档位状态机：高速下探/车锚点的**分级确认**（2026-12 真车反馈定稿）。
     * 连续渐变把 GPS/引擎速度噪声（±2~5km/h）与边界波动直通成相机蠕动；
     * 档位 + dwell 后目标值只在「稳定维持数秒」后跳档，配合调用方平滑过渡
     * （zoom [approach] / 锚点 [AHEAD_STEP_FRAC]）= 干净的一次切换动画。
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

    // ── 跟随相机车锚点前推（档位查表 + 调用方平滑；车机 CarMapDisplay 消费） ──
    // zoom 下探之外的第二个提前量杠杆：车下移、前方像素变多，而底图字号不缩。

    /** 档位车锚点前推（**屏高分数**，2026-12 分辨率适配定稿：绝对 px 只在
     *  800×400 标定成立——1920×720 上 80px 仅 11% 屏高 = 车漂回居中）。按
     *  400 参考屏标定：[0.20, 0.2375, 0.275, 0.3125] = 80/95/110/125px，车从
     *  屏高 ~70%（低速档）到 ~78%（高速档），任何分辨率形态恒定。低速档
     *  0.20 亦为取景中心避让（mapCenterY）的保守参数基准。 */
    val GEAR_AHEAD_FRAC = listOf(0.20f, 0.2375f, 0.275f, 0.3125f)

    /** 档位车锚点前推（屏高分数）：[GEAR_AHEAD_FRAC] 查表；调用方乘屏幕像素高。 */
    fun gearAheadFrac(gear: Int): Float = GEAR_AHEAD_FRAC[gear]

    /** 锚点平滑步长（屏高分数/帧 @250ms 车机帧）：档间 0.0375 ≈ 1.5s、跨三档
     *  0.1125 ≈ 4.5s，与 zoom [STEP]（1.5 级 ≈ 5s）同量级时标 = 两杠杆同步滑动
     *  为一个连贯动画。分数基准跨分辨率步速恒定。 */
    const val AHEAD_STEP_FRAC = 0.00625f

    /** 锚点平滑逼近（**纯步进**，勿用 [approach]：其 [SNAP_DIFF] 在锚点小数量级
     *  语义下会把 0.0375 档位差瞬跳绕过平滑——即真车「不平滑」的形态）。 */
    fun approachAheadFrac(
        current: Float,
        target: Float,
        step: Float = AHEAD_STEP_FRAC,
    ): Float = current + (target - current).coerceIn(-step, step)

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
