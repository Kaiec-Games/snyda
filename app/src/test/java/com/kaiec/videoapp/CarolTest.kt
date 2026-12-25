package com.kaiec.videoapp

import com.kaiec.videoapp.music.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

private val carols = Mood.entries.filter { it.song != null }

class CarolTest : MusicChecks(carols) {
    /** Every line must fill its bars: tune and the notes before the next line together. */
    @Test fun carolsAreWrittenCorrectly() {
        for (song in Song.entries) {
            for ((i, p) in song.phrases.withIndex()) {
                val room = p.bars * song.meter * 4 - p.length
                assertTrue("$song $i leaves $room", room in 0..4 && song.cuts.all { c -> c.zipWithNext().filter { it.first == i }.all { song.phrases[it.second].upbeat <= maxOf(room, 2) } })
                assertTrue("$song $i", p.chords.all { song.meter * 4 % it.size == 0 })
            }
            assertEquals(song.cuts.map(song::bars).sortedDescending(), song.cuts.map(song::bars))
            for (c in song.cuts) assertEquals("$song $c ends at home", listOf(0, 4, 7), song.phrases[c.last()].chords.last().last().tones)
        }
    }

    /** However long the film: the song ends with it, and no part of the tune is played twice at once. */
    @Test fun carolsEndWithTheFilm() {
        for (song in Song.entries) for (beats in 1..400) {
            val p = Carols.Plan(song, beats); val m = song.meter
            assertTrue("$song $beats", p.tune.zipWithNext().all { (a, b) -> a.at < b.at }); assertEquals("$song $beats", beats * 4, p.tune.last().let { it.at + it.len })
            assertEquals("$song $beats", 0, p.tune.last().pitch % 12 % (if (beats < m * 6) 1 else 4)) // c or e
            assertTrue("$song $beats: ${p.intro} bars before the tune", p.intro <= 3)
            if (beats >= m) assertTrue("$song $beats", beats * 4 - p.lead - p.chords.size * m * 4 in 0 until m * 4)
        }
    }

    /** Writes the carols to hoerproben, to be listened to. */
    @Test fun writeDemos() {
        val parts = tempDir()
        carols.parallelStream().forEach { m -> Composer.render(File("../hoerproben/lied-${m.name.lowercase()}.wav"), m, 45_000, 1, Curve(listOf(0L to 0.3f, 12_000L to 0.55f, 34_000L to 0.95f, 45_000L to 0.7f)), Curve.flat(0.7f), parts) }
        parts.deleteRecursively()
    }
}
