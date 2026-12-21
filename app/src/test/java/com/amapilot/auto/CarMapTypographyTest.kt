package com.amapilot.auto

import org.junit.Assert.assertEquals
import org.junit.Test

class CarMapTypographyTest {
    @Test
    fun labelSizeTracksHostTypographyRatherThanMapBufferScale() {
        for (viewScale in listOf(0.6f, 1816f / 2048f, 2560f / 2048f)) {
            assertEquals(1.20f, carMapLabelDensity(16f, viewScale) * viewScale, 0.001f)
            assertEquals(1.80f, carMapLabelDensity(24f, viewScale) * viewScale, 0.001f)
        }
    }
}
