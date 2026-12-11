package com.android.launcher37.home

import com.android.launcher37.R
import com.android.launcher37.SettingsActivity
import com.android.launcher37.drawer.CpuSampler
import com.android.launcher37.drawer.DrawerStats
import com.android.launcher37.navi.AmapNaviListener
import com.android.launcher37.navi.NaviMini
import com.android.launcher37.navi.NaviTextClient
import com.android.launcher37.navi.SpeedClient
import com.android.launcher37.navi.SpeedSource
import com.android.launcher37.util.MainThread
import com.android.launcher37.util.Prefs
import com.android.launcher37.util.SharedExecutor
import com.android.launcher37.util.ThemeMode

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import android.util.AttributeSet
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 自绘系统顶栏（固定 40px，替代系统状态栏）。
 *
 * 结构：时钟（左侧固定） + 日期（可显隐） + 可配置信息组（右对齐） + 设置入口。
 * 可配置项（顺序与显隐存 [Prefs]）：
 * `conn`（WiFi / 蓝牙 / 信号 / 热点，纯图标）、`speed`（车速）、`cpu`、`temp`、`mem`。
 * 分组之间按类别自动插入分隔线；组内顺序可调，设置页「状态栏内容」维护。
 *
 * 可读性：字号 15px、图标 18px，前景色用主/次文字色（不用三级色），
 * 满足车机强光下的对比度要求；连接态图标仅用透明度表达开关/信号弱。
 *
 * 刷新策略：时钟对齐分钟；连接态与占用 3s；车速走 [SpeedSource] 回调（零轮询），
 * IPC 未就绪时用高德广播车速兜底。
 */
class SystemStatusBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs), SpeedClient.Listener, NaviMini.Listener, WeatherClient.Listener {

    /** 顶栏条目：图标 + 可选文字（连接图标无文字） */
    private class Item(val icon: ImageView, val text: TextView?)

    private var tvClock: TextView? = null
    private var tvDate: TextView? = null
    private var itemsRow: LinearLayout? = null
    private var btnDrawer: View? = null
    private var tvWeather: TextView? = null

    /** 「全部应用」抽屉入口点击（由 LauncherActivity 注入，打开 AppDrawer） */
    var onDrawerClick: (() -> Unit)? = null

    // ── 导航摘要（转向 + 距离 + 灯态）────────────────────
    private var naviChip: LinearLayout? = null
    private var naviIcon: ImageView? = null
    private var naviDist: TextView? = null
    private var naviDot: View? = null
    private var naviSec: TextView? = null

    /** 取色上下文：按主题模式包一层夜位，避免 Activity 资源漂移时读到反向配色 */
    private var themed: Context = context

    private val items = LinkedHashMap<String, Item>()
    private val prefs = Prefs.of(context)

    /** 本顶栏独立的 CPU 采样基点（避免与抽屉统计互相重置增量区间） */
    private val cpuSampler = CpuSampler()

    private val handler = MainThread.handler
    private var lastConnCheck = 0L
    private var lastSysCheck = 0L
    private var lastClockText: String? = null
    private var lastDateText: String? = null

    /** 最近一次装配时的配置指纹（顺序 + 显隐），用于设置页返回后按需重建 */
    private var configSig: String? = null

    /** 最近一次 GPS 车速（km/h，-1 = 无数据） */
    private var lastSpeed = -1

    /** IPC 车速是否已就绪：未就绪时用车机导航广播的 CUR_SPEED 兜底 */
    private var hasIpcSpeed = false

    private val ticker = object : Runnable {
        override fun run() {
            refreshClock()
            val now = System.currentTimeMillis()
            if (now - lastConnCheck >= CONN_INTERVAL_MS) {
                lastConnCheck = now
                refreshConnection()
            }
            if (now - lastSysCheck >= SYS_INTERVAL_MS) {
                lastSysCheck = now
                refreshSystemAsync()
            }
            handler.postDelayed(this, nextMinuteDelay())
        }
    }

