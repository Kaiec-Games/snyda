@file:OptIn(ExperimentalLayoutApi::class)

package com.kaiec.videoapp.ui

import android.graphics.Bitmap
import android.graphics.Matrix
import android.graphics.Paint
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*
import com.kaiec.videoapp.music.Mood
import com.kaiec.videoapp.music.Sound
import kotlin.math.exp
import kotlin.math.roundToInt

/*
 * Whatever there is a lot of (effects, fonts, music) is found here, sorted by category, so that the
 * tools stay few. The preview remains visible above and plays every choice at once.
 */

/** Categories on top, samples below, and at the bottom what can be set about the current choice. */
@Composable
private fun Browser(title: String, tabs: List<Int>, tab: Int, onTab: (Int) -> Unit, onBack: () -> Unit, width: Dp, start: Int = 0, detail: (@Composable ColumnScope.() -> Unit)? = null, tiles: LazyGridScope.() -> Unit) =
    Column(Modifier.fillMaxWidth().height(404.dp).background(Skin.Surface, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).padding(start = 16.dp, end = 16.dp, top = 10.dp), Arrangement.spacedBy(10.dp)) {
        PanelHeader(title, onBack)
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
            for (t in tabs) Pill(t == tab, { onTab(t) }, contentPadding = PaddingValues(horizontal = 12.dp, vertical = 7.dp)) { Text(stringResource(t), style = MaterialTheme.typography.labelMedium, color = if (t == tab) Color.White else Skin.Muted) }
        }
        key(tab) { LazyVerticalGrid(GridCells.Adaptive(width), Modifier.weight(1f), rememberLazyGridState(start), contentPadding = PaddingValues(bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = tiles) }
        if (detail != null) Column(Modifier.padding(bottom = 10.dp), Arrangement.spacedBy(8.dp), content = detail)
    }

