package com.kaiec.videoapp.film

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint

/**
 * Everything that lies on the pictures at one moment of a film. The player, the export and the editor
 * all draw with this, so they can't differ.
 */
object Painter {
    /**
     * [t] = null shows a card as it is when all has arrived, for editing; then nothing moves.
     * [tinted] applies the film's filter here, where no shader does it afterwards.
     */
    fun draw(c: Context, cv: Canvas, film: Film, s: Scene?, ms: Long, w: Float, h: Float, t: Long?, blanks: Boolean, caption: Layer? = null, tinted: Boolean = false) {
        val all = if (tinted && film.look != Look.NONE) cv.saveLayer(0f, 0f, w, h, Paint().apply { colorFilter = ColorMatrixColorFilter(film.look.android(film.lookAmount)) }) else cv.save()
        val pulse = if (t == null) 0f else film.pulse(ms)
        if (s != null) {
            val go = if (t == null) Sway() else film.sway(s, ms); val m = minOf(w, h)
            fun move() { cv.translate(w / 2 + go.x * m, h / 2 + go.y * m); cv.rotate(go.turn); cv.scale(go.scale, go.scale); cv.translate(-w / 2, -h / 2) }
            val moved = cv.save(); move()
            Shapes.surround(s, cv, w, h, film.margin(s))
            val window = s.window?.let { it.shape.path(s.area(w, h)) }
            if (window == null) cv.restoreToCount(moved)
            Shapes.around(cv, s.fx, window, w, h, t, pulse)
            cv.restoreToCount(moved)
            if (s.kind == Kind.EMPTY && blanks) s.area(w, h).let { r ->
                val ask = Layer(text = s.ask ?: s.hint?.let { x -> c.getString(x.res) } ?: "", x = r.centerX() / w, y = (r.top + r.height() * 0.3f) / h, scale = 0.55f, style = Style.CLEAN, wrap = r.width() / w * 0.75f)
                Layers.draw(c, cv, film.id, listOf(ask), w, h)
            }
            val still = cv.save(); move()
            Layers.draw(c, cv, film.id, s.layers, w, h, t, blanks, pulse)
            cv.restoreToCount(still)
        }
        Shapes.around(cv, film.fx, null, w, h, t, pulse)
        if (t != null) film.flash(ms)?.let { (color, a) -> cv.drawColor(color and 0xFFFFFF or ((a * 255).toInt() shl 24)) }
        if (caption != null) Layers.draw(c, cv, film.id, listOf(caption), w, h)
        cv.restoreToCount(all)
    }

    /** The same value for two moments means that they look the same, so nothing has to be drawn. */
    fun state(film: Film, s: Scene?, ms: Long, caption: Layer?): Any {
        val t = s?.let { ms - film.startOf(it.id) } ?: 0
        val moves = (film.fx + s?.fx.orEmpty()).any { it.moves && it.kind != Effect.FLASH && it.kind.pass == null } || film.flash(ms) != null || s?.layers.orEmpty().any { Layers.moving(it, t) }
        return listOf(s, caption, film.fx, if (moves) ms else s?.layers?.map { Layers.presence(it, t) })
    }
}
