package com.android.launcher37.home.widget

import android.app.Activity
import com.android.launcher37.data.AppQuery
import com.android.launcher37.util.AppListPopup
import com.android.launcher37.util.SharedExecutor

/**
 * 音乐应用选择器（歌词 Widget 长按换绑用）：列出全部可启动应用，回调 `pkg/cls` 标识。
 * 绑定存储与语义由调用方决定（当前存歌词 Widget 实例 config 的 `music_pkg`）。
 *
 * 行图标/文案沿用 PackageManager 原始结果（不做归一化底板），与音乐卡列表一致。
 */
internal object MusicAppPicker {

    fun pick(activity: Activity, title: String, onPicked: (String) -> Unit) {
        // 枚举 + label/icon 解析全部在 IO 线程（queryIntentActivities 是 binder 调用）
        SharedExecutor.io().execute {
            if (activity.isDestroyed || activity.isFinishing) return@execute
            val pm = activity.packageManager
            val items = AppQuery.launcherEntries(activity, null).map { ri ->
                AppListPopup.Item(
                    icon = ri.loadIcon(pm),
                    label = ri.loadLabel(pm)?.toString() ?: ri.activityInfo.packageName,
                    payload = AppQuery.appId(ri)
                )
            }
            activity.runOnUiThread {
                if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                AppListPopup.show(activity, title, items) { onPicked(it.payload) }
            }
        }
    }
}
