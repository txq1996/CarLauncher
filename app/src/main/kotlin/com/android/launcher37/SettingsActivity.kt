package com.android.launcher37
import com.android.launcher37.LauncherActivity
import com.android.launcher37.R
import com.android.launcher37.util.CompactDialog
import com.android.launcher37.util.Ui
import com.android.launcher37.drawer.DrawerAdapter
import com.android.launcher37.data.SplitRepository
import com.android.launcher37.pip.PipService
import com.android.launcher37.data.UpdateChecker
import com.android.launcher37.drawer.AppDrawer
import com.android.launcher37.data.Store
import com.android.launcher37.util.Prefs
import com.android.launcher37.util.SharedExecutor
import com.android.launcher37.util.SystemBars
import com.android.launcher37.util.ThemeMode
import com.android.launcher37.navi.MapFeature
import com.android.launcher37.data.AppQuery

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.SharedPreferences
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import com.android.launcher37.home.SystemStatusBar
import com.android.launcher37.home.widget.HomeLayout
import com.android.launcher37.home.widget.LayoutRepository
import com.android.launcher37.home.widget.NamedLayout
import com.android.launcher37.home.widget.PageHost
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * 桌面设置：左侧选项卡（布局/应用/通用）+ 右侧内容面板。
 *
 * 主页各部件（时间/歌词/车速/VD/应用列表）的外观属性已全部移交主页设计器
 * （每个实例独立存于布局 JSON 的 config），此处仅保留：布局入口、应用抽屉排序与
 * 外观、通用（直达抽屉/延迟/更新）。尺寸类参数为 px 滑条，全部即时写入
 * `launcher37_config`。
 */
class SettingsActivity : Activity() {

    companion object {
        // ── 车速/导航行显隐键（SpeedWidget 实例 config 键名复用） ─────
        // 导航行显隐（每个字段独立）
        const val KEY_SHOW_NAVI_TURN = "show_navi_turn"
        const val KEY_SHOW_NAVI_ROAD = "show_navi_road"
        const val KEY_SHOW_NAVI_DEST = "show_navi_dest"
        const val KEY_SHOW_NAVI_ETA = "show_navi_eta"
        const val KEY_SHOW_NAVI_ETA_TEXT = "show_navi_eta_text"
        const val KEY_SHOW_NAVI_LIGHT_COUNT = "show_navi_light_count"
        const val KEY_SHOW_NAVI_EXIT = "show_navi_exit"
        const val KEY_SHOW_NAVI_DIRECTION = "show_navi_direction"
        const val KEY_SHOW_NAVI_ALERT = "show_navi_alert"
        // 时间
        const val KEY_TS_TIME = "ts_time"

        // ── 字号/尺寸（px，int）──
        // 车速区域字号（导航/巡航共用）
        const val KEY_TS_NAVI_SPEED = "ts_navi_speed"
        const val KEY_TS_NAVI_KMH = "ts_navi_kmh"
        const val KEY_TS_NAVI_LIMIT = "ts_navi_limit"
        const val KEY_TS_NAVI_TRAFFIC_SEC = "ts_navi_traffic_sec"
        // 导航行字号
        const val KEY_TS_NAVI_TURN = "ts_navi_turn"
        const val KEY_TS_NAVI_ROAD = "ts_navi_road"
        const val KEY_TS_NAVI_DEST = "ts_navi_dest"
        const val KEY_TS_NAVI_ETA = "ts_navi_eta"
        const val KEY_TS_NAVI_ETA_TEXT = "ts_navi_eta_text"
        const val KEY_TS_NAVI_LIGHT_COUNT = "ts_navi_light_count"
        const val KEY_TS_NAVI_EXIT = "ts_navi_exit"
        const val KEY_TS_NAVI_DIRECTION = "ts_navi_direction"
        const val KEY_TS_NAVI_ALERT = "ts_navi_alert"
        // 音乐（AppDrawer 列表标题字号沿用）
        const val KEY_TS_MUSIC_TITLE = "ts_music_title"

        // ── 行序键（车速/导航行序，存于 WidgetSpec.config）──
        const val KEY_NAVI_ORDER = "navi_row_order"
        const val KEY_CRUISE_ORDER = "cruise_row_order"

        // ── 全部应用外观（抽屉/悬浮窗共用，px/int）──────────────────
        const val KEY_DRAWER_ICON_SIZE = "drawer_icon_size"
        const val KEY_DRAWER_ICON_GAP = "drawer_icon_gap"
        const val KEY_DRAWER_LABEL_SIZE = "drawer_label_size"
        /** 全部应用弹窗宽度占屏幕百分比（50~95，默认 75） */
        const val KEY_DRAWER_WIDTH_PCT = "drawer_width_pct"
        /** 全部应用弹窗高度占屏幕百分比（50~95，默认 75） */
        const val KEY_DRAWER_HEIGHT_PCT = "drawer_height_pct"

        // ── 通用 ───────────────────────
        /** 旧版"隐藏系统状态栏"开关键：状态栏改为桌面自绘后该键不再生效，仅保留常量避免旧 SP 误读 */
        const val KEY_HIDE_STATUS_BAR = "hide_status_bar"

        /** 主题模式（util/ThemeMode）：0=跟随系统 1=强制日 2=强制夜 */
        const val KEY_THEME_MODE = "theme_mode"

        /** 旧版"状态栏纯黑"开关键：系统状态栏已不使用，保留常量以兼容旧配置 */
        const val KEY_OPAQUE_STATUS_BAR = "opaque_status_bar"
        const val KEY_HOME_DIRECT_APP_DRAWER = "home_direct_app_drawer"
        /** 桌面拉起 PIP 前的延迟毫秒（0=立即；恢复 d4584a0 删除的 PIP_START_DELAY_MS=250） */
        const val KEY_PIP_START_DELAY = "pip_start_delay"
        /** PipService 拉起/拉回任务前的延迟毫秒（0=立即；恢复 d4584a0 删除的 LAUNCH_DELAY_MS=500） */
        const val KEY_VD_LAUNCH_DELAY = "vd_launch_delay"

        /** 车速卡字号 key：范围 [10,150]；其余字体 [10,50] */
        private val FONT_RANGE_SMALL = setOf(
            KEY_TS_NAVI_SPEED, KEY_TS_NAVI_KMH, KEY_TS_NAVI_LIMIT, KEY_TS_NAVI_TRAFFIC_SEC
        )
    }

