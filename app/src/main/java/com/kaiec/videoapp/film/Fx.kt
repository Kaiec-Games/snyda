package com.kaiec.videoapp.film

import androidx.annotation.StringRes
import com.kaiec.videoapp.R
import com.kaiec.videoapp.music.Hit
import com.kaiec.videoapp.music.Sound
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.pow
import kotlin.math.sin

/** How a movement gets going and comes to rest: 0..1 in, about 0..1 out. */
enum class Ease(@StringRes val label: Int, private val f: (Float) -> Float) {
    LINEAR(R.string.ease_linear, { it }),
    SOFT(R.string.ease_soft, { 1 - (1 - it).pow(3) }),
    SMOOTH(R.string.ease_smooth, { it * it * (3 - 2 * it) }),
    BACK(R.string.ease_back, { val x = it - 1; 1 + 2.7f * x * x * x + 1.7f * x * x }),
    ELASTIC(R.string.ease_elastic, { 1 + 2f.pow(-9 * it) * sin((it * 9 - 0.75f) * 2 * PI.toFloat() / 3) }),
    BOUNCE(R.string.ease_bounce, { p -> val n = 7.5625f; when { p < 1 / 2.75f -> n * p * p; p < 2 / 2.75f -> n * (p - 1.5f / 2.75f).pow(2) + 0.75f; p < 2.5f / 2.75f -> n * (p - 2.25f / 2.75f).pow(2) + 0.9375f; else -> n * (p - 2.625f / 2.75f).pow(2) + 0.984375f } });

    fun at(p: Float) = if (p <= 0f) 0f else if (p >= 1f) 1f else f(p)
}

enum class FxGroup(@StringRes val label: Int) { EDGE(R.string.fxg_edge), LIGHT(R.string.fxg_light), RETRO(R.string.fxg_retro), MOTION(R.string.fxg_motion) }

/** Effects that change the pictures themselves run in the shaders of [Lens]: on the PICTURE only, so that texts stay readable, or on ALL that is seen. */
enum class Pass { PICTURE, ALL }

/**
 * What goes on while something is seen. Works on a layer, on a card or on the whole film; [layer] and
 * [card] say where it makes sense. [color] is the usual colour of those that have one. Without a [pass] an
 * effect of a card is drawn; on layers all of them are.
 */
enum class Effect(@StringRes val label: Int, val group: FxGroup, val layer: Boolean = true, val card: Boolean = true, val color: Int? = null, val moving: Boolean = false, val beat: Boolean = true, val pass: Pass? = null) {
    OUTLINE(R.string.fx_outline, FxGroup.EDGE, color = -1),
    FRAME(R.string.fx_frame, FxGroup.EDGE, card = false, color = -1),
    RING(R.string.fx_ring, FxGroup.EDGE, moving = true),
    SHADOW(R.string.fx_shadow, FxGroup.EDGE, card = false, beat = false),
    GLOW(R.string.fx_glow, FxGroup.LIGHT, color = 0xFFFF4FA3.toInt()),
    FLICKER(R.string.fx_flicker, FxGroup.LIGHT, card = false, moving = true, beat = false),
    FLASH(R.string.fx_flash, FxGroup.LIGHT, layer = false, color = -1, moving = true),
    VIGNETTE(R.string.fx_vignette, FxGroup.LIGHT, layer = false),
    BLOOM(R.string.fx_bloom, FxGroup.LIGHT, layer = false, pass = Pass.PICTURE),
    LEAK(R.string.fx_leak, FxGroup.LIGHT, layer = false, color = 0xFFFF7A2E.toInt(), moving = true, beat = false, pass = Pass.ALL),
    SHINE(R.string.fx_shine, FxGroup.LIGHT, color = -1, moving = true, pass = Pass.ALL),
    OLDFILM(R.string.fx_oldfilm, FxGroup.RETRO, layer = false, moving = true, beat = false, pass = Pass.ALL),
    TAPE(R.string.fx_tape, FxGroup.RETRO, layer = false, moving = true, beat = false, pass = Pass.ALL),
    GLITCH(R.string.fx_glitch, FxGroup.RETRO, moving = true, pass = Pass.ALL),
    SPLIT(R.string.fx_split, FxGroup.RETRO, pass = Pass.ALL),
    PIXELATE(R.string.fx_pixelate, FxGroup.RETRO, layer = false, pass = Pass.PICTURE),
    HALFTONE(R.string.fx_halftone, FxGroup.RETRO, layer = false, pass = Pass.PICTURE),
    SHAKE(R.string.fx_shake, FxGroup.MOTION, moving = true),
    PULSE(R.string.fx_pulse, FxGroup.MOTION, moving = true),
    FLOAT(R.string.fx_float, FxGroup.MOTION, moving = true, beat = false),
    SWING(R.string.fx_swing, FxGroup.MOTION, card = false, moving = true, beat = false),
    SPIN(R.string.fx_spin, FxGroup.MOTION, card = false, moving = true, beat = false),
    /** On a layer while it comes and goes, on a card right after the cut. */
    BLUR(R.string.fx_blur, FxGroup.MOTION, pass = Pass.PICTURE),
    COUNT(R.string.fx_count, FxGroup.MOTION, card = false, moving = true, beat = false),
}

