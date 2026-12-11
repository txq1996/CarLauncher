package com.android.launcher37.util

import android.content.Context
import android.content.Intent
import android.widget.Toast
import com.android.launcher37.LauncherActivity
import kotlin.math.roundToInt

/**
 * 零散 UI 小工具：统一的 toast / dp 换算 / 回桌面与重启桌面 Intent。
 *
 * 这几件事原先在 5 处（toast 包装）、3 处（dp→px）、4 处（HOME / 重启 Intent）
 * 各写一遍，收敛到这里避免时长、flags、取整方式出现偏差。
 */
object Ui {

    /** 短 toast：全项目统一提示入口 */
    @JvmStatic
    fun toast(context: Context, msg: String) {
        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
    }

    /** dp → px（四舍五入，与设置页原有 `+0.5f` 取整一致） */
    @JvmStatic
    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density).roundToInt()

    /**
     * 把 TextView 的 start 图标缩放到 [sizePx]。
     *
     * 矢量图固有尺寸是 24dp，直接放进 30px 高的胶囊按钮会顶满高度；
     * 统一在代码里设 bounds，保证工具栏/操作条图标大小一致。
     */
    @JvmStatic
    fun scaleStartIcon(tv: android.widget.TextView, sizePx: Int) {
        val d = tv.compoundDrawablesRelative
        val left = d.getOrNull(0) ?: return
        left.setBounds(0, 0, sizePx, sizePx)
        tv.setCompoundDrawablesRelative(left, d.getOrNull(1), d.getOrNull(2), d.getOrNull(3))
    }

    /** 回桌面：`ACTION_MAIN + CATEGORY_HOME + NEW_TASK`（本 launcher 即 HOME 应用） */
    @JvmStatic
    fun goHome(context: Context) {
        try {
            context.startActivity(
                Intent(Intent.ACTION_MAIN)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Exception) {
            // 无 HOME 应用时静默
        }
    }

    /**
     * 重启桌面：`CLEAR_TASK + NEW_TASK` 重建 [LauncherActivity]。
     *
     * 进程保留 → `:pip` 与导航不受影响；带 HOME category 保证重启后进桌面，
     * 而不是走"其他 App 上弹悬浮窗"的分支（见 LauncherActivity.onCreate）。
     */
    @JvmStatic
    fun restartLauncher(context: Context) {
        try {
            context.startActivity(
                Intent(context, LauncherActivity::class.java)
                    .addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
            )
        } catch (_: Exception) {
            // 启动失败静默
        }
    }
}
