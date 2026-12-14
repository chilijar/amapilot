package com.amapilot.navigation

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.boundsInParent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amapilot.ui.components.SpeedRing


/** 手机驾驶地图的巡航叠加层：搜索、车速、统计与回中。 */
@Composable
internal fun BoxScope.CruiseOverlay(
    chromeShown: Boolean,
    following: Boolean,
    onSearchClick: () -> Unit,
    onExit: () -> Unit,
    onRecenter: () -> Unit,
    onTopMeasured: (Int) -> Unit,
    onBottomMeasured: (Int) -> Unit,
) {
    val cruise by CruiseSession.state.collectAsState()
    // 顶部搜索栏：巡航中搜索并选定目的地即转入导航（入场自顶部滑下）
    androidx.compose.animation.AnimatedVisibility(
        visible = chromeShown,
        enter = androidx.compose.animation.slideInVertically(
            androidx.compose.animation.core.tween(
                com.amapilot.ui.theme.GmMotion.DurationLong,
                easing = com.amapilot.ui.theme.GmMotion.EmphasizedDecelerate
            )
        ) { -it } + androidx.compose.animation.fadeIn(
            androidx.compose.animation.core.tween(com.amapilot.ui.theme.GmMotion.DurationMedium)
        ),
        modifier = Modifier
            .align(Alignment.TopCenter)
            .onGloballyPositioned { onTopMeasured(it.boundsInParent().bottom.toInt()) }
            .fillMaxWidth()
            .statusBarsPadding()
            .padding(horizontal = 12.dp, vertical = 8.dp)
    ) {
        Surface(
            onClick = onSearchClick,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            shadowElevation = 4.dp
        ) {
            Row {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    modifier = Modifier.padding(start = 16.dp, top = 16.dp, bottom = 16.dp)
                )
                Text(
                    text = "搜索目的地",
                    modifier = Modifier
                        .padding(horizontal = 12.dp, vertical = 16.dp)
                        .weight(1f)
                )
            }
        }
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = chromeShown,
        enter = androidx.compose.animation.fadeIn(
            androidx.compose.animation.core.tween(com.amapilot.ui.theme.GmMotion.DurationMedium)
        ) + androidx.compose.animation.slideInVertically(
            androidx.compose.animation.core.tween(
                com.amapilot.ui.theme.GmMotion.DurationLong,
                easing = com.amapilot.ui.theme.GmMotion.EmphasizedDecelerate
            )
        ) { it / 2 },
        modifier = Modifier
            .align(Alignment.BottomStart)
            .navigationBarsPadding()
            .padding(start = 16.dp, bottom = 20.dp)
    ) {
        SpeedRing(
            speedKmh = cruise.speedKmh,
            limitKmh = cruise.limitKmh
        )
    }
    androidx.compose.animation.AnimatedVisibility(
        visible = chromeShown,
        enter = androidx.compose.animation.fadeIn(
            androidx.compose.animation.core.tween(com.amapilot.ui.theme.GmMotion.DurationMedium)
        ) + androidx.compose.animation.slideInVertically(
            androidx.compose.animation.core.tween(
                com.amapilot.ui.theme.GmMotion.DurationLong,
                easing = com.amapilot.ui.theme.GmMotion.EmphasizedDecelerate
            )
        ) { it },
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .onGloballyPositioned { onBottomMeasured(it.boundsInParent().top.toInt()) }
            .navigationBarsPadding()
            .padding(12.dp)
    ) {
        CruiseBottomBar(
            cruise = cruise,
            onExit = onExit
        )
    }
    // 脱离跟随时显示回中按钮（右下角、底部栏上方，弹簧缩放淡入）
    androidx.compose.animation.AnimatedVisibility(
        visible = !following,
        enter = androidx.compose.animation.fadeIn(
            androidx.compose.animation.core.tween(com.amapilot.ui.theme.GmMotion.DurationShort)
        ) + androidx.compose.animation.scaleIn(
            com.amapilot.ui.theme.GmMotion.quickSpring()
        ),
        exit = androidx.compose.animation.fadeOut(
            androidx.compose.animation.core.tween(com.amapilot.ui.theme.GmMotion.DurationShort)
        ) + androidx.compose.animation.scaleOut(
            com.amapilot.ui.theme.GmMotion.quickSpring()
        ),
        modifier = Modifier
            .align(Alignment.BottomEnd)
            .navigationBarsPadding()
            .padding(end = 16.dp, bottom = 104.dp)
    ) {
        com.amapilot.ui.components.GmFab(
            icon = com.amapilot.ui.theme.GmIcons.MyLocation,
            contentDescription = "回到当前位置",
            onClick = onRecenter
        )
    }
}

/** 底部栏：巡航统计 + 退出。 */
@Composable
private fun CruiseBottomBar(cruise: CruiseState, onExit: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp
    ) {
        Row(
            modifier = Modifier.padding(start = 20.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column {
                Text(
                    text = naviDistanceText(cruise.distanceMeters),
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.primary
                )
                Text(
                    text = naviDurationText(cruise.durationSeconds),
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.outline
                )
            }
            IconButton(onClick = onExit) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = "退出巡航",
                    tint = MaterialTheme.colorScheme.error
                )
            }
        }
    }
}
