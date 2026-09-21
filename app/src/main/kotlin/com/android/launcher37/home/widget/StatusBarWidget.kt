package com.android.launcher37.home.widget
import com.android.launcher37.R
import com.android.launcher37.drawer.DrawerStats
import com.android.launcher37.util.FormatUtils
import com.android.launcher37.util.Ui

import android.app.Activity
import android.bluetooth.BluetoothManager
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.telephony.TelephonyManager
import android.util.TypedValue
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import com.android.launcher37.util.MainThread
import com.android.launcher37.util.SharedExecutor

/**
 * 状态栏 Widget：水平排列的文字状态指示器。
 *
 * 每项可独立显隐（BOOL），顺序可自定义（ORDER）。
 * CPU/温度/内存复用 [DrawerStats]（IO 走 [SharedExecutor]）。
 */
class StatusBarWidget(activity: Activity, spec: WidgetSpec) : WidgetView(activity, spec, R.layout.card_status_bar) {

    override val displayName = "状态栏"

    private var tvTime: TextView? = null
    private val itemViews = LinkedHashMap<String, TextView>()

    /**
     * 本 Widget 自己的 CPU 采样基点：与抽屉/悬浮窗统计（`DrawerStats`）各持一份，
     * 避免两处同时刷新时交替重置增量区间、把 CPU 百分比算成约一半区间。
     */
    private val cpuSampler = com.android.launcher37.drawer.CpuSampler()

    private val handler = MainThread.handler
    private val refreshRunnable = object : Runnable {
        override fun run() {
            doRefresh()
            handler.postDelayed(this, 1000L)
        }
    }

    private var lastConnCheck = 0L
    private var lastSysCheck = 0L

    override val props: List<WidgetProp> = listOf(
        WidgetProp("sb_show_time", "显示时间", PropType.BOOL, "1"),
        WidgetProp("sb_show_bluetooth", "显示蓝牙", PropType.BOOL, "1"),
        WidgetProp("sb_show_wifi", "显示WiFi", PropType.BOOL, "1"),
        WidgetProp("sb_show_signal", "显示信号", PropType.BOOL, "1"),
        WidgetProp("sb_show_hotspot", "显示热点", PropType.BOOL, "1"),
        WidgetProp("sb_show_cpu", "显示CPU", PropType.BOOL, "1"),
        WidgetProp("sb_show_temp", "显示温度", PropType.BOOL, "1"),
        WidgetProp("sb_show_mem", "显示内存", PropType.BOOL, "1"),
        WidgetProp(CFG_ORDER, "项目顺序", PropType.ORDER, DEFAULT_ORDER, choices = ORDER_CHOICES),
        WidgetProp(CFG_TIME_FMT, "时间格式", PropType.CHOICE, "0", choices = listOf(
            "HH:mm" to "0", "HH:mm:ss" to "1", "yyyy-MM-dd HH:mm" to "2", "自定义" to "custom"
        )),
        WidgetProp(CFG_CUSTOM_FMT, "自定义格式", PropType.STRING, ""),
        WidgetProp(CFG_SIZE, "字号", PropType.INT, DEFAULT_SIZE.toString(), min = 8, max = 24)
    )

    override fun onBind() {
        buildItems()
        setCardBackground(true)
        refreshAllText()
    }

    override fun onSpecApplied() {
        val size = cfgInt(CFG_SIZE, DEFAULT_SIZE).toFloat()
        tvTime?.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
        for (tv in itemViews.values) tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
    }

    override fun onPropChanged(key: String, value: String) {
        buildItems()
        refreshAllText()
    }

    override fun onThemeChange() {
        buildItems()
        refreshAllText()
    }

    override fun start() {
        // 幂等：PageHost.rebuild() 与 Activity.onStart/onResume 都会 startAll()，
        // 先摘旧链再挂新链，否则每秒刷新的定时任务会叠加成双份 /proc、/sys、binder 读取
        handler.removeCallbacks(refreshRunnable)
        handler.postDelayed(refreshRunnable, 1000L)
        refreshAllText()
    }

    override fun stop() {
        handler.removeCallbacks(refreshRunnable)
    }

    /** 与 [TimeWidget] 同理：widget 被移除后不会再收到 stop()，销毁即摘除自续任务 */
    override fun destroy() {
        stop()
    }

