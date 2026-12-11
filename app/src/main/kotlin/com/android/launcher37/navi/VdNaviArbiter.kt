package com.android.launcher37.navi

import android.util.Log

/**
 * VD 导航展示仲裁：决定「当前该把哪家地图当作主展示方」。
 *
 * 背景：车机上高德 / 百度 / 腾讯可以同时导航，如果按「谁在跑就用谁」的朴素规则，
 * 两家同时导航时会来回抢（VD 里画面跳、回家/去公司指令也可能发错应用）。
 *
 * 判定所需的三份状态：
 * 1. **候选集**：已安装且在 VD 里被展示过的地图包（由 [onVdShown] / [onVdHidden] 维护）；
 * 2. **导航态**：
 *    - 高德：有 `10001` 广播缓存（[AmapNaviListener.lastNaviInfo] != null）＝正在导航，可靠；
 *    - 腾讯：有 `2002` 引导缓存（[WeCarNaviListener.lastInfo] != null）＝正在导航，可靠；
 *    - 百度：**没有广播也没有可用 AIDL**，拿不到真实导航态，只能按
 *      「它的 VD 仍在展示 + 进程活着」推断为「可能正在导航（状态不明确）」。
 * 3. **当前展示方** [current]：上一次仲裁结果，用于「不随意切换」。
 *
 * 优先级（严格按此顺序）：
 * 1. **保持当前**：current 仍在候选集里、且它的导航态是「导航中」或「不明确」→ 保持 current，不切换；
 * 2. **唯一导航方**：只剩一家可靠地处于导航中 → 切到它（另一方已结束，属于正常切换）；
 * 3. **状态不明确 / 多家并列**：优先高德（[PKG_AMAP]），再按候选集顺序（高德 > 腾讯 > 百度）；
 * 4. 以上都不成立：返回 null，调用方沿用原有默认逻辑。
 *
 * 边界：
 * - **导航开始**：新开始的一方若当前无主，规则 2/3 会选中它；若已有主且主仍在导航，规则 1 不切换；
 * - **导航结束**：结束时清缓存（各监听器置 null），规则 1 失效，回落到规则 2/3；
 * - **VD 消失**：[onVdHidden] 把它移出候选集，规则 1 自然失效，不会把画面切到不存在的 VD；
 * - **VD 恢复**：重新 [onVdShown] 后按当时的导航态重新仲裁，由于规则 1 只在「仍在导航」时保持，
 *   恢复不会造成无意义的来回切换。
 */
object VdNaviArbiter {

    private const val TAG = "VdNaviArbiter"

    const val PKG_AMAP = "com.autonavi.amapauto"
    const val PKG_WECAR = "com.tencent.wecarnavi"
    const val PKG_BAIDU = "com.baidu.naviauto"

    /** 三家地图的默认优先顺序（用于状态不明确时兜底） */
    private val PRIORITY = listOf(PKG_AMAP, PKG_WECAR, PKG_BAIDU)

    /** VD 里正在展示的地图包（可能多个 VD 同时展示不同地图） */
    private val shown = LinkedHashSet<String>()

    /** 上一次仲裁选出的主展示方 */
    @Volatile
    var current: String? = null
        private set

    data class Decision(val pkg: String?, val reason: String)

    // ── VD 生命周期登记 ────────────────────────────────

    fun onVdShown(pkg: String?) {
        if (pkg == null) return
        if (shown.add(pkg)) Log.i(TAG, "vd shown=$pkg shown=$shown")
    }

    fun onVdHidden(pkg: String?) {
        if (pkg == null) return
        if (shown.remove(pkg)) Log.i(TAG, "vd hidden=$pkg shown=$shown")
        if (current == pkg) current = null
    }

    // ── 导航态 ────────────────────────────────────────

    /** 是否有可靠的「正在导航」信号 */
    fun isNavigating(pkg: String): Boolean = when (pkg) {
        PKG_AMAP -> AmapNaviListener.lastNaviInfo != null
        PKG_WECAR -> WeCarNaviListener.lastInfo != null
        else -> false
    }

    /**
     * 导航态是否「不明确」：百度没有任何对外数据通道，
     * 只要它还在 VD 里展示就认为可能正在导航，避免被误判成空闲而抢走画面。
     */
    fun isUnknown(pkg: String): Boolean = pkg == PKG_BAIDU && shown.contains(pkg)

    // ── 仲裁 ──────────────────────────────────────────

    /**
     * @param installed 已安装的地图包（按 [PRIORITY] 之外的顺序无所谓，内部会再排序）
     */
    fun resolve(installed: Collection<String>): Decision {
        val candidates = PRIORITY.filter { installed.contains(it) }
        if (candidates.isEmpty()) return Decision(null, "no-map")

        val cur = current
        // 规则 1：保持当前（正在导航 / 状态不明确）
        if (cur != null && candidates.contains(cur) &&
            (isNavigating(cur) || isUnknown(cur))
        ) {
            return Decision(cur, "keep-current(${stateOf(cur)})")
        }

        // 规则 2：唯一可靠导航方
        val navigating = candidates.filter { isNavigating(it) }
        if (navigating.size == 1) {
            current = navigating[0]
            return Decision(navigating[0], "single-navigator")
        }

        // 规则 3：多家并列 / 状态不明确 → 高德优先，其余按 PRIORITY
        val pick = candidates.first()
        current = pick
        return Decision(pick, if (navigating.size > 1) "ambiguous-prefer-amap" else "default-priority")
    }

    /** 清空仲裁结果（例如导航全部结束、或用户手动切换 VD 应用） */
    fun reset() {
        current = null
    }

    private fun stateOf(pkg: String): String = when {
        isNavigating(pkg) -> "nav"
        isUnknown(pkg) -> "unknown"
        else -> "idle"
    }
}
