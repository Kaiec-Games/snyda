package com.kaiec.videoapp.music

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin as exactSin
import kotlin.math.tan
import kotlin.math.tanh
import kotlin.random.Random

const val RATE = 44100
private const val TAU = 2 * PI

private val SINE = FloatArray(4097) { exactSin(it * TAU / 4096).toFloat() }

/** Table sine with interpolation; the synth spends most of its time here. */
private fun sin(x: Double): Double {
    var p = x * (4096 / TAU)
    val f = kotlin.math.floor(p); p -= f
    val i = (f.toLong() and 4095).toInt()
    return SINE[i] + (SINE[i + 1] - SINE[i]) * p
}

fun hz(midi: Int): Double = 440.0 * 2.0.pow((midi - 69) / 12.0)

/** Stereo buffer that instruments add into. It can be a window that moves through a longer piece ending at [end]. */
class Bus(val size: Int, val end: Int = size) {
    val l = FloatArray(size)
    val r = FloatArray(size)
    /** Position of the first sample in the piece. */
    var start = 0
        private set

    /** Moves the window on by [n] samples. */
    fun advance(n: Int) {
        for (a in listOf(l, r)) { a.copyInto(a, 0, n, size); a.fill(0f, size - n, size) }
        start += n
    }

    fun add(i: Int, v: Double, pan: Double = 0.0) {
        if (i !in 0 until size) return
        l[i] += (v * min(1.0, 1 - pan)).toFloat()
        r[i] += (v * min(1.0, 1 + pan)).toFloat()
    }
}

/** Two-pole state variable filter (TPT form, stable at any cutoff). */
class Svf(q: Double = 0.7) {
    private var a = 0.0
    private var b = 0.0
    var low = 0.0; var band = 0.0; var high = 0.0
    private val k = 1 / q
    private var at = -1.0; private var g = 0.0; private var h = 0.0
    fun run(x: Double, cutoff: Double) {
        // the tangent takes longer than everything else here
        if (cutoff != at) { at = cutoff; g = tan(PI * cutoff.coerceIn(20.0, 18000.0) / RATE); h = 1 / (1 + g * (g + k)) }
        band = h * (a + g * (x - b))
        low = b + g * band
        high = x - k * band - low
        a = 2 * band - a
        b = 2 * low - b
    }
}

/** Naive saw with polyBLEP correction, so high notes don't alias harshly. */
private class Saw(freq: Double, var phase: Double) {
    private val dt = freq / RATE
    fun next(): Double {
        phase += dt
        if (phase >= 1) phase -= 1
        var v = 2 * phase - 1
        if (phase < dt) { val t = phase / dt; v -= t + t - t * t - 1 }
        else if (phase > 1 - dt) { val t = (phase - 1) / dt; v -= t * t + t + t + 1 }
        return v
    }
}

private fun adsr(t: Double, len: Double, a: Double, d: Double, s: Double, r: Double): Double = when {
    t < a -> t / a
    t < len -> s + (1 - s) * exp(-(t - a) / d)
    else -> (s + (1 - s) * exp(-(len - a) / d)) * exp(-(t - len) / r)
}

/** All instruments: start sample, note, length in seconds, gain. Purely synthetic, no samples. */
private class Voices(seed: Int) {
    private val rnd = Random(seed)

