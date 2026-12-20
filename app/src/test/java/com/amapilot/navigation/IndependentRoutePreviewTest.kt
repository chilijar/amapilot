package com.amapilot.navigation

import com.amap.api.maps.model.LatLng
import com.amap.api.navi.SimpleNaviListener
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class IndependentRoutePreviewTest {
    private val start = LatLng(31.0, 121.0)
    private val position = LatLng(31.0, 121.0002)
    private val corner = LatLng(31.0, 121.001)
    private val destination = LatLng(31.001, 121.001)
    private val road = RouteRoad("主路", 7, 0, 0, 0)
    private val turns = listOf(2, 15)

    private fun roads(points: List<LatLng>, road: RouteRoad = this.road) =
        points.zipWithNext(::RouteEdge).associateWith { road }

    @Test
    fun sameRemainingRoadMergesDespiteDifferentStartAndSampling() {
        val full = listOf(start, corner, destination)
        val remaining = remainingRouteAt(full, position, 0, 1)
        val active = ActiveDrivePreview(1, SimpleNaviListener(), position, destination, emptyList(), 10,
            PlannedRoute(0, remaining.points, 185, 30), roads(full), remaining.firstEdge, turns)
        val candidate = listOf(LatLng(31.0, 121.00023), LatLng(31.0, 121.0006), corner, destination)
        assertTrue(active.matches(candidate, roads(candidate), turns))
        assertFalse(active.matches(candidate, roads(candidate), listOf(2, 2, 15)))
        assertFalse(active.matches(candidate, roads(candidate, road.copy(roadType = 2)), turns))
        assertFalse(active.matches(candidate.reversed(), roads(candidate.reversed()), turns))
    }

    @Test
    fun currentStepPreventsProjectionOntoNearbyReturnLeg() {
        val full = listOf(start, corner, destination, LatLng(31.00001, 121.0))
        val remaining = remainingRouteAt(full, full.last(), 0, 1)
        assertEquals(full, remaining.points)
    }
}
