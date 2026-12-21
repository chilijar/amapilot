package com.amapilot.auto

/** Keep map labels near the host list's secondary text size, independent of the GL buffer size. */
internal fun carMapLabelDensity(referenceTextPx: Float, viewScale: Float): Float {
    // At 160 dpi, the calibrated map density after the view transform is 1.20.
    // Use 16sp as the reference rather than comparing raw pixels across car displays.
    val referenceTextScale = referenceTextPx / 16f
    return referenceTextScale * 1.20f / viewScale
}
