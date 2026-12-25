@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp

import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import com.kaiec.videoapp.film.*
import com.kaiec.videoapp.music.RATE
import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.sin

class BalanceTest {
    /** Tones of these levels (dB of the peak) and frequencies, 100 ms each. */
    private fun meter(tones: List<Pair<Int, Double>>, chunk: Int = 1024, from: Long = 0, rate: Int = RATE, channels: Int = 2): Balance.Meter {
        val per = rate / 10; val s = ShortArray(tones.size * per * channels) { val i = it / channels; val (db, f) = tones[i / per]; (32767 * 10.0.pow(db / 20.0) * sin(2 * PI * f * i / rate)).toInt().toShort() }
        val m = Balance.Meter(from, tones.size - (from / 100).toInt()); var i = 0; val frames = s.size / channels
        while (i < frames) { val n = minOf(chunk, frames - i); m.add(i * 1_000_000L / rate, s.copyOfRange(i * channels, (i + n) * channels), n, channels, rate); i += n }
        return m
    }
    private fun judge(m: Balance.Meter) = Balance.judge(m.levels.toList(), m.peaks.toList())

    @Test fun measuresWhatIsHeard() {
        for ((rate, ch) in listOf(44100 to 2, 48000 to 1, 16000 to 1)) {
            val m = meter(listOf(-20 to 1000.0, -20 to 1000.0, -40 to 1000.0, -40 to 1000.0), rate = rate, channels = ch)
            assertEquals(-23f, m.levels[1].toFloat(), 1f); assertEquals(-43f, m.levels[3].toFloat(), 1f); assertEquals(-20f, m.peaks[1].toFloat(), 1f)
        }
        // the beginning of the part may lie in the middle of what is decoded
        assertEquals(-43f, meter(listOf(-20 to 1000.0, -20 to 1000.0, -40 to 1000.0, -40 to 1000.0), from = 200).levels[1].toFloat(), 1f)
        val wind = meter(List(10) { -10 to 25.0 }); assertTrue("${wind.levels.last()}", wind.levels.last() < -25)
    }

    @Test fun clipsBecomeEquallyLoud() {
        fun after(db: Int) = judge(meter(List(20) { db to 1000.0 })).let { h -> db - 3 + 20 * log10(h?.gain ?: 1f) }
        for (db in listOf(-5, -10, -17, -22, -26)) assertEquals("$db", -18f, after(db), 1.5f)
        // noise stays noise
        assertTrue("${after(-40)}", after(-40) < -36); assertNull(judge(meter(List(20) { -60 to 1000.0 }))); assertNull(Balance.judge(emptyList(), emptyList()))
        // pauses don't count
        val talk = judge(meter(List(40) { if (it % 4 == 0) -22 to 1000.0 else -80 to 1000.0 }))!!; assertEquals(-25f, talk.db, 1.5f); assertEquals(1f, talk.presence, 0f)
        // a bang in a quiet clip must not be raised beyond full height
        assertEquals(1f, Balance.Heard(-28f, 0f).gain, 0.01f)
    }

    @Test fun musicStepsBackSoftly() {
        val c = { a: Long, b: Long, m: Float -> Balance.Card(a, b, m) }
        val room = Balance.room(listOf(c(3000, 6000, 0.3f), c(7000, 9000, 0.3f), c(13_000, 13_200, 0.6f), c(13_200, 15_000, 1f)), 20_000)
        fun at(ms: Int) = room[ms / Balance.GRID]
        assertEquals(1f, at(1000), 0f); assertEquals(1f, at(2600), 0.01f); assertEquals(0.3f, at(3000), 0f); assertEquals(0.3f, at(6000), 0f)
        assertEquals("not for a single second", 0.3f, at(6500), 0f); assertEquals(1f, at(11_000), 0f); assertEquals(0.6f, at(13_100), 0f); assertEquals(1f, at(14_500), 0f)
        for ((a, b) in room.toList().zipWithNext()) assertTrue("no jumps", abs(a - b) < 0.04f)
        assertTrue(Balance.room(emptyList(), 1000).all { it == 1f })
    }

    private fun run(p: androidx.media3.common.audio.AudioProcessor, from: Long, ms: Long, value: Int): List<Short> {
        p.configure(AudioFormat(RATE, 2, 2)); p.flush(StreamMetadata.Builder().setPositionOffsetUs(from * 1000).build())
        val out = ArrayList<Short>(); var left = (ms * RATE / 1000).toInt()
        while (left > 0) { val n = minOf(left, 3000); val b = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()); repeat(n * 2) { b.putShort(value.toShort()) }; b.flip(); p.queueInput(b); assertEquals(0, b.remaining()); val o = p.output; while (o.hasRemaining()) out += o.getShort(); left -= n }
        return out
    }

    @Test fun mixFollowsTheClips() {
        val room = Balance.room(listOf(Balance.Card(2000, 4000, 0.3f)), 8000); fun mix() = MixProcessor(Voice.Mix(0.5f, emptyList(), room = room))
        val all = run(mix(), 0, 8000, 20_000); fun at(ms: Int) = all[ms * RATE / 1000 * 2].toInt()
        assertEquals(10_000, at(500), 5); assertEquals(3000, at(3000), 5); assertEquals(10_000, at(6000), 5)
        val late = run(mix(), 2500, 1000, 20_000); for (i in late.indices) assertEquals(all[2500 * RATE / 1000 * 2 + i].toInt(), late[i].toInt(), 2)
    }
    private fun assertEquals(a: Int, b: Int, d: Int) = assertEquals(a.toFloat(), b.toFloat(), d.toFloat())

    @Test fun raisedPeaksAreBent() {
        assertEquals(20_000, run(LevelProcessor(2f), 0, 100, 5000 * 2).last().toInt(), 400)
        assertTrue(run(LevelProcessor(4f), 0, 100, 30_000).last() in 28_000..29_600); assertEquals(15_000, run(LevelProcessor(0.5f), 0, 100, 30_000).last().toInt(), 3)
    }

    @Test fun oldFilmsKeepWhatWasSetByHand() {
        fun old(v: Float) = writeFilm(Film(scenes = listOf(Scene(kind = Kind.VIDEO, volume = v)))).also { it.remove("balance") }
        assertTrue(readFilm(old(1f)).balance); assertTrue(readFilm(old(0f)).balance); assertFalse(readFilm(old(1.4f)).balance)
        assertFalse(readFilm(writeFilm(Film(balance = false))).balance); assertTrue(readFilm(writeFilm(Film(scenes = listOf(Scene(kind = Kind.VIDEO, volume = 1.4f))))).balance)
    }
}
