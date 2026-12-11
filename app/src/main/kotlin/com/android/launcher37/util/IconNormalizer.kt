package com.android.launcher37.util
import com.android.launcher37.R
import com.android.launcher37.data.Store
import com.android.launcher37.util.IconCache
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.drawable.AdaptiveIconDrawable
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable

/**
 * 图标渲染管线（统一视觉规格）。
 *
 * 三种输出来源，最终都归一化为 128×128 像素、24% 圆角的位图：
 * 1. [normalizedIcon]      第三方应用图标（自适应/普通 drawable → 圆角归一化，透明图标补底）
 * 2. [normalizedGlyphIcon] 项目内自绘矢量图标 + 中性色底板（抽屉入口、布局入口等）
 * 3. [normalizedSplitIcon] 分屏组合图标（左右各半 + 斜切分割线）
 *
 * 自绘图标底板 = 功能色 → 同色深浅渐变，glyph 统一白色 56% 尺寸：
 * 不依赖任何字体字形，因此不会出现 emoji 在不同系统字体下「缺字变方框」的问题。
 *
 * 缓存：全部结果走 [IconCache]（按 bitmap 字节数统计，16MB 封顶）。
 */
object IconNormalizer {

    private const val NORM_SIZE = 128
    private const val CORNER_RADIUS = NORM_SIZE * 0.24f
    private const val BACKDROP_MIN_BRIGHTNESS = 150

    /** glyph 在底板内的占比（留出统一呼吸边距） */
    private const val GLYPH_FILL = 0.60f

    private const val SPLIT_SLANT_TOP = NORM_SIZE * 0.625f
    private const val SPLIT_SLANT_BOTTOM = NORM_SIZE * 0.375f

    @JvmStatic
    fun normalizedIcon(c: Context, id: String): Drawable? {
        val key = "id:$id"
        IconCache.normalizedCache().get(key)?.let { return it }
        val n = normalizeDrawable(c, Store.icon(c, id))
        if (n != null) IconCache.normalizedCache().put(key, n)
        return n
    }

    /**
     * 自绘矢量图标 → 圆角色块（底板色由 [tileColorRes] 指定）。
     * 与 emoji 渲染不同，这里只依赖 vector path，不依赖字体字形。
     */
    @JvmStatic
    @JvmOverloads
    fun normalizedGlyphIcon(c: Context, resId: Int, tileColorRes: Int = R.color.tile_neutral): Drawable? {
        val tile = try {
            c.getColor(tileColorRes)
        } catch (_: Exception) {
            c.resources.getColor(R.color.tile_neutral)
        }
        return tiledIcon(c, resId, tile)
    }

