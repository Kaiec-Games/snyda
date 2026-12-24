package com.kaiec.videoapp.film

import com.kaiec.videoapp.music.RATE
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** A spoken word; times count inside the recording, so captions follow the voice wherever it goes. */
data class Word(val text: String, val from: Long, val to: Long)

/**
 * One caption. Its times count inside the recording it belongs to, or from the start of its card when
 * nobody speaks there. Without words: something was said, but not understood.
 */
data class Cue(val id: String, val from: Long, val to: Long, val words: List<Word>)

/**
 * A caption as it appears in the film, in film time. [owner] = recording or card, [shift] = film time
 * minus the owner's time, [part] = the words of the cue that are left here after a cut.
 */
data class Caption(val text: String, val from: Long, val to: Long, val cue: String, val owner: String, val shift: Long, val part: IntRange)

object Captions {
    private const val MAX_CHARS = 24
    const val SHORTEST = 300L

    /** Turns recognised words into short lines. A new line starts at pauses and at the end of a sentence. */
    fun group(words: List<Word>): List<Cue> {
        val lines = ArrayList<MutableList<Word>>()
        for (w in words) {
            val line = lines.lastOrNull(); val l = line?.last()
            if (line == null || l == null || w.from - l.to > 600 || l.text.last() in ".!?…" || line.sumOf { it.text.length + 1 } + w.text.length > MAX_CHARS) lines += mutableListOf(w) else line += w
        }
        // stay a little longer when there is room, so short lines can be read
        return lines.mapIndexed { i, l -> Cue(newId(), l.first().from, min(max(l.last().to + 250, l.first().from + 900), lines.getOrNull(i + 1)?.first()?.from ?: Long.MAX_VALUE), l) }
    }

    /** Stretches where somebody seems to speak although no word was recognised. */
    fun gaps(words: List<Word>, pcm: ShortArray): List<Cue> =
        phrases(pcm, 0).filter { r -> r.last - r.first >= 600 && words.none { it.to > r.first + 100 && it.from < r.last - 100 } }.map { Cue(newId(), it.first, it.last, emptyList()) }

    /** Where the cues of these recordings or cards appear in the film. */
    fun lines(pieces: List<Speech>, cues: Map<String, List<Cue>>): List<Caption> {
        val out = ArrayList<Caption>(); var before: Speech? = null
        for (p in pieces) {
            val b = before; val goesOn = b != null && b.file == p.file && b.to == p.from && b.end == p.at
            val shift = p.at - p.from
            for (q in cues[p.file].orEmpty()) {
                fun here(a: Long, b: Long) = (a + b) / 2 in p.from until p.to
                if (q.words.isEmpty()) { if (here(q.from, q.to)) out += Caption("", max(p.at, q.from + shift), q.to + shift, q.id, p.file, shift, IntRange.EMPTY); continue }
                var part = q.words.indices.filter { here(q.words[it].from, q.words[it].to) }.let { if (it.isEmpty()) null else it.first()..it.last() } ?: continue
                var from = max(p.at, (if (part.first == 0) q.from else q.words[part.first].from) + shift)
                val k = if (goesOn) out.indexOfLast { it.cue == q.id && it.owner == p.file && it.part.last + 1 == part.first } else -1
                if (k >= 0) out.removeAt(k).let { from = it.from; part = it.part.first..part.last }
                val to = shift + if (part.last == q.words.lastIndex) q.to else q.words[part.last].to + 250
                out += Caption(q.words.slice(part).joinToString(" ") { it.text }, from, to, q.id, p.file, shift, part)
            }
            before = p
        }
        return out
    }

    /** In order, and never two at once. */
    fun tidy(all: List<Caption>, filmMs: Long): List<Caption> {
        val (said, open) = all.filter { it.from < filmMs }.sortedBy { it.from }.partition { it.text.isNotEmpty() }
        return (said.mapIndexed { i, c -> c.copy(to = min(c.to, min(filmMs, said.getOrNull(i + 1)?.from ?: filmMs))) }.filter { it.to > it.from } + open.map { it.copy(to = min(it.to, filmMs)) }).sortedBy { it.from }
    }

    private fun split(text: String) = text.split(Regex("\\s+")).filter { it.isNotEmpty() }

    /** Words of a typed text, sharing the time by their length. */
    fun even(text: String, from: Long, to: Long): List<Word> {
        val words = split(text); val chars = words.sumOf { it.length + 1 }; var c = 0
        return words.map { w -> val a = from + (to - from) * c / chars; c += w.length + 1; Word(w, a, max(a + 1, from + (to - from) * c / chars)) }
    }

    private const val HOP = 20
    private fun levels(pcm: ShortArray): DoubleArray {
        val n = RATE * HOP / 1000
        return DoubleArray(pcm.size / n) { k -> var s = 0.0; for (i in k * n until (k + 1) * n) s += pcm[i].toDouble() * pcm[i]; sqrt(s / n) }
    }

