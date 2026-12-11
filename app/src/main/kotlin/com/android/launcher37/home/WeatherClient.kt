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
 * 位置来源（**不申请定位权限**）：
 * 1. 地图广播里的道路/POI 名（高德 10001、腾讯 2002）→ 提取 "XX市/XX州" 作为城市；
 * 2. 城市取不到时用设置里的「天气城市」（Prefs.weather_city）。
 *
 * 刷新策略：**只在城市变化时刷新**（地图跨城 / 用户改设置），不做时间轮询。
 * 失败保留上一次结果并静默（弱网时不能让底栏闪成"--"）。
 */
object WeatherClient {

    private const val TAG = "WeatherClient"
    /** 位移超过该距离才重新取天气（市内短途不必反复请求） */
    private const val MIN_MOVE_M = 2000f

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

    private var lastLat: Double = Double.NaN
    private var lastLon: Double = Double.NaN

    /** 当前城市（地图优先，设置兜底） */
    @Volatile
    var city: String? = null
        private set

    fun start(context: android.content.Context) {
        if (started) return
        started = true
        appContext = context.applicationContext
        // 地图道路/城市变化 → 重新取一次天气
        com.android.launcher37.navi.NaviMini.addListener(mapWatcher)
        onCityChanged(resolveCity(null))
    }

    private var appContext: android.content.Context? = null

    /** 地图广播里带 "XX市/XX州" 时优先用它，否则回落到设置城市 */
    private val mapWatcher = object : com.android.launcher37.navi.NaviMini.Listener {
        override fun onMiniState(state: com.android.launcher37.navi.NaviMini.State) {
            onCityChanged(resolveCity(state.road))
        }
    }

    private fun resolveCity(road: String?): String? {
        road?.let {
            val m = Regex("([\u4e00-\u9fa5]{2,4}[市州])").find(it)
            if (m != null) return m.groupValues[1]
        }
        val ctx = appContext ?: return null
        return com.android.launcher37.util.Prefs.of(ctx)
            .getString(KEY_CITY, null)?.takeIf { it.isNotBlank() }
    }

    private fun onCityChanged(next: String?) {
        if (next == null || next == city) return
        city = next
        refreshByCity(next)
    }

    /** 设置项：天气城市（地图给不出城市时使用） */
    const val KEY_CITY = "weather_city"

    /** 城市名 → 经纬度（open-meteo geocoding，https、免 Key）→ 天气 */
    private fun refreshByCity(name: String) {
        Thread {
            try {
                val g = getText(
                    "https://geocoding-api.open-meteo.com/v1/search?name=" +
                        java.net.URLEncoder.encode(name, "UTF-8") + "&count=1&language=zh&format=json"
                )
                val lat = field(g, "latitude")
                val lon = field(g, "longitude")
                if (lat != null && lon != null) {
                val meteo = getText(
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,weather_code&timezone=auto"
                )
                val temp = field(meteo, "temperature_2m")?.toDoubleOrNull()?.toInt()
                val code = field(meteo, "weather_code")?.toIntOrNull() ?: -1
                if (temp != null) publish(Weather(name, temp, code))
                }
            } catch (e: Exception) {
                Log.w(TAG, "refresh failed: ${e.message}")
            }
        }.apply { isDaemon = true }.start()
    }

    /** 位置变化触发的刷新；[city] 为空时沿用上一次的城市名 */
    private fun refresh(lat: Double, lon: Double, city: String?) {
        Thread {
            try {
                val meteo = getText(
                    "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                        "&current=temperature_2m,weather_code&timezone=auto"
                )
                val temp = field(meteo, "temperature_2m")?.toDoubleOrNull()?.toInt()
                val code = field(meteo, "weather_code")?.toIntOrNull() ?: -1
                if (temp != null) publish(Weather(city ?: current.city, temp, code))
            } catch (e: Exception) {
                Log.w(TAG, "refresh failed: ${e.message}")
            }
        }.apply { isDaemon = true }.start()
    }

    /** 无定位能力时的一次性 IP 兜底（不轮询） */
    private fun refreshByIp() {
        Thread {
            try {
                val geo = locate()
                if (geo != null) {
                    lastLat = geo.second.toDoubleOrNull() ?: lastLat
                    lastLon = geo.third.toDoubleOrNull() ?: lastLon
                    refresh(geo.second.toDouble(), geo.third.toDouble(), geo.first)
                }
            } catch (e: Exception) {
                Log.w(TAG, "ip fallback failed: ${e.message}")
            }
        }.apply { isDaemon = true }.start()
    }

    private fun publish(w: Weather) {
        current = w
        for (l in listeners) l.onWeather(w)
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
