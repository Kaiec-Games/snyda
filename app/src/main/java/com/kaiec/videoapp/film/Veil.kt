@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp.film

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.core.graphics.createBitmap
import androidx.media3.common.VideoFrameProcessingException
import androidx.media3.common.util.GlUtil
import androidx.media3.common.util.Size
import androidx.media3.effect.BaseGlShaderProgram
import androidx.media3.effect.GlEffect
import androidx.media3.effect.GlShaderProgram

/**
 * Lays everything that [Painter] draws on the pictures of the film; [Lens] puts the two together. Media3
 * has an overlay of its own, but it darkens whatever is half transparent: light, blur, soft edges.
 */
class Veil(private val live: Live, private val w: Int, private val h: Int) : GlEffect {
    override fun toGlShaderProgram(context: Context, useHdr: Boolean): GlShaderProgram = Program(context.applicationContext, live, w, h, useHdr)

    private class Program(val c: Context, val live: Live, val w: Int, val h: Int, hdr: Boolean) : BaseGlShaderProgram(hdr, 1) {
        private val bitmap: Bitmap = createBitmap(w, h)
        private val canvas = Canvas(bitmap)
        private var shown: Any? = null
        private var texture = 0
        private val lens = Lens()

        override fun configure(inputWidth: Int, inputHeight: Int) = Size(inputWidth, inputHeight)

        override fun drawFrame(inputTexId: Int, presentationTimeUs: Long) = try {
            val film = live.film; val ms = presentationTimeUs / 1000; live.drawn++
            paint(film, ms)
            lens.draw(inputTexId, texture, film.look.gl(film.lookAmount), film.optics(film.sceneAt(ms), ms, still = !live.on), ms, w, h)
        } catch (e: GlUtil.GlException) { throw VideoFrameProcessingException(e, presentationTimeUs) }

        /** Drawn again only when something changes. */
        private fun paint(film: Film, ms: Long) {
            val s = film.sceneAt(ms); val caption = film.captionAt(ms); val on = live.on
            val state = if (on) Painter.state(film, s, ms, caption) else false
            if (state == shown && texture != 0) return
            shown = state; bitmap.eraseColor(0)
            if (on) Painter.draw(c, canvas, film, s, ms, w.toFloat(), h.toFloat(), film.cardTime(ms), blanks = film.demo, caption = caption)
            if (texture == 0) texture = GlUtil.createTexture(bitmap) else GlUtil.setTexture(texture, bitmap)
        }

        override fun release() {
            super.release()
            try { lens.release(); if (texture != 0) GlUtil.deleteTexture(texture) } catch (e: GlUtil.GlException) { throw VideoFrameProcessingException(e) }
        }
    }
}
