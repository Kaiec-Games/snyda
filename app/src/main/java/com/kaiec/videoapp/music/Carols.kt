package com.kaiec.videoapp.music

import kotlin.math.max
import kotlin.random.Random

/** Some bars of a tune. [tune]: notes with their length in sixteenths; [up]: notes before the first bar line; [chords]: one group per bar. */
internal class Phrase(chords: String, tune: String, up: String = "") {
    class Note(val pitch: Int, val at: Int, val len: Int)
    val chords = chords.split("|").map { it.trim().split(" ").map(::Chord) }
    val bars get() = chords.size
    private val pickup = parse(up, 0); val upbeat = pickup.sumOf { it.len }
    val notes = pickup.map { Note(it.pitch, it.at - upbeat, it.len) } + parse(tune, 0)
    val length = parse(tune, 0).last().let { it.at + it.len }

    private companion object {
        /** c is middle C, a comma an octave lower, an apostrophe an octave higher. */
        val NOTE = Regex("([a-g])(#?)([,']?)(\\d+)")
        fun parse(s: String, from: Int): List<Note> {
            var t = from
            return s.replace("|", " ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.map { w ->
                val (name, sharp, octave, len) = requireNotNull(NOTE.matchEntire(w)) { w }.destructured
                Note(60 + STEPS.getValue(name[0]) + (if (sharp.isEmpty()) 0 else 1) + (when (octave) { "," -> -12; "'" -> 12; else -> 0 }), t, len.toInt()).also { t += it.len }
            }
        }
    }
}

private val STEPS = mapOf('c' to 0, 'd' to 2, 'e' to 4, 'f' to 5, 'g' to 7, 'a' to 9, 'b' to 11)

/** "C" major, "A-" minor, "G7" with the seventh. */
internal class Chord(name: String) {
    val root = STEPS.getValue(name[0].lowercaseChar())
    val tones = when (name.drop(1)) { "" -> listOf(0, 4, 7); "-" -> listOf(0, 3, 7); "7" -> listOf(0, 4, 7, 10); else -> error(name) }.map { root + it }
}

/**
 * Carols whose tunes are in the public domain. Only the tune is taken over, written here in C; chords and
 * arrangement are our own. [cuts] are ways to tell the song in fewer bars, the longest first; each ends on the tonic.
 */
internal enum class Song(val meter: Int, val key: Int, val calm: Boolean, val leads: List<Lead>, val phrases: List<Phrase>, val cuts: List<List<Int>>) {
    // Sicilian folk tune, printed before 1792
    O_DU_FROEHLICHE(4, 2, true, listOf(Lead.PIANO, Lead.GLOCK, Lead.STRINGS, Lead.BRASS), listOf(
        Phrase("C F | C C", "g8 a8 | g6 f2 e4 f4"),
        Phrase("C F | C C", "g8 a8 | g6 f2 e4 f4"),
        Phrase("C C | D7 G | G D7 | G G7", "g8 g8 | a8 b4 c'4 | b8 a8 | g16"),
        Phrase("G G7 | D- G7 | C C | E- C", "d6 e2 d4 e4 | f6 g2 f8 | e6 f2 e4 f4 | g6 a2 g8"),
        Phrase("C A- | F D- | C G7 | C", "c'4 b4 a4 g4 | c'4 a4 g4 f4 | e8 d8 | c16"),
    ), listOf(listOf(0, 1, 2, 3, 4), listOf(0, 1, 3, 4), listOf(0, 1, 4), listOf(0, 4), listOf(4))),

