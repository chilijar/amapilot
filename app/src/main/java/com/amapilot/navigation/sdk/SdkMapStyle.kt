package com.amapilot.navigation.sdk

import com.amap.api.maps.AMap
import com.amap.api.navi.AMapNaviView
import com.amap.api.navi.enums.MapStyle

/** Keeps SDK refreshes and the rendered base map on the app-resolved day/night setting. */
internal fun AMapNaviView.applyNavigationMapStyle(
    night: Boolean,
    navigating: Boolean = true,
    reload: Boolean = false,
) {
    val style = if (night) MapStyle.NIGHT else MapStyle.DAY
    val options = viewOptions
    if (options.mapStyle != style || options.isAutoNaviViewNightMode) {
        options.setMapStyle(style, "")
        setViewOptions(options)
    }
    val type = when {
        navigating && night -> AMap.MAP_TYPE_NAVI_NIGHT
        navigating -> AMap.MAP_TYPE_NAVI
        night -> AMap.MAP_TYPE_NIGHT
        else -> AMap.MAP_TYPE_NORMAL
    }
    map?.let {
        // During phone initialization the SDK can cache NAVI_NIGHT before its GL style
        // is ready. A same-value write is then ignored, leaving a daylight frame.
        if (reload && navigating) {
            it.mapType = if (night) AMap.MAP_TYPE_NIGHT else AMap.MAP_TYPE_NORMAL
        }
        if (reload || it.mapType != type) it.mapType = type
    }
}
