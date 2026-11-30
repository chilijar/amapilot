package com.amapilot.auto

import androidx.car.app.model.Distance
import org.junit.Assert.assertEquals
import org.junit.Test

/** 行程推送节流档位：远处粗、近处细，档内变化不重推。 */
class TripPusherTest {

    @Test
    fun farDistancesBucketByKilometer() {
        assertEquals(15, stepDistanceBucket(15_400))
        assertEquals(15, stepDistanceBucket(15_999))
        assertEquals(16, stepDistanceBucket(16_000))
    }

    @Test
    fun midDistancesBucketByHundredMeters() {
        assertEquals(23, stepDistanceBucket(2_350))
        assertEquals(23, stepDistanceBucket(2_399))
        assertEquals(24, stepDistanceBucket(2_400))
    }

    @Test
    fun nearDistancesBucketFinely() {
        // 200m~1km：50m 档
        assertEquals(4, stepDistanceBucket(200))
        assertEquals(4, stepDistanceBucket(249))
        assertEquals(5, stepDistanceBucket(250))
        // <200m：10m 档
        assertEquals(19, stepDistanceBucket(199))
        assertEquals(19, stepDistanceBucket(190))
        assertEquals(18, stepDistanceBucket(180))
        assertEquals(0, stepDistanceBucket(9))
    }

    @Test
    fun hostDistanceUsesKilometersAboveOneKm() {
        assertEquals(1.2, hostDistance(1_230).displayDistance, 0.001)
        assertEquals(Distance.UNIT_KILOMETERS_P1, hostDistance(1_230).displayUnit)
        assertEquals(230.0, hostDistance(230).displayDistance, 0.001)
        assertEquals(Distance.UNIT_METERS, hostDistance(230).displayUnit)
    }
}
