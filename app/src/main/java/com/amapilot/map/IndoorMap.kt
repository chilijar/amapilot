package com.amapilot.map

import com.amap.api.maps.AMap
import com.amap.api.maps.model.IndoorBuildingInfo

/**
 * 室内地图（商场/地库平面图）接入 helper。
 *
 * 渲染开关 [AMap.showIndoorMap] 在 [MapHolder.reset]（手机三屏复用）与
 * [com.amapilot.auto.CarMapDisplay]（车机）统一开启；激活由 SDK 视野驱动：
 * zoom 够高（约 18+）且视野中心落在室内建筑上时回调激活，与「车是否真的在
 * 建筑/地库里」无关——导航/巡航进地库的自动出图依赖相机跟随把视野带进去。
 *
 * 监听生命周期：[MapHolder.reset] 的 [AMap.clear] 会清 SDK 全局监听，故
 * [observeIndoorBuilding] 必须在 AndroidView factory 内 reset 之后调用
 * （与 [MapHolder.armMapLoadedListener] 同款约束）。
 */

/** 视野激活室内建筑时回调 [onActive]；离开/无图回调 null（SDK 给空 poiid）。 */
fun AMap.observeIndoorBuilding(onActive: (IndoorBuildingInfo?) -> Unit) {
    addOnIndoorBuildingActiveListener { info ->
        android.util.Log.d(
            "IndoorMap",
            "activate poiid=${info?.poiid} floors=${info?.floor_names?.contentToString()} " +
                "active=${info?.activeFloorIndex}/${info?.activeFloorName}"
        )
        onActive(
            info?.takeIf { !it.poiid.isNullOrEmpty() && !it.floor_names.isNullOrEmpty() }
        )
    }
}

/**
 * 室内建筑楼层表（floor_indexs 的索引值 → 楼层名，地下层为负索引）。
 * 两数组正常平行；长度不齐时退化为 names 下标（楼层选择器仍可用，
 * 仅高亮匹配退化）。空表返回空列表（调用方据此不显示选择器）。
 */
fun indoorFloors(info: IndoorBuildingInfo): List<Pair<Int, String>> {
    val names = info.floor_names ?: return emptyList()
    val indexes = info.floor_indexs
    return if (indexes != null && indexes.size == names.size) {
        names.mapIndexed { i, n -> indexes[i] to n }
    } else {
        names.mapIndexed { i, n -> i to n }
    }
}

/**
 * 切换 [info] 建筑的渲染楼层为 [floorIndex]（[IndoorBuildingInfo.floor_indexs]
 * 中的值，地下层为负索引）。
 *
 * [AMap.setIndoorBuildingInfo] 需要完整 info（poiid + 楼层表 + 目标层），
 * SDK 11.3.300 内部强转其运行时子类，必须保留实际类型及建筑元数据。
 * 返回切换后的 info 供 UI 更新选中态（SDK 不保证反向回调）。
 */
fun AMap.selectIndoorFloor(
    info: IndoorBuildingInfo,
    floorIndex: Int
): IndoorBuildingInfo? {
    val names = info.floor_names ?: return null
    val indexes = info.floor_indexs ?: return null
    val pos = indexes.indexOf(floorIndex)
    android.util.Log.d(
        "IndoorMap",
        "select floorIndex=$floorIndex pos=$pos indexes=${indexes.contentToString()}"
    )
    if (pos < 0) return null
    val copy = runCatching {
        val target = info.javaClass.getDeclaredConstructor().newInstance()
        info.javaClass.fields.forEach { field ->
            if (!java.lang.reflect.Modifier.isStatic(field.modifiers) &&
                !java.lang.reflect.Modifier.isFinal(field.modifiers)) {
                field.set(target, field.get(info))
            }
        }
        target
    }.getOrElse {
        android.util.Log.w("IndoorMap", "cannot copy SDK building type=${info.javaClass.name}", it)
        return null
    }.apply {
        activeFloorIndex = floorIndex
        activeFloorName = names[pos]
    }
    setIndoorBuildingInfo(copy)
    return copy
}
