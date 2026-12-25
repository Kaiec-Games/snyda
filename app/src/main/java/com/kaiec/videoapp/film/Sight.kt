package com.kaiec.videoapp.film

import kotlin.math.abs

/** A small picture in grey, 0..255, and its colours in a few areas ([tint], blue and red difference around 0). */
class Grey(val w: Int, val h: Int, val y: IntArray, val tint: IntArray = IntArray(TINTS))
/** Two by two areas, two differences each. */
const val TINTS = 8

/**
 * What a picture looks like at a moment of a clip: [sharp] and [light] from 0 to 1, [speed] of the camera in picture
 * widths a second, and [sign], a tiny version by which similar pictures are found.
 */
class Glance(val ms: Long, val sharp: Float, val light: Float, val speed: Float, val sign: ByteArray) {
    /** How good it is to look at, 0..1. */
    val quality: Float get() {
        val clear = ((sharp - 0.32f) / 0.25f).coerceIn(0f, 1f); val steady = 1 - ((speed - 0.35f) / 0.8f).coerceIn(0f, 1f)
        return light * (0.3f + 0.7f * clear) * (0.2f + 0.8f * steady)
    }
    /** 0 = the same picture. From about [SAME] on there is something else to see. */
    fun differs(o: Glance): Float = sign.indices.sumOf { abs(sign[it] - o.sign[it]) }.toFloat() / sign.size

    companion object { const val SAME = 14f }
}

/** Measures pictures. Free of Android. */
object Sight {
    /** Width of the pictures that are measured, or the longer side. */
    const val SIDE = 320
    private const val GRID = 8

    fun glance(ms: Long, p: Grey, speed: Float = 0f) = Glance(ms, sharp(p), light(p), speed, sign(p))

    /**
     * Compares how steep the strongest edges are with how high they are, so contrast doesn't matter. Up to 1, from about 0.6
     * on a picture is sharp. A moving camera blurs in one direction only, therefore both are measured.
     */
    fun sharp(p: Grey): Float {
        val y = p.y; val w = p.w
        fun strongest(d: Int, down: Boolean): Int {
            val count = IntArray(256); val o = if (down) d * w else d; val rows = if (down) p.h - d else p.h; val cols = if (down) w else w - d
            for (r in 0 until rows) for (i in r * w until r * w + cols) count[abs(y[i + o] - y[i])]++
            // over the longer distance each edge is seen that much more often
            var left = rows * cols * d / 200; for (v in 255 downTo 0) { left -= count[v]; if (left <= 0) return v }
            return 0
        }
        // hardly anything to see at all: fog, a finger, the inside of a pocket
        return listOf(false, true).mapNotNull { down -> strongest(4, down).takeIf { it >= 10 }?.let { strongest(1, down).toFloat() / it } }.minOrNull() ?: 0f
    }

    /** Falls when a picture is mostly black or burnt out. */
    fun light(p: Grey): Float {
        val dark = p.y.count { it < 24 } / p.y.size.toFloat(); val burnt = p.y.count { it > 250 } / p.y.size.toFloat(); val mean = p.y.average().toFloat()
        return (minOf(1f, (mean - 12) / 45) * (1 - ((dark - 0.5f) / 0.5f).coerceIn(0f, 1f)) * (1 - ((burnt - 0.2f) / 0.5f).coerceIn(0f, 1f))).coerceIn(0f, 1f)
    }

    /** By which part of the width the whole picture has moved from [a] to [b]. Sums of columns and rows are enough for that. */
    fun shift(a: Grey, b: Grey): Float {
        fun columns(p: Grey) = FloatArray(p.w) { x -> var s = 0; for (r in 0 until p.h) s += p.y[r * p.w + x]; s.toFloat() / p.h }
        fun rows(p: Grey) = FloatArray(p.h) { r -> var s = 0; for (x in 0 until p.w) s += p.y[r * p.w + x]; s.toFloat() / p.w }
        fun by(a: FloatArray, b: FloatArray): Float {
            val reach = a.size / 5
            fun off(d: Int): Float { var s = 0f; var n = 0; for (i in maxOf(0, -d) until minOf(a.size, a.size - d)) { s += abs(a[i] - b[i + d]); n++ }; return s / n }
            val all = FloatArray(2 * reach + 1) { off(it - reach) }; val best = all.indices.minBy { all[it] + abs(it - reach) * 0.002f }
            // someone walking through the picture isn't the camera: only believe what fits well
            if (all[best] > 0.5f * all[reach]) return 0f
            if (best == 0 || best == all.size - 1) return (best - reach).toFloat()
            val l = all[best - 1]; val r = all[best + 1]; val m = all[best]; val bend = l - 2 * m + r
            return best - reach + if (bend > 0) (l - r) / (2 * bend) else 0f
        }
        val x = by(columns(a), columns(b)); val y = by(rows(a), rows(b))
        return kotlin.math.sqrt(x * x + y * y) / maxOf(a.w, a.h)
    }

    /** Eight by eight areas of grey, without the overall brightness, and the colours. */
    fun sign(p: Grey): ByteArray {
        val sum = LongArray(GRID * GRID); val n = IntArray(GRID * GRID)
        for (r in 0 until p.h) for (x in 0 until p.w) { val i = r * GRID / p.h * GRID + x * GRID / p.w; sum[i] += p.y[r * p.w + x].toLong(); n[i]++ }
        val mean = p.y.average()
        return ByteArray(GRID * GRID + TINTS * 2) { i -> (if (i < sum.size) sum[i].toDouble() / maxOf(1, n[i]) - mean else p.tint[(i - sum.size) / 2].toDouble()).toInt().coerceIn(-127, 127).toByte() }
    }
}
