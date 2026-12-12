package com.amapilot.auto

import com.amap.api.maps.model.LatLng

/**
 * 全览取景点集 = **剩余路线**（车位 → 终点；2026-12 真车反馈：行驶一段后展开全览
 * 应看「当前位置→目的地」而非「起点→目的地」，缩放才跟剩余路程匹配）。
 *
 * [remain] = 车位到终点的弧长（已走灰线棘轮同源），[cumFromEnd]`[i]` = 顶点 i 到
 * 终点的弧长；从车位所在段的**前一顶点**起（车位入框）截到终点。无有效投影（刚
 * 起步/偏线/数组不一致）或尚无进展时回退全程 [full]。
 *
 * 独立文件（不并入 CarMapDisplay.kt）：后者文件级初始化触碰 Android 类，纯 JVM
 * 单测无法加载其文件门面。
 */
internal fun overviewRemaining(
    full: List<LatLng>,
    cumFromEnd: DoubleArray,
    remain: Double,
): List<LatLng> {
    if (full.size < 2 || cumFromEnd.size != full.size) return full
    if (remain <= 0.0 || remain >= cumFromEnd[0]) return full
    var idx = 0
    while (idx < full.size - 1 && cumFromEnd[idx] > remain) idx++
    val from = (idx - 1).coerceAtLeast(0)
    if (from <= 0) return full
    return full.subList(from, full.size)
}
