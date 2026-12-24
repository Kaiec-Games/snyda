package com.kaiec.videoapp.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*
import java.util.Locale

fun clock(ms: Long) = String.format(Locale.getDefault(), "%d:%04.1f", ms / 60000, ms % 60000 / 1000.0)
/** Hundredths only where there are any. */
fun exact(ms: Long) = if (ms % 100 == 0L) secs(ms) else String.format(Locale.getDefault(), "%.2f\u00a0s", ms / 1000.0)
fun secs(ms: Long) = String.format(Locale.getDefault(), "%.1f\u00a0s", ms / 1000.0)

@Composable
fun Thumb(s: Scene, aspect: Aspect, modifier: Modifier, atMs: Long = s.startMs, filmId: String? = null) {
    val c = LocalContext.current
    var lost by remember(s.uri) { mutableStateOf(false) }
    val img by produceState<Bitmap?>(null, s.uri, s.kind, atMs, aspect) { value = Pipeline.thumb(c, s, atMs, aspect); lost = value == null && s.uri != null }
    Box(modifier.background(Skin.Surface3), Alignment.Center) {
        img?.let { b ->
            Canvas(Modifier.fillMaxSize().clipToBounds()) {
                val k = maxOf(size.width / aspect.w, size.height / aspect.h); val w = aspect.w * k; val h = aspect.h * k
                drawFramed(b, s, w, h)
                // titles are nothing without their text
                if (s.kind == Kind.TITLE || s.window != null) translate((size.width - w) / 2, (size.height - h) / 2) { drawIntoCanvas { Layers.draw(c, it.nativeCanvas, filmId ?: "", if (filmId == null) s.layers.filter { l -> l.image == null } else s.layers, w, h) } }
            }
        }
        if (lost) Icon(Icons.Rounded.BrokenImage, stringResource(R.string.lost), tint = Skin.Orange)
        if (s.kind == Kind.EMPTY) Icon(if (s.hint?.stopMotion == true) Icons.Rounded.Animation else Icons.Rounded.Add, null, tint = Skin.Lime)
    }
}

private val CARD_W = 92.dp
private val GAP = 8.dp

