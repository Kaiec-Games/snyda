package com.kaiec.videoapp.music

import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.tanh
import kotlin.random.Random

/** A style of our own, or a carol with a fixed tune ([song]). */
enum class Mood(val bpm: Double, internal val song: Song? = null) {
    LOFI(78.0), SUMMER(116.0), WIDE(84.0), PIXEL(132.0),
    CAMPFIRE(96.0), CAFE(124.0), DREAM(66.0), CLUB(126.0), FUNK(106.0), TRAP(140.0), HERO(100.0),
    O_DU_FROEHLICHE(100.0, Song.O_DU_FROEHLICHE), SILENT_NIGHT(92.0, Song.SILENT_NIGHT), LEISE_RIESELT(104.0, Song.LEISE_RIESELT), O_TANNENBAUM(92.0, Song.O_TANNENBAUM),
    IHR_KINDERLEIN(84.0, Song.IHR_KINDERLEIN), JOY_TO_THE_WORLD(96.0, Song.JOY_TO_THE_WORLD), JINGLE_BELLS(104.0, Song.JINGLE_BELLS), MERRY_CHRISTMAS(132.0, Song.MERRY_CHRISTMAS),
}

/** Who plays the tune. */
internal enum class Lead { OWN, PLUCK, PIANO, KEYS, MARIMBA, VIBES, GLOCK, BELL, FLUTE, BRASS, STRINGS, ORGAN, ACID }

/** Smooth line through (milliseconds, 0..1) points; holds the first and last value outside. */
class Curve(private val points: List<Pair<Long, Float>>) {
    fun at(ms: Double): Double {
        if (points.isEmpty()) return 0.6
        val j = points.indexOfFirst { it.first > ms }
        if (j == 0) return points[0].second.toDouble()
        if (j < 0) return points.last().second.toDouble()
        val (t0, a) = points[j - 1]; val (t1, b) = points[j]
        val x = (ms - t0) / (t1 - t0)
        return a + (b - a) * (x * x * (3 - 2 * x))
    }

    override fun toString() = points.joinToString("_") { "${it.first}:${(it.second * 100).roundToInt()}" }

    companion object { fun flat(v: Float) = Curve(listOf(0L to v)) }
}

/**
 * Writes a piece of music for an exact film length. Everything is computed from our own patterns
 * and the synthesizer in Synth.kt: no recordings, no sample packs. The same input always gives the
 * same piece; a new seed gives a new variation. Carols are played by Carols.kt instead.
 *
 * Two curves shape it over time:
 *  - energy decides who plays: solo voice -> chords -> bass and light percussion -> drums -> everything.
 *    It is read for every single note, so layers enter where the curve rises, not at the next section.
 *  - joy decides the harmony, bar by bar: minor (dramatic), dorian (in between), major (happy).
 *
 * Patterns use a tiny notation: one character per sixteenth, 'x' = hit,
 * 'o' = soft hit, '-' = rest. Chords are scale degrees.
 */
object Composer {
    fun beatMs(m: Mood): Double = 60_000 / m.bpm

    private class Mode(val scale: IntArray, val penta: IntArray, val progressions: List<List<Int>>)

    private val minor = Mode(intArrayOf(0, 2, 3, 5, 7, 8, 10), intArrayOf(0, 3, 5, 7, 10), listOf(listOf(0, 5, 2, 6), listOf(0, 3, 5, 6), listOf(0, 6, 5, 6)))
    private val dorian = Mode(intArrayOf(0, 2, 3, 5, 7, 9, 10), intArrayOf(0, 3, 5, 7, 10), listOf(listOf(0, 3, 2, 6), listOf(0, 3, 0, 6), listOf(0, 2, 3, 6)))
    private val major = Mode(intArrayOf(0, 2, 4, 5, 7, 9, 11), intArrayOf(0, 2, 4, 7, 9), listOf(listOf(0, 4, 5, 3), listOf(0, 5, 3, 4), listOf(0, 3, 1, 4)))

    private fun mode(joy: Double) = if (joy < 0.36) minor else if (joy < 0.6) dorian else major

    /** Moves chord tones into one octave window so changes are smooth (simple voice leading). */
    internal fun voiced(ch: List<Int>, low: Int) = ch.map { var n = it; while (n < low) n += 12; while (n >= low + 12) n -= 12; n }.sorted()

    /** Every new variation hands the tune to the next one of these. */
    private fun leads(m: Mood) = when (m) {
        Mood.LOFI -> listOf(Lead.OWN, Lead.VIBES, Lead.FLUTE)
        Mood.SUMMER -> listOf(Lead.OWN, Lead.MARIMBA, Lead.BRASS)
        Mood.WIDE -> listOf(Lead.OWN, Lead.STRINGS, Lead.FLUTE)
        Mood.PIXEL -> listOf(Lead.OWN, Lead.BELL, Lead.ORGAN)
        Mood.CAMPFIRE -> listOf(Lead.GLOCK, Lead.FLUTE, Lead.PLUCK)
        Mood.CAFE -> listOf(Lead.FLUTE, Lead.VIBES, Lead.PIANO)
        Mood.DREAM -> listOf(Lead.BELL, Lead.PIANO, Lead.FLUTE)
        Mood.CLUB -> listOf(Lead.PLUCK, Lead.ACID, Lead.BELL)
        Mood.FUNK -> listOf(Lead.BRASS, Lead.ORGAN, Lead.KEYS)
        Mood.TRAP -> listOf(Lead.BELL, Lead.FLUTE, Lead.PIANO)
        Mood.HERO -> listOf(Lead.BRASS, Lead.STRINGS, Lead.PIANO)
        else -> error("$m has a tune of its own")
    }

