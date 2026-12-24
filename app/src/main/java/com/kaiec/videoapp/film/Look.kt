package com.kaiec.videoapp.film

import androidx.annotation.StringRes
import com.kaiec.videoapp.R
import kotlin.math.max
import kotlin.math.min

/**
 * Colour filters as own 3x4 matrices (rows r, g, b; last column = offset, colours 0..1). The same
 * numbers drive the video effect, the card thumbnails and the filter chips.
 */
enum class Look(@StringRes val label: Int, private val m: FloatArray) {
    NONE(R.string.look_none, floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f)),
    VIVID(R.string.look_vivid, contrast(saturation(1.5f), 1.1f)),
    WARM(R.string.look_warm, floatArrayOf(1.12f, 0.05f, 0f, 0.02f, 0.02f, 1.02f, 0f, 0.01f, 0f, 0.02f, 0.8f, 0f)),
    COOL(R.string.look_cool, floatArrayOf(0.84f, 0f, 0.03f, 0f, 0f, 0.98f, 0.05f, 0.01f, 0.02f, 0.04f, 1.12f, 0.03f)),
    FADED(R.string.look_faded, contrast(saturation(0.65f), 0.76f, 0.07f)),
    STAGE(R.string.look_stage, contrast(saturation(0.8f), 1.4f, -0.04f)),
    MONO(R.string.look_mono, contrast(saturation(0f), 1.12f)),
    SEPIA(R.string.look_sepia, floatArrayOf(0.42f, 0.66f, 0.14f, 0.03f, 0.34f, 0.57f, 0.12f, 0f, 0.24f, 0.42f, 0.09f, 0f)),
    CANDY(R.string.look_candy, floatArrayOf(1.05f, 0.05f, 0.05f, 0.08f, 0f, 0.86f, 0.06f, 0.02f, 0.1f, 0.05f, 0.98f, 0.1f));

    /** amount 0 = original, 1 = full filter. */
    fun matrix(amount: Float) = FloatArray(12) { NONE.m[it] + (m[it] - NONE.m[it]) * amount }

    /** Column-major 4x4 for the video shader. */
    fun gl(amount: Float): FloatArray {
        val a = matrix(amount)
        return FloatArray(16) { i -> val col = i / 4; val row = i % 4; if (row < 3) a[row * 4 + col] else if (col == 3) 1f else 0f }
    }

    /** 4x5 matrix with 0..255 offsets, as android.graphics and Compose expect it. */
    fun android(amount: Float): FloatArray {
        val a = matrix(amount)
        return FloatArray(20) { i ->
            val row = i / 5; val col = i % 5
            if (row == 3) (if (col == 3) 1f else 0f) else when (col) { 3 -> 0f; 4 -> a[row * 4 + 3] * 255; else -> a[row * 4 + col] }
        }
    }
}

private fun saturation(s: Float): FloatArray {
    val r = 0.2126f * (1 - s); val g = 0.7152f * (1 - s); val b = 0.0722f * (1 - s)
    return floatArrayOf(r + s, g, b, 0f, r, g + s, b, 0f, r, g, b + s, 0f)
}

/** Contrast around mid grey, then lifted by [lift]. */
private fun contrast(m: FloatArray, k: Float, lift: Float = 0f) = FloatArray(12) { if (it % 4 == 3) 0.5f - 0.5f * k + lift else m[it] * k }

/** How a picture sits in the film frame. turn = quarter turns clockwise, pan -1..1 = edge to edge. */
data class Framing(val turn: Int = 0, val flip: Boolean = false, val fit: Boolean = false, val zoom: Float = 1f, val panX: Float = 0f, val panY: Float = 0f) {
    /** Pixels of the source per direction, after turning. */
    private fun turnedW(w: Float, h: Float) = if (turn % 2 == 0) w else h
    private fun turnedH(w: Float, h: Float) = if (turn % 2 == 0) h else w

    fun scale(w: Float, h: Float, outW: Float, outH: Float): Float {
        val a = outW / turnedW(w, h); val b = outH / turnedH(w, h)
        return (if (fit) min(a, b) else max(a, b)) * zoom
    }

    /** How far the picture reaches over the frame on each side. */
    fun slackX(w: Float, h: Float, outW: Float, outH: Float) = max(0f, (turnedW(w, h) * scale(w, h, outW, outH) - outW) / 2)
    fun slackY(w: Float, h: Float, outW: Float, outH: Float) = max(0f, (turnedH(w, h) * scale(w, h, outW, outH) - outH) / 2)

    /**
     * Source pixels -> frame pixels, both measured from the centre with y pointing down:
     * x' = a*x + b*y + tx, y' = c*x + d*y + ty. Returned as [a, b, tx, c, d, ty].
     */
    fun affine(w: Float, h: Float, outW: Float, outH: Float): FloatArray {
        val s = scale(w, h, outW, outH); val f = if (flip) -s else s
        val cos = intArrayOf(1, 0, -1, 0)[turn]; val sin = intArrayOf(0, 1, 0, -1)[turn]
        return floatArrayOf(
            f * cos, -f * sin, panX * slackX(w, h, outW, outH),
            s * sin, s * cos, panY * slackY(w, h, outW, outH),
        )
    }
}
