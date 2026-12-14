package com.amapilot.navigation

import com.amap.api.maps.model.LatLng
import com.amap.api.navi.model.AMapNaviPath

/** SDK 道路属性；没有公开的 link ID，不能仅凭投影重合认定为同一条路。 */
internal data class RouteRoad(
    val name: String,
    val roadClass: Int,
    val roadType: Int,
    val linkType: Int,
    val ownershipType: Int,
)

/** 有方向的相邻坐标；按引擎原值比较，不把附近的主辅路或上下层道路吸附到一起。 */
internal data class RouteEdge(val from: LatLng, val to: LatLng)

/** 从算路结果提取可确认的道路属性；同一坐标段若对应不同道路则保留为未知。 */
internal fun AMapNaviPath.routeRoads(): Map<RouteEdge, RouteRoad> {
    val roads = mutableMapOf<RouteEdge, RouteRoad>()
    val ambiguous = mutableSetOf<RouteEdge>()
    for (step in steps.orEmpty()) {
        for (link in step.links.orEmpty()) {
            val road = RouteRoad(
                link.roadName.orEmpty(), link.roadClass, link.roadType, link.linkType, link.ownershipType
            )
            val points = link.coords.orEmpty().map { LatLng(it.latitude, it.longitude) }
            for (i in 1 until points.size) {
                val edge = RouteEdge(points[i - 1], points[i])
                if (edge.from == edge.to) continue
                val previous = roads.put(edge, road)
                if (previous != null && previous != road) ambiguous += edge
            }
        }
    }
    roads.keys.removeAll(ambiguous)
    return roads
}
