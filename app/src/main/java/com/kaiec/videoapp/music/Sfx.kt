package com.kaiec.videoapp.music

import androidx.annotation.StringRes
import com.kaiec.videoapp.R
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.tanh
import kotlin.random.Random

private const val TAU = 2 * PI

/** Noises that go with effects. All computed, like the music; [gain] = loudness beside it. [loop] = goes on as long as what it belongs to, [lead] = ends when that appears. */
enum class Sound(@StringRes val label: Int, val gain: Float, internal val seconds: Double, val loop: Boolean = false, val lead: Boolean = false) {
    WHOOSH(R.string.snd_whoosh, 0.6f, 0.6), SWISH(R.string.snd_swish, 0.45f, 0.26), POP(R.string.snd_pop, 0.55f, 0.16), CLICK(R.string.snd_click, 0.4f, 0.05),
    ZAP(R.string.snd_zap, 0.4f, 0.42), LASER(R.string.snd_laser, 0.35f, 0.34), TICK(R.string.snd_tick, 0.32f, 0.05), KEYS(R.string.snd_keys, 0.38f, 0.08),
    DING(R.string.snd_ding, 0.4f, 1.8), SPARKLE(R.string.snd_sparkle, 0.35f, 1.4), BOOM(R.string.snd_boom, 0.8f, 1.7), SHUTTER(R.string.snd_shutter, 0.45f, 0.22),
    IMPACT(R.string.snd_impact, 0.8f, 2.4), RISER(R.string.snd_riser, 0.5f, 2.0, lead = true), GLITCH(R.string.snd_glitch, 0.35f, 0.42), PROJECTOR(R.string.snd_projector, 0.22f, 1.0, loop = true);

    val ms get() = (seconds * 1000).toLong()

    /** Peak 1, computed once. */
    private val made = lazy {
        Bus((seconds * RATE).toInt()).also { b ->
            Noises(b, Random(ordinal * 31 + 7)).make(this)
            val peak = max(b.l.maxOf { abs(it) }, b.r.maxOf { abs(it) }).coerceAtLeast(1e-6f); val fade = 200
            for (i in 0 until b.size) { val g = (if (loop) 1f else min(1f, (b.size - 1 - i) / fade.toFloat())) / peak; b.l[i] *= g; b.r[i] *= g }
        }
    }
    internal val wave: Bus by made
    val ready get() = made.isInitialized()
    fun prepare() { wave }
}

/** A noise at a moment of the film; [ms] = how long one that repeats goes on. */
data class Hit(val sound: Sound, val at: Long, val gain: Float = 1f, val ms: Long = 0) {
    /** Adds the part that falls into [start] .. start + n (samples). */
    fun mix(l: FloatArray, r: FloatArray, start: Int, n: Int) {
        val w = sound.wave; val from = (at * RATE / 1000).toInt(); val g = gain * sound.gain
        if (sound.loop) {
            val len = (ms * RATE / 1000).toInt(); val fade = RATE / 8f
            for (i in max(0, start - from) until min(len, start + n - from)) { val k = g * min(1f, min(i, len - i) / fade); l[from + i - start] += w.l[i % w.size] * k; r[from + i - start] += w.r[i % w.size] * k }
            return
        }
        for (i in max(0, start - from) until min(w.size, start + n - from)) { l[from + i - start] += w.l[i] * g; r[from + i - start] += w.r[i] * g }
    }
}

private class Noises(val b: Bus, val rnd: Random) {
    private fun noise() = rnd.nextDouble(-1.0, 1.0)
    private inline fun each(f: (i: Int, t: Double, x: Double) -> Unit) { for (i in 0 until b.size) f(i, i.toDouble() / RATE, i.toDouble() / b.size) }

