package com.kaiec.videoapp.music

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.channels.FileChannel
import kotlin.math.abs
import kotlin.math.max

/**
 * 16 bit stereo at [RATE], made of blocks. After the sound follows a list of them, which players ignore: name, length
 * and loudness of each. So the next version of a piece can copy what it has in common with this one, and [level] tells
 * how loud to play it without touching the sound again.
 */
internal object WavFile {
    class Block(val file: File, val at: Long, val name: String, val frames: Int, val peak: Float)
    private const val HEAD = 44
    private const val LIST = 0x736e7964 // "snyd"

    private fun head(frames: Int) = ByteBuffer.allocate(HEAD).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt(36 + frames * 4).put("WAVEfmt ".toByteArray()).putInt(16)
        .putShort(1).putShort(2).putInt(RATE).putInt(RATE * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(frames * 4).array()

    class Writer(private val out: FileOutputStream) {
        val blocks = ArrayList<Block>(); private val old = HashMap<File, FileChannel>()
        fun add(name: String, l: FloatArray, r: FloatArray) {
            // single values into a buffer take ten times as long on Android
            val s = ShortArray(l.size * 2); var peak = 0f
            for (i in l.indices) { s[2 * i] = (l[i].coerceIn(-1f, 1f) * 32767).toInt().toShort(); s[2 * i + 1] = (r[i].coerceIn(-1f, 1f) * 32767).toInt().toShort(); peak = max(peak, max(abs(l[i]), abs(r[i]))) }
            out.write(ByteBuffer.allocate(s.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { it.asShortBuffer().put(s) }.array())
            blocks += Block(File(""), 0, name, l.size, peak)
        }
        fun copy(b: Block) {
            val from = old.getOrPut(b.file) { FileInputStream(b.file).channel }; var done = 0L; val size = b.frames * 4L
            while (done < size) { val n = from.transferTo(b.at + done, size - done, out.channel); check(n > 0) { "soundtrack cut off" }; done += n }
            blocks += b
        }
        fun close() = old.values.forEach { it.close() }
    }

    fun write(f: File, frames: Int, make: (Writer) -> Unit) {
        f.parentFile?.mkdirs()
        FileOutputStream(f).use { out ->
            out.write(head(frames)); val w = Writer(out); try { make(w) } finally { w.close() }
            check(w.blocks.sumOf { it.frames } == frames)
            DataOutputStream(out.buffered()).apply { writeInt(LIST); for (b in w.blocks) { writeUTF(b.name); writeInt(b.frames); writeFloat(b.peak) }; flush() }
        }
    }

    /** Empty if the file is none of ours or was deleted meanwhile. */
    fun blocks(f: File): List<Block> = runCatching {
        RandomAccessFile(f, "r").use { x ->
            x.seek(40); val size = Integer.reverseBytes(x.readInt()).toLong(); x.seek(HEAD + size); val rest = ByteArray((x.length() - HEAD - size).toInt()); x.readFully(rest)
            val d = DataInputStream(rest.inputStream()); check(d.readInt() == LIST); var at = HEAD.toLong(); val out = ArrayList<Block>()
            while (d.available() > 0) { val b = Block(f, at, d.readUTF(), d.readInt(), d.readFloat()); out += b; at += b.frames * 4L }
            out
        }
    }.getOrDefault(emptyList())

    /** Brings the loudest moment of every piece to the same height. */
    fun level(f: File): Float = blocks(f).maxOfOrNull { it.peak }?.let { 0.84f / max(it, 1e-6f) } ?: 1f

    /** Silence takes no space: the file system only notes that there is nothing. */
    fun silence(f: File, frames: Int) { f.parentFile?.mkdirs(); RandomAccessFile(f, "rw").use { it.write(head(frames)); it.setLength(HEAD + frames * 4L) } }

    fun read(f: File): Bus = DataInputStream(FileInputStream(f).buffered()).use { d ->
        val h = ByteBuffer.wrap(ByteArray(HEAD).also(d::readFully)).order(ByteOrder.LITTLE_ENDIAN); val n = h.getInt(40) / 4
        val s = ShortArray(n * 2); ByteBuffer.wrap(ByteArray(n * 4).also(d::readFully)).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer().get(s)
        Bus(n).also { b -> for (i in 0 until n) { b.l[i] = s[2 * i] / 32767f; b.r[i] = s[2 * i + 1] / 32767f } }
    }
}
