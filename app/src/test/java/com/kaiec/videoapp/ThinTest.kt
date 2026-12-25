@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp

import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.effect.DefaultGlObjectsProvider
import androidx.media3.effect.GlShaderProgram
import com.kaiec.videoapp.film.Pace
import com.kaiec.videoapp.film.Thin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ThinTest {
    @Test fun aboutThirtyPicturesASecond() {
        for (fps in listOf(24, 30, 45, 60, 90, 120, 240, 960)) {
            val p = Pace(); val kept = (0 until fps * 4).map { it * 1_000_000L / fps }.filter(p::takes)
            assertEquals("$fps", minOf(fps, 30) * 4.0, kept.size.toDouble(), 2.0); assertEquals(0L, kept[0])
            assertTrue("$fps", kept.zipWithNext { a, b -> b - a }.all { it <= 50_000 })
        }
        // a gap doesn't lead to a burst
        val p = Pace(); p.takes(0); assertEquals(listOf(true, false, false, false, true), listOf(500_000L, 508_000, 516_000, 524_000, 533_333).map(p::takes))
    }

    /** Every picture must be given back and followed by a call for the next one, and the last must arrive, or the film stands still. */
    @Test fun neverHoldsUpTheFilm() {
        // the preview only says that a clip has ended after its last picture has arrived, export says so at once
        for (preview in listOf(true, false)) for (delay in 0..1) for (count in listOf(1, 2, 3, 59, 60, 61, 62)) {
            var ready = 0; var back = 0; var ends = 0; var textures = 0; var gone = 0; var fed = 0; var later: (() -> Unit)? = null
            val out = ArrayList<Pair<GlTextureInfo, Long>>(); val all = ArrayList<Long>(); val gl = DefaultGlObjectsProvider()
            val p = Thin.Program(object : Thin.Copier {
                override fun copy(gl: GlObjectsProvider, from: GlTextureInfo, to: GlTextureInfo?): GlTextureInfo { assertTrue("in use", out.none { it.first === to }); return to ?: GlTextureInfo(100 + textures++, 1, -1, 2, 2) }
                override fun release(t: List<GlTextureInfo>) { gone = t.distinct().size }
            }) { assertEquals("one at a time", null, later); later = it }
            fun moment() { val x = later; later = null; x?.invoke() }
            p.setInputListener(object : GlShaderProgram.InputListener {
                override fun onReadyToAcceptInputFrame() { ready++ }
                override fun onInputFrameProcessed(inputTexture: GlTextureInfo) { back++ }
            })
            p.setOutputListener(object : GlShaderProgram.OutputListener {
                override fun onOutputFrameAvailable(outputTexture: GlTextureInfo, presentationTimeUs: Long) { out += outputTexture to presentationTimeUs; all += presentationTimeUs }
                override fun onCurrentOutputStreamEnded() { ends++ }
            })
            fun feed(us: Long) {
                while (ready == 0) { assertTrue("stands still", out.isNotEmpty()); p.releaseOutputFrame(out.removeAt(0).first) }
                assertEquals(1, ready); ready--; p.queueInputFrame(gl, GlTextureInfo(fed + 1, 1, -1, 2, 2), us); fed++; assertEquals(fed, back)
                while (out.size > delay) p.releaseOutputFrame(out.removeAt(0).first)
            }
            for (clip in 0..1) {
                val from = clip * 1_000_000L
                for (i in 0 until count) { feed(from + i * 8_333L); if (i == 30) moment() }
                val last = from + (count - 1) * 8_333L
                if (preview) { moment(); moment(); assertEquals("$count pictures", last, all.last()) }
                p.signalEndOfCurrentInputStream(); assertEquals(clip + 1, ends); assertEquals("$count pictures", last, all.last())
            }
            assertEquals(all.distinct().sorted(), all)
            // a jump while pictures are on their way
            feed(5_000_000); feed(5_008_333); val late = out.toList(); val n = all.size; out.clear(); ready = 0; p.flush(); assertEquals(1, ready)
            late.forEach { p.releaseOutputFrame(it.first) }; moment(); assertEquals(1, ready); assertEquals(n, all.size)
            feed(4_000_000); assertEquals("the first one after a jump is shown", 4_000_000L, all.last())
            p.release(); assertEquals(textures, gone); assertTrue("$textures", textures <= 3); moment()
        }
    }
}
