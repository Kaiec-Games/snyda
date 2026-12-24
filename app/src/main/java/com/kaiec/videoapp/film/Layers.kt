package com.kaiec.videoapp.film

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.text.Layout
import android.text.SpannableString
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.ReplacementSpan
import android.util.LruCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.core.content.res.ResourcesCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin

/** Draws texts and stickers. The editor and the export both use this, so they look the same. */
object Layers {
    private val images = object : LruCache<String, Bitmap>(48 shl 20) { override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount }
    private const val INK = 0xFF0E0A1F.toInt()

    private fun image(filmId: String, name: String): Bitmap? = images[name]
        ?: BitmapFactory.decodeFile(File(Films.stickersDir(filmId), name).path)?.also { images.put(name, it) }

    /** Setting the weight builds a typeface anew, which is far too slow for every frame. */
    private val paints = java.util.concurrent.ConcurrentHashMap<Style, TextPaint>()
    private fun paint(c: Context, l: Layer, w: Float, h: Float) = TextPaint(paints.getOrPut(l.style) { TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = ResourcesCompat.getFont(c, l.style.font)
        l.style.weight?.let { fontVariationSettings = "'wght' $it" }
    } }).apply {
        textSize = minOf(w, h) * 0.095f * l.style.size; color = l.color
    }

    /** A larger € that stands on the line like the digits. Leaves the height of the line alone, unlike a size span. */
    private class Euro(val k: Float, val hidden: Boolean) : ReplacementSpan() {
        override fun getSize(p: Paint, text: CharSequence, start: Int, end: Int, fm: Paint.FontMetricsInt?): Int { fm?.let(p::getFontMetricsInt); return (p.measureText("€") * k).roundToInt() }
        override fun draw(cv: Canvas, text: CharSequence, start: Int, end: Int, x: Float, top: Int, y: Int, bottom: Int, p: Paint) {
            if (hidden) return
            val old = p.textSize; p.textSize = old * k; cv.drawText("€", x, y + old * (k - 1) * 0.26f, p); p.textSize = old
        }
    }

    /** [chars] = how much of the text has been typed; the rest keeps its place but stays invisible. */
    private fun layout(c: Context, l: Layer, w: Float, h: Float, chars: Int = Int.MAX_VALUE): StaticLayout {
        val p = paint(c, l, w, h)
        // Wrap to the frame, but never inside a word: then the user can see it is too big and shrink it
        val width = max(word(p, l), w * (l.wrap ?: 0.88f) / fit(p, l, w))
        val text = SpannableString(l.text).apply {
            if (chars < length) setSpan(ForegroundColorSpan(0), chars, length, 0)
            if (l.style.euro != 1f) forEachIndexed { i, x -> if (x == '€') setSpan(Euro(l.style.euro, i >= chars), i, i + 1, 0) }
        }
        return StaticLayout.Builder.obtain(text, 0, text.length, p, width.toInt())
            .setAlignment(when (l.align) { Align.LEFT -> Layout.Alignment.ALIGN_NORMAL; Align.CENTER -> Layout.Alignment.ALIGN_CENTER; Align.RIGHT -> Layout.Alignment.ALIGN_OPPOSITE })
            .setBreakStrategy(android.graphics.text.LineBreaker.BREAK_STRATEGY_BALANCED).build()
    }
    private fun word(p: TextPaint, l: Layer) = l.text.split(Regex("\\s+")).maxOf { x -> p.measureText(x) + x.count { it == '€' } * p.measureText("€") * (l.style.euro - 1) } + 2

    /** Templates don't know how long a name will be, so their texts shrink until the longest word fits. */
    private fun fit(p: TextPaint, l: Layer, w: Float) = if (l.wrap == null) l.scale else minOf(l.scale, w * l.wrap / word(p, l))

    private val sizes = LruCache<List<Any?>, Size>(300)
    /** Size on a frame of w x h, before rotation. */
    fun size(c: Context, filmId: String, l: Layer, w: Float, h: Float): Size {
        if (l.shape != null) { val k = minOf(w, h) * 0.42f * l.scale; return Size(k, k * l.ratio) }
        if (l.image != null) {
            val b = image(filmId, l.image) ?: return Size(minOf(w, h) * 0.2f, minOf(w, h) * 0.2f)
            val k = minOf(w, h) * 0.42f * l.scale / max(b.width, b.height)
            return Size(b.width * k, b.height * k)
        }
        val key = listOf(l.text, l.style, l.scale, l.wrap, w, h)
        return sizes[key] ?: run {
            val s = layout(c, l, w, h); val k = fit(s.paint, l, w)
            Size((0 until s.lineCount).maxOf { s.getLineWidth(it) } * k, s.height * k).also { sizes.put(key, it) }
        }
    }

    /** Middle of a layer. Texts that line up with an edge grow away from it. */
    fun centre(l: Layer, s: Size, w: Float, h: Float) = Offset(l.x * w + if (!l.isText) 0f else when (l.align) { Align.LEFT -> s.width / 2; Align.CENTER -> 0f; Align.RIGHT -> -s.width / 2 }, l.y * h)

    private const val ENTER = 420L
    /** Texts are typed quickly enough that long ones don't take forever. */
    fun enterMs(l: Layer): Long = l.pace ?: if (l.enter == Enter.TYPE) minOf(l.text.length * 55L, 1600L).coerceAtLeast(1) else ENTER
    private fun Layer.leaves(t: Long) = until != null && t >= until - (pace ?: ENTER)
    private val Layer.exit get() = leave ?: enter

    /** How far a layer has appeared at a time of its card: 0 = not there, 1 = there. */
    fun presence(l: Layer, t: Long): Float {
        fun p(ms: Long, e: Enter, len: Long) = if (e == Enter.NONE) (if (ms >= 0) 1f else 0f) else (ms / len.toFloat()).coerceIn(0f, 1f)
        val come = p(t - l.at, l.enter, enterMs(l))
        return if (!l.leaves(t)) come else if (t >= l.until!!) 0f else minOf(come, p(l.until - t, l.exit, l.pace ?: ENTER))
    }

    /** Whether a layer looks different from one frame to the next. */
    fun moving(l: Layer, t: Long) = presence(l, t).let { it > 0f && it < 1f } || (t >= l.at && (l.until == null || t < l.until) && l.fx.any { it.moves && when {
        it.kind == Effect.COUNT -> t < l.at + it.countMs() + 60
        // nothing happens between two bursts or gleams
        it.kind in PAUSING && !it.beat -> it.optic(t - l.at, 0, 0f) != null
        else -> true
    } })
    private val PAUSING = listOf(Effect.GLITCH, Effect.SHINE)

    /**
     * Draws the layers of a card. [t] is the time since the card began; null shows everything as it is
     * when all have arrived, for editing. [blanks] also shows where pictures are still missing. [pulse] is
     * the beat of the music at this moment.
     */
    fun draw(c: Context, cv: Canvas, filmId: String, layers: List<Layer>, w: Float, h: Float, t: Long? = null, blanks: Boolean = false, pulse: Float = 0f) {
        for (l in layers) {
            if (l.isText && l.text.isBlank()) continue
            // nothing around a picture that is still missing
            if (l.isPicture && l.image == null && !blanks) continue
            val blur = l.fx.find { it.kind == Effect.BLUR }
            if (blur == null || t == null || presence(l, t).let { it <= 0f || it >= 1f } || (if (l.leaves(t)) l.exit else l.enter) in STILL) { one(c, cv, filmId, l, w, h, t, blanks, pulse); continue }
            // like a camera whose shutter stays open for a while: the sum of what was there in the meantime
            val open = (20 + 70 * blur.amount).toLong(); val m = minOf(w, h)
            // glow and shadow need room
            val room = -m * (if (l.fx.size > 1) 0.12f else 0.03f); val now = reach(c, filmId, l, w, h, t).apply { inset(room, room) }
            val area = reach(c, filmId, l, w, h, t - open).apply { inset(room, room); union(now) }
            if (!area.intersect(0f, 0f, w, h)) continue
            // nobody sees details in it: half the size will do, and only where the layer passes
            val k = minOf(1f, 540f / m) * 0.6f
            fun sheet(r: RectF) = Bitmap.createBitmap((r.width() * k).toInt().coerceAtLeast(1), (r.height() * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
            fun on(o: Canvas, r: RectF, at: Long) { o.scale(k, k); o.translate(-r.left, -r.top); one(c, o, filmId, l, w, h, at, blanks, pulse) }
            val b = sheet(area); val o = Canvas(b)
            if ((if (l.leaves(t)) l.exit else l.enter) in SLIDING) {
                // it looks the same all the way, so it is drawn once and then pushed along
                val once = sheet(now); on(Canvas(once), now, t); val r0 = reach(c, filmId, l, w, h, t)
                for (i in 0 until 15) { val r = reach(c, filmId, l, w, h, t - open * i / 15); o.drawBitmap(once, (now.left + r.left - r0.left - area.left) * k, (now.top + r.top - r0.top - area.top) * k, SHARE[0]) }
            } else for (i in 0 until 5) { val part = o.saveLayer(null, SHARE[1]); on(o, area, t - open * i / 5); o.restoreToCount(part) }
            cv.drawBitmap(b, null, area, Paint(Paint.FILTER_BITMAP_FLAG))
        }
    }
    /** How far a layer that slides is from its place: it comes from outside the frame, however large and turned it is. */
    private fun slide(way: Enter, away: Float, at: Offset, far: Float, w: Float, h: Float) = when (way) {
        Enter.LEFT -> Offset(-(at.x + far) * away, 0f); Enter.RIGHT -> Offset((w - at.x + far) * away, 0f)
        Enter.TOP -> Offset(0f, -(at.y + far) * away); Enter.BOTTOM -> Offset(0f, (h - at.y + far) * away)
        else -> Offset.Zero
    }
    /** Where a layer that comes or goes can be seen at this moment, generously. */
    private fun reach(c: Context, filmId: String, l: Layer, w: Float, h: Float, t: Long): RectF {
        val s = size(c, filmId, l, w, h); val far = kotlin.math.hypot(s.width, s.height) / 2; val leaving = l.leaves(t); val way = if (leaving) l.exit else l.enter
        val away = 1 - (if (leaving) Ease.SOFT else l.ease ?: Ease.SOFT).at(presence(l, t)); val at = centre(l, s, w, h); val p = at + slide(way, away, at, far, w, h)
        val r = far * when (way) { Enter.STAMP -> 1 + 2.2f * maxOf(away, 0f); Enter.POP -> 1.6f; else -> 1.1f }
        // what only slides keeps its shape, and texts are flat
        val a = Math.toRadians(l.rotation.toDouble()); val sin = abs(sin(a)).toFloat(); val cos = abs(cos(a)).toFloat(); val flat = way in SLIDING
        val rx = if (flat) (s.width * cos + s.height * sin) / 2 else r; val ry = if (flat) (s.width * sin + s.height * cos) / 2 else r
        return RectF(p.x - rx, p.y - ry, p.x + rx, p.y + ry)
    }
    /** These come without moving. */
    private val STILL = listOf(Enter.NONE, Enter.FADE, Enter.TYPE)
    private val SLIDING = listOf(Enter.LEFT, Enter.RIGHT, Enter.TOP, Enter.BOTTOM)
    /** One of fifteen, one of five. */
    private val SHARE by lazy { listOf(17, 51).map { Paint().apply { alpha = it; xfermode = PorterDuffXfermode(PorterDuff.Mode.ADD) } } }

    private fun one(c: Context, cv: Canvas, filmId: String, l0: Layer, w: Float, h: Float, t: Long?, blanks: Boolean, pulse: Float) {
            val here = if (t == null) 1f else presence(l0, t)
            if (here <= 0f) return
            val s = size(c, filmId, l0, w, h); val at = centre(l0, s, w, h)
            val count = l0.fx.find { it.kind == Effect.COUNT }
            val l = if (t == null || count == null || !l0.isText) l0 else l0.copy(text = l0.text.counted(Ease.SOFT.at((t - l0.at) / count.countMs().toFloat())))
            val leaving = t != null && l.leaves(t); val way = if (leaving) l.exit else l.enter
            val soft = (if (leaving) Ease.SOFT else l.ease ?: Ease.SOFT).at(here); val away = 1 - soft
            val (dx, dy) = slide(way, away, at, kotlin.math.hypot(s.width, s.height) / 2, w, h)
            var alpha = when (way) { Enter.FADE -> here; Enter.TYPE -> if (leaving) here else 1f; Enter.STAMP -> minOf(1f, here * 3); else -> 1f }
            l.fx.find { it.kind == Effect.FLICKER }?.let { if (t != null) alpha *= flicker(t, it.amount) }
            val back = if (alpha < 1f) cv.saveLayerAlpha(0f, 0f, w, h, (alpha * 255).toInt()) else cv.save()
            val m = minOf(w, h); val go = if (t == null) Sway() else l.fx.sway(t - l.at, pulse)
            cv.translate(at.x + dx + go.x * m, at.y + dy + go.y * m); cv.rotate(l.rotation + go.turn); cv.scale(go.scale, go.scale)
            fun size(k: Float) = k.coerceAtLeast(0.01f).let { cv.scale(it, it) }
            if (here < 1f) when (way) {
                // a little too big for a moment, then it settles
                Enter.POP -> size(if (leaving) here else if (l.ease != null) soft else soft + 0.35f * sin(here * Math.PI).toFloat() * here)
                Enter.STAMP -> size(1 + 2.2f * away)
                Enter.SPIN -> { cv.rotate(-300 * away); size(soft) }
                Enter.FLIP -> cv.scale(soft.coerceAtLeast(0.01f), 1f)
                else -> {}
            }
            val box = RectF(-s.width / 2, -s.height / 2, s.width / 2, s.height / 2)
            val typed = if (way == Enter.TYPE && !leaving && here < 1f) (here * l.text.length).toInt() else Int.MAX_VALUE
            fun optic(k: Effect) = if (t == null) null else l.fx.find { it.kind == k }?.optic(t - l.at, t - l.at, pulse)
            val shine = optic(Effect.SHINE); val torn = optic(Effect.GLITCH); val split = if (t == null) l.fx.find { it.kind == Effect.SPLIT }?.amount else optic(Effect.SPLIT)?.amount
            val apart = m * ((if (split != null) 0.004f + 0.022f * split else 0f) + (if (torn != null) 0.01f + 0.025f * torn.amount else 0f))
            val around = RectF(box).apply { inset(-m * 0.2f - apart, -m * 0.2f - apart) }
            fun content() { if (l.isPicture) picture(c, cv, l.image?.let { image(filmId, it) }, l, box, blanks)
            else if (l.shape != null) cv.drawPath(l.shape.path(box), Paint(Paint.ANTI_ALIAS_FLAG).apply { color = l.color })
            else if (l.image != null) image(filmId, l.image)?.let { b -> cv.drawBitmap(b, null, box, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)) }
            else { val n = cv.save(); text(cv, l, layout(c, l, w, h, typed), w); cv.restoreToCount(n) } }
            fun body() {
                for (f in l.fx.sortedBy { ORDER.indexOf(it.kind) }) edge(c, cv, filmId, l, f, box, w, h, t, pulse, typed)
                if (shine == null) content() else {
                    val n = cv.saveLayer(around, null); content()
                    val wide = max(box.width() * 0.16f, m * 0.05f); val x = box.left - wide * 2 + (box.width() + box.height() * 0.4f + wide * 4) * shine.way; val light = shine.color and 0xFFFFFF; val a = (255 * (0.45f + 0.55f * shine.amount)).toInt() shl 24
                    // a light text can't get lighter, so the light brings a shade with it
                    val dark = if (l.isText && androidx.core.graphics.ColorUtils.calculateLuminance(l.color) > 0.6 && light == 0xFFFFFF) 0x70402A60 else light
                    cv.drawRect(around, Paint().apply { shader = android.graphics.LinearGradient(x - wide, box.top, x + wide, box.top + wide * 0.8f, intArrayOf(dark and 0xFFFFFF, dark.let { if (it == light) light or (a ushr 25 shl 24) else it }, light or a, light), floatArrayOf(0f, 0.3f, 0.6f, 1f), Shader.TileMode.CLAMP); xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) })
                    cv.restoreToCount(n)
                }
            }
            fun ghost(dx: Float, color: Int) { val n = cv.saveLayer(around, Paint().apply { colorFilter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN) }); cv.translate(dx, 0f); body(); cv.restoreToCount(n) }
            fun all() { if (apart > 0) { ghost(-apart, 0xFFFF2A4D.toInt()); ghost(apart, 0xFF19E3FF.toInt()) }; body() }
            if (torn == null) all() else { val step = t!! / 75; val n = 7; for (i in 0 until n) {
                val y = box.top + box.height() * i / n; val row = cv.save()
                cv.clipRect(around.left - w, if (i == 0) around.top else y, around.right + w, if (i == n - 1) around.bottom else y + box.height() / n)
                if (chance(step, i) < 0.3f + 0.4f * torn.amount) cv.translate((chance(step, i + 20) - 0.5f) * max(box.width(), m * 0.2f) * 0.5f * torn.amount, 0f)
                all(); cv.restoreToCount(row)
            } }
            cv.restoreToCount(back)
    }

    // ---- what lies around a layer

    /** From back to front. */
    private val ORDER = listOf(Effect.SHADOW, Effect.GLOW, Effect.FRAME, Effect.RING, Effect.OUTLINE)

    private fun edge(c: Context, cv: Canvas, filmId: String, l: Layer, f: Fx, box: RectF, w: Float, h: Float, t: Long?, pulse: Float, typed: Int) {
        val m = minOf(w, h); val k = if (f.beat && t != null) 0.35f + 0.65f * pulse else 1f
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG); p.color = f.tint
        // a white line round something white would only make it fat
        if (f.kind == Effect.OUTLINE && f.color == null && l.image == null && !l.isPicture && androidx.core.graphics.ColorUtils.calculateLuminance(l.color) > 0.8) p.color = INK
        when (f.kind) {
            Effect.OUTLINE -> rim(c, cv, filmId, l, box, w, h, p, m * (0.004f + 0.022f * f.amount) * k, 0f, typed)
            Effect.RING -> { p.shader = Shapes.wheel(box.centerX(), box.centerY(), t ?: 0, f.color); rim(c, cv, filmId, l, box, w, h, p, m * (0.006f + 0.024f * f.amount) * k, 0f, typed) }
            Effect.GLOW -> { val r = m * (0.012f + 0.05f * f.amount) * (0.5f + 0.5f * k); p.alpha = (255 * (0.35f + 0.65f * k)).toInt(); repeat(if (f.amount > 0.6f) 2 else 1) { rim(c, cv, filmId, l, box, w, h, p, r * 0.35f, r, typed) } }
            Effect.SHADOW -> { val r = m * (0.006f + 0.03f * f.amount); p.color = 0xB0000000.toInt(); cv.save(); cv.translate(r * 0.6f, r); rim(c, cv, filmId, l, box, w, h, p, 0f, r * 0.8f, typed); cv.restore() }
            Effect.FRAME -> { val pad = m * 0.025f; val q = m * (0.004f + 0.016f * f.amount) * k; p.style = Paint.Style.STROKE; p.strokeWidth = q; val r = RectF(box); r.inset(-pad - q / 2, -pad - q / 2); cv.drawRoundRect(r, pad, pad, p) }
            else -> {}
        }
    }

    /** The outline of a layer, grown by [grow] and softened by [blur], filled with [p]. The layer itself is drawn on top of it. */
    private fun rim(c: Context, cv: Canvas, filmId: String, l: Layer, box: RectF, w: Float, h: Float, p: Paint, grow: Float, blur: Float, typed: Int) {
        if (l.shape != null) {
            if (blur > 0f) p.maskFilter = BlurMaskFilter(blur, BlurMaskFilter.Blur.NORMAL)
            p.style = Paint.Style.FILL_AND_STROKE; p.strokeWidth = grow * 2; p.strokeJoin = Paint.Join.ROUND
            cv.drawPath(l.shape.path(box), p); return
        }
        val b = if (l.image != null) image(filmId, l.image) else emoji(c, l.text)
        if (b != null) {
            val size = max(box.width(), box.height()); val g = quarter(grow / size); val s = quarter(blur / size)
            val (mask, pad) = silhouette("${l.image?.let { "$filmId/$it" } ?: l.text} $g $s", b, g, s)
            val k = size / max(b.width, b.height) * (max(b.width, b.height) / MASK); val iw = mask.width * k; val ih = mask.height * k
            // the mask is a little larger than the picture all around
            val area = RectF(-iw / 2, -ih / 2, iw / 2, ih / 2); if (pad >= 0) cv.drawBitmap(mask, null, area, p)
            return
        }
        if (blur > 0f && p.shader == null) { soft(c, cv, l, box, w, h, p, grow, blur, typed); return }
        val s = layout(c, l, w, h, typed); val q = s.paint; val z = fit(q, l, w)
        cv.save(); place(cv, l, s, z)
        q.set(q.apply { color = p.color; alpha = p.alpha; strokeJoin = Paint.Join.ROUND; style = Paint.Style.FILL_AND_STROKE; strokeWidth = (if (l.style.outline) textSize * 0.2f else 0f) + grow * 2 / z })
        if (p.shader != null) q.shader = p.shader.also { x -> val now = Matrix(); x.getLocalMatrix(now); now.postTranslate(s.width / 2f, s.height / 2f); x.setLocalMatrix(now) }
        s.draw(cv); cv.restore()
    }

    /** A blurred text. Blurring takes long but nobody sees fine details in it, so it is done small, and only once. */
    private fun soft(c: Context, cv: Canvas, l: Layer, box: RectF, w: Float, h: Float, p: Paint, grow: Float, blur: Float, typed: Int) {
        val m = minOf(w, h); val g = (grow / m * 500).roundToInt() / 500f * m; val b = (blur / m * 500).roundToInt().coerceAtLeast(1) / 500f * m
        val k = (3f / b).coerceIn(0.05f, 1f); val pad = g + b * 2.5f
        val key = "text ${l.text} ${l.style} ${l.align} ${l.scale} ${l.wrap} $w $h $g $b ${typed.coerceAtMost(l.text.length)}"
        val mask = masks[key] ?: run {
            val out = Bitmap.createBitmap(((box.width() + 2 * pad) * k).toInt().coerceIn(1, 1600), ((box.height() + 2 * pad) * k).toInt().coerceIn(1, 1600), Bitmap.Config.ALPHA_8)
            val o = Canvas(out); o.scale(k, k); o.translate(box.width() / 2 + pad, box.height() / 2 + pad)
            rim(c, o, "", l, box, w, h, Paint(Paint.ANTI_ALIAS_FLAG), g, 0f, typed)
            val at = IntArray(2); val far = out.extractAlpha(Paint().apply { maskFilter = BlurMaskFilter(b * k, BlurMaskFilter.Blur.NORMAL) }, at)
            Bitmap.createBitmap(out.width, out.height, Bitmap.Config.ALPHA_8).also { Canvas(it).drawBitmap(far, at[0].toFloat(), at[1].toFloat(), null); masks.put(key, it) }
        }
        cv.drawBitmap(mask, null, RectF(-box.width() / 2 - pad, -box.height() / 2 - pad, box.width() / 2 + pad, box.height() / 2 + pad), p)
    }

    private const val MASK = 384f
    /** Few different sizes, so that finished masks can be used again while something pulses. */
    private fun quarter(x: Float) = kotlin.math.round(x * 200) / 200
    private val masks = object : LruCache<String, Bitmap>(16 shl 20) { override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount }

    /** Shape of a cut-out picture as an alpha mask with room for growing and blur. The longer side of the picture is [MASK]. */
    private fun silhouette(key: String, b: Bitmap, grow: Float, blur: Float): Pair<Bitmap, Int> {
        val pad = ((grow + blur * 2) * MASK).toInt() + 2
        masks[key]?.let { return it to pad }
        val k = MASK / max(b.width, b.height); val bw = (b.width * k).toInt().coerceAtLeast(1); val bh = (b.height * k).toInt().coerceAtLeast(1)
        val small = Bitmap.createScaledBitmap(b.let { if (it.config == Bitmap.Config.HARDWARE) it.copy(Bitmap.Config.ARGB_8888, false) else it }, bw, bh, true).extractAlpha()
        val out = Bitmap.createBitmap(bw + 2 * pad, bh + 2 * pad, Bitmap.Config.ALPHA_8); val cv = Canvas(out); val p = Paint(Paint.FILTER_BITMAP_FLAG)
        val r = grow * MASK
        if (r > 0.5f) for (i in 0 until 28) { val a = i * Math.PI * 2 / 28; cv.drawBitmap(small, pad + r * cos(a).toFloat(), pad + r * sin(a).toFloat(), p) }
        cv.drawBitmap(small, pad.toFloat(), pad.toFloat(), p)
        val done = if (blur * MASK < 1) out else Bitmap.createBitmap(out.width, out.height, Bitmap.Config.ALPHA_8).also { o ->
            val at = IntArray(2); val soft = out.extractAlpha(Paint().apply { maskFilter = BlurMaskFilter(blur * MASK, BlurMaskFilter.Blur.NORMAL) }, at)
            Canvas(o).drawBitmap(soft, at[0].toFloat(), at[1].toFloat(), p)
        }
        masks.put(key, done); return done to pad
    }

    /** A text that is nothing but emoji is a sticker: outlines need its picture. */
    private fun emoji(c: Context, text: String): Bitmap? {
        if (text.any { it.isLetterOrDigit() || it.code in 33..0x2000 }) return null
        return images["emoji $text"] ?: run {
            val p = paint(c, Layer(), 1f, 1f).apply { textSize = 200f }; val r = android.graphics.Rect()
            val s = StaticLayout.Builder.obtain(text, 0, text.length, p, p.measureText(text).toInt() + 2).build(); r.set(0, 0, s.width, s.height)
            Bitmap.createBitmap(r.width(), r.height(), Bitmap.Config.ARGB_8888).also { s.draw(Canvas(it)); images.put("emoji $text", it) }
        }
    }

    /** Scales a text to its size and puts its middle where the pen is. */
    private fun place(cv: Canvas, l: Layer, s: StaticLayout, k: Float) {
        cv.scale(k, k)
        // the layout is as wide as a line may get, the text usually narrower
        val used = (0 until s.lineCount).maxOf { s.getLineWidth(it) }
        cv.translate(when (l.align) { Align.LEFT -> -used / 2; Align.CENTER -> -s.width / 2f; Align.RIGHT -> used / 2 - s.width }, -s.height / 2f)
    }

    private fun text(cv: Canvas, l: Layer, s: StaticLayout, w: Float) {
        val p = s.paint; place(cv, l, s, fit(p, l, w))
        if (l.style.outline) {
            p.style = Paint.Style.STROKE; p.strokeWidth = p.textSize * 0.2f; p.strokeJoin = Paint.Join.ROUND
            p.color = if (l.color == INK) Layer.WHITE else INK
            s.draw(cv)
        }
        p.style = Paint.Style.FILL; p.color = l.color
        s.draw(cv)
    }

    private fun picture(c: Context, cv: Canvas, b: Bitmap?, l: Layer, box: RectF, blanks: Boolean) {
        val shape = l.shape!!; val r = shape.inner(box)
        if (b == null && !blanks) return
        if (shape == Shape.INSTANT) cv.drawRect(box, Shapes.paper)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (b == null) {
            p.color = 0xFFB9AEDB.toInt(); cv.drawPath(shape.path(r), p)
            val k = minOf(r.width(), r.height()) * 0.12f; p.color = Layer.WHITE; p.strokeWidth = k * 0.4f; p.strokeCap = Paint.Cap.ROUND
            cv.drawLine(r.centerX() - k, r.centerY(), r.centerX() + k, r.centerY(), p); cv.drawLine(r.centerX(), r.centerY() - k, r.centerX(), r.centerY() + k, p)
            return
        }
        val k = max(r.width() / b.width, r.height() / b.height)
        // when something has to go, rather the feet than the head
        val dy = (r.height() - b.height * k) * if (b.height * r.width() > b.width * r.height()) 0.3f else 0.5f
        p.shader = BitmapShader(b, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).apply { setLocalMatrix(Matrix().apply { setScale(k, k); postTranslate(r.left + (r.width() - b.width * k) / 2, r.top + dy) }) }
        cv.drawPath(shape.path(r), p)
    }

    /** Topmost layer under a point; small ones get a finger-sized minimum. */
    fun hit(c: Context, filmId: String, layers: List<Layer>, at: Offset, w: Float, h: Float, minHalf: Float): Layer? = layers.lastOrNull { l ->
        if (l.isText && l.text.isBlank()) return@lastOrNull false
        val s = size(c, filmId, l, w, h); val m = centre(l, s, w, h); val a = Math.toRadians(-l.rotation.toDouble())
        val dx = at.x - m.x; val dy = at.y - m.y
        val x = dx * cos(a) - dy * sin(a); val y = dx * sin(a) + dy * cos(a)
        abs(x) <= max(s.width / 2, minHalf) && abs(y) <= max(s.height / 2, minHalf)
    }

    /** A picture for a shape. From a video it is a still from the middle. */
    suspend fun importPicture(c: Context, filmId: String, uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val b = if (c.contentResolver.getType(uri)?.startsWith("video/") == true) MediaMetadataRetriever().use {
                it.setDataSource(c, uri); val ms = it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong()
                it.getScaledFrameAtTime(ms * 500, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 1080, 1080)!!
            } else ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val k = minOf(1f, 1280f / max(info.size.width, info.size.height)); d.setTargetSize((info.size.width * k).toInt().coerceAtLeast(1), (info.size.height * k).toInt().coerceAtLeast(1))
            }
            val name = newId() + ".jpg"
            File(Films.stickersDir(filmId), name).outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }
            name
        }.onFailure { android.util.Log.e("VideoApp", "picture", it) }.getOrNull()
    }

    /** Copies a sticker into the film, so it stays when the original is deleted. */
    suspend fun importSticker(c: Context, filmId: String, uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, uri)) { d, info, _ ->
                d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                d.setTargetSampleSize((max(info.size.width, info.size.height) / 1024).coerceAtLeast(1))
            }
            val name = newId() + ".png"
            File(Films.stickersDir(filmId), name).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            name
        }.onFailure { android.util.Log.e("VideoApp", "sticker", it) }.getOrNull()
    }
}
