package com.android.launcher37.home

import com.android.launcher37.R
import com.android.launcher37.SettingsActivity
import com.android.launcher37.drawer.CpuSampler
import com.android.launcher37.drawer.DrawerStats
import com.android.launcher37.navi.AmapNaviListener
import com.android.launcher37.navi.SpeedClient
import com.android.launcher37.navi.SpeedSource
import com.android.launcher37.util.MainThread
import com.android.launcher37.util.SharedExecutor

import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.location.LocationManager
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
 * 信息层级（从左到右）：
 * - 时间（主，22px 粗体）+ 日期（次，12px）
 * - 连接态：WiFi（仅强度图标）/ 蓝牙（开·关）/ 移动信号（格数 + 4G·3G·2G）/ 热点（开·关）
 * - 位置与行驶：GPS（已定位·未定位）/ 车速（km/h，来自共享 [SpeedSource]）
 * - 系统占用：CPU %、温度 °C、内存 %
 * - 设置入口（最右）
 *
 * 图标全部为项目内自绘矢量：WiFi / 信号按强度切换图标，不依赖 emoji 或字体字形。
 * 刷新策略：时钟对齐分钟；连接态与占用 3s；车速走 [SpeedSource] 回调，零轮询。
 */
class SystemStatusBar @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : FrameLayout(context, attrs), SpeedClient.Listener {

    /** 顶栏条目：图标 + 可选文字（WiFi 仅图标） */
    private class Item(val icon: ImageView, val text: TextView?)

    private var tvClock: TextView? = null
    private var tvDate: TextView? = null
    private var itemsRow: LinearLayout? = null
    private var btnSettings: View? = null

    private val items = LinkedHashMap<String, Item>()

    /** 本顶栏独立的 CPU 采样基点（避免与抽屉统计互相重置增量区间） */
    private val cpuSampler = CpuSampler()

    private val handler = MainThread.handler
    private var lastConnCheck = 0L
    private var lastSysCheck = 0L
    private var lastClockText: String? = null
    private var lastDateText: String? = null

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
        btnSettings = findViewById(R.id.btn_system_settings)
        btnSettings?.setOnClickListener {
            try {
                context.startActivity(
                    Intent(context, SettingsActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
                // 设置页启动失败时静默（不影响顶栏显示）
            }
        }
        buildItems()
        applyTheme()
        refreshClock()
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        lastConnCheck = 0L
        lastSysCheck = 0L
        SpeedSource.addListener(this)
        start()
    }

    override fun onDetachedFromWindow() {
        stop()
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
     * 顶栏内容显隐：设计模式下工具栏占用这条 40px 带，隐藏内容只保留条底，
     * 避免与工具栏文字互相叠压。
     */
    fun setChromeVisible(visible: Boolean) {
        val v = if (visible) View.VISIBLE else View.INVISIBLE
        tvClock?.visibility = v
        tvDate?.visibility = v
        itemsRow?.visibility = v
        btnSettings?.visibility = v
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

    // ── 条目装配 ─────────────────────────────────────

    private fun buildItems() {
        val row = itemsRow ?: return
        row.removeAllViews()
        items.clear()
        // 连接态
        addItem(row, "wifi", R.drawable.ic_wifi_off, withText = false)
        addItem(row, "bluetooth", R.drawable.ic_bluetooth, withText = true)
        addItem(row, "signal", R.drawable.ic_signal_4, withText = true)
        addItem(row, "hotspot", R.drawable.ic_hotspot, withText = true)
        row.addView(groupDivider())
        // 位置与行驶
        addItem(row, "gps", R.drawable.ic_gps, withText = true)
        addItem(row, "speed", R.drawable.ic_speed, withText = true)
        // 无车速数据时不显示该条目（避免图标旁挂一个 -- 显得像故障），有数据再出现
        setSpeedVisible(false)
        row.addView(groupDivider())
        // 系统占用
        addItem(row, "cpu", R.drawable.ic_cpu, withText = true)
        addItem(row, "temp", R.drawable.ic_temp, withText = true)
        addItem(row, "mem", R.drawable.ic_mem, withText = true)
    }

    private fun addItem(row: LinearLayout, key: String, iconRes: Int, withText: Boolean) {
        val icon = ImageView(context).apply {
            layoutParams = LinearLayout.LayoutParams(px(16), px(16))
            scaleType = ImageView.ScaleType.FIT_CENTER
            setImageResource(iconRes)
        }
        val chip = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginEnd = px(14) }
            addView(icon)
        }
        var text: TextView? = null
        if (withText) {
            text = TextView(context).apply {
                setTextSize(TypedValue.COMPLEX_UNIT_PX, 12.5f)
                includeFontPadding = false
                maxLines = 1
                typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = px(4) }
            }
            chip.addView(text)
        }
        row.addView(chip)
        items[key] = Item(icon, text)
    }