    private fun buildItems() {
        val container = findViewById<LinearLayout>(R.id.status_container) ?: return
        container.removeAllViews()
        tvTime = null
        itemViews.clear()
        val keys = orderedKeys()
        val size = cfgInt(CFG_SIZE, DEFAULT_SIZE).toFloat()
        val spacing = Ui.dp(activity, 8) // 项间距 8dp
        val textColor = resources.getColor(R.color.foreground, activity.theme)
        for (key in keys) {
            if (!cfgBool("sb_show_$key", true)) continue
            val tv = TextView(activity).apply {
                setTextColor(textColor)
                setTextSize(TypedValue.COMPLEX_UNIT_PX, size)
                typeface = android.graphics.Typeface.MONOSPACE
                includeFontPadding = false
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.MATCH_PARENT
                ).apply { marginEnd = spacing }
            }
            if (key == "time") {
                tvTime = tv
            } else {
                itemViews[key] = tv
            }
            container.addView(tv)
        }
    }

    private fun refreshAllText() {
        val keys = orderedKeys()
        for (key in keys) {
            if (key == "time") {
                tvTime?.text = formatTime()
                continue
            }
            if (!cfgBool("sb_show_$key", true)) continue
            val tv = itemViews[key] ?: continue
            tv.text = statusText(key)
        }
    }

    private fun doRefresh() {
        val now = System.currentTimeMillis()
        val keys = orderedKeys()
        val hasConn = keys.any { it in CONN_KEYS }
        if (hasConn && now - lastConnCheck > 3000L) {
            lastConnCheck = now
            for (key in keys) {
                if (key == "time" || key in SYS_KEYS) continue
                if (!cfgBool("sb_show_$key", true)) continue
                itemViews[key]?.text = statusText(key)
            }
        }
        if (now - lastSysCheck > 3000L) {
            lastSysCheck = now
            SharedExecutor.io().execute {
                val cpu = statusText("cpu")
                val temp = statusText("temp")
                val mem = statusText("mem")
                handler.post {
                    if (!isAttachedToWindow) return@post
                    itemViews["cpu"]?.text = cpu
                    itemViews["temp"]?.text = temp
                    itemViews["mem"]?.text = mem
                }
            }
        }
        tvTime?.text = formatTime()
    }

    private fun statusText(key: String): String = when (key) {
        "bluetooth" -> readBtState()
        "wifi" -> readWifiState()
        "signal" -> readSignalState()
        "hotspot" -> readHotspotState()
        "cpu" -> {
            val v = cpuSampler.percent() // 本 Widget 的独立采样基点，与抽屉统计互不干扰
            if (v >= 0) "CPU $v%" else "CPU --"
        }
        "temp" -> {
            val v = DrawerStats.readCpuTemp()
            if (v >= 0) "${v}°C" else "--°C"
        }
        "mem" -> {
            val v = DrawerStats.readMemPercent(activity)
            if (v >= 0) "MEM $v%" else "MEM --"
        }
        else -> ""
    }

    private fun formatTime(): String {
        // 预设 0=HH:mm 1=HH:mm:ss 2=yyyy-MM-dd HH:mm；选"自定义"时用自定义模板
        val preset = cfg(CFG_TIME_FMT, "0").toIntOrNull() ?: 0
        val custom = cfg(CFG_CUSTOM_FMT, "").takeIf { it.isNotBlank() }
        return FormatUtils.formatClock(preset, custom)
    }

    private fun orderedKeys(): List<String> {
        val valid = ORDER_CHOICES.map { it.second }.toSet()
        val saved = cfg(CFG_ORDER, DEFAULT_ORDER).split(",").map { it.trim() }.filter { it in valid }
        val out = saved.toMutableList()
        for ((_, k) in ORDER_CHOICES) if (k !in out) out.add(k)
        return out
    }

    // ── 连接状态读取 ─────────────────────────────────

    private fun readBtState(): String {
        val bm = activity.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return "BT"
        val adapter = bm.adapter ?: return "BT"
        // 非 system uid 或权限被收紧时 isEnabled 可能抛 SecurityException：降级为不带开关态的 "BT"
        return try { if (adapter.isEnabled) "BT ON" else "BT OFF" }
        catch (_: Exception) { "BT" }
    }

    private fun readWifiState(): String {
        val cm = activity.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return "WiFi"
        val network = cm.activeNetwork ?: return "WiFi OFF"
        val caps = cm.getNetworkCapabilities(network) ?: return "WiFi OFF"
        return if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
            val ssid = try {
                val wm = activity.applicationContext.getSystemService(Context.WIFI_SERVICE) as android.net.wifi.WifiManager
                wm.connectionInfo?.ssid?.removeSurrounding("\"") ?: ""
            } catch (_: Exception) { "" }
            if (ssid.isNotBlank()) "WiFi $ssid" else "WiFi ON"
        } else "WiFi OFF"
    }

    private fun readSignalState(): String {
        val tm = activity.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager ?: return "信号"
        return try { "信号 ${tm.signalStrength?.level ?: 0}/4" }
        catch (_: Exception) { "信号" }
    }

    private fun readHotspotState(): String {
        val cm = activity.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return "热点"
        return try {
            for (n in cm.allNetworks) {
                val caps = cm.getNetworkCapabilities(n) ?: continue
                if (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                    val ifName = cm.getLinkProperties(n)?.interfaceName ?: continue
                    if (ifName.startsWith("wlan") && ifName.contains("ap", true)) return "热点 ON"
                }
            }
            "热点 OFF"
        } catch (_: Exception) { "热点" }
    }

    companion object {
        const val CFG_ORDER = "sb_order"
        const val CFG_TIME_FMT = "sb_time_fmt"
        const val CFG_CUSTOM_FMT = "sb_custom_fmt"
        const val CFG_SIZE = "sb_size"
        const val DEFAULT_SIZE = 13
        const val DEFAULT_ORDER = "time,bluetooth,wifi,signal,hotspot,cpu,temp,mem"
        private val CONN_KEYS = setOf("bluetooth", "wifi", "signal", "hotspot")
        private val SYS_KEYS = setOf("cpu", "temp", "mem")
        private val ORDER_CHOICES = listOf(
            "时间" to "time", "蓝牙" to "bluetooth", "WiFi" to "wifi",
            "信号" to "signal", "热点" to "hotspot", "CPU" to "cpu",
            "温度" to "temp", "内存" to "mem"
        )
    }
}
