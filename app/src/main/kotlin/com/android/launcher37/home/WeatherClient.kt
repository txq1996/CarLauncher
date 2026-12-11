package com.android.launcher37.home

import android.util.Log
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 天气 / 所在城市（底栏用）。零权限、零 Key：
 * 1. `ip-api.com/json` 取城市名与经纬度（走网络定位，不申请定位权限）；
 * 2. `api.open-meteo.com` 用经纬度取当前气温与天气码。
 *
 * 30 分钟刷新一次；失败保留上一次结果并静默（车机弱网时不能让底栏闪成"--"）。
 */
object WeatherClient {

    private const val TAG = "WeatherClient"
    private const val REFRESH_MS = 30 * 60 * 1000L

    data class Weather(
        val city: String? = null,
        val tempC: Int = Int.MIN_VALUE,
        val code: Int = -1
    ) {
        val valid: Boolean get() = tempC != Int.MIN_VALUE
    }

    interface Listener {
        fun onWeather(w: Weather)
    }

    @Volatile
    var current: Weather = Weather()
        private set

    private val listeners = CopyOnWriteArrayList<Listener>()
    private var started = false

    fun addListener(l: Listener) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    fun start() {
        if (started) return
        started = true
        refresh()
    }

    private fun refresh() {
        Thread {
            try {
                val geo = locate()
                val city = geo?.first
                val lat = geo?.second
                val lon = geo?.third
                if (lat != null && lon != null) {
                    val meteo = getText(
                        "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                            "&current=temperature_2m,weather_code&timezone=auto"
                    )
                    val temp = field(meteo, "temperature_2m")?.toDoubleOrNull()?.toInt()
                    val code = field(meteo, "weather_code")?.toIntOrNull() ?: -1
                    if (temp != null) publish(Weather(city, temp, code))
                }
            } catch (e: Exception) {
                Log.w(TAG, "refresh failed: ${e.message}")
            }
        }.apply { isDaemon = true }.start()
    }

    private fun publish(w: Weather) {
        current = w
        for (l in listeners) l.onWeather(w)
        // 单次刷新后，按间隔再排一次
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            if (started) refresh()
        }, REFRESH_MS)
    }

    /**
     * 多源 IP 定位（都是 https，零权限）：ipinfo → ip.sb → ipapi，
     * 任一成功即返回 `(城市, 纬度, 经度)`；全失败返回 null（底栏保持隐藏，不显示假数据）。
     */
    private fun locate(): Triple<String?, String, String>? {
        runCatching {
            val j = getText("https://ipinfo.io/json")
            val loc = field(j, "loc") ?: return@runCatching null
            val parts = loc.split(",")
            if (parts.size == 2) Triple(field(j, "city"), parts[0], parts[1]) else null
        }.getOrNull()?.let { return it }
        runCatching {
            val j = getText("https://api.ip.sb/geoip")
            val lat = field(j, "latitude")
            val lon = field(j, "longitude")
            if (lat != null && lon != null) Triple(field(j, "city"), lat, lon) else null
        }.getOrNull()?.let { return it }
        runCatching {
            val j = getText("https://ipapi.co/json/")
            val lat = field(j, "latitude")
            val lon = field(j, "longitude")
            if (lat != null && lon != null) Triple(field(j, "city"), lat, lon) else null
        }.getOrNull()?.let { return it }
        return null
    }

    private fun getText(url: String): String {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.connectTimeout = 6000
        conn.readTimeout = 6000
        conn.requestMethod = "GET"
        return try {
            conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    /** 极简 JSON 取值（只处理本接口的扁平字段，避免为一个字段引入解析器） */
    private fun field(json: String, name: String): String? {
        val key = "\"$name\""
        val i = json.indexOf(key)
        if (i < 0) return null
        var j = json.indexOf(':', i + key.length)
        if (j < 0) return null
        j++
        while (j < json.length && (json[j] == ' ' || json[j] == '\n')) j++
        if (j >= json.length) return null
        return if (json[j] == '"') {
            val end = json.indexOf('"', j + 1)
            if (end < 0) null else json.substring(j + 1, end)
        } else {
            var end = j
            while (end < json.length && json[end] != ',' && json[end] != '}') end++
            json.substring(j, end).trim().ifEmpty { null }
        }
    }

    /** 天气码 → 符号（WMO code） */
    fun symbol(code: Int): String = when (code) {
        0 -> "☀"
        1, 2 -> "⛅"
        3 -> "☁"
        45, 48 -> "🌫"
        in 51..67, in 80..82 -> "🌧"
        in 71..77, 85, 86 -> "❄"
        in 95..99 -> "⛈"
        else -> "☁"
    }
}