    fun make(s: Sound) = when (s) {
        Sound.WHOOSH -> air(260.0, 3200.0, 0.55)
        Sound.SWISH -> air(1500.0, 7000.0, 0.4)
        Sound.POP -> { var ph = 0.0; each { i, t, _ -> ph += TAU * (320 + 900 * (1 - exp(-t * 38))) / RATE; b.add(i, sin(ph) * exp(-t * 32) * min(1.0, t / 0.002)) } }
        Sound.CLICK -> each { i, t, _ -> b.add(i, (noise() * exp(-t * 900) + sin(TAU * 2100 * t) * exp(-t * 260) * 0.6)) }
        // electricity: a falling buzz, torn up by noise
        Sound.ZAP -> { var ph = 0.0; var hold = 0.0; val f = Svf(1.5); each { i, t, x ->
            if (i % 180 == 0) hold = rnd.nextDouble()
            ph += (110 + 2600 * exp(-t * 13) + 260 * hold) / RATE
            f.run((ph % 1.0 * 2 - 1) * (0.5 + 0.5 * hold) + noise() * 0.5 * hold, 900 + 5200 * (1 - x))
            b.add(i, tanh(f.low * 1.8) * (1 - x).pow(1.4) * min(1.0, t / 0.002), 0.5 * (hold - 0.5))
        } }
        Sound.LASER -> { var ph = 0.0; each { i, t, x -> ph += TAU * (180 + 2300 * exp(-t * 11)) / RATE; b.add(i, tanh(sin(ph) * 2.5) * (1 - x) * min(1.0, t / 0.003), 0.4 * (x - 0.5)) } }
        Sound.TICK -> each { i, t, _ -> b.add(i, sin(TAU * 1900 * t) * exp(-t * 190) + noise() * exp(-t * 1500) * 0.5) }
        Sound.KEYS -> { val f = Svf(1.6); each { i, t, _ -> f.run(noise(), 2600.0); b.add(i, f.band * (exp(-t * 170) + 0.5 * exp(-abs(t - 0.035) * 500)) + sin(TAU * 170 * t) * exp(-t * 80) * 0.5) } }
        Sound.DING -> each { i, t, _ -> var v = 0.0; for ((r, g, d) in listOf(Triple(1.0, 1.0, 2.6), Triple(2.76, 0.45, 5.0), Triple(5.4, 0.2, 9.0))) v += g * sin(TAU * 1318.5 * r * t) * exp(-t * d); b.add(i, v * min(1.0, t / 0.0015)) }
        Sound.SPARKLE -> { val scale = listOf(0, 2, 4, 7, 9, 12, 14, 16, 19, 21, 24); repeat(14) { k ->
            val from = (k * 0.055 * RATE).toInt() + rnd.nextInt(RATE / 60); val f = hz(84 + scale[(k * 0.75).toInt().coerceAtMost(10)] + (if (rnd.nextInt(4) == 0) 5 else 0)); val pan = rnd.nextDouble(-0.8, 0.8); val g = 1 - k * 0.045
            for (i in 0 until min(RATE / 2, b.size - from)) { val t = i.toDouble() / RATE; b.add(from + i, (sin(TAU * f * t) + 0.3 * sin(TAU * f * 2.76 * t)) * exp(-t * 11) * g * min(1.0, t / 0.001), pan) }
        } }
        Sound.BOOM -> { var ph = 0.0; val f = Svf(); each { i, t, _ ->
            ph += TAU * (36 + 95 * exp(-t * 14)) / RATE; f.run(noise(), 160 + 2400 * exp(-t * 16))
            b.add(i, tanh((sin(ph) * exp(-t * 2.6) + f.low * exp(-t * 7) * 0.8) * 1.6), 0.0)
        } }
        // a blow on something huge: crack, sub, and a room full of metal
        Sound.IMPACT -> { var ph = 0.0; val f = Svf(); val g = Svf(0.9); each { i, t, _ ->
            ph += TAU * (30 + 70 * exp(-t * 9)) / RATE; val n = noise(); f.run(n, 300 + 7000 * exp(-t * 22)); g.run(noise(), 900 * exp(-t * 1.4) + 120)
            var metal = 0.0; for ((k, r) in listOf(1.0, 1.47, 2.09, 2.56, 3.39).withIndex()) metal += sin(TAU * 93 * r * t + k) * exp(-t * (2.2 + k * 0.7))
            b.add(i, tanh((sin(ph) * exp(-t * 1.9) * 1.1 + f.low * exp(-t * 11) + g.low * exp(-t * 2.4) * 0.5 + metal * 0.16) * 1.7) * min(1.0, (b.size - i) / 20000.0), 0.25 * sin(TAU * 0.7 * t))
        } }
        // tension: everything climbs, faster and faster, and stops short
        Sound.RISER -> { val f = Svf(2.2); var p1 = 0.0; var p2 = 0.0; var beat = 0.0; each { i, _, x ->
            val up = x * x; val hz = 110 * 2.0.pow(up * 3); p1 += hz / RATE; p2 += hz * 1.507 / RATE; beat += (4 + 22 * up) / RATE
            f.run(noise() * 0.7 + (p1 % 1.0 - 0.5) * 0.5 + (p2 % 1.0 - 0.5) * 0.35, 260 + 8200 * up)
            b.add(i, (f.band * 0.8 + f.low * 0.35) * (0.04 + 0.96 * up) * (0.72 + 0.28 * sin(TAU * beat)), 0.5 * sin(TAU * beat / 4) * x)
        } }
        // scraps of tone, noise and nothing, coarse as if bits were missing
        Sound.GLITCH -> { var kind = 0; var hz = 0.0; var pan = 0.0; var hold = 0.0; var len = 0; var k = 0; each { i, t, x ->
            if (k >= len) { k = 0; len = RATE / 1000 * (8 + rnd.nextInt(38)); kind = if (i == 0) 1 else rnd.nextInt(5); hz = 90 * 2.0.pow(rnd.nextDouble() * 5); pan = rnd.nextDouble(-0.7, 0.7) }
            if (k % 7 == 0) hold = when (kind) { 0 -> 0.0; 1 -> noise() * 0.8; 2, 3 -> if (sin(TAU * hz * t) > 0) 0.6 else -0.6; else -> if (sin(TAU * hz * t) * sin(TAU * 31 * t) > 0) 0.7 else 0.0 }
            k++; b.add(i, hold * (1 - x * 0.5), pan)
        } }
        // 24 pictures a second pulled through a gate, over a small motor. The second lap makes the noise join up.
        Sound.PROJECTOR -> { val n = DoubleArray(b.size) { noise() }; val f = Svf(1.4); val g = Svf(0.8); repeat(2) { lap -> each { i, t, _ ->
            f.run(n[i], 2300.0); g.run(n[(i + 9000) % b.size], 420.0); val frame = (t * 24).toInt(); val c = t - frame / 24.0
            val tick = exp(-c * 210) * (0.75 + 0.25 * (frame * 7 % 5) / 4) + 0.45 * exp(-abs(c - 0.017) * 420)
            if (lap == 1) b.add(i, f.band * tick * 1.5 + g.low * 0.22 + (sin(TAU * 100 * t) + 0.5 * sin(TAU * 200 * t)) * 0.05 + sin(TAU * 190 * c) * exp(-c * 120) * 0.35)
        } } }
        // mirror up, mirror down
        Sound.SHUTTER -> { val f = Svf(1.2); each { i, t, _ -> f.run(noise(), 3400.0); var v = 0.0; for (at in listOf(0.0, 0.085, 0.1)) if (t >= at) v += exp(-(t - at) * 130); b.add(i, f.band * v + sin(TAU * 240 * t) * exp(-t * 90) * 0.3) } }
    }

    /** Something flies past: noise whose pitch rises and falls while it crosses from left to right. */
    private fun air(low: Double, high: Double, peak: Double) {
        val f = Svf(1.8); val g = Svf(0.8)
        each { i, _, x ->
            val e = if (x < peak) (x / peak).pow(2.2) else ((1 - x) / (1 - peak)).pow(1.6)
            val n = noise(); f.run(n, low + (high - low) * e); g.run(n, low * 1.5)
            b.add(i, (f.band + g.low * 0.35) * e, -0.7 + 1.4 * x)
        }
    }
}
