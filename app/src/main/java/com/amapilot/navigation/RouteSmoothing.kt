package com.amapilot.navigation

import com.amap.api.maps.model.LatLng
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max

/**
 * 路线转角圆滑（2026-12 真车反馈：转向处折线生硬，希望平滑/曲线）。
 *
 * 引擎路线坐标在路口通常只有 1 个顶点，描边 join 的圆化（`LineJoinRound`）只圆
 * "笔画外角"，几何仍是两段直线的硬折角。本器做**几何级**圆角：顶点两侧各回退
 * 统一的 [CUT_METERS]，用顶点作控制点的二次贝塞尔替换（G1 连续：曲线两端切向
 * 恰为入/出路段方向）。
 *
 * **定稿 = 全部转角统一一个小弧，到路口即一折（用户 2026-12 定稿）**。曾试过
 * 「切角按转角自适应」（缓弯 40m 长弧 / 直角 15m / 掉头 8m），真车截图确认后用户
 * 否决（大路口的长弧「不太对」）→ 回到统一小切角。**勿再按转角加大切角**；嫌大
 * 嫌小只调 [CUT_METERS] 这一个常量。切角始终受相邻段半长约束（相邻转角中点会合）。
 *
 * **只在绘制消费层换算**（车机主线/路况彩线/灰线、手机 TBT、仪表屏、浏览预览）：
 * - [NaviSession.routePoints] 保持引擎原值——车道条 `step−link` 差值、外推几何
 *   （[com.amapilot.auto.RouteFollowGeom]）、选路屏命中测试等引擎自洽逻辑不受影响；
 * - 路况分段的 link 定位仍用原始坐标索引（[Result.segOrig] 把平滑线段映射回
 *   原线段），色带边界仅在转角处 ≤ 一两个采样点（~5m）内漂移，路段级语义无感。
 *
 * 灰线投影/弧长表（`cumFromEnd` 等）直接建在平滑点集上——蓝/彩/灰三层同几何，
 * "转角处灰线精确覆盖蓝线"的层叠不变量保持。选路屏备选线刻意不圆滑（命中测试
 * 几何与绘制须一致）。
 */
object RouteSmoothing {

    /** 小于此转角（度）的顶点视为直行段微小弯折，不处理。 */
    const val CORNER_MIN_ANGLE_DEG = 12.0

    /** 转角双侧切角长度（米，全部转角统一）：小圆弧观感；受相邻段半长约束。
     *  横向偏离原顶点 = 0.5·切角·sin(θ/2)（直角 ≈ 1.4m）——线紧贴引擎给的车道级
     *  路线，不在路口里甩到道路标识/车道线上（用户 2026-12：8m 仍偏大，再收小）。 */
    const val CUT_METERS = 4.0

    /** 曲线采样步长（米）：相邻平滑点间距上限。 */
    const val SAMPLE_METERS = 2.5

    /**
     * 平滑结果。
     *
     * @property points 圆角化坐标（首尾点恒与原线一致）
     * @property segOrig `segOrig[j]` = 平滑线段 j（`points[j]→points[j+1]`）所在的
     *   **原始**线段下标——路况配色按原始索引定位 link，长度 = `points.size - 1`
     */
    class Result(val points: List<LatLng>, val segOrig: IntArray)

    /** [smooth] 的便捷入口（不需要原始段映射的消费点）。 */
    fun smoothPoints(src: List<LatLng>): List<LatLng> = smooth(src).points