@Composable
internal fun Board(film: Film, selected: String?, pos: Long, playing: Boolean, onTap: (Scene) -> Unit, curve: CurveKind?, onCurve: (String, Float) -> Unit, onVoice: (Scene) -> Unit, onMove: (String, Int) -> Unit, onMoved: () -> Unit, onAdd: () -> Unit) {
    val step = with(LocalDensity.current) { (CARD_W + GAP).toPx() }
    var dragged by remember { mutableStateOf<String?>(null) }
    var dx by remember { mutableFloatStateOf(0f) }
    val scroll = rememberScrollState()
    val current = film.sceneAt(pos)
    LaunchedEffect(current?.id, playing) { if (playing && current != null) scroll.animateScrollTo(((film.scenes.indexOf(current) - 1) * step).toInt().coerceAtLeast(0)) }
    Column(Modifier.fillMaxWidth().horizontalScroll(scroll).padding(horizontal = 14.dp, vertical = 8.dp)) {
    Row(horizontalArrangement = Arrangement.spacedBy(GAP)) {
        film.scenes.forEachIndexed { i, s ->
            key(s.id) {
                val lift = dragged == s.id
                val tap by rememberUpdatedState(onTap); val scene by rememberUpdatedState(s)
                Column(
                    Modifier.width(CARD_W).zIndex(if (lift) 1f else 0f)
                        .graphicsLayer { if (lift) { translationX = dx; scaleX = 1.08f; scaleY = 1.08f; rotationZ = -3f } }
                        .pointerInput(s.id) {
                            detectDragGesturesAfterLongPress(
                                onDragStart = { dragged = s.id; dx = 0f },
                                onDragEnd = { dragged = null; onMoved() }, onDragCancel = { dragged = null; onMoved() },
                            ) { ch, d ->
                                ch.consume(); dx += d.x
                                if (dx > step / 2) { onMove(s.id, 1); dx -= step } else if (dx < -step / 2) { onMove(s.id, -1); dx += step }
                            }
                        }
                        .clip(RoundedCornerShape(18.dp)).background(Skin.Surface2)
                        .border(2.5.dp, when { selected == s.id -> Skin.brandWide; playing && current?.id == s.id && s.kind != Kind.EMPTY -> SolidColor(Skin.Faint); s.kind == Kind.EMPTY -> SolidColor(Skin.Lime.copy(alpha = 0.6f)); else -> SolidColor(Color.Transparent) }, RoundedCornerShape(18.dp))
                        .clickable { tap(scene) },
                ) {
                    Box(Modifier.fillMaxWidth().height(82.dp)) {
                        Thumb(s, film.aspect, Modifier.fillMaxSize(), filmId = film.id)
                        val name = stringResource(R.string.scene_n, i + 1)
                        Text("${i + 1}", Modifier.semantics { contentDescription = name }.padding(6.dp).background(Color(0x99000000), CircleShape).padding(horizontal = 7.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall)
                        if (film.covers(s.id)) Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xCC0E0A1F)).padding(vertical = 2.dp), Arrangement.Center, Alignment.CenterVertically) {
                            Icon(Icons.Rounded.Layers, null, Modifier.size(12.dp), tint = Skin.Cyan); Text(" " + stringResource(R.string.over_badge), fontSize = 10.sp, lineHeight = 12.sp, color = Skin.Cyan)
                        }
                        kindIcon(s.kind)?.let { Icon(it, null, Modifier.align(Alignment.TopEnd).padding(6.dp).background(Color(0x99000000), CircleShape).padding(3.dp).size(13.dp)) }
                        if (s.id == current?.id && playing) {
                            val f = ((pos - film.startOf(s.id)).toFloat() / s.durationMs).coerceIn(0f, 1f)
                            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(f).height(4.dp).background(Skin.Lime))
                        }
                    }
                    Column(Modifier.height(44.dp).padding(horizontal = 8.dp, vertical = 4.dp)) {
                        val label = if (s.kind == Kind.EMPTY) s.ask ?: s.hint?.let { stringResource(it.res) } ?: "" else s.line
                        if (s.kind == Kind.EMPTY) Text(label, fontSize = 10.sp, lineHeight = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, color = Skin.Lime)
                        else {
                            Text(secs(s.durationMs), style = MaterialTheme.typography.labelMedium)
                            Text(label, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, color = Skin.Muted)
                        }
                    }
                }
            }
        }
        Box(Modifier.size(64.dp, 126.dp).clip(RoundedCornerShape(18.dp)).background(Skin.brand).bouncyClick(onClick = onAdd), Alignment.Center) { Icon(Icons.Rounded.Add, stringResource(R.string.add)) }
    }
    if (film.speech.isNotEmpty() || film.scenes.any { it.speech.isNotEmpty() }) VoiceTrack(film, onVoice)
    if (curve != null && film.scenes.isNotEmpty()) CurveTrack(film, curve, onCurve, onMoved)
    }
}

enum class CurveKind(val emoji: String, val label: Int, val hint: Int, val colors: List<Color>) {
    ENERGY("⚡", R.string.curve_energy, R.string.curve_energy_hint, listOf(Skin.Pink, Skin.Purple, Skin.Cyan)),
    JOY("🎭", R.string.curve_joy, R.string.curve_joy_hint, listOf(Skin.Yellow, Skin.Orange, Color(0xFF5B3FD6)));

    fun value(f: Film, i: Int) = if (this == ENERGY) f.energyOf(i) else f.joyOf(i)
}

/**
 * The voice under the cards. A plain ribbon runs through the film and stays put when cards move;
 * a framed piece belongs to its card. A tap opens the voice of that card.
 */
@Composable
private fun VoiceTrack(film: Film, onOpen: (Scene) -> Unit) {
    val f by rememberUpdatedState(film); val open by rememberUpdatedState(onOpen)
    val spoken = remember(film) { film.spoken() }
    val label = stringResource(R.string.voice)
    Canvas(
        Modifier.padding(top = 6.dp).width((CARD_W + GAP) * film.scenes.size - GAP).height(30.dp).semantics { contentDescription = label }
            .clip(RoundedCornerShape(10.dp)).background(Skin.Surface)
            .pointerInput(Unit) { detectTapGestures { o -> f.scenes.getOrNull((o.x / (CARD_W + GAP).toPx()).toInt())?.takeIf { it.kind != Kind.EMPTY && !f.covers(it.id) }?.let(open) } },
    ) {
        val step = (CARD_W + GAP).toPx(); val card = CARD_W.toPx(); val total = film.durationMs
        /** Film time to position: every card is equally wide, however long it lasts. */
        fun x(t: Long, end: Boolean): Float {
            var at = 0L; var last = 0f
            film.scenes.forEachIndexed { i, s ->
                if (s.kind == Kind.EMPTY || film.covers(s.id)) return@forEachIndexed
                if (t < at + s.durationMs || (end && t == at + s.durationMs)) return i * step + card * (t - at) / s.durationMs
                at += s.durationMs; last = i * step + card
            }
            return last
        }
        val r = androidx.compose.ui.geometry.CornerRadius(7.dp.toPx()); val m = 5.dp.toPx()
        for ((p, owner) in spoken) {
            if (p.at >= total) continue
            val a = x(p.at, false); val b = x(p.end.coerceAtMost(total), true)
            val at = Offset(a, m); val size = androidx.compose.ui.geometry.Size((b - a).coerceAtLeast(3f), size.height - 2 * m)
            drawRoundRect(if (owner == null) Skin.Cyan else Skin.Pink, at, size, r, alpha = if (owner == null) 0.8f else 0.45f)
            if (owner != null) {
                drawRoundRect(Skin.Pink, at, size, r, style = Stroke(2.dp.toPx()))
                drawCircle(Color.White, 3.5.dp.toPx(), Offset(a + 9.dp.toPx(), this.size.height / 2))
            }
        }
    }
}