    private fun gate(l: DoubleArray) = max(120.0, l.sorted()[(l.size * 0.95).toInt().coerceAtMost(l.size - 1)] * 0.1)

    /**
     * Recognisers let a word begin where the one before ended, even with a pause in between. This moves
     * the beginning to the end of that pause, so captions don't come early and cuts don't split them off.
     */
    fun afterPauses(words: List<Word>, pcm: ShortArray): List<Word> {
        val l = levels(pcm); if (l.isEmpty()) return words
        val gate = gate(l)
        return words.map { w ->
            val last = min(l.size - 1L, w.to / HOP - 3).toInt()
            var k = (w.from / HOP).toInt(); val near = k + 150 / HOP
            while (k <= near && k <= last && l[k] > gate) k++
            val a = k
            while (k <= last && l[k] <= gate) k++
            // the short silence inside a t or k is no pause; all quiet to the end: leave it alone
            if (a > near || k > last || (k - a) * HOP < 120) w else w.copy(from = max(w.from, k * HOP - 40L))
        }
    }

    /** Stretches in which somebody speaks, joined to portions that suit the recogniser. */
    fun phrases(pcm: ShortArray, joinUpTo: Long = 12_000): List<LongRange> {
        val l = levels(pcm); if (l.isEmpty()) return emptyList()
        val gate = gate(l)
        val end = l.size * HOP.toLong(); val raw = ArrayList<LongRange>()
        for (k in l.indices) if (l[k] > gate) {
            val a = max(0L, k * HOP - 120L); val b = min(end, (k + 1) * HOP + 160L); val last = raw.lastOrNull()
            if (last != null && a - last.last < 200) raw[raw.size - 1] = last.first..b else raw += a..b
        }
        val joined = ArrayList<LongRange>()
        for (r in raw) {
            val last = joined.lastOrNull()
            // a clear pause ends a portion: the recogniser tends to lose the words that follow one
            if (last != null && r.last - last.first <= joinUpTo && (r.first - last.last < 350 || last.last - last.first < 1500)) joined[joined.size - 1] = last.first..r.last else joined += r
        }
        // somebody who never pauses: cut at the quietest moment
        return joined.flatMap { r -> var a = r.first; val parts = ArrayList<LongRange>(); while (r.last - a > 20_000) { val c = Voice.pauseNear(pcm, a + 15_000, 3000); parts += a..c; a = c }; parts + listOf(a..r.last) }
    }

    /** Without word times: spreads words over the spoken stretches, long words get more time. */
    fun spread(text: String, pcm: ShortArray, range: LongRange = 0L..pcm.size * 1000L / RATE): List<Word> {
        val words = split(text); if (words.isEmpty()) return emptyList()
        val talk = phrases(pcm, 0).mapNotNull { r -> (max(r.first, range.first)..min(r.last, range.last)).takeIf { it.last > it.first } }.ifEmpty { listOf(range) }
        val total = talk.sumOf { it.last - it.first }.toDouble(); val chars = words.sumOf { it.length + 1 }
        fun at(share: Double, end: Boolean): Long {
            var left = share * total
            for (r in talk) {
                // a word doesn't begin in the last moment before a pause
                val n = r.last - r.first; val room = if (end || r === talk.last()) 0 else 150
                if (left < n - room || (end && left <= n + 0.5)) return r.first + left.toLong()
                left = max(0.0, left - n)
            }
            return talk.last().last
        }
        var c = 0
        return words.map { w -> val a = at(c.toDouble() / chars, false); c += w.length + 1; Word(w, a, max(a + 1, at(c.toDouble() / chars, true))) }
    }

    /** Applies a corrected text: untouched words keep their times, new ones share the gap in between. */
    fun correct(old: List<Word>, text: String, from: Long, to: Long): List<Word> {
        val new = split(text)
        if (old.isEmpty()) return even(text, from, to)
        fun same(a: String, b: String) = a.lowercase().filter { it.isLetterOrDigit() } == b.lowercase().filter { it.isLetterOrDigit() }
        val t = Array(old.size + 1) { IntArray(new.size + 1) }
        for (i in old.indices.reversed()) for (j in new.indices.reversed()) t[i][j] = if (same(old[i].text, new[j])) t[i + 1][j + 1] + 1 else max(t[i + 1][j], t[i][j + 1])
        val out = ArrayList<Word>(); var i = 0; var j = 0; var i0 = 0; var j0 = 0
        fun gap() {
            if (j > j0) out += even(new.subList(j0, j).joinToString(" "), if (i > i0) old[i0].from else out.lastOrNull()?.to ?: from, if (i > i0) old[i - 1].to else old.getOrNull(i)?.from ?: max(to, out.lastOrNull()?.to ?: from))
        }
        while (i < old.size && j < new.size) {
            if (same(old[i].text, new[j])) { gap(); out += old[i].copy(text = new[j]); i++; j++; i0 = i; j0 = j } else if (t[i + 1][j] >= t[i][j + 1]) i++ else j++
        }
        i = old.size; j = new.size; gap()
        return out
    }
}