    /** The big drum: where it falls in a bar, and the energy from which on it plays. Also moves the effects. */
    private class Drum(val pattern: String, val from: Double, val to: Double = 9.0)
    private fun drums(m: Mood, bar: Int, lift: Boolean): List<Drum> = when (m) {
        Mood.LOFI -> listOf(Drum(if (bar % 2 == 0) "x------o--x-----" else "x------x--o-----", 0.55))
        Mood.SUMMER, Mood.CLUB -> listOf(Drum("x---x---x---x---", 0.52))
        Mood.WIDE -> listOf(Drum("x---------o-x---", 0.55, 0.78), Drum(if (lift) "x---x-x-x-x-xxxx" else "x-----x-x---x-oo", 0.78))
        Mood.PIXEL -> listOf(Drum("x-----x-x-------", 0.55))
        Mood.CAMPFIRE -> listOf(Drum("x-------x-----o-", 0.52))
        Mood.CAFE -> listOf(Drum("x-----oxx-----ox", 0.55))
        Mood.DREAM -> emptyList()
        Mood.FUNK -> listOf(Drum(if (bar % 2 == 0) "x--x------x-----" else "x--x---o--x---o-", 0.5))
        Mood.TRAP -> listOf(Drum(if (bar % 2 == 0) "x-----x---------" else "x--x------x-----", 0.5))
        Mood.HERO -> listOf(Drum("x-------x---o-o-", 0.5, 0.75), Drum(if (lift) "x-x-x-x-xxxxxxxx" else "x--x--x-x--x--xx", 0.75))
        else -> emptyList()
    }

    private fun swing(m: Mood) = when (m) { Mood.LOFI -> 0.3; Mood.FUNK -> 0.14; else -> 0.0 }
    internal fun edge(e: Double, x: Double) = ((e - x + 0.06) / 0.12).coerceIn(0.0, 1.0)
    internal fun beats(m: Mood, seconds: Double) = max(1, (seconds * m.bpm / 60).roundToInt())

    /**
     * When the big drum is heard in a piece, in milliseconds, with its strength 0..1. Where it is silent the
     * first and third beat take its place, softly. Costs nothing, so effects can follow the music.
     */
    fun kicks(mood: Mood?, durationMs: Long, energy: Curve): List<Pair<Long, Float>> {
        mood?.song?.let { return Carols.kicks(it, beats(mood, durationMs / 1000.0), durationMs, energy) }
        val seconds = durationMs / 1000.0; val out = ArrayList<Pair<Long, Float>>()
        val beats = if (mood == null) ceil(seconds * 2).toInt() else beats(mood, seconds)
        val step = (if (mood == null) 0.5 else seconds / beats) / 4
        for (bar in 0 until ceil(beats / 4.0).toInt()) {
            val mid = (bar + 0.5) * step * 16000; val end = bar * 4 + 4 >= beats
            val lift = !end && energy.at(mid + step * 16000) - energy.at(mid) > 0.12
            val hits = java.util.TreeMap<Int, Double>()
            if (mood == null) for (s in 0 until 16 step 4) hits[s] = 0.7
            else {
                if (!end) for (d in drums(mood, bar, lift)) d.pattern.forEachIndexed { s, c -> if (c != '-') {
                    val e = energy.at((bar * 16 + s) * step * 1000); val g = edge(e, d.from) * (1 - edge(e, d.to)) * (if (c == 'x') 1.0 else 0.5)
                    if (g > 0.02) hits[s] = max(hits[s] ?: 0.0, g)
                } }
                if (hits.isEmpty()) { hits[0] = 0.4; hits[8] = 0.3 }
            }
            for ((s, g) in hits) { val t = ((bar * 16 + s + (if (s % 2 == 1 && mood != null) swing(mood) else 0.0)) * step * 1000).toLong(); if (t < durationMs) out += t to g.toFloat() }
        }
        return out
    }

    /** The whole piece in memory; fine for short ones. */
    fun render(mood: Mood, durationMs: Long, seed: Int = 1, energy: Curve = Curve.flat(0.75f), joy: Curve = Curve.flat(0.7f)): Bus {
        val out = Bus((durationMs / 1000.0 * RATE).toInt()); var p = 0
        val master = Master(mood, out.size)
        play(mood, durationMs, seed, energy, joy) { l, r, n -> master.hear(l, r, n); l.copyInto(out.l, p, 0, n); r.copyInto(out.r, p, 0, n); p += n }
        master.finish(out.l, out.r, out.size)
        return out
    }

    /** The same into a file, however long: only a few bars are in memory at a time. [go] is asked before each of them and throws to stop. */
    fun render(file: File, mood: Mood, durationMs: Long, seed: Int, energy: Curve, joy: Curve, go: () -> Unit = {}) {
        val size = (durationMs / 1000.0 * RATE).toInt(); val master = Master(mood, size)
        val raw = File(file.path + ".raw"); val blocks = ArrayList<Int>(); file.parentFile?.mkdirs()
        try {
            raw.outputStream().use { o ->
                play(mood, durationMs, seed, energy, joy) { l, r, n ->
                    go(); master.hear(l, r, n)
                    val b = ByteBuffer.allocate(n * 8); b.asFloatBuffer().put(l, 0, n).put(r, 0, n); blocks += n; o.write(b.array())
                }
            }
            DataInputStream(raw.inputStream()).use { d -> WavWriter(file, size).use { w ->
                for (n in blocks) {
                    go(); val l = FloatArray(n); val r = FloatArray(n)
                    ByteBuffer.wrap(ByteArray(n * 8).also(d::readFully)).asFloatBuffer().get(l).get(r)
                    master.finish(l, r, n); w.write(l, r, n)
                }
            } }
        } finally { raw.delete() }
    }

