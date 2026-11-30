package com.amapilot.auto

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * 仪表屏视觉密度缩放（[clusterViewScale]）行为：小可用区把底图字号/POI 相对占比
 * 压回大屏观感，大区域不干预，超 2048 GL 表面上限时抬 scale 防右侧裁切。
 */
class ClusterMapDisplayTest {

    @Test
    fun `small region shrinks linearly with floor`() {
        // 400px 可用区（DHU 样例 Margin 裁切形态）→ 下限 0.5
        assertEquals(0.5f, clusterViewScale(400, 400))
        assertEquals(0.5f, clusterViewScale(300, 300))
        // 500px → 500/800
        assertEquals(0.625f, clusterViewScale(500, 500))
    }

    @Test
    fun `800px and above untouched`() {
        // ≥800px：与旧观感一致（主屏同级表面也不走缩放）
        assertEquals(1f, clusterViewScale(800, 480))
        assertEquals(1f, clusterViewScale(1280, 480))
        assertEquals(1f, clusterViewScale(1920, 1080))
    }

    @Test
    fun `gl surface cap engages past 2048`() {
        // 同主屏 safeMapScale：布局空间（= w/scale）不得超 2048 → 抬 scale
        assertEquals(3000f / 2048f, clusterViewScale(3000, 1000))
    }

    @Test
    fun `invalid dims fall back to no scale`() {
        assertEquals(1f, clusterViewScale(0, 400))
        assertEquals(1f, clusterViewScale(400, 0))
    }
}
