package com.android.launcher37.navi

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.Bundle
import android.util.Log
import com.android.launcher37.util.MainThread
import com.android.launcher37.util.Prefs
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 腾讯地图车机版（com.tencent.wecarnavi）导航广播监听。
 *
 * 与高德的差异（均已从 APK 反向确认）：
 * - action 为 `WECARNAVIAUTO_STANDARD_BROADCAST_SEND`（高德是 AUTONAVI_STANDARD_BROADCAST_SEND），
 *   腾讯**不监听**也不发送高德 action，因此必须单独注册。
 * - 信封沿用高德风格：`KEY_TYPE`（历史拼写 `KEY_TPYE` 也发一份）、`TYPE`、`EXTRA_TYPE`、`TAG`，
 *   业务字段则放在一个 Bundle 里整体 `putExtras`，字段名是腾讯私有的（非 CUR_SPEED /
 *   NEXT_ROAD_NAME 那套），所以这里先做「全量抓取 + 宽松映射」：
 *   · 打开 [Prefs] 的 `navi_probe` 时把所有 key/value 打进日志，用于定型字段；
 *   · 同时按多组常见命名尝试取值，命中即缓存，供后续接线到导航卡。
 *
 * 生命周期：与 [AmapNaviListener] 一致，由 LauncherApp 启动，进程级常驻。
 */
object WeCarNaviListener {

    private const val TAG = "WeCarNavi"

    /** 腾讯车机版对外导航广播（发送方向） */
    const val ACTION_SEND = "WECARNAVIAUTO_STANDARD_BROADCAST_SEND"

    /** 腾讯车机版接收指令的 action（预留：将来若要反向控制） */
    const val ACTION_RECV = "WECARNAVIAUTO_STANDARD_BROADCAST_RECV"

    /** 抓包模式开关（Prefs）：开启后每条广播的全部 extra 进日志 */
    const val KEY_PROBE = "navi_probe"

    /**
     * 一条腾讯导航广播的解析结果。字段全部「能取到才赋值」，取不到保持 null / -1，
     * 避免把未知协议误当成 0 显示。
     *
     * KEY_TYPE=2002 的真实字段（实车抓包确认）：
     * `rg_on_distance` 段剩余距离(米) / `rg_on_dist_to_dest` 全程剩余(米) /
     * `rg_on_time_to_dest` 全程剩余(秒) / `rg_on_next_road_name` 下一道路名 /
     * `rg_on_current_road_name` 当前道路名 / `rg_on_direction` 转向 /
     * `rg_on_remain_traffic_light` 剩余红绿灯 / `rg_on_current_road_limit` 当前限速 /
     * `rg_on_over_speed` 是否超速 / `rg_on_current_speed` 当前车速
     */
    data class WeCarInfo(
        /** KEY_TYPE（腾讯自己的编号体系：2000 状态 / 2002 导航引导） */
        var keyType: Int = -1,
        /** TYPE（2000 的子类型，部分广播用它区分导航/巡航/前台） */
        var subType: Int = -1,
        /** 转向方向（腾讯自有枚举，[directionToAmapIcon] 转成图标码） */
        var direction: Int = -1,
        /** 段剩余距离（米） */
        var segRemainDis: Int = -1,
        /** 全程剩余距离（米） */
        var remainDis: Int = -1,
        /** 全程剩余时间（秒） */
        var remainTime: Int = -1,
        /** 当前道路名 */
        var curRoadName: String? = null,
        /** 下一道路名 */
        var nextRoadName: String? = null,
        /** 剩余红绿灯数 */
        var remainLightNum: Int = -1,
        /** 当前道路限速 km/h（0 = 未知） */
        var limitedSpeed: Int = -1,
        /** 是否超速 */
        var overSpeed: Boolean = false,
        /** 当前车速 km/h */
        var curSpeed: Int = -1,
        /** 原始 extras（调试用，键名定型后可删） */
        var raw: Map<String, String> = emptyMap()
    )

    /** KEY_TYPE：状态（导航开始/结束/前后台等） */
    private const val KEY_TYPE_STATE = 2000

    /** KEY_TYPE：导航引导信息 */
    private const val KEY_TYPE_GUIDE = 2002

    interface Listener {
        fun onWeCarInfo(info: WeCarInfo)

        /** 导航结束（长时间无 2002 推送） */
        fun onWeCarEnded()
    }

    @Volatile
    var lastInfo: WeCarInfo? = null
        private set

    /** 最近一次 KEY_TYPE=2002 的时间戳（导航结束判定用） */
    @Volatile
    private var lastGuideAt = 0L

    /** 引导信息超时：腾讯导航中约 1Hz 推送，超时视为导航结束 */
    private const val STALE_MS = 10_000L

    private val mHandler = MainThread.handler

    private val mStaleCheck = Runnable {
        if (System.currentTimeMillis() - lastGuideAt < STALE_MS) return@Runnable
        if (lastInfo == null) return@Runnable
        lastInfo = null
        for (l in listeners) l.onWeCarEnded()
    }