    fun pad(b: Bus, at: Int, note: Int, len: Double, gain: Double, bright: Double = 1400.0) {
        val voices = listOf(-0.09, 0.0, 0.08).map { d -> Saw(hz(note) * 2.0.pow(d / 12), rnd.nextDouble()) }
        val fl = Svf(); val fr = Svf()
        val n = ((len + 1.2) * RATE).toInt(); var cut = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            val e = adsr(t, len, 0.35, 2.0, 0.8, 0.35) * gain
            val s0 = voices[0].next(); val s1 = voices[1].next(); val s2 = voices[2].next()
            if (i % 16 == 0) cut = bright * (0.75 + 0.25 * sin(TAU * 0.13 * t + note))
            fl.run(s0 + s1 * 0.7, cut); fr.run(s2 + s1 * 0.7, cut)
            if (at + i < b.size) { b.l[at + i] += (fl.low * e).toFloat(); b.r[at + i] += (fr.low * e).toFloat() }
        }
    }

    /** FM electric piano. */
    fun keys(b: Bus, at: Int, note: Int, len: Double, gain: Double, pan: Double = 0.0) {
        val f = hz(note); val n = ((len + 0.8) * RATE).toInt()
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            val e = adsr(t, len, 0.004, 0.9, 0.12, 0.18)
            val tine = sin(TAU * f * 14 * t) * exp(-t * 18) * 0.25
            val mod = sin(TAU * f * t) * (0.9 * exp(-t * 3.5) + 0.15)
            val trem = 1 + 0.12 * sin(TAU * 4.6 * t)
            b.add(at + i, (sin(TAU * f * 1.001 * t + mod + tine) + 0.35 * sin(TAU * f * 0.999 * t)) * e * gain * trem, pan)
        }
    }

    /** Soft felt piano: decaying partials, high ones die first. */
    fun piano(b: Bus, at: Int, note: Int, len: Double, gain: Double, pan: Double = 0.0) {
        val f = hz(note); val n = ((len + 1.6) * RATE).toInt()
        val amps = doubleArrayOf(1.0, 0.42, 0.2, 0.1, 0.05)
        val turn = DoubleArray(amps.size) { p -> val k = p + 1; TAU * f * k * (1 + 0.0003 * k * k) }
        val fall = DoubleArray(amps.size) { p -> exp(-(1.1 + 0.9 * p) * (f / 330).pow(0.4) / RATE) }
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            var v = 0.0
            for (p in amps.indices) { v += amps[p] * sin(turn[p] * t); amps[p] *= fall[p] }
            val rel = if (t > len) exp(-(t - len) / 0.3) else 1.0
            b.add(at + i, v * min(1.0, t / 0.006) * rel * gain, pan)
        }
    }

    /** Karplus-Strong plucked string. */
    fun pluck(b: Bus, at: Int, note: Int, len: Double, gain: Double, pan: Double = 0.0, damp: Double = 0.5) {
        // loop delay = ring + damping filter + fractional all-pass, otherwise high notes are out of tune
        val period = RATE / hz(note) - damp * 0.5
        val p = max(2, (period - 0.2).toInt()); val ring = DoubleArray(p)
        val frac = period - p; val ap = (1 - frac) / (1 + frac); var apX = 0.0; var apY = 0.0
        var lp = 0.0
        for (i in ring.indices) { lp += (rnd.nextDouble(-1.0, 1.0) - lp) * 0.55; ring[i] = lp }
        val n = ((len + 0.5) * RATE).toInt(); var k = 0; var prev = 0.0
        for (i in 0 until n) {
            val cur = ring[k]
            val x = (cur * (1 - damp * 0.5) + prev * damp * 0.5) * 0.9965
            apY = ap * (x - apY) + apX; apX = x
            ring[k] = apY
            prev = cur; k = (k + 1) % p
            val rel = if (i > len * RATE) exp(-(i - len * RATE) / (0.12 * RATE)) else 1.0
            b.add(at + i, cur * gain * 1.6 * rel, pan)
        }
    }

    fun bass(b: Bus, at: Int, note: Int, len: Double, gain: Double, cutoff: Double = 420.0) {
        val f = hz(note); val saw = Saw(f, 0.0); val flt = Svf(1.0)
        val n = ((len + 0.12) * RATE).toInt()
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            val e = adsr(t, len, 0.006, 0.4, 0.65, 0.04)
            flt.run(saw.next() * 0.5, cutoff * (1 + 1.6 * exp(-t * 14)))
            b.add(at + i, tanh((sin(TAU * f * t) * 0.8 + flt.low) * 1.2) * e * gain)
        }
    }

    /** Pulse wave for the chip style. */
    fun chip(b: Bus, at: Int, note: Int, len: Double, gain: Double, duty: Double = 0.25, pan: Double = 0.0) {
        val f = hz(note); val s1 = Saw(f, 0.0); val s2 = Saw(f, duty); val n = ((len + 0.04) * RATE).toInt()
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            b.add(at + i, (s1.next() - s2.next()) * 0.5 * adsr(t, len, 0.002, 0.18, 0.45, 0.015) * gain, pan)
        }
    }

    /** Struck bars and bells: a few partials that don't fit a string, each dying at its own speed. */
    fun mallet(b: Bus, at: Int, note: Int, gain: Double, kind: Mallet) {
        val f = hz(note); val n = (kind.seconds * RATE).toInt()
        for (i in 0 until n) {
            val t = i.toDouble() / RATE; var v = 0.0
            for (p in kind.partials) if (f * p.ratio < 16000) v += p.gain * sin(TAU * f * p.ratio * t) * exp(-t * p.decay)
            val knock = if (kind == Mallet.MARIMBA) rnd.nextDouble(-1.0, 1.0) * exp(-t * 400) * 0.12 else 0.0
            val trem = if (kind == Mallet.VIBES) 1 + 0.25 * sin(TAU * 5.2 * t) else 1.0
            b.add(at + i, (v * trem + knock) * min(1.0, t / 0.002) * min(1.0, (n - i) / 900.0) * gain)
        }
    }

    /** Breath and a few harmonics; the vibrato comes in late, like with a player. */
    fun flute(b: Bus, at: Int, note: Int, len: Double, gain: Double) {
        val f = hz(note); val air = Svf(3.0); var ph = 0.0; val n = ((len + 0.25) * RATE).toInt()
        for (i in 0 until n) {
            val t = i.toDouble() / RATE; val e = adsr(t, len, 0.06, 0.5, 0.85, 0.07)
            ph += TAU * f * (1 + 0.006 * min(1.0, t / 0.5) * sin(TAU * 5.1 * t)) / RATE
            air.run(rnd.nextDouble(-1.0, 1.0), min(f * 2, 9000.0))
            b.add(at + i, (sin(ph) + 0.22 * sin(2 * ph) + 0.09 * sin(3 * ph) + air.band * (0.05 + 0.25 * exp(-t * 30))) * e * gain)
        }
    }

    /** Detuned saws through a filter that opens with the note. [attack] short = stabs and bows, long = swells. */
    fun ensemble(b: Bus, at: Int, note: Int, len: Double, gain: Double, attack: Double, bright: Double, wide: Double) {
        val saws = listOf(-1.0, -0.55, -0.2, 0.25, 0.6, 1.0).map { Saw(hz(note) * 2.0.pow(it * wide / 12), rnd.nextDouble()) }; val v = DoubleArray(saws.size)
        val fl = Svf(); val fr = Svf(); val n = ((len + 0.5) * RATE).toInt(); var cut = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / RATE; val e = adsr(t, len, attack, 0.6, 0.75, 0.12)
            for (k in v.indices) v[k] = saws[k].next(); if (i % 16 == 0) cut = min(300 + bright * (0.35 + 0.65 * e), 16000.0)
            fl.run((v[0] + v[2] + v[4] + v[3] * 0.5) * 0.4, cut); fr.run((v[1] + v[3] + v[5] + v[2] * 0.5) * 0.4, cut)
            if (at + i < b.size) { b.l[at + i] += (fl.low * e * gain).toFloat(); b.r[at + i] += (fr.low * e * gain).toFloat() }
        }
    }

    /** Drawbar organ with a slow rotary speaker. */
    fun organ(b: Bus, at: Int, note: Int, len: Double, gain: Double) {
        val f = hz(note); val n = ((len + 0.06) * RATE).toInt()
        val bars = listOf(0.5 to 0.5, 1.0 to 0.8, 1.5 to 0.35, 2.0 to 0.4, 3.0 to 0.18, 4.0 to 0.15)
        for (i in 0 until n) {
            val t = i.toDouble() / RATE; val spin = sin(TAU * 6.1 * t); var v = 0.0
            for ((k, a) in bars) v += a * sin(TAU * f * k * t + 0.15 * k * spin)
            b.add(at + i, (v + rnd.nextDouble(-1.0, 1.0) * exp(-t * 700) * 0.3) * adsr(t, len, 0.004, 1.0, 1.0, 0.012) * (1 + 0.15 * spin) * gain * 0.6, 0.35 * spin)
        }
    }

    /** Voices singing "ah": saws through the resonances of a mouth. */
    fun choir(b: Bus, at: Int, note: Int, len: Double, gain: Double) {
        val saws = listOf(-0.12, 0.0, 0.11).map { Saw(hz(note) * 2.0.pow(it / 12), rnd.nextDouble()) }
        val mouth = listOf(Triple(700.0, 1.0, Svf(6.0)), Triple(1150.0, 0.6, Svf(7.0)), Triple(2700.0, 0.25, Svf(8.0)))
        val n = ((len + 1.0) * RATE).toInt(); val lows = Svf()
        for (i in 0 until n) {
            val t = i.toDouble() / RATE; val x = saws.sumOf { it.next() } * 0.33
            lows.run(x, 500.0); var v = lows.low * 0.5
            for ((f, a, s) in mouth) { s.run(x, f); v += s.band * a * 0.5 }
            b.add(at + i, v * adsr(t, len, 0.4, 2.0, 0.85, 0.3) * (1 + 0.1 * sin(TAU * 4.8 * t)) * gain, 0.3 * sin(TAU * 0.2 * t + note))
        }
    }

    /** Long, round bass drum tone that carries the tune of a trap beat. */
    fun sub(b: Bus, at: Int, note: Int, len: Double, gain: Double) {
        val f = hz(note); val n = ((len + 0.15) * RATE).toInt(); var ph = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            ph += TAU * f * (1 + 1.8 * exp(-t * 45)) / RATE
            b.add(at + i, tanh(sin(ph) * 2.2) * exp(-t * 1.3) * adsr(t, len, 0.003, 1.0, 1.0, 0.03) * gain)
        }
    }

    /** Saw with a whistling filter that snaps shut. */
    fun acid(b: Bus, at: Int, note: Int, len: Double, gain: Double, open: Double) {
        val saw = Saw(hz(note), 0.0); val f = Svf(5.0); val n = ((len + 0.05) * RATE).toInt()
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            f.run(saw.next() * 0.6, 260 + open * exp(-t * 11))
            b.add(at + i, tanh(f.low * 1.6) * adsr(t, len, 0.003, 0.3, 0.6, 0.02) * gain)
        }
    }

    fun shaker(b: Bus, at: Int, gain: Double) {
        val f = Svf(1.4); val n = (0.1 * RATE).toInt()
        for (i in 0 until n) { val x = i.toDouble() / n; f.run(rnd.nextDouble(-1.0, 1.0), 6200.0); b.add(at + i, f.band * sin(Math.PI * x.pow(0.6)) * gain, -0.25) }
    }
    fun conga(b: Bus, at: Int, gain: Double, high: Boolean) {
        val n = (0.32 * RATE).toInt(); var ph = 0.0; val f = if (high) 330.0 else 215.0
        for (i in 0 until n) {
            val t = i.toDouble() / RATE; ph += TAU * f * (1 + 0.25 * exp(-t * 60)) / RATE
            b.add(at + i, (sin(ph) * exp(-t * 14) + 0.3 * sin(ph * 1.6) * exp(-t * 30) + rnd.nextDouble(-1.0, 1.0) * exp(-t * 260) * 0.35) * min(1.0, (n - i) / 400.0) * gain, if (high) 0.3 else 0.15)
        }
    }
    /** Click of a stick on the rim, the pulse of a bossa. */
    fun rim(b: Bus, at: Int, gain: Double) {
        val n = (0.08 * RATE).toInt()
        for (i in 0 until n) { val t = i.toDouble() / RATE; b.add(at + i, (sin(TAU * 1720 * t) * 0.6 + sin(TAU * 480 * t) * 0.5 + rnd.nextDouble(-1.0, 1.0) * exp(-t * 900)) * exp(-t * 70) * gain, -0.15) }
    }
    fun ride(b: Bus, at: Int, gain: Double) {
        val n = (0.9 * RATE).toInt(); val f = Svf(); val ring = listOf(3140.0, 4270.0, 5410.0, 6830.0, 8190.0)
        for (i in 0 until n) {
            val t = i.toDouble() / RATE; f.run(rnd.nextDouble(-1.0, 1.0), 7000.0)
            b.add(at + i, (ring.sumOf { sin(TAU * it * t) } * 0.09 + f.high * 0.3) * (exp(-t * 5) * 0.6 + exp(-t * 60) * 0.7) * min(1.0, (n - i) / 900.0) * gain, 0.25)
        }
    }

    fun kick(b: Bus, at: Int, gain: Double, soft: Boolean = false) {
        val n = (0.4 * RATE).toInt(); var ph = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            ph += TAU * (46 + (if (soft) 70 else 130) * exp(-t * 32)) / RATE
            val click = if (soft) 0.0 else rnd.nextDouble(-1.0, 1.0) * exp(-t * 500) * 0.25
            b.add(at + i, tanh((sin(ph) + click) * 1.4) * exp(-t * 9) * min(1.0, (n - i) / 400.0) * gain)
        }
    }

    fun snare(b: Bus, at: Int, gain: Double, soft: Boolean = false) {
        val f = Svf(); val n = (0.28 * RATE).toInt()
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            f.run(rnd.nextDouble(-1.0, 1.0), if (soft) 2200.0 else 3800.0)
            b.add(at + i, (f.band * exp(-t * (if (soft) 22 else 17)) * 1.1 + sin(TAU * 185 * t) * exp(-t * 28) * 0.5) * gain)
        }
    }

    fun clap(b: Bus, at: Int, gain: Double) {
        val f = Svf(1.2); val n = (0.25 * RATE).toInt()
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            val e = if (t < 0.03) exp(-(t % 0.01) * 260) else exp(-(t - 0.03) * 20)
            f.run(rnd.nextDouble(-1.0, 1.0), 1500.0)
            b.add(at + i, f.band * e * gain * 1.5)
        }
    }

    fun hat(b: Bus, at: Int, gain: Double, open: Boolean = false, pan: Double = 0.15) {
        val f = Svf(); val n = ((if (open) 0.3 else 0.07) * RATE).toInt()
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            f.run(rnd.nextDouble(-1.0, 1.0), 8000.0)
            b.add(at + i, f.high * exp(-t * (if (open) 14 else 65)) * gain, pan)
        }
    }

    /** A strap of little bells, shaken once: many high tones that never quite sound together. */
    fun sleigh(b: Bus, at: Int, gain: Double) {
        val n = (0.45 * RATE).toInt(); val f = Svf(1.2)
        repeat(14) { k ->
            val hz = rnd.nextDouble(3600.0, 9800.0); val late = (if (k < 6) rnd.nextDouble(0.006) else rnd.nextDouble(0.075)) * RATE; val loud = rnd.nextDouble(0.4, 1.0) / 14; val pan = rnd.nextDouble(-0.5, 0.5); val die = rnd.nextDouble(11.0, 24.0)
            for (i in late.toInt() until n) { val t = (i - late) / RATE; b.add(at + i, (sin(TAU * hz * t) + 0.4 * sin(TAU * hz * 1.51 * t)) * exp(-t * die) * loud * min(1.0, (n - i) / 900.0) * gain, pan) }
        }
        for (i in 0 until n) { val t = i.toDouble() / RATE; f.run(rnd.nextDouble(-1.0, 1.0), 8500.0); b.add(at + i, f.band * exp(-t * 26) * 0.1 * gain) }
    }

    /** Low, wide drum for the cinematic style. */
    fun tom(b: Bus, at: Int, gain: Double) {
        val n = (1.2 * RATE).toInt(); var ph = 0.0; val f = Svf()
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            ph += TAU * (52 + 45 * exp(-t * 12)) / RATE
            f.run(rnd.nextDouble(-1.0, 1.0), 500.0)
            b.add(at + i, (sin(ph) * exp(-t * 4) + f.low * exp(-t * 14) * 0.7) * gain)
        }
    }

    /** Noise sweep that leads into a new section. */
    fun riser(b: Bus, at: Int, len: Double, gain: Double) {
        val f = Svf(1.5); val n = (len * RATE).toInt()
        for (i in 0 until n) {
            val x = i.toDouble() / n
            f.run(rnd.nextDouble(-1.0, 1.0), 400 + 6500 * x * x)
            b.add(at + i, f.band * x * x * gain, 0.4 * sin(x * 9))
        }
    }
}

