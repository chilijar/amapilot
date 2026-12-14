package com.amapilot.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import com.amapilot.navigation.ManeuverIcons
import com.amapilot.navigation.NaviSession
import com.amapilot.navigation.NaviState
import com.amapilot.ui.theme.GmMotion

/** 换机动时轻淡入新箭头，不叠两种方向，也不动画化剩余距离。 */
@Composable
internal fun NavigationManeuverIcon(navi: NaviState, tint: Color, modifier: Modifier = Modifier) {
    val identity = navi.remainPathId to navi.stepIndex
    val opacity = remember { Animatable(1f) }
    var shown by remember { mutableStateOf(identity) }
    LaunchedEffect(identity) {
        if (identity != shown) {
            shown = identity
            opacity.snapTo(0.72f)
            opacity.animateTo(1f, tween(GmMotion.DurationShort))
        }
    }
    Icon(
        imageVector = ManeuverIcons.maneuverIcon(navi.iconType),
        contentDescription = null,
        tint = tint,
        modifier = modifier.graphicsLayer { alpha = opacity.value }
    )
}

/** 车道显隐只动画化容器；退场时保留末帧，避免数据清空后高度立即归零。 */
@Composable
internal fun NavigationLaneVisibility(
    navi: NaviState,
    lanes: List<NaviSession.LaneCell>,
    content: @Composable (NaviState, List<NaviSession.LaneCell>) -> Unit
) {
    val visible = lanes.isNotEmpty() && navi.stepRemainMeters <= NaviSession.LANE_PANEL_MAX_METERS
    var lastVisible by remember { mutableStateOf<Pair<NaviState, List<NaviSession.LaneCell>>?>(null) }
    if (visible) SideEffect { lastVisible = navi to lanes }
    AnimatedVisibility(
        visible = visible,
        enter = expandVertically(tween(GmMotion.DurationMedium)) + fadeIn(tween(GmMotion.DurationShort)),
        exit = shrinkVertically(tween(GmMotion.DurationShort)) + fadeOut(tween(GmMotion.DurationShort))
    ) {
        if (visible) content(navi, lanes)
        else lastVisible?.let { (state, previousLanes) -> content(state, previousLanes) }
    }
}