    /**
     * 圆角化路线。点数增加仅在转角处（每角 ~2·切角/[SAMPLE_METERS] 个采样），
     * 千点级路线的代价可忽略（`redrawRoute` 已在路线流重发时重算）。
     */
    fun smooth(src: List<LatLng>): Result {
        val n = src.size
        if (n < 3) {
            return Result(src, IntArray(max(0, n - 1)) { it })
        }
        val out = ArrayList<LatLng>(n + n / 2)
        val segOfPoint = ArrayList<Int>(n + n / 2)
        out.add(src.first())
        segOfPoint.add(0)
        for (i in 1 until n - 1) {
            val p = src[i]
            val a = src[i - 1]
            val b = src[i + 1]
            val cosLat = cos(Math.toRadians(p.latitude))
            // 入/出段向量（米，局部平面近似）
            val inDx = (p.longitude - a.longitude) * 111_320.0 * cosLat
            val inDy = (p.latitude - a.latitude) * 111_320.0
            val outDx = (b.longitude - p.longitude) * 111_320.0 * cosLat
            val outDy = (b.latitude - p.latitude) * 111_320.0
            val inLen = hypot(inDx, inDy)
            val outLen = hypot(outDx, outDy)
            val turn = if (inLen > 0.5 && outLen > 0.5) {
                val dot = (inDx * outDx + inDy * outDy) / (inLen * outLen)
                Math.toDegrees(kotlin.math.acos(dot.coerceIn(-1.0, 1.0)))
            } else {
                0.0
            }
            // 切角 = 统一值，再受两侧段半长约束（相邻转角共享短段时恰在中点会合、
            // 不重叠）；过短（<0.5m）无圆滑意义，顶点保留
            val cut = minOf(CUT_METERS, inLen / 2, outLen / 2)
            if (turn < CORNER_MIN_ANGLE_DEG || cut < 0.5) {
                out.add(p)
                segOfPoint.add(i)
                continue
            }
            // 顶点两侧回退 cut 米的切角点（贝塞尔端点）
            val pinLat = p.latitude - (inDy / inLen) * cut / 111_320.0
            val pinLng = p.longitude - (inDx / inLen) * cut / (111_320.0 * cosLat)
            val poutLat = p.latitude + (outDy / outLen) * cut / 111_320.0
            val poutLng = p.longitude + (outDx / outLen) * cut / (111_320.0 * cosLat)
            out.add(LatLng(pinLat, pinLng))
            segOfPoint.add(i - 1)
            // 抛物线弧长 ≈ 2·cut（采样密度用近似足够）
            val steps = max(1, ceil(2.0 * cut / SAMPLE_METERS).toInt())
            for (k in 1 until steps) {
                val t = k.toDouble() / steps
                val b0 = (1 - t) * (1 - t)
                val b1 = 2.0 * t * (1 - t)
                val b2 = t * t
                out.add(
                    LatLng(
                        b0 * pinLat + b1 * p.latitude + b2 * poutLat,
                        b0 * pinLng + b1 * p.longitude + b2 * poutLng
                    )
                )
                // 曲线前半属入段、后半属出段（路况色带边界落在转角内）
                segOfPoint.add(if (t < 0.5) i - 1 else i)
            }
            out.add(LatLng(poutLat, poutLng))
            segOfPoint.add(i)
        }
        out.add(src.last())
        segOfPoint.add(n - 2)
        return Result(out, IntArray(out.size - 1) { segOfPoint[it] })
    }

    /** 两经纬度点平面近似距离（米）。 */
    internal fun metersBetween(a: LatLng, b: LatLng): Double {
        val dLat = (a.latitude - b.latitude) * 111_320.0
        val dLng = (a.longitude - b.longitude) * 111_320.0 *
            cos(Math.toRadians((a.latitude + b.latitude) / 2))
        return hypot(dLat, dLng)
    }

    /** 采样点距折线的最大垂距（米）：曲线贴合度的测试判据。 */
    internal fun maxDeviationFrom(src: List<LatLng>, smoothed: List<LatLng>): Double {
        var worst = 0.0
        for (q in smoothed) {
            var best = Double.MAX_VALUE
            for (i in 0 until src.size - 1) {
                best = minOf(best, distanceToSegment(q, src[i], src[i + 1]))
            }
            worst = max(worst, best)
        }
        return worst
    }

    private fun distanceToSegment(q: LatLng, a: LatLng, b: LatLng): Double {
        val cosLat = cos(Math.toRadians(q.latitude))
        val ax = a.longitude * 111_320.0 * cosLat
        val ay = a.latitude * 111_320.0
        val bx = b.longitude * 111_320.0 * cosLat
        val by = b.latitude * 111_320.0
        val qx = q.longitude * 111_320.0 * cosLat
        val qy = q.latitude * 111_320.0
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 <= 1e-9) 0.0 else {
            (((qx - ax) * dx + (qy - ay) * dy) / len2).coerceIn(0.0, 1.0)
        }
        return hypot(qx - (ax + t * dx), qy - (ay + t * dy))
    }

    /** 坐标逐位相等（测试用）。 */
    internal fun isKept(p: LatLng, q: LatLng): Boolean =
        abs(p.latitude - q.latitude) < 1e-12 && abs(p.longitude - q.longitude) < 1e-12
}
