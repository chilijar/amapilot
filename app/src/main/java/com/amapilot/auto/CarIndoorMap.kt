package com.amapilot.auto

import android.content.Context
import android.graphics.Color
import android.location.Location
import android.util.Log
import android.view.View
import android.widget.FrameLayout
import com.amap.api.maps.AMap
import com.amap.api.maps.CameraUpdateFactory
import com.amap.api.maps.LocationSource
import com.amap.api.maps.MapView
import com.amap.api.maps.model.CameraPosition
import com.amap.api.maps.model.MyLocationStyle
import com.amapilot.map.observeIndoorBuilding
import com.amapilot.map.selectIndoorFloor
import com.amapilot.navigation.IndoorFix

/** Separate indoor renderer, driven only by explicit floor-aware position samples. */
internal class CarIndoorMap(context: Context, parent: FrameLayout) {
    val view = MapView(context)
    private val map = view.map
    private var locationListener: LocationSource.OnLocationChangedListener? = null
    private var fix: IndoorFix? = null
    private var building: com.amap.api.maps.model.IndoorBuildingInfo? = null
    private var resumed = false

    init {
        view.onCreate(null)
        view.visibility = View.GONE
        parent.addView(view, minOf(1, parent.childCount), FrameLayout.LayoutParams(-1, -1))
        map.mapType = AMap.MAP_TYPE_NORMAL
        map.showIndoorMap(true)
        map.uiSettings.apply {
            isIndoorSwitchEnabled = false
            isZoomControlsEnabled = false
            isMyLocationButtonEnabled = false
            isCompassEnabled = false
            isScaleControlsEnabled = false
        }
        map.observeIndoorBuilding { info ->
            building = info
            Log.i(TAG, "building=${info?.poiid} floors=${info?.floor_names?.contentToString()}")
            if (info != null) {
                map.myLocationStyle = MyLocationStyle()
                    .myLocationType(MyLocationStyle.LOCATION_TYPE_SHOW)
                    .radiusFillColor(Color.TRANSPARENT).strokeColor(Color.TRANSPARENT)
                view.postDelayed({ applyFloor() }, 500L)
            }
        }
        map.setLocationSource(object : LocationSource {
            override fun activate(listener: LocationSource.OnLocationChangedListener?) {
                locationListener = listener
                fix?.let(::publishLocation)
            }
            override fun deactivate() { locationListener = null }
        })
        // FOLLOW arms the SDK indoor-building evaluation pipeline on a fresh MapView.
        map.myLocationStyle = MyLocationStyle()
            .myLocationType(MyLocationStyle.LOCATION_TYPE_FOLLOW)
            .radiusFillColor(Color.TRANSPARENT).strokeColor(Color.TRANSPARENT)
        map.isMyLocationEnabled = true
    }

    /** Shows a floor-aware sample without changing the navigation engine's position. */
    fun show(sample: IndoorFix) {
        fix = sample
        view.visibility = View.VISIBLE
        resume()
        publishLocation(sample)
        map.moveCamera(CameraUpdateFactory.newCameraPosition(CameraPosition(sample.position, 20f, 0f, 0f)))
        applyFloor()
    }

    /** Hides the indoor renderer when explicit indoor evidence ends. */
    fun hide() {
        fix = null
        building = null
        view.visibility = View.GONE
        pause()
    }

    /** Pauses GL work while the car surface is detached. */
    fun pause() { if (resumed) { view.onPause(); resumed = false } }

    /** Resumes only when an indoor sample is being displayed. */
    fun resume() { if (!resumed && fix != null) { view.onResume(); resumed = true } }

    /** Releases this presentation-owned indoor map. */
    fun destroy() {
        hide()
        map.isMyLocationEnabled = false
        map.setLocationSource(null)
        view.onDestroy()
        (view.parent as? android.view.ViewGroup)?.removeView(view)
        Log.i(TAG, "indoor session cleared: position, building, floor and map released")
    }

    private fun publishLocation(sample: IndoorFix) {
        locationListener?.onLocationChanged(Location("indoor-display").apply {
            latitude = sample.position.latitude
            longitude = sample.position.longitude
            accuracy = sample.accuracyMeters
            time = System.currentTimeMillis()
            elapsedRealtimeNanos = android.os.SystemClock.elapsedRealtimeNanos()
        })
    }

    private fun applyFloor() {
        val sample = fix ?: return
        val floor = sample.floor
        val index = if (floor.startsWith("B")) floor.drop(1).toIntOrNull()?.let { -it }
            else floor.removeSuffix("F").toIntOrNull()
        val info = building ?: return
        if (sample.buildingId != null && sample.buildingId != info.poiid) {
            Log.w(TAG, "floor rejected: provider building=${sample.buildingId} map building=${info.poiid}")
            if (com.amapilot.navigation.IndoorFixSession.fix.value == sample) {
                com.amapilot.navigation.IndoorFixSession.publish(null)
            }
            return
        }
        val matched = info.floor_names?.indexOfFirst { it.equals(floor, ignoreCase = true) } ?: -1
        val floorIndex = if (matched >= 0) info.floor_indexs?.getOrNull(matched) else index
        if (sample.buildingId != null && (floorIndex == null ||
                info.floor_indexs?.contains(floorIndex) != true)) {
            Log.w(TAG, "floor rejected: floor=$floor unavailable in building=${info.poiid}")
            if (com.amapilot.navigation.IndoorFixSession.fix.value == sample) {
                com.amapilot.navigation.IndoorFixSession.publish(null)
            }
            return
        }
        if (floorIndex != null && info.activeFloorIndex != floorIndex) {
            building = map.selectIndoorFloor(info, floorIndex) ?: info
        }
    }

    companion object { private const val TAG = "CarIndoorMap" }
}