    private lateinit var mTabs: Array<TextView>
    private val mTabIcons = intArrayOf(R.drawable.ic_layout, R.drawable.ic_drawer, R.drawable.ic_gear)
    private lateinit var mPanels: Array<View>
    private lateinit var mTabActiveBg: GradientDrawable
    private var mUpdater: UpdateChecker? = null
    private var mTvUpdateStatus: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        // 主题模式在 inflate 前重申（同 LauncherActivity.onCreate：部分版本启动路径
        // 不回调 applyOverrideConfiguration，直接改写本 Activity 资源的夜位）
        ThemeMode.reassert(this)
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        // 与桌面一致：不使用系统状态栏（设置页顶部为自绘标题栏）
        SystemBars.hide(this)

        // 选中项用强调色浅底（日/夜自适应），与白色/深色卡片明显区分
        mTabActiveBg = GradientDrawable().apply {
            cornerRadius = px(14).toFloat()
            setColor(resources.getColor(R.color.accent_soft, theme))
            // 边框用 40% 透明度的强调色：既能标出选中，又不会抢标题的视觉权重
            val accent = resources.getColor(R.color.accent, theme)
            setStroke(px(1), (accent and 0x00FFFFFF) or 0x66000000)
        }
        mTabs = arrayOf(
            findViewById(R.id.tab_layout),
            findViewById(R.id.tab_apps),
            findViewById(R.id.tab_general)
        )
        mPanels = arrayOf(
            findViewById(R.id.panel_layout),
            findViewById(R.id.panel_apps),
            findViewById(R.id.panel_general)
        )
        for (i in mTabs.indices) {
            val index = i
            mTabs[i].setOnClickListener { switchTab(index) }
        }
        // 关闭设置：重建桌面让改动生效（与返回键同一路径）
        findViewById<View>(R.id.btn_settings_close).setOnClickListener { restartLauncher() }
        switchTab(0)