/** Partials of struck instruments: ratio to the note, loudness, and how fast they die. */
enum class Mallet(val seconds: Double, internal val partials: List<Partial>) {
    MARIMBA(0.9, listOf(Partial(1.0, 1.0, 7.0), Partial(3.93, 0.35, 18.0), Partial(9.2, 0.12, 40.0))),
    VIBES(2.6, listOf(Partial(1.0, 1.0, 1.5), Partial(4.0, 0.22, 4.0), Partial(10.0, 0.06, 12.0))),
    GLOCK(2.0, listOf(Partial(1.0, 0.8, 2.4), Partial(2.76, 0.35, 4.5), Partial(5.4, 0.18, 8.0))),
    BELL(2.4, listOf(Partial(0.5, 0.35, 1.6), Partial(1.0, 0.8, 2.0), Partial(1.19, 0.3, 2.8), Partial(2.0, 0.35, 3.5), Partial(3.01, 0.2, 6.0)));

    internal class Partial(val ratio: Double, val gain: Double, val decay: Double)
}

/**
 * What the composer plays on. Every distinct sound is synthesised once at gain 1 and then mixed in
 * wherever it is needed, because patterns repeat a lot. Noise drums rotate through a few takes so
 * that repeated hits don't sound like a machine gun.
 */