@Composable
private fun Tile(label: String, on: Boolean, onTap: () -> Unit, strong: Boolean = on, sample: @Composable (Modifier) -> Unit) = Column(Modifier.bouncyClick(onClick = onTap), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
    val shape = RoundedCornerShape(16.dp)
    sample(Modifier.fillMaxWidth().height(66.dp).clip(shape).background(Skin.Surface2).border(2.5.dp, if (strong) Skin.brandWide else SolidColor(if (on) Skin.Purple else Color.Transparent), shape))
    Text(label, color = if (on) Color.White else Skin.Muted, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** One clock for all samples; only their drawing listens to it. */
@Composable
private fun rememberClock(): State<Long> = produceState(0L) { var first = 0L; while (true) androidx.compose.runtime.withFrameMillis { if (first == 0L) first = it; if (it - first - value >= 32) value = it - first } }

private const val LOOP = 2600L

@Composable
private fun Sample(modifier: Modifier, clock: State<Long>, draw: (android.graphics.Canvas, w: Float, h: Float, t: Long, pulse: Float) -> Unit) =
    Canvas(modifier.clipToBounds()) { val t = clock.value % LOOP; drawIntoCanvas { draw(it.nativeCanvas, size.width, size.height, t, exp(-(t % 650) / 150f)) } }

@Composable
private fun Emoji(modifier: Modifier, text: String) = Box(modifier, Alignment.Center) { Text(text, fontSize = 26.sp) }

private val Sound.emoji get() = when (this) {
    Sound.WHOOSH -> "💨"; Sound.SWISH -> "🎋"; Sound.POP -> "🫧"; Sound.CLICK -> "🖱️"; Sound.ZAP -> "⚡"; Sound.LASER -> "🔫"; Sound.TICK -> "⏱️"
    Sound.KEYS -> "⌨️"; Sound.DING -> "🔔"; Sound.SPARKLE -> "✨"; Sound.BOOM -> "💣"; Sound.SHUTTER -> "📷"
    Sound.IMPACT -> "☄️"; Sound.RISER -> "📈"; Sound.GLITCH -> "📺"; Sound.PROJECTOR -> "📽️"
}

/** What an effect is heard with, as far as it is a striking one. */
private val Effect.sound get() = when (this) { Effect.COUNT -> Sound.TICK; Effect.FLASH -> Sound.SHUTTER; Effect.GLITCH -> Sound.GLITCH; Effect.OLDFILM -> Sound.PROJECTOR; Effect.SHINE -> Sound.SPARKLE; else -> null }

/**
 * Effects of a layer, of a card, or of the whole film (no [s]). [onShow] plays the part of the film
 * where a change is seen.
 */
@Composable
internal fun EffectBrowser(film: Film, s: Scene?, l: Layer?, seen: Scene?, vm: EditorViewModel, onShow: (atEnd: Boolean) -> Unit, onBack: () -> Unit) {
    val c = LocalContext.current; val clock = rememberClock()
    val tabs = if (l != null) listOf(R.string.recipes, R.string.enter, R.string.fxg_light, R.string.fxg_retro, R.string.fxg_edge, R.string.fxg_motion, R.string.leave, R.string.sound)
        else if (s != null) listOf(R.string.recipes, R.string.look, R.string.fxg_retro, R.string.fxg_light, R.string.fxg_edge, R.string.fxg_motion, R.string.move, R.string.sound)
        else listOf(R.string.look, R.string.fxg_retro, R.string.fxg_light, R.string.fxg_edge, R.string.fxg_motion)
    var wanted by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(tabs[0]) }
    val tab = wanted.takeIf { it in tabs } ?: tabs[0]
    var current by remember(s?.id, l?.id, tab) { mutableStateOf<Effect?>(null) }
    var more by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }

    fun put(change: (Film) -> Film, atEnd: Boolean = false) { vm.commit(change); onShow(atEnd) }
    fun card(f: Film, g: (Scene) -> Scene) = f.update(s!!.id, g)
    fun layer(f: Film, n: Layer) = f.updateLayer(s!!.id, n)
    val fx = l?.fx ?: s?.fx ?: film.fx; val sound = if (l != null) l.sound else if (s != null) s.sound else film.sound
    fun with(f: Film, list: List<Fx>, noise: Sound? = sound) = if (l != null) layer(f, l.copy(fx = list, sound = noise)) else if (s != null) card(f) { it.copy(fx = list, sound = noise) } else f.copy(fx = list, sound = noise?.takeIf { it.loop })

    // ---- samples show the thing itself, as far as it can be recognised that small
    val model = remember(l) { l?.copy(x = 0.5f, y = 0.5f, rotation = 0f, at = 0, until = null, wrap = null, align = Align.CENTER, enter = Enter.NONE, leave = null, ease = null, pace = null, fx = emptyList(), sound = null)?.let {
        if (it.isText) it.copy(text = if (it.text.any { x -> x.isLetterOrDigit() }) "Aa" else it.text, scale = 4.2f / it.style.size) else it.copy(scale = 1.2f / maxOf(1f, it.ratio), ratio = it.ratio.coerceAtLeast(0.15f)) } }
    val still by produceState<Bitmap?>(null, seen?.uri, seen?.kind) { value = seen?.let { Pipeline.thumb(c, it, it.startMs, film.aspect, 200) } }
    fun sample(cv: android.graphics.Canvas, w: Float, h: Float, t: Long, pulse: Float, n: Layer) = Layers.draw(c, cv, film.id, listOf(n), w, h, t, pulse = pulse)
    fun paper(cv: android.graphics.Canvas, w: Float, h: Float) {
        val b = still
        if (b != null) { val z = maxOf(w / b.width, h / b.height); cv.drawBitmap(b, Matrix().apply { setTranslate(-b.width / 2f, -b.height / 2f); postScale(z, z); postTranslate(w / 2, h / 2) }, Paint(Paint.FILTER_BITMAP_FLAG)) }
        else Shapes.paint(Backdrop(Pattern.CHECKS, 0xFF8B5CF6.toInt(), 0xFF6D45D9.toInt()), cv, w, h)
    }
    // whatever needs a shader comes from there, for all samples of the open category
    val developed = remember { mutableStateMapOf<List<Fx>, Bitmap>() }
    val wantedLists = if (l != null) emptyList() else (if (tab == R.string.recipes) Recipe.entries.filter { !it.layer }.map { it.fx } else Effect.entries.filter { it.group.label == tab && it.card }.map { k -> listOf(fx.find { it.kind == k } ?: Fx(k)) }).filter { x -> x.any { it.kind.pass != null } }
    LaunchedEffect(still, wantedLists) {
        if (wantedLists.isEmpty()) return@LaunchedEffect
        val w = 220; val h = 176; val lab = Lab(w, h)
        try {
            lab.load { paper(it, w.toFloat(), h.toFloat()) }
            // two pictures for each, so that none is changed while it is shown
            val pairs = wantedLists.associateWith { List(2) { androidx.core.graphics.createBitmap(w, h) } }; var n = 0
            while (true) {
                val t = clock.value % LOOP; n++
                for ((x, b) in pairs) { lab.develop(x.optics(t, exp(-(t % 650) / 150f)), t, b[n % 2]); developed[x] = b[n % 2] }
                kotlinx.coroutines.delay(35)
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { android.util.Log.e("VideoApp", "samples", e) } finally { lab.close() }
    }
    fun sample(cv: android.graphics.Canvas, w: Float, h: Float, t: Long, pulse: Float, list: List<Fx>, move: Move = Move.NONE) {
        val go = list.sway(t, pulse, WHOLE); val k = list.margin(WHOLE) * go.scale * move.zoom(t, LOOP); val m = minOf(w, h)
        val n = cv.save(); cv.translate(w / 2 + go.x * m, h / 2 + go.y * m); cv.rotate(go.turn); cv.scale(k, k)
        val b = developed[list]
        if (b != null) { cv.scale(1f, -1f); cv.drawBitmap(b, null, android.graphics.RectF(-w / 2, -h / 2, w / 2, h / 2), Paint(Paint.FILTER_BITMAP_FLAG)) } else { cv.translate(-w / 2, -h / 2); paper(cv, w, h) }
        cv.restoreToCount(n)
        Shapes.around(cv, list, null, w, h, t, pulse)
        list.find { it.kind == Effect.FLASH }?.let { f -> val a = exp(-(t % 1300) / 130f); cv.drawColor(f.tint and 0xFFFFFF or ((a * 255).toInt() shl 24)) }
    }

    @Composable fun soundPill(match: Sound?) { val x = sound ?: match
        if (x != null && (s != null || x.loop)) Pill(sound != null, { put({ f -> with(f, fx, if (sound == null) match else null) }) }) {
            Icon(if (sound == null) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp, null, Modifier.size(18.dp), tint = Skin.Cyan); Text(stringResource(x.label), style = MaterialTheme.typography.labelMedium)
        } }
    @Composable fun morePill() = Pill(more, { more = !more }) { Icon(Icons.Rounded.Tune, null, Modifier.size(18.dp)); Text(stringResource(R.string.more), style = MaterialTheme.typography.labelMedium) }

    val group = FxGroup.entries.find { it.label == tab }
    val all = Effect.entries.filter { it.group == group && (if (l != null) it.layer && (it != Effect.COUNT || l.isText) else it.card) }
    val now = fx.find { it.kind == current } ?: fx.lastOrNull { it.kind in all }

    val detail: (@Composable ColumnScope.() -> Unit)? = when {
        group != null && now != null -> ({
            fun set(n: Fx) = fx.map { if (it.kind == n.kind) n else it }
            BrandSlider(now.amount, 0.05f..1f, Icons.Rounded.AutoAwesome, percent(now.amount), { vm.endGesture(); onShow(false) }) { v -> vm.gesture { f -> with(f, set(now.copy(amount = v))) } }
            val rhythm = now.kind.beat && film.mood != null && (l == null || now.kind != Effect.BLUR); val colours = now.kind.color != null || now.kind == Effect.RING
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                soundPill(now.kind.sound)
                if (rhythm || colours) morePill()
                if (more && rhythm) Pill(now.beat, { put({ f -> with(f, set(now.copy(beat = !now.beat))) }) }) { Icon(Icons.Rounded.MusicNote, null, Modifier.size(18.dp), tint = Skin.Lime); Text(stringResource(R.string.on_beat), style = MaterialTheme.typography.labelMedium) }
            }
            if (more && colours) ColorRow(now.color ?: now.kind.color ?: 0) { col -> put({ f -> with(f, set(now.copy(color = if (now.kind == Effect.RING && now.color == col) null else col))) }) }
            if (now.kind == Effect.COUNT && l?.text?.counts() == false) Text(stringResource(R.string.count_hint), color = Skin.Yellow, style = MaterialTheme.typography.bodySmall)
        })
        tab == R.string.look && (s?.look ?: film.look) != Look.NONE -> ({
            val a = s?.lookAmount ?: film.lookAmount
            BrandSlider(a, 0f..1f, Icons.Rounded.Opacity, percent(a), vm::endGesture) { v -> vm.gesture { f -> if (s != null) card(f) { it.copy(lookAmount = v) } else f.copy(lookAmount = v) } }
        })
        l != null && ((tab == R.string.enter && l.enter != Enter.NONE) || (tab == R.string.leave && l.until != null)) -> ({
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { if (tab == R.string.enter) soundPill(l.enter.sound); morePill() }
            if (more) {
                val ms = l.pace ?: Layers.enterMs(l)
                BrandSlider(ms / 1000f, 0.1f..3f, Icons.Rounded.Schedule, secs(ms), { vm.endGesture(); onShow(tab == R.string.leave) }) { v -> vm.gesture { f -> layer(f, l.copy(pace = (v * 20).roundToInt() * 50L)) } }
                if (tab == R.string.enter) Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                    for (e in Ease.entries) Pill(l.ease == e, { put({ f -> layer(f, l.copy(ease = if (l.ease == e) null else e)) }) }) { Text(stringResource(e.label), style = MaterialTheme.typography.labelMedium) }
                }
            }
        })
        else -> null
    }

    val what = if (l != null) stringResource(if (l.isText) R.string.text else if (l.isPicture) R.string.picture else if (l.shape != null) R.string.shape else R.string.sticker)
        else if (s != null) stringResource(R.string.scene_n, film.scenes.indexOfFirst { it.id == s.id } + 1) else stringResource(R.string.whole_film)
    Browser(stringResource(R.string.effects) + " · " + what, tabs, tab, { wanted = it }, onBack, 82.dp, detail = detail) {
        when (tab) {
            R.string.recipes -> {
                item { Tile(stringResource(R.string.without), fx.isEmpty() && sound == null && (l == null || l.enter == Enter.NONE), {
                    put({ f -> if (l != null) layer(f, l.copy(fx = emptyList(), sound = null, enter = Enter.NONE, ease = null, pace = null)) else card(f) { it.copy(fx = emptyList(), sound = null, move = Move.NONE) } })
                }) { m -> Box(m, Alignment.Center) { Icon(Icons.Rounded.Block, null, tint = Skin.Muted) } } }
                items(Recipe.entries.filter { it.layer == (l != null) }) { r ->
                    val on = if (l != null) l == l.with(r) else s == s!!.with(r)
                    Tile(stringResource(r.label), on, { put({ f -> if (l != null) layer(f, l.with(r)) else card(f) { it.with(r) } }) }) { m ->
                        Sample(m, clock) { cv, w, h, t, p -> if (model != null) sample(cv, w, h, t, p, model.with(r).copy(at = 150)) else sample(cv, w, h, t, p, r.fx, r.move ?: Move.NONE) }
                    }
                }
            }
            R.string.look -> items(Look.entries) { k ->
                Tile(stringResource(k.label), (s?.look ?: film.look) == k, { vm.commit { f -> if (s != null) card(f) { it.copy(look = k) } else f.copy(look = k) } }) { m ->
                    if (seen != null) Thumb(seen.copy(look = k, lookAmount = 1f), film.aspect, m) else Box(m)
                }
            }
            R.string.enter -> items(Enter.entries.filter { it != Enter.TYPE || l!!.isText }) { k ->
                Tile(stringResource(k.label), l!!.enter == k, {
                    // the noise belongs to the entrance, unless another one was chosen
                    put({ f -> layer(f, l.copy(enter = k, ease = null, pace = null, sound = if (l.sound == null && l.enter.sound == null || l.sound == l.enter.sound) k.sound else l.sound)) })
                }) { m -> Sample(m, clock) { cv, w, h, t, p -> sample(cv, w, h, t, p, model!!.copy(enter = k, at = 250)) } }
            }
            R.string.leave -> items(listOf<Enter?>(null) + Enter.entries.filter { it != Enter.TYPE && it != Enter.NONE }) { k ->
                val on = if (l!!.until == null) k == null else (l.leave ?: l.enter) == k
                Tile(stringResource(k?.label ?: R.string.stays), on, {
                    put({ f -> layer(f, if (k == null) l.copy(until = null, leave = null) else l.copy(leave = k, until = l.until ?: s!!.durationMs)) }, true)
                }) { m -> Sample(m, clock) { cv, w, h, t, p -> sample(cv, w, h, t, p, model!!.copy(leave = k, until = if (k == null) null else 1700)) } }
            }
            R.string.move -> items(Move.entries) { k ->
                Tile(stringResource(k.label), s!!.move == k, { put({ f -> card(f) { it.copy(move = k) } }) }) { m -> Sample(m, clock) { cv, w, h, t, p -> sample(cv, w, h, t, p, emptyList(), k) } }
            }
            R.string.sound -> items(listOf<Sound?>(null) + Sound.entries) { k ->
                Tile(stringResource(k?.label ?: R.string.without), sound == k, { put({ f -> with(f, fx, k) }) }) { m -> Emoji(m, k?.emoji ?: "🔇") }
            }
            else -> items(all) { k ->
                val on = fx.any { it.kind == k }
                Tile(stringResource(k.label), on, {
                    if (on && now?.kind == k) { current = null; put({ f -> with(f, fx.filter { it.kind != k }, if (sound == k.sound) null else sound) }) }
                    else if (on) current = k
                    else { current = k; put({ f -> with(f, fx + Fx(k), sound ?: k.sound) }) }
                }, strong = on && now?.kind == k) { m ->
                    val e = listOf(fx.find { it.kind == k } ?: Fx(k))
                    Sample(m, clock) { cv, w, h, t, p -> if (model != null) sample(cv, w, h, t, p, when (k) { Effect.COUNT -> model.copy(text = "100", scale = model.scale * 0.8f); Effect.BLUR -> model.copy(enter = Enter.LEFT, at = 250, pace = 900); else -> model }.copy(fx = e)) else sample(cv, w, h, t, p, e) }
                }
            }
        }
    }
}