    /** Glue: soft clip, normalise to a common peak, fade the very end. The peak is known only after the last block. */
    private class Master(mood: Mood, val size: Int) {
        private val drive = if (mood == Mood.WIDE || mood == Mood.DREAM || mood.song != null) 1.0 else 1.25
        private val fade = (minOf(1.2, size / RATE.toDouble() / 4) * RATE).toInt().coerceAtLeast(1)
        private var peak = 1e-6; private var done = 0
        fun hear(l: FloatArray, r: FloatArray, n: Int) = repeat(n) { i ->
            l[i] = tanh(l[i] * drive).toFloat(); r[i] = tanh(r[i] * drive).toFloat()
            peak = max(peak, max(abs(l[i]), abs(r[i])).toDouble())
        }
        fun finish(l: FloatArray, r: FloatArray, n: Int) {
            val g = 0.84 / peak
            for (i in 0 until n) { val f = (g * minOf(1.0, (size - done - i).toDouble() / fade)).toFloat(); l[i] *= f; r[i] *= f }
            done += n
        }
    }

    /** Plays the piece bar by bar and hands over finished sound, before mastering. */
    private fun play(mood: Mood, durationMs: Long, seed: Int, energy: Curve, joy: Curve, sink: (FloatArray, FloatArray, Int) -> Unit) {
        mood.song?.let { return Carols.play(it, beats(mood, durationMs / 1000.0), durationMs, seed, energy, joy, sink) }
        val rnd = Random(seed * 7919 + mood.ordinal)
        val seconds = durationMs / 1000.0
        val beats = beats(mood, seconds)
        val beat = seconds / beats          // nudged so the last beat ends exactly with the film
        val step = beat / 4
        val bars = ceil(beats / 4.0).toInt()
        val size = (seconds * RATE).toInt()
        val kit = Kit(seed)
        // no sound begins before its bar or rings longer than the window
        val hall = when (mood) { Mood.WIDE, Mood.DREAM -> 0.9f; Mood.HERO -> 0.65f; Mood.PIXEL, Mood.FUNK -> 0.2f; Mood.CLUB, Mood.CAMPFIRE -> 0.32f; else -> 0.45f }
        val mix = Mixer(size, beat * 4 * 2.4 + 3, beat, if (mood in listOf(Mood.WIDE, Mood.DREAM, Mood.HERO)) 0.9 else 0.8, hall, if (mood == Mood.LOFI) Vinyl(seed) else null, energy)
        val dry = mix.dry; val wet = mix.wet; val echo = mix.echo; val duck = mix.duck; val kicks = mix.kicks
        val key = 48 + listOf(0, 2, 3, 5, 7, 9)[rnd.nextInt(6)] - (if (mood == Mood.WIDE || mood == Mood.HERO) 5 else 0)
        val variant = rnd.nextInt(3)
        val swing = swing(mood)
        val lead = leads(mood).let { it[Math.floorMod(seed - 1, it.size)] }

        fun at(bar: Int, s: Int): Int = ((bar * 16 + s + (if (s % 2 == 1) swing else 0.0)) * step * RATE).toInt()
        fun human() = if (mood == Mood.PIXEL) 0 else rnd.nextInt(0, RATE / 180)
        fun energyAt(sample: Int) = energy.at(sample * 1000.0 / RATE)
        /** Gain of a layer that joins at energy [from] (and optionally leaves again above [to]). */
        fun layer(sample: Int, from: Double, to: Double = 9.0): Double {
            val e = energyAt(sample)
            return edge(e, from) * (1 - edge(e, to))
        }
        fun pat(bar: Int, p: String, from: Double, to: Double = 9.0, hit: (Int, Double) -> Unit) =
            p.forEachIndexed { s, c -> if (c != '-') { val t = at(bar, s); val g = layer(t, from, to); if (g > 0.02) hit(t, g * if (c == 'x') 1.0 else 0.5) } }

        // --- melody: motif A A A B over four bars, chord tones on strong beats
        val rhythms = when (mood) {
            Mood.LOFI -> listOf("--x--x----x-----", "x-----x--x------")
            Mood.SUMMER -> listOf("x--x--x---x-x---", "x--x--x-x---x---")
            Mood.WIDE -> listOf("x-------x---x---", "x-----x-x-------")
            Mood.PIXEL -> listOf("x-x-x--x--x-x---", "x--x--x-x-x-x-x-")
            Mood.CAMPFIRE -> listOf("x---x-x---x-x---", "x-x-x---x---x-x-")
            Mood.CAFE -> listOf("x--x--x---x--x--", "--x--x--x--x----")
            Mood.DREAM -> listOf("x-------x-------", "x-----x-----x---")
            Mood.CLUB -> listOf("x--x--x--x--x-x-", "--x--x--x-x--x--")
            Mood.FUNK -> listOf("x--x-x----x--x--", "--x-x--x--x-x---")
            Mood.TRAP -> listOf("x--x--x---x---x-", "x-----x-x--x----")
            Mood.HERO -> listOf("x-----x-x-------", "x---x---x--x--x-")
            else -> error("$mood")
        }
        val rA = rhythms[rnd.nextInt(2)]; val rB = rhythms.first { it != rA }
        val calm = listOf("x-----x-----x---", "x-------x-x-----")[rnd.nextInt(2)]
        val walk = IntArray(16) { listOf(-1, 1, 1, -1, 2, -2, 0)[rnd.nextInt(7)] }
        val start = rnd.nextInt(2, 5)

        for (bar in 0 until bars) {
            val end = bar == bars - 1
            val mid = (bar + 0.5) * beat * 4000
            val e = energy.at(mid)
            val next = energy.at(mid + beat * 4000)
            val m = mode(joy.at(mid))
            fun degree(d: Int) = key + 12 * Math.floorDiv(d, 7) + m.scale[Math.floorMod(d, 7)]
            val root = if (end) 0 else m.progressions[variant][bar % 4]
            fun chord(notes: Int) = List(notes) { degree(root + it * 2) }
            val barLen = beat * 4
            val bassNote = degree(root).let { if (it - 12 > 43) it - 24 else it - 12 }
            val t0 = at(bar, 0)
            val lift = !end && next - e > 0.12   // something bigger is coming: fill and riser
            val bright = 0.7 + 0.6 * joy.at(mid)

            fun drum(hit: (Int, Double) -> Unit) { for (d in drums(mood, bar, lift)) pat(bar, d.pattern, d.from, d.to, hit) }

            fun sing(t: Int, n: Int, len: Double) = sing(kit, echo, lead, t, n, len, beat, energyAt(t))

            fun melody(play: (at: Int, note: Int, len: Double, busy: Boolean) -> Unit) {
                if (end) return
                val busy = e > 0.38
                val rhythm = if (!busy) calm else if (bar % 4 == 3) rB else rA
                val tones = chord(3).map { Math.floorMod(it, 12) }
                var pos = start; var k = if (bar % 4 == 3) 5 else 0
                val steps = rhythm.indices.filter { rhythm[it] == 'x' }
                steps.forEachIndexed { n, s ->
                    pos = (pos + walk[k++ % 16]).coerceIn(0, 8)
                    var note = key + 12 * (pos / 5) + m.penta[pos % 5]
                    if (s % 8 == 0) note = (0..4).flatMap { listOf(note + it, note - it) }.first { Math.floorMod(it, 12) in tones }
                    val t = at(bar, s) + human(); val len = ((steps.getOrElse(n + 1) { 16 }) - s) * step
                    // a solo voice at the beginning sings an octave lower
                    if (lead != Lead.OWN) sing(t, note + (if (busy) 24 else 12), len) else play(t, note + 24, len, busy)
                }
            }

            when (mood) {
                Mood.LOFI -> {
                    val c = voiced(chord(5).drop(1), 55)
                    fun comp(s: Int, len: Double, g: Double) { val t = at(bar, s); val v = g * layer(t, 0.22); if (v > 0.02) c.forEachIndexed { i, n -> kit.keys(wet, t + human() + i * 260, n, len, 0.085 * v, (i - 1.5) * 0.18) } }
                    if (end) { c.forEachIndexed { i, n -> kit.keys(wet, t0 + i * 900, n, barLen, 0.08) }; kit.bass(dry, t0, bassNote, barLen * 0.8, 0.2 * layer(t0, 0.4), 260.0) }
                    else {
                        comp(0, beat * 1.4, 1.0); comp(if (bar % 2 == 0) 7 else 10, beat * 1.1, 0.7)
                        pat(bar, "x------x--x-----", 0.42) { t, v -> kit.bass(dry, t, bassNote + (if (t > at(bar, 9)) 7 else 0), beat * 0.9, 0.2 * v, 260.0) }
                        pat(bar, "--x---x---x---x-", 0.42, 0.62) { t, v -> kit.hat(dry, t + human(), 0.05 * v) }
                        drum { t, v -> kit.kick(dry, t, 0.55 * v, true) }
                        pat(bar, if (lift) "----x-------x-oo" else "----x-------x---", 0.6) { t, v -> kit.snare(wet, t + RATE / 90, 0.3 * v, true) }
                        pat(bar, "x-o-x-oox-o-x-o-", 0.62) { t, v -> kit.hat(dry, t + human(), 0.055 * v) }
                        if (e > 0.78) for (n in c) kit.pad(wet, t0, n + 12, barLen, 0.018 * layer(t0, 0.8), 1500 * bright)
                    }
                    melody { t, n, len, busy ->
                        if (busy) kit.pluck(echo, t, n, len, 0.15, 0.25, 0.8) else kit.piano(echo, t, n - 12, len * 1.2, 0.17)
                        if (energyAt(t) > 0.82) kit.keys(echo, t, n, len * 0.7, 0.05, -0.3)
                    }
                }
                Mood.SUMMER -> {
                    val c = voiced(chord(3), 57)
                    val padGain = 0.045 * layer(at(bar, 8), 0.22)
                    if (padGain > 0.002) for (n in c) kit.pad(duck, t0, n, barLen, padGain, (700 + 1700 * e) * bright)
                    if (end) { c.forEach { kit.pluck(echo, t0, it + 12, barLen, 0.16) }; kit.bass(dry, t0, bassNote, beat * 2, 0.27 * layer(t0, 0.5)); kit.kick(dry, t0, 0.7 * layer(t0, 0.5)) }
                    else {
                        pat(bar, "--x--x----x--x--", 0.35) { t, v -> c.forEachIndexed { i, n -> kit.pluck(wet, t, n + 12, step * 1.6, 0.11 * v, (i - 1) * 0.35) } }
                        pat(bar, "x-------x-------", 0.4, 0.55) { t, v -> kit.bass(duck, t, bassNote, beat * 1.6, 0.2 * v, 300.0) }
                        drum { t, v -> kit.kick(dry, t, 0.72 * v); kicks += t to v }
                        pat(bar, "--x---x---x---x-", 0.48) { t, v -> kit.hat(dry, t, 0.08 * v, open = e > 0.65) }
                        pat(bar, "x--x--x---x-x---", 0.55) { t, v -> kit.bass(duck, t, bassNote, step * 1.8, 0.27 * v, 600 * bright) }
                        pat(bar, if (lift) "----x---x-x-xxxx" else "----x-------x---", 0.65) { t, v -> kit.clap(wet, t, 0.3 * v) }
                        pat(bar, "o-ooo-ooo-ooo-oo", 0.75) { t, v -> kit.hat(dry, t, 0.06 * v, pan = -0.2) }
                    }
                    melody { t, n, len, busy ->
                        if (busy) kit.pluck(echo, t, n, len, 0.2, 0.1, 0.35) else kit.keys(echo, t, n - 12, len, 0.15)
                        if (energyAt(t) > 0.82) kit.keys(echo, t, n + 12, len * 0.6, 0.05, -0.3)
                    }
                }
                Mood.WIDE -> {
                    val c = voiced(chord(3), 52)
                    val g = layer(at(bar, 8), 0.2) * (0.5 + 0.7 * e)
                    if (g > 0.02) { for (n in c) kit.pad(wet, t0, n, barLen, 0.05 * g, (500 + 1500 * e) * bright); kit.pad(wet, t0, bassNote, barLen, 0.08 * g, 420.0) }
                    if (end) { (c + (c[0] + 12)).forEach { kit.piano(wet, t0, it + 12, barLen, 0.13) }; kit.tom(wet, t0, 0.5 * layer(t0, 0.5)) }
                    else {
                        val arp = listOf(c[0], c[1], c[2], c[0] + 12, c[2], c[1], c[2], c[0] + 12)
                        arp.forEachIndexed { i, n -> val t = at(bar, i * 2); val v = layer(t, 0.4); if (v > 0.02) kit.piano(echo, t + human(), n + 12, step * 3, (if (i % 4 == 0) 0.12 else 0.08) * v, if (i % 2 == 0) -0.3 else 0.3) }
                        drum { t, v -> kit.tom(wet, t, (if (energyAt(t) < 0.78) 0.42 else 0.5) * v) }
                        pat(bar, "x-x-x-x-x-x-x-x-", 0.68) { t, v -> kit.bass(duck, t, bassNote + 12, step * 1.3, 0.12 * v, 500 * bright) }
                        pat(bar, "--x---x---x---x-", 0.75) { t, v -> kit.hat(wet, t, 0.05 * v) }
                    }
                    melody { t, n, len, _ ->
                        kit.piano(echo, t, n - (if (energyAt(t) < 0.4) 12 else 0), len * 1.3, 0.2)
                        if (energyAt(t) > 0.7) kit.pad(wet, t, n - 12, len, 0.045 * layer(t, 0.72), 2600 * bright)
                    }
                }
                Mood.PIXEL -> {
                    val c = chord(3)
                    if (end) {
                        listOf(0, 1, 2, 3).forEach { s -> kit.chip(echo, at(bar, s), (c + (c[0] + 12))[s] + 24, if (s == 3) beat * 1.5 else step, 0.13) }
                        kit.bass(dry, t0, bassNote, beat, 0.27 * layer(t0, 0.45), 900.0)
                    } else {
                        for (s in 0 until 16) { val t = at(bar, s); val v = layer(t, 0.28); if (v > 0.02) kit.chip(dry, t, c[s % 3] + 12 + (if (s % 6 >= 3) 12 else 0), step * 0.8, 0.045 * v, 0.125, if (s % 2 == 0) -0.4 else 0.4) }
                        pat(bar, "x-x---x-x-x---x-", 0.42) { t, v -> kit.chip(dry, t, bassNote + 12, step * 1.5, 0.15 * v, 0.5) }
                        pat(bar, "--x---x---x---x-", 0.45) { t, v -> kit.hat(dry, t, 0.06 * v) }
                        drum { t, v -> kit.kick(dry, t, 0.55 * v) }
                        pat(bar, if (lift) "----x---x-x-xxxx" else "----x-------x---", 0.65) { t, v -> kit.snare(dry, t, 0.27 * v) }
                    }
                    melody { t, n, len, busy ->
                        kit.chip(echo, t, if (busy) n else n - 12, minOf(len, beat) * 0.85, 0.12, if (busy) 0.25 else 0.5)
                        if (energyAt(t) > 0.8) kit.chip(echo, t, n + 12, minOf(len, beat) * 0.5, 0.05, 0.125, 0.3)
                    }
                }
                // guitar round the fire: strummed chords, shaker, clapping
                Mood.CAMPFIRE -> {
                    val c = voiced(chord(3), 52).let { it + (it[0] + 12) }
                    fun strum(t: Int, len: Double, g: Double, up: Boolean) = (if (up) c.reversed().dropLast(1) else listOf(c[0] - 12) + c).forEachIndexed { i, n -> kit.pluck(wet, t + i * RATE / (if (up) 160 else 110), n, len, 0.12 * g, (i - 2) * 0.12, 0.55) }
                    if (end) { strum(t0, barLen, 1.0, false); kit.bass(dry, t0, bassNote, beat * 2, 0.2 * layer(t0, 0.45), 260.0) }
                    else {
                        pat(bar, "x-------x-------", 0.2, 0.36) { t, v -> strum(t, beat * 1.9, v, false) }
                        pat(bar, "x---x---x---x---", 0.36) { t, v -> strum(t, beat * 0.9, v, false) }
                        pat(bar, "------o---o---oo", 0.4) { t, v -> strum(t, step * 1.8, v * 1.2, true) }
                        pat(bar, "x-------x-----x-", 0.45) { t, v -> kit.bass(dry, t, bassNote, beat * 1.3, 0.2 * v, 280.0) }
                        pat(bar, "o-x-o-x-o-x-o-xo", 0.5) { t, v -> kit.shaker(dry, t + human(), 0.2 * v) }
                        drum { t, v -> kit.kick(dry, t, 0.5 * v, true) }
                        pat(bar, if (lift) "----x---x-x-x-xx" else "----x-------x---", 0.62) { t, v -> kit.clap(wet, t, 0.24 * v) }
                        if (e > 0.75) for (n in c.take(3)) kit.organ(wet, t0, n, barLen, 0.028 * layer(t0, 0.78))
                        pat(bar, "--o---o-o---o---", 0.82) { t, v -> kit.mallet(echo, t, c[(t / RATE + bar) % 3] + 24, 0.05 * v, Mallet.GLOCK, 0.4) }
                    }
                }
                // bossa nova: nylon guitar, clicking rim, soft bass
                Mood.CAFE -> {
                    val c = voiced(chord(4), 52)
                    if (end) { c.forEachIndexed { i, n -> kit.pluck(wet, t0 + i * 700, n, barLen, 0.12, (i - 1.5) * 0.15, 0.7) }; kit.bass(dry, t0, bassNote, beat * 2, 0.2 * layer(t0, 0.4), 240.0) }
                    else {
                        pat(bar, if (bar % 2 == 0) "x--x--x---x--x--" else "--x---x--x--x---", 0.2) { t, v -> c.forEachIndexed { i, n -> kit.pluck(wet, t + human() / 2, n, step * 2.4, 0.105 * v, (i - 1.5) * 0.2, 0.75) } }
                        pat(bar, "x-----x-x-----x-", 0.4) { t, v -> kit.bass(dry, t, bassNote + (if ((t - t0) in at(0, 5)..at(0, 11)) 7 else 0), beat * 1.1, 0.2 * v, 240.0) }
                        pat(bar, "x-x-x-x-x-x-x-x-", 0.46) { t, v -> kit.shaker(dry, t + human(), 0.13 * v) }
                        pat(bar, if (bar % 2 == 0) "x--x--x---x--x--" else "--x---x---x--x--", 0.52) { t, v -> kit.rim(wet, t, 0.13 * v) }
                        drum { t, v -> kit.kick(dry, t, 0.34 * v, true) }
                        pat(bar, "--x---xo--x---ox", 0.7) { t, v -> kit.conga(wet, t, 0.17 * v, (t / (RATE / 8)) % 2 == 0) }
                        if (e > 0.76) c.forEachIndexed { i, n -> kit.mallet(wet, t0 + i * 900, n + 12, 0.05 * layer(t0, 0.8), Mallet.VIBES, (i - 1.5) * 0.3) }
                    }
                }
                // no drums at all: choir, harp and bells
                Mood.DREAM -> {
                    val c = voiced(chord(4), 55); val g = layer(t0, 0.15) * (0.6 + 0.5 * e)
                    for (n in c.take(3)) kit.pad(wet, t0, n, barLen, 0.045 * g, (500 + 900 * e) * bright)
                    if (e > 0.4) for (n in c.drop(1)) kit.choir(wet, t0, n, barLen, 0.075 * layer(t0, 0.45))
                    kit.pad(wet, t0, bassNote, barLen, 0.07 * layer(at(bar, 4), 0.35), 380.0)
                    if (end) c.forEachIndexed { i, n -> kit.pluck(echo, t0 + i * RATE / 9, n + 12, barLen, 0.13, (i - 1.5) * 0.3, 0.2) }
                    else {
                        val harp = c + c.map { it + 12 }
                        pat(bar, "x-x-x-x-x-x-x-x-", 0.3) { t, v -> val i = ((t - t0) / (step * 2 * RATE)).toInt().coerceIn(0, 7); kit.pluck(echo, t + human(), harp[if (bar % 2 == 0) i else 7 - i], beat * 1.8, 0.1 * v, (i - 3.5) * 0.12, 0.2) }
                        pat(bar, "------x-------x-", 0.62) { t, v -> kit.mallet(echo, t, c[bar % 4] + 24, 0.05 * v, Mallet.GLOCK, -0.4) }
                        if (e > 0.7) for (n in c.take(2)) kit.strings(wet, t0, n + 12, barLen, 0.05 * layer(t0, 0.75), 0.6)
                    }
                }
                Mood.CLUB -> {
                    val c = voiced(chord(3), 57); val open = (600 + 4200 * e) * bright
                    if (end) { c.forEach { kit.stab(wet, t0, it, beat * 1.5, 0.09, open) }; kit.kick(dry, t0, 0.75 * layer(t0, 0.45)); kit.bass(dry, t0, bassNote, beat * 2, 0.27 * layer(t0, 0.4)) }
                    else {
                        val pad = 0.04 * layer(at(bar, 8), 0.18, 0.7); if (pad > 0.002) for (n in c) kit.pad(duck, t0, n, barLen, pad, open * 0.6)
                        pat(bar, if (bar % 4 == 3) "x--x--x--x--x-x-" else "x--x--x---x--x--", 0.34) { t, v -> for (n in c) kit.stab(duck, t, n, step * 1.5, 0.085 * v, open) }
                        drum { t, v -> kit.kick(dry, t, 0.78 * v); kicks += t to v }
                        pat(bar, "--xx--xx--xx--xx", 0.42) { t, v -> kit.bass(duck, t, bassNote, step * 0.9, 0.27 * v, 420 + 700 * e) }
                        pat(bar, "--x---x---x---x-", 0.56) { t, v -> kit.hat(dry, t, 0.09 * v, open = true) }
                        pat(bar, if (lift) "----x---x-x-xxxx" else "----x-------x---", 0.64) { t, v -> kit.clap(wet, t, 0.32 * v) }
                        pat(bar, "xoxoxoxoxoxoxoxo", 0.76) { t, v -> kit.shaker(dry, t, 0.17 * v) }
                    }
                }
                Mood.FUNK -> {
                    val c = voiced(chord(4).drop(1), 58)
                    if (end) { c.forEach { kit.brass(wet, t0, it, beat * 0.5, 0.14); kit.pluck(dry, t0, it, beat, 0.1) }; kit.bass(dry, t0, bassNote, beat * 0.6, 0.3); kit.kick(dry, t0, 0.6 * layer(t0, 0.45)) }
                    else {
                        // the scratching guitar
                        pat(bar, if (bar % 2 == 0) "--x--xo---x--xo-" else "--x--xo--xx---oo", 0.2) { t, v -> c.forEachIndexed { i, n -> kit.pluck(dry, t + i * 90, n + 12, step * 0.55, 0.11 * v, 0.3, 0.3) } }
                        pat(bar, if (bar % 2 == 0) "x--x--o---x-o-xo" else "x--x---ox-o-x-x-", 0.36) { t, v ->
                            val s = ((t - t0) / (step * RATE)).toInt(); val n = bassNote + (if (s == 6 || s == 12) 12 else if (s == 14) 10 else if (s == 10) 7 else 0)
                            kit.bass(dry, t, n, step * (if (v > 0.6) 1.4 else 0.7), 0.3 * v, 900.0); kit.pluck(dry, t, n + 12, step * 0.6, 0.09 * v, 0.0, 0.15)
                        }
                        drum { t, v -> kit.kick(dry, t, 0.62 * v) }
                        pat(bar, if (lift) "----x--o-x--xxxx" else "----x--o-o--x--o", 0.58) { t, v -> kit.snare(wet, t, 0.34 * v) }
                        pat(bar, "xoxoxoxoxoxoxoxo", 0.46) { t, v -> kit.hat(dry, t + human() / 2, 0.075 * v) }
                        pat(bar, if (bar % 4 == 3) "----------x--x--" else "------x---------", 0.72) { t, v -> for (n in c) kit.brass(wet, t, n, step * 1.6, 0.085 * v) }
                        pat(bar, "o-xoo-xoo-xoo-xo", 0.8) { t, v -> kit.conga(dry, t, 0.12 * v, (t / (RATE / 9)) % 3 != 0) }
                        if (e > 0.5) for (n in c) kit.organ(wet, t0, n, barLen, 0.022 * layer(t0, 0.55))
                    }
                }
                // half as fast as it counts, with rattling hats and a bass that sings
                Mood.TRAP -> {
                    val c = voiced(chord(3), 50)
                    val pad = 0.045 * layer(at(bar, 8), 0.18); if (pad > 0.002) for (n in c) kit.pad(wet, t0, n, barLen, pad, (420 + 900 * e) * bright)
                    if (end) { kit.sub(dry, t0, bassNote, beat * 3, 0.42 * layer(t0, 0.4)); c.forEach { kit.mallet(echo, t0, it + 12, 0.07, Mallet.BELL) } }
                    else {
                        val low = drums(mood, bar, lift)[0].pattern
                        low.indices.filter { low[it] == 'x' }.let { hits -> hits.forEachIndexed { i, s ->
                            val t = at(bar, s); val v = layer(t, 0.4); val len = ((hits.getOrElse(i + 1) { 16 }) - s) * step * 0.95
                            if (v > 0.02) kit.sub(dry, t, bassNote + (if (s == 10) 3 else 0), len, 0.4 * v)
                        } }
                        drum { t, v -> kit.kick(dry, t, 0.5 * v) }
                        pat(bar, "--------x-------", 0.56) { t, v -> kit.snare(wet, t, 0.3 * v); kit.clap(wet, t, 0.3 * v) }
                        pat(bar, "x-x-x-x-x-x-x-x-", 0.46) { t, v -> kit.hat(dry, t, 0.09 * v) }
                        // rolls: three or four quick ones between the others
                        if (bar % 2 == 1 || lift) for (r in 0 until 6) { val t = at(bar, 12) + (r * step * 0.667 * RATE).toInt(); val v = layer(t, 0.6); if (v > 0.02) kit.hat(dry, t, (0.04 + 0.01 * r) * v, pan = -0.3 + 0.12 * r) }
                        pat(bar, "-------x-----x--", 0.72) { t, v -> kit.hat(dry, t, 0.07 * v, open = true) }
                        if (e > 0.74) for (n in c) kit.choir(wet, t0, n + 12, barLen, 0.06 * layer(t0, 0.78))
                    }
                }
                Mood.HERO -> {
                    val c = voiced(chord(3), 52)
                    val g = layer(at(bar, 4), 0.18) * (0.5 + 0.6 * e)
                    if (g > 0.02) { for (n in c) kit.strings(wet, t0, n, barLen, 0.075 * g, 0.35); kit.strings(wet, t0, bassNote, barLen, 0.1 * g, 0.3) }
                    if (end) { (c + (c[0] + 12)).forEach { kit.brass(wet, t0, it, barLen * 0.7, 0.12 * layer(t0, 0.35)) }; kit.tom(wet, t0, 0.65 * layer(t0, 0.45)) }
                    else {
                        // the bows drive it forward
                        pat(bar, "x-oxx-oxx-oxx-ox", 0.38) { t, v -> val s = ((t - t0) / (step * RATE)).toInt(); kit.strings(wet, t, bassNote + 12 + (if (s % 8 == 3) 12 else if (s % 8 == 7) 7 else 0), step * 0.6, 0.17 * v, 0.012) }
                        drum { t, v -> kit.tom(wet, t, 0.55 * v) }
                        pat(bar, if (lift) "x-ox-ox-xxxxxxxx" else "----x--o----x-oo", 0.62) { t, v -> kit.snare(wet, t, 0.2 * v, true) }
                        if (e > 0.6) c.forEach { kit.brass(wet, t0, it, barLen * 0.8, 0.075 * layer(t0, 0.66)) }
                        if (e > 0.76) c.drop(1).forEach { kit.choir(wet, t0, it + 12, barLen, 0.09 * layer(t0, 0.8)) }
                    }
                }
                else -> {}
            }
            if (mood.ordinal > Mood.PIXEL.ordinal) melody { _, _, _, _ -> }
            if (lift && next > 0.55 && mood !in listOf(Mood.LOFI, Mood.CAFE, Mood.CAMPFIRE, Mood.DREAM)) kit.riser(wet, t0, barLen, 0.5 * (next - e))

            // this bar is complete
            mix.flush((if (end) size else at(bar + 1, 0).coerceAtMost(size)) - dry.start, sink)
        }
    }

