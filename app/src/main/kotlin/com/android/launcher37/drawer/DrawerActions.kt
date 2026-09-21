package com.android.launcher37.drawer
import com.android.launcher37.SettingsActivity
import com.android.launcher37.R
import com.android.launcher37.util.Ui
import com.android.launcher37.navi.MapActions
import com.android.launcher37.drawer.DrawerOverlay
import com.android.launcher37.drawer.DrawerAdapter
import com.android.launcher37.data.SplitRepository
import com.android.launcher37.drawer.AppDrawer
import com.android.launcher37.data.Store
import com.android.launcher37.util.Prefs
import com.android.launcher37.util.SharedExecutor
import com.android.launcher37.data.AppQuery
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.AdapterView
import android.widget.GridView
import android.widget.TextView
import android.widget.Toast
import com.android.launcher37.home.widget.LayoutRepository
import com.android.launcher37.home.widget.PageHost

/**
 * 抽屉格子交互（AppDrawer 弹窗与 DrawerOverlay 悬浮窗共用）：
 * "全部应用模式"点击分发、分屏长删、列表异步加载。
 */
internal object DrawerActions {

    /**
     * 统一处理"全部应用模式"格子点击。
     * @param onDismiss  关闭抽屉（AppDrawer=popup.dismiss，DrawerOverlay=DrawerOverlay.dismiss）
     * @param onClean    清理动作（AppDrawer 走 cleanFromUi 探测播放中应用/VD；悬浮窗仅 VD 保护）
     * @param onSplitNew "分屏"入口（AppDrawer 打开侧选器；悬浮窗提示去应用列表长按添加）
     */
    fun handleNormal(
        c: Context,
        tagStr: String,
        onDismiss: () -> Unit,
        onClean: () -> Unit,
        onSplitNew: () -> Unit
    ) {
        when {
            tagStr == DrawerAdapter.TAG_SETTINGS -> {
                try {
                    c.startActivity(Intent(c, SettingsActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                } catch (_: Exception) {}
                onDismiss()
            }
            tagStr == DrawerAdapter.TAG_HOME -> {
                onDismiss(); MapActions.run(c, "home")
            }
            tagStr == DrawerAdapter.TAG_COMPANY -> {
                onDismiss(); MapActions.run(c, "company")
            }
            tagStr == DrawerAdapter.TAG_CLEAN -> {
                onDismiss(); onClean()
            }
            tagStr == DrawerAdapter.TAG_SPLIT_NEW -> onSplitNew()
            tagStr == DrawerAdapter.TAG_GOHOME -> {
                // 返回 launcher37 桌面：launcher 是 HOME，发 HOME intent 即回桌面
                onDismiss(); Ui.goHome(c)
            }
            tagStr == DrawerAdapter.TAG_RESTART -> {
                onDismiss(); Ui.restartLauncher(c) // 与设置页"重启桌面"同一实现
            }
            tagStr.startsWith(DrawerAdapter.SPLIT_PREFIX) -> {
                val id = tagStr.substring(DrawerAdapter.SPLIT_PREFIX.length)
                val pair = SplitRepository.get(c, id)
                if (pair != null) {
                    onDismiss(); Store.launchSplit(c, pair.left, pair.right)
                }
            }
            tagStr.startsWith(DrawerAdapter.LAYOUT_PREFIX) -> {
                // 点击布局图标：切换桌面布局。桌面 Activity 存活时直接重建；
                // 悬浮抽屉路径（桌面已销毁/不在前台）则先置 active 再重建桌面加载
                val name = tagStr.substring(DrawerAdapter.LAYOUT_PREFIX.length)
                onDismiss()
                val ok = PageHost.instance?.applyLayout(name) == true
                if (ok) {
                    Toast.makeText(c, "已切换布局「$name」", Toast.LENGTH_SHORT).show()
                } else {
                    LayoutRepository.setActive(c, name)
                    Ui.restartLauncher(c)
                    Toast.makeText(c, "将切换布局「$name」", Toast.LENGTH_SHORT).show()
                }
            }
            else -> {
                onDismiss(); Store.launchApp(c, tagStr)
            }
        }
    }

    /** 长按分屏项：按 id 删除并异步重建列表 */
    fun removeSplitAndRefresh(c: Context, grid: GridView, id: String) {
        SplitRepository.remove(c, id)
        Toast.makeText(c, "已删除分屏项", Toast.LENGTH_SHORT).show()
        loadAdapterAsync(c, grid)
    }

    // ── 内容装配（AppDrawer 弹窗与 DrawerOverlay 悬浮窗共用） ──────────────

    /** 抽屉标题字号（px）：随“时间”字号设置（KEY_TS_TIME，默认 28） */
    fun drawerTitleSizePx(c: Context): Int = try {
        Prefs.of(c).getInt(SettingsActivity.KEY_TS_TIME, 28)
    } catch (_: Exception) { 28 }

    /** 抽屉标签（右侧系统状态栏）字号（px）：KEY_DRAWER_LABEL_SIZE，默认 17 */
    fun drawerLabelSizePx(c: Context): Int = try {
        Prefs.of(c).getInt(SettingsActivity.KEY_DRAWER_LABEL_SIZE, 17)
    } catch (_: Exception) { 17 }

    /**
     * 装配“全部应用”抽屉内容：标题文案与字号、右侧系统状态栏、关闭按钮、格子点击/长按分发。
     *
     * 两处差异由参数保留：[alive] 决定状态 ticker 何时自停（弹窗看 `isShowing` + Activity
     * 存活，悬浮窗看覆盖层根视图是否存在）；[onClean] / [onSplitNew] 语义本就不同
     * （Activity 版可探测播放中应用，悬浮窗版仅 VD 保护 / 提示长按添加分屏）。
     */
    fun bindContent(
        c: Context,
        content: View,
        alive: () -> Boolean,
        onDismiss: () -> Unit,
        onClean: () -> Unit,
        onSplitNew: () -> Unit
    ) {
        content.findViewById<TextView>(R.id.tv_drawer_title).apply {
            text = "全部应用"
            setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, drawerTitleSizePx(c).toFloat())
        }
        val tvStats = content.findViewById<TextView>(R.id.tv_drawer_stats)
        tvStats.visibility = View.VISIBLE
        tvStats.setTextSize(
            android.util.TypedValue.COMPLEX_UNIT_PX, (drawerLabelSizePx(c) * 0.9f).toFloat()
        )
        DrawerStats.start(c, tvStats, alive)
        content.findViewById<View>(R.id.btn_drawer_close).setOnClickListener { onDismiss() }
        val grid = content.findViewById<GridView>(R.id.drawer_grid)
        grid.onItemClickListener = AdapterView.OnItemClickListener { _, view, _, _ ->
            val tagStr = view.tag as? String ?: return@OnItemClickListener
            handleNormal(c, tagStr, onDismiss = onDismiss, onClean = onClean, onSplitNew = onSplitNew)
        }
        grid.onItemLongClickListener = AdapterView.OnItemLongClickListener { _, view, _, _ ->
            val tagStr = view.tag as? String
            if (tagStr != null && tagStr.startsWith(DrawerAdapter.SPLIT_PREFIX)) {
                val id = tagStr.substring(DrawerAdapter.SPLIT_PREFIX.length)
                removeSplitAndRefresh(c, grid, id)
            }
            true
        }
    }

    // ── 抽屉窗口尺寸（AppDrawer 弹窗与 DrawerOverlay 悬浮窗共用） ──────────

    /** 抽屉窗口宽：屏幕宽 × 百分比（设置项 KEY_DRAWER_WIDTH_PCT，默认 75） */
    internal fun drawerWidthPx(c: Context): Int {
        val dm = c.resources.displayMetrics
        val pct = Prefs.of(c).getInt(SettingsActivity.KEY_DRAWER_WIDTH_PCT, 75)
        return (dm.widthPixels * pct / 100f).toInt()
    }

    /** 抽屉窗口高：屏幕高 × 百分比（设置项 KEY_DRAWER_HEIGHT_PCT，默认 75） */
    internal fun drawerHeightPx(c: Context): Int {
        val dm = c.resources.displayMetrics
        val pct = Prefs.of(c).getInt(SettingsActivity.KEY_DRAWER_HEIGHT_PCT, 75)
        return (dm.heightPixels * pct / 100f).toInt()
    }

    /**
     * IO 线程加载应用列表并异步设置适配器（[guard] 非空时在回主线程后校验宿主存活）。
     * 外观（图标大小/间距/字号）从 SP 读取并应用到 grid（全部应用外观设置，应用 tab）。
     */
    fun loadAdapterAsync(
        c: Context,
        grid: GridView,
        guard: (() -> Boolean)? = null
    ) {
        SharedExecutor.io().execute {
            val p = Prefs.of(c)
            val iconSize = p.getInt(SettingsActivity.KEY_DRAWER_ICON_SIZE, 64)
            val labelSize = p.getInt(SettingsActivity.KEY_DRAWER_LABEL_SIZE, 17)
            val gap = p.getInt(SettingsActivity.KEY_DRAWER_ICON_GAP, 8)
            val adapter = DrawerAdapter(
                c,
                AppQuery.applyDrawerPrefs(c, AppQuery.launcherEntriesSorted(c)),
                iconSize, labelSize
            )
            grid.post {
                grid.horizontalSpacing = gap
                grid.verticalSpacing = gap
                // 自适应列宽：auto_fit 按columnWidth 计算列数，随图标大小联动
                grid.columnWidth = iconSize + 48
                if (guard == null || guard()) grid.adapter = adapter
            }
        }
    }
}
