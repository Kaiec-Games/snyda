package com.kaiec.videoapp.film

import android.content.Context
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Listens to clips and remembers how loud they are, in pieces of [PIECE] ms, because of a long clip often only
 * a little is used. What is known is kept in a small file per clip.
 */
internal class Loudness(private val dir: File) {
    private class Piece(val levels: ByteArray, val peaks: ByteArray)
    private val known = ConcurrentHashMap<String, ConcurrentHashMap<Int, Piece>>()
    /** Clips that can't be listened to; they are played as they are. */
    private val deaf = ConcurrentHashMap.newKeySet<String>()

    private fun file(uri: String) = File(dir, "${UUID.nameUUIDFromBytes(uri.toByteArray())}.$VERSION")
    private fun of(uri: String) = known.getOrPut(uri) {
        val m = ConcurrentHashMap<Int, Piece>(); val f = file(uri)
        if (f.exists()) runCatching { DataInputStream(f.inputStream().buffered()).use { d -> while (d.available() > 0) { val i = d.readInt(); m[i] = Piece(ByteArray(STEPS).also(d::readFully), ByteArray(STEPS).also(d::readFully)) } }; f.setLastModified(System.currentTimeMillis()) }
        m
    }

    /** Which pieces have to be listened to before [heard] can tell anything. */
    fun missing(uri: String, parts: List<LongRange>): List<Int> = if (uri in deaf) emptyList() else of(uri).let { m -> parts.flatMap { (it.first / PIECE).toInt()..(it.last / PIECE).toInt() }.distinct().filter { !m.containsKey(it) }.sorted() }

    fun canHear(uri: String) = uri !in deaf

    /** What is heard in these parts of a clip (ms); null if nothing is. */
    fun heard(uri: String, parts: List<LongRange>): Balance.Heard? {
        val m = of(uri); val levels = ArrayList<Byte>(); val peaks = ArrayList<Byte>()
        for (p in parts) for (s in p.first / Balance.STEP..p.last / Balance.STEP) m[(s / STEPS).toInt()]?.let { levels += it.levels[(s % STEPS).toInt()]; peaks += it.peaks[(s % STEPS).toInt()] }
        return Balance.judge(levels, peaks)
    }

    /** The levels from the beginning of a clip on; silent where nothing is known. */
    fun levels(uri: String, ms: Long): ByteArray { val m = of(uri); return ByteArray((ms / Balance.STEP).toInt() + 1) { m[it / STEPS]?.levels?.get(it % STEPS) ?: -127 } }

    /** [go] throws when nobody wants to know any more. */
    fun listen(c: Context, uri: String, pieces: List<Int>, go: () -> Unit) {
        val m = of(uri)
        try {
            var i = 0
            while (i < pieces.size) {
                // pieces that follow each other in one go
                var n = 1; while (i + n < pieces.size && pieces[i + n] == pieces[i] + n && n < 30) n++
                val first = pieces[i]; val meter = Balance.Meter(first * PIECE, n * STEPS)
                decode(c, uri, first * PIECE * 1000, (first + n) * PIECE * 1000, go, meter)
                val l = meter.levels; val p = meter.peaks
                for (k in 0 until n) m[first + k] = Piece(l.copyOfRange(k * STEPS, (k + 1) * STEPS), p.copyOfRange(k * STEPS, (k + 1) * STEPS))
                i += n
            }
            dir.mkdirs(); val tmp = File(dir, "${newId()}.tmp")
            DataOutputStream(tmp.outputStream().buffered()).use { d -> for ((k, x) in m) { d.writeInt(k); d.write(x.levels); d.write(x.peaks) } }
            if (!tmp.renameTo(file(uri))) tmp.delete()
        } catch (e: CancellationException) { throw e } catch (e: Exception) { android.util.Log.w("VideoApp", "can't listen to clip", e); deaf += uri }
    }

    private fun decode(c: Context, uri: String, fromUs: Long, toUs: Long, go: () -> Unit, meter: Balance.Meter) {
        val x = MediaExtractor(); var codec: MediaCodec? = null
        try {
            x.setDataSource(c, uri.toUri(), null)
            val i = (0 until x.trackCount).first { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") }
            val f = x.getTrackFormat(i); x.selectTrack(i); x.seekTo(fromUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val d = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!); codec = d
            d.configure(f, null, null, 0); d.start()
            var channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT); var rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            val info = MediaCodec.BufferInfo(); var all = false; var pcm = ShortArray(0); var idle = 0
            while (true) {
                go()
                // whatever fits at once, waiting for each packet takes ten times as long
                while (!all) {
                    val b = d.dequeueInputBuffer(0); if (b < 0) break
                    val n = x.readSampleData(d.getInputBuffer(b)!!, 0)
                    if (n < 0 || x.sampleTime >= toUs) { d.queueInputBuffer(b, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); all = true } else { d.queueInputBuffer(b, 0, n, x.sampleTime, 0); x.advance() }
                }
                var b = d.dequeueOutputBuffer(info, 5000)
                if (b == MediaCodec.INFO_TRY_AGAIN_LATER) check(++idle < 1000) { "decoder stopped" }
                while (b != MediaCodec.INFO_TRY_AGAIN_LATER) {
                    idle = 0
                    if (b == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) d.outputFormat.let { channels = it.getInteger(MediaFormat.KEY_CHANNEL_COUNT); rate = it.getInteger(MediaFormat.KEY_SAMPLE_RATE) }
                    if (b >= 0) {
                        if (info.size > 0) {
                            val s = d.getOutputBuffer(b)!!.apply { position(info.offset); limit(info.offset + info.size) }.order(ByteOrder.nativeOrder()).asShortBuffer(); val n = s.remaining()
                            if (pcm.size < n) pcm = ShortArray(n); s.get(pcm, 0, n); meter.add(info.presentationTimeUs, pcm, n / channels, channels, rate)
                        }
                        d.releaseOutputBuffer(b, false)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) return
                    }
                    b = d.dequeueOutputBuffer(info, 0)
                }
            }
        } finally { codec?.release(); x.release() }
    }

    private companion object {
        const val PIECE = 10_000L
        const val STEPS = (PIECE / Balance.STEP).toInt()
        /** Raise when levels are measured differently. */
        const val VERSION = 1
    }
}
