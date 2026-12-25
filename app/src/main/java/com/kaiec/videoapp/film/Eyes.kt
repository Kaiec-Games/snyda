package com.kaiec.videoapp.film

import android.content.Context
import android.graphics.ImageDecoder
import android.media.ExifInterface
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import androidx.core.net.toUri
import kotlinx.coroutines.CancellationException
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.UUID

/**
 * Looks at clips and photos for [Auto] and remembers what it has seen in a small file for each. Of a clip it decodes only
 * the pictures that are stored whole, about one per second, and a few after each to see how the camera moves.
 */
internal class Eyes(private val dir: File) {
    /** [ratio] = width by height as it is shown. */
    class View(val taken: Long?, val ratio: Float, val glances: List<Glance>)

    fun look(c: Context, m: Medium, go: () -> Unit): View {
        val f = File(dir, "${UUID.nameUUIDFromBytes(m.uri.toByteArray())}.$VERSION")
        if (f.exists()) runCatching { read(f) }.onSuccess { f.setLastModified(System.currentTimeMillis()); return it }
        val v = try { if (m.ms == 0L) photo(c, m) else clip(c, m, go) } catch (e: CancellationException) { throw e } catch (e: Exception) {
            // then it is taken for average; not remembered, as it may only be the decoders that are all in use
            android.util.Log.w("VideoApp", "can't look at clip", e); return View(null, 1f, emptyList())
        }
        dir.mkdirs(); val tmp = File(dir, "${newId()}.tmp"); write(tmp, v); if (!tmp.renameTo(f)) tmp.delete()
        return v
    }

    private fun write(f: File, v: View) = DataOutputStream(f.outputStream().buffered()).use { d ->
        d.writeLong(v.taken ?: Long.MIN_VALUE); d.writeFloat(v.ratio); d.writeInt(v.glances.size)
        for (g in v.glances) { d.writeLong(g.ms); d.writeFloat(g.sharp); d.writeFloat(g.light); d.writeFloat(g.speed); d.writeByte(g.sign.size); d.write(g.sign) }
    }
    private fun read(f: File) = DataInputStream(f.inputStream().buffered()).use { d ->
        View(d.readLong().takeIf { it != Long.MIN_VALUE }, d.readFloat(), List(d.readInt()) { Glance(d.readLong(), d.readFloat(), d.readFloat(), d.readFloat(), ByteArray(d.readUnsignedByte()).also(d::readFully)) })
    }