    private fun groupDivider(): View = View(context).apply {
        layoutParams = LinearLayout.LayoutParams(px(1), px(14)).apply { marginEnd = px(14) }
        setBackgroundColor(context.getColor(R.color.divider))
    }

    /** 日/夜切换：重取全部颜色（顶栏只在 uiMode 变化时调用） */
    fun applyTheme() {
        tvClock?.setTextColor(context.getColor(R.color.foreground))
        tvDate?.setTextColor(context.getColor(R.color.foreground_tertiary))
        val iconColor = context.getColor(R.color.foreground_tertiary)
        val textColor = context.getColor(R.color.foreground_secondary)
        for ((key, item) in items) {
            // GPS 已定位时图标用成功色，其余统一三级色
            item.icon.setColorFilter(
                if (key == "gps" && item.text?.text == "已定位") context.getColor(R.color.trafficGreen)
                else iconColor
            )
            item.text?.setTextColor(textColor)
        }
        lastClockText = null
        lastDateText = null
        refreshClock()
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
        setItemText("bluetooth", readBtText())
        refreshSignal()
        setItemText("hotspot", readHotspotText())
    }

    private fun refreshSystemAsync() {
        SharedExecutor.io().execute {
            val cpu = cpuSampler.percent()
            val temp = DrawerStats.readCpuTemp()
            val mem = DrawerStats.readMemPercent(context)
            val gps = readGpsState()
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
                setItemText("gps", gps)
                if (!hasIpcSpeed && amapSpeed != null) {
                    setItemText("speed", "${amapSpeed}km/h")
                    setSpeedVisible(true)
                }
                items["gps"]?.icon?.setColorFilter(
                    context.getColor(
                        if (gps == "已定位") R.color.trafficGreen else R.color.foreground_tertiary
                    )
                )
            }
        }
    }

    /** 车速条目显隐：无数据时不占位（避免顶栏出现孤零零的 --） */
    private fun setSpeedVisible(visible: Boolean) {
        val chip = items["speed"]?.icon?.parent as? View ?: return
        chip.visibility = if (visible) View.VISIBLE else View.GONE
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
        item.icon.alpha = if (level > 0) 1f else 0.55f
        item.icon.contentDescription = if (level > 0) "WiFi 信号 $level 格" else "WiFi 未连接"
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
        item.icon.alpha = if (level > 0) 1f else 0.45f
        setItemText("signal", readNetworkTypeText())
    }

    // ── 连接状态读取（system uid 授权；失败降级为占位符） ─────────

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

    private fun readBtText(): String {
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter ?: return "--"
        return try {
            if (adapter.isEnabled) "开" else "关"
        } catch (_: Exception) {
            "--"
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

    /** 数据网络类型：5G / 4G / 3G / 2G（无卡或无数据 = "--"） */
    private fun readNetworkTypeText(): String {
        val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            ?: return "--"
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
            return "--"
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
            else -> "--"
        }
    }

    private fun readHotspotText(): String {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return "--"
        return try {
            for (n in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    val ifName = cm.getLinkProperties(n)?.interfaceName ?: continue
                    if (ifName.startsWith("wlan") && ifName.contains("ap", true)) return "开"
                }
            }
            "关"
        } catch (_: Exception) {
            "--"
        }
    }

    /**
     * GPS 状态：已定位 / 未定位。
     * 判定 = GPS provider 开启 + 60s 内有定位结果；无权限/无能力时退化为未定位。
     */
    private fun readGpsState(): String {
        return try {
            val lm = context.getSystemService(Context.LOCATION_SERVICE) as? LocationManager
                ?: return "--"
            if (!lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) return "未定位"
            val loc = try {
                lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)
            } catch (_: SecurityException) {
                null
            }
            val fresh = loc != null && System.currentTimeMillis() - loc.time <= GPS_FRESH_MS
            if (fresh) "已定位" else "未定位"
        } catch (_: Exception) {
            "--"
        }
    }

    private fun nextMinuteDelay(): Long {
        val now = System.currentTimeMillis()
        return (60_000L - now % 60_000L).coerceAtLeast(500L)
    }

    private fun px(v: Int): Int = (v * resources.displayMetrics.density + 0.5f).toInt()

    companion object {
        private const val CONN_INTERVAL_MS = 3_000L
        private const val SYS_INTERVAL_MS = 3_000L
        private const val GPS_FRESH_MS = 60_000L

        private val CLOCK_FMT = SimpleDateFormat("HH:mm", Locale.getDefault())
        private val WEEKDAYS = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
    }
}
