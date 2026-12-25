package com.kaiec.videoapp.film

import androidx.annotation.FontRes
import androidx.annotation.StringRes
import com.kaiec.videoapp.R
import com.kaiec.videoapp.music.Composer
import com.kaiec.videoapp.music.Curve
import com.kaiec.videoapp.music.Mood
import com.kaiec.videoapp.music.Sound
import java.util.UUID
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** How far a cut may move to find a pause between words. */
const val PAUSE_REACH = 400L

fun newId(): String = UUID.randomUUID().toString().take(8)

enum class Kind { VIDEO, PHOTO, STOPMOTION, TITLE, EMPTY }

enum class Aspect(val label: String, val w: Int, val h: Int) {
    TALL("9:16", 1080, 1920), WIDE("16:9", 1920, 1080), SQUARE("1:1", 1080, 1080);
    val ratio get() = w.toFloat() / h
}

/** What an empty template scene asks for. Stored by name, so it follows the app language. */
enum class Hint(@StringRes val res: Int, val stopMotion: Boolean = false) {
    WIDE(R.string.h_wide), PEOPLE(R.string.h_people), DETAIL(R.string.h_detail), ACTION(R.string.h_action),
    FINAL(R.string.h_final), HERO(R.string.h_hero, true), TROUBLE(R.string.h_trouble, true),
    SOLUTION(R.string.h_solution, true), CLIP(R.string.h_clip), SHOOT(R.string.h_shoot, true), BEFORE(R.string.h_before), WORK(R.string.h_work, true), AFTER(R.string.h_after),
}

/**
 * A piece of a voice recording: from..to inside the file, laid at [at]. On the film's own track [at]
 * is film time; pinned to a card it counts from the start of that card (and may be negative).
 */
data class Speech(val file: String, val from: Long, val to: Long, val at: Long) {
    val end get() = at + to - from
    /** The part between two times, or null when nothing worth hearing is left. */
    fun part(a: Long, b: Long): Speech? {
        val x = maxOf(a, at); val y = minOf(b, end)
        return if (y - x < 50) null else copy(from = from + x - at, to = from + y - at, at = x)
    }
}

/** A card's voice in film time. It may begin a moment before the card; as the first card it waits instead, so no word is lost. */
fun Scene.speechFrom(start: Long): List<Speech> {
    val late = maxOf(0L, -(start + (speech.minOfOrNull { it.at } ?: 0L)))
    return speech.map { it.copy(at = it.at + start + late) }
}

/** Like recording over a tape: the new piece replaces whatever was there. */
fun List<Speech>.lay(n: Speech): List<Speech> = (flatMap { listOfNotNull(it.part(Long.MIN_VALUE / 2, n.at), it.part(n.end, Long.MAX_VALUE / 2)) } + n).sortedBy { it.at }

/** Outlines for pictures and coloured areas. An instant photo has a white border around the picture. */
enum class Shape(@StringRes val label: Int) {
    RECT(R.string.shape_rect), ROUNDED(R.string.shape_rounded), CIRCLE(R.string.shape_circle), ARCH(R.string.shape_arch),
    HEART(R.string.shape_heart), STAR(R.string.shape_star), BADGE(R.string.shape_badge), INSTANT(R.string.shape_instant),
}

/** How a layer appears or leaves. The directions say where it comes from. [sound] = what the striking ones are heard with. */
enum class Enter(@StringRes val label: Int, val sound: Sound? = null) {
    NONE(R.string.enter_none), FADE(R.string.enter_fade), POP(R.string.enter_pop), TYPE(R.string.enter_type, Sound.KEYS),
    LEFT(R.string.enter_left, Sound.WHOOSH), RIGHT(R.string.enter_right, Sound.WHOOSH), TOP(R.string.enter_top, Sound.WHOOSH), BOTTOM(R.string.enter_bottom, Sound.WHOOSH),
    STAMP(R.string.enter_stamp, Sound.BOOM), SPIN(R.string.enter_spin, Sound.SWISH), FLIP(R.string.enter_flip, Sound.SWISH),
}

