package com.kaiec.videoapp.film

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.kaiec.videoapp.music.RATE
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.nio.channels.FileChannel
import kotlin.math.abs
import kotlin.math.max

/** Voice recordings are raw 16 bit mono at [RATE], so mixing needs no decoder. */
object Voice {
    /** Records until [running] turns false or [maxMs] is reached. Needs the microphone permission. */
    @SuppressLint("MissingPermission")
    suspend fun record(out: File, maxMs: Long, running: () -> Boolean, onLevel: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(min, RATE / 5 * 2))
        try {
            check(r.state == AudioRecord.STATE_INITIALIZED) { "microphone not available" }
            r.startRecording()
            val buf = ShortArray(RATE / 25)
            var left = maxMs * RATE / 1000
            out.outputStream().buffered().use { o ->
                while (currentCoroutineContext().isActive && running() && left > 0) {
                    val n = r.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                    if (n <= 0) error("microphone stopped ($n)")
                    val bytes = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
                    var peak = 0
                    for (i in 0 until n) { bytes.putShort(buf[i]); peak = max(peak, abs(buf[i].toInt())) }
                    o.write(bytes.array()); left -= n
                    onLevel(peak / 32768f)
                }
            }
        } finally { runCatching { r.stop() }; r.release() }
    }

    fun read(f: File): ShortArray {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return ShortArray(b.remaining()).also { b.get(it) }
    }

    /** The quietest moment close to [ms], so that a cut doesn't go through a word. */
    fun pauseNear(pcm: ShortArray, ms: Long, reach: Long = PAUSE_REACH): Long {
        val win = 60L; var best = ms; var least = Double.MAX_VALUE
        for (t in ms - reach..ms + reach step 10) {
            val a = ((t - win / 2) * RATE / 1000).toInt(); val b = ((t + win / 2) * RATE / 1000).toInt()
            if (a < 0 || b > pcm.size) continue
            var sum = 0.0; for (i in a until b) sum += pcm[i].toDouble() * pcm[i]
            // among equally quiet spots take the closest one
            val score = kotlin.math.sqrt(sum / (b - a)) + 20 + abs(t - ms) * 0.05
            if (score < least) { least = score; best = t }
        }
        return best
    }

    /** A piece of a recording at a place in the film. */
    class Take(val piece: Speech, val pcm: ShortBuffer)

    /** The recording without loading it into memory. */
    fun open(f: File): ShortBuffer = RandomAccessFile(f, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()

    /**
     * Lays voices over the music, block by block. While someone speaks the music steps back and returns
     * softly. [music] fills the next samples, or is null when there is none.
     */
    fun mix(music: ((FloatArray, FloatArray, Int) -> Unit)?, musicGain: Float, takes: List<Take>, durationMs: Long, hits: List<com.kaiec.videoapp.music.Hit> = emptyList(), sink: (FloatArray, FloatArray, Int) -> Unit) {
        val size = (durationMs * RATE / 1000).toInt()
        // even out quiet recordings, but don't blow up silence; all pieces of a recording get the same gain
        val gains = takes.associate { it.piece.file to it.pcm }.mapValues { (_, pcm) ->
            var peak = 1; for (i in 0 until pcm.limit()) peak = max(peak, abs(pcm.get(i).toInt()))
            minOf(0.85f / (peak / 32768f), 6f) / 32768f
        }
        val l = FloatArray(RATE); val r = FloatArray(RATE); val speech = FloatArray(RATE); val talking = BooleanArray(RATE)
        val down = 1f / (RATE * 0.05f); val up = 1f / (RATE * 0.35f); val fade = RATE / 200f
        var duck = 1f; var start = 0
        while (start < size) {
            val n = minOf(RATE, size - start)
            speech.fill(0f); talking.fill(false)
            for (t in takes) {
                val p = t.piece; val from = (p.at * RATE / 1000).toInt(); val src = (p.from * RATE / 1000).toInt()
                val len = minOf(((p.to - p.from) * RATE / 1000).toInt(), t.pcm.limit() - src, size - from)
                val gain = gains.getValue(p.file)
                for (i in max(0, start - from) until minOf(len, start + n - from)) {
                    speech[from + i - start] += t.pcm.get(src + i) * gain * minOf(1f, i / fade, (len - i) / fade); talking[from + i - start] = true
                }
            }
            if (start == 0 && talking[0]) duck = DUCK
            l.fill(0f); r.fill(0f); music?.invoke(l, r, n)
            for (i in 0 until n) {
                duck += if (talking[i]) (DUCK - duck) * down else (1f - duck) * up
                val g = musicGain * duck
                l[i] = l[i] * g + speech[i]; r[i] = r[i] * g + speech[i]
            }
            if (hits.isNotEmpty()) {
                for (h in hits) h.mix(l, r, start, n)
                // several at once may be too loud: bend instead of cut
                for (i in 0 until n) { l[i] = soft(l[i]); r[i] = soft(r[i]) }
            }
            sink(l, r, n); start += n
        }
    }

    private fun soft(x: Float): Float { val a = abs(x); return if (a <= 0.8f) x else (0.8f + 0.2f * kotlin.math.tanh((a - 0.8f) / 0.2f)) * (if (x < 0) -1 else 1) }
    private const val DUCK = 0.3f
}
