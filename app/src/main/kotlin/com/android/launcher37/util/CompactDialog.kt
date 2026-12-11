package com.android.launcher37.util

import android.app.AlertDialog
import android.content.Context
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import com.android.launcher37.R

/**
 * 紧凑对话框骨架（px 定值，替代系统 `AlertDialog` 的 sp 大标题/大正文）。
 *
 * `SettingsActivity` / `DesignerController` / `UpdateDelegate` 三处原先各写一遍同一套
 * 标题（14px、内边距 18/9/18/3）、正文（15px、内边距 18/12/18/0）、按钮行
 * （gravity=END、内边距 18/12/12/6）与“`surface_highlight` 背景 + 屏宽百分比”外壳。
 *
 * 三处内容模型不同（多按钮 / 可滚动列表），故这里只收敛**视觉规格**，
 * 内容装配仍由调用方决定；宽度比例因三处原本不同（0.5 / 0.55）保留为参数。
 */
object CompactDialog {

    /** 标题行：20px 粗体、主文字色、内边距 22/18/22/6 */
    @JvmStatic
    fun title(ctx: Context, text: String): TextView = TextView(ctx).apply {
        this.text = text
        setTextColor(ctx.resources.getColor(R.color.foreground, ctx.theme))
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 20f)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        includeFontPadding = false
        setPadding(22, 18, 22, 6)
    }

    /** 正文：17px、主文字色、内边距 22/10/22/0 */
    @JvmStatic
    fun message(ctx: Context, text: String): TextView = TextView(ctx).apply {
        this.text = text
        setTextColor(ctx.resources.getColor(R.color.foreground, ctx.theme))
        setTextSize(TypedValue.COMPLEX_UNIT_PX, 17f)
        setLineSpacing(3f, 1f)
        includeFontPadding = false
        setPadding(22, 10, 22, 0)
    }

    /** 通用按钮（[ThemeButtonUtil] 样式），点击即回调（是否 dismiss 由调用方决定） */
    @JvmStatic
    fun button(ctx: Context, text: String, onClick: () -> Unit): Button = Button(ctx).apply {
        this.text = text
        ThemeButtonUtil.apply(this)
        setOnClickListener { onClick() }
    }

    /** 底部按钮行：gravity=END、内边距 22/16/18/14，按钮间留 8px */
    @JvmStatic
    fun buttonRow(ctx: Context, vararg buttons: View): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.END
        setPadding(22, 16, 18, 14)
        for ((index, b) in buttons.withIndex()) {
            if (index > 0) {
                (b.layoutParams as? LinearLayout.LayoutParams)?.let { it.marginStart = 8 }
                    ?: run { b.layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = 8 } }
            }
            addView(b)
        }
    }

    /**
     * 统一外壳：`surface_highlight` 背景 → `show()` → 按屏宽比例 `setLayout`。
     * 三处原实现完全一致（仅宽度比例不同）；调用方需先 `AlertDialog.Builder.setView(root)`。
     *
     * @param dialog 已 create 的对话框（null 时直接返回）
     * @param widthFraction 宽度占屏宽比例（按钮型 0.5，列表型 0.55）
     */
    @JvmStatic
    fun showAndSize(dialog: AlertDialog?, widthFraction: Float) {
        if (dialog == null) return
        val dm = dialog.context.resources.displayMetrics
        dialog.window?.setBackgroundDrawableResource(R.drawable.bg_dialog_panel)
        dialog.show()
        dialog.window?.setLayout(
            (dm.widthPixels * widthFraction).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }
}