    // Franz Xaver Gruber (1787-1863)
    SILENT_NIGHT(3, -2, true, listOf(Lead.GLOCK, Lead.PIANO, Lead.PLUCK, Lead.FLUTE), listOf(
        Phrase("C | C | C | C", "g6 a2 g4 | e12 | g6 a2 g4 | e12"),
        Phrase("G | G7 | C | C", "d'8 d'4 | b12 | c'8 c'4 | g12"),
        Phrase("F | F | C | C", "a8 a4 | c'6 b2 a4 | g6 a2 g4 | e12"),
        Phrase("F | F | C | C", "a8 a4 | c'6 b2 a4 | g6 a2 g4 | e12"),
        Phrase("G | G7 | C | C", "d'8 d'4 | f'6 d'2 b4 | c'12 | e'12"),
        Phrase("C | G7 | C | C", "c'6 g2 e4 | g6 f2 d4 | c24"),
    ), listOf(listOf(0, 1, 2, 3, 4, 5), listOf(0, 1, 2, 4, 5), listOf(0, 1, 4, 5), listOf(0, 1, 5), listOf(0, 5), listOf(0))),

    // folk tune, words by Eduard Ebel (1839-1905)
    LEISE_RIESELT(3, 7, true, listOf(Lead.GLOCK, Lead.PIANO, Lead.FLUTE, Lead.PLUCK), listOf(
        Phrase("C | G7 | C | C", "e8 e4 | d4 e4 d4 | c24"),
        Phrase("F | F | C | C", "c8 a,4 | c4 b,4 a,4 | g,24"),
        Phrase("D- | G7 | C | C", "d4 c#4 d4 | f4 e4 d4 | c24"),
        Phrase("D- | G7 | C | C", "d6 a,2 a,4 | b,4 a,4 b,4 | c24"),
    ), listOf(listOf(0, 1, 2, 3), listOf(0, 1, 3), listOf(0, 3), listOf(0))),

    // folk tune of the 16th century
    O_TANNENBAUM(3, 5, true, listOf(Lead.PIANO, Lead.GLOCK, Lead.PLUCK, Lead.STRINGS), listOf(
        Phrase("C | C C A- | D- D- G7 | G7 C C", "c3 c1 c4 d4 | e3 e1 e6 e2 | d2 e2 f4 b,4 | d4 c6", "g,2"),
        Phrase("C F F | G7 | G7 | C", "g2 e2 a6 g2 | g2 f2 f6 f2 | f2 d2 g6 f2 | f2 e2 e6", "g2"),
    ), listOf(listOf(0, 1, 0), listOf(0, 0), listOf(0))),

    // Johann Abraham Peter Schulz (1747-1800)
    IHR_KINDERLEIN(2, 2, false, listOf(Lead.GLOCK, Lead.FLUTE, Lead.PIANO, Lead.PLUCK), listOf(
        Phrase("C | C | G7 | C", "g4 e2 g2 | g4 e2 g2 | f4 d2 f2 | e6", "g2"),
        Phrase("C | C | G7 | C", "g4 e2 g2 | g4 e2 g2 | f4 d2 f2 | e6", "g2"),
        Phrase("G7 | G7 | C | F", "d4 d2 d2 | f4 f2 f2 | e4 e2 e2 | a6", "e2"),
        Phrase("C | C | G7 | C", "g4 g2 g2 | c'4 g2 e2 | f4 d2 b,2 | c6", "a2"),
    ), listOf(listOf(0, 1, 2, 3), listOf(0, 2, 3), listOf(0, 3), listOf(0))),

    // Lowell Mason (1792-1872)
    JOY_TO_THE_WORLD(2, 2, false, listOf(Lead.BRASS, Lead.PIANO, Lead.STRINGS, Lead.GLOCK), listOf(
        Phrase("C G | C F | C G7 | C", "c'4 b3 a1 | g6 f2 | e4 d4 | c6"),
        Phrase("F | G | C | C", "a6 a2 | b6 b2 | c'14", "g2"),
        Phrase("C F | C | C F | C", "c'2 b2 a2 g2 | g3 f1 e2 c'2 | c'2 b2 a2 g2 | g3 f1 e2", "c'2"),
        Phrase("C | C | G7 | G7", "e2 e2 e2 e1 f1 | g6 f1 e1 | d2 d2 d2 d1 e1 | f6", "e2"),
        Phrase("C F | C D- | C G7 | C", "e2 c'4 a2 | g3 f1 e2 f2 | e4 d4 | c8", "e1 d1"),
    ), listOf(listOf(0, 1, 2, 3, 4), listOf(0, 1, 2, 4), listOf(0, 1, 4), listOf(0, 1), listOf(0))),

