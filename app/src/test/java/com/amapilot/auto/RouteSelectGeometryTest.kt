package com.amapilot.auto

import com.amap.api.maps.model.LatLng
import com.amapilot.navigation.RouteEdge
import com.amapilot.navigation.RouteRoad
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RouteSelectGeometryTest {
    private val start = LatLng(31.20, 121.40)
    private val fork = LatLng(31.21, 121.40)
    private val left = LatLng(31.22, 121.39)
    private val right = LatLng(31.22, 121.41)
    private val merge = LatLng(31.23, 121.40)
    private val end = LatLng(31.24, 121.40)
    private val road = RouteRoad("共用道路", 7, 0, 0, 0)

    @Test
    fun sharedStartAndRejoinAreDrawnOnceAndEachBranchKeepsItsTurns() {
        val paths = mapOf(
            12 to listOf(start, fork, left, merge, end),
            13 to listOf(start, fork, right, merge, end),
        )
        val shared = mapOf(RouteEdge(start, fork) to road, RouteEdge(merge, end) to road)
        assertEquals(
            listOf(
                RouteSelectRun(listOf(start, fork), setOf(12, 13)),
                RouteSelectRun(listOf(fork, left, merge), setOf(12)),
                RouteSelectRun(listOf(merge, end), setOf(12, 13)),
                RouteSelectRun(listOf(fork, right, merge), setOf(13)),
            ),
            routeSelectRuns(paths, mapOf(12 to shared, 13 to shared)),
        )
    }

    @Test
    fun nearbyOppositeAndStackedRoadsAreNotCombined() {
        val edge = RouteEdge(start, fork)
        val nearby = RouteEdge(LatLng(31.20, 121.400001), LatLng(31.21, 121.400001))
        val reverse = RouteEdge(fork, start)
        val paths = mapOf(
            12 to listOf(start, start, fork), 13 to listOf(start, fork),
            14 to listOf(nearby.from, nearby.to), 15 to listOf(fork, start),
            16 to listOf(start, fork),
        )
        val runs = routeSelectRuns(
            paths,
            mapOf(
                12 to mapOf(edge to road), 13 to mapOf(edge to road.copy(linkType = 1)),
                14 to mapOf(nearby to road), 15 to mapOf(reverse to road),
            ),
        )
        assertEquals(paths.keys, runs.flatMap { it.routeIds }.toSet())
        assertTrue(runs.all { it.routeIds.size == 1 && it.points.size == 2 })
    }

    @Test
    fun portraitFitsBelowTheListWhileLandscapeUsesTheRightOfTheList() {
        val portrait = CarScreenMetrics.of(700, 1190, 440, 28, 672, 1178)
        val below = routeSelectViewport(portrait, 3, 1f)
        assertEquals(350, below.centerX)
        assertEquals(460, below.top)
        assertEquals(825, below.centerY)

        val landscape = CarScreenMetrics.of(800, 400, 408, 28, 772, 388)
        assertEquals(RouteSelectViewport(396, 16, 800, 400), routeSelectViewport(landscape, 3, 1f))
    }

    @Test
    fun portraitUsesRightSideWhenBottomOcclusionOrLargeUiLeavesTooLittleRoom() {
        val occluded = CarScreenMetrics.of(700, 1190, 440, 28, 672, 850)
        val rightSide = RouteSelectViewport(428, 16, 700, 850)
        assertEquals(rightSide, routeSelectViewport(occluded, 3, 1f))

        val full = CarScreenMetrics.of(700, 1190, 440, 28, 672, 1178)
        assertEquals(rightSide.copy(bottom = 1190), routeSelectViewport(full, 3, 2f))
    }

    @Test
    fun hostMediaInsetsAreUsedEvenWhenFollowMetricsIgnoreThem() {
        val landscape = CarScreenMetrics.of(800, 400, 408, 28, 678, 360)
        assertEquals(800, landscape.right)
        assertEquals(400, landscape.bottom)
        val visible = RouteSelectViewport(408, 28, 678, 360)
        assertEquals(visible, routeSelectViewport(landscape, 3, 1f, visible))
    }

    @Test
    fun portraitUsesHostBottomEdgeAndFallsBackToSideWithMediaWindowOpen() {
        val portrait = CarScreenMetrics.of(700, 1190, 440, 28, 672, 1178)
        val full = RouteSelectViewport(440, 28, 672, 1178)
        assertEquals(RouteSelectViewport(0, 472, 672, 1178), routeSelectViewport(portrait, 3, 1f, full))
        val media = full.copy(bottom = 810)
        assertEquals(media, routeSelectViewport(portrait, 3, 1f, media))
    }

}