class Kit(seed: Int) {
    private val v = Voices(seed)
    /** Least recently used first; long pieces need many different pads, so the oldest make room. */
    private val takes = LinkedHashMap<String, Bus>(64, 0.75f, true)
    private var held = 0
    private var turn = 0

    private inline fun play(b: Bus, at: Int, gain: Double, pan: Double, seconds: Double, key: String, make: (Bus) -> Unit) {
        val s = takes[key] ?: Bus((seconds * RATE).toInt()).also(make).also {
            takes[key] = it; held += it.size
            val old = takes.values.iterator()
            while (held > HOLD && takes.size > 1) { held -= old.next().size; old.remove() }
        }
        val gl = (gain * min(1.0, 1 - pan)).toFloat(); val gr = (gain * min(1.0, 1 + pan)).toFloat()
        val o = at - b.start
        for (i in max(0, -at) until min(s.size, b.end - at)) { b.l[o + i] += s.l[i] * gl; b.r[o + i] += s.r[i] * gr }
    }
    private companion object { const val HOLD = 90 * RATE }
    private fun ms(x: Double) = (x * 1000).roundToInt()

    fun pad(b: Bus, at: Int, note: Int, len: Double, gain: Double, bright: Double = 1400.0) {
        val q = (bright / 100).roundToInt() * 100.0
        play(b, at, gain, 0.0, len + 1.2, "pad $note ${ms(len)} $q") { v.pad(it, 0, note, len, 1.0, q) }
    }
    fun keys(b: Bus, at: Int, note: Int, len: Double, gain: Double, pan: Double = 0.0) =
        play(b, at, gain, pan, len + 0.8, "keys $note ${ms(len)}") { v.keys(it, 0, note, len, 1.0) }
    fun piano(b: Bus, at: Int, note: Int, len: Double, gain: Double, pan: Double = 0.0) =
        play(b, at, gain, pan, len + 1.6, "piano $note ${ms(len)}") { v.piano(it, 0, note, len, 1.0) }
    fun pluck(b: Bus, at: Int, note: Int, len: Double, gain: Double, pan: Double = 0.0, damp: Double = 0.5) =
        play(b, at, gain, pan, len + 0.5, "pluck $note ${ms(len)} $damp") { v.pluck(it, 0, note, len, 1.0, 0.0, damp) }
    fun bass(b: Bus, at: Int, note: Int, len: Double, gain: Double, cutoff: Double = 420.0) {
        val q = (cutoff / 40).roundToInt() * 40.0
        play(b, at, gain, 0.0, len + 0.12, "bass $note ${ms(len)} $q") { v.bass(it, 0, note, len, 1.0, q) }
    }
    fun chip(b: Bus, at: Int, note: Int, len: Double, gain: Double, duty: Double = 0.25, pan: Double = 0.0) =
        play(b, at, gain, pan, len + 0.04, "chip $note ${ms(len)} $duty") { v.chip(it, 0, note, len, 1.0, duty) }
    fun kick(b: Bus, at: Int, gain: Double, soft: Boolean = false) = play(b, at, gain, 0.0, 0.4, "kick $soft") { v.kick(it, 0, 1.0, soft) }
    fun snare(b: Bus, at: Int, gain: Double, soft: Boolean = false) = play(b, at, gain, 0.0, 0.28, "snare $soft ${turn++ % 3}") { v.snare(it, 0, 1.0, soft) }
    fun clap(b: Bus, at: Int, gain: Double) = play(b, at, gain, 0.0, 0.25, "clap ${turn++ % 3}") { v.clap(it, 0, 1.0) }
    fun hat(b: Bus, at: Int, gain: Double, open: Boolean = false, pan: Double = 0.15) =
        play(b, at, gain, pan, if (open) 0.3 else 0.07, "hat $open ${turn++ % 5}") { v.hat(it, 0, 1.0, open, 0.0) }
    fun tom(b: Bus, at: Int, gain: Double) = play(b, at, gain, 0.0, 1.2, "tom ${turn++ % 2}") { v.tom(it, 0, 1.0) }
    fun sleigh(b: Bus, at: Int, gain: Double) = play(b, at, gain, 0.0, 0.45, "sleigh ${turn++ % 4}") { v.sleigh(it, 0, 1.0) }
    fun mallet(b: Bus, at: Int, note: Int, gain: Double, kind: Mallet, pan: Double = 0.0) = play(b, at, gain, pan, kind.seconds, "$kind $note") { v.mallet(it, 0, note, 1.0, kind) }
    fun flute(b: Bus, at: Int, note: Int, len: Double, gain: Double) = play(b, at, gain, 0.0, len + 0.25, "flute $note ${ms(len)}") { v.flute(it, 0, note, len, 1.0) }
    fun brass(b: Bus, at: Int, note: Int, len: Double, gain: Double) = play(b, at, gain, 0.0, len + 0.5, "brass $note ${ms(len)}") { v.ensemble(it, 0, note, len, 1.0, 0.035, 3600.0, 0.07) }
    fun strings(b: Bus, at: Int, note: Int, len: Double, gain: Double, attack: Double = 0.16) = play(b, at, gain, 0.0, len + 0.5, "strings $note ${ms(len)} $attack") { v.ensemble(it, 0, note, len, 1.0, attack, 2400.0, 0.16) }
    fun stab(b: Bus, at: Int, note: Int, len: Double, gain: Double, bright: Double) {
        val q = (bright / 300).roundToInt() * 300.0
        play(b, at, gain, 0.0, len + 0.5, "stab $note ${ms(len)} $q") { v.ensemble(it, 0, note, len, 1.0, 0.004, q, 0.22) }
    }
    fun organ(b: Bus, at: Int, note: Int, len: Double, gain: Double) = play(b, at, gain, 0.0, len + 0.06, "organ $note ${ms(len)}") { v.organ(it, 0, note, len, 1.0) }
    fun choir(b: Bus, at: Int, note: Int, len: Double, gain: Double) = play(b, at, gain, 0.0, len + 1.0, "choir $note ${ms(len)}") { v.choir(it, 0, note, len, 1.0) }
    fun sub(b: Bus, at: Int, note: Int, len: Double, gain: Double) = play(b, at, gain, 0.0, len + 0.15, "sub $note ${ms(len)}") { v.sub(it, 0, note, len, 1.0) }
    fun acid(b: Bus, at: Int, note: Int, len: Double, gain: Double, open: Double) {
        val q = (open / 400).roundToInt() * 400.0
        play(b, at, gain, 0.0, len + 0.05, "acid $note ${ms(len)} $q") { v.acid(it, 0, note, len, 1.0, q) }
    }
    fun shaker(b: Bus, at: Int, gain: Double) = play(b, at, gain, 0.0, 0.1, "shaker ${turn++ % 4}") { v.shaker(it, 0, 1.0) }
    fun conga(b: Bus, at: Int, gain: Double, high: Boolean) = play(b, at, gain, 0.0, 0.32, "conga $high ${turn++ % 2}") { v.conga(it, 0, 1.0, high) }
    fun rim(b: Bus, at: Int, gain: Double) = play(b, at, gain, 0.0, 0.08, "rim") { v.rim(it, 0, 1.0) }
    fun ride(b: Bus, at: Int, gain: Double) = play(b, at, gain, 0.0, 0.9, "ride ${turn++ % 2}") { v.ride(it, 0, 1.0) }
    fun riser(b: Bus, at: Int, len: Double, gain: Double) = play(b, at, gain, 0.0, len, "riser ${ms(len)}") { v.riser(it, 0, len, 1.0) }
}

