package com.amapilot.navigation

import com.amap.api.maps.model.LatLng
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 路线转角圆滑：全部转角统一小弧（用户 2026-12 定稿：到路口即一折，不做长弧）、
 *  直行不动、短段约束切角、segOrig 原始段映射（路况配色边界）、退化输入安全。 */
class RouteSmoothingTest {

    /** 上海附近 1 度纬度/经度的米数（构造几何用）。 */
    private val latM = 1.0 / 111_320.0
    private val lngM = 1.0 / (111_320.0 * 0.857)

    private fun pt(lat: Double, lng: Double) = LatLng(lat, lng)

    /** 直线：原样保留（点数不变、顶点全保留）。 */
    @Test
    fun straightLineUnchanged() {
        val src = listOf(pt(31.0, 121.0), pt(31.001, 121.0), pt(31.002, 121.0))
        val r = RouteSmoothing.smooth(src)
        assertEquals(src.size, r.points.size)
        src.indices.forEach { assertTrue(RouteSmoothing.isKept(src[it], r.points[it])) }
        assertEquals(listOf(0, 1), r.segOrig.toList())
    }

    /** 90° 转角：顶点被小弧替换、首尾保留、曲线在统一切角量级内贴合原折线。 */
    @Test
    fun rightAngleCornerRoundedWithSmallUniformArc() {
        // 北行 100m → 右转东行 100m，顶点 (31.0, 121.0)
        val a = pt(31.0 - 100 * latM, 121.0)
        val corner = pt(31.0, 121.0)
        val b = pt(31.0, 121.0 + 100 * lngM)
        val r = RouteSmoothing.smooth(listOf(a, corner, b))
        // 首尾保留
        assertTrue(RouteSmoothing.isKept(a, r.points.first()))
        assertTrue(RouteSmoothing.isKept(b, r.points.last()))
        // 顶点本身不再出现（被切角曲线替换）
        r.points.forEach { assertFalse(RouteSmoothing.isKept(corner, it)) }
        // 点数增加（插入了曲线采样）
        assertTrue(r.points.size > 3)
        // 曲线整体距原折线 ≤ 横向偏离 0.5·4·sin45° ≈ 1.4m（采样点实测 ≈ 0.7m，峰值落在
        // 两采样点之间）：折角处的小圆滑，线紧贴原路线
        val dev = RouteSmoothing.maxDeviationFrom(listOf(a, corner, b), r.points)
        assertTrue("直角偏差应在小弧量级内，实为 $dev", dev in 0.3..2.0)
        // 曲线点全部落在顶点 ±统一切角 内
        r.points.drop(1).dropLast(1).forEach {
            assertTrue(RouteSmoothing.metersBetween(it, corner) <= RouteSmoothing.CUT_METERS + 0.05)
        }
        // segOrig：首段（→P_in）属原始入段，尾段（P_out→b）属原始出段
        assertEquals(0, r.segOrig.first())
        assertEquals(1, r.segOrig.last())
        assertTrue(r.segOrig.all { it in 0..1 })
        assertTrue(r.segOrig.contains(1))
        assertEquals(r.points.size - 1, r.segOrig.size)
    }

    /** 统一小弧：45° 缓弯（大路口形态）与 90° 直角用同一档切角——大路口不拉长弧。 */
    @Test
    fun arcIsUniformAcrossTurnAngles() {
        // 45°：西向东 150m → 偏转 45°（东北向）60m
        val kink = RouteSmoothing.smooth(
            listOf(
                pt(31.0, 121.0 - 150 * lngM), pt(31.0, 121.0),
                pt(31.0 + 60 * 0.7071 * latM, 121.0 + 60 * 0.7071 * lngM)
            )
        )
        // 90°：西向东 150m → 北行 60m
        val right = RouteSmoothing.smooth(
            listOf(
                pt(31.0, 121.0 - 150 * lngM), pt(31.0, 121.0),
                pt(31.0 + 60 * latM, 121.0)
            )
        )
        val vertex = pt(31.0, 121.0)
        assertFalse(kink.points.any { RouteSmoothing.isKept(vertex, it) })
        assertFalse(right.points.any { RouteSmoothing.isKept(vertex, it) })
        // 两种转角的切角相同 → 插入的曲线采样数相同
        assertEquals(
            "45° 与 90° 应使用同一档切角（插入点数一致）",
            kink.points.size - 3, right.points.size - 3
        )
        for (p in kink.points.drop(1).dropLast(1)) {
            assertTrue(RouteSmoothing.metersBetween(p, vertex) <= RouteSmoothing.CUT_METERS + 0.05)
        }
        // 45° 的横向偏离更小（0.5·4·sin22.5° ≈ 0.8m），不会切离路口、不压道路标线
        assertTrue(
            RouteSmoothing.maxDeviationFrom(
                listOf(pt(31.0, 121.0 - 150 * lngM), vertex,
                    pt(31.0 + 60 * 0.7071 * latM, 121.0 + 60 * 0.7071 * lngM)),
                kink.points
            ) < 1.2
        )
    }

