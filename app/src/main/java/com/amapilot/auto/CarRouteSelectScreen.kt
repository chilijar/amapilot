package com.amapilot.auto

import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.model.Action
import androidx.car.app.model.Header
import androidx.car.app.model.ItemList
import androidx.car.app.model.ListTemplate
import androidx.car.app.model.Row
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.MapWithContentTemplate
import androidx.car.app.navigation.model.MapController
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/**
 * 选路**pushed 屏**（预导航多路线决策 / 导航中备选切换共用）。
 *
 * 必须压在栈顶而非根屏态切换：宿主只把 back 映射为 pop，根屏态 back 会退出会话。
 * 栈语义：预导航 = Navigation → Search → RouteSelect（back 回地点选择页）；
 * 导航中 = Navigation → RouteSelect（back 回地图）。
 *
 * 第一次点击或按压路线行预览路线，再次激活同一行确认。
 * 旋钮焦点由宿主控制，转动焦点本身不改变应用的预览。
 */
class CarRouteSelectScreen(carContext: CarContext) : Screen(carContext) {

    init {
        // 提交或取消时关闭本屏，销毁时释放回调。
        CarMapControl.onRouteSelectClosed = {
            runCatching {
                if (screenManager.top === this) screenManager.pop()
            }
        }
        lifecycleScope.launch {
            // 预览只刷新地图；重发宿主列表会把旋钮焦点拉回第一行。
            CarMapControl.routeSelect.drop(1).collect { routes ->
                if (routes != null) invalidate()
            }
        }
        lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) {
                // back 退出：收掉选路图形态（预导航目标点一并清除）；
                // exitRouteSelect 的关屏钩子有 top===this 守卫，不会重复 pop
                if (CarMapControl.routeSelect.value != null) {
                    CarMapControl.exitRouteSelect()
                }
                CarMapControl.onRouteSelectClosed = null
            }
        })
    }

    override fun onGetTemplate(): Template = runCatching { panel() }
        .onFailure { android.util.Log.e("CarMapDisplay", "routeSelect onGetTemplate failed", it) }
        .getOrElse { ListTemplate.Builder().setLoading(true).build() }

    private fun panel(): Template {
        val options = CarMapControl.routeSelect.value.orEmpty()
        val rows = ItemList.Builder().apply {
            options.forEach { route ->
                val details = listOf(
                    route.distText, route.tollText, route.lightsText
                ).filter { it.isNotBlank() }.joinToString(" · ")
                addItem(
                    Row.Builder()
                        .setTitle(
                            listOf(route.label, route.timeText, route.deltaText)
                                .filter { it.isNotBlank() }.joinToString(" · ")
                        )
                        .addText(details)
                        .setOnClickListener { CarMapControl.selectRouteRow(route.pathId) }
                        .build()
                )
            }
        }.build()
        return MapWithContentTemplate.Builder()
            .setMapController(MapController.Builder().build())
            .setContentTemplate(
                ListTemplate.Builder()
                    // 纯触屏车机没有宿主返回控件，取消选路只能靠 header BACK
                    // （搜索屏/设置屏同款）；旋钮初焦会先落在 BACK 上，多转一格
                    // 到路线行——触屏可用性优先于旋钮一格格的焦点顺序。
                    .setHeader(
                        Header.Builder()
                            .setStartHeaderAction(Action.BACK)
                            .setTitle("选择路线")
                            .build()
                    )
                    .setSingleList(rows)
                    .build()
            )
            .build()
    }
}
