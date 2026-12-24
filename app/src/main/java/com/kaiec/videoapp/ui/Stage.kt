package com.kaiec.videoapp.ui

import android.graphics.Bitmap
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kaiec.videoapp.film.*
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/** Draws a source picture the way the export will show it, centred on the canvas. */
fun DrawScope.drawFramed(b: Bitmap, s: Scene, outW: Float, outH: Float) = drawIntoCanvas { cv ->
    val r = s.area(outW, outH); val left = (size.width - outW) / 2; val top = (size.height - outH) / 2
    val v = (if (s.kind == Kind.TITLE) Framing() else s.framing).affine(b.width.toFloat(), b.height.toFloat(), r.width(), r.height())
    val m = Matrix().apply {
        setValues(floatArrayOf(v[0], v[1], v[2] + r.centerX() + left, v[3], v[4], v[5] + r.centerY() + top, 0f, 0f, 1f))
        preTranslate(-b.width / 2f, -b.height / 2f)
    }
    cv.nativeCanvas.drawBitmap(b, m, Paint(Paint.FILTER_BITMAP_FLAG).apply { if (s.look != Look.NONE) colorFilter = ColorMatrixColorFilter(s.look.android(s.lookAmount)) })
    if (s.window != null) { val n = cv.nativeCanvas.save(); cv.nativeCanvas.translate(left, top); Shapes.surround(s, cv.nativeCanvas, outW, outH); cv.nativeCanvas.restoreToCount(n) }
}

private fun turn(v: Offset, deg: Float): Offset {
    val a = Math.toRadians(deg.toDouble())
    return Offset((v.x * cos(a) - v.y * sin(a)).toFloat(), (v.x * sin(a) + v.y * cos(a)).toFloat())
}

/** Snaps to upright and to the middle of the frame, so tidy placement needs no patience. */
private fun Layer.snapped(): Layer {
    val near = (rotation / 90).roundToInt() * 90f
    return copy(
        rotation = if (abs(rotation - near) < 4) near else rotation,
        x = if (abs(x - 0.5f) < 0.015f) 0.5f else x, y = if (abs(y - 0.5f) < 0.01f) 0.5f else y,
    )
}

/**
 * Texts and stickers on top of the player. One finger moves, two fingers scale and rotate; the round
 * handle does the same with one finger. Tapping a selected text edits it.
 */
