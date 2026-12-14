package com.amapilot.map

import android.content.Context
import com.amap.api.maps.AMapUtils
import com.amap.api.maps.model.LatLng
import com.amapilot.auto.CarSensorRelay
import com.amapilot.navigation.CruiseSession
import com.amapilot.navigation.NaviSession
import com.amapilot.navigation.compactDistanceText
import com.amapilot.share.CoordConverter

/** 搜索距离取实际定位（GCJ-02）；不使用地图视野中心或周边搜索中心。 */
internal fun currentPlaceOrigin(context: Context, mapLocation: LatLng? = null): LatLng? {
    val fix = when {
        NaviSession.isActive -> NaviSession.location.value
        CruiseSession.isActive -> CruiseSession.location.value
        else -> null
    }
    fix?.coord?.let { return LatLng(it.latitude, it.longitude) }
    CarSensorRelay.location.value?.let {
        val gcj = CoordConverter.wgs84ToGcj02(it.latitude, it.longitude)
        return LatLng(gcj.lat, gcj.lng)
    }
    return SystemLocations.lastKnownGcj(context) ?: mapLocation
}

/** 地址前显示直线距离，避免长地址被截断时连距离也丢失。 */
internal fun placeDistanceSubtitle(origin: LatLng?, lat: Double, lng: Double, address: String): String {
    if (origin == null || lat !in -90.0..90.0 || lng !in -180.0..180.0 ||
        (lat == 0.0 && lng == 0.0)
    ) return address
    val meters = AMapUtils.calculateLineDistance(origin, LatLng(lat, lng))
    if (!meters.isFinite() || meters < 0f) return address
    val distance = compactDistanceText(meters.toInt())
    return if (address.isBlank()) distance else "$distance · $address"
}