    /** The tune on one of the instruments, about equally loud on each. */
    internal fun sing(kit: Kit, echo: Bus, lead: Lead, t: Int, n: Int, len: Double, beat: Double, energy: Double, g: Double = 1.0) = when (lead) {
        Lead.PLUCK, Lead.OWN -> kit.pluck(echo, t, n, len, 0.2 * g, 0.1, 0.35)
        Lead.PIANO -> kit.piano(echo, t, n - 12, len * 1.3, 0.2 * g)
        Lead.KEYS -> kit.keys(echo, t, n - 12, len, 0.15 * g)
        Lead.MARIMBA -> kit.mallet(echo, t, n - 12, 0.24 * g, Mallet.MARIMBA)
        Lead.VIBES -> kit.mallet(echo, t, n - 12, 0.14 * g, Mallet.VIBES)
        Lead.GLOCK -> kit.mallet(echo, t, n, 0.12 * g, Mallet.GLOCK)
        Lead.BELL -> kit.mallet(echo, t, n - 12, 0.13 * g, Mallet.BELL)
        Lead.FLUTE -> kit.flute(echo, t, n, len * 0.95, 0.1 * g)
        Lead.BRASS -> kit.brass(echo, t, n - 12, minOf(len, beat * 1.2) * 0.85, 0.17 * g)
        Lead.STRINGS -> kit.strings(echo, t, n, len, 0.16 * g, 0.08)
        Lead.ORGAN -> kit.organ(echo, t, n - 12, len * 0.9, 0.1 * g)
        Lead.ACID -> kit.acid(echo, t, n - 24, minOf(len, beat) * 0.9, 0.17 * g, 900 + 3200 * energy)
    }
}

