package com.android.launcher37.home.widget

/**
 * 全局密度开关：由 [LayoutRepository] 在加载布局时写入，卡片背景据此决定是否无缝。
 *
 * - `seamless = true`：默认布局（margin=0、gap=0），卡片直角、无描边，
 *   靠 1px 分隔线分栏，内容占满整屏；
 * - `seamless = false`：自定义/经典布局，保留 14px 圆角 + 1px 描边的卡片语义。
 */
object UiDensity {

    @Volatile
    var seamless: Boolean = false
        private set

    /** 由布局的 margin/gap 推导：两者都为 0 视为无缝 */
    fun fromLayout(margin: Int, gap: Int) {
        seamless = (margin <= 0 && gap <= 0)
    }
}