// ---- fonts

private enum class FontGroup(val label: Int, val fonts: List<Style>) {
    ALL(R.string.all, Style.entries),
    BOLD(R.string.fonts_bold, listOf(Style.LOUD, Style.MODERN, Style.POSTER, Style.RETRO, Style.MARKER)),
    PLAIN(R.string.fonts_plain, listOf(Style.CLEAN, Style.SOFT, Style.MODERN, Style.SERIF)),
    WRITTEN(R.string.fonts_written, listOf(Style.HANDWRITING, Style.CALLIGRAPHY, Style.BRUSH, Style.MARKER)),
    SPECIAL(R.string.fonts_special, listOf(Style.PIXEL, Style.TYPEWRITER, Style.RETRO, Style.LOUD)),
}

/** Shows the beginning of the user's own text in every font. */
@Composable
internal fun FontBrowser(l: Layer, onPick: (Style) -> Unit, onBack: () -> Unit) {
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(R.string.all) }
    val words = l.text.split(Regex("\\s+")).filter { it.isNotEmpty() }.fold("") { a, w -> if (a.isEmpty()) w.take(12) else if (a.length + w.length < 12) "$a $w" else a }.ifEmpty { "Abc" }
    Browser(stringResource(R.string.font), FontGroup.entries.map { it.label }, tab, { tab = it }, onBack, 148.dp, if (tab == R.string.all) (l.style.ordinal - 2).coerceAtLeast(0) else 0) {
        items(FontGroup.entries.first { it.label == tab }.fonts) { f ->
            Tile(stringResource(f.label), l.style == f, { onPick(f) }) { m -> Box(m.padding(horizontal = 8.dp), Alignment.Center) { Text(words, fontFamily = FAMILIES[f], fontWeight = f.weight?.let { FontWeight(it) }, fontSize = 22.sp * f.size, maxLines = 1, softWrap = false) } }
        }
    }
}