/**
 * Four windows that move along the piece and what happens to them: [duck] breathes with the [kicks],
 * [echo] gets a ping-pong delay, and all but [dry] go into the hall. Only [seconds] are in memory.
 */
internal class Mixer(size: Int, seconds: Double, private val beat: Double, room: Double, private val hall: Float, private val vinyl: Vinyl?, private val energy: Curve) {
    private val window = (seconds * RATE).toInt()
    val dry = Bus(window, size); val wet = Bus(window, size); val echo = Bus(window, size); val duck = Bus(window, size)
    val kicks = ArrayList<Pair<Int, Double>>()
    private val delay = Delay(beat / 4 * 3); private val hallL = Reverb(room, 0); private val hallR = Reverb(room, 23)
    private val outL = FloatArray(window); private val outR = FloatArray(window); private var dynamics = 1f

    /** Mixes the next [n] samples, to which nothing will be added any more, and moves on. */
    fun flush(n: Int, sink: (FloatArray, FloatArray, Int) -> Unit) {
        val from = dry.start
        // sidechain: pads and bass breathe with the kick
        if (kicks.isNotEmpty()) {
            val g = FloatArray(n) { 1f }; val rel = (beat * 0.75 * RATE).toInt()
            for ((k, v) in kicks) for (i in max(0, from - k) until minOf(rel, from + n - k)) g[k - from + i] = minOf(g[k - from + i], (1 - 0.75 * v * (1 - i.toDouble() / rel)).toFloat())
            for (i in 0 until n) { duck.l[i] *= g[i]; duck.r[i] *= g[i] }
            kicks.removeAll { it.first + rel <= from + n }
        }
        for (i in 0 until n) {
            // energy also shapes dynamics, so the top of the curve still adds punch once everyone plays
            if ((from + i) % 512 == 0) dynamics = (0.6 + 0.5 * energy.at((from + i) * 1000.0 / RATE)).toFloat()
            delay.run(echo.l[i], echo.r[i])
            val l = hallL.next(wet.l[i] + echo.l[i] + duck.l[i] * 0.4f); val r = hallR.next(wet.r[i] + echo.r[i] + duck.r[i] * 0.4f)
            outL[i] = (dry.l[i] + duck.l[i] + wet.l[i] * 0.9f + echo.l[i] * 0.9f + delay.l * 0.7f + l * hall) * dynamics
            outR[i] = (dry.r[i] + duck.r[i] + wet.r[i] * 0.9f + echo.r[i] * 0.9f + delay.r * 0.7f + r * hall) * dynamics
            if (vinyl != null) { val v = vinyl.next(); outL[i] += v; outR[i] += v }
        }
        sink(outL, outR, n)
        for (b in listOf(dry, wet, echo, duck)) b.advance(n)
    }
}