/** Fonts of texts. [size] evens out how large they look, [euro] enlarges a € that is too small next to the digits. */
enum class Style(@StringRes val label: Int, @FontRes val font: Int, val outline: Boolean = false, val weight: Int? = null, val size: Float = 1f, val euro: Float = 1f) {
    LOUD(R.string.style_loud, R.font.luckiest_guy, outline = true, euro = 1.6f),
    SOFT(R.string.style_soft, R.font.fredoka, outline = true, weight = 600),
    CLEAN(R.string.style_clean, R.font.fredoka, weight = 600),
    MODERN(R.string.style_modern, R.font.montserrat, weight = 800, size = 0.95f),
    POSTER(R.string.style_poster, R.font.anton, size = 1.1f),
    SERIF(R.string.style_serif, R.font.playfair, weight = 800),
    HANDWRITING(R.string.style_handwriting, R.font.caveat, weight = 700, size = 1.35f),
    MARKER(R.string.style_marker, R.font.permanent_marker, outline = true),
    BRUSH(R.string.style_brush, R.font.pacifico, outline = true),
    CALLIGRAPHY(R.string.style_calligraphy, R.font.great_vibes, size = 1.3f),
    RETRO(R.string.style_retro, R.font.shrikhand, outline = true),
    TYPEWRITER(R.string.style_typewriter, R.font.special_elite, size = 0.95f, euro = 1.15f),
    PIXEL(R.string.style_pixel, R.font.press_start, outline = true, size = 0.6f),
}
enum class Align { LEFT, CENTER, RIGHT }

/** Camera movement on a card. */
enum class Move(@StringRes val label: Int) {
    NONE(R.string.move_none), IN(R.string.move_in), OUT(R.string.move_out), PUNCH(R.string.move_punch);

    /** Enlargement at a moment of the card. */
    fun zoom(ms: Long, durationMs: Long): Float {
        val p = (ms.toFloat() / durationMs.coerceAtLeast(1)).coerceIn(0f, 1f)
        return when (this) { NONE -> 1f; IN -> 1f + 0.25f * p; OUT -> 1.25f - 0.25f * p; PUNCH -> (1 - (ms / 350f).coerceIn(0f, 1f)).let { 1f + 0.4f * it * it * it } }
    }
}

enum class Pattern(@StringRes val label: Int) { PLAIN(R.string.back_plain), GRADIENT(R.string.back_gradient), CHECKS(R.string.back_checks), STRIPES(R.string.back_stripes), DOTS(R.string.back_dots) }

/** What is seen behind a title or around a picture that doesn't fill the frame. */
data class Backdrop(val pattern: Pattern = Pattern.PLAIN, val a: Int = -1, val b: Int = 0xFFE9E4F5.toInt())

/** Where the picture of a card sits when it doesn't fill the frame: centre and size as parts of the frame. */
data class Window(val shape: Shape = Shape.ROUNDED, val x: Float = 0.5f, val y: Float = 0.5f, val width: Float = 0.8f, val height: Float = 0.6f)

/** A blank in the texts of a template, written as {id}. */
data class Field(val id: String, val ask: String, val example: String)

/**
 * A text, a sticker, a picture in a shape or a coloured shape lying on a scene. x/y = place in the
 * frame 0..1: the centre, or for aligned texts the edge they line up with. scale 1 = normal size,
 * rotation in degrees clockwise. image = file name inside Store.stickersDir.
 */