/** An effect in use. With [beat] it follows the big drum of the music instead of going on evenly. */
data class Fx(val kind: Effect, val amount: Float = 0.5f, val color: Int? = null, val beat: Boolean = false) {
    val moves get() = kind.moving || beat
    val tint get() = color ?: kind.color ?: -1
}

/** A shift (as part of the shorter side), turn in degrees and enlargement at one moment. */
data class Sway(val x: Float = 0f, val y: Float = 0f, val turn: Float = 0f, val scale: Float = 1f) {
    operator fun plus(o: Sway) = Sway(x + o.x, y + o.y, turn + o.turn, scale * o.scale)
}

private const val TWO_PI = 2 * PI
/** The same in every playback, but without a visible pattern. */
private fun wobble(t: Double, k: Double) = (sin(t * 0.0471 * k + k) * 0.6 + sin(t * 0.0313 * k + 2.1 * k) * 0.4).toFloat()

/** Where these effects push something at time [t]. [size] = 1 for layers; whole cards move less. */
fun List<Fx>.sway(t: Long, pulse: Float, size: Float = 1f): Sway = fold(Sway()) { s, f ->
    val a = f.amount; val p = t.toDouble()
    s + when (f.kind) {
        Effect.SHAKE -> (a * 0.05f * size * (if (f.beat) pulse else 0.6f)).let { k -> Sway(wobble(p, 1.0) * k, wobble(p, 1.27) * k, wobble(p, 0.83) * k * 60) }
        Effect.PULSE -> Sway(scale = 1 + a * 0.4f * size * (if (f.beat) pulse else (0.5 - 0.5 * kotlin.math.cos(p * TWO_PI / 900)).toFloat()))
        Effect.FLOAT -> Sway((sin(p * TWO_PI / 3700) * a * 0.03 * size).toFloat(), (sin(p * TWO_PI / 2600 + 1) * a * 0.05 * size).toFloat(), (sin(p * TWO_PI / 4300 + 2) * a * 5 * size).toFloat())
        Effect.SWING -> Sway(turn = (sin(p * TWO_PI / 1400) * a * 24).toFloat())
        Effect.SPIN -> Sway(turn = (p * 360 / (7000 - 6000 * a) % 360).toFloat())
        else -> Sway()
    }
}

/** How much a full picture must be enlarged so that its edges stay hidden while it moves. */
fun List<Fx>.margin(size: Float): Float = 1 + sumOf { f -> (f.amount * size * when (f.kind) { Effect.SHAKE -> 0.05f * 2 + 0.05f * 60 * 0.035f; Effect.FLOAT -> 0.1f + 5 * 0.035f; else -> 0f }).toDouble() }.toFloat()
/** Movement of cards and films compared with layers. */
const val WHOLE = 0.45f

/** A lamp with a loose contact; never faster than three changes a second. */
fun flicker(t: Long, a: Float): Float { val n = floor(t / 340.0); val x = sin(n * 12.9898) * 43758.5453; return if (x - floor(x) < 0.3) 1 - 0.75f * a else 1f }

