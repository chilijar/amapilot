package com.amapilot.navigation

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import com.amap.api.location.AMapLocation
import com.amap.api.location.AMapLocationClient
import com.amap.api.location.AMapLocationClientOption
import com.amap.api.maps.model.LatLng

/** Collects indoor building/floor evidence without replacing navigation GPS or speed. */
internal object IndoorLocationProvider {
    private const val TAG = "IndoorLocation"
    private const val SOURCE = "amap-location"
    private const val MAX_AGE_MS = 5_000L
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var client: AMapLocationClient? = null
    private var generation = 0
    private var expiry: Runnable? = null
    private var lastStatus: String? = null

    /** Starts the car-session indoor provider after the normal privacy/key initialization. */
    fun start(context: Context) {
        if (client != null) return
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) !=
            PackageManager.PERMISSION_GRANTED) return
        val run = ++generation
        runCatching {
            val locationClient = AMapLocationClient(context.applicationContext)
            client = locationClient
            locationClient.setLocationOption(AMapLocationClientOption().apply {
                setLocationMode(AMapLocationClientOption.AMapLocationMode.Hight_Accuracy)
                setInterval(2_000L)
                setNeedAddress(false)
                setLocationCacheEnable(false)
                setOnceLocation(false)
            })
            locationClient.setLocationListener { location ->
                handler.post { if (run == generation) accept(location) }
            }
            locationClient.startLocation()
            Log.i(TAG, "indoor building/floor provider started")
        }.onFailure {
            Log.w(TAG, "indoor provider start failed", it)
            stop()
        }
    }

    /** Stops acquisition and clears only this provider's evidence. */
    fun stop() {
        generation++
        expiry?.let(handler::removeCallbacks)
        expiry = null
        runCatching { client?.stopLocation() }
        runCatching { client?.onDestroy() }
        client = null
        lastStatus = null
        clear()
    }

    private fun accept(location: AMapLocation?) {
        expiry?.let(handler::removeCallbacks)
        expiry = null
        val building = location?.buildingId?.trim().orEmpty()
        val floor = location?.floor?.trim().orEmpty()
        val age = location?.let { System.currentTimeMillis() - it.time } ?: Long.MAX_VALUE
        val valid = location != null && location.errorCode == 0 && building.isNotBlank() &&
            floor.isNotBlank() && age in 0L..MAX_AGE_MS &&
            location.latitude.isFinite() && location.latitude in -90.0..90.0 &&
            location.longitude.isFinite() && location.longitude in -180.0..180.0 &&
            location.accuracy.isFinite() && location.accuracy > 0f && location.accuracy <= 50f
        val status = "valid=$valid error=${location?.errorCode} building=$building floor=$floor"
        if (status != lastStatus) {
            lastStatus = status
            Log.i(TAG, status)
        }
        if (!valid || location == null) {
            clear()
            return
        }
        val point = if (location.coordType.equals("WGS84", ignoreCase = true)) {
            val converted = com.amapilot.share.CoordConverter.wgs84ToGcj02(location.latitude, location.longitude)
            LatLng(converted.lat, converted.lng)
        } else LatLng(location.latitude, location.longitude)
        val sample = IndoorFix(
            position = point,
            floor = floor,
            accuracyMeters = location.accuracy,
            timestampMs = SystemClock.elapsedRealtime() - age,
            source = SOURCE,
            bearingDegrees = location.bearing.takeIf { location.hasBearing() },
            buildingId = building,
        )
        // Explicit debug replay retains priority over live emulator results.
        if (IndoorFixSession.fix.value?.source != "debug-replay") IndoorFixSession.publish(sample)
        expiry = Runnable { clear() }.also { handler.postDelayed(it, MAX_AGE_MS - age + 1L) }
    }

    private fun clear() {
        if (IndoorFixSession.fix.value?.source == SOURCE) IndoorFixSession.publish(null)
    }
}