/** The music curve: one dot under each card. Drag it up or down; the other curve stays faintly visible. */
@Composable
private fun CurveTrack(film: Film, kind: CurveKind, onChange: (String, Float) -> Unit, onDone: () -> Unit) {
    val f by rememberUpdatedState(film)
    val change by rememberUpdatedState(onChange)
    Canvas(
        Modifier.padding(top = 6.dp).width((CARD_W + GAP) * film.scenes.size - GAP).height(66.dp)
            .clip(RoundedCornerShape(16.dp)).background(Skin.Surface)
            .pointerInput(Unit) {
                val step = (CARD_W + GAP).toPx(); val pad = 11.dp.toPx()
                fun set(x: Float, y: Float, i: Int = (x / step).toInt()) = f.scenes.getOrNull(i)?.let { change(it.id, (1 - (y - pad) / (size.height - 2 * pad)).coerceIn(0f, 1f)) }
                awaitEachGesture {
                    val d = awaitFirstDown()
                    val i = (d.position.x / step).toInt()
                    // sideways = scroll the board, up/down = change this card's dot
                    val start = awaitVerticalTouchSlopOrCancellation(d.id) { ch, _ -> ch.consume() }
                    if (start != null) { set(0f, start.position.y, i); verticalDrag(start.id) { set(0f, it.position.y, i); it.consume() }; onDone() }
                    else if (currentEvent.changes.none { it.pressed } && currentEvent.changes.none { it.isConsumed }) { set(d.position.x, d.position.y); onDone() }
                }
            },
    ) {
        val step = (CARD_W + GAP).toPx(); val pad = 11.dp.toPx(); val half = CARD_W.toPx() / 2
        fun pt(k: CurveKind, i: Int) = Offset(i * step + half, pad + (1 - k.value(film, i)) * (size.height - 2 * pad))
        fun line(k: CurveKind) = Path().apply {
            val a = pt(k, 0); moveTo(0f, a.y); lineTo(a.x, a.y)
            for (i in 1 until film.scenes.size) { val p = pt(k, i - 1); val q = pt(k, i); val m = (p.x + q.x) / 2; cubicTo(m, p.y, m, q.y, q.x, q.y) }
            lineTo(size.width, pt(k, film.scenes.lastIndex).y)
        }
        for (k in CurveKind.entries) if (k != kind) drawPath(line(k), k.colors[0].copy(alpha = 0.22f), style = Stroke(2.dp.toPx()))
        val l = line(kind); val brush = Brush.verticalGradient(kind.colors)
        drawPath(Path().apply { addPath(l); lineTo(size.width, size.height); lineTo(0f, size.height); close() }, brush, alpha = 0.28f)
        drawPath(l, brush, style = Stroke(3.dp.toPx()))
        for (i in film.scenes.indices) if (!film.covers(film.scenes[i].id)) { drawCircle(Color.White, 8.dp.toPx(), pt(kind, i)); drawCircle(kind.colors[1], 5.dp.toPx(), pt(kind, i)) }
    }
}

private fun kindIcon(k: Kind) = when (k) { Kind.VIDEO -> Icons.Rounded.Videocam; Kind.PHOTO -> Icons.Rounded.Photo; Kind.STOPMOTION -> Icons.Rounded.Animation; Kind.TITLE -> Icons.Rounded.Title; Kind.EMPTY -> null }
