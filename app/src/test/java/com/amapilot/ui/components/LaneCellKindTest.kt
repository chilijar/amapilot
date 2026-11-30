package com.amapilot.ui.components

import androidx.compose.ui.graphics.Color
import com.amap.api.navi.enums.LaneAction
import com.amapilot.navigation.LaneDir
import com.amapilot.navigation.LanePart
import com.amapilot.navigation.LaneIconSpec
import com.amapilot.navigation.NaviSession.LaneCell
import org.junit.Assert.assertEquals
import org.junit.Test

/** 车道单元格分类与图标层序/配色（LaneRow 与 lanesImage 位图渲染的共用单一来源）。 */
class LaneCellKindTest {

    private fun kind(vararg actions: Int) = laneCellKind(LaneCell(actions.toList(), false))

    @Test
    fun specialLanesClassifyInRowOrder() {
        assertEquals(LaneCellKind.BUS, kind(LaneAction.LANE_ACTION_BUS))
        assertEquals(LaneCellKind.TIDAL, kind(LaneAction.LANE_ACTION_TIDAL))
        assertEquals(LaneCellKind.VARIABLE, kind(LaneAction.LANE_ACTION_VARIABLE))
        assertEquals(LaneCellKind.EMPTY, kind(LaneAction.LANE_ACTION_EMPTY))
        assertEquals(LaneCellKind.EMPTY, kind(LaneAction.LANE_ACTION_NULL))
        assertEquals(LaneCellKind.ARROWS, kind(LaneAction.LANE_ACTION_AHEAD))
        assertEquals(LaneCellKind.ARROWS, kind(LaneAction.LANE_ACTION_AHEAD_LEFT))
        // 公交道同时带方向码：仍按特殊车道（与 LaneRowCell 分支顺序一致）
        assertEquals(LaneCellKind.BUS, kind(LaneAction.LANE_ACTION_BUS, LaneAction.LANE_ACTION_AHEAD))
    }

    @Test
    fun resolvedPartsOrdersInactiveActiveTrunkWithColors() {
        val accent = Color(0xFF0000FF)
        val inactive = Color(0xFF808080)
        val spec = LaneIconSpec(
            "t",
            listOf(
                LanePart(LaneDir.LEFT, "M0,0", dx = 1f),
                LanePart(LaneDir.STRAIGHT, "M1,0"),
                LanePart(null, "M2,0"),
            )
        )
        val r = spec.resolvedParts(setOf(LaneDir.STRAIGHT), accent, inactive)
        // 非active(LEFT) → active(STRAIGHT) → 共享主干(null)
        assertEquals(listOf("M0,0", "M1,0", "M2,0"), r.map { it.first.d })
        assertEquals(listOf(inactive, accent, accent), r.map { it.second })
        // 无任何方向命中：共享主干回退 inactive
        val none = spec.resolvedParts(emptySet(), accent, inactive)
        assertEquals(listOf(inactive, inactive, inactive), none.map { it.second })
    }

    @Test
    fun strokeWidthOnlyForStrokeParts() {
        val fillPart = LanePart(LaneDir.STRAIGHT, "M0,0", fill = true, stroke = false)
        val strokePart = LanePart(LaneDir.STRAIGHT, "M0,0", fill = false, stroke = true)
        val spec = LaneIconSpec("t", listOf(fillPart, strokePart))
        assertEquals(0f, spec.strokeWidthOf(fillPart), 0f)
        assertEquals(2.2f, spec.strokeWidthOf(strokePart), 0f)
    }
}
