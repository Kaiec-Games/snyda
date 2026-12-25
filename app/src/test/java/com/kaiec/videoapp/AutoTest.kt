package com.kaiec.videoapp

import com.kaiec.videoapp.film.*
import com.kaiec.videoapp.music.Composer
import com.kaiec.videoapp.music.Mood
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToLong
import kotlin.random.Random

class AutoTest {
    // ---- pictures

    /** Rectangles of random grey, moved by [dx] and blurred over [blur] points. */
    private fun scene(seed: Int, dx: Float = 0f, blur: Int = 1, gain: Float = 1f): Grey {
        val rnd = Random(seed); val boxes = List(25) { intArrayOf(rnd.nextInt(-60, 340), rnd.nextInt(-20, 170), rnd.nextInt(20, 90), rnd.nextInt(20, 70), rnd.nextInt(20, 235)) }
        val w = 320; val h = 180; val fine = 4
        fun at(x: Float, y: Int): Int { var v = 120; for (b in boxes) if (x >= b[0] && x < b[0] + b[2] && y >= b[1] && y < b[1] + b[3]) v = b[4]; return v }
        return Grey(w, h, IntArray(w * h) { i -> var s = 0f; val n = blur * fine; for (k in 0 until n) s += at(i % w - dx + k.toFloat() / fine - blur / 2f, i / w); (s / n * gain).toInt().coerceIn(0, 255) })
    }

    @Test fun sharpnessDoesNotDependOnContrast() {
        for (s in 1..4) {
            val clear = Sight.sharp(scene(s)); val soft = Sight.sharp(scene(s, blur = 12)); assertTrue("$clear $soft", clear > 0.5f && soft < 0.85f * clear)
            assertEquals(clear, Sight.sharp(scene(s, gain = 0.4f)), 0.1f)
        }
        assertEquals(0f, Sight.sharp(Grey(320, 180, IntArray(320 * 180) { 100 + it % 3 })), 0f)
    }

    @Test fun lightAndMovement() {
        assertEquals(1f, Sight.light(scene(1)), 0.05f); assertTrue(Sight.light(Grey(320, 180, IntArray(320 * 180) { 8 })) < 0.05f); assertTrue(Sight.light(Grey(320, 180, IntArray(320 * 180) { 255 })) < 0.1f)
        for (dx in listOf(0f, 1.5f, 6f, 20f)) assertEquals("$dx", dx / 320, Sight.shift(scene(3), scene(3, dx)), 0.0025f)
        assertEquals("a cut is no movement of the camera", 0f, Sight.shift(scene(3), scene(4)), 0.1f)
    }

    @Test fun similarPicturesAreFound() {
        val a = Sight.glance(0, scene(5)); assertTrue(a.differs(Sight.glance(0, scene(5, 5f))) < Glance.SAME); assertTrue(a.differs(Sight.glance(0, scene(5, gain = 0.8f))) < Glance.SAME)
        for (s in 6..12) assertTrue("$s ${a.differs(Sight.glance(0, scene(s)))}", a.differs(Sight.glance(0, scene(s))) > Glance.SAME)
    }

    // ---- choice

    private fun sign(k: Int) = Random(k).let { r -> ByteArray(80) { r.nextInt(-60, 60).toByte() } }
    private fun glance(ms: Long, k: Int, good: Float = 1f, speed: Float = 0f) = Glance(ms, 0.32f + 0.25f * good, 1f, speed, sign(k))
    private fun photo(n: Int, at: Long = n * 600_000L, look: Int = n, good: Float = 0.8f) = Seen(Medium("p$n", 0), at, 0.75f, listOf(glance(0, look, good)))
    private fun clip(n: Int, ms: Long, at: Long = n * 600_000L, good: (Long) -> Float = { 0.8f }) = Seen(Medium("v$n", ms), at, 0.56f, (0 until ms step 1000).map { glance(it, 1000 * n + (it / 5000).toInt(), good(it)) })
    private fun many() = List(50) { if (it % 3 == 0) clip(it, 2000L + it * 900L % 40_000) else photo(it) }