/** Crackle of an old record. */
class Vinyl(seed: Int) {
    private val rnd = Random(seed); private val f = Svf(); private var crack = 0.0
    fun next(): Float {
        if (rnd.nextInt(RATE / 7) == 0) crack = rnd.nextDouble(0.3, 1.0)
        f.run(rnd.nextDouble(-1.0, 1.0) * 0.12 + crack * rnd.nextDouble(-1.0, 1.0), 3000.0)
        crack *= 0.985
        return (f.low * 0.05).toFloat()
    }
}

/** One side of a small Freeverb-style reverb. */
class Reverb(private val room: Double, spread: Int) {
    private class Line(size: Int) { val buf = DoubleArray(size); var i = 0; var damp = 0.0 }
    private val combs = Array(6) { Line(intArrayOf(1116, 1188, 1277, 1356, 1422, 1491)[it] + spread) }
    private val alls = Array(3) { Line(intArrayOf(556, 441, 341)[it] + spread) }
    fun next(v: Float): Float {
        val x = v * 0.05; var s = 0.0
        for (c in combs) {
            val buf = c.buf; val i = c.i; val y = buf[i]; val d = y * 0.7 + c.damp * 0.3
            c.damp = d; buf[i] = x + d * room
            c.i = if (i + 1 == buf.size) 0 else i + 1; s += y
        }
        for (a in alls) {
            val buf = a.buf; val i = a.i; val y = buf[i]; val o = y - s * 0.5
            buf[i] = s + o * 0.5
            a.i = if (i + 1 == buf.size) 0 else i + 1; s = o
        }
        return s.toFloat()
    }
}

/** Ping-pong delay; [l] and [r] hold the present echo. */
class Delay(seconds: Double, private val feedback: Float = 0.38f) {
    private val d = (seconds * RATE).toInt()
    private val a = FloatArray(d); private val b = FloatArray(d); private var i = 0
    var l = 0f; var r = 0f
    fun run(inL: Float, inR: Float) {
        l = b[i] * feedback; r = a[i] * feedback
        a[i] = inL + l; b[i] = inR + r
        i = (i + 1) % d
    }
}
