package com.amapilot.navigation

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Shared phone navigation chrome geometry used by production and debug pages. */
object PhoneNavigationLayout {
    val overlayHorizontalPadding = 12.dp
    val overlayVerticalPadding = 8.dp
    val speedRingStartPadding = 16.dp
    val speedRingBottomPadding = 92.dp
    val cameraEndPadding = 16.dp
    val cameraBottomPadding = 92.dp
    val cardContentPadding = PaddingValues(horizontal = 20.dp, vertical = 16.dp)
}

/** Production phone speed-ring placement. */
fun Modifier.phoneSpeedRingPlacement(): Modifier =
    alignBottomStartWithPhoneNavigationChrome()

/** Production phone camera-button placement. */
fun Modifier.phoneCameraButtonPlacement(): Modifier =
    alignBottomEndWithPhoneNavigationChrome()

private fun Modifier.alignBottomStartWithPhoneNavigationChrome(): Modifier =
    navigationBarsPadding().padding(
        start = PhoneNavigationLayout.speedRingStartPadding,
        bottom = PhoneNavigationLayout.speedRingBottomPadding
    )

private fun Modifier.alignBottomEndWithPhoneNavigationChrome(): Modifier =
    navigationBarsPadding().padding(
        end = PhoneNavigationLayout.cameraEndPadding,
        bottom = PhoneNavigationLayout.cameraBottomPadding
    )
