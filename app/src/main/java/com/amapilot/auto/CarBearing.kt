package com.amapilot.auto

/** 从当前航向转到目标航向的最短有符号角度。 */
internal fun shortestBearingDelta(from: Float, to: Float): Float = (to - from + 540f) % 360f - 180f

/** 在最近稳定航向附近展开角度再取中位数，跨正北时不会把一组邻近样本拆开。 */
internal fun medianBearing(samples: List<Float>, reference: Float): Float {
    val offsets = samples.map { shortestBearingDelta(reference, it) }.sorted()
    return (reference + offsets[offsets.size / 2] + 360f) % 360f
}
