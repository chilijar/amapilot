package com.amapilot.navigation.sdk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import com.amap.api.navi.AMapNaviView
import com.amap.api.navi.AMapNaviViewOptions
import com.amap.api.navi.model.RouteOverlayOptions
import com.amapilot.settings.Prefs
import com.amapilot.navigation.sdk.disableSdkTrafficLights

/** Creates the car renderer. Route calculation and navigation remain owned by NaviSession. */
internal fun createCarSdkNaviView(
    context: Context,
    cluster: Boolean = false,
    transparentRouteOverlay: Boolean = false,
): AMapNaviView {
    val transparent = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
    val passed = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888).apply {
        eraseColor(Color.rgb(0x9F, 0xB3, 0xC4))
    }
    val car = com.amapilot.navigation.arrowDescriptor(context).bitmap
    val cameraOn = !cluster && Prefs.isVoiceCameraEnabled(context)
    val options = AMapNaviViewOptions().apply {
        setMapStyle(if (com.amapilot.auto.CarMapControl.resolveNight(context))
            com.amap.api.navi.enums.MapStyle.NIGHT else com.amap.api.navi.enums.MapStyle.DAY, "")
        if (transparentRouteOverlay) {
            setAutoLockCar(false)
            setNaviArrowVisible(false)
            setCameraBubbleShow(false)
            setShowCameraDistance(false)
            setTrafficBarEnabled(false)
            setLaneInfoShow(false)
        }
        setLayoutVisible(false)
        setCarBitmap(car)
        setFourCornersBitmap(transparent)
        setLeaderLineEnabled(0)
        setLaneInfoShow(false)
        setTrafficBarEnabled(false)
        setRealCrossDisplayShow(false)
        setModeCrossDisplayShow(false)
        setEyrieCrossDisplay(false)
        setAutoChangeZoom(false)
        setAutoZoomRange(12.7f, 19f)
        setAutoDisplayOverview(false)
        setAutoLockCar(false)
        if (cluster) setNaviArrowVisible(false)
        setAfterRouteAutoGray(true)
        setCameraBubbleShow(cameraOn)
        if (!cameraOn) {
            setShowCameraDistance(false)
            setMonitorCameraBitmap(transparent)
        }
        setRouteOverlayOptions(RouteOverlayOptions().apply {
            setOnRouteCameShow(cameraOn)
            setArrowOnTrafficRoute(transparent)
            setPassRoute(passed)
            setPassFairRoute(passed)
            setTurnArrowWidth(com.amapilot.navigation.SDK_TURN_ARROW_WIDTH)
            setArrowColor(Color.WHITE)
        })
    }
    return AMapNaviView(context, options).also { view ->
        if (transparentRouteOverlay) view.setBackgroundColor(Color.TRANSPARENT)
        view.disableSdkTrafficLights()
    }
}
