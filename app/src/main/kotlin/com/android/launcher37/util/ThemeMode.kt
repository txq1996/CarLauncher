package com.android.launcher37.util

import android.content.Context
import android.content.res.Configuration
import com.android.launcher37.SettingsActivity

/**
 * 主题日/夜模式：AUTO（跟随系统 uiMode，默认）/ 强制日 / 强制夜。
 *
 * 不引入新配色，只在资源解析入口覆盖 uiMode 的夜位，`values-night` /
 * `drawable-night-nodpi` 等限定符资源随之切换：
 * - Activity 侧：[applyTo] 在 `applyOverrideConfiguration`（资源创建前）写入强制夜位；
 *   configChanges 含 uiMode 的 Activity 在系统日夜翻转时由框架以系统配置刷新资源，
 *   [reassert] 在 onConfigurationChanged 里把夜位改回（未漂移则 no-op）。
 * - 无 Activity 上下文的取色方（DrawerOverlay 悬浮窗）：[wrap] 包一层带强制夜位的
 *   configuration context，使取色与布局解析跟桌面侧一致。
 *
 * AUTO 模式下三个入口均为 no-op，行为与纯跟随系统完全一致。
 */
object ThemeMode {

    /** 跟随系统日夜（默认） */
    const val MODE_AUTO = 0
    /** 强制日间 */
    const val MODE_DAY = 1
    /** 强制夜间 */
    const val MODE_NIGHT = 2

    @JvmStatic
    fun mode(c: Context): Int = Prefs.of(c).getInt(SettingsActivity.KEY_THEME_MODE, MODE_AUTO)

    /**
     * 把强制日/夜写进 override 配置的 uiMode 夜位（AUTO 不动）。
     * 必须在 `super.applyOverrideConfiguration` 之前调用：ContextThemeWrapper 会
     * 立即拷贝传入的 Configuration。
     */
    @JvmStatic
    fun applyTo(overrideConfiguration: Configuration, mode: Int) {
        val night = when (mode) {
            MODE_DAY -> Configuration.UI_MODE_NIGHT_NO
            MODE_NIGHT -> Configuration.UI_MODE_NIGHT_YES
            else -> return
        }
        overrideConfiguration.uiMode =
            (overrideConfiguration.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or night
    }

    /**
     * 重申强制模式：读 SP，本 Activity 的 token-scoped 资源夜位与目标不一致时改写
     * （不影响其他 Activity / Application 资源），返回是否发生了改写。
     *
     * 调用时机（三者均需要，缺一会漏）：
     * - Activity onCreate 最前：inflate 前保证首帧配色正确；
     * - onConfigurationChanged 的 super 之后：系统日夜翻转时框架以系统配置刷新资源；
     * - 首帧焦点到达（onWindowFocusChanged）：窗口首帧派发的 merged configuration
     *   可能以系统 uiMode 覆盖前两步的改写（CLEAR_TASK 重建实测如此）。
     * 返回 true 时调用方需重刷依赖资源配置的界面（状态栏/背景/onThemeChange）。
     */
    @JvmStatic
    fun reassert(c: Context): Boolean {
        val m = mode(c)
        if (m == MODE_AUTO) return false
        val res = c.resources
        val want = if (m == MODE_NIGHT) Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO
        if ((res.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == want) return false
        val conf = Configuration(res.configuration)
        conf.uiMode = (conf.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or want
        @Suppress("DEPRECATION")
        res.updateConfiguration(conf, res.displayMetrics)
        return true
    }

    /**
     * 给 application context 包一层带强制夜位的 configuration context
     * （AUTO 原样返回）。仅用于自绘悬浮窗等无 Activity 归属的取色方，
     * 一次性包好传给下游（视图创建/布局解析/图标加载共用），保证整链一致。
     */
    @JvmStatic
    fun wrap(c: Context): Context {
        val m = mode(c)
        if (m == MODE_AUTO) return c
        val conf = Configuration(c.resources.configuration)
        applyTo(conf, m)
        return c.createConfigurationContext(conf)
    }
}
