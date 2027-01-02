package com.amapilot.navigation.sdk

import com.amap.api.maps.AMap
import com.amap.api.navi.AMapNaviView

/** Applies the available navigation-label and base-map POI filters. */
internal fun AMap.disableSdkNavigationLabels() {
    for (type in 0..3) {
        for (level in 0..3) {
            setNaviLabelEnable(false, type, level)
        }
    }
}

/** Hides the SDK traffic-light widget so the fixed-size overlay owns the marker. */
internal fun AMapNaviView.disableSdkTrafficLights() {
    runCatching { setTrafficLightsVisible(false) }
    runCatching { setShowTrafficLightView(false) }
}
