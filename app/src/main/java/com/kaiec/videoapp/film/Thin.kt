@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp.film

import android.content.Context
import android.opengl.GLES20
import androidx.media3.common.GlObjectsProvider
import androidx.media3.common.GlTextureInfo
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlProgram
import androidx.media3.common.util.GlUtil
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/** Which pictures of a fast clip are needed for about [FPS] a second. */
internal class Pace {
    private var due = Long.MIN_VALUE
    fun takes(us: Long): Boolean {
        if (due != Long.MIN_VALUE && us < due - SLACK) return false
        due = if (due == Long.MIN_VALUE || due + STEP < us) us + STEP else due + STEP
        return true
    }
    fun restart() { due = Long.MIN_VALUE }
    private companion object { const val FPS = 30; const val STEP = 1_000_000L / FPS; const val SLACK = 4_000L }
}

/**
 * Leaves out pictures of a fast clip that nobody could see, but never the last one: the preview goes on to the next clip
 * only when that has arrived, and otherwise stands still from there on. It doesn't say which one is the last. So a
 * picture that is left out is kept, and handed on after all if no other follows for a moment.
 *
 * Not Media3's FrameDropEffect: it loses the last picture, and goes on using a texture it has deleted at the end of a
 * clip and after a jump (glError 0x506, github.com/androidx/media/issues/3534).
 */
internal class Thin : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(Copy(useHdr)) { timer.schedule(it, WAIT, TimeUnit.MILLISECONDS) }

    internal interface Copier {
        /** Draws [from] into [to], or into a new texture if there is none that fits. */
        fun copy(gl: GlObjectsProvider, from: GlTextureInfo, to: GlTextureInfo?): GlTextureInfo
        fun release(t: List<GlTextureInfo>)
    }

    /** [later] runs something after [WAIT], on whatever thread. Everything that draws is only called by the player. */
    internal class Program(private val copier: Copier, private val later: (() -> Unit) -> Unit) : GlShaderProgram {
        private var input: GlShaderProgram.InputListener = object : GlShaderProgram.InputListener {}
        private var output: GlShaderProgram.OutputListener = object : GlShaderProgram.OutputListener {}
        private var failed: (Exception) -> Unit = {}
        private val pace = Pace()
        /** Every texture is either free, handed on and in use, or holds the picture that may be the last. */
        private val free = ArrayList<GlTextureInfo>(); private val busy = ArrayList<GlTextureInfo>()
        private var held: GlTextureInfo? = null; private var heldUs = 0L
        private var asked = false
        /** Counts the pictures, to see whether another has come. */
        private var count = 0L; private var waiting = false

        /** Calls for one picture at a time, and only when there is room for it. */
        private fun ask() { if (!asked && busy.size < SIZE) { asked = true; input.onReadyToAcceptInputFrame() } }

        @Synchronized override fun setInputListener(inputListener: GlShaderProgram.InputListener) { input = inputListener; asked = false; ask() }
        @Synchronized override fun setOutputListener(outputListener: GlShaderProgram.OutputListener) { output = outputListener }
        @Synchronized override fun setErrorListener(executor: Executor, errorListener: GlShaderProgram.ErrorListener) { failed = { e -> executor.execute { errorListener.onError(VideoFrameProcessingException.from(e)) } } }

        @Synchronized override fun queueInputFrame(glObjectsProvider: GlObjectsProvider, inputTexture: GlTextureInfo, presentationTimeUs: Long) {
            asked = false; count++
            try {
                // the one before wasn't the last
                val t = copier.copy(glObjectsProvider, inputTexture, held ?: free.removeLastOrNull()); held = null
                if (pace.takes(presentationTimeUs)) hand(t, presentationTimeUs) else { held = t; heldUs = presentationTimeUs; if (!waiting) lookAgain() }
            } catch (e: GlUtil.GlException) { failed(e) }
            input.onInputFrameProcessed(inputTexture); ask()
        }

        private fun lookAgain() { waiting = true; val n = count; later { check(n) } }
        @Synchronized private fun check(n: Long) { waiting = false; if (held != null) { if (n == count) last() else lookAgain() } }
        private fun last() { held?.let { held = null; hand(it, heldUs) } }
        private fun hand(t: GlTextureInfo, us: Long) { busy += t; output.onOutputFrameAvailable(t, us) }

        @Synchronized override fun releaseOutputFrame(outputTexture: GlTextureInfo) {
            // after a jump something may still come back that has been taken back already
            if (busy.remove(outputTexture)) { free += outputTexture; ask() }
        }

        @Synchronized override fun signalEndOfCurrentInputStream() { last(); pace.restart(); output.onCurrentOutputStreamEnded() }

        @Synchronized override fun flush() {
            free += busy; busy.clear(); held?.let { free += it }; held = null
            pace.restart(); asked = false; input.onFlush(); ask()
        }

        @Synchronized override fun release() {
            val all = free + busy + listOfNotNull(held); free.clear(); busy.clear(); held = null
            try { copier.release(all) } catch (e: GlUtil.GlException) { throw VideoFrameProcessingException(e) }
        }
        private companion object { const val SIZE = 2 }
    }

    private class Copy(private val hdr: Boolean) : Copier {
        private var program: GlProgram? = null

        override fun copy(gl: GlObjectsProvider, from: GlTextureInfo, to: GlTextureInfo?): GlTextureInfo {
            val fits = to?.takeIf { it.width == from.width && it.height == from.height }
            if (fits == null) to?.release()
            val t = fits ?: gl.createBuffersForTexture(GlUtil.createTexture(from.width, from.height, hdr), from.width, from.height)
            GlUtil.focusFramebufferUsingCurrentContext(t.fboId, t.width, t.height); GlUtil.clearFocusedBuffers()
            val p = program ?: GlProgram(VERTEX, FRAGMENT).also { it.setBufferAttribute("aPosition", GlUtil.getNormalizedCoordinateBounds(), GlUtil.HOMOGENEOUS_COORDINATE_VECTOR_SIZE); program = it }
            p.use(); p.setSamplerTexIdUniform("uFilm", from.texId, 0); p.bindAttributesAndUniforms()
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4); GlUtil.checkGlError()
            return t
        }

        override fun release(t: List<GlTextureInfo>) { t.forEach { it.release() }; program?.delete(); program = null }

        private companion object {
            const val VERTEX = "attribute vec4 aPosition; varying vec2 vAt; void main() { gl_Position = aPosition; vAt = aPosition.xy * 0.5 + 0.5; }"
            const val FRAGMENT = "precision mediump float; uniform sampler2D uFilm; varying vec2 vAt; void main() { gl_FragColor = texture2D(uFilm, vAt); }"
        }
    }

    private companion object {
        const val WAIT = 60L
        val timer = Executors.newSingleThreadScheduledExecutor { Thread(it, "thin").apply { isDaemon = true } }
    }
}