    init {
        inflate(context, R.layout.view_system_bar, this)
        tvClock = findViewById(R.id.sb_clock)
        tvDate = findViewById(R.id.sb_date)
        itemsRow = findViewById(R.id.sb_items)
        btnDrawer = findViewById(R.id.btn_app_drawer)
        btnDrawer?.setOnClickListener { onDrawerClick?.invoke() }
        // 设置入口从右下角齿轮挪到「长按开始按钮」，底栏右侧只保留时间
        btnDrawer?.setOnLongClickListener {
            try {
                context.startActivity(
                    Intent(context, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
            }
            true
        }
        // 设置入口从齿轮挪到「长按开始按钮」：底栏右侧只留时间，视觉更干净
        btnDrawer?.setOnLongClickListener {
            try {
                context.startActivity(
                    Intent(context, SettingsActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
            }
            true
        }
        themed = ThemeMode.wrap(context)
        buildItems()
        applyTheme()
        refreshClock()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastConnCheck = 0L
        lastSysCheck = 0L
        SpeedSource.addListener(this)
        NaviMini.addListener(this)
        WeatherClient.addListener(this)
        start()
    }

    override fun onDetachedFromWindow() {
        stop()
        NaviMini.removeListener(this)
        WeatherClient.removeListener(this)
        SpeedSource.removeListener(this)
        super.onDetachedFromWindow()
    }

    fun start() {
        handler.removeCallbacks(ticker)
        refreshClock()
        refreshConnection()
        handler.post(ticker)
    }

    fun stop() {
        handler.removeCallbacks(ticker)
    }

    /**
     * 设置页改动「状态栏内容」后重建条目（顺序 / 显隐）。
     * 仅在配置真的变化时重建，避免每次回到桌面都闪一下默认值；重建后立即回填数值。
     */
    fun applyConfig() {
        if (!isAttachedToWindow) return
        val sig = configSignature()
        if (sig == configSig) return
        configSig = sig
        themed = ThemeMode.wrap(context)
        buildItems()
        applyTheme()
        lastConnCheck = 0L
        lastSysCheck = 0L
        refreshConnection()
        refreshSystemAsync()
    }

    private fun configSignature(): String =
        readOrder().joinToString(",") +
            "|" + ORDERABLE.joinToString(",") { if (show(it)) "1" else "0" } +
            "|" + if (show(ITEM_DATE)) "1" else "0"

    /**
     * 顶栏内容显隐：设计模式下工具栏占用这条 40px 带，隐藏内容只保留条底，
     * 避免与工具栏文字互相叠压。
     */
    fun setChromeVisible(visible: Boolean) {
        val v = if (visible) View.VISIBLE else View.INVISIBLE
        btnDrawer?.visibility = v
        tvClock?.visibility = v
        tvDate?.visibility = v
        itemsRow?.visibility = v
    }

    // ── 车速回调（共享 SpeedSource） ────────────────────

    override fun onSpeedChanged(kmh: Int) {
        hasIpcSpeed = true
        lastSpeed = if (kmh < 0) 0 else kmh
        setItemText("speed", "${lastSpeed}km/h")
        setSpeedVisible(true)
    }

    override fun onAccOff() {
        lastSpeed = 0
        setItemText("speed", "0km/h")
        setSpeedVisible(true)
    }

    // ── 条目装配（按设置页配置的顺序 / 显隐） ─────────────

    private fun buildItems() {
        val row = itemsRow ?: return
        row.removeAllViews()
        items.clear()
        tvDate?.visibility = if (show(ITEM_DATE)) View.VISIBLE else View.GONE

        // 先按分组收集（conn / speed / sys），再统一装配：
        // 这样「车速无数据被隐藏」时不会把两个分隔线挤在一起（出现 | |）
        val groups = ArrayList<Pair<String, MutableList<View>>>()
        fun bucket(category: String): MutableList<View> {
            val last = groups.lastOrNull()
            if (last != null && last.first == category) return last.second
            val list = mutableListOf<View>()
            groups.add(category to list)
            return list
        }

        for (key in readOrder()) {
            if (!show(key)) continue
            when (key) {
                ITEM_NAVI -> Unit // 导航摘要固定在最前，装配阶段单独处理（见下）
                ITEM_CONN -> {
                    // 连接态只保留图标：开/关与信号强弱用透明度表达
                    val b = bucket(categoryOf(key))
                    // 连接图标组内更紧凑（10px），与相邻数值组靠 18px 拉开层次
                    b += addItem("wifi", R.drawable.ic_wifi_off, withText = false, endMarginPx = 10)
                    b += addItem("bluetooth", R.drawable.ic_bluetooth, withText = false, endMarginPx = 10)
                    b += addItem("signal", R.drawable.ic_signal_4, withText = false, endMarginPx = 10)
                    b += addItem("hotspot", R.drawable.ic_hotspot, withText = false, endMarginPx = 10)
                }
                ITEM_SPEED -> {
                    val chip = addItem("speed", R.drawable.ic_speed, withText = true)
                    // 无数据时整项不占位（GONE 的组在下方装配时会被跳过）
                    chip.visibility = if (hasSpeedData()) View.VISIBLE else View.GONE
                    bucket(categoryOf(key)) += chip
                }
                ITEM_WEATHER -> {
                    val chip = addItem("weather", R.drawable.ic_temp, withText = true)
                    tvWeather = items["weather"]?.text
                    chip.visibility = if (WeatherClient.current.valid) View.VISIBLE else View.GONE
                    bucket(categoryOf(key)) += chip
                    renderWeather(WeatherClient.current)
                }
                ITEM_CPU -> bucket(categoryOf(key)) += addItem("cpu", R.drawable.ic_cpu, withText = true)
                ITEM_TEMP -> bucket(categoryOf(key)) += addItem("temp", R.drawable.ic_temp, withText = true)
                ITEM_MEM -> bucket(categoryOf(key)) += addItem("mem", R.drawable.ic_mem, withText = true)
            }
        }

        // 导航摘要固定排在信息组最前（紧跟日期），不参与分组排序：
        // 它是一条会随导航状态出现/消失的复合信息，自带尾部分隔线，隐藏时整体不占位。
        // 导航摘要固定在信息组最前（紧跟日期）；分隔线已全部去掉，靠间距分组
        if (show(ITEM_NAVI)) {
            row.addView(buildNaviChip())
        }

        for (g in groups) {
            for (v in g.second) {
                // 天气项常驻（GONE 零占位），保证异步拿到数据后能直接显示
                if (v.visibility == View.VISIBLE || v === tvWeather?.parent) row.addView(v)
            }
        }
        configSig = configSignature()
    }

    // ── 导航摘要（转向 + 距离 + 路口灯态） ──────────────

    /**
     * 构建导航摘要：`[转向图标] 500m  ● 24s |`
     *
     * 结构常驻（GONE 时零占位），尾部分隔线随整块一起显隐，
     * 这样导航开始/结束时状态栏不会突然多出或残留一根分隔线。
     */
    private fun buildNaviChip(): LinearLayout {
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, px(34)
            ).apply { marginEnd = px(18) }
        }
        naviIcon = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(px(26), px(26))
            scaleType = ImageView.ScaleType.FIT_CENTER
            visibility = View.GONE
        }
        naviDist = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 24f)
            includeFontPadding = false
            maxLines = 1
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = px(5) }
        }
        naviDot = View(context).apply {
            layoutParams = LinearLayout.LayoutParams(px(8), px(8)).apply { marginStart = px(9) }
            background = context.getDrawable(R.drawable.bg_traffic_dot)
            visibility = View.GONE
        }
        naviSec = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_PX, 22f)
            includeFontPadding = false
            maxLines = 1
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = px(5) }
        }
        root.addView(naviIcon)
        root.addView(naviDist)
        root.addView(naviDot)
        root.addView(naviSec)
        naviChip = root
        renderNavi(NaviMini.state)
        return root
    }

    private fun renderNavi(s: NaviMini.State) {
        val chip = naviChip ?: return
        val multi = s.lights.size > 1
        val hasLights = multi || s.lightCountdown >= 0 || s.remainLights >= 0
        if (!s.active && !hasLights) {
            chip.visibility = View.GONE
            return
        }
        chip.visibility = View.VISIBLE

        val iconRes = NaviTextClient.turnIconRes(s.icon)
        naviIcon?.apply {
            if (iconRes != 0) {
                visibility = View.VISIBLE
                setImageResource(iconRes)
                // 与其它状态栏图标同样用次级色：导航箭头本是白色位图，染成 foreground
                // 会在夜间变成刺眼的纯白、日间比别的图标更黑，视觉上不统一
                imageTintList = ColorStateList.valueOf(themed.getColor(R.color.foreground_secondary))
            } else {
                visibility = View.GONE
            }
        }
        naviDist?.apply {
            text = formatNaviDist(s.distMeters)
            setTextColor(themed.getColor(R.color.foreground))
        }

        if (multi) {
            // 多灯：`● 32s  ● 12s  ● 45s`，圆点作为字符分段着色（最多 3 个，超出加 "+N"）
            naviDot?.visibility = View.GONE
            naviSec?.apply {
                visibility = View.VISIBLE
                text = multiLights(s.lights)
            }
            return
        }
        if (hasLights) {
            val color = when {
                s.lightCountdown < 0 -> themed.getColor(R.color.foreground_tertiary)
                s.lightStatus == 1 -> themed.getColor(R.color.navi_light_red)
                s.lightStatus == 4 -> themed.getColor(R.color.navi_light_green)
                else -> themed.getColor(R.color.navi_light_yellow)
            }
            naviDot?.apply {
                visibility = View.VISIBLE
                backgroundTintList = ColorStateList.valueOf(color)
            }
            naviSec?.apply {
                visibility = View.VISIBLE
                text = if (s.lightCountdown >= 0) "${s.lightCountdown}s" else "${s.remainLights}灯"
                setTextColor(color)
            }
        } else {
            naviDot?.visibility = View.GONE
            naviSec?.visibility = View.GONE
        }
    }

    /** 多灯倒计时：分段着色的 `● Ns`，最多 3 个 + "+N" 溢出提示 */
    private fun multiLights(lights: List<NaviMini.State.Light>): CharSequence {
        val sb = android.text.SpannableStringBuilder()
        lights.take(3).forEachIndexed { i, l ->
            if (i > 0) sb.append("  ")
            val color = when (l.status) {
                1 -> themed.getColor(R.color.navi_light_red)
                4 -> themed.getColor(R.color.navi_light_green)
                else -> themed.getColor(R.color.navi_light_yellow)
            }
            val start = sb.length
            sb.append("● ${l.countdown}s")
            sb.setSpan(
                android.text.style.ForegroundColorSpan(color),
                start, sb.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        if (lights.size > 3) sb.append("  +${lights.size - 3}")
        return sb
    }

    private fun formatNaviDist(meters: Int): String = when {
        meters < 0 -> ""
        meters < 1000 -> "${meters}m"
        else -> String.format(Locale.getDefault(), "%.1fkm", meters / 1000f)
    }

    override fun onMiniState(state: NaviMini.State) {
        renderNavi(state)
    }

    override fun onWeather(w: WeatherClient.Weather) {
        android.util.Log.i("SystemStatusBar", "weather <- city=${w.city} temp=${w.tempC} code=${w.code}")
        renderWeather(w)
    }

    /** 天气条目：`☀ 26° 深圳`；没有数据时整项 GONE（不占位、不留空胶囊） */
    private fun renderWeather(w: WeatherClient.Weather) {
        val tv = tvWeather ?: return
        if (!w.valid) {
            (tv.parent as? View)?.visibility = View.GONE
            return
        }
        (tv.parent as? View)?.visibility = View.VISIBLE
        val temp = if (w.tempC != Int.MIN_VALUE) "${w.tempC}°" else ""
        val city = w.city?.takeIf { it.isNotBlank() } ?: ""
        tv.text = listOf(WeatherClient.symbol(w.code), temp, city)
            .filter { it.isNotBlank() }
            .joinToString(" ")
    }

    /** 车速是否有数据：IPC 就绪，或高德广播已给出当前车速 */
    private fun hasSpeedData(): Boolean =
        hasIpcSpeed || lastSpeed >= 0 ||
            AmapNaviListener.lastNaviInfo?.curSpeed != null ||
            AmapNaviListener.lastCruiseInfo?.curSpeed != null

    private fun addItem(key: String, iconRes: Int, withText: Boolean, endMarginPx: Int = 18): View {
        val icon = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(px(26), px(26))
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(iconRes)
            // 统一用 tintList：setImageResource 换图后仍保持着色，避免偶发「图标变全白」
            imageTintList = ColorStateList.valueOf(themed.getColor(R.color.foreground_secondary))
        }
        // 所有条目统一 24px 行高 + 垂直居中，图标与文字共用同一中线
        val chip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, px(34)
            ).apply { marginEnd = px(endMarginPx) }
            addView(icon)
        }
        var text: TextView? = null
        if (withText) {
            text = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f)
                includeFontPadding = false
                maxLines = 1
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = px(5) }
            }
            chip.addView(text)
        }
        items[key] = Item(icon, text)
        return chip
    }

    private fun show(key: String): Boolean = prefs.getBoolean(KEY_SHOW_PREFIX + key, true)

    /** 读取可配置项顺序（去重 + 补齐新键），仅保留已知项 */
    private fun readOrder(): List<String> {
        val known = ORDERABLE
        val saved = (prefs.getString(KEY_ORDER, DEFAULT_ORDER) ?: DEFAULT_ORDER)
            .split(",").map { it.trim() }.filter { it in known }
        val out = saved.toMutableList()
        for (k in known) if (k !in out) out.add(k)
        return out
    }

    private fun categoryOf(key: String): String = when (key) {
        ITEM_CONN -> "conn"
        ITEM_SPEED -> "speed"
        else -> "sys"
    }

    /** 日/夜切换：重取全部颜色（顶栏只在 uiMode 变化时调用） */
    fun applyTheme() {
        // 关键：先按「设置里的日/夜」重置取色上下文。
        // 首帧 merged configuration 会把 Activity 资源夜位改成系统值，此时 context.getColor
        // 会读到反向配色——日间模式出现白字就是这个原因。
        ThemeMode.reassert(context)
        themed = ThemeMode.wrap(context)
        // 导航摘要的文字/圆点是运行时着色，主题变更后需重绘一次
        renderNavi(NaviMini.state)
        tvClock?.setTextColor(themed.getColor(R.color.foreground))
        tvDate?.setTextColor(themed.getColor(R.color.foreground_secondary))
        val iconColor = themed.getColor(R.color.foreground_secondary)
        val textColor = themed.getColor(R.color.foreground)
        for ((_, item) in items) {
            item.icon.imageTintList = ColorStateList.valueOf(iconColor)
            item.text?.setTextColor(textColor)
        }
        lastClockText = null
        lastDateText = null
        refreshClock()
        refreshConnection()
    }

    // ── 数值刷新 ─────────────────────────────────────

    private fun refreshClock() {
        val now = Date()
        val clock = CLOCK_FMT.format(now)
        if (clock != lastClockText) {
            lastClockText = clock
            tvClock?.text = clock
        }
        val date = formatDate(now)
        if (date != lastDateText) {
            lastDateText = date
            tvDate?.text = date
        }
    }

    private fun formatDate(now: Date): String {
        val cal = Calendar.getInstance().apply { time = now }
        val weekday = WEEKDAYS[cal.get(Calendar.DAY_OF_WEEK) - 1]
        return "${cal.get(Calendar.MONTH) + 1}月${cal.get(Calendar.DAY_OF_MONTH)}日 $weekday"
    }

    private fun refreshConnection() {
        refreshWifi()
        refreshBluetooth()
        refreshSignal()
        refreshHotspot()
    }

    private fun refreshSystemAsync() {
        SharedExecutor.io().execute {
            val cpu = cpuSampler.percent()
            val temp = DrawerStats.readCpuTemp()
            val mem = DrawerStats.readMemPercent(context)
            // IPC 未就绪（没有 com.syu.ms）时用高德广播的当前车速兜底，保证有导航即有车速
            val amapSpeed = if (hasIpcSpeed) null
            else AmapNaviListener.lastNaviInfo?.curSpeed
                ?: AmapNaviListener.lastCruiseInfo?.curSpeed
            val cpuText = if (cpu >= 0) "$cpu%" else "--%"
            val tempText = if (temp >= 0) "$temp°C" else "--°C"
            val memText = if (mem >= 0) "$mem%" else "--%"
            handler.post {
                if (!isAttachedToWindow) return@post
                setItemText("cpu", cpuText)
                setItemText("temp", tempText)
                setItemText("mem", memText)
                if (!hasIpcSpeed && amapSpeed != null) {
                    setItemText("speed", "${amapSpeed}km/h")
                    setSpeedVisible(true)
                }
            }
        }
    }

    /** 车速条目显隐：无数据时不占位（避免顶栏出现孤零零的 --） */
    private fun setSpeedVisible(visible: Boolean) {
        val chip = items["speed"]?.icon?.parent as? View ?: return
        val target = if (visible) View.VISIBLE else View.GONE
        if (chip.visibility == target) return
        chip.visibility = target
        // 组内条目出现/消失会影响分组分隔线，重建一次并立刻回填数值（避免空文本一帧）
        handler.post {
            buildItems()
            lastSysCheck = 0L
            refreshSystemAsync()
        }
    }

    private fun setItemText(key: String, value: String) {
        val tv = items[key]?.text ?: return
        if (tv.text.toString() != value) tv.text = value
    }

    private fun refreshWifi() {
        val level = wifiLevel()
        val item = items["wifi"] ?: return
        item.icon.setImageResource(
            when (level) {
                4 -> R.drawable.ic_wifi_4
                3 -> R.drawable.ic_wifi_3
                2 -> R.drawable.ic_wifi_2
                1 -> R.drawable.ic_wifi_1
                else -> R.drawable.ic_wifi_off
            }
        )
        item.icon.alpha = if (level > 0) 1f else 0.45f
        item.icon.contentDescription = if (level > 0) "WiFi 信号 $level 格" else "WiFi 未连接"
    }

    private fun refreshBluetooth() {
        val item = items["bluetooth"] ?: return
        val on = readBtOn()
        item.icon.alpha = if (on == true) 1f else 0.4f
        item.icon.contentDescription = when (on) {
            true -> "蓝牙 开"
            false -> "蓝牙 关"
            null -> "蓝牙 不可用"
        }
    }

    private fun refreshSignal() {
        val item = items["signal"] ?: return
        val level = signalLevel()
        item.icon.setImageResource(
            when (level) {
                1 -> R.drawable.ic_signal_1
                2 -> R.drawable.ic_signal_2
                3 -> R.drawable.ic_signal_3
                else -> R.drawable.ic_signal_4
            }
        )
        item.icon.alpha = if (level > 0) 1f else 0.4f
        item.icon.contentDescription = "移动信号 $level 格 ${readNetworkTypeText()}"
    }

    private fun refreshHotspot() {
        val item = items["hotspot"] ?: return
        val on = readHotspotOn()
        item.icon.alpha = if (on == true) 1f else 0.4f
        item.icon.contentDescription = when (on) {
            true -> "热点 开"
            false -> "热点 关"
            null -> "热点 不可用"
        }
    }

    // ── 连接状态读取（system uid 授权；失败降级为不可用） ─────────

    /** WiFi 强度 0..4（RSSI 映射），未连接 = 0 */
    private fun wifiLevel(): Int {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return 0
        val network = cm.activeNetwork ?: return 0
        val caps = cm.getNetworkCapabilities(network) ?: return 0
        if (!caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) return 0
        val rssi = try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
            wm.connectionInfo?.rssi ?: -100
        } catch (_: Exception) {
            -60
        }
        return when {
            rssi >= -55 -> 4
            rssi >= -67 -> 3
            rssi >= -78 -> 2
            rssi >= -90 -> 1
            else -> 0
        }
    }

    private fun readBtOn(): Boolean? {
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter ?: return null
        return try {
            adapter.isEnabled
        } catch (_: Exception) {
            null
        }
    }

    /** 移动信号格数 0..4（无服务时为 0，图标降透明度） */
    private fun signalLevel(): Int {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            ?: return 0
        return try {
            (tm.signalStrength?.level ?: 0).coerceIn(0, 4)
        } catch (_: Exception) {
            0
        }
    }

    /** 数据网络类型：5G / 4G / 3G / 2G / 无卡（仅用于无障碍描述，不在顶栏显示文字） */
    private fun readNetworkTypeText(): String {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            ?: return ""
        val simReady = try {
            tm.simState == TelephonyManager.SIM_STATE_READY
        } catch (_: Exception) {
            false
        }
        if (!simReady) return "无卡"
        val type = try {
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.N) {
                tm.dataNetworkType
            } else {
                @Suppress("DEPRECATION")
                tm.networkType
            }
        } catch (_: Exception) {
            return ""
        }
        return when (type) {
            TelephonyManager.NETWORK_TYPE_NR -> "5G"
            TelephonyManager.NETWORK_TYPE_LTE -> "4G"
            TelephonyManager.NETWORK_TYPE_HSPAP,
            TelephonyManager.NETWORK_TYPE_HSDPA,
            TelephonyManager.NETWORK_TYPE_HSUPA,
            TelephonyManager.NETWORK_TYPE_HSPA,
            TelephonyManager.NETWORK_TYPE_UMTS,
            TelephonyManager.NETWORK_TYPE_EVDO_0,
            TelephonyManager.NETWORK_TYPE_EVDO_A,
            TelephonyManager.NETWORK_TYPE_EVDO_B,
            TelephonyManager.NETWORK_TYPE_TD_SCDMA -> "3G"
            TelephonyManager.NETWORK_TYPE_EDGE,
            TelephonyManager.NETWORK_TYPE_GPRS,
            TelephonyManager.NETWORK_TYPE_CDMA,
            TelephonyManager.NETWORK_TYPE_1xRTT,
            TelephonyManager.NETWORK_TYPE_IDEN -> "2G"
            else -> ""
        }
    }

    private fun readHotspotOn(): Boolean? {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return null
        return try {
            for (n in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    val ifName = cm.getLinkProperties(n)?.interfaceName ?: continue
                    if (ifName.startsWith("wlan") && ifName.contains("ap", true)) return true
                }
            }
            false
        } catch (_: Exception) {
            null
        }
    }

    private fun nextMinuteDelay(): Long {
        val now = System.currentTimeMillis()
        return (60_000L - now % 60_000L).coerceAtLeast(500L)
    }

    private fun px(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        /** 可配置项顺序（逗号分隔）；日期固定在时钟旁，单独控制显隐 */
        const val KEY_ORDER = "sb_order"
        /** 单项显隐前缀：sb_show_<key> */
        const val KEY_SHOW_PREFIX = "sb_show_"

        const val ITEM_DATE = "date"
        /** 导航摘要：转向 + 本段距离 + 路口灯态（有导航时才出现） */
        const val ITEM_NAVI = "navi"
        /** 天气 + 所在城市 */
        const val ITEM_WEATHER = "weather"
        const val ITEM_CONN = "conn"
        const val ITEM_SPEED = "speed"
        const val ITEM_CPU = "cpu"
        const val ITEM_TEMP = "temp"
        const val ITEM_MEM = "mem"

        /** 右侧可排序项（默认顺序） */
        const val DEFAULT_ORDER = "navi,weather,conn,speed,cpu,temp,mem"
        val ORDERABLE = listOf(ITEM_NAVI, ITEM_WEATHER, ITEM_CONN, ITEM_SPEED, ITEM_CPU, ITEM_TEMP, ITEM_MEM)

        /** 设置页展示用：key → 名称 / 图标 */
        val LABELS = linkedMapOf(
            ITEM_DATE to "日期",
            ITEM_NAVI to "导航摘要（转向 / 距离 / 红绿灯）",
            ITEM_WEATHER to "天气与所在城市",
            ITEM_CONN to "连接图标（WiFi / 蓝牙 / 信号 / 热点）",
            ITEM_SPEED to "车速",
            ITEM_CPU to "CPU 占用",
            ITEM_TEMP to "温度",
            ITEM_MEM to "内存"
        )
        val ICONS = mapOf(
            ITEM_DATE to R.drawable.ic_calendar,
            ITEM_NAVI to R.drawable.navinfo_icon9,
            ITEM_WEATHER to R.drawable.ic_temp,
            ITEM_CONN to R.drawable.ic_wifi_4,
            ITEM_SPEED to R.drawable.ic_speed,
            ITEM_CPU to R.drawable.ic_cpu,
            ITEM_TEMP to R.drawable.ic_temp,
            ITEM_MEM to R.drawable.ic_mem
        )

        private const val CONN_INTERVAL_MS = 3_000L
        private const val SYS_INTERVAL_MS = 3_000L

        private val CLOCK_FMT = SimpleDateFormat("HH:mm", Locale.getDefault())
        private val WEEKDAYS = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
    }
}
