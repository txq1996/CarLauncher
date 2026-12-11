package com.android.launcher37.home.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import com.android.launcher37.R

/**
 * VD 卡片外框叠加层。
 *
 * VD 画面由 [android.view.SurfaceView] 承载，它是独立图层，会盖住 Widget 背景的描边，
 * 所以运行时卡片边框完全看不见；同时 SurfaceView 也不受 View 的圆角裁剪约束。
 * 这里在视频之上补两件事：
 *  1) 用画布底色把圆角矩形之外的四个直角「啃掉」，让视频窗口看起来和其它卡片一样是 18px 圆角；
 *  2) 按其它卡片同样的规格描边（1px divider + 18px 圆角），并在内侧压一像素极淡暗线，
 *     保证在明亮画面（如地图白底）上边界依然可见。
 */
class VdFrameOverlay @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    /** 与 WidgetView.setCardBackground / bg_pip_frame 保持一致：18px 圆角 */
    private val corner = 14f

    private val rect = RectF()
    private val maskPath = Path()
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        // 纯装饰层：不参与触摸，避免挡住视频区域的点击
        isClickable = false
        isFocusable = false
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        rect.set(0f, 0f, w, h)

        // 1) 圆角外区域用画布底色遮掉（视频图层无法被 View 裁剪，只能靠遮挡）
        maskPath.reset()
        maskPath.fillType = Path.FillType.EVEN_ODD
        maskPath.addRect(rect, Path.Direction.CW)
        maskPath.addRoundRect(rect, corner, corner, Path.Direction.CW)
        paint.style = Paint.Style.FILL
        paint.color = context.getColor(R.color.background)
        canvas.drawPath(maskPath, paint)

        // 2) 内侧一像素极淡暗线：画面明暗不定，纯靠 1px 浅色描边在白色地图上几乎看不出边界，
        //    所以贴边再压一道淡暗线（再外扩 1px 收尾，避免出现生硬的双线）
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = 0x24000000
        canvas.drawRoundRect(
            rect.left + 1.5f, rect.top + 1.5f, rect.right - 1.5f, rect.bottom - 1.5f,
            corner - 1f, corner - 1f, paint
        )
        paint.color = 0x12000000
        canvas.drawRoundRect(
            rect.left + 2.5f, rect.top + 2.5f, rect.right - 2.5f, rect.bottom - 2.5f,
            corner - 1.5f, corner - 1.5f, paint
        )

        // 3) 卡片描边：与其它卡片同色同宽（1px divider / 18px 圆角）
        paint.color = context.getColor(R.color.divider)
        canvas.drawRoundRect(
            rect.left + 0.5f, rect.top + 0.5f, rect.right - 0.5f, rect.bottom - 0.5f,
            corner, corner, paint
        )
    }
}
