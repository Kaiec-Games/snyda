@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp.film

import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import com.kaiec.videoapp.music.RATE
import java.nio.ByteBuffer

/** Adds voices and noises to the music while it is played or exported, so that there is no file to be made again after each change. */
internal class MixProcessor(private val mix: Voice.Mix) : BaseAudioProcessor() {
    private var at = 0
    private val l = FloatArray(Voice.BLOCK); private val r = FloatArray(Voice.BLOCK); private val s = ShortArray(Voice.BLOCK * 2)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.channelCount != 2 || inputAudioFormat.sampleRate != RATE) throw AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        return inputAudioFormat
    }

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) { at = (streamMetadata.positionOffsetUs * RATE / 1_000_000).toInt() }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val frames = inputBuffer.remaining() / 4; if (frames == 0) return
        val input = inputBuffer.asShortBuffer(); val out = replaceOutputBuffer(frames * 4); val to = out.asShortBuffer(); var left = frames
        while (left > 0) {
            val n = minOf(left, Voice.BLOCK); input.get(s, 0, n * 2)
            for (i in 0 until n) { l[i] = s[2 * i] / 32767f; r[i] = s[2 * i + 1] / 32767f }
            mix.run(l, r, at, n)
            for (i in 0 until n) { s[2 * i] = (l[i].coerceIn(-1f, 1f) * 32767).toInt().toShort(); s[2 * i + 1] = (r[i].coerceIn(-1f, 1f) * 32767).toInt().toShort() }
            to.put(s, 0, n * 2); at += n; left -= n
        }
        inputBuffer.position(inputBuffer.limit()); out.position(0); out.limit(frames * 4)
    }
}
