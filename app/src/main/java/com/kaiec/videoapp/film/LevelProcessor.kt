@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp.film

import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.tanh

/** Sets the volume of a clip. Raised peaks are bent instead of cut, and leave room for the music. */
internal class LevelProcessor(private val gain: Float) : BaseAudioProcessor() {
    private var s = ShortArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat = if (gain == 1f) AudioProcessor.AudioFormat.NOT_SET else inputAudioFormat

    override fun queueInput(inputBuffer: ByteBuffer) {
        val n = inputBuffer.remaining() / 2; if (n == 0) return
        if (s.size < n) s = ShortArray(n)
        val x = s; val g = gain; inputBuffer.asShortBuffer().get(x, 0, n)
        for (i in 0 until n) { val v = x[i] * g / 32768f; x[i] = ((if (g > 1f) bend(v) else v) * 32767).toInt().toShort() }
        val out = replaceOutputBuffer(n * 2); out.asShortBuffer().put(x, 0, n); out.position(0); out.limit(n * 2); inputBuffer.position(inputBuffer.limit())
    }

    private fun bend(x: Float): Float { val a = abs(x); return if (a <= KNEE) x else (KNEE + (TOP - KNEE) * tanh((a - KNEE) / (TOP - KNEE))) * (if (x < 0) -1 else 1) }
    private companion object { const val KNEE = 0.6f; const val TOP = 0.9f }
}