    // James Lord Pierpont (1822-1893)
    JINGLE_BELLS(2, 5, false, listOf(Lead.GLOCK, Lead.PIANO, Lead.BRASS, Lead.PLUCK), listOf(
        Phrase("C | C | C | F | D- | G | G7 | C", "g,2 e2 d2 c2 | g,6 g,1 g,1 | g,2 e2 d2 c2 | a,8 | a,2 f2 e2 d2 | b,8 | g2 g2 f2 d2 | e8"),
        Phrase("C | C | C | F | D- | G7 | G7 | C G7", "g,2 e2 d2 c2 | g,8 | g,2 e2 d2 c2 | a,6 a,2 | a,2 f2 e2 d2 | g2 g2 g2 g2 | a2 g2 f2 d2 | c4 g4"),
        Phrase("C | C | C | C | F | C | D7 | G G7", "e2 e2 e4 | e2 e2 e4 | e2 g2 c3 d1 | e8 | f2 f2 f3 f1 | f2 e2 e2 e1 e1 | e2 d2 d2 e2 | d4 g4"),
        Phrase("C | C | C | C", "e2 e2 e4 | e2 e2 e4 | e2 g2 c3 d1 | e8"),
        Phrase("F | C | G7 | C", "f2 f2 f3 f1 | f2 e2 e2 e1 e1 | g2 g2 f2 d2 | c8"),
    ), listOf(listOf(2, 3, 4, 0, 1, 2, 3, 4), listOf(2, 4, 0, 1, 2, 3, 4), listOf(2, 4, 0, 1, 2, 4), listOf(3, 4, 0, 1, 2, 4), listOf(0, 1, 2, 3, 4), listOf(0, 1, 2, 4), listOf(0, 2, 3, 4), listOf(0, 2, 4), listOf(2, 3, 4), listOf(2, 4), listOf(3, 4))),

    // English folk tune
    MERRY_CHRISTMAS(3, 5, false, listOf(Lead.GLOCK, Lead.PIANO, Lead.FLUTE, Lead.BRASS), listOf(
        Phrase("C | F | D7 | G", "c4 c2 d2 c2 b,2 | a,4 a,4 a,4 | d4 d2 e2 d2 c2 | b,4 g,4", "g,4"),
        Phrase("E7 | A- | D- G7 G7 | C", "e4 e2 f2 e2 d2 | c4 a,4 g,2 g,2 | a,4 d4 b,4 | c8", "g,4"),
        Phrase("C | G | A- D7 D7 | G", "c4 c4 c4 | b,8 b,4 | c4 b,4 a,4 | g,8", "g,4"),
        Phrase("C | C | D- G7 G7 | C", "e4 d4 c4 | g4 g,4 g,2 g,2 | a,4 d4 b,4 | c8", "d4"),
    ), listOf(listOf(0, 1, 2, 3, 0, 1), listOf(0, 1, 2, 3, 1), listOf(0, 1, 2, 3), listOf(0, 1, 3), listOf(0, 1)));

    fun bars(cut: List<Int>) = cut.sumOf { phrases[it].bars }
}

/**
 * Plays a [Song] to the length of a film: as many verses as fit, a shortened one for the rest, and an
 * introduction for what is still left. So the film always ends with the end of the song, never within the tune.
 * Energy decides who plays, like in [Composer]; joy brings the sleigh bells and the glitter.
 */
internal object Carols {
    /** [tune] in sixteenths from the start of the film, bar 0 starting at [lead]. The last bar rings to the end. */
    class Plan(val song: Song, val beats: Int) {
        class Note(val pitch: Int, val at: Int, val len: Int, val verse: Int)
        val bar = song.meter * 4
        val lead: Int
        val tune = ArrayList<Note>()
        val chords = ArrayList<List<Chord>>()
        /** Bars that begin a phrase, and those before the tune begins. */
        val starts = HashSet<Int>(); val intro: Int