    private fun photo(c: Context, m: Medium): View {
        var ratio = 1f
        val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, m.uri.toUri())) { d, info, _ ->
            val w = info.size.width; val h = info.size.height; ratio = w.toFloat() / h; val k = Sight.SIDE.toFloat() / maxOf(w, h)
            d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.setTargetSize((w * k).toInt().coerceAtLeast(16), (h * k).toInt().coerceAtLeast(16))
        }
        val w = b.width; val h = b.height; val p = IntArray(w * h); b.getPixels(p, 0, w, 0, 0, w, h); b.recycle()
        val y = IntArray(w * h); val tint = LongArray(TINTS); val n = IntArray(TINTS)
        for (i in p.indices) {
            val r = p[i] shr 16 and 255; val g = p[i] shr 8 and 255; val u = p[i] and 255; val l = (77 * r + 150 * g + 29 * u) shr 8; y[i] = l
            val k = ((i / w) * 2 / h * 2 + i % w * 2 / w) * 2; tint[k] += ((u - l) * 0.56f).toLong(); tint[k + 1] += ((r - l) * 0.71f).toLong(); n[k]++
        }
        val taken = runCatching { c.contentResolver.openInputStream(m.uri.toUri())!!.use { s -> ExifInterface(s).getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL) } }.getOrNull()?.let { date(it, "yyyy:MM:dd HH:mm:ss", TimeZone.getDefault()) }
        return View(taken ?: asked(c, m), ratio, listOf(Sight.glance(0, Grey(w, h, y, IntArray(TINTS) { (tint[it] / maxOf(1, n[it / 2 * 2])).toInt() }))))
    }

    private fun date(s: String, pattern: String, zone: TimeZone) = runCatching { SimpleDateFormat(pattern, Locale.US).apply { timeZone = zone }.parse(s)!!.time }.getOrNull()?.takeIf { it > YEAR_2000 }

    /** What the gallery knows about it. */
    private fun asked(c: Context, m: Medium) = runCatching { c.contentResolver.query(m.uri.toUri(), arrayOf("datetaken"), null, null, null)?.use { if (it.moveToFirst() && !it.isNull(0)) it.getLong(0) else null } }.getOrNull()?.takeIf { it > YEAR_2000 }

    private fun clip(c: Context, m: Medium, go: () -> Unit): View {
        val x = MediaExtractor(); var codec: MediaCodec? = null
        try {
            x.setDataSource(c, m.uri.toUri(), null)
            val i = (0 until x.trackCount).first { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("video/") }
            val f = x.getTrackFormat(i); x.selectTrack(i)
            val turned = f.containsKey(MediaFormat.KEY_ROTATION) && f.getInteger(MediaFormat.KEY_ROTATION) % 180 != 0
            val ratio = (f.getInteger(MediaFormat.KEY_WIDTH).toFloat() / f.getInteger(MediaFormat.KEY_HEIGHT)).let { if (turned) 1 / it else it }
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible)
            val d = MediaCodec.createDecoderByType(f.getString(MediaFormat.KEY_MIME)!!); codec = d
            d.configure(f, null, null, 0); d.start()
            val out = ArrayList<Glance>(); val info = MediaCodec.BufferInfo(); val step = maxOf(if (m.ms > 10_000) 1500L else 900L, m.ms / MOST) * 1000
            var want = 0L; var after = 0; var first = 0L; var lastSync = -1L; var all = false; var idle = 0
            var from: Pair<Long, Grey>? = null
            /** The picture of the current place, and once the camera could be measured, what is known about it. */
            fun done(now: Pair<Long, Grey>?) {
                val a = from ?: return; from = null
                val s = if (now == null) 0f else Sight.shift(a.second, now.second) * 1_000_000f / (now.first - a.first)
                out += Sight.glance(a.first / 1000, a.second, s)
            }
            var end = false
            while (!end) {
                go()
                while (!all) {
                    val b = d.dequeueInputBuffer(0); if (b < 0) break
                    if (after == 0) {
                        // the next whole picture that is far enough from the last one
                        x.seekTo(want, MediaExtractor.SEEK_TO_NEXT_SYNC)
                        if (x.sampleTime <= lastSync) all = true
                        first = x.sampleTime; lastSync = first; want = first + step
                    }
                    val n = if (all) -1 else x.readSampleData(d.getInputBuffer(b)!!, 0)
                    if (n < 0) { d.queueInputBuffer(b, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); all = true }
                    else {
                        d.queueInputBuffer(b, 0, n, x.sampleTime, 0); after++
                        if (!x.advance() || x.sampleTime - first > MOVE || after >= 12 || x.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0) after = 0
                    }
                }
                var b = d.dequeueOutputBuffer(info, 5000)
                if (b == MediaCodec.INFO_TRY_AGAIN_LATER) check(++idle < 600) { "decoder stopped" }
                while (b != MediaCodec.INFO_TRY_AGAIN_LATER) {
                    idle = 0
                    if (b >= 0) {
                        end = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                        if (info.size > 0) {
                            val t = info.presentationTimeUs; val a = from
                            // a new place begins with a jump in time
                            if (a == null && (out.isEmpty() || t - out.last().ms * 1000 > step - 300_000) || a != null && t - a.first > MOVE + 50_000) { done(null); from = d.getOutputImage(b)?.let { t to grey(it) } }
                            else if (a != null && t - a.first >= MOVE * 2 / 3) done(d.getOutputImage(b)?.let { t to grey(it) })
                        }
                        d.releaseOutputBuffer(b, false)
                        if (end) break
                    }
                    b = d.dequeueOutputBuffer(info, 0)
                }
            }
            done(null)
            val taken = runCatching { MediaMetadataRetriever().use { it.setDataSource(c, m.uri.toUri()); it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DATE) } }.getOrNull()?.let { date(it, "yyyyMMdd'T'HHmmss.SSS'Z'", TimeZone.getTimeZone("UTC")) }
            return View(taken ?: asked(c, m), ratio, out)
        } finally { codec?.release(); x.release() }
    }

    /** Small and grey: averages along the lines, and only as many lines as needed. Ten bit pictures have two bytes per point. */
    private fun grey(im: Image): Grey = im.use {
        val r = im.cropRect; val big = maxOf(r.width(), r.height()); val k = (big / Sight.SIDE).coerceAtLeast(1); val w = r.width() / k; val h = r.height() / k
        val p = im.planes[0]; val deep = im.format == android.graphics.ImageFormat.YCBCR_P010; val wide = if (deep) 2 else p.pixelStride; val off = if (deep) 1 else 0
        val line = ByteArray(p.rowStride); val y = IntArray(w * h); val lines = minOf(2, k)
        for (j in 0 until h) for (l in 0 until lines) {
            p.buffer.position((r.top + j * k + l * k / 2) * p.rowStride); p.buffer.get(line, 0, minOf(line.size, p.buffer.remaining())); var a = r.left * wide + off
            for (i in 0 until w) { var s = 0; for (n in 0 until k) { s += line[a].toInt() and 255; a += wide }; y[j * w + i] += s }
        }
        // video reaches from 16 to 235
        for (i in y.indices) y[i] = ((y[i] / (k * lines) - 16) * 255 / 219).coerceIn(0, 255)
        val tint = IntArray(TINTS) { t ->
            val q = im.planes[1 + t % 2]; val cw = r.width() / 2; val ch = r.height() / 2; var s = 0; var n = 0
            for (j in 0 until 24) for (i in 0 until 24) {
                val a = (r.top / 2 + (t / 4) * ch / 2 + j * ch / 48) * q.rowStride + (r.left / 2 + (t / 2 % 2) * cw / 2 + i * cw / 48) * q.pixelStride + off
                if (a < q.buffer.limit()) { s += (q.buffer.get(a).toInt() and 255) - 128; n++ }
            }
            if (n == 0) 0 else s / n
        }
        Grey(w, h, y, tint)
    }

    private companion object {
        /** So long the camera is watched, in microseconds. */
        const val MOVE = 70_000L
        /** Most places in one clip. */
        const val MOST = 60
        const val YEAR_2000 = 946_684_800_000L
        /** Raise when something is measured differently. */
        const val VERSION = 1
    }
}
