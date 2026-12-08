package com.amapilot.data

import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.util.Log
import com.amapilot.R
import com.amapilot.ui.MainActivity

/**
 * 桌面动态快捷方式（App Shortcuts）发布：按 rank 排序「回家(0)」「去公司(1)」
 * 「从这里出发(2)」，长按桌面图标弹出、可拖到桌面固定（pinned）。收藏变化时由
 * MainActivity 的 LaunchedEffect(favorites) 调 [refresh] 全量重建（幂等，动态项
 * 整体替换）。「从这里出发」不依赖收藏恒发布（原本为 manifest 静态声明，改全
 * 动态以控制排序——launcher 不提供 static/dynamic 相对次序控制）。
 *
 * Intent 契约：action [ACTION_NAVIGATE] + 目的地 extras（lat/lng/name）→
 * [MainActivity] 消费后经 CarRouteStarter 先算路再 start（车机连接时上车机屏，
 * 否则手机 fallback 直接导航）；action [ACTION_DEPART] → 打开地图并直接进搜索页。
 *
 * 平台限制：pinned 快捷方式固定到桌面后 intent 冻结——收藏换地点后已固定的
 * 入口仍指向旧目的地（Google Maps 同表现）；重新拖一次即可更新。
 */
object ShortcutPublisher {

    const val ACTION_NAVIGATE = "com.amapilot.action.NAVIGATE"
    const val ACTION_DEPART = "com.amapilot.action.DEPART"
    const val EXTRA_LAT = "dest_lat"
    const val EXTRA_LNG = "dest_lng"
    const val EXTRA_NAME = "dest_name"

    /** 按当前收藏发布全部动态快捷方式（家/公司未设置的不发布；出发恒在）。 */
    fun refresh(context: Context, favorites: List<FavoritePlace>) {
        val sm = context.getSystemService(ShortcutManager::class.java) ?: return
        val shortcuts = buildList {
            favorites.firstOrNull { it.kind == FavoritePlace.Kind.HOME }?.let { fav ->
                add(
                    ShortcutInfo.Builder(context, "nav_home")
                        .setShortLabel(context.getString(R.string.shortcut_home_short))
                        .setRank(0)
                        .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_home))
                        .setIntent(navigateIntent(context, fav))
                        .build()
                )
            }
            favorites.firstOrNull { it.kind == FavoritePlace.Kind.WORK }?.let { fav ->
                add(
                    ShortcutInfo.Builder(context, "nav_work")
                        .setShortLabel(context.getString(R.string.shortcut_work_short))
                        .setRank(1)
                        .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_work))
                        .setIntent(navigateIntent(context, fav))
                        .build()
                )
            }
            add(
                ShortcutInfo.Builder(context, "depart_from_here")
                    .setShortLabel(context.getString(R.string.shortcut_depart_short))
                    .setRank(2)
                    .setIcon(Icon.createWithResource(context, R.drawable.ic_shortcut_navigate))
                    .setIntent(
                        Intent(context, MainActivity::class.java)
                            .setAction(ACTION_DEPART)
                    )
                    .build()
            )
        }
        runCatching { sm.dynamicShortcuts = shortcuts }
            .onFailure { Log.w("ShortcutPublisher", "dynamic shortcuts refresh failed", it) }
    }

    private fun navigateIntent(context: Context, fav: FavoritePlace): Intent =
        Intent(context, MainActivity::class.java)
            .setAction(ACTION_NAVIGATE)
            .putExtra(EXTRA_LAT, fav.lat)
            .putExtra(EXTRA_LNG, fav.lng)
            .putExtra(EXTRA_NAME, fav.name)
}