    private val listeners = CopyOnWriteArrayList<Listener>()
    private var mContext: Context? = null

    private val mReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            try {
                handle(intent)
            } catch (e: Exception) {
                Log.w(TAG, "parse failed: ${e.message}")
            }
        }
    }

    fun addListener(l: Listener) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    /**
     * 腾讯转向枚举 → 本应用图标码（[NaviTextClient.turnIconRes] 的入参）。
     *
     * 只有 `4 = 掉头` 是实际导航中目视核对过的（腾讯导航卡显示掉头图标）；
     * 其余按腾讯车机 SDK 的惯例顺序推定为 直行/左/右/左前/右前/左后/右后，
     * 未命中返回 0（不显示图标），避免在未知编码上画出错误方向。
     */
    @JvmStatic
    fun directionToAmapIcon(direction: Int): Int = when (direction) {
        1 -> 9   // 直行（本应用 icon9 = 正前箭头）
        2 -> 2   // 左转
        3 -> 3   // 右转
        4 -> 8   // 掉头（已核对）
        5 -> 4   // 左前方
        6 -> 5   // 右前方
        7 -> 6   // 左后方
        8 -> 7   // 右后方
        else -> 0
    }

    private fun handle(intent: Intent) {
        val extras = intent.extras ?: Bundle()
        val raw = LinkedHashMap<String, String>()
        for (k in extras.keySet()) raw[k] = extras.get(k)?.toString() ?: "null"

        val keyType = intOf(extras, "KEY_TYPE", "KEY_TPYE")
        val subType = intOf(extras, "TYPE", "EXTRA_TYPE")

        if (keyType != KEY_TYPE_GUIDE) {
            // 状态类广播：仅记录，导航结束判定交给超时（腾讯不保证发结束事件）
            if (probeEnabled()) Log.i(TAG, "state keyType=$keyType type=$subType extras=$raw")
            return
        }

        val info = WeCarInfo(
            keyType = keyType,
            subType = subType,
            direction = intOf(extras, "rg_on_direction"),
            segRemainDis = intOf(extras, "rg_on_distance"),
            remainDis = intOf(extras, "rg_on_dist_to_dest"),
            remainTime = intOf(extras, "rg_on_time_to_dest"),
            curRoadName = strOf(extras, "rg_on_current_road_name"),
            nextRoadName = strOf(extras, "rg_on_next_road_name"),
            remainLightNum = intOf(extras, "rg_on_remain_traffic_light"),
            limitedSpeed = intOf(extras, "rg_on_current_road_limit").let { if (it > 0) it else -1 },
            overSpeed = boolOf(extras, "rg_on_over_speed"),
            curSpeed = intOf(extras, "rg_on_current_speed"),
            raw = raw
        )
        lastInfo = info
        lastGuideAt = System.currentTimeMillis()
        mHandler.removeCallbacks(mStaleCheck)
        mHandler.postDelayed(mStaleCheck, STALE_MS)

        if (probeEnabled()) {
            Log.i(TAG, "guide dir=${info.direction} seg=${info.segRemainDis} remain=${info.remainDis}" +
                " t=${info.remainTime} next=${info.nextRoadName} light=${info.remainLightNum}" +
                " limit=${info.limitedSpeed} speed=${info.curSpeed} extras=$raw")
        }
        for (l in listeners) l.onWeCarInfo(info)
    }

    private fun boolOf(b: Bundle, key: String): Boolean = try {
        b.getBoolean(key, false)
    } catch (_: Exception) {
        b.getString(key)?.equals("true", true) ?: false
    }

    private fun probeEnabled(): Boolean {
        val ctx = mContext ?: return false
        return try {
            Prefs.of(ctx).getBoolean(KEY_PROBE, true)
        } catch (_: Exception) {
            true
        }
    }

    private fun intOf(b: Bundle, vararg keys: String): Int {
        for (k in keys) {
            if (!b.containsKey(k)) continue
            try {
                return b.getInt(k, -1)
            } catch (_: Exception) {
                // 部分车厂把数字写成字符串
            }
            b.getString(k)?.toIntOrNull()?.let { return it }
        }
        return -1
    }

    private fun strOf(b: Bundle, vararg keys: String): String? {
        for (k in keys) {
            val v = b.getString(k)
            if (!v.isNullOrBlank()) return v
        }
        return null
    }

    /**
     * 注册广播监听。重复 registerReceiver 会抛 IllegalArgumentException，
     * 因此仅首次生效、异常静默（与 AmapNaviListener 一致）。
     */
    fun start(context: Context) {
        if (mContext != null) return
        mContext = context.applicationContext
        val filter = IntentFilter().apply {
            addAction(ACTION_SEND)
            addAction(ACTION_RECV)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                context.registerReceiver(mReceiver, filter, Context.RECEIVER_EXPORTED)
            } else {
                context.registerReceiver(mReceiver, filter)
            }
        } catch (e: Exception) {
            Log.w(TAG, "registerReceiver failed: ${e.message}")
        }
    }
}
