package com.amapilot.map

import android.content.Context
import android.location.Location
import com.amap.api.maps.model.LatLng
import com.amap.api.navi.model.AMapNaviLocation
import com.amapilot.auto.CarSensorRelay
import com.amapilot.share.CoordConverter

/** Common location boundary for driving modes and callers that need a fresh route origin. */
internal object DrivingLocation {
    const val MAX_FIX_AGE_MS = 5_000L
    const val NETWORK_LOCATION = 1
    const val MAX_ACCURACY_METERS = 40f

    /** SDK fixes and projected car fixes expose a wall-clock timestamp. */
    fun isRecent(timeMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean =
        timeMs > 0 && nowMs - timeMs in 0L..MAX_FIX_AGE_MS

    fun isPrecise(fix: Location, maxAccuracyMeters: Float = MAX_ACCURACY_METERS): Boolean =
        fix.hasAccuracy() && fix.accuracy in 0f..maxAccuracyMeters

    fun isPrecise(fix: AMapNaviLocation): Boolean =
        fix.locationType != NETWORK_LOCATION && fix.accuracy in 0f..MAX_ACCURACY_METERS

    fun freshCarFix(): Location? = CarSensorRelay.location.value?.takeIf { isRecent(it.time) }

    fun freshSystemPosition(context: Context): LatLng? =
        SystemLocations.lastKnownGcj(context, maxAgeMs = MAX_FIX_AGE_MS)

    /** Convert raw WGS84 input exactly once; SDK-matched positions are already GCJ-02. */
    fun toMapPoint(fix: Location): LatLng {
        val point = CoordConverter.wgs84ToGcj02(fix.latitude, fix.longitude)
        return LatLng(point.lat, point.lng)
    }
}
