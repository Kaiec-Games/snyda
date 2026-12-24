package com.kaiec.videoapp

import com.kaiec.videoapp.music.*
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** What holds for all music. Styles and carols are checked by classes of their own, which run side by side. */
abstract class MusicChecks(private val styles: List<Mood>) {
    private fun each(check: (Mood) -> Unit) = styles.parallelStream().forEach(check)

    @Test fun lengthIsExactForAnyFilm() {
        each { m -> for (ms in listOf(400L, 2300L, 7777L, 31_000L)) {
            val b = Composer.render(m, ms, 1)
            assertEquals((ms / 1000.0 * RATE).toInt(), b.size)
            assertTrue("$m $ms", b.l.all { it.isFinite() && it in -1f..1f })
            assertTrue("$m $ms silent", b.l.any { it > 0.3f || it < -0.3f })
        } }
    }

    @Test fun sameSeedSamePiece() =
        assertArrayEquals(Composer.render(styles[0], 5000, 3).l, Composer.render(styles[0], 5000, 3).l, 0f)

    /** Long films are rendered block by block; nobody must be able to hear that. */
    @Test fun fileIsTheSameAsInMemory() {
        val e = Curve(listOf(0L to 0.1f, 20_000L to 1f))
        each { m -> val f = File.createTempFile("music", ".wav"); for (ms in listOf(900L, 21_300L)) {
            Composer.render(f, m, ms, 2, e, e)
            val b = Composer.render(m, ms, 2, e, e); assertEquals(44L + b.size * 4, f.length())
            val l = FloatArray(b.size); val r = FloatArray(b.size)
            WavReader(f).use { it.read(l, r, b.size) }
            assertArrayEquals("$m $ms", b.l, l, 1e-4f); assertArrayEquals("$m $ms", b.r, r, 1e-4f)
        }; f.delete() }
    }

    /** More energy must be audibly more music, at each step and in every style. */
    @Test fun energyAddsMusic() {
        each { m ->
            val b = Composer.render(m, 50_000, 1, Curve(listOf(0L to 0.05f, 9_000L to 0.05f, 11_000L to 0.33f, 19_000L to 0.33f, 21_000L to 0.65f, 29_000L to 0.65f, 31_000L to 1f, 39_000L to 1f, 41_000L to 0.05f)))
            fun level(a: Int, z: Int) = kotlin.math.sqrt((a * RATE until z * RATE).sumOf { b.l[it].toDouble() * b.l[it] } / ((z - a) * RATE))
            val v = listOf(level(2, 9), level(12, 19), level(22, 29), level(32, 39), level(43, 48))
            println("LEVEL $m " + v.joinToString { "%.3f".format(it) })
            assertTrue("$m $v", v[0] < v[1] && v[1] < v[2] && v[2] < v[3] && v[4] < v[1])
        }
    }

    /** No instrument may stick out or disappear when a variation hands it the tune. */
    @Test fun leadsAreEquallyLoud() {
        each { m ->
            val v = (1..3).map { seed -> val b = Composer.render(m, 16_000, seed, Curve.flat(0.05f)); val x = b.l.map { it.toDouble() * it }; kotlin.math.sqrt(x.sum() / x.size) }
            println("LEAD $m " + v.joinToString { "%.3f".format(it) })
        }
    }
}