    /** 小角度弯折（< 阈值）视为直行段，不处理。 */
    @Test
    fun gentleBendUnchanged() {
        val src = listOf(pt(31.0, 121.0), pt(31.001, 121.01), pt(31.002, 121.018))
        val r = RouteSmoothing.smooth(src)
        assertEquals(src.size, r.points.size)
        src.indices.forEach { assertTrue(RouteSmoothing.isKept(src[it], r.points[it])) }
    }

    /** 相邻转角共享短段：切角受两侧半长约束（中点会合不重叠）。 */
    @Test
    fun shortSegmentsCapCuts() {
        // 北 10m → 东 3m → 南 10m：两角都被 3m 短段约束（切角 ≤1.5m）
        val src = listOf(
            pt(31.0 - 10 * latM, 121.0),
            pt(31.0, 121.0),
            pt(31.0, 121.0 + 3 * lngM),
            pt(31.0 - 10 * latM, 121.0 + 3 * lngM),
        )
        val r = RouteSmoothing.smooth(src)
        // 两顶点均被替换
        assertFalse(r.points.any { RouteSmoothing.isKept(src[1], it) })
        assertFalse(r.points.any { RouteSmoothing.isKept(src[2], it) })
        // 短段约束下曲线最大内缩 ≤ 1.5m 量级
        val dev = RouteSmoothing.maxDeviationFrom(src, r.points)
        assertTrue("短段约束偏差 $dev", dev <= 1.2)
        // 首尾保留
        assertTrue(RouteSmoothing.isKept(src.first(), r.points.first()))
        assertTrue(RouteSmoothing.isKept(src.last(), r.points.last()))
        assertEquals(r.points.size - 1, r.segOrig.size)
    }

    /** 退化输入：空表 / 两点 / 重复顶点不崩、无 NaN、映射长度自洽。 */
    @Test
    fun degenerateInputsSafe() {
        assertEquals(0, RouteSmoothing.smooth(emptyList()).points.size)
        val two = listOf(pt(31.0, 121.0), pt(31.001, 121.001))
        assertEquals(2, RouteSmoothing.smooth(two).points.size)
        // 重复顶点（零长入段）
        val dup = listOf(pt(31.0, 121.0), pt(31.0, 121.0), pt(31.001, 121.001))
        val r3 = RouteSmoothing.smooth(dup)
        assertTrue(r3.points.all { it.latitude.isFinite() && it.longitude.isFinite() })
        assertEquals(r3.points.size - 1, r3.segOrig.size)
        // 三个连续重复点
        val tri = List(3) { pt(31.0, 121.0) } + listOf(pt(31.002, 121.0))
        val r4 = RouteSmoothing.smooth(tri)
        assertTrue(r4.points.all { it.latitude.isFinite() && it.longitude.isFinite() })
        assertEquals(r4.points.size - 1, r4.segOrig.size)
        assertTrue(r4.segOrig.all { it in 0..2 })
    }

    /** 多转角长线：各角独立圆滑、直段点原样保留。 */
    @Test
    fun multipleCornersIndependent() {
        val src = listOf(
            pt(31.0, 121.0),
            pt(31.0 + 50 * latM, 121.0),                    // 北 50m
            pt(31.0 + 50 * latM, 121.0 + 50 * lngM),        // 东 50m（右转）
            pt(31.0 + 100 * latM, 121.0 + 50 * lngM),      // 北 50m（左转）
            pt(31.0 + 100 * latM, 121.0 + 150 * lngM),     // 东 100m（右转）
        )
        val r = RouteSmoothing.smooth(src)
        // 首尾保留
        assertTrue(RouteSmoothing.isKept(src.first(), r.points.first()))
        assertTrue(RouteSmoothing.isKept(src.last(), r.points.last()))
        // 三个转角顶点都被替换
        assertFalse(r.points.any { RouteSmoothing.isKept(src[1], it) })
        assertFalse(r.points.any { RouteSmoothing.isKept(src[2], it) })
        assertFalse(r.points.any { RouteSmoothing.isKept(src[3], it) })
        // 最大偏差仍在小弧量级（直角 ≈ 1.4m）
        assertTrue(RouteSmoothing.maxDeviationFrom(src, r.points) <= 2.0)
        assertEquals(r.points.size - 1, r.segOrig.size)
    }
}