/** The same number between 0 and 1 for the same [n] and [k], in every playback. */
internal fun chance(n: Long, k: Int): Float { val x = sin(n * 12.9898 + k * 78.233) * 43758.5453; return (x - floor(x)).toFloat() }

/** What a shader needs to know about an effect at one moment. [way] = how far a light that passes by has come, 0..1. */
data class Optic(val amount: Float, val color: Int, val way: Float = 0f)

/**
 * [t] = time since it began, [cut] = since the last cut. null = nothing is seen of it right now. A picture
 * that stands [still] for editing is spared what lasts only a moment.
 */
fun Fx.optic(t: Long, cut: Long, pulse: Float, still: Boolean = false): Optic? = when (kind) {
    Effect.BLUR -> if (still) 0f else if (beat) pulse else exp(-cut / 160f)
    // bursts at irregular times; the first one comes at once, together with the noise
    Effect.GLITCH -> if (still || !(if (beat) pulse > 0.3f else (t / 260).let { it == 0L || chance(it, 1) < 0.28f })) 0f else 1f
    Effect.SHINE -> if (still) 0f else 1f
    else -> if (beat && !still) 0.2f + 0.8f * pulse else 1f
}.let { k ->
    val way = if (kind != Effect.SHINE) 0f else if (beat) -kotlin.math.ln(pulse.coerceAtLeast(1e-6f)) / 3 else t % 2600 / 800f
    if (amount * k < 0.02f || way > 1f) null else Optic(amount * k, tint, way)
}
/** Two of a kind, one on the card and one on the film: the stronger one counts. */
internal fun Iterable<Pair<Effect, Optic?>>.strongest(): Map<Effect, Optic> = LinkedHashMap<Effect, Optic>().also { m -> for ((k, o) in this) if (o != null && o.amount > (m[k]?.amount ?: 0f)) m[k] = o }
fun List<Fx>.optics(t: Long, pulse: Float): Map<Effect, Optic> = filter { it.kind.pass != null }.map { it.kind to it.optic(t, t, pulse) }.strongest()

/** How long numbers count. */
fun Fx.countMs() = (700 + 2600 * amount).toLong()
private val NUMBER = Regex("\\d+(?:[.,]\\d+)*")
fun String.counts() = NUMBER.containsMatchIn(this)

/** The text while its numbers are on their way up; [p] = 1 is the text itself. Separators keep their meaning. */
fun String.counted(p: Float): String = if (p >= 1f) this else NUMBER.replace(this) { m ->
    val digits = m.value.filter { it.isDigit() }; val full = digits.toLongOrNull()?.takeIf { digits.length < 16 } ?: return@replace m.value
    // places of the separators, counted from the end; a last group that isn't three long is a decimal part
    val seps = m.value.withIndex().filter { !it.value.isDigit() }.map { (i, c) -> m.value.substring(i).count { it.isDigit() } to c }
    val part = seps.lastOrNull()?.first?.takeIf { it != 3 } ?: 0
    val now = kotlin.math.round(full * p.toDouble()).toLong().toString().padStart(part + 1, '0')
    buildString { now.forEachIndexed { i, c -> val left = now.length - i; if (i > 0) seps.find { it.first == left }?.let { append(it.second) }; append(c) } }
}

// ---- in film time

/** How hard the drum was hit just before this moment, 0..1. */
fun Film.pulse(ms: Long): Float {
    val i = kicks.binarySearchBy(ms) { it.first }.let { if (it >= 0) it else -it - 2 }
    return if (i < 0) 0f else kicks[i].let { (t, g) -> g * exp(-(ms - t) / 150f) }
}

/** The card's own effects and those of the film together. */
fun Film.sway(s: Scene?, ms: Long): Sway = pulse(ms).let { p -> (s?.fx.orEmpty().sway(s?.let { ms - startOf(it.id) } ?: 0, p, WHOLE)) + fx.sway(ms, p, WHOLE) }
fun Film.margin(s: Scene?) = s?.fx.orEmpty().margin(WHOLE) * fx.margin(WHOLE)