    @Test fun reachesTheLengthOnTheBeat() {
        for (m in Mood.entries + null) for (sec in listOf(15, 30, 60, 120)) for (seed in 0..3) {
            val f = Auto.film(many(), emptyMap(), sec * 1000L, m, seed); val beat = m?.let { Composer.beatMs(it) } ?: 500.0
            assertEquals("$m $sec", sec * 1000f, f.durationMs.toFloat(), (beat * 2.6).toFloat())
            for (b in f.base) assertTrue("$m at ${b.end}", abs(b.end - (b.end / beat).roundToLong() * beat) <= 1.0)
            for (s in f.scenes) { assertTrue(s.durationMs in 500..12_100); if (s.isClip) assertTrue("${s.startMs} ${s.endMs} ${s.sourceMs}", s.startMs >= 0 && s.endMs <= s.sourceMs) }
            assertEquals(50, (f.scenes.map { it.uri } + f.spare.map { it.uri }).toSet().size); assertTrue(f.spare.none { m2 -> f.scenes.any { it.uri == m2.uri } })
            // no part of a clip is seen twice
            for ((_, l) in f.scenes.filter { it.isClip }.groupBy { it.uri }) l.sortedBy { it.startMs }.zipWithNext().forEach { (a, b) -> assertTrue("${a.startMs}-${a.endMs} ${b.startMs}", a.endMs <= b.startMs) }
        }
    }

    @Test fun everythingFromBeginningToEndGetsItsShare() {
        val f = Auto.film(many(), emptyMap(), 60_000, Mood.SUMMER, 0); val n = f.scenes.map { it.uri!!.drop(1).toInt() }
        assertEquals("in the order in which it was taken", n.sorted(), n)
        assertTrue("$n", n.zipWithNext().all { (a, b) -> b - a <= 9 } && n.first() < 6 && n.last() > 43)
        assertTrue(f.scenes.any { it.isClip } && f.scenes.any { !it.isClip }); assertEquals("each only once", n.size, n.distinct().size)
        val len = f.scenes.filter { !it.isClip }.map { it.durationMs }; assertTrue("$len", len.distinct().size > 1)
    }

    @Test fun badOnesAreLeftOut() {
        val l = List(40) { if (it % 2 == 0) photo(it) else photo(it, good = 0f) }
        val f = Auto.film(l, emptyMap(), 30_000, Mood.SUMMER, 3); assertTrue("${f.scenes.map { it.uri }}", f.scenes.count { it.uri!!.drop(1).toInt() % 2 == 1 } <= 1)
        // five times the same thing, the third is the best
        val same = List(5) { photo(it, at = it * 3000L, look = 7, good = if (it == 2) 1f else 0.6f) } + List(10) { photo(20 + it) }
        val g = Auto.film(same, emptyMap(), 30_000, null, 0).scenes.map { it.uri }; assertTrue("$g", "p2" in g && listOf("p0", "p1", "p3", "p4").none { it in g })
        assertEquals("the best ones first", "p2", Auto.film(same, mapOf("p2" to Auto.Mark.OUT), 30_000, null, 0).spare[0].uri)
        val h = Auto.film(same, mapOf("p1" to Auto.Mark.IN), 30_000, null, 0).scenes.map { it.uri }; assertTrue("$h", "p1" in h && "p2" !in h)
    }

    @Test fun theBestPartOfAClip() {
        val f = Auto.film(listOf(clip(1, 30_000) { if (it in 12_000..17_000) 1f else 0.1f }) + List(12) { photo(it + 5) }, mapOf("v1" to Auto.Mark.IN), 30_000, Mood.SUMMER, 0)
        val s = f.scenes.first { it.isClip }; assertTrue("${s.startMs}-${s.endMs}", s.startMs >= 10_500 && s.endMs <= 18_500)
        // someone speaks from 4 s to 6,5 s: the words stay whole
        val sound = ByteArray(100) { if (it in 40..65) -25 else -70 }
        val c = Seen(Medium("t", 10_000), 0, 0.56f, (0L until 10_000 step 1000).map { glance(it, 1) }, sound)
        val t = Auto.film(listOf(c) + List(14) { photo(it + 5) }, mapOf("t" to Auto.Mark.IN), 30_000, Mood.SUMMER, 0).scenes.first { it.isClip }
        assertTrue("${t.startMs}-${t.endMs}", t.startMs <= 4000 && t.endMs >= 6000)
    }

