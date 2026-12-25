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

    /** A piece of a recording at a place in the film. [gain] evens out quiet recordings. */
    class Take(val piece: Speech, val pcm: ShortBuffer, val gain: Float = level(pcm))

    /** The recording without loading it into memory. */
    fun open(f: File): ShortBuffer = RandomAccessFile(f, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }.order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()

    /** Up to full height, but don't blow up silence; all pieces of a recording get the same gain. */
    fun level(pcm: ShortBuffer): Float {
        var peak = 1; val a = ShortArray(8192); val b = pcm.duplicate(); b.rewind()
        while (b.hasRemaining()) { val n = minOf(a.size, b.remaining()); b.get(a, 0, n); for (i in 0 until n) peak = max(peak, abs(a[i].toInt())) }
        return minOf(0.85f / (peak / 32768f), 6f) / 32768f
    }

    /**
     * Lays voices and noises over the music. While someone speaks the music steps back and returns softly. Computes
     * any part of the film, so it can work while the film is playing. [room] is how loud the music may be because of the
     * clips, see [Balance.room].
     */
    class Mix(private val musicGain: Float, private val takes: List<Take>, private val hits: List<com.kaiec.videoapp.music.Hit> = emptyList(), private val room: FloatArray? = null) {
        private var duck = 1f; private var next = -1
        private val speech = FloatArray(BLOCK); private val talking = BooleanArray(BLOCK)

        /** [l] and [r] hold [n] samples of the music from [start] on, at most [BLOCK]. */
        fun run(l: FloatArray, r: FloatArray, start: Int, n: Int) {
            speech.fill(0f, 0, n); talking.fill(false, 0, n)
            for (t in takes) {
                val p = t.piece; val from = (p.at * RATE / 1000).toInt(); val src = (p.from * RATE / 1000).toInt()
                val len = minOf(((p.to - p.from) * RATE / 1000).toInt(), t.pcm.limit() - src)
                for (i in max(0, start - from) until minOf(len, start + n - from)) {
                    speech[from + i - start] += t.pcm.get(src + i) * t.gain * minOf(1f, i / FADE, (len - i) / FADE); talking[from + i - start] = true
                }
            }
            // after a jump, and at the beginning
            if (start != next) duck = if (talking[0]) DUCK else 1f
            next = start + n
            for (i in 0 until n) {
                duck += if (talking[i]) (DUCK - duck) * DOWN else (1f - duck) * UP
                val g = musicGain * if (room == null) duck else minOf(duck, room.at(start + i))
                l[i] = l[i] * g + speech[i]; r[i] = r[i] * g + speech[i]
            }
            if (hits.isNotEmpty()) {
                for (h in hits) h.mix(l, r, start, n)
                // several at once may be too loud: bend instead of cut
                for (i in 0 until n) { l[i] = soft(l[i]); r[i] = soft(r[i]) }
            }
        }

        private fun FloatArray.at(sample: Int): Float {
            val x = sample * (1000f / RATE / Balance.GRID); val i = x.toInt()
            return if (i + 1 >= size) last() else this[i] + (this[i + 1] - this[i]) * (x - i)
        }
    }

    const val BLOCK = 4096
    private const val DOWN = 1f / (RATE * 0.05f)
    private const val UP = 1f / (RATE * 0.35f)
    private const val FADE = RATE / 200f
    private fun soft(x: Float): Float { val a = abs(x); return if (a <= 0.8f) x else (0.8f + 0.2f * kotlin.math.tanh((a - 0.8f) / 0.2f)) * (if (x < 0) -1 else 1) }
    private const val DUCK = 0.3f
}
