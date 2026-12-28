package com.amapilot.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 室内地图楼层选择器：竖排胶囊（高楼层在上、地下层在底），当前渲染层高亮。
 *
 * 数据源 [com.amap.api.maps.model.IndoorBuildingInfo]（视野中心进入室内建筑且
 * zoom 够高时 SDK 回调，[com.amapilot.map.observeIndoorBuilding]）；切层经
 * [com.amapilot.map.selectIndoorFloor]（[com.amap.api.maps.AMap.setIndoorBuildingInfo]）。
 * 纯 UI 组件，不持有 SDK 类型：调用方传入楼层表与选中索引。
 *
 * @param floors 楼层表（floor_indexs 的索引值 → 楼层名，如 -2→B2 / 1→F1）
 * @param activeIndex 当前渲染层（[com.amap.api.maps.model.IndoorBuildingInfo.activeFloorIndex]）
 * @param onSelect 点击楼层回调（索引值）
 */
@Composable
fun IndoorFloorPicker(
    floors: List<Pair<Int, String>>,
    activeIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier,
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp
    ) {
        Column(
            modifier = Modifier
                .padding(4.dp)
                // 大型商场楼层可达 7+ 层，超高可滚（整体常显，不做展开/收起）
                .heightIn(max = 260.dp)
                .verticalScroll(rememberScrollState()),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            // 高楼层在上、地下层在底：与物理楼层直觉一致
            floors.sortedByDescending { it.first }.forEach { (index, name) ->
                val active = index == activeIndex
                Box(
                    modifier = Modifier
                        .padding(2.dp)
                        .size(width = 44.dp, height = 34.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (active) MaterialTheme.colorScheme.primaryContainer
                            else Color.Transparent
                        )
                        .clickable { onSelect(index) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = name,
                        style = MaterialTheme.typography.labelLarge,
                        color = if (active) MaterialTheme.colorScheme.onPrimaryContainer
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}
