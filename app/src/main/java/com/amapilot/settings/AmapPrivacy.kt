package com.amapilot.settings

import android.content.Context
import com.amap.api.maps.MapsInitializer
import com.amap.api.services.core.ServiceSettings

/**
 * 高德隐私合规统一注入。各模块持有**各自独立**的进程内隐私静态：maps 只覆盖
 * 地图+导航，搜索须经 [ServiceSettings]、定位须经 [AMapLocationClient]——缺失时
 * 搜索直接抛 AMapException（搜索/算路全失败）。
 *
 * 隐私静态是内存值（进程重启即失效），故每个进程入口与同意回调都必须重注入，
 * 且先于任何 SDK 接口。
 */
object AmapPrivacy {

    /**
     * 进程内已注入标记（与隐私静态同生命周期：都是内存值，进程重启即失效）。
     *
     * **中段重注入是禁区（2026-12 真车回归实录）**：车机连接时进程由 CarAppService
     * 冷启、注入链已完成、AMapNavi 引擎定位流运行中；此时点手机 app 图标触发
     * MainActivity.onCreate 重放 assert（内部 updatePrivacy* 直写定位模块静态）+
     * setApiKey（重置静态）——运行中的定位客户端撞上静态翻转即死亡（「未注入时
     * 导航位置流首 fix 后冻死」的运行中变体）＝车机「位置停止更新，结束导航后
     * 退回导航开始位置」。故 assert 进程内只真跑一次；[AmapKey.apply] 实际注入
     * （setApiKey 重置静态）时经 [invalidate] 重开通道。
     */
    @Volatile
    private var asserted = false

    /** 全模块隐私合规重注入（maps/navi + search + location；进程内幂等）。 */
    fun assert(context: Context) {
        if (asserted) return
        assertForced(context)
    }

    /** 无条件重注入（进程首跑 + setApiKey 重置静态后的恢复通道）。 */
    fun assertForced(context: Context) {
        runCatching { MapsInitializer.updatePrivacyShow(context, true, true) }
            .onFailure { android.util.Log.w("AmapPrivacy", "maps show failed", it) }
        runCatching { MapsInitializer.updatePrivacyAgree(context, true) }
            .onFailure { android.util.Log.w("AmapPrivacy", "maps agree failed", it) }
        runCatching { ServiceSettings.updatePrivacyShow(context, true, true) }
            .onFailure { android.util.Log.w("AmapPrivacy", "search show failed", it) }
        runCatching { ServiceSettings.updatePrivacyAgree(context, true) }
            .onFailure { android.util.Log.w("AmapPrivacy", "search agree failed", it) }
        // 定位模块隐私静态独立：未注入时导航位置流首 fix 后冻死
        runCatching {
            com.amap.api.location.AMapLocationClient.updatePrivacyShow(context, true, true)
        }.onFailure { android.util.Log.w("AmapPrivacy", "location show failed", it) }
        runCatching {
            com.amap.api.location.AMapLocationClient.updatePrivacyAgree(context, true)
        }.onFailure { android.util.Log.w("AmapPrivacy", "location agree failed", it) }
        asserted = true
    }

    /** 隐私静态已被 setApiKey 重置：下一次 [assert] 必须真跑。 */
    fun invalidate() {
        asserted = false
    }
}