// ---- music

internal val Mood.label get() = when (this) {
    Mood.LOFI -> R.string.mood_lofi; Mood.SUMMER -> R.string.mood_summer; Mood.WIDE -> R.string.mood_wide; Mood.PIXEL -> R.string.mood_pixel; Mood.CAMPFIRE -> R.string.mood_campfire; Mood.CAFE -> R.string.mood_cafe
    Mood.DREAM -> R.string.mood_dream; Mood.CLUB -> R.string.mood_club; Mood.FUNK -> R.string.mood_funk; Mood.TRAP -> R.string.mood_trap; Mood.HERO -> R.string.mood_hero
    Mood.O_DU_FROEHLICHE -> R.string.mood_o_du_froehliche; Mood.SILENT_NIGHT -> R.string.mood_silent_night; Mood.LEISE_RIESELT -> R.string.mood_leise_rieselt; Mood.O_TANNENBAUM -> R.string.mood_o_tannenbaum
    Mood.IHR_KINDERLEIN -> R.string.mood_ihr_kinderlein; Mood.JOY_TO_THE_WORLD -> R.string.mood_joy_to_the_world; Mood.JINGLE_BELLS -> R.string.mood_jingle_bells; Mood.MERRY_CHRISTMAS -> R.string.mood_merry_christmas
}
private val Mood.sound get() = when (this) {
    Mood.LOFI -> R.string.with_lofi; Mood.SUMMER -> R.string.with_summer; Mood.WIDE -> R.string.with_wide; Mood.PIXEL -> R.string.with_pixel; Mood.CAMPFIRE -> R.string.with_campfire; Mood.CAFE -> R.string.with_cafe
    Mood.DREAM -> R.string.with_dream; Mood.CLUB -> R.string.with_club; Mood.FUNK -> R.string.with_funk; Mood.TRAP -> R.string.with_trap; Mood.HERO -> R.string.with_hero
    Mood.O_DU_FROEHLICHE, Mood.SILENT_NIGHT, Mood.LEISE_RIESELT, Mood.O_TANNENBAUM -> R.string.with_carol_calm
    Mood.IHR_KINDERLEIN, Mood.JOY_TO_THE_WORLD, Mood.JINGLE_BELLS, Mood.MERRY_CHRISTMAS -> R.string.with_carol_bright
}
private val Mood.emoji get() = when (this) {
    Mood.LOFI -> "🌙"; Mood.SUMMER -> "🌞"; Mood.WIDE -> "🏔️"; Mood.PIXEL -> "👾"; Mood.CAMPFIRE -> "🔥"; Mood.CAFE -> "☕"; Mood.DREAM -> "🫧"; Mood.CLUB -> "🪩"; Mood.FUNK -> "🕺"; Mood.TRAP -> "🧢"; Mood.HERO -> "🦸"
    Mood.O_DU_FROEHLICHE -> "✨"; Mood.SILENT_NIGHT -> "🌟"; Mood.LEISE_RIESELT -> "❄️"; Mood.O_TANNENBAUM -> "🎄"; Mood.IHR_KINDERLEIN -> "🐑"; Mood.JOY_TO_THE_WORLD -> "🎺"; Mood.JINGLE_BELLS -> "🔔"; Mood.MERRY_CHRISTMAS -> "🎁"
}