    /** 自绘矢量图标 → 指定底色的圆角色块 */
    @JvmStatic
    fun tiledIcon(c: Context, resId: Int, tileColor: Int): Drawable? {
        val key = "tile:$resId:$tileColor"
        IconCache.normalizedCache().get(key)?.let { return it }
        val glyph: Drawable = try {
            c.resources.getDrawable(resId, c.theme).mutate().apply {
                setTint(android.graphics.Color.WHITE)
            }
        } catch (_: Exception) {
            return null
        }
        val out = Bitmap.createBitmap(NORM_SIZE, NORM_SIZE, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        cv.drawRoundRect(
            RectF(0f, 0f, NORM_SIZE.toFloat(), NORM_SIZE.toFloat()),
            CORNER_RADIUS, CORNER_RADIUS, tilePaint(tileColor)
        )
        val size = (NORM_SIZE * GLYPH_FILL).toInt()
        val off = (NORM_SIZE - size) / 2
        glyph.setBounds(off, off, off + size, off + size)
        glyph.draw(cv)
        val result = BitmapDrawable(c.resources, out)
        IconCache.normalizedCache().put(key, result)
        return result
    }

    @JvmStatic
    fun normalizedSplitIcon(c: Context, leftId: String, rightId: String): Drawable? {
        val key = "split:$leftId|$rightId"
        IconCache.normalizedCache().get(key)?.let { return it }
        val left = normalizedIcon(c, leftId)
        val right = normalizedIcon(c, rightId)
        if (left !is BitmapDrawable || right !is BitmapDrawable) {
            return left ?: right
        }
        val lb = left.bitmap
        val rb = right.bitmap
        val out = Bitmap.createBitmap(NORM_SIZE, NORM_SIZE, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        drawBgGradient(c, cv)
        val size = (NORM_SIZE * 0.80f).toInt()
        val top = (NORM_SIZE - size) / 2
        val leftClip = android.graphics.Path().apply {
            moveTo(0f, 0f); lineTo(SPLIT_SLANT_TOP, 0f)
            lineTo(SPLIT_SLANT_BOTTOM, NORM_SIZE.toFloat()); lineTo(0f, NORM_SIZE.toFloat()); close()
        }
        val rightClip = android.graphics.Path().apply {
            moveTo(SPLIT_SLANT_TOP, 0f); lineTo(NORM_SIZE.toFloat(), 0f)
            lineTo(NORM_SIZE.toFloat(), NORM_SIZE.toFloat()); lineTo(SPLIT_SLANT_BOTTOM, NORM_SIZE.toFloat()); close()
        }
        cv.save(); cv.clipPath(leftClip)
        cv.drawBitmap(lb, null, Rect(0, top, size, top + size), paint); cv.restore()
        cv.save(); cv.clipPath(rightClip)
        cv.drawBitmap(rb, null, Rect(NORM_SIZE - size, top, NORM_SIZE, top + size), paint); cv.restore()
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = 0x99FFFFFF.toInt(); strokeWidth = 2f
        }
        cv.drawLine(SPLIT_SLANT_TOP, 0f, SPLIT_SLANT_BOTTOM, NORM_SIZE.toFloat(), line)
        val d = BitmapDrawable(c.resources, out)
        IconCache.normalizedCache().put(key, d)
        return d
    }

    /** 功能色底板：上亮下暗的同色渐变 + 顶部 1px 高光，避免纯色块的塑料感 */
    private fun tilePaint(tileColor: Int): Paint {
        val r = (tileColor shr 16) and 0xFF
        val g = (tileColor shr 8) and 0xFF
        val b = tileColor and 0xFF
        fun mix(v: Int, target: Int, k: Float) = (v + (target - v) * k).toInt().coerceIn(0, 255)
        val topColor = 0xFF000000.toInt() or
            (mix(r, 255, 0.16f) shl 16) or (mix(g, 255, 0.16f) shl 8) or mix(b, 255, 0.16f)
        val botColor = 0xFF000000.toInt() or
            (mix(r, 0, 0.12f) shl 16) or (mix(g, 0, 0.12f) shl 8) or mix(b, 0, 0.12f)
        return Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, NORM_SIZE.toFloat(), topColor, botColor, Shader.TileMode.CLAMP
            )
        }
    }

    /**
     * 采样图标主色（步长 7，仅统计 alpha ≥ 24 的像素），返回 `[r, g, b]`。
     *
     * @param fallback 无有效像素时的兜底 RGB
     */
    private fun averageColor(src: Bitmap, fallback: IntArray): IntArray {
        var r = 0; var g = 0; var b = 0; var n = 0
        val px = IntArray(src.width * src.height)
        src.getPixels(px, 0, src.width, 0, 0, src.width, src.height)
        var i = 0
        while (i < px.size) {
            if ((px[i] ushr 24) >= 24) {
                r += (px[i] shr 16) and 0xFF; g += (px[i] shr 8) and 0xFF; b += px[i] and 0xFF; n++
            }
            i += 7
        }
        return if (n > 0) intArrayOf(r / n, g / n, b / n) else fallback
    }

    /** 主色最大分量低于 [threshold] 时按比例提亮到该值（不改色相，上限 255） */
    private fun brightenToward(avg: IntArray, threshold: Int) {
        var max = maxOf(avg[0], avg[1], avg[2])
        if (max == 0) max = 1
        if (max < threshold) {
            val k = threshold / max.toFloat()
            avg[0] = minOf(255, (avg[0] * k).toInt())
            avg[1] = minOf(255, (avg[1] * k).toInt())
            avg[2] = minOf(255, (avg[2] * k).toInt())
        }
    }

    /** 主色 → 上亮下暗线性渐变（top = avg×1.15+8；bottom = avg×0.82），跨度 [height] */
    private fun gradientShader(avg: IntArray, height: Int): LinearGradient {
        val topR = minOf(255, (avg[0] * 1.15f + 8).toInt())
        val topG = minOf(255, (avg[1] * 1.15f + 8).toInt())
        val topB = minOf(255, (avg[2] * 1.15f + 8).toInt())
        val botR = (avg[0] * 0.82f).toInt()
        val botG = (avg[1] * 0.82f).toInt()
        val botB = (avg[2] * 0.82f).toInt()
        val topColor = 0xFF000000.toInt() or (topR shl 16) or (topG shl 8) or topB
        val botColor = 0xFF000000.toInt() or (botR shl 16) or (botG shl 8) or botB
        return LinearGradient(0f, 0f, 0f, height.toFloat(), topColor, botColor, Shader.TileMode.CLAMP)
    }

    internal fun normalizeDrawable(c: Context, d: Drawable?): Drawable? {
        if (d == null) return null
        return try {
            if (d is AdaptiveIconDrawable) return normalizeAdaptive(c, d)
            val w = d.intrinsicWidth
            val h = d.intrinsicHeight
            if (w <= 0 || h <= 0) return d
            val bmp = renderFitCenter(d, w, h)
            val result = if (needsBackdrop(bmp)) withBackdrop(c, bmp) else rounded(bmp)
            bmp.recycle()
            BitmapDrawable(c.resources, result)
        } catch (e: Exception) {
            d
        }
    }

    private fun needsBackdrop(bmp: Bitmap): Boolean {
        val s = bmp.width
        val pos = intArrayOf(s / 4, s / 2, 3 * s / 4)
        for (p in pos) {
            if ((bmp.getPixel(p, 1) ushr 24) < 24 || (bmp.getPixel(p, s - 2) ushr 24) < 24
                || (bmp.getPixel(1, p) ushr 24) < 24 || (bmp.getPixel(s - 2, p) ushr 24) < 24
            ) return true
        }
        return false
    }

    private fun withBackdrop(c: Context, src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        // 从图标像素提取主色生成渐变（本路径不混主题色，提亮阈值见 BACKDROP_MIN_BRIGHTNESS）
        val avg = averageColor(src, intArrayOf(230, 232, 237))
        brightenToward(avg, BACKDROP_MIN_BRIGHTNESS)
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = gradientShader(avg, src.height) }
        cv.drawRoundRect(RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()), CORNER_RADIUS, CORNER_RADIUS, bg)
        cv.drawBitmap(src, 0f, 0f, null)
        return out
    }

    private fun normalizeAdaptive(c: Context, d: AdaptiveIconDrawable): Drawable {
        val out = Bitmap.createBitmap(NORM_SIZE, NORM_SIZE, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        d.background?.let {
            it.setBounds(0, 0, NORM_SIZE, NORM_SIZE)
            it.draw(cv)
        }
        d.foreground?.let {
            val fw = it.intrinsicWidth
            val fh = it.intrinsicHeight
            val scaled = if (fw > 0 && fh > 0) renderFitCenter(it, fw, fh) else renderFullBounds(it)
            cv.drawBitmap(scaled, 0f, 0f, null)
            scaled.recycle()
        }
        val roundedOut = rounded(out)
        out.recycle()
        return BitmapDrawable(c.resources, roundedOut)
    }

    private fun renderFitCenter(d: Drawable, w: Int, h: Int): Bitmap {
        val bmp = Bitmap.createBitmap(NORM_SIZE, NORM_SIZE, Bitmap.Config.ARGB_8888)
        val scale = minOf(NORM_SIZE / w.toFloat(), NORM_SIZE / h.toFloat())
        val dw = Math.round(w * scale)
        val dh = Math.round(h * scale)
        val ox = (NORM_SIZE - dw) / 2
        val oy = (NORM_SIZE - dh) / 2
        d.setBounds(ox, oy, ox + dw, oy + dh)
        d.draw(Canvas(bmp))
        return bmp
    }

    private fun renderFullBounds(d: Drawable): Bitmap {
        val bmp = Bitmap.createBitmap(NORM_SIZE, NORM_SIZE, Bitmap.Config.ARGB_8888)
        d.setBounds(0, 0, NORM_SIZE, NORM_SIZE)
        d.draw(Canvas(bmp))
        return bmp
    }

    /**
     * 在画布上绘制 surfaceVariant→divider 渐变 + 圆角的图标背景卡（分屏图标底板用）。
     */
    private fun drawBgGradient(c: Context, cv: Canvas) {
        val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = LinearGradient(
                0f, 0f, 0f, NORM_SIZE.toFloat(),
                c.resources.getColor(R.color.surface_variant),
                c.resources.getColor(R.color.divider),
                Shader.TileMode.CLAMP
            )
        }
        cv.drawRoundRect(
            RectF(0f, 0f, NORM_SIZE.toFloat(), NORM_SIZE.toFloat()),
            CORNER_RADIUS, CORNER_RADIUS, bg
        )
    }

    internal fun rounded(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(src.width, src.height, Bitmap.Config.ARGB_8888)
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = android.graphics.BitmapShader(
                src, android.graphics.Shader.TileMode.CLAMP, android.graphics.Shader.TileMode.CLAMP
            )
        }
        Canvas(out).drawRoundRect(
            RectF(0f, 0f, src.width.toFloat(), src.height.toFloat()),
            CORNER_RADIUS, CORNER_RADIUS, p
        )
        return out
    }
}
