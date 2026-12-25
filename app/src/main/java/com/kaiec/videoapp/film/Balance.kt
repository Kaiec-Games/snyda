package com.kaiec.videoapp.film

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Makes clips equally loud and the music step back where one can be heard. Knows nothing but levels in decibels, one
 * for every [STEP] ms, which [Loudness] reads from the clips.
 */
object Balance {
    const val STEP = 100
    /** Resolution of [room] in ms. */
    const val GRID = 10
    /** How far the music steps back for a clip that is clearly heard. */
    const val BACK = 0.25f

    /** How loud a clip should be, and what counts as loud enough to be heard at all. */
    private const val TARGET = -18f
    private const val NOTHING = -45f
    private const val CLEAR = -30f
    private const val MOST = 12f

    /** The music goes down before a clip begins, and comes back slowly after it. */
    private const val DOWN = 350L
    private const val UP = 800L
    /** It doesn't come back for less than this. */
    private const val SHORT = 2000L

    /** [db] is the level of what can be heard, without the pauses; [top] what only few moments exceed. */
    class Heard(val db: Float, val top: Float) {
        /** 0 = as good as silent, 1 = clearly heard. Little is made of what is hardly there: it is mostly noise. */
        val presence get() = ((db - NOTHING) / (CLEAR - NOTHING)).coerceIn(0f, 1f)
        /** Quiet clips are raised only as far as their loudest moments allow. */
        val gain: Float get() {
            val want = (TARGET - db).coerceIn(-MOST, MOST)
            return 10f.pow((if (want > 0) minOf(want * presence, maxOf(0f, -top)) else want) / 20)
        }
    }

    /** From levels and peaks in dB; null if there is nothing to hear. */
    fun judge(levels: List<Byte>, peaks: List<Byte>): Heard? {
        fun mean(l: List<Byte>) = 10 * log10(l.sumOf { 10.0.pow(it / 10.0) } / l.size).toFloat()
        val some = levels.filter { it > -55 }; if (some.isEmpty()) return null
        // pauses don't make a clip quieter
        val db = mean(some.filter { it >= mean(some) - 10 })
        if (db <= NOTHING) return null
        return Heard(db, peaks.sorted()[(peaks.size * 95 / 100).coerceAtMost(peaks.size - 1)].toFloat())
    }

    /** A card in film time, and how loud the music may be there. */
    class Card(val from: Long, val to: Long, val music: Float)

    /** The volume of the music all through the film, every [GRID] ms. The cards follow each other. */
    fun room(cards: List<Card>, durationMs: Long): FloatArray {
        val out = FloatArray((durationMs / GRID).toInt() + 2) { 1f }
        val loud = cards.filter { it.music < 1f }
        // up and down again for a single photo would only be restless
        val short = loud.zipWithNext().filter { (a, b) -> b.from - a.to in 1 until SHORT }.map { (a, b) -> Card(a.to, b.from, maxOf(a.music, b.music)) }
        for (c in loud + short) for (i in ((c.from - DOWN) / GRID).toInt().coerceAtLeast(0)..((c.to + UP) / GRID).toInt().coerceAtMost(out.size - 1)) {
            val t = i * GRID.toLong()
            val away = if (t < c.from) (c.from - t) / DOWN.toFloat() else if (t > c.to) (t - c.to) / UP.toFloat() else 0f
            out[i] = minOf(out[i], c.music + (1 - c.music) * (1 - cos(PI.toFloat() * away.coerceAtMost(1f))) / 2)
        }
        return out
    }

    /** Collects the levels of [steps] pieces of [STEP] ms from [fromMs] on. */
    class Meter(private val fromMs: Long, private val steps: Int) {
        private val sum = DoubleArray(steps); private val count = IntArray(steps); private val top = FloatArray(steps)
        private var slow = 0f

        /** Interleaved samples that begin at [us]. */
        fun add(us: Long, s: ShortArray, frames: Int, channels: Int, rate: Int) {
            val first = us * rate / 1_000_000 - fromMs * rate / 1000; val per = rate * STEP / 1000
            // wind and rumble are hardly heard, but would make a clip look loud
            val a = (2 * PI * 150 / rate).toFloat().let { it / (1 + it) }; var low = slow
            for (i in 0 until frames) {
                var x = 0f; var p = 0f
                for (k in 0 until channels) { val v = s[i * channels + k] / 32768f; x += v; p = maxOf(p, abs(v)) }
                x /= channels; low += a * (x - low); val at = first + i; if (at < 0) continue
                val n = (at / per).toInt(); if (n >= steps) break
                val h = x - low; sum[n] += (h * h).toDouble(); count[n]++; top[n] = maxOf(top[n], p)
            }
            slow = low
        }

        private fun db(x: Double) = if (x <= 0) -127 else (20 * log10(x)).roundToInt().coerceIn(-127, 0).toByte()
        val levels get() = ByteArray(steps) { db(if (count[it] == 0) 0.0 else sqrt(sum[it] / count[it])).toByte() }
        val peaks get() = ByteArray(steps) { db(top[it].toDouble()).toByte() }
    }
}
