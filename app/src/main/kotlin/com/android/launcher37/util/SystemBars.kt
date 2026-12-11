package com.android.launcher37.util

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager

/**
 * 系统栏统一策略：本项目**不使用系统状态栏**，改由桌面自绘 60px 顶栏
 * （[com.android.launcher37.home.SystemStatusBar]），因此这里把系统状态栏/导航栏
 * 一并隐藏，并让内容延展到整块面板。
 *
 * 为什么不只设 `windowFullscreen`：车机/模拟器上 SystemUI 在窗口重新获得焦点、
 * 下拉通知、切换 Activity 后可能把状态栏重新显示出来（顶部多出一条，桌面画布被压矮）。
 * 因此 `IMMERSIVE_STICKY` + 每次获得焦点重新隐藏，才能保证 1280×720 面板始终是
 * 完整的 1280×720 画布。
 */
object SystemBars {

    /** 隐藏系统状态栏/导航栏（幂等，可重复调用） */
    @JvmStatic
    fun hide(activity: Activity) {
        try {
            val window = activity.window
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.setDecorFitsSystemWindows(false)
                val controller = window.insetsController
                controller?.apply {
                    hide(WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars())
                    systemBarsBehavior =
                        WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                }
            } else {
                legacyHide(window)
            }
            // 兼容层：部分定制 ROM 只认 FLAG_FULLSCREEN
            window.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
        } catch (_: Exception) {
            // 系统栏隐藏失败不影响桌面渲染（最坏情况是多一条系统状态栏）
        }
    }

    @Suppress("DEPRECATION")
    private fun legacyHide(window: Window) {
        window.decorView.systemUiVisibility = (
            View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_FULLSCREEN
                or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            )
    }
}
