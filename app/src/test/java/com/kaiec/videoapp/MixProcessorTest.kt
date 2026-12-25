@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp

import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import com.kaiec.videoapp.film.MixProcessor
import com.kaiec.videoapp.film.Speech
import com.kaiec.videoapp.film.Voice
import com.kaiec.videoapp.music.RATE
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import kotlin.math.abs

class MixProcessorTest {
    private val pcm = ShortBuffer.wrap(ShortArray(RATE) { (it % 200 * 50).toShort() })
    /** Someone speaks from 1 s to 2 s, over music that is always the same. */
    private fun play(fromMs: Long, toMs: Long, chunk: Int): ShortArray {
        val p = MixProcessor(Voice.Mix(0.5f, listOf(Voice.Take(Speech("a", 0, 1000, 1000), pcm))))
        p.configure(AudioFormat(RATE, 2, 2)); p.flush(StreamMetadata.Builder().setPositionOffsetUs(fromMs * 1000).build())
        val out = ArrayList<Short>(); var left = ((toMs - fromMs) * RATE / 1000).toInt()
        while (left > 0) {
            val n = minOf(left, chunk); val b = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()); repeat(n * 2) { b.putShort(10000) }; b.flip()
            p.queueInput(b); assertEquals(0, b.remaining()); val o = p.output; assertEquals(n * 4, o.remaining()); while (o.hasRemaining()) out += o.getShort(); left -= n
        }
        return out.toShortArray()
    }

    @Test fun voiceIsWhereItBelongs() {
        val all = play(0, 3000, 1000); val ms = { t: Int -> all.copyOfRange(t * RATE / 1000 * 2, (t + 100) * RATE / 1000 * 2) }
        assertTrue(ms(800).all { abs(it - 5000) < 3 }); assertTrue(ms(1500).max() > 20000); assertTrue(ms(2900).all { it in 4500..5001 })
        assertArrayEquals("the size of the pieces doesn't matter", all, play(0, 3000, 7001))
    }

    @Test fun afterAJumpItGoesOnInTheMiddle() {
        val all = play(0, 3000, 1000); val late = play(1500, 3000, 1000); val o = 1500 * RATE / 1000 * 2
        for (i in late.indices) assertTrue("$i: ${late[i]} ${all[o + i]}", abs(late[i] - all[o + i]) < 5)
    }
}
