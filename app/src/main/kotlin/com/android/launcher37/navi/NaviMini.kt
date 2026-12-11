package com.android.launcher37.navi

import com.android.launcher37.util.MainThread
import java.util.concurrent.CopyOnWriteArrayList

/**
 * 迷你导航状态（状态栏用）：把高德 / 腾讯两路数据归一成一份「当前导航摘要」。
 *
 * 与车速卡的区别：这里只保留状态栏放得下的关键量——
 * 转向图标、本段剩余距离、下一道路名、路口灯态（颜色 + 倒计时或剩余灯数）。
 *
 * 数据源（都在主线程回调，直接写状态）：
 * - 高德 [AmapNaviListener]：10001 导航 + 60073 红绿灯（唯一有颜色和秒级倒计时的源）
 * - 腾讯 [WeCarNaviListener]：2002 引导（只有剩余灯数，没有倒计时）
 *
 * 合并规则：谁最近刷新谁说话；导航结束/数据过期时回落为 [State.active] = false，
 * 状态栏据此隐藏整块，不占位。
 */
object NaviMini {

    data class State(
        val active: Boolean = false,
        /** 转向图标（本应用图标码，见 NaviTextClient.turnIconRes） */
        val icon: Int = 0,
        /** 本段剩余距离（米，-1 = 未知） */
        val distMeters: Int = -1,
        /** 下一道路名 */
        val road: String? = null,
        /** 灯色 1 红 / 4 绿 / 2 黄 / 0 未知 */
        val lightStatus: Int = 0,
        /** 倒计时秒（-1 = 无） */
        val lightCountdown: Int = -1,
        /** 前方剩余红绿灯数（-1 = 未知） */
        val remainLights: Int = -1,
        /** 巡航多灯：按由近到远排列，>1 时底栏并排显示多个倒计时 */
        val lights: List<Light> = emptyList()
    ) {
        /** 单个路口灯态（与高德 TrafficLightInfo 解耦，只留渲染需要的两字段） */
        data class Light(val status: Int, val countdown: Int)
    }

    interface Listener {
        fun onMiniState(state: State)
    }

    @Volatile
    var state: State = State()
        private set

    private val listeners = CopyOnWriteArrayList<Listener>()
    private var started = false

    private val handler = MainThread.handler

    /** 数据过期：导航中两路都应 ≥1Hz 推送，超时即视为导航结束 */
    private const val STALE_MS = 10_000L

    private var lastDataAt = 0L

    private val staleCheck = Runnable {
        if (lastDataAt == 0L) return@Runnable
        if (System.currentTimeMillis() - lastDataAt < STALE_MS) return@Runnable
        lastDataAt = 0L
        publish(State())
    }

    fun addListener(l: Listener) {
        if (!listeners.contains(l)) listeners.add(l)
    }

    fun removeListener(l: Listener) {
        listeners.remove(l)
    }

    fun start() {
        if (started) return
        started = true
        AmapNaviListener.addListener(amap)
        WeCarNaviListener.addListener(wecar)
    }

    // ── 高德 ────────────────────────────────────────────

    private val amap = object : AmapNaviListener.Listener {
        override fun onNaviInfo(info: AmapNaviListener.NaviInfo) {
            val meters = parseAmapDist(info.segRemainDisNum, info.segRemainDisUnit)
            touch(
                state.copy(
                    active = true,
                    icon = info.icon,
                    distMeters = if (meters >= 0) meters else state.distMeters,
                    road = info.nextRoadName?.takeIf { it.isNotBlank() }
                        ?: info.curRoadName?.takeIf { it.isNotBlank() }
                )
            )
        }

        override fun onTrafficLight(info: AmapNaviListener.TrafficLightInfo) {
            touch(
                state.copy(
                    lightStatus = info.status,
                    lightCountdown = if (info.countdown > 0) info.countdown else -1,
                    lights = emptyList()
                )
            )
        }

        override fun onTrafficLights(lights: List<AmapNaviListener.TrafficLightInfo>) {
            val dots = lights.filter { it.countdown > 0 }
                .map { State.Light(it.status, it.countdown) }
            touch(
                state.copy(
                    lightStatus = lights.firstOrNull()?.status ?: state.lightStatus,
                    lightCountdown = dots.firstOrNull()?.countdown ?: state.lightCountdown,
                    lights = if (dots.size > 1) dots else emptyList()
                )
            )
        }

        override fun onTrafficLightHidden() {
            touch(state.copy(lightStatus = 0, lightCountdown = -1, lights = emptyList()))
        }

        override fun onNavigationEnded() {
            // 高德结束不代表腾讯结束：交给超时兜底，这里只清高德侧的灯态
            touch(state.copy(lightStatus = 0, lightCountdown = -1))
        }
    }

    /** 高德把距离拆成「数字 + 单位」两段，公里要换算成米 */
    private fun parseAmapDist(num: String?, unit: String?): Int {
        val n = num?.filter { it.isDigit() }?.toIntOrNull() ?: return -1
        return if (unit?.contains("公里") == true) n * 1000 else n
    }

    // ── 腾讯 ────────────────────────────────────────────

    private val wecar = object : WeCarNaviListener.Listener {
        override fun onWeCarInfo(info: WeCarNaviListener.WeCarInfo) {
            touch(
                state.copy(
                    active = true,
                    icon = WeCarNaviListener.directionToAmapIcon(info.direction),
                    distMeters = info.segRemainDis,
                    road = info.nextRoadName?.takeIf { it.isNotBlank() }
                        ?: info.curRoadName?.takeIf { it.isNotBlank() },
                    remainLights = info.remainLightNum
                )
            )
        }

        override fun onWeCarEnded() {
            // 腾讯结束：清掉它带来的灯数，导航态交给超时判定
            touch(state.copy(remainLights = -1))
        }
    }

    private fun touch(next: State) {
        lastDataAt = System.currentTimeMillis()
        handler.removeCallbacks(staleCheck)
        handler.postDelayed(staleCheck, STALE_MS)
        publish(next)
    }

    private fun publish(next: State) {
        if (next == state) return
        state = next
        for (l in listeners) l.onMiniState(next)
    }
}
