package com.amapilot.auto

import com.amap.api.maps.model.LatLng
import com.amapilot.navigation.RouteEdge
import com.amapilot.navigation.RouteRoad

/** 一段连续线，参与该段的路线集合固定。 */
internal data class RouteSelectRun(val points: List<LatLng>, val routeIds: Set<Int>)

/** 一次选路绘制使用的路径、行顺序和共用段快照。 */
internal data class RouteSelectGraphics(
    val paths: Map<Int, List<LatLng>>,
    val routeIds: List<Int>,
    val runs: List<RouteSelectRun>,
)

private data class RoadEdge(val edge: RouteEdge, val road: RouteRoad)

/**
 * 将确认共用的有向坐标段只输出一次；没有道路信息或道路属性不同的段分别保留。
 * 断点与转角沿用 SDK 顶点，路线面板仍使用完整路径绘制所选路线。
 */
internal fun routeSelectRuns(
    paths: Map<Int, List<LatLng>>,
    roads: Map<Int, Map<RouteEdge, RouteRoad>>,
): List<RouteSelectRun> {
    val membership = mutableMapOf<RoadEdge, MutableSet<Int>>()
    val edgesByRoute = paths.mapValues { (id, points) ->
        val routeRoads = roads[id].orEmpty()
        points.zipWithNext { from, to -> RouteEdge(from, to) }
            .filter { it.from != it.to }
            .map { edge ->
                val key = routeRoads[edge]?.let { RoadEdge(edge, it) }
                if (key != null) membership.getOrPut(key, ::mutableSetOf).add(id)
                edge to key
            }
    }
    val drawn = mutableSetOf<RoadEdge>()
    return buildList {
        for ((id, edges) in edgesByRoute) {
            val own = setOf(id)
            var runIds = own
            var run = mutableListOf<LatLng>()
            for ((edge, key) in edges) {
                val ids = membership[key] ?: own
                val shared = ids.size > 1
                if (ids != runIds || run.lastOrNull() != edge.from || (shared && key in drawn)) {
                    if (run.isNotEmpty()) add(RouteSelectRun(run, runIds))
                    run = mutableListOf()
                }
                if (shared && !drawn.add(checkNotNull(key))) continue
                if (run.isEmpty()) run.add(edge.from)
                run.add(edge.to)
                runIds = ids
            }
            if (run.isNotEmpty()) add(RouteSelectRun(run, runIds))
        }
    }
}

/** 矩形取景区（车机表面像素），相机和路线编号共用。 */
internal data class RouteSelectViewport(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width get() = right - left
    val height get() = bottom - top
    val centerX get() = (left + right) / 2
    val centerY get() = (top + bottom) / 2
}

/**
 * 宿主为短列表也可能上报一条贯穿表面的左侧内缩。竖屏列表下方有足够空间时，
 * 用下方全宽区域取景。宿主没有列表高度 API，按两行文字的行高和标题留保守余量；
 * 底部空间不足（例如分屏媒体卡在场）时仍用宿主保证可见的右侧区域。
 */
internal fun routeSelectViewport(
    metrics: CarScreenMetrics,
    routeCount: Int,
    density: Float,
    hostArea: RouteSelectViewport? = null,
): RouteSelectViewport {
    val side = hostArea?.let { area ->
        RouteSelectViewport(
            area.left.coerceIn(0, metrics.width), area.top.coerceIn(0, metrics.height),
            area.right.coerceIn(0, metrics.width), area.bottom.coerceIn(0, metrics.height),
        ).takeIf { it.width > 0 && it.height > 0 }
    } ?: RouteSelectViewport(metrics.left, metrics.top, metrics.right, metrics.bottom)
    if (metrics.height <= metrics.width || !metrics.hostCardColumn || routeCount <= 0) return side
    // 右侧媒体窗口展开后，仅使用宿主保证可见的矩形，不再推测列表下方能横向展开。
    if (metrics.width - side.right > 32 * density) return side
    val panelBottom = side.top + ((108 + 112 * routeCount) * density).toInt()
    val below = RouteSelectViewport(metrics.leftSoft, panelBottom, side.right, side.bottom)
    return if (below.height >= below.width * 0.6f && below.width > side.width) below else side
}