private enum class MusicGroup(val label: Int, val moods: List<Mood>) {
    ALL(R.string.all, Mood.entries),
    CALM(R.string.music_calm, listOf(Mood.LOFI, Mood.CAFE, Mood.DREAM)),
    HAPPY(R.string.music_happy, listOf(Mood.SUMMER, Mood.CAMPFIRE, Mood.FUNK, Mood.PIXEL)),
    DRIVING(R.string.music_driving, listOf(Mood.CLUB, Mood.TRAP, Mood.FUNK, Mood.PIXEL)),
    BIG(R.string.music_big, listOf(Mood.WIDE, Mood.HERO, Mood.DREAM)),
    CHRISTMAS(R.string.music_christmas, listOf(Mood.O_DU_FROEHLICHE, Mood.SILENT_NIGHT, Mood.LEISE_RIESELT, Mood.O_TANNENBAUM, Mood.IHR_KINDERLEIN, Mood.JOY_TO_THE_WORLD, Mood.JINGLE_BELLS, Mood.MERRY_CHRISTMAS)),
}

@Composable
internal fun MusicBrowser(film: Film, vm: EditorViewModel, onSnapped: (Int) -> Unit, onShow: () -> Unit, onBack: () -> Unit) {
    var tab by androidx.compose.runtime.saveable.rememberSaveable { mutableIntStateOf(R.string.all) }
    val detail: (@Composable ColumnScope.() -> Unit)? = if (film.mood == null) null else ({
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            Tool(Icons.Rounded.Casino, stringResource(R.string.variation), tint = Skin.Cyan) { vm.commit { it.copy(seed = it.seed + 1) }; onShow() }
            Tool(Icons.Rounded.MusicNote, stringResource(R.string.snap_beat), tint = Skin.Lime) {
                val new = film.snappedToBeat(); val n = film.scenes.zip(new.scenes).count { (a, b) -> a != b }
                vm.commit { it.snappedToBeat() }; onSnapped(n); if (n > 0) onShow()
            }
            if (film.base.any { it.scene.kind == Kind.VIDEO && it.scene.volume > 0 }) BalancePill(film, vm)
        }
        BrandSlider(film.musicVolume, 0f..1f, Icons.AutoMirrored.Rounded.VolumeUp, percent(film.musicVolume), vm::endGesture) { v -> vm.gesture { it.copy(musicVolume = v) } }
    })
    Browser(stringResource(R.string.music), MusicGroup.entries.map { it.label }, tab, { tab = it }, onBack, 148.dp, if (tab == R.string.all) ((film.mood?.ordinal ?: 0) - 1).coerceAtLeast(0) else 0, detail) {
        fun pick(m: Mood?) { vm.commit { it.copy(mood = m) }; if (m != null) onShow() }
        if (tab == R.string.all) item { MusicTile("🔇", stringResource(R.string.music_none), "", film.mood == null) { pick(null) } }
        items(MusicGroup.entries.first { it.label == tab }.moods) { m -> MusicTile(m.emoji, stringResource(m.label), stringResource(m.sound), film.mood == m) { pick(m) } }
    }
}

@Composable
private fun MusicTile(emoji: String, name: String, with: String, on: Boolean, onTap: () -> Unit) {
    val shape = RoundedCornerShape(16.dp)
    Row(Modifier.bouncyClick(onClick = onTap).fillMaxWidth().height(66.dp).clip(shape).background(Skin.Surface2).border(2.5.dp, if (on) Skin.brandWide else SolidColor(Color.Transparent), shape).padding(horizontal = 10.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Text(emoji, fontSize = 22.sp)
        Column { Text(name, style = MaterialTheme.typography.labelLarge, maxLines = 2, overflow = TextOverflow.Ellipsis); if (with.isNotEmpty()) Text(with, color = Skin.Muted, style = MaterialTheme.typography.labelSmall, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Start) }
    }
}