@Composable
fun LayerStage(
    film: Film, scene: Scene?, selected: String?, playing: Boolean, modifier: Modifier,
    onSelect: (Layer?) -> Unit, onChange: (Layer) -> Unit, onDone: () -> Unit, onEdit: (Layer) -> Unit, onDelete: (Layer) -> Unit, onTap: () -> Unit,
    /** Moment of the film, where things come and go. null shows all of them, for editing. */
    ms: Long? = null,
    /** The player already shows it all; this only takes the touches. */
    complete: Boolean = false,
) {
    val c = LocalContext.current
    class Now(val scene: Scene?, val selected: String?, val playing: Boolean, val filmId: String)
    val now by rememberUpdatedState(Now(scene, selected, playing, film.id))
    val select by rememberUpdatedState(onSelect); val change by rememberUpdatedState(onChange); val done by rememberUpdatedState(onDone)
    val edit by rememberUpdatedState(onEdit); val delete by rememberUpdatedState(onDelete); val tap by rememberUpdatedState(onTap)
    var moving by remember { mutableStateOf<Layer?>(null) }

    /** Corner handles, kept inside the frame so they can always be reached. [k] = 1 bottom right, -1 top left. */
    fun handle(filmId: String, l: Layer, size: Size, k: Int, pad: Float): Offset {
        val s = Layers.size(c, filmId, l, size.width, size.height)
        val p = Layers.centre(l, s, size.width, size.height) + turn(Offset(s.width / 2 + pad, s.height / 2 + pad) * k.toFloat(), l.rotation)
        return Offset(p.x.coerceIn(pad * 1.5f, size.width - pad * 1.5f), p.y.coerceIn(pad * 1.5f, size.height - pad * 1.5f))
    }

    Canvas(modifier.pointerInput(Unit) {
        val pad = 8.dp.toPx(); val reach = 22.dp.toPx()
        awaitEachGesture {
            val down = awaitFirstDown(); down.consume()
            val n = now; val frame = Size(size.width.toFloat(), size.height.toFloat())
            val layers = n.scene?.layers.orEmpty()
            val sel = layers.find { it.id == n.selected }
            val onRotate = !n.playing && sel != null && (down.position - handle(n.filmId, sel, frame, 1, pad)).getDistance() < reach
            val onDel = !n.playing && !onRotate && sel != null && (down.position - handle(n.filmId, sel, frame, -1, pad)).getDistance() < reach
            val hit = if (n.playing) null else if (onRotate || onDel) sel else Layers.hit(c, n.filmId, layers, down.position, frame.width, frame.height, reach)
            var cur = hit ?: sel
            val origin = cur
            val centre = cur?.let { Layers.centre(it, Layers.size(c, n.filmId, it, frame.width, frame.height), frame.width, frame.height) } ?: Offset.Zero
            val arm = down.position - centre
            var moved = false; var travel = Offset.Zero
            while (true) {
                val e = awaitPointerEvent()
                val fingers = e.changes.count { it.pressed }
                if (fingers == 0) break
                val l = cur
                if (l != null && origin != null && !n.playing && !onDel) {
                    val pan = e.calculatePan()
                    travel += pan
                    if (onRotate && fingers == 1) {
                        val v = e.changes.first { it.pressed }.position - centre
                        if (moved || (v - arm).getDistance() > viewConfiguration.touchSlop / 2) {
                            moved = true
                            val deg = Math.toDegrees((atan2(v.y, v.x) - atan2(arm.y, arm.x)).toDouble()).toFloat()
                            cur = l.copy(scale = (origin.scale * v.getDistance() / arm.getDistance().coerceAtLeast(1f)).coerceIn(0.15f, 6f), rotation = origin.rotation + deg, wrap = null)
                        }
                    } else if (fingers >= 2 || (hit != null && (moved || travel.getDistance() > viewConfiguration.touchSlop))) {
                        val first = !moved; moved = true
                        val p = if (first) travel else pan
                        cur = l.copy(
                            x = (l.x + p.x / frame.width).coerceIn(0f, 1f), y = (l.y + p.y / frame.height).coerceIn(0f, 1f),
                            scale = if (fingers >= 2) (l.scale * e.calculateZoom()).coerceIn(0.15f, 6f) else l.scale, wrap = if (fingers >= 2) null else l.wrap,
                            rotation = if (fingers >= 2) l.rotation + e.calculateRotation() else l.rotation,
                        )
                    }
                    if (moved && cur != null) {
                        if (moving == null) select(origin)
                        val s = cur!!.snapped(); moving = s; change(s)
                    }
                }
                e.changes.forEach { it.consume() }
            }
            moving = null
            when {
                moved -> done()
                onDel -> delete(sel!!)
                hit != null && hit.id == n.selected -> if (!onRotate) edit(hit)
                hit != null -> select(hit)
                sel != null && !n.playing -> select(null)
                else -> tap()
            }
        }
    }) {
        val s = scene ?: return@Canvas
        if (complete) return@Canvas
        val pad = 8.dp.toPx()
        drawContext.canvas.save(); drawContext.canvas.clipRect(0f, 0f, size.width, size.height)
        drawIntoCanvas {
            Painter.draw(c, it.nativeCanvas, film, s, ms ?: 0, size.width, size.height, ms?.let { x -> x - film.startOf(s.id) }, blanks = film.demo || !playing, tinted = true)
        }
        drawContext.canvas.restore()
        val l = s.layers.find { it.id == selected }
        if (l == null || playing) return@Canvas
        moving?.let { m ->
            if (m.x == 0.5f) drawLine(Skin.Lime, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height), 1.5.dp.toPx())
            if (m.y == 0.5f) drawLine(Skin.Lime, Offset(0f, size.height / 2), Offset(size.width, size.height / 2), 1.5.dp.toPx())
        }
        val box = Layers.size(c, film.id, l, size.width, size.height); val at = Layers.centre(l, box, size.width, size.height)
        rotate(l.rotation, at) {
            drawRoundRect(Color.White, at - Offset(box.width / 2 + pad, box.height / 2 + pad), Size(box.width + 2 * pad, box.height + 2 * pad), androidx.compose.ui.geometry.CornerRadius(pad),
                style = Stroke(1.5.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(pad, pad * 0.7f))))
        }
        val r = 12.dp.toPx(); val x = 4.dp.toPx(); val w = 2.dp.toPx()
        handle(film.id, l, size, 1, pad).let { p ->
            drawCircle(Color.White, r, p); drawCircle(Skin.Purple, r * 0.85f, p)
            drawArc(Color.White, 20f, 270f, false, p - Offset(x * 1.2f, x * 1.2f), Size(x * 2.4f, x * 2.4f), style = Stroke(w, cap = StrokeCap.Round))
        }
        handle(film.id, l, size, -1, pad).let { p ->
            drawCircle(Color.White, r, p); drawCircle(Color(0xFFFF4D6D), r * 0.85f, p)
            drawLine(Color.White, p - Offset(x, x), p + Offset(x, x), w, StrokeCap.Round); drawLine(Color.White, p + Offset(-x, x), p + Offset(x, -x), w, StrokeCap.Round)
        }
    }
}

