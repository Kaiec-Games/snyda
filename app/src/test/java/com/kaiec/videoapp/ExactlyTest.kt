@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp

import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.StreamMetadata
import com.kaiec.videoapp.film.Exactly
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer

/** 1000 samples a second, two bytes each, so 2 bytes are a millisecond. */
class ExactlyTest {
    private fun Exactly.start(offsetMs: Long = 0) = apply { flush(StreamMetadata.Builder().setPositionOffsetUs(offsetMs * 1000).build()) }
    private fun make(ms: Long, at: Long, from: Long = 0, late: Long = 0) = Exactly(ms, at, late, from = { from }).apply { configure(AudioFormat(1000, 1, 2)) }

    /** Milliseconds of silence before, sound and silence after. */
    private fun Exactly.play(ms: Int): Triple<Int, Int, Int> {
        val all = ArrayList<Byte>(); fun take() { val o = getOutput(); while (o.hasRemaining()) all += o.get() }
        val b = ByteBuffer.allocateDirect(ms * 2); repeat(ms * 2) { b.put(1) }; b.flip()
        while (b.hasRemaining()) { queueInput(b); take() }
        queueEndOfStream(); var n = 0; while (!isEnded) { take(); assertTrue(n++ < 1000) }
        val a = all.indexOf(1); val z = all.lastIndexOf(1) + 1
        return if (a < 0) Triple(all.size / 2, 0, 0) else Triple(a / 2, (z - a) / 2, (all.size - z) / 2)
    }

    @Test fun shortSoundIsFilledUpAndLongSoundCut() {
        assertEquals(Triple(0, 900, 100), make(1000, 5000).start().play(900))
        assertEquals(Triple(0, 1000, 0), make(1000, 5000).start().play(1300))
    }
    @Test fun silenceComesWithoutWaitingForTheNextCard() {
        val e = Exactly(1000, 0, end = 400).apply { configure(AudioFormat(1000, 1, 2)) }.start()
        fun put(ms: Int): Int { val b = ByteBuffer.allocateDirect(ms * 2); e.queueInput(b); return e.getOutput().remaining() / 2 }
        // a pause in the middle isn't the end
        assertEquals(200, put(200)); assertEquals(0, put(0)); assertEquals(190, put(190)); assertEquals(610, put(0)); assertEquals(0, put(0))
        e.queueEndOfStream(); assertTrue(e.isEnded)
    }
    /** Changing the speed holds back the last bit until the player says that the clip has ended, which is too late. */
    @Test fun aBitMissingAtTheVeryEndIsFilledUp() {
        val e = Exactly(1000, 0, slack = 80).apply { configure(AudioFormat(1000, 1, 2)) }.start()
        fun put(ms: Int): Int { val b = ByteBuffer.allocateDirect(ms * 2); e.queueInput(b); return e.getOutput().remaining() / 2 }
        assertEquals(900, put(900)); assertEquals(0, put(0)); assertEquals(40, put(40)); assertEquals(60, put(0)); assertEquals(0, put(30))
    }
    @Test fun lateSoundWaits() = assertEquals(Triple(40, 900, 60), make(1000, 5000).start(40).play(900))
    @Test fun afterAJumpOnlyTheRestIsPlayed() {
        assertEquals(Triple(0, 300, 100), make(1000, 5000, from = 5600).start(600).play(300))
        // the card that was left
        val old = make(1000, 0, from = 5600).start(); old.queueEndOfStream(); assertTrue(old.isEnded)
    }
    @Test fun lateSoundAtTheBeginningGivesUpItsEnd() = assertEquals(Triple(0, 980, 0), make(1000, 0, late = 20).start().play(1000))
}
