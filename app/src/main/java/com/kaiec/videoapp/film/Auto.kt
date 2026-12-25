package com.kaiec.videoapp.film

import com.kaiec.videoapp.music.Composer
import com.kaiec.videoapp.music.Mood
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.random.Random

/** A clip or photo and what was found in it. [taken] = when, [ratio] = width by height, [sound] = levels as in [Balance]. */
class Seen(val medium: Medium, val taken: Long?, val ratio: Float, val glances: List<Glance>, val sound: ByteArray = ByteArray(0))

/**
 * Makes a short film out of many clips and photos: leaves out what is blurred, dark, shaky or there twice, spreads
 * the rest over the whole time, finds the best part of each clip and cuts to the beat. It can tell what looks good, not what matters,
 * therefore the user can demand or refuse everything ([Mark]).
 */
object Auto {
    enum class Mark { IN, OUT }

    /** A stretch of a clip that could become a card, or a photo. */
    private class Piece(val of: Seen, val nr: Int, val from: Long, val to: Long, val place: Float, val score: Float, val look: Glance?) { val photo get() = of.medium.ms == 0L }

    private const val STEP = Balance.STEP
    /** A clip of this length may give a second card. */
    private const val STRETCH = 7000L
    private const val MOST_CARDS = 6

    /** How good a clip is at every step, and how much is lost by cutting there. */
    private class Course(s: Seen) {
        val n = (s.medium.ms / STEP).toInt().coerceAtLeast(1)
        private val sum = FloatArray(n + 1); private val heard = FloatArray(n + 1); private val loud: FloatArray
        init {
            val g = s.glances; val ms = s.medium.ms
            loud = FloatArray(n) { val v = s.sound.getOrElse(it) { -127 }.toFloat(); ((v + 45) / 15).coerceIn(0f, 1f) }
            var k = 0
            for (i in 0 until n) {
                val t = i * STEP.toLong(); while (k + 1 < g.size && g[k + 1].ms <= t) k++
                val a = g.getOrNull(k); val b = g.getOrNull(k + 1)
                val q = if (a == null) 0.5f else if (b == null || t <= a.ms) a.quality else a.quality + (b.quality - a.quality) * (t - a.ms) / (b.ms - a.ms)
                // the hand on the button
                val edge = if (ms > 3000 && (t < 400 || t > ms - 700)) 0.5f else 1f
                sum[i + 1] = sum[i] + q * edge; heard[i + 1] = heard[i] + loud[i]
            }
        }
        fun score(a: Int, len: Int): Float {
            val b = minOf(n, a + len); if (b <= a) return 0f
            // cuts belong into pauses
            val cut = loud[a] + loud[b - 1]
            return (sum[b] - sum[a]) / (b - a) + 0.15f * (heard[b] - heard[a]) / (b - a) - 0.08f * cut
        }
        fun best(from: Int, to: Int, len: Int): Pair<Int, Float> = (from..maxOf(from, to - len)).map { it to score(it, len) }.maxBy { it.second }
    }

    /** Photos and clips in the order in which they were taken. Those of which that isn't known stay with the one chosen before them. */
    fun ordered(seen: List<Seen>): List<Seen> { var last = Long.MIN_VALUE; return seen.map { s -> last = s.taken ?: last; s to last }.sortedBy { it.second }.map { it.first } }

    /** Of several photos of the same thing only the best counts. */
    private fun twins(all: List<Seen>, marks: Map<String, Mark>): Set<String> {
        val out = HashSet<String>(); var group = ArrayList<Seen>()
        fun close() {
            if (group.size > 1) { val best = group.maxBy { (if (marks[it.medium.uri] == Mark.IN) 10f else 0f) + it.glances[0].quality }; for (s in group) if (s !== best && marks[s.medium.uri] != Mark.IN) out += s.medium.uri }
            group = ArrayList()
        }
        for (s in all) {
            if (s.medium.ms > 0 || s.glances.isEmpty()) continue
            val last = group.lastOrNull()
            if (last != null && (last.glances[0].differs(s.glances[0]) > Glance.SAME || abs((s.taken ?: 0) - (last.taken ?: 0)) > 120_000)) close()
            group += s
        }
        close(); return out
    }