        init {
            // the notes before the first bar line need a beat of their own
            val up = song.phrases[song.cuts[0][0]].upbeat > 0 && beats > song.meter * 2
            lead = if (up) 4 else 0
            val bars = max(1, (beats - lead / 4) / song.meter)
            val full = song.cuts[0]; val verses = bars / song.bars(full); val rest = bars % song.bars(full)
            var order = List(verses) { full } + listOfNotNull(song.cuts.find { song.bars(it) <= rest })
            fun left(o: List<List<Int>>) = bars - o.sumOf(song::bars)
            // rather two shortened verses than a long wait for the tune
            if (verses > 0 && left(order) > 3) order = List(verses - 1) { full } + song.cuts.flatMap { a -> song.cuts.map { listOf(a, it) } }.filter { it.sumOf(song::bars) <= rest + song.bars(full) }.maxBy { it.sumOf(song::bars) }
            intro = if (order.isEmpty()) 0 else left(order)
            for (i in 0 until intro) chords += listOf(Chord(if (i == intro - 1 && i > 0) "G7" else if (i == 1) "F" else "C"))
            order.forEachIndexed { v, c -> for (p in c) add(song.phrases[p], v, lead > 0 || chords.isNotEmpty()) }
            if (order.isEmpty()) {
                // too short for any phrase to end: how the song begins, and home
                for (p in full) if (chords.size < bars) add(song.phrases[p], 0, lead > 0 || chords.isNotEmpty())
                val end = lead + (bars - 1) * bar
                tune.removeAll { it.at >= end }; while (chords.size >= bars) chords.removeAt(chords.size - 1)
                chords += listOf(Chord("C")); tune += Note(72.takeIf { (tune.lastOrNull()?.pitch ?: 60) > 66 } ?: 60, end, bar, 0)
            }
            val last = tune.removeAt(tune.size - 1); tune += Note(last.pitch, last.at, beats * 4 - last.at, last.verse)
        }

        private fun add(p: Phrase, verse: Int, room: Boolean) {
            val from = lead + chords.size * bar; starts += chords.size
            for (n in p.notes) if (n.at >= 0 || room) tune += Note(n.pitch, from + n.at, n.len, verse)
            chords += p.chords
        }
    }

    /** Carols have long notes and change the instrument with every verse, so what rings on has to hold back. */
    private fun level(l: Lead) = when (l) { Lead.GLOCK -> 1.7; Lead.PIANO -> 0.58; Lead.FLUTE -> 0.6; Lead.STRINGS -> 0.75; Lead.BRASS -> 1.05; else -> 1.0 }

    /** Kettledrum, in beats: the first of the bar, and the third where there are four. */
    private const val DRUM = 0.72
    private fun drum(song: Song) = if (song.meter == 4) listOf(0 to 1.0, 2 to 0.5) else listOf(0 to 1.0)

    fun kicks(song: Song, bpm: Double, durationMs: Long, energyCurve: Curve): List<Pair<Long, Float>> {
        val grid = Grid(bpm, durationMs); val plan = Plan(song, grid.beats); val energy = Levels(energyCurve, grid, plan.bar, plan.lead)
        return plan.chords.indices.flatMap { bar -> drum(song).map { (b, v) ->
            val s = plan.lead + bar * plan.bar + b * 4.0
            grid.ms(s).toLong() to max(0.4 * v, Composer.edge(energy.at(s), DRUM) * v).toFloat()
        } }.filter { it.first < durationMs }
    }