/** A still of the scene to zoom and shift with the fingers; covers the player meanwhile. */
@Composable
fun FramingStage(film: Film, s: Scene, atMs: Long, modifier: Modifier, onChange: (Framing) -> Unit, onDone: () -> Unit) {
    val c = LocalContext.current
    val img by produceState<Bitmap?>(null, s.id, s.uri) { value = Pipeline.thumb(c, s, atMs, film.aspect, 1080) }
    val b = img ?: return
    val scene by rememberUpdatedState(s); val change by rememberUpdatedState(onChange); val done by rememberUpdatedState(onDone)
    Canvas(modifier.clipToBounds()
        .pointerInput(b) {
            detectTransformGestures { _, pan, zoom, _ ->
                val f = scene.framing; val w = b.width.toFloat(); val h = b.height.toFloat()
                val z = f.copy(zoom = (f.zoom * zoom).coerceIn(1f, 5f))
                // keep the visible spot in place while zooming, then follow the finger
                fun shift(old: Float, oldSlack: Float, slack: Float, d: Float) = if (slack < 1f) 0f else ((old * oldSlack * z.zoom / f.zoom + d) / slack).coerceIn(-1f, 1f)
                val area = scene.area(size.width.toFloat(), size.height.toFloat()); val ow = area.width(); val oh = area.height()
                change(z.copy(
                    panX = shift(f.panX, f.slackX(w, h, ow, oh), z.slackX(w, h, ow, oh), pan.x),
                    panY = shift(f.panY, f.slackY(w, h, ow, oh), z.slackY(w, h, ow, oh), pan.y),
                ))
            }
        }
        .pointerInput(b) { awaitEachGesture { awaitFirstDown(false); do { val e = awaitPointerEvent() } while (e.changes.any { it.pressed }); done() } },
    ) {
        drawRect(Color.Black)
        drawFramed(b, s, size.width, size.height)
        for (i in 1..2) {
            drawLine(Color.White.copy(alpha = 0.5f), Offset(size.width * i / 3, 0f), Offset(size.width * i / 3, size.height), 1.dp.toPx())
            drawLine(Color.White.copy(alpha = 0.5f), Offset(0f, size.height * i / 3), Offset(size.width, size.height * i / 3), 1.dp.toPx())
        }
    }
}
