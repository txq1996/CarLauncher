package com.android.launcher37.drawer
import com.android.launcher37.SettingsActivity
import com.android.launcher37.R
import com.android.launcher37.util.HoloPopup
import com.android.launcher37.drawer.DrawerOverlay
import com.android.launcher37.drawer.DrawerStats
import com.android.launcher37.drawer.DrawerAdapter
import com.android.launcher37.data.SplitRepository
import com.android.launcher37.data.Store
import com.android.launcher37.util.Prefs
import com.android.launcher37.data.MemoryCleaner
import com.android.launcher37.util.SharedExecutor
import com.android.launcher37.util.ThemeMode
import com.android.launcher37.data.AppQuery
import com.android.launcher37.util.AppListPopup
import com.android.launcher37.drawer.DrawerActions
import android.app.Activity
import android.content.Context
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.widget.GridView
import android.widget.PopupWindow
import android.widget.Toast

/**
 * 全部应用弹窗。
 *
 * 弹窗结构（宽高按屏幕百分比）：
 * - 标题栏（关闭按钮）
 * - GridView 大格子（图标 + 名称，纯色卡片）
 *
 * 内容（[DrawerAdapter]）：功能项 + 已保存布局 + 分屏 + 应用；
 * 点击分发 / 分屏增删与 [DrawerOverlay] 共用（[DrawerActions]）。
 */
object AppDrawer {

    private var sPopup: PopupWindow? = null
    private var sDismissListeners: MutableList<Runnable> = mutableListOf()

    fun show(activity: Activity) {
        showInternal(activity)
    }

    fun isShowing(): Boolean = sPopup?.isShowing == true

    fun addOnDismissListener(listener: Runnable) {
        sDismissListeners.add(listener)
    }

    fun removeOnDismissListener(listener: Runnable) {
        sDismissListeners.remove(listener)
    }

    private fun notifyDismiss() {
        val listeners = sDismissListeners.toList()
        sDismissListeners.clear()
        for (l in listeners) l.run()
    }

    fun dismissIfShowing() {
        if (sPopup?.isShowing == true) {
            sPopup?.dismiss()
        }
    }

    /** 切换全部应用抽屉：已显示时关闭，否则打开 */
    fun toggle(activity: Activity) {
        if (sPopup?.isShowing == true) {
            dismissIfShowing()
        } else {
            show(activity)
        }
    }

    private fun showInternal(activity: Activity) {
        dismissIfShowing()
        val themed: Context = HoloPopup.themedContext(activity)
        val panel: View = LayoutInflater.from(themed).inflate(R.layout.dialog_app_drawer, null)
        // 全屏 PopupWindow = 遮罩 + 居中面板：弹窗自带的窗口才能压暗背后内容
        // （给 Activity 窗口加 FLAG_DIM_BEHIND 只会压暗 Activity 之下，看不到效果）
        val root = android.widget.FrameLayout(themed)
        val scrim = View(themed).apply {
            setBackgroundColor(android.graphics.Color.BLACK)
            alpha = 0.45f
            isClickable = true
        }
        root.addView(scrim, android.widget.FrameLayout.LayoutParams(
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT
        ))
        root.addView(panel, android.widget.FrameLayout.LayoutParams(
            DrawerActions.drawerWidthPx(activity),
            DrawerActions.drawerHeightPx(activity),
            Gravity.CENTER
        ))
        val popup = PopupWindow(
            root,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            android.view.ViewGroup.LayoutParams.MATCH_PARENT,
            true
        ).apply {
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(android.graphics.Color.TRANSPARENT))
            isOutsideTouchable = false
            isFocusable = true
            try { elevation = 12f } catch (_: Exception) {}
        }
        scrim.setOnClickListener { popup.dismiss() }
        sPopup = popup
        popup.showAtLocation(activity.window.decorView, Gravity.CENTER, 0, 0)
        // 内容装配（标题/字号/状态 ticker/格子点击分发）与悬浮窗共用同一实现
        DrawerActions.bindContent(
            activity, panel,
            alive = { popup.isShowing && !activity.isDestroyed && !activity.isFinishing },
            onDismiss = { popup.dismiss() },
            onClean = { MemoryCleaner.cleanFromUi(activity) },
            onSplitNew = { pickNewSplitItem(activity, popup) }
        )
        popup.setOnDismissListener {
            if (sPopup === popup) sPopup = null
            DrawerStats.stop()
            notifyDismiss()
        }
        // 适配器/格子用应用上下文（不持 Activity），包一层主题模式夜位，
        // 使 bg_drawer_cell 取色与图标底板渐变跟弹窗面板（Activity 侧）一致
        DrawerActions.loadAdapterAsync(
            ThemeMode.wrap(activity.applicationContext), panel.findViewById(R.id.drawer_grid)
        ) { !activity.isDestroyed && !activity.isFinishing }
    }

    // ── 分屏选择器 ──────────────────────────

    private fun pickNewSplitItem(activity: Activity, drawer: PopupWindow) {
        val ids = resolveAppIds(activity)
        // 选左 → 选右：左侧 popup 关闭后用右侧 popup 接管列表
        pickSplitSide(activity, drawer, ids, title = "分屏 · 选择左侧应用") { leftId ->
            pickSplitSide(activity, drawer, ids, title = "分屏 · 选择右侧应用", leftId) { rightId ->
                SplitRepository.add(activity, leftId, rightId)
                Toast.makeText(activity, "已添加分屏到全部应用", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * 分屏侧选择弹窗（左侧 / 右侧通用）。
     *
     * - [leftId] == null → 选完关弹窗并 [onPicked] 回调（让调用方开"选右"弹窗）
     * - [leftId] != null → 选完关弹窗 + 调用方抽屉 + 回调 (rightId)
     */
    private fun pickSplitSide(
        activity: Activity,
        drawer: PopupWindow,
        ids: List<String>,
        title: String,
        leftId: String? = null,
        onPicked: (String) -> Unit
    ) {
        // 图标底板渐变烤进缓存位图：应用上下文包主题模式夜位，与 Activity 侧一致
        val appCtx = ThemeMode.wrap(activity.applicationContext)
        SharedExecutor.io().execute {
            val items = ids.map {
                AppListPopup.Item(Store.normalizedIcon(appCtx, it), Store.label(appCtx, it), it)
            }
            activity.runOnUiThread {
                if (activity.isDestroyed || activity.isFinishing) return@runOnUiThread
                val labelSize = Prefs.of(activity).getInt(SettingsActivity.KEY_TS_MUSIC_TITLE, 24)
                AppListPopup.show(activity, title, items, labelSizePx = labelSize) { picked ->
                    onPicked(picked.payload)
                    if (leftId != null) drawer.dismiss()
                }
            }
        }
    }

    /** 解析当前可启动应用为 `pkg/cls` 列表（按用户优先 + 字典序） */
    private fun resolveAppIds(activity: Activity): List<String> =
        AppQuery.launcherEntriesSorted(activity).map { AppQuery.appId(it) }
}