    fun ratio(seen: List<Seen>): Aspect { val tall = seen.count { it.ratio < 0.9f }; val wide = seen.count { it.ratio > 1.1f }; return if (wide > tall) Aspect.WIDE else Aspect.TALL }

    /** [seed] leads to another choice among what is about equally good. What is in [kept] stays if possible, so that one mark doesn't change everything. */
    fun film(given: List<Seen>, marks: Map<String, Mark>, lengthMs: Long, mood: Mood?, seed: Int, id: String = newId(), kept: Set<String> = emptySet(), aspect: Aspect = ratio(given)): Film {
        val all = ordered(given.distinctBy { it.medium.uri }); val spare = twins(all, marks); val rnd = Random(seed)
        val use = all.filter { marks[it.medium.uri] != Mark.OUT && it.medium.uri !in spare }
        val courses = use.filter { it.medium.ms > 0 }.associateWith { Course(it) }
        val pieces = use.flatMapIndexed { i, s ->
            val ms = s.medium.ms; val n = if (ms == 0L) 1 else (ms / STRETCH).toInt().coerceIn(1, MOST_CARDS)
            List(n) { k ->
                val from = ms * k / n; val to = ms * (k + 1) / n
                val q = courses[s]?.best((from / STEP).toInt(), (to / STEP).toInt(), 30)
                val look = if (q == null) s.glances.firstOrNull() else s.glances.minByOrNull { abs(it.ms - q.first * STEP - 1500) }
                Piece(s, k, from, to, (i + (k + 0.5f) / n) / use.size, (q?.second ?: (0.05f + 0.95f * (look?.quality ?: 0.5f))) * if (ms in 1 until 1000) 0.4f else 1f, look)
            }
        }
        val beat = mood?.let { Composer.beatMs(it) } ?: 500.0; val bar = mood?.song?.meter ?: 4
        val total = ((lengthMs / beat / bar).roundToInt() * bar).coerceAtLeast(bar)
        val chosen = choose(pieces, marks, lengthMs, rnd, seed, kept).sortedBy { it.place }
        if (chosen.isEmpty()) return Film(id, mood = mood, aspect = aspect, spare = all.map { it.medium })

        /** Clips may grow into stretches that aren't used. */
        fun room(p: Piece): Pair<Long, Long> { val same = chosen.filter { it.of === p.of }; return (same.filter { it.nr < p.nr }.maxOfOrNull { it.to } ?: 0L) to (same.filter { it.nr > p.nr }.minOfOrNull { it.from } ?: p.of.medium.ms) }
        val rooms = chosen.map(::room)
        val most = chosen.mapIndexed { i, p -> if (p.photo) (6000 / beat).toInt() else maxOf(1, ((rooms[i].second - rooms[i].first) / beat).toInt().coerceAtMost((12_000 / beat).toInt())) }
        val least = chosen.mapIndexed { i, p -> kotlin.math.ceil((if (p.photo) 700 else 1200) / beat).toInt().coerceIn(1, most[i]) }
        val frame = Film(scenes = chosen.map { Scene(kind = Kind.TITLE) })
        // quick where the music is strong; clips need longer than photos
        val want = chosen.mapIndexed { i, p -> 6000 * 2.0.pow(-2.2 * frame.energyOf(i)) * (if (p.photo) 1.0 else 1.6) * (if (i == chosen.lastIndex) 1.5 else 1.0) / beat }
        val len = lengths(want, least, most, total)

        var beats = 0L; var photos = seed
        val scenes = chosen.mapIndexed { i, p ->
            val from = (beats * beat).roundToLong(); beats += len[i]; val ms = (beats * beat).roundToLong() - from; val m = p.of.medium
            if (p.photo) Scene(id = "$id-$i", kind = Kind.PHOTO, uri = m.uri, endMs = ms, move = if (photos++ % 2 == 0) Move.IN else Move.OUT)
            else {
                val (a, b) = rooms[i]; val steps = kotlin.math.ceil(ms / STEP.toDouble()).toInt()
                val start = (courses.getValue(p.of).best(kotlin.math.ceil(a / STEP.toDouble()).toInt().coerceAtMost(courses.getValue(p.of).n - 1), (b / STEP).toInt(), steps).first * STEP.toLong()).coerceIn(0, maxOf(0, m.ms - ms))
                Scene(id = "$id-$i", kind = Kind.VIDEO, uri = m.uri, sourceMs = m.ms, startMs = start, endMs = minOf(m.ms, start + ms))
            }
        }
        val used = scenes.map { it.uri }.toSet()
        // the best ones first, as they are offered in this order
        return Film(id, scenes, mood, aspect = aspect, spare = all.filter { it.medium.uri !in used }.sortedByDescending { s -> s.glances.maxOfOrNull { it.quality } ?: 0f }.map { it.medium })
    }

