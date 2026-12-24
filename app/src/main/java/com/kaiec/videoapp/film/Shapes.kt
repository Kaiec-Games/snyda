package com.kaiec.videoapp.film

import android.graphics.Canvas
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Outline of a shape that fills [r]. */
fun Shape.path(r: RectF): Path = Path().also { p ->
    val m = min(r.width(), r.height())
    fun star(points: Int, inner: Float) {
        for (i in 0 until points * 2) {
            val a = PI * i / points - PI / 2; val k = if (i % 2 == 0) 1f else inner
            val x = r.centerX() + r.width() / 2 * k * cos(a).toFloat(); val y = r.centerY() + r.height() / 2 * k * sin(a).toFloat()
            if (i == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
    }
    when (this) {
        Shape.RECT, Shape.INSTANT -> p.addRect(r, Path.Direction.CW)
        Shape.ROUNDED -> p.addRoundRect(r, m * 0.14f, m * 0.14f, Path.Direction.CW)
        Shape.CIRCLE -> p.addOval(r, Path.Direction.CW)
        Shape.ARCH -> { val k = min(r.width() / 2, r.height()); p.addRoundRect(r, floatArrayOf(r.width() / 2, k, r.width() / 2, k, 0f, 0f, 0f, 0f), Path.Direction.CW) }
        Shape.STAR -> star(5, 0.45f)
        Shape.BADGE -> star(18, 0.88f)
        Shape.HEART -> {
            // drawn in a square of 100, then stretched
            p.moveTo(50f, 100f)
            p.cubicTo(15f, 72f, 0f, 52f, 0f, 29f); p.cubicTo(0f, 11f, 13f, 0f, 27f, 0f); p.cubicTo(37f, 0f, 46f, 6f, 50f, 16f)
            p.cubicTo(54f, 6f, 63f, 0f, 73f, 0f); p.cubicTo(87f, 0f, 100f, 11f, 100f, 29f); p.cubicTo(100f, 52f, 85f, 72f, 50f, 100f); p.close()
            p.transform(Matrix().apply { setScale(r.width() / 100, r.height() / 100); postTranslate(r.left, r.top) })
        }
    }
}

/** The part of a shape that the picture fills; only an instant photo keeps a border free. */
fun Shape.inner(r: RectF) = if (this != Shape.INSTANT) r else { val b = r.width() * 0.06f; RectF(r.left + b, r.top + b, r.right - b, r.bottom - min(r.width() * 0.22f, r.height() * 0.4f)) }

/** Where the picture of a card goes on a frame of w x h. */
fun Scene.area(w: Float, h: Float): RectF = window?.let { a -> a.shape.inner(a.outer(w, h)) } ?: RectF(0f, 0f, w, h)
private fun Window.outer(w: Float, h: Float) = RectF((x - width / 2) * w, (y - height / 2) * h, (x + width / 2) * w, (y + height / 2) * h)

object Shapes {
    fun paint(b: Backdrop, cv: Canvas, w: Float, h: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG); val m = min(w, h)
        p.color = b.a
        if (b.pattern == Pattern.GRADIENT) p.shader = LinearGradient(0f, 0f, w, h, b.a, b.b, Shader.TileMode.CLAMP)
        cv.drawRect(0f, 0f, w, h, p); p.shader = null; p.color = b.b
        when (b.pattern) {
            Pattern.CHECKS -> { val k = m / 6; for (i in 0..(w / k).toInt()) for (j in 0..(h / k).toInt()) if ((i + j) % 2 == 1) cv.drawRect(i * k, j * k, (i + 1) * k, (j + 1) * k, p) }
            Pattern.STRIPES -> { val k = m / 9; cv.save(); cv.clipRect(0f, 0f, w, h); p.strokeWidth = k; p.style = Paint.Style.STROKE; var x = -h; while (x < w + k) { cv.drawLine(x, h + k, x + h + 2 * k, -k, p); x += k * 2.83f }; cv.restore() }
            Pattern.DOTS -> { val k = m / 7; var j = 0; while (j * k * 0.5f < h + k) { var x = if (j % 2 == 0) 0f else k / 2; while (x < w + k) { cv.drawCircle(x, j * k * 0.5f, k * 0.13f, p); x += k }; j++ } }
            else -> {}
        }
    }

    /** Colours running round a point, once in three seconds. */
    fun wheel(x: Float, y: Float, t: Long, color: Int?): Shader {
        val c = if (color == null) intArrayOf(0xFFFF4FA3.toInt(), 0xFF8B5CF6.toInt(), 0xFF2EE6F5.toInt(), 0xFFC6FF4A.toInt(), 0xFFFFD84D.toInt(), 0xFFFF4FA3.toInt()) else intArrayOf(color, color and 0x00FFFFFF or 0x30000000, color, color and 0x00FFFFFF or 0x30000000, color)
        return SweepGradient(0f, 0f, c, null).apply { setLocalMatrix(Matrix().apply { setRotate(t % 3000 * 0.12f); postTranslate(x, y) }) }
    }

    /** Lines and light along the edge of a card's picture, or of the whole frame. */
    fun around(cv: Canvas, fx: List<Fx>, window: Path?, w: Float, h: Float, t: Long?, pulse: Float) {
        val m = min(w, h); val path = window ?: Path().apply { addRect(0f, 0f, w, h, Path.Direction.CW) }
        for (f in fx.sortedBy { it.kind != Effect.VIGNETTE }) {
            val k = if (f.beat && t != null) 0.3f + 0.7f * pulse else 1f
            // half of a line round the whole frame lies outside
            val line = m * (0.008f + 0.04f * f.amount) * k * (if (window == null) 2f else 1f)
            val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = line; strokeJoin = if (window == null) Paint.Join.MITER else Paint.Join.ROUND; color = f.tint }
            when (f.kind) {
                Effect.OUTLINE -> cv.drawPath(path, p)
                Effect.RING -> { val r = RectF(); path.computeBounds(r, true); p.shader = wheel(r.centerX(), r.centerY(), t ?: 0, f.color); cv.drawPath(path, p) }
                Effect.GLOW -> if (window == null) cv.drawBitmap(edgeLight(false, f.amount, w, h), null, RectF(0f, 0f, w, h), Paint(Paint.FILTER_BITMAP_FLAG).apply { color = f.tint; alpha = (255 * k).toInt() }) else {
                    val r = m * (0.04f + 0.12f * f.amount); p.alpha = (255 * k).toInt(); p.maskFilter = BlurMaskFilter(r, BlurMaskFilter.Blur.NORMAL); p.strokeWidth = r * 1.1f; cv.drawPath(path, p)
                    p.maskFilter = null; p.strokeWidth = m * 0.008f; p.color = -1; p.alpha = (230 * k).toInt(); cv.drawPath(path, p)
                }
                Effect.VIGNETTE -> cv.drawBitmap(edgeLight(true, 1f, w, h), null, RectF(0f, 0f, w, h), Paint(Paint.FILTER_BITMAP_FLAG).apply { color = 0xFF000000.toInt(); alpha = (255 * 0.95f * f.amount * k).toInt() })
                else -> {}
            }
        }
    }

    private val lights = android.util.LruCache<String, Bitmap>(24)
    /** Soft light or shade along the edges of the frame. It has no details, so it is drawn small, and only once. */
    private fun edgeLight(corners: Boolean, amount: Float, w: Float, h: Float): Bitmap {
        val a = (amount * 20).roundToInt() / 20f; val key = "$corners $a ${(w / h * 100).toInt()}"
        return lights[key] ?: run {
            val k = 200 / max(w, h); val bw = (w * k).toInt().coerceAtLeast(2); val bh = (h * k).toInt().coerceAtLeast(2); val m = min(bw, bh)
            Bitmap.createBitmap(bw, bh, Bitmap.Config.ALPHA_8).also { b ->
                val cv = Canvas(b); val p = Paint(Paint.ANTI_ALIAS_FLAG); val r = m * (0.04f + 0.12f * a)
                if (corners) { p.shader = RadialGradient(0f, 0f, 1f, intArrayOf(0, 0, -1), floatArrayOf(0f, 0.45f, 1f), Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(bw * 0.74f, bh * 0.74f); postTranslate(bw / 2f, bh / 2f) }) }; cv.drawRect(0f, 0f, bw.toFloat(), bh.toFloat(), p) }
                else { p.style = Paint.Style.STROKE; p.strokeWidth = r * 1.1f; p.maskFilter = BlurMaskFilter(r, BlurMaskFilter.Blur.NORMAL); cv.drawRect(0f, 0f, bw.toFloat(), bh.toFloat(), p) }
                lights.put(key, b)
            }
        }
    }

    private val hole = Paint(Paint.ANTI_ALIAS_FLAG).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR) }

    /** Covers everything around the picture of a card, and leaves its shape open. */
    fun surround(s: Scene, cv: Canvas, w: Float, h: Float, margin: Float = 1f) {
        val a = s.window ?: return
        val layer = cv.saveLayer(null, null)
        cv.save(); cv.scale(margin, margin, w / 2, h / 2); paint(s.back ?: Backdrop(), cv, w, h); cv.restore()
        if (a.shape == Shape.INSTANT) cv.drawRect(a.outer(w, h), paper)
        cv.drawPath(a.shape.path(s.area(w, h)), hole)
        cv.restoreToCount(layer)
    }

    val paper = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFDFBF7.toInt(); setShadowLayer(12f, 0f, 4f, 0x40000000) }
}
