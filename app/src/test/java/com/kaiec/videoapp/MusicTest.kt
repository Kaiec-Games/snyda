package com.kaiec.videoapp

import com.kaiec.videoapp.music.*
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MusicTest : MusicChecks(Mood.entries.filter { it.song == null }) {
    /** Pitch of the plucked string via autocorrelation, must be within 6 cents. */
    @Test fun pluckIsInTune() {
        for (note in listOf(60, 72, 79, 84, 88)) for (damp in listOf(0.35, 0.5, 0.8)) {
            val b = Bus(RATE)
            Voices(1).pluck(b, 0, note, 1.0, 0.5, damp = damp)
            val expect = RATE / hz(note)
            val periods = (1500 / expect).toInt() // measure over many periods for precision
            fun corr(lag: Int) = (4000 until 10000).sumOf { b.l[it].toDouble() * b.l[it + lag] }
            val mid = (expect * periods).toInt()
            val lag = (mid - (expect / 2).toInt()..mid + (expect / 2).toInt()).maxBy { corr(it) }
            val cents = 1200 * kotlin.math.ln(lag / (expect * periods)) / kotlin.math.ln(2.0)
            assertTrue("note $note damp $damp off by $cents", kotlin.math.abs(cents) < 6)
        }
    }

    /** Writes listening samples to hoerproben. */
    @Test fun writeDemos() {
        val c = { p: List<Pair<Long, Float>> -> Curve(p) }
        val arc = c(listOf(0L to 0.05f, 9_000L to 0.1f, 18_000L to 0.45f, 28_000L to 1f, 38_000L to 1f, 44_000L to 0.1f))
        val turn = c(listOf(0L to 0.1f, 16_000L to 0.1f, 28_000L to 0.9f))
        val names = mapOf(Mood.LOFI to "lofi", Mood.SUMMER to "sommer", Mood.WIDE to "weite", Mood.PIXEL to "pixel",
            Mood.CAMPFIRE to "lagerfeuer", Mood.CAFE to "cafe", Mood.DREAM to "traum", Mood.CLUB to "club", Mood.FUNK to "funk", Mood.TRAP to "trap", Mood.HERO to "held")
        val parts = tempDir()
        names.entries.parallelStream().forEach { (m, n) ->
            Composer.render(File("../hoerproben/$n-1-energiekurve.wav"), m, 48_000, 1, arc, Curve.flat(0.7f), parts)
            Composer.render(File("../hoerproben/$n-2-dramatisch-zu-froehlich.wav"), m, 48_000, 2, Curve.flat(0.72f), turn, parts)
        }
        parts.deleteRecursively()
    }

    /** Effects that follow the drum must sit on what is heard. */
    @Test fun kicksAreWhereTheDrumIs() {
        val e = Curve.flat(0.7f)
        for (m in listOf(Mood.CLUB, Mood.SUMMER, Mood.FUNK)) {
            val b = Composer.render(m, 12_000, 1, e); val k = Composer.kicks(m, 12_000, e)
            assertTrue(k.zipWithNext().all { (a, z) -> a.first < z.first }); assertTrue(k.all { it.first in 0 until 12_000 && it.second in 0f..1f })
            // below 90 Hz: much louder right after a kick than right before it
            fun low(ms: Long): Double { val f = Svf(); var s = 0.0; val at = (ms * RATE / 1000).toInt(); for (i in at - 3000 until at + 2600) if (i in b.l.indices) { f.run(b.l[i].toDouble(), 90.0); if (i > at) s += f.low * f.low }; return s }
            val hits = k.filter { it.second > 0.8f && it.first in 600..11_000L }; assertTrue("$m", hits.size > 8)
            val on = hits.sumOf { low(it.first) } / hits.size; val off = hits.sumOf { low(it.first - 65) } / hits.size
            println("KICK $m ${on / off}"); assertTrue("$m $on $off", on > off * 1.3)
        }
        assertEquals(listOf(0L, 500L, 1000L, 1500L), Composer.kicks(null, 1800, e).map { it.first })
    }

    @Test fun soundsAreSounds() {
        for (s in Sound.entries) {
            val l = FloatArray(3 * RATE); val r = FloatArray(3 * RATE); Hit(s, 500, ms = 2000).mix(l, r, 0, l.size)
            assertTrue("$s", l.all { it.isFinite() } && (0 until RATE / 2).all { l[it] == 0f && r[it] == 0f } && maxOf(l.maxOf { kotlin.math.abs(it) }, r.maxOf { kotlin.math.abs(it) }) in 0.2f..0.9f)
            // the same in two pieces
            val a = FloatArray(RATE); val b = FloatArray(RATE); Hit(s, 500, ms = 2000).mix(a, b, 0, RATE); assertArrayEquals(l.copyOf(RATE), a, 0f)
            WavFile.write(File("../hoerproben/ton-${s.name.lowercase()}.wav"), l.size) { it.add("", l, r) }
        }
    }}
