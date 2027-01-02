package com.amapilot.navigation.sdk

import android.content.Context
import android.util.TypedValue

/**
 * Returns the fixed screen density used for SDK map labels and map symbols.
 * Camera zoom changes the road network while labels, traffic lights, and POI
 * markers keep this smaller screen-size baseline.
 */
internal fun fixedSdkMapDensity(context: Context, viewScale: Float = 1f): Float {
    val referenceTextPx = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_SP,
        16f,
        context.resources.displayMetrics,
    )
    return (referenceTextPx / 16f * 0.70f / viewScale).coerceAtLeast(0.1f)
}
