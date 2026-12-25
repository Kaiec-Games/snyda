@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp.film

import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer

/**
 * Makes the sound of a clip exactly as long as its card, which begins at [at]. In most videos sound and picture
 * differ by a little, and the player doesn't make up for that: the sound is its clock, so when some is missing it
 * waits forever at a later change from video to photo. [late] is how much later than the picture the sound of the
 * first clip begins, [from] where in the film playing was started last. [end] is where in the card the sound of the
 * clip ends. The player only says so when the next card begins, but by then the silence has to be there. [slack] is by how much
 * the sound may fall short of that.
 */
internal class Exactly(private val ms: Long, private val at: Long = 0, private val late: Long = 0, private val end: Long = ms, private val slack: Long = 50, private val from: () -> Long = { 0 }) : BaseAudioProcessor() {
    /** Bytes still to come, and how many of them are silence before the sound begins. */
    private var left = 0L; private var lead = 0L
    private var any = false; private var ended = false
    /** So many bytes before the end there is no more sound to wait for. */
    private var rest = 0L

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat) = inputAudioFormat

    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        val offset = streamMetadata.positionOffsetUs
        // Where playing begins, the player itself knows from when on there is sound. Later cards simply follow
        // each other, so a sound that begins late needs silence first.
        if (from() - at in 0 until ms) { lead = 0; left = bytes(ms * 1000 - maxOf(offset, late * 1000)) } else { lead = bytes(offset); left = bytes(ms * 1000) }
        rest = bytes((ms - end + minOf(slack, end / 2)) * 1000)
        any = false; ended = false
    }

    private fun bytes(us: Long) = us.coerceAtLeast(0) * inputAudioFormat.sampleRate / 1_000_000 * inputAudioFormat.bytesPerFrame

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) { if (short && left <= rest && !hasPendingOutput()) silence(left); return }
        any = true
        if (lead > 0 && left > 0) { lead -= silence(lead); return }
        val n = minOf(left, inputBuffer.remaining().toLong()).toInt(); val end = inputBuffer.limit()
        if (n > 0) { inputBuffer.limit(inputBuffer.position() + n); replaceOutputBuffer(n).put(inputBuffer).flip(); left -= n }
        inputBuffer.limit(end); inputBuffer.position(end)
    }

    private fun silence(most: Long): Int {
        val n = minOf(most, left, 1L shl 15).toInt(); val b = replaceOutputBuffer(n)
        repeat(n) { b.put(0) }; b.flip(); left -= n
        return n
    }

    override fun onQueueEndOfStream() { ended = true }
    /** A card that was left by a jump gets no more sound, so it mustn't be filled up either. */
    private val short get() = any && left > 0
    override fun getOutput(): ByteBuffer { if (ended && short && !hasPendingOutput()) silence(left); return super.getOutput() }
    override fun isEnded() = super.isEnded() && !short
    override fun onReset() { left = 0; lead = 0; rest = 0; any = false; ended = false }
}