/** What the shaders do at a moment of the film. */
fun Film.optics(s: Scene?, ms: Long, still: Boolean = false): Map<Effect, Optic> {
    val card = s?.fx.orEmpty().filter { it.kind.pass != null }; val all = fx.filter { it.kind.pass != null }
    if (card.isEmpty() && all.isEmpty()) return emptyMap()
    val p = pulse(ms); val t = ms - (s?.let { startOf(it.id) } ?: 0); val cut = ms - (base.lastOrNull { it.at <= ms }?.at ?: 0)
    return (card.map { it.kind to it.optic(t, t, p, still) } + all.map { it.kind to it.optic(ms, cut, p, still) }).strongest()
}

class Flash(val at: Long, val color: Int, val amount: Float)

/** At most three in a second, whatever a template asks for: more can trigger seizures. */
internal fun Film.findFlashes(): List<Flash> {
    val all = ArrayList<Flash>()
    fun add(f: Fx, from: Long, to: Long, starts: List<Long>) { for (t in if (f.beat) kicks.filter { it.second > 0.25f }.map { it.first } else starts) if (t in from until to) all += Flash(t, f.tint, f.amount) }
    for (s in slots) for (f in s.scene.fx) if (f.kind == Effect.FLASH) add(f, s.at, s.end, listOf(s.at))
    for (f in fx) if (f.kind == Effect.FLASH) add(f, 0, durationMs, base.map { it.at })
    val out = ArrayList<Flash>(); for (f in all.sortedBy { it.at }) if (out.isEmpty() || f.at - out.last().at >= 350) out += f
    return out
}
fun Film.flash(ms: Long): Pair<Int, Float>? = flashes.lastOrNull { it.at <= ms }?.let { f -> (f.amount * 1.2f).coerceAtMost(1f).times(exp(-(ms - f.at) / 130f)).takeIf { it > 0.02f }?.let { f.color to it } }

/** Every noise of the film with its moment. */
fun Film.hits(): List<Hit> {
    val out = ArrayList<Hit>()
    fun hit(s: Sound, at: Long, end: Long) { out += when {
        s.loop -> Hit(s, at, ms = minOf(end, durationMs) - at)
        // it leads up to the moment; at the very beginning there is nothing before
        s.lead && at >= 300 -> Hit(s, at - s.ms)
        else -> Hit(s, at)
    } }
    sound?.let { hit(it, 0, durationMs) }
    for (slot in slots) {
        slot.scene.sound?.let { hit(it, slot.at, slot.end) }
        for (l in slot.scene.layers) {
            val s = l.sound ?: continue; val from = slot.at + l.at; val n = l.text.count { !it.isWhitespace() }; val count = l.fx.find { it.kind == Effect.COUNT }
            if (s == Sound.KEYS && l.enter == Enter.TYPE && n > 0) { val len = Layers.enterMs(l); l.text.forEachIndexed { i, c -> if (!c.isWhitespace()) out += Hit(s, from + (len * i / l.text.length), 0.7f + 0.3f * abs(wobble(i * 97.0, 1.0))) } }
            else if (s == Sound.TICK && count != null && l.text.counts()) { val k = 22; for (i in 1..k) out += Hit(s, from + (count.countMs() * (1 - (1 - i / k.toFloat()).pow(1 / 3f))).toLong(), if (i == k) 1f else 0.6f) }
            else hit(s, from, slot.at + minOf(l.until ?: Long.MAX_VALUE, slot.scene.durationMs))
        }
    }
    return out.filter { it.at < durationMs && it.at + (if (it.sound.lead) it.sound.ms else 1) > 0 && (!it.sound.loop || it.ms > 0) }.sortedBy { it.at }
}