data class Layer(
    val id: String = newId(), val text: String = "", val image: String? = null,
    val x: Float = 0.5f, val y: Float = 0.8f, val scale: Float = 1f, val rotation: Float = 0f, val color: Int = WHITE,
    /** With an image (or a [slot] for one) the picture is cropped to this shape, else it is a coloured area. */
    val shape: Shape? = null,
    /** Height of the shape as a multiple of its width. */
    val ratio: Float = 1f,
    /** Name of the picture that belongs here; several places can share one. */
    val slot: String? = null,
    val style: Style = Style.LOUD, val align: Align = Align.CENTER,
    /** Widest line as part of the frame; the text shrinks when a word is longer. null = the user decides. */
    val wrap: Float? = null,
    val enter: Enter = Enter.NONE,
    /** Appears and disappears at these times of the card. */
    val at: Long = 0, val until: Long? = null,
    /** How it goes when [until] is over; null = the way it came. */
    val leave: Enter? = null,
    /** null = what suits the entrance. */
    val ease: Ease? = null, val pace: Long? = null,
    val fx: List<Fx> = emptyList(),
    val sound: Sound? = null,
) {
    val isPicture get() = shape != null && (image != null || slot != null)
    val isText get() = image == null && shape == null

    companion object {
        const val WHITE = -1
        const val CAPTION = "caption"
        /** Look and place of all captions, until the user changes it. */
        fun captions() = Layer(CAPTION, y = 0.86f, scale = 0.75f)
        fun title(text: String) = Layer(text = text, y = 0.5f, scale = 1.6f)
    }
}

/** One picture of a stop motion clip: a file name inside Films.framesDir. [ms] only if it has a time of its own. */
data class Frame(val file: String, val ms: Long? = null) : java.io.Serializable {
    fun lasts(fps: Int) = ms ?: (1000L / fps)
}

fun List<Frame>.lasts(fps: Int) = sumOf { it.lasts(fps) }

/** Slower and a clip stands still, faster and hardly a phone can keep up. */
const val SLOWEST = 0.1f
const val FASTEST = 16f
/** Shortest and longest time for a card, in the film. */
const val BRIEF = 200L
const val LONG = 600_000L

/** How long a card lasts as long as nobody says otherwise. */
const val PHOTO_MS = 3000L

/**
 * One card of the storyboard. Everything that belongs to it (text, trim, sound) lives here, so it
 * moves along when the card moves. startMs..endMs is the used part of the source.
 */
data class Scene(
    val id: String = newId(),
    val kind: Kind,
    val uri: String? = null,
    val sourceMs: Long = 0,
    val startMs: Long = 0,
    val endMs: Long = PHOTO_MS,
    val layers: List<Layer> = emptyList(),
    val volume: Float = 1f,
    val hint: Hint? = null,
    val fps: Int = 8,
    /** The pictures the stop motion clip was made of, all of them, however it is cut. */
    val frames: List<Frame> = emptyList(),
    /** Music curve points of this card, 0..1. null = the app draws a natural arc (see Film.energyOf). */
    val energy: Float? = null,
    val joy: Float? = null,
    val speed: Float = 1f,
    val look: Look = Look.NONE,
    val lookAmount: Float = 1f,
    val framing: Framing = Framing(),
    /** Voice pinned to this card, moves along with it. Files are in Store.voiceDir. */
    val speech: List<Speech> = emptyList(),
    /**
     * Picture only: lies over the beginning of the next card and takes no time of its own. The sound
     * underneath runs on and stays in sync (B-roll over A-roll).
     */
    val over: Boolean = false,
    /** What an empty card asks for, in the words of the template. */
    val ask: String? = null,
    /** Empty cards with the same slot are filled with one clip that runs on from card to card. */
    val slot: String? = null,
    val window: Window? = null,
    val back: Backdrop? = null,
    val move: Move = Move.NONE,
    val fx: List<Fx> = emptyList(),
    /** Heard when the card begins. */
    val sound: Sound? = null,
) {
    /** Length in the film. startMs..endMs counts in the source, so speed changes it. */
    val durationMs get() = if (isClip && speed != 1f) ((endMs - startMs) / speed).roundToLong() else endMs - startMs
    val text get() = layers.firstOrNull { it.isText && it.text.isNotBlank() }?.text ?: ""
    /** The text on a single line, for lists. */
    val line get() = text.trim().replace(Regex("\\s+"), " ")
    val isClip get() = kind == Kind.VIDEO || kind == Kind.STOPMOTION

    /** Where a new picture begins in a stop motion clip, and its end; empty for everything else, which can be cut anywhere. */
    val edges: List<Long> get() = if (kind != Kind.STOPMOTION || frames.isEmpty()) emptyList()
        else frames.dropLast(1).runningFold(0L) { t, f -> t + f.lasts(fps) }.filter { it < sourceMs } + sourceMs
    private fun near(ms: Long, from: Long, to: Long) = edges.filter { it in from..to }.minByOrNull { abs(it - ms) }

    /** Moves one end of the used part; a fifth of a second always stays. */
    fun withStart(ms: Long): Scene { val last = maxOf(0, endMs - 200); return copy(startMs = near(ms, 0, last) ?: ms.coerceIn(0, last)) }
    fun withEnd(ms: Long): Scene { val first = minOf(startMs + 200, sourceMs); return copy(endMs = near(ms, first, sourceMs) ?: ms.coerceIn(first, sourceMs)) }

    /** The place in the source at which the card can be cut [ms] after its beginning; in stop motion before or after the picture seen there. null = too close to an end. */
    fun cutAt(ms: Long): Long? {
        val at = startMs + (ms * speed).toLong(); val e = edges
        return (if (e.isEmpty()) listOf(at) else listOfNotNull(e.lastOrNull { it <= at }, e.firstOrNull { it > at })).filter { it - startMs >= 200 && endMs - it >= 200 }.minByOrNull { abs(it - at) }
    }

    /** The pictures that are left after cutting. */
    val usedFrames: List<Frame> get() = edges.let { e -> frames.filterIndexed { i, _ -> i + 1 < e.size && e[i + 1] > startMs && e[i] < endMs } }

    /** How long this card may be shown. A clip gets there by running slower or faster. */
    val lengths: LongRange get() = if (isClip) maxOf(BRIEF, ((endMs - startMs) / FASTEST).roundToLong())..minOf(LONG, ((endMs - startMs) / SLOWEST).roundToLong()) else BRIEF..LONG
    fun lasting(ms: Long): Scene = ms.coerceIn(lengths.first, maxOf(lengths.first, lengths.last)).let { if (isClip) copy(speed = ((endMs - startMs).toFloat() / it).coerceIn(SLOWEST, FASTEST)) else copy(startMs = 0, endMs = it) }
}