    fun write(song: Song, bpm: Double, durationMs: Long, seed: Int, energyCurve: Curve, joyCurve: Curve): Score {
        val grid = Grid(bpm, durationMs); val beats = grid.beats; val plan = Plan(song, beats); val meter = song.meter
        val step = grid.step / RATE.toDouble(); val beat = step * 4
        val energy = Levels(energyCurve, grid, plan.bar, plan.lead); val joy = Levels(joyCurve, grid, plan.bar, plan.lead)
        val kit = Score(grid, seed, if (song.calm) 0.9 else 0.86, if (song.calm) 0.85f else 0.6f, 1.0, false, energy)
        val dry = Channel.DRY; val wet = Channel.WET; val echo = Channel.ECHO; var chance = Random(seed)

        fun at(s: Double) = grid.at(s)
        fun energyAt(t: Int) = energy.at(t.toDouble() / grid.step)
        fun joyAt(t: Int) = joy.at(t.toDouble() / grid.step)
        fun layer(t: Int, from: Double) = Composer.edge(energyAt(t), from)
        fun human() = chance.nextInt(0, RATE / 160)
        /** The chord tone at least a third below the tune. */
        fun below(n: Int, c: Chord) = (3..9).firstOrNull { k -> c.tones.any { Math.floorMod(it - (n - k), 12) == 0 } }?.let { n - it }

        var next = 0
        for (bar in plan.chords.indices) {
            val end = bar == plan.chords.size - 1
            val s0 = plan.lead + bar * plan.bar; val t0 = at(s0.toDouble())
            // counted from where the tune begins, so that a longer introduction only moves it
            chance = Random((seed * 7919 + song.ordinal) * 31 + bar - plan.intro); kit.bar(bar - plan.intro, t0)
            val until = if (end) beats * 4 else s0 + plan.bar
            val chords = plan.chords[bar]; val span = (until - s0) / chords.size
            fun chordAt(s: Int) = chords[((s - s0).coerceAtLeast(0) / span).coerceAtMost(chords.size - 1)]
            val intro = bar < plan.intro; val bright = 0.7 + 0.6 * joyAt(t0)

            // ---- the tune
            while (next < plan.tune.size && plan.tune[next].at < until) {
                val n = plan.tune[next++]; val t = at(n.at.toDouble()) + human() / 2; val e = energyAt(t); val len = n.len * step
                val pitch = n.pitch + song.key; val lead = song.leads[Math.floorMod(seed - 1 + n.verse, song.leads.size)]
                val accent = (if (n.at % plan.bar == plan.lead % plan.bar) 1.0 else 0.86) * level(lead)
                Composer.sing(kit, echo, lead, t, pitch + 12, len, beat, e, accent)
                // a second instrument carries the long notes, then one sings below, then one glitters above
                val warm = layer(t, 0.5); if (warm > 0.02) kit.strings(wet, t, pitch + (if (lead == Lead.STRINGS) 0 else 12), len, 0.055 * warm, 0.12)
                val second = layer(t, 0.62); if (second > 0.02 && n.len >= 2) below(pitch, chordAt(n.at))?.let { if (lead == Lead.BRASS) kit.brass(wet, t, it, len * 0.9, 0.08 * second) else kit.strings(wet, t, it, len, 0.085 * second, 0.12) }
                val glitter = layer(t, 0.82) * Composer.edge(joyAt(t), 0.5); if (glitter > 0.02) kit.mallet(echo, t, pitch + 24, 0.05 * glitter, Mallet.GLOCK, 0.35)
            }

            // ---- the others
            for ((i, c) in chords.withIndex()) {
                val s = s0 + i * span; val t = at(s.toDouble()); val len = span * step; val e = energyAt(t)
                val low = Composer.voiced(c.tones.take(3).map { it + song.key + 48 }, 52); val seven = c.tones.getOrNull(3)?.let { Composer.voiced(listOf(it + song.key + 48), 52)[0] }
                val root = Composer.voiced(listOf(c.root + song.key), 36)[0]
                val soft = max(layer(t, 0.2), if (intro) 0.5 else 0.0) * (0.55 + 0.6 * e)
                if (soft > 0.02) { for (n in low + listOfNotNull(seven)) kit.pad(wet, t, n, len, 0.034 * soft, (450 + 900 * e) * bright); if (song.calm) kit.pad(wet, t, root + 12, len, 0.045 * soft, 380.0) }
                val v = layer(t, 0.45); if (v > 0.02) kit.bass(dry, t, root, if (song.calm) len * 0.95 else minOf(len, beat * 0.9), 0.15 * v, 240.0)
                val choir = layer(t, 0.68); if (choir > 0.02) for (n in low) kit.choir(wet, t, n + 12, len, 0.07 * choir)
                val brass = layer(t, 0.88); if (brass > 0.02) for (n in low) kit.brass(wet, t, n, len * 0.9, 0.045 * brass)
            }
            if (end) {
                // the last chord, rolled like on a harp
                val c = Composer.voiced(chords[0].tones.map { it + song.key + 48 }, 52); val v = max(0.2, layer(t0, 0.35))
                (c + c.map { it + 12 } + (c[0] + 24)).forEachIndexed { i, n -> kit.pluck(echo, t0 + i * RATE / 13, n, (until - s0) * step, 0.1 * v, (i - 3) * 0.12, 0.25) }
                if (joyAt(t0) > 0.4) kit.mallet(echo, t0 + at(2.0), 84 + song.key, 0.05 * v, Mallet.GLOCK, 0.3)
            } else if (song.calm) {
                // harp: up and down through the chord in eighths
                for (k in 0 until meter * 2) {
                    val s = s0 + k * 2; val t = at(s.toDouble()); val v = max(layer(t, 0.32), if (intro) 0.8 else 0.0); if (v <= 0.02) continue
                    val c = Composer.voiced(chordAt(s).tones.take(3).map { it + song.key + 48 }, 50).let { it + it.map { n -> n + 12 } }; val top = meter * 2 / 2
                    kit.pluck(echo, t + human(), c[(if (k <= top) k else meter * 2 - k).coerceAtMost(5)], beat * 1.6, (if (k == 0) 0.1 else 0.075) * v, (k % 4 - 1.5) * 0.2, 0.3)
                }
            } else {
                // plucked strings after the bass
                for (k in 0 until meter * 2) {
                    val s = s0 + k * 2; val t = at(s.toDouble()); val off = if (meter == 3) k == 2 || k == 4 else k % 2 == 1
                    val v = max(layer(t, 0.32), if (intro) 0.8 else 0.0); if (v <= 0.02) continue
                    val c = Composer.voiced(chordAt(s).tones.take(3).map { it + song.key + 48 }, 55)
                    if (off) c.forEachIndexed { i, n -> kit.pluck(wet, t + human() / 2, n, beat * 0.4, 0.075 * v, (i - 1) * 0.35, 0.6) }
                    else if (k == 0) kit.pluck(wet, t, c[0] - 12, beat * 0.8, 0.12 * v, 0.0, 0.6)
                }
            }
            // sleigh bells need a happy mood; the slow carols only get them on the first beat
            if (!end || !song.calm) for (k in 0 until if (end) 1 else meter * 2) {
                val t = at(s0 + k * 2.0); val v = layer(t, 0.55) * Composer.edge(joyAt(t), 0.5) * (if (song.calm) (if (k == 0) 0.45 else 0.0) else if (k % 2 == 0) 1.0 else 0.5)
                if (v > 0.02) kit.sleigh(wet, t + human() / 2, 0.2 * v)
            }
            for ((b, g) in drum(song)) { val t = at(s0 + b * 4.0); val v = layer(t, DRUM) * g; if (v > 0.02 && (!end || b == 0)) kit.tom(wet, t, 0.34 * v) }
            // a church bell where a line begins
            if (bar in plan.starts || end) { val v = layer(t0, 0.78); if (v > 0.02) kit.mallet(wet, t0, 60 + song.key, 0.09 * v, Mallet.BELL, -0.3) }
        }
        return kit
    }
}
