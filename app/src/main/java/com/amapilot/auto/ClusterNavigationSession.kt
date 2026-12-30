package com.amapilot.auto

import android.util.Log
import androidx.car.app.CarContext
import androidx.car.app.Screen
import androidx.car.app.Session
import androidx.car.app.SurfaceCallback
import androidx.car.app.SurfaceContainer
import androidx.car.app.model.Action
import androidx.car.app.model.ActionStrip
import androidx.car.app.model.Template
import androidx.car.app.navigation.model.NavigationTemplate

private const val TAG = "ClusterDisplay"

/**
 * 仪表板显示屏会话（Cluster Display API，Car App API 6+；`NavigationCarAppService` 按
 * `SessionInfo.DISPLAY_TYPE_CLUSTER` 分流）。宿主为仪表板屏单独 bind + 单独派发 Surface，
 * 本会话只投一块裸 [NavigationTemplate]（仪表板屏仅支持该模板），地图由
 * [ClusterMapDisplay] 自绘。
 *
 * **本会话是纯渲染会话，不得触碰导航所有权**：不调用 `navigationStarted/Ended`、不注册
 * `NavigationManagerCallback`、不挂载 [TripPusher]。实证（AA 17.9 + DHU 2.1）：仪表会话
 * 镜像调用 `navigationStarted()` 后，宿主在两会话都 started 的 ~1.3s 后向仪表会话下发
 * `onStopNavigation`，导航被停；去掉镜像即稳定。导航所有权与行程推送只由主屏
 * [NavigationScreen] 持有（官方"标准协议"：app 调用一次 navigationStarted，仪表屏跟随）。
 */
class ClusterNavigationSession : Session() {

    override fun onCarConfigurationChanged(newConfiguration: android.content.res.Configuration) {
        val dark = (newConfiguration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        Log.i(TAG, "cluster car configuration changed -> dark=$dark")
        CarMapControl.carDarkMode.value = dark
        ClusterMapDisplay.refreshDayNight()
    }

    override fun onCreateScreen(intent: android.content.Intent): Screen {
        Log.i(TAG, "cluster session onCreateScreen (dark=${carContext.isDarkMode})")
        return ClusterNavigationScreen(carContext)
    }
}

/**
 * 仪表板屏：裸 NavigationTemplate（地图 Surface = [ClusterMapDisplay]）。
 * 模板契约：NavigationTemplate 强制非空 ActionStrip（空/省略 → 模板失败 → 不派发
 * Surface），不添加屏上交互控件 → 挂标准的非交互 [Action.APP_ICON] 占位。不挂
 * RoutingInfo/行程卡（质量规范 NF-9：仪表板屏仅地图瓦片 + 路线；转向信息由车厂经
 * updateTrip 元数据自行渲染）。
 *
 * Surface：标准协议 = app 调用 `navigationStarted` 后才拿到仪表板屏（实测宿主在连接时
 * 即派发）；拿到前每 10s 重注册一次（重注册会让宿主销毁重建 Surface，拿到后必须停手——
 * 同主屏策略）。
 */
class ClusterNavigationScreen(carContext: CarContext) : Screen(carContext) {

    private val handler = android.os.Handler(carContext.mainLooper)

    private val surfaceCallback = object : SurfaceCallback {
        override fun onSurfaceAvailable(surfaceContainer: SurfaceContainer) {
            Log.i(
                TAG, "cluster onSurfaceAvailable ${surfaceContainer.width}x${surfaceContainer.height} " +
                    "dpi=${surfaceContainer.dpi} hasSurface=${surfaceContainer.surface != null}"
            )
            val surface = surfaceContainer.surface ?: run {
                Log.w(TAG, "cluster surface 为 null，保持重注册重试")
                return
            }
            surfaceReceived = true
            ClusterMapDisplay.start(
                carContext.applicationContext, surface,
                surfaceContainer.width, surfaceContainer.height, surfaceContainer.dpi
            )
        }

        /** Only scale events addressed to this display change its camera. */
        override fun onScale(focusX: Float, focusY: Float, scaleFactor: Float) {
            if (surfaceReceived) ClusterMapDisplay.zoomBy(scaleFactor)
        }

        override fun onSurfaceDestroyed(surfaceContainer: SurfaceContainer) {
            Log.i(TAG, "cluster onSurfaceDestroyed")
            surfaceReceived = false
            ClusterMapDisplay.stop()
        }
    }

    /** 已收到仪表板 Surface（此后停止重注册）。 */
    @Volatile
    private var surfaceReceived = false

    private val ticker = object : Runnable {
        private var tick = 0

        override fun run() {
            // 仅在尚未拿到 Surface 时每 10s 重注册
            if (!surfaceReceived && ++tick % 40 == 0) {
                runCatching {
                    carContext.getCarService(androidx.car.app.AppManager::class.java)
                        .setSurfaceCallback(surfaceCallback)
                }
            }
            handler.postDelayed(this, 250L)
        }
    }

    init {
        carContext.getCarService(androidx.car.app.AppManager::class.java)
            .setSurfaceCallback(surfaceCallback)
        lifecycle.addObserver(object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onDestroy(owner: androidx.lifecycle.LifecycleOwner) {
                handler.removeCallbacks(ticker)
                ClusterMapDisplay.stop()
            }
        })
        handler.postDelayed(ticker, 1000L)
    }

    override fun onGetTemplate(): Template = runCatching { buildTemplate() }
        .onFailure { Log.e(TAG, "cluster onGetTemplate failed", it) }
        .getOrThrow()

    private fun buildTemplate(): Template =
        NavigationTemplate.Builder()
            .setActionStrip(ActionStrip.Builder().addAction(Action.APP_ICON).build())
            .build()
}