    @Test fun theUserHasTheLastWord() {
        val marks = mapOf("p1" to Auto.Mark.IN, "p2" to Auto.Mark.IN, "v3" to Auto.Mark.OUT, "p4" to Auto.Mark.OUT)
        for (seed in 0..9) { val u = Auto.film(many(), marks, 30_000, Mood.CLUB, seed).scenes.map { it.uri }; assertTrue("p1" in u && "p2" in u && "v3" !in u && "p4" !in u) }
        val all = List(8) { Auto.film(many(), emptyMap(), 30_000, Mood.CLUB, it).scenes.map { s -> s.uri } }; assertTrue(all.distinct().size >= 6)
        assertEquals(Auto.film(many(), marks, 30_000, Mood.CLUB, 4, "x").scenes, Auto.film(many(), marks, 30_000, Mood.CLUB, 4, "x").scenes)
    }

    @Test fun littleMaterial() {
        assertEquals(0, Auto.film(emptyList(), emptyMap(), 30_000, null, 0).scenes.size)
        val one = Auto.film(listOf(clip(1, 60_000)), emptyMap(), 30_000, Mood.SUMMER, 0); assertTrue("${one.scenes.map { it.startMs to it.endMs }}", one.durationMs > 25_000 && one.scenes.size in 4..6)
        val few = Auto.film(listOf(photo(1), photo(2), clip(3, 700)), emptyMap(), 60_000, Mood.SUMMER, 0); assertTrue(few.scenes.size == 3 && few.durationMs < 14_000)
        val blind = Auto.film(List(5) { Seen(Medium("x$it", 5000), null, 1.8f, emptyList()) }, emptyMap(), 15_000, null, 0); assertEquals(Aspect.WIDE, blind.aspect); assertTrue(blind.scenes.size >= 3)
    }

    @Test fun spareOnesAreKept() {
        val f = Film(scenes = listOf(Scene(kind = Kind.PHOTO, uri = "a")), spare = listOf(Medium("b", 0), Medium("c", 5000)))
        assertEquals(f.spare, readFilm(writeFilm(f)).spare); assertTrue(f.asTemplate("t").spare.isEmpty())
    }

    @Test fun spareOnesChangePlaces() {
        val f = Film(scenes = listOf(Scene(id = "1", kind = Kind.PHOTO, uri = "a", endMs = 2000), Scene(id = "2", kind = Kind.VIDEO, uri = "v", sourceMs = 9000, startMs = 1000, endMs = 4000)), spare = listOf(Medium("b", 0), Medium("c", 5000)))
        val g = f.take(Medium("c", 5000), "2"); assertEquals("c", g.scenes[1].uri); assertEquals(3000, g.scenes[1].durationMs); assertEquals(listOf(Medium("b", 0), Medium("v", 9000)), g.spare)
        assertEquals(f.scenes[1].uri, g.take(Medium("v", 9000), "2").scenes[1].uri)
        assertEquals(Move.NONE, f.update("1") { it.copy(move = Move.IN) }.take(Medium("c", 5000), "1").scenes[0].move)
        val h = f.take(Medium("b", 0), null, "1"); assertEquals(listOf("a", "b", "v"), h.scenes.map { it.uri }); assertEquals(listOf(Medium("c", 5000)), h.spare)
    }

    @Test fun oneMarkDoesNotChangeEverything() {
        for (seed in 0..5) {
            val a = Auto.film(many(), emptyMap(), 60_000, Mood.SUMMER, seed); val u = a.scenes.map { it.uri!! }
            val b = Auto.film(many(), mapOf(u[4] to Auto.Mark.OUT), 60_000, Mood.SUMMER, seed, kept = u.toSet()).scenes.map { it.uri!! }
            assertTrue("$u $b", u[4] !in b && (u.toSet() - b.toSet()).size <= 2)
        }
    }

    @Test fun timeOfTheOnesWithoutADate() {
        fun s(n: String, t: Long?) = Seen(Medium(n, 0), t, 1f, emptyList())
        assertEquals("b x a y", Auto.ordered(listOf(s("a", 9), s("y", null), s("b", 5), s("x", null))).joinToString(" ") { it.medium.uri })
    }
}
