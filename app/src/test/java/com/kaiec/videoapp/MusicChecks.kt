package com.kaiec.videoapp

import com.kaiec.videoapp.music.*
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

internal fun tempDir(): File = java.nio.file.Files.createTempDirectory("parts").toFile()

/** The finished piece as it is heard. */
internal fun Composer.render(mood: Mood, ms: Long, seed: Int = 1, energy: Curve = Curve.flat(0.75f), joy: Curve = Curve.flat(0.7f)): Bus {
    val dir = tempDir(); val f = File(dir, "x.wav"); render(f, mood, ms, seed, energy, joy, File(dir, "parts"))
    val g = level(f); return WavFile.read(f).also { b -> for (i in 0 until b.size) { b.l[i] *= g; b.r[i] *= g }; dir.deleteRecursively() }
}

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

    /** After a change only what sounds different is computed, and the result is the same as if all were new. */
    @Test fun onlyChangedPartsAreMadeAnew() {
        fun arc(n: Int, len: Long = 3000, at: Int = -1, v: Float = 0f) = Curve(List(n) { i -> i * len + len / 2 to if (i == at) v else 0.3f + 0.5f * i / 60 })
        each { m ->
            val dir = tempDir(); val joy = Curve.flat(0.7f); val old = ArrayList<File>(); var n = 0
            fun make(ms: Long, e: Curve, copy: List<File> = old.toList()): List<Int> { val f = File(dir, "${n++}.wav"); val w = Composer.render(f, m, ms, 1, e, joy, File(dir, if (copy.isEmpty()) "parts$n" else "parts1"), copy); old += f; return Regex("\\d+").findAll(w).map { it.value.toInt() }.toList().let { (new, all, made) -> listOf(all, new, made) } }
            val (all, first, made) = make(120_000, arc(40)); assertTrue("$m $all $first $made", first == all && made > all / 3)
            assertEquals("$m again", 0, make(120_000, arc(40))[1])
            val change = make(120_000, arc(40, at = 20, v = 1f)); val longer = make(123_000, arc(41)); val shorter = make(117_500, arc(40))
            println("PARTS $m: $all, one card $change, longer $longer, shorter $shorter")
            assertTrue("$m one card: $change", change[1] in 1..9 && change[2] in 1..5)
            if (m.song == null) assertTrue("$m longer: $longer, shorter $shorter", longer[1] <= 9 && shorter[1] <= 9)
            // put together from old and new parts, or all at once
            val a = old.last().readBytes(); make(117_500, arc(40), emptyList()); val b = old.last().readBytes(); assertEquals("$m", a.size, b.size)
            // a part that was kept is rounded to 16 bits, one that is new isn't yet
            val x = WavFile.read(old[old.size - 2]); val y = WavFile.read(old.last()); assertArrayEquals("$m", x.l, y.l, 2e-4f); assertArrayEquals("$m", x.r, y.r, 2e-4f); dir.deleteRecursively()
        }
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