data class Film(
    val id: String = newId(),
    val scenes: List<Scene> = emptyList(),
    val mood: Mood? = null,
    val seed: Int = 1,
    val aspect: Aspect = Aspect.TALL,
    val updated: Long = System.currentTimeMillis(),
    val name: String = "",
    val musicVolume: Float = 1f,
    /** Clips are made equally loud, and the music steps back where one is heard. [Scene.volume] comes on top. */
    val balance: Boolean = true,
    /** Voice of the film as a whole: stays where it is when cards move. */
    val speech: List<Speech> = emptyList(),
    /** Captions by what they belong to: a recording (file name), or a card (id) where nobody speaks. */
    val cues: Map<String, List<Cue>> = emptyMap(),
    /** Look and place of the captions; its text is unused. null = no captions. */
    val caption: Layer? = null,
    /** Clips and photos that were chosen for this film but aren't in it, ready to be exchanged for others. */
    val spare: List<Medium> = emptyList(),
    /** Only for templates. */
    val emoji: String? = null,
    /** Who made the template, and what others may do with it, in their own words. */
    val author: String? = null, val license: String? = null,
    val fields: List<Field> = emptyList(),
    /** Shows empty cards with a placeholder instead of leaving them out. */
    val demo: Boolean = false,
    /** Over everything, texts and pictures included. */
    val look: Look = Look.NONE, val lookAmount: Float = 1f, val fx: List<Fx> = emptyList(),
    /** Runs through the whole film, like a projector. */
    val sound: Sound? = null,
) {
    /** Scenes that are actually shown; empty template cards are skipped. */
    val shown get() = scenes.filter { demo || it.kind != Kind.EMPTY }

    /** A card on the time line. Covering cards lie on top of the others. */
    class Slot(val scene: Scene, val at: Long, val over: Boolean) { val end get() = at + scene.durationMs }

    /** One picture after the other, as seen in the end. The scene is trimmed to the visible part. */
    class Shot(val scene: Scene, val at: Long) { val end get() = at + scene.durationMs }

    val slots: List<Slot> by lazy {
        val list = shown; val lastBase = list.indexOfLast { !it.over }
        var t = 0L; var covered = 0L
        list.mapIndexed { i, s ->
            // nothing left to lie on: then it is a card like any other
            if (s.over && i < lastBase) Slot(s, maxOf(t, covered), true).also { covered = it.end } else Slot(s, t, false).also { t = it.end }
        }
    }
    /** Cards that take time, without those that only cover others. */
    val base get() = slots.filter { !it.over }
    val durationMs get() = base.lastOrNull()?.end ?: 0L
    fun covers(sceneId: String) = slots.any { it.over && it.scene.id == sceneId }

    val shots: List<Shot> by lazy {
        val total = durationMs; val out = ArrayList<Shot>()
        fun Scene.piece(from: Long, len: Long): Scene = if (from == 0L && len == durationMs) this
            else if (isClip) (startMs + (from * speed).roundToLong()).let { a -> copy(startMs = a, endMs = (a + (len * speed).roundToLong()).coerceAtMost(sourceMs)) }
            else copy(startMs = 0, endMs = len)
        // pictures shorter than this would only flash
        val blink = 100L; val edges = base.map { it.end }
        val over = slots.filter { it.over && it.at < total - blink }.map { o ->
            val e = minOf(o.end, total); val near = edges.firstOrNull { it > e && it - e < blink }
            val room = !o.scene.isClip || near == null || o.scene.startMs + (near - o.at) * o.scene.speed <= o.scene.sourceMs
            Triple(o, o.at, if (near == null) e else if (room) near else near - blink)
        }.filter { it.third - it.second >= blink }
        for (b in base) {
            var t = b.at
            for ((_, from, to) in over) if (to > t && from < b.end) {
                if (from > t) out += Shot(b.scene.piece(t - b.at, from - t), t)
                t = maxOf(t, to)
            }
            if (t < b.end) out += Shot(b.scene.piece(t - b.at, b.end - t), t)
        }
        for ((o, from, to) in over) out += Shot(if (o.scene.isClip) o.scene.copy(endMs = (o.scene.startMs + ((to - from) * o.scene.speed).roundToLong()).coerceAtMost(o.scene.sourceMs)) else o.scene.copy(startMs = 0, endMs = to - from), from)
        out.sortedBy { it.at }
    }

    /** All captions in order, also while they are hidden. */
    val captions: List<Caption> by lazy {
        Captions.tidy(Captions.lines(spoken().map { it.first }, cues) + Captions.lines(slots.map { Speech(it.scene.id, 0, it.scene.durationMs, it.at) }, cues), durationMs)
    }
    fun captionAt(ms: Long): Layer? = caption?.let { c -> captions.find { ms >= it.from && ms < it.to && it.text.isNotEmpty() }?.let { c.copy(text = it.text) } }

    /** Puts [new] in the place of a caption. What a cut separated from it stays as a caption of its own. */
    private fun swap(c: Caption, new: Cue?): Film = copy(cues = cues + (c.owner to cues[c.owner].orEmpty().flatMap { q ->
        if (q.id != c.cue) listOf(q) else {
            val a = if (c.part.isEmpty()) emptyList() else q.words.take(c.part.first); val b = if (c.part.isEmpty()) emptyList() else q.words.drop(c.part.last + 1)
            listOfNotNull(if (a.isEmpty()) null else Cue(newId(), q.from, a.last().to, a), new, if (b.isEmpty()) null else Cue(newId(), b.first().from, q.to, b))
        }
    }))

    fun withoutCaption(c: Caption) = swap(c, null)

    /** Corrects a caption; words that stay keep their times. */
    fun withText(c: Caption, text: String): Film {
        val q = cues[c.owner]?.find { it.id == c.cue } ?: return this
        val a = c.from - c.shift; val b = c.to - c.shift
        val words = Captions.correct(if (c.part.isEmpty()) emptyList() else q.words.slice(c.part), text, a, b)
        return if (words.isEmpty()) withoutCaption(c) else swap(c, Cue(c.cue, a, b, words)).copy(caption = caption ?: Layer.captions())
    }

    fun withTimes(c: Caption, from: Long, to: Long) = withoutCaption(c).withCaption(c.text, from, to, c.cue)

    /** A new caption: it follows the voice that is heard there, or else the card. */
    fun withCaption(text: String, from: Long, to: Long, id: String = newId()): Film {
        val p = spoken().map { it.first }.find { from >= it.at && it.end - from >= Captions.SHORTEST }
            ?: base.find { from >= it.at && from < it.end }?.let { Speech(it.scene.id, 0, it.scene.durationMs, it.at) } ?: return this
        val shift = p.at - p.from; val a = from - shift; val b = to - shift
        val words = Captions.even(text, a, minOf(b, p.to)); if (words.isEmpty()) return this
        // it takes the place of something that wasn't understood
        val open = captions.filter { it.text.isEmpty() && (it.from + it.to) / 2 in from..to }.fold(this) { f, c -> f.withoutCaption(c) }
        return open.copy(cues = open.cues + (p.file to (open.cues[p.file].orEmpty() + Cue(id, a, b, words)).sortedBy { it.from }), caption = caption ?: Layer.captions())
    }

    /**
     * Time for a new caption, as close to this position as possible: right here (which ends the caption
     * that is shown), else after or in the middle of that one, else in the next gap.
     */
    fun roomAt(position: Long): LongRange? {
        val need = Captions.SHORTEST; val ms = position.coerceIn(0, maxOf(0, durationMs - 1500))
        val said = captions.filter { it.text.isNotEmpty() }; val now = said.find { ms >= it.from && ms < it.to }
        val end = said.find { it.from > ms }?.from ?: durationMs
        val before = said.lastOrNull { it.to <= ms }?.to ?: 0L
        val here = if (now == null) listOf(ms, maxOf(before, end - 1000)) else listOf(ms, now.to, (now.from + now.to) / 2).filter { it - now.from >= need }
        here.find { end - it >= need }?.let { return it..end }
        return said.filter { it.from > ms }.map { c -> c.to..(said.find { it.from > c.from }?.from ?: durationMs) }.find { it.last - it.first >= need }
    }

    /**
     * Untouched cards follow an arc: quiet start, build-up, peak at three quarters, soft landing. It goes in steps, so
     * that one more card doesn't change the music of all the others a little.
     */
    fun energyOf(i: Int): Float = scenes[i].energy ?: run {
        val x = if (scenes.size < 2) 0.6f else i / (scenes.size - 1f)
        (if (x < 0.75f) 0.3f + 0.6f * (x / 0.75f) else 0.9f - 0.4f * ((x - 0.75f) / 0.25f)).times(10).roundToInt() / 10f
    }
    fun joyOf(i: Int): Float = scenes[i].joy ?: 0.7f

    private fun curve(value: (Int) -> Float): Curve {
        val index = scenes.withIndex().associate { it.value.id to it.index }
        return Curve(base.map { (it.at + it.end) / 2 to value(index.getValue(it.scene.id)) })
    }
    val energyCurve get() = curve(::energyOf)
    val kicks: List<Pair<Long, Float>> by lazy { Composer.kicks(mood, durationMs, energyCurve) }
    val flashes: List<Flash> by lazy { findFlashes() }
    val joyCurve get() = curve(::joyOf)

    fun startOf(sceneId: String): Long {
        return slots.find { it.scene.id == sceneId }?.at ?: 0
    }

    /** Time since the card that is seen at a moment of the film began. */
    fun cardTime(ms: Long): Long = sceneAt(ms)?.let { ms - startOf(it.id) } ?: 0

    /** The first moment a card can be seen; its beginning may be covered. */
    fun visibleFrom(sceneId: String) = shots.find { it.scene.id == sceneId }?.at ?: startOf(sceneId)

    fun sceneAt(ms: Long): Scene? {
        val id = (shots.find { ms < it.end } ?: shots.lastOrNull())?.scene?.id
        return scenes.find { it.id == id }
    }

    /** What is heard in the end, in film time, with the card it is pinned to (null = the film's own track). Pinned voices win. */
    fun spoken(): List<Pair<Speech, String?>> {
        var all: List<Pair<Speech, String?>> = speech.map { it to null }
        for (b in base) for (n in b.scene.speechFrom(b.at)) {
            val s = b.scene
            all = all.flatMap { (q, id) -> listOfNotNull(q.part(Long.MIN_VALUE / 2, n.at)?.to(id), q.part(n.end, Long.MAX_VALUE / 2)?.to(id)) } + (n to s.id)
        }
        return all.sortedBy { it.first.at }
    }

    /**
     * Pins the part of the running voice above a card to that card. [quiet] finds a pause near a
     * position in a recording, so that words stay whole; timing doesn't change until the card moves.
     */
    fun pinSpeech(sceneId: String, quiet: (file: String, ms: Long) -> Long): Film {
        val list = base.map { it.scene }; val i = list.indexOfFirst { it.id == sceneId }
        if (i < 0) return this
        val start = startOf(sceneId); val end = start + list[i].durationMs
        val rest = mutableListOf<Speech>(); val mine = mutableListOf<Speech>()
        for (p in speech) {
            fun cut(t: Long) = if (t <= p.at || t >= p.end) t else (p.at + quiet(p.file, p.from + t - p.at) - p.from).let { if (it - p.at < 50) p.at else if (p.end - it < 50) p.end else it }
            val a = if (i == 0) Long.MIN_VALUE / 2 else cut(start); val b = if (i == list.lastIndex) Long.MAX_VALUE / 2 else cut(end)
            // a remainder that begins a moment before this card was cut there on purpose: it belongs here
            val from = if (p.at < start && start - p.at <= PAUSE_REACH && a == start.coerceAtLeast(p.at)) p.at else a
            p.part(Long.MIN_VALUE / 2, from)?.let { rest += it }; p.part(b, Long.MAX_VALUE / 2)?.let { rest += it }
            p.part(from, b)?.let { mine += it.copy(at = it.at - start) }
        }
        if (mine.isEmpty()) return this
        return copy(speech = rest.sortedBy { it.at }).update(sceneId) { it.copy(speech = mine.fold(it.speech) { l, n -> l.lay(n) }) }
    }

    /** The opposite: the card's voice becomes part of the running track at its present place. */
    fun unpinSpeech(sceneId: String): Film {
        val start = startOf(sceneId); val s = scenes.find { it.id == sceneId } ?: return this
        return copy(speech = s.speechFrom(start).fold(speech) { l, n -> l.lay(n) }).update(sceneId) { it.copy(speech = emptyList()) }
    }

    /**
     * The same film as an empty form: clips become slots that keep length, look, texts and stickers.
     * What was filmed or spoken stays out.
     */
    fun asTemplate(name: String) = copy(id = newId(), name = name, speech = emptyList(), cues = emptyMap(), spare = emptyList(), scenes = scenes.map { s ->
        // a clip that was cut into several cards is asked for only once
        fun Layer.blank() = if (shape != null && image != null) copy(image = null, slot = slot ?: id) else this
        if (s.kind == Kind.TITLE || s.kind == Kind.EMPTY) s.copy(speech = emptyList(), layers = s.layers.map { it.blank() })
        else Scene(
            s.id, Kind.EMPTY, endMs = s.durationMs, layers = s.layers.map { it.blank() }, speed = s.speed, volume = s.volume, energy = s.energy, joy = s.joy, look = s.look, lookAmount = s.lookAmount,
            hint = s.hint ?: if (s.kind == Kind.STOPMOTION) Hint.SHOOT else Hint.CLIP, fps = s.fps, over = s.over,
            ask = s.ask, slot = s.uri?.let { u -> "clip" + scenes.mapNotNull { it.uri }.distinct().indexOf(u) }, window = s.window, back = s.back, move = s.move, fx = s.fx, sound = s.sound,
        )
    })

    /**
     * Cuts a card at a place in its source and puts [between] into the gap. Voice and captions go to the
     * half in which they begin, and simply run on.
     */
    fun cutScene(id: String, cut: Long, between: List<Scene> = emptyList()): Film {
        val s = scenes.find { it.id == id } ?: return this
        val a = s.copy(endMs = cut); val (first, second) = s.speech.partition { it.at < a.durationMs }
        // what marks the beginning of a card doesn't belong in its middle
        val b = s.copy(id = newId(), startMs = cut, sound = s.sound?.takeIf { it.loop }, fx = s.fx.filter { it.kind !in listOf(Effect.FLASH, Effect.BLUR) || it.beat }, speech = second.map { it.copy(at = it.at - a.durationMs) })
        val (early, late) = cues[id].orEmpty().partition { it.from < a.durationMs }
        fun Cue.back() = Cue(this.id, from - a.durationMs, to - a.durationMs, words.map { Word(it.text, it.from - a.durationMs, it.to - a.durationMs) })
        return copy(scenes = scenes.flatMap { if (it.id == id) listOf(a.copy(speech = first)) + between + b else listOf(it) }, cues = if (late.isEmpty()) cues else cues + (id to early) + (b.id to late.map { it.back() }))
    }

    /**
     * Adds a recording to a card, or to the film at [at]. It replaces what was heard there before, no
     * matter whether that belonged to the film or to a card, so the new voice is always the one you hear.
     */
    fun record(file: String, ms: Long, at: Long, sceneId: String?): Film {
        val start = if (sceneId != null) startOf(sceneId) else at; val end = start + ms
        fun List<Speech>.free(a: Long, b: Long) = flatMap { listOfNotNull(it.part(Long.MIN_VALUE / 2, a), it.part(b, Long.MAX_VALUE / 2)) }
        val slot = base.associateBy { it.scene.id }
        val cleared = copy(speech = speech.free(start, end), scenes = scenes.map { s -> if (s.speech.isEmpty()) s else slot[s.id]?.let { b -> s.copy(speech = s.speechFrom(b.at).free(start, end).map { it.copy(at = it.at - b.at) }) } ?: s })
        return if (sceneId != null) cleared.update(sceneId) { it.copy(speech = listOf(Speech(file, 0, ms, 0))) }
        else cleared.copy(speech = (cleared.speech + Speech(file, 0, ms, start)).sortedBy { it.at })
    }

    fun updateLayer(sceneId: String, l: Layer) = update(sceneId) { s -> s.copy(layers = s.layers.map { if (it.id == l.id) l else it }) }

    fun update(sceneId: String, f: (Scene) -> Scene) = copy(scenes = scenes.map { if (it.id == sceneId) f(it) else it })

    /**
     * Lets every cut fall on a beat of the chosen music. Works on running totals, so rounding
     * doesn't add up. Clips can't get longer than their source, so those are cut one beat shorter.
     * Photos nobody has set a time for change in 1, 2, 4 or 8 beats, the faster the more energy the music has.
     */
    fun snappedToBeat(): Film {
        val beat = Composer.beatMs(mood ?: return this)
        var beats = 0L
        return copy(scenes = scenes.mapIndexed { i, s ->
            if (s.kind == Kind.EMPTY || covers(s.id)) return@mapIndexed s
            val from = (beats * beat).roundToLong()
            // also those that were only rounded before
            val free = s.kind == Kind.PHOTO && (s.durationMs == PHOTO_MS || abs(s.durationMs - (PHOTO_MS / beat).roundToLong() * beat) <= 1)
            var n = if (free) (6000 * 2.0.pow(-2.7 * energyOf(i))).let { want -> listOf(1L, 2L, 4L, 8L).minBy { abs(ln(it * beat / want)) } } else (s.durationMs / beat).roundToLong().coerceAtLeast(1)
            fun len(k: Long) = ((beats + k) * beat).roundToLong() - from
            if (s.isClip) while (n > 1 && len(n) * s.speed > s.sourceMs) n--
            val len = len(n)
            beats += n
            if (!s.isClip) s.copy(startMs = 0, endMs = len)
            else {
                val used = (len * s.speed).roundToLong()
                val start = s.startMs.coerceAtMost((s.sourceMs - used).coerceAtLeast(0))
                s.copy(startMs = start, endMs = (start + used).coerceAtMost(s.sourceMs))
            }
        })
    }
}
