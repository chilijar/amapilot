package com.amapilot.navigation

import com.amap.api.maps.model.LatLng
import com.amap.api.navi.AMapNavi
import com.amap.api.navi.AMapNaviIndependentRouteListener
import com.amap.api.navi.model.AMapCalcRouteResult
import com.amap.api.navi.model.AMapNaviPathGroup
import com.amap.api.navi.model.NaviPoi
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

/** Ask the SDK for routes without applying the result to the ongoing guidance. */
internal suspend fun AMapNavi.previewDriveRoutes(
    from: LatLng, to: LatLng, waypoints: List<NaviWaypoint>, strategy: Int,
): AMapNaviPathGroup? = suspendCancellableCoroutine { continuation ->
    val observer = object : AMapNaviIndependentRouteListener {
        override fun onIndependentCalculateSuccess(group: AMapNaviPathGroup) {
            continuation.resume(group)
        }

        override fun onIndependentCalculateFail(result: AMapCalcRouteResult?) {
            android.util.Log.w("NaviSession", "independent route calculation failed: ${result?.errorCode}")
            continuation.resume(null)
        }

        override fun onIndependentCalculateInvoke(requestId: Int) = Unit
    }
    val accepted = independentCalculateRoute(
        NaviPoi("", from, ""), NaviPoi("", to, ""),
        waypoints.map { NaviPoi(it.name, LatLng(it.lat, it.lng), "") }, strategy, 1, observer,
    )
    if (!accepted) continuation.resume(null)
}

/** Route and geometry snapshot tied to the SDK listener of the active drive. */
internal data class ActiveDrivePreview(
    val pathId: Long,
    val listener: com.amap.api.navi.SimpleNaviListener,
    val from: LatLng,
    val destination: LatLng,
    val waypoints: List<NaviWaypoint>,
    val strategy: Int,
    val current: PlannedRoute,
    val roads: Map<RouteEdge, RouteRoad>,
    val firstEdge: RouteEdge,
    val turns: List<Int>,
)

internal data class RemainingRoute(val points: List<LatLng>, val firstEdge: RouteEdge)

/** Project only onto the current step: a nearby return leg must not cut off future turns. */
internal fun remainingRouteAt(points: List<LatLng>, from: LatLng, start: Int, end: Int): RemainingRoute {
    val longitudeScale = kotlin.math.cos(Math.toRadians(from.latitude))
    var nearest = start
    var closest = points[start]
    var bestDistance = Double.POSITIVE_INFINITY
    for (i in start until end) {
        val a = points[i]
        val b = points[i + 1]
        if (a == b) continue
        val y = b.latitude - a.latitude
        val x = (b.longitude - a.longitude) * longitudeScale
        val t = (((from.latitude - a.latitude) * y + (from.longitude - a.longitude) * longitudeScale * x) /
            (x * x + y * y)).coerceIn(0.0, 1.0)
        val candidate = LatLng(a.latitude + t * y, a.longitude + t * (b.longitude - a.longitude))
        val distance = kotlin.math.hypot(candidate.latitude - from.latitude,
            (candidate.longitude - from.longitude) * longitudeScale)
        if (distance < bestDistance) {
            bestDistance = distance
            closest = candidate
            nearest = i
        }
    }
    return RemainingRoute(listOf(closest) + points.subList(nearest + 1, points.size),
        RouteEdge(points[nearest], points[nearest + 1]))
}

/** Merge only a directed match with the same roads and maneuvers. */
internal fun ActiveDrivePreview.matches(
    candidate: List<LatLng>, candidateRoads: Map<RouteEdge, RouteRoad>, candidateTurns: List<Int>,
): Boolean {
    if (turns != candidateTurns) return false
    val a = routeLegs(current.points, roads, firstEdge) ?: return false
    val b = routeLegs(candidate, candidateRoads) ?: return false
    if (a.size != b.size || a.drop(1) != b.drop(1)) return false
    val first = a.first()
    val other = b.first()
    return first.road == other.road && first.edge.to == other.edge.to &&
        cumulativeMeters(listOf(first.edge.from, other.edge.from)).last() <= 15.0
}

private data class RouteLeg(val edge: RouteEdge, val road: RouteRoad)

/** Ignore extra collinear vertices on the same attributed road; keep every fork and turn. */
private fun routeLegs(
    points: List<LatLng>, roads: Map<RouteEdge, RouteRoad>, firstEdge: RouteEdge? = null,
): List<RouteLeg>? {
    val legs = mutableListOf<RouteLeg>()
    for (edge in points.zipWithNext(::RouteEdge)) {
        if (edge.from == edge.to) continue
        val key = firstEdge?.takeIf { legs.isEmpty() && it.to == edge.to } ?: edge
        val road = roads[key] ?: return null
        val previous = legs.lastOrNull()
        if (previous != null && previous.road == road && isStraight(previous.edge, edge)) {
            legs[legs.lastIndex] = RouteLeg(RouteEdge(previous.edge.from, edge.to), road)
        } else {
            legs += RouteLeg(edge, road)
        }
    }
    return legs.takeIf { it.isNotEmpty() }
}

private fun isStraight(first: RouteEdge, second: RouteEdge): Boolean {
    val length = cumulativeMeters(listOf(first.from, first.to, second.to))
    val direct = cumulativeMeters(listOf(first.from, second.to)).last()
    // Both legs must point forward and stay within half a metre of the same straight line.
    if (direct <= maxOf(length[1], length[2] - length[1])) return false
    val projected = remainingRouteAt(listOf(first.from, second.to), first.to, 0, 1).points.first()
    return cumulativeMeters(listOf(projected, first.to)).last() <= 0.5
}