/** Ready-made combinations, for a layer or for a card. */
enum class Recipe(@StringRes val label: Int, val fx: List<Fx>, val sound: Sound? = null, val enter: Enter? = null, val ease: Ease? = null, val move: Move? = null, val layer: Boolean = true) {
    NEON(R.string.rec_neon, listOf(Fx(Effect.GLOW, 0.8f), Fx(Effect.FLICKER, 0.5f)), Sound.ZAP, Enter.FADE),
    STAR(R.string.rec_star, listOf(Fx(Effect.RING, 0.5f), Fx(Effect.GLOW, 0.4f, 0xFFFFD84D.toInt())), Sound.SPARKLE, Enter.POP, Ease.ELASTIC),
    SLAM(R.string.rec_slam, listOf(Fx(Effect.SHADOW, 0.6f)), Sound.BOOM, Enter.STAMP, Ease.BOUNCE),
    FLY(R.string.rec_fly, listOf(Fx(Effect.OUTLINE, 0.4f)), Sound.WHOOSH, Enter.LEFT, Ease.BACK),
    BEAT(R.string.rec_beat, listOf(Fx(Effect.PULSE, 0.6f, beat = true), Fx(Effect.GLOW, 0.6f, 0xFF2EE6F5.toInt(), true)), Sound.POP, Enter.POP),
    CLOUD(R.string.rec_cloud, listOf(Fx(Effect.FLOAT, 0.6f), Fx(Effect.SHADOW, 0.4f)), null, Enter.FADE, Ease.SMOOTH),
    GLITCH(R.string.rec_glitch, listOf(Fx(Effect.GLITCH, 0.6f), Fx(Effect.SPLIT, 0.4f)), Sound.GLITCH, Enter.NONE),
    GOLD(R.string.rec_gold, listOf(Fx(Effect.SHINE, 0.9f), Fx(Effect.SHADOW, 0.5f)), Sound.SPARKLE, Enter.POP),
    SPEED(R.string.rec_speed, listOf(Fx(Effect.BLUR, 0.7f)), Sound.WHOOSH, Enter.RIGHT, Ease.BACK),
    IMPACT(R.string.rec_impact, listOf(Fx(Effect.FLASH, 0.8f), Fx(Effect.SHAKE, 0.8f, beat = true)), Sound.BOOM, move = Move.PUNCH, layer = false),
    CLUB(R.string.rec_club, listOf(Fx(Effect.PULSE, 0.5f, beat = true), Fx(Effect.GLOW, 0.8f, 0xFF8B5CF6.toInt(), true)), layer = false),
    CINEMA(R.string.rec_cinema, listOf(Fx(Effect.VIGNETTE, 0.7f), Fx(Effect.FLOAT, 0.4f)), move = Move.IN, layer = false),
    PAPARAZZI(R.string.rec_paparazzi, listOf(Fx(Effect.FLASH, 0.9f), Fx(Effect.OUTLINE, 0.6f)), Sound.SHUTTER, layer = false),
    SILENT(R.string.rec_silent, listOf(Fx(Effect.OLDFILM, 0.8f)), Sound.PROJECTOR, layer = false),
    TAPE(R.string.rec_tape, listOf(Fx(Effect.TAPE, 0.7f)), layer = false),
    SIGNAL(R.string.rec_signal, listOf(Fx(Effect.GLITCH, 0.7f), Fx(Effect.SPLIT, 0.3f)), Sound.GLITCH, layer = false),
    SUNNY(R.string.rec_sunny, listOf(Fx(Effect.LEAK, 0.7f), Fx(Effect.BLOOM, 0.5f)), layer = false),
    COMIC(R.string.rec_comic, listOf(Fx(Effect.HALFTONE, 0.5f), Fx(Effect.OUTLINE, 0.4f)), Sound.POP, layer = false),
    TURBO(R.string.rec_turbo, listOf(Fx(Effect.BLUR, 0.9f), Fx(Effect.SHAKE, 0.5f, beat = true)), Sound.IMPACT, move = Move.PUNCH, layer = false),
    SHOW(R.string.rec_show, listOf(Fx(Effect.RING, 0.6f)), Sound.WHOOSH, move = Move.PUNCH, layer = false),
}
fun Layer.with(r: Recipe) = copy(fx = r.fx, sound = r.sound, enter = r.enter ?: enter, ease = r.ease, pace = null)
fun Scene.with(r: Recipe) = copy(fx = r.fx, sound = r.sound, move = r.move ?: Move.NONE)