    /** One after the other: good, unlike the ones already chosen, and from a time of which there is nothing yet. */
    private fun choose(pieces: List<Piece>, marks: Map<String, Mark>, lengthMs: Long, rnd: Random, seed: Int, kept: Set<String>): List<Piece> {
        fun typical(p: Piece) = if (p.photo) 2000L else minOf(3300L, p.of.medium.ms)
        val luck = pieces.associateWith { if (seed == 0) 0f else rnd.nextFloat() * 0.3f }
        val out = pieces.filter { marks[it.of.medium.uri] == Mark.IN }.groupBy { it.of }.map { (_, l) -> l.maxBy { it.score } }.toMutableList()
        val left = (pieces - out.toSet()).toMutableList(); var ms = out.sumOf(::typical)
        val count = pieces.size.coerceAtLeast(1); val aim = (lengthMs / (pieces.sumOf(::typical) / count).coerceAtLeast(500)).coerceAtLeast(1)
        while (left.isNotEmpty() && (ms < lengthMs || out.isEmpty())) {
            val p = left.maxBy { p ->
                val near = out.minOfOrNull { abs(it.place - p.place) } ?: 1f
                val alike = if (p.look == null) 0f else out.maxOfOrNull { o -> o.look?.let { (1 - it.differs(p.look) / Glance.SAME).coerceAtLeast(0f) } ?: 0f } ?: 0f
                p.score + luck.getValue(p) + 0.35f * minOf(1f, near * aim) - 0.4f * alike - 0.3f * out.count { it.of === p.of } + if (p.of.medium.uri in kept && out.none { it.of === p.of }) 1f else 0f
            }
            left -= p
            // better a shorter film than one with pictures nobody wants to see
            if (p.score < 0.12f && out.isNotEmpty()) continue
            out += p; ms += typical(p)
        }
        return out
    }

    /** Whole beats, preferably 1, 2, 4 or 8, that add up to [total] if there is enough. */
    private fun lengths(want: List<Double>, least: List<Int>, most: List<Int>, total: Int): IntArray {
        val k = total / want.sum()
        val out = IntArray(want.size) { i -> listOf(1, 2, 4, 8).minBy { abs(kotlin.math.ln(it / (want[i] * k))) }.coerceIn(least[i], most[i]) }
        while (true) {
            val rest = total - out.sum(); if (rest == 0) return out
            val step = if (abs(rest) >= 2) 2 else 1
            fun fits(i: Int, by: Int) = out[i] + by in least[i]..most[i]
            val by = (if (rest > 0) listOf(step, 1) else listOf(-step, -1)).firstOrNull { b -> out.indices.any { fits(it, b) } } ?: return out
            val i = out.indices.filter { fits(it, by) }.let { l -> if (by > 0) l.minBy { out[it] / want[it] } else l.maxBy { out[it] / want[it] } }
            out[i] += by
        }
    }
}
