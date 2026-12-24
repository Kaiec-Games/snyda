package com.kaiec.videoapp.music

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** 16 bit stereo at [RATE], written block by block. The number of [frames] goes into the header first. */
class WavWriter(file: File, frames: Int) : Closeable {
    private val out = run { file.parentFile?.mkdirs(); BufferedOutputStream(file.outputStream(), 1 shl 16) }

    init {
        out.write(ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).put("RIFF".toByteArray()).putInt(36 + frames * 4).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(2).putInt(RATE).putInt(RATE * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(frames * 4).array())
    }

    fun write(l: FloatArray, r: FloatArray, n: Int) {
        val b = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) { b.putShort((l[i].coerceIn(-1f, 1f) * 32767).toInt().toShort()); b.putShort((r[i].coerceIn(-1f, 1f) * 32767).toInt().toShort()) }
        out.write(b.array())
    }

    override fun close() = out.close()
}

/** Reads what [WavWriter] wrote. */
class WavReader(file: File) : Closeable {
    private val input = DataInputStream(file.inputStream()).also { it.readFully(ByteArray(44)) }

    /** Fills [n] samples; silence after the end. */
    fun read(l: FloatArray, r: FloatArray, n: Int) {
        val a = ByteArray(n * 4); var p = 0
        while (p < a.size) { val k = input.read(a, p, a.size - p); if (k < 0) break; p += k }
        val b = ByteBuffer.wrap(a).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) { l[i] = b.short / 32767f; r[i] = b.short / 32767f }
    }

    override fun close() = input.close()
}