        bindLayoutTab()
        bindAppsTab()
        bindDrawerLooks()
        bindGeneralTab()
    }

    override fun onDestroy() {
        // mUpdater（= UpdateChecker）持 application 强引用 + 可选 Activity 引用
        // （mActivity）；显式 release 清空 mActivity 避免 UpdateChecker 异步
        // 回调进死 Activity 抛 BadTokenException。
        mUpdater?.release()
        mUpdater = null
        super.onDestroy()
    }

    /** 与桌面一致：系统栏可能在切前台/下拉通知后重新出现，拿回焦点时重申隐藏 */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) SystemBars.hide(this)
    }

    /** 资源创建前写入主题模式（AUTO/日/夜）的 uiMode 夜位；AUTO 为 no-op 跟随系统 */
    override fun applyOverrideConfiguration(overrideConfiguration: android.content.res.Configuration) {
        ThemeMode.applyTo(overrideConfiguration, ThemeMode.mode(this))
        super.applyOverrideConfiguration(overrideConfiguration)
    }

    @Suppress("DEPRECATION")
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        // 关闭设置界面时自动重启桌面（重建 LauncherActivity 让设置生效），不再需要手动重启按钮
        restartLauncher()
    }

    /**
     * 重建 LauncherActivity 让刚才改的设置生效（`onCreate` 重新读 SP）。
     * `CLEAR_TASK + NEW_TASK` 保证 task 内所有 Activity（含自己）被销毁后，用新 Intent 重新
     * 启动 LauncherActivity —— 进程保留，PipService 不受影响。
     */
    private fun restartLauncher() {
        Ui.restartLauncher(this)
        finish()
    }

    /** 左侧选项卡切换：选中项卡片底 + 主文字色 + 强调色图标，其余透明 + 次文字色 */
    private fun switchTab(index: Int) {
        val secondary = resources.getColor(R.color.foreground_secondary, theme)
        val accent = resources.getColor(R.color.accent, theme)
        val inactiveBg = getDrawable(R.drawable.bg_tab_item)
        for (i in mTabs.indices) {
            val active = i == index
            mTabs[i].background = if (active) mTabActiveBg else inactiveBg
            mTabs[i].setTextColor(if (active) accent else secondary)
            mTabs[i].paint.isFakeBoldText = active
            mTabs[i].setCompoundDrawablesRelativeWithIntrinsicBounds(mTabIcons[i], 0, 0, 0)
            mTabs[i].compoundDrawablesRelative.forEach {
                it?.setTint(if (active) accent else secondary)
            }
            mPanels[i].visibility = if (active) View.VISIBLE else View.GONE
        }
    }

    private fun bindLayoutTab() {
        // 卡片显隐/尺寸/状态栏已全部移交主页设计器（布局 JSON 持久化 / 工具栏开关），
        // 此处仅保留布局管理；设计器入口在布局行的「设计器」按钮
        rebuildLayoutList()
    }

    // ── 布局管理（内嵌列表：默认布局 / 添加 / 自定义布局行右侧 删除·重命名·属性） ──────

    /** 内嵌布局列表：默认布局行 + 添加按钮 + 自定义布局行（右侧 删除/重命名/属性） */
    private fun rebuildLayoutList() {
        val ctx = this
        val container = findViewById<LinearLayout>(R.id.layout_list_container) ?: return
        container.removeAllViews()
        val active = LayoutRepository.activeName(ctx)
        val names = LayoutRepository.listNames(ctx)
        val sw = resources.displayMetrics.widthPixels
        val sh = resources.displayMetrics.heightPixels

        // 行内操作胶囊：自绘图标 + 文案，常态 surface_variant，主操作（设计器）用 accent 实心
        fun chip(text: String, iconRes: Int, accent: Boolean = false, onClick: () -> Unit): TextView =
            TextView(ctx).apply {
                this.text = text
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 13f)
                includeFontPadding = false
                gravity = android.view.Gravity.CENTER
                val fg = if (accent) android.graphics.Color.WHITE else getColor(R.color.foreground_secondary)
                setTextColor(fg)
                background = getDrawable(if (accent) R.drawable.bg_design_primary else R.drawable.bg_action_chip)
                setCompoundDrawablesRelativeWithIntrinsicBounds(iconRes, 0, 0, 0)
                compoundDrawablePadding = px(5)
                compoundDrawablesRelative.forEach { it?.setTint(fg) }
                Ui.scaleStartIcon(this, px(13))
                setPadding(px(9), 0, px(11), 0)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, px(32)
                ).apply { marginEnd = px(8) }
                isClickable = true
                setOnClickListener { onClick() }
            }

        // 行首状态标签（当前默认 / 内置只读）
        fun tag(text: String, accentTag: Boolean): TextView = TextView(ctx).apply {
            this.text = text
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 11f)
            includeFontPadding = false
            setTextColor(getColor(if (accentTag) R.color.accent else R.color.foreground_tertiary))
            background = getDrawable(if (accentTag) R.drawable.bg_tag_accent else R.drawable.bg_tag_neutral)
            setPadding(px(8), px(3), px(8), px(3))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = px(8) }
        }

        // 复制布局为「布局N」并激活应用
        fun copyLayout(srcName: String) {
            val src = LayoutRepository.load(ctx, srcName, sw, sh) ?: return
            var n = 1
            while (names.any { it == "布局$n" }) n++
            LayoutRepository.save(ctx, NamedLayout("布局$n", src.page))
            LayoutRepository.setActive(ctx, "布局$n")
            PageHost.instance?.applyLayout("布局$n")
            Toast.makeText(ctx, "已复制为「布局$n」，进入设计器可编辑", Toast.LENGTH_LONG).show()
            rebuildLayoutList()
        }

        fun deleteLayout(name: String) {
            compactDialog(
                "删除布局",
                message("确定删除「$name」？"),
                listOf(
                    "取消" to { },
                    "删除" to {
                        LayoutRepository.delete(ctx, name)
                        PageHost.instance?.applyLayout(LayoutRepository.activeName(ctx))
                        rebuildLayoutList()
                    }
                )
            )
        }

        fun renameLayout(name: String) {
            val input = android.widget.EditText(ctx)
            input.setText(name)
            // 输入框统一配色（surface_variant 底 + foreground 字），去系统下划线风格
            input.setTextColor(ctx.getColor(R.color.foreground))
            input.setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f)
            input.setBackgroundResource(R.drawable.bg_input)
            input.setPadding(12, 10, 12, 10)
            compactDialog(
                "重命名布局",
                input,
                listOf(
                    "取消" to { },
                    "确定" to {
                        val newName = input.text.toString().trim()
                        // 禁逗号/换行：布局名进入 app_bindings / drawer_order 的
                        // 逗号分隔 token（layout:<名>），含分隔符会破坏解析
                        val valid = newName.isNotEmpty() && newName != name &&
                            !newName.contains(',') && !newName.contains('\n') &&
                            !LayoutRepository.listNames(ctx).any { it == newName }
                        if (valid) {
                            val src = LayoutRepository.load(ctx, name, sw, sh)
                            if (src != null) {
                                LayoutRepository.save(ctx, NamedLayout(newName, src.page))
                                LayoutRepository.delete(ctx, name)
                                if (active == name) {
                                    LayoutRepository.setActive(ctx, newName)
                                    PageHost.instance?.applyLayout(newName)
                                }
                                rebuildLayoutList()
                            }
                        }
                    }
                )
            )
        }

        fun nameRow(name: String, isBuiltin: Boolean) {
            val isDefault = name == active
            // 卡片：名称行 + 操作行；操作不再挤在名称右侧，避免一排等宽按钮的压迫感
            val card = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundResource(R.drawable.bg_app_order_row)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = px(8) }
                setPadding(px(16), px(12), px(16), px(12))
            }

            val titleRow = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
            }
            titleRow.addView(TextView(ctx).apply {
                text = name
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 19f)
                setTextColor(getColor(R.color.foreground))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            })
            if (isDefault) titleRow.addView(tag("当前默认", true))
            else if (isBuiltin) titleRow.addView(tag("内置只读", false))
            card.addView(titleRow)

            val actions = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = px(10) }
            }
            if (!isDefault) {
                actions.addView(chip("设默认", R.drawable.ic_star) {
                    LayoutRepository.setActive(ctx, name)
                    PageHost.instance?.applyLayout(name)
                    Toast.makeText(ctx, "已设「$name」为默认布局", Toast.LENGTH_SHORT).show()
                    rebuildLayoutList()
                })
            }
            if (!isBuiltin) {
                actions.addView(chip("重命名", R.drawable.ic_pencil) { renameLayout(name) })
                actions.addView(chip("属性", R.drawable.ic_sliders) { showLayoutProps(name) })
            }
            actions.addView(chip("复制", R.drawable.ic_copy) { copyLayout(name) })
            if (!isBuiltin) {
                actions.addView(chip("删除", R.drawable.ic_trash) { deleteLayout(name) })
                // 设计器入口（主操作）：先切到该布局，再以设计模式拉起桌面
                actions.addView(chip("设计器", R.drawable.ic_frame, accent = true) {
                    if (name != LayoutRepository.activeName(ctx)) {
                        PageHost.instance?.applyLayout(name)
                    }
                    ctx.startActivity(
                        android.content.Intent(ctx, LauncherActivity::class.java)
                            .putExtra(LauncherActivity.EXTRA_DESIGNER, true)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                    )
                })
            }
            card.addView(actions)
            container.addView(card)
        }

        for (name in names) nameRow(name, LayoutRepository.isBuiltIn(name))
    }

    /** 单布局属性：控件间距 + 屏幕边距（保存并应用）。
     *  状态栏已改为桌面自绘的固定顶栏，不再提供"隐藏状态栏"开关。 */
    private fun showLayoutProps(name: String) {
        val ctx = this
        val sw = resources.displayMetrics.widthPixels
        val sh = resources.displayMetrics.heightPixels
        val page = LayoutRepository.load(ctx, name, sw, sh)?.page

        val box = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(px(24), px(8), px(24), 0)
        }

        fun sliderRow(label: String, value: Int, onApply: (Int) -> Unit): android.view.View {
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                setPadding(0, px(10), 0, 0)
            }
            row.addView(TextView(ctx).apply {
                text = label
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f)
                setTextColor(getColor(R.color.foreground))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            // 实时数值显示（px）：辅助信息走 secondary（与 item_seek_row 的 seek_value 同层级）
            val valueText = TextView(ctx).apply {
                text = "${value}px"
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 15f)
                setTextColor(getColor(R.color.foreground_secondary))
                setPadding(0, 0, px(8), 0)
            }
            row.addView(valueText)
            row.addView(SeekBar(ctx).apply {
                max = 50
                progress = value
                layoutParams = LinearLayout.LayoutParams(px(280),
                    LinearLayout.LayoutParams.WRAP_CONTENT)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                        valueText.text = "${p}px"
                    }
                    override fun onStartTrackingTouch(sb: SeekBar) {}
                    override fun onStopTrackingTouch(sb: SeekBar) = onApply(sb.progress)
                })
            })
            return row
        }

        fun savePage(transform: (HomeLayout) -> HomeLayout) {
            val src = LayoutRepository.load(ctx, name, sw, sh)?.page ?: return
            LayoutRepository.save(ctx, NamedLayout(name, transform(src)))
            // 修改的是激活布局 → 实时应用桌面
            if (LayoutRepository.activeName(ctx) == name) {
                PageHost.instance?.applyLayout(name)
            }
        }

        // 经典布局只读：间距/边距不允许设置，仅可复制后编辑
        if (!LayoutRepository.isBuiltIn(name)) {
            box.addView(sliderRow("控件间距", page?.gap ?: HomeLayout.DEFAULT_GAP) { v ->
                savePage { it.copy(gap = v) }
            })
            box.addView(sliderRow("屏幕边距", page?.margin ?: 0) { v ->
                savePage { it.copy(margin = v) }
            })
        }

        compactDialog(
            "布局属性 - $name",
            box,
            listOf(
                "取消" to { },
                "确定" to { savePage { it } }
            )
        )
    }

    // ── 紧凑对话框共享骨架 ───────────────────────────

    /** 紧凑标题行（14px 字、18/9/18/3 内边距），替代系统 AlertDialog 大标题 */
    private fun dialogTitle(text: String): TextView = CompactDialog.title(this, text)

    /** 紧凑正文（15px 字），替代系统 AlertDialog 大正文 */
    private fun message(text: String): TextView = CompactDialog.message(this, text)

    /** 通用按钮（复用 ThemeButton 样式）：用于对话框 取消/确认/删除 等 */
    private fun dialogButton(text: String, onClick: () -> Unit): Button =
        CompactDialog.button(this, text, onClick)

    /**
     * 紧凑对话框骨架：14px 标题 + 内容 + 底部按钮行（按钮从右往左：取消在前），
     * 替代系统 AlertDialog 的 sp 大标题/大正文；点空白关闭（不触发按钮）。
     */
    private fun compactDialog(title: String, content: View, buttons: List<Pair<String, () -> Unit>>) {
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(dialogTitle(title))
        root.addView(content)
        var dlg: AlertDialog? = null
        val rowItems = buttons.map { (label, action) ->
            CompactDialog.button(this, label) { dlg?.dismiss(); action() } as View
        }.toTypedArray()
        root.addView(CompactDialog.buttonRow(this, *rowItems))
        dlg = AlertDialog.Builder(this).setView(root).create()
        CompactDialog.showAndSize(dlg, 0.5f)
    }

    /** dp→px */
    private fun px(v: Int): Int = Ui.dp(this, v)

    // ── 应用选项卡（抽屉排序与隐藏 + 全部应用外观） ──────────────────────

    /** 应用选项卡行模型（tag / 显示名 / 图标） */
    private data class OrderRow(val tag: String, val label: String, val icon: android.graphics.drawable.Drawable?)

    /** 全部可启动应用入口（IO 线程预载，默认"用户优先+字典序"） */
    private var mAppEntries: List<android.content.pm.ResolveInfo> = emptyList()

    /** 抽屉项顺序（tag 全集：功能项/分屏/应用；含隐藏项，隐藏仅决定显示与否） */
    private val mAppOrder: ArrayList<String> = ArrayList()

    /** 抽屉隐藏应用集合 */
    private val mAppHidden: LinkedHashSet<String> = LinkedHashSet()

    /** IO 线程预载应用列表后合并已保存顺序，再渲染行 */
    private fun bindAppsTab() {
        mAppHidden.clear()
        mAppHidden.addAll(Store.drawerHidden(this))
        mAppOrder.clear()
        mAppOrder.addAll(Store.drawerOrder(this))
        SharedExecutor.io().execute {
            val entries = AppQuery.launcherEntriesSorted(this)
            // 预热 icon 缓存，主线程渲染行时不做 binder 调用
            for (ri in entries) Store.normalizedIcon(this, AppQuery.appId(ri))
            runOnUiThread {
                if (isDestroyed || isFinishing) return@runOnUiThread
                mAppEntries = entries
                rebuildAppsPanel()
            }
        }
    }

    /** 与 DrawerAdapter 构造顺序一致的默认行序（功能项 → 分屏 → 应用） */
    private fun buildDefaultRows(): List<OrderRow> {
        val rows = ArrayList<OrderRow>()
        val names = listOf("桌面设置", "回家", "公司", "清理", "分屏", "返回主页", "重启桌面")
        val tags = listOf(
            DrawerAdapter.TAG_SETTINGS, DrawerAdapter.TAG_HOME, DrawerAdapter.TAG_COMPANY,
            DrawerAdapter.TAG_CLEAN, DrawerAdapter.TAG_SPLIT_NEW, DrawerAdapter.TAG_GOHOME,
            DrawerAdapter.TAG_RESTART
        )
        val features = listOf(
            MapFeature.SETTINGS, MapFeature.HOME, MapFeature.COMPANY,
            MapFeature.CLEAN, MapFeature.SPLIT, MapFeature.GOHOME, MapFeature.RESTART
        )
        for (i in tags.indices) rows.add(OrderRow(tags[i], names[i], MapFeature.icon(this, features[i])))
        // 已保存布局（与 DrawerAdapter 同序：内置 + 用户），参与应用排序
        for (name in LayoutRepository.listNames(this)) {
            rows.add(OrderRow(
                "${DrawerAdapter.LAYOUT_PREFIX}$name",
                name,
                Store.normalizedGlyphIcon(this, R.drawable.ic_layout)
            ))
        }
        val splits = SplitRepository.load(this)
        for (pair in splits) {
            rows.add(OrderRow(
                "${DrawerAdapter.SPLIT_PREFIX}${pair.id}",
                "${Store.label(this, pair.left)}|${Store.label(this, pair.right)}",
                Store.normalizedSplitIcon(this, pair.left, pair.right)
            ))
        }
        for (ri in mAppEntries) {
            val id = AppQuery.appId(ri)
            rows.add(OrderRow(id, Store.label(this, id), Store.normalizedIcon(this, id)))
        }
        return rows
    }

    private fun rebuildAppsPanel() {
        val container = findViewById<LinearLayout>(R.id.box_apps) ?: return
        val defaults = buildDefaultRows()
        val byTag = HashMap<String, OrderRow>(defaults.size * 2)
        for (r in defaults) byTag[r.tag] = r
        val merged = ArrayList<OrderRow>(defaults.size)
        val seen = HashSet<String>()
        for (tag in mAppOrder) {
            byTag[tag]?.let { if (seen.add(tag)) merged.add(it) }
        }
        for (r in defaults) if (seen.add(r.tag)) merged.add(r)
        mAppOrder.clear()
        mAppOrder.addAll(merged.map { it.tag })

        container.removeAllViews()
        for ((idx, row) in merged.withIndex()) {
            val v = layoutInflater.inflate(R.layout.item_app_order_row, container, false)
            v.findViewById<android.widget.ImageView>(R.id.app_icon).setImageDrawable(row.icon)
            v.findViewById<TextView>(R.id.app_label).text = row.label
            val check = v.findViewById<CheckBox>(R.id.item_check)
            check.setOnCheckedChangeListener(null)
            check.isChecked = row.tag in mAppHidden
            check.setOnCheckedChangeListener { _, checked ->
                if (checked) mAppHidden.add(row.tag) else mAppHidden.remove(row.tag)
                Store.saveDrawerHidden(this@SettingsActivity, mAppHidden)
            }
            v.findViewById<View>(R.id.btn_move_up).setOnClickListener {
                if (idx > 0) {
                    val tag = mAppOrder.removeAt(idx)
                    mAppOrder.add(idx - 1, tag)
                    Store.saveDrawerOrder(this@SettingsActivity, mAppOrder)
                    rebuildAppsPanel()
                }
            }
            v.findViewById<View>(R.id.btn_move_down).setOnClickListener {
                if (idx < mAppOrder.size - 1) {
                    val tag = mAppOrder.removeAt(idx)
                    mAppOrder.add(idx + 1, tag)
                    Store.saveDrawerOrder(this@SettingsActivity, mAppOrder)
                    rebuildAppsPanel()
                }
            }
            container.addView(v)
        }
    }

    private fun bindDrawerLooks() {
        val box = findViewById<LinearLayout>(R.id.box_drawer_seeks)
        box.removeAllViews()
        bindSeek(box, "窗口宽度", KEY_DRAWER_WIDTH_PCT, 75, 50, 95, unit = "%")
        bindSeek(box, "窗口高度", KEY_DRAWER_HEIGHT_PCT, 75, 50, 95, unit = "%")
        bindSeek(box, "图标大小", KEY_DRAWER_ICON_SIZE, 64, 50, 250)
        bindSeek(box, "间距", KEY_DRAWER_ICON_GAP, 8, 0, 40)
        bindFontSeek(box, "字体大小", KEY_DRAWER_LABEL_SIZE, 17)
    }

    private fun prefs(): SharedPreferences = Prefs.of(this)

    private fun bindCheck(viewId: Int, key: String, def: Boolean = true) {
        val cb = findViewById<CheckBox>(viewId)
        cb.isChecked = prefs().getBoolean(key, def)
        cb.setOnCheckedChangeListener { _, isChecked ->
            prefs().edit().putBoolean(key, isChecked).apply()
        }
    }

    /** 滑条行（SeekBar）：范围 [min,max] 步进 step，拖动即写 SP，右侧实时显示当前值 */
    private fun bindSeek(box: LinearLayout, name: String, key: String, def: Int, min: Int, max: Int, unit: String = "px", step: Int = 1) {
        val row = LayoutInflater.from(this).inflate(R.layout.item_seek_row, box, false)
        row.findViewById<TextView>(R.id.seek_name).text = name
        val valTv = row.findViewById<TextView>(R.id.seek_value)
        val bar = row.findViewById<SeekBar>(R.id.seek_bar)
        val cur = prefs().getInt(key, def).coerceIn(min, max)
        bar.max = (max - min) / step
        bar.progress = (cur - min) / step
        valTv.text = "$cur$unit"
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val v = min + progress * step
                valTv.text = "$v$unit"
                prefs().edit().putInt(key, v).apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        box.addView(row)
    }

    /**
     * 字体滑条行（SeekBar）：字体范围 [10,50]（车速卡 [10,150]），
     * 拖动即写 SP，右侧实时显示当前值。
     */
    private fun bindFontSeek(box: LinearLayout, name: String, key: String, def: Int) {
        val max = if (key in FONT_RANGE_SMALL) 150 else 50
        // 与普通滑条共用同一布局（样式逐字节相同，唯一差异 max 在运行时设置，故无需独立布局）
        val row = LayoutInflater.from(this).inflate(R.layout.item_seek_row, box, false)
        row.findViewById<TextView>(R.id.seek_name).text = name
        val valTv = row.findViewById<TextView>(R.id.seek_value)
        val bar = row.findViewById<SeekBar>(R.id.seek_bar)
        val cur = prefs().getInt(key, def).coerceIn(10, max)
        bar.max = max - 10
        bar.progress = cur - 10
        valTv.text = "${cur}px"
        bar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                if (!fromUser) return
                val v = progress + 10
                valTv.text = "${v}px"
                prefs().edit().putInt(key, v).apply()
            }
            override fun onStartTrackingTouch(sb: SeekBar) {}
            override fun onStopTrackingTouch(sb: SeekBar) {}
        })
        box.addView(row)
    }

    // 颜色设置页已移除：主题色改由 values/colors.xml + values-night/colors.xml 自动切换

    /**
     * 主题模式三选（AUTO/日/夜，util/ThemeMode）：写入 SP 后 recreate 让设置页自身
     * 按新模式重解析 -night 资源；桌面在返回时经 restartLauncher 重建生效。
     * 选中项显示对勾图标并禁用（与布局行"设默认"同款反馈，图标为自绘矢量）。
     */
    private fun bindThemeMode() {
        val labels = mapOf(
            ThemeMode.MODE_AUTO to "AUTO",
            ThemeMode.MODE_DAY to "日",
            ThemeMode.MODE_NIGHT to "夜"
        )
        val views = mapOf(
            ThemeMode.MODE_AUTO to findViewById<TextView>(R.id.btn_theme_auto),
            ThemeMode.MODE_DAY to findViewById<TextView>(R.id.btn_theme_day),
            ThemeMode.MODE_NIGHT to findViewById<TextView>(R.id.btn_theme_night)
        )
        fun refresh() {
            val cur = prefs().getInt(KEY_THEME_MODE, ThemeMode.MODE_AUTO)
            val selectedBg = getDrawable(R.drawable.bg_segment_selected)
            for ((mode, tv) in views) {
                val selected = mode == cur
                tv.text = labels[mode]
                tv.background = if (selected) selectedBg else null
                tv.setTextColor(getColor(if (selected) R.color.accent else R.color.foreground_secondary))
                tv.paint.isFakeBoldText = selected
                tv.setOnClickListener {
                    if (prefs().getInt(KEY_THEME_MODE, ThemeMode.MODE_AUTO) == mode) return@setOnClickListener
                    prefs().edit().putInt(KEY_THEME_MODE, mode).apply()
                    recreate()
                }
            }
        }
        refresh()
    }

    private fun bindGeneralTab() {
        bindCheck(R.id.cb_home_direct_drawer, KEY_HOME_DIRECT_APP_DRAWER)
        bindThemeMode()
        rebuildStatusRows()
        val box = findViewById<LinearLayout>(R.id.box_general_seeks)
        // 默认 250：与 VdWidget.startDelayMs / MapPipHost.launchDelayMs 的读取方缺省一致
        bindSeek(box, "桌面拉起延迟", KEY_PIP_START_DELAY, 250, 0, 1000, unit = "毫秒", step = 10)
        bindSeek(box, "VD拉起延迟", KEY_VD_LAUNCH_DELAY, 250, 0, 1000, unit = "毫秒", step = 10)
        mTvUpdateStatus = findViewById(R.id.tv_update_status)
        findViewById<TextView>(R.id.tv_version_info).text = buildVersionInfo()
        val btn = findViewById<Button>(R.id.btn_check_update)
        val updater = UpdateChecker(this, object : UpdateChecker.Listener {
            override fun onUpdateStart() {
                mTvUpdateStatus?.text = "正在检查更新…"
            }
            override fun onUpdateFound(info: UpdateChecker.UpdateInfo) {
                mTvUpdateStatus?.text = "发现新版本 v${info.versionName} (code=${info.versionCode})，等待确认"
                try {
                    compactDialog(
                        "发现新版本 v${info.versionName}",
                        message("是否立即下载并安装？"),
                        listOf(
                            "稍后" to { mTvUpdateStatus?.text = "已取消，可重新检查更新" },
                            "立即更新" to {
                                mTvUpdateStatus?.text = "开始下载…"
                                mUpdater?.confirmUpdate()
                            }
                        )
                    )
                } catch (e: Exception) {
                    mTvUpdateStatus?.text = "弹窗失败：${e.message}"
                }
            }
            override fun onUpToDate() {
                mTvUpdateStatus?.text = "已是最新版本"
            }
            override fun onProgress(percent: Int) {
                mTvUpdateStatus?.text = "下载中 $percent%"
            }
            override fun onError(message: String) {
                mTvUpdateStatus?.text = message
            }
        })
        mUpdater = updater
        btn.setOnClickListener { updater.checkManually() }
    }

    // ── 状态栏内容管理（显隐 + 右侧信息顺序） ─────────────────

    /** 当前右侧项目顺序（补齐新键、过滤未知键） */
    private fun statusOrder(): MutableList<String> {
        val saved = prefs().getString(SystemStatusBar.KEY_ORDER, SystemStatusBar.DEFAULT_ORDER)
            ?: SystemStatusBar.DEFAULT_ORDER
        val out = saved.split(",").map { it.trim() }
            .filter { it in SystemStatusBar.ORDERABLE }.toMutableList()
        for (k in SystemStatusBar.ORDERABLE) if (k !in out) out.add(k)
        return out
    }

    private fun saveStatusOrder(order: List<String>) {
        prefs().edit()
            .putString(SystemStatusBar.KEY_ORDER, order.joinToString(","))
            .apply()
    }

    /** 重建状态栏内容列表：日期固定左侧（仅显隐），其余可勾选 + 上下移 */
    private fun rebuildStatusRows() {
        val box = findViewById<LinearLayout>(R.id.box_status_items) ?: return
        box.removeAllViews()
        box.addView(statusRow(SystemStatusBar.ITEM_DATE, index = -1, order = null))
        val order = statusOrder()
        for ((index, key) in order.withIndex()) {
            box.addView(statusRow(key, index = index, order = order))
        }
    }

    /**
     * 单行：上移/下移 + 图标 + 名称 + 显示勾选。
     * @param index 右侧顺序下标；-1 表示固定项（日期），箭头占位但不响应
     */
    private fun statusRow(key: String, index: Int, order: MutableList<String>?): View {
        val box = findViewById<LinearLayout>(R.id.box_status_items)
        val v = layoutInflater.inflate(R.layout.item_status_item, box, false)
        val iconRes = SystemStatusBar.ICONS[key] ?: R.drawable.ic_gear
        val icon = v.findViewById<android.widget.ImageView>(R.id.item_icon)
        icon.setImageResource(iconRes)
        val label = v.findViewById<TextView>(R.id.item_label)
        label.text = SystemStatusBar.LABELS[key] ?: key
        v.findViewById<TextView>(R.id.visibility_label).text = "显示"

        val check = v.findViewById<CheckBox>(R.id.item_check)
        check.setOnCheckedChangeListener(null)
        check.isChecked = prefs().getBoolean(SystemStatusBar.KEY_SHOW_PREFIX + key, true)

        // 未勾选的行整体降透明，一眼区分「不显示」
        val applyDim = {
            val a = if (check.isChecked) 1f else 0.45f
            icon.alpha = a
            label.alpha = a
        }
        applyDim()
        check.setOnCheckedChangeListener { _, checked ->
            prefs().edit()
                .putBoolean(SystemStatusBar.KEY_SHOW_PREFIX + key, checked)
                .apply()
            applyDim()
        }
        // 整行点击 = 切换显隐（点箭头不触发）
        v.setOnClickListener { check.isChecked = !check.isChecked }

        val up = v.findViewById<View>(R.id.btn_move_up)
        val down = v.findViewById<View>(R.id.btn_move_down)
        if (index < 0 || order == null) {
            // 固定项：日期始终在时钟旁，不参与排序（占位保留，保证图标纵向对齐）
            up.visibility = View.INVISIBLE
            down.visibility = View.INVISIBLE
        } else {
            val canUp = index > 0
            val canDown = index < order.size - 1
            up.alpha = if (canUp) 1f else 0.3f
            down.alpha = if (canDown) 1f else 0.3f
            up.setOnClickListener {
                if (!canUp) return@setOnClickListener
                order.add(index - 1, order.removeAt(index))
                saveStatusOrder(order)
                rebuildStatusRows()
            }
            down.setOnClickListener {
                if (!canDown) return@setOnClickListener
                order.add(index + 1, order.removeAt(index))
                saveStatusOrder(order)
                rebuildStatusRows()
            }
        }
        return v
    }

    /**
     * 构造"当前版本"信息字符串（用于通用 tab 版本行 TextView，与"检查更新"按钮同行）。
     * 内容：versionName（来自 packageInfo）+ 构建时间（北京时间，从 BuildConfig.BUILD_TIME_EPOCH 读）。
     */
    private fun buildVersionInfo(): String {
        val vn = try {
            packageManager.getPackageInfo(packageName, 0).versionName ?: "?"
        } catch (_: Exception) {
            "?"
        }
        val buildEpoch = BuildConfig.BUILD_TIME_EPOCH
        val cstFmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("Asia/Shanghai")
        }
        val buildTimeCst = cstFmt.format(Date(buildEpoch * 1000L))
        return "当前版本：v$vn  构建：$buildTimeCst"
    }
}
