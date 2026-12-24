package com.kaiec.videoapp.film

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.core.content.FileProvider
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.EncodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.common.BitMatrix
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.zip.Deflater
import java.util.zip.Inflater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Passing templates on, without a server: as a file, or as a QR code from screen to camera. Both carry
 * a filmscript. What others send is data only and never trusted: sizes are limited, pictures are
 * decoded and saved anew, and names never become paths.
 */
object Share {
    const val EXTENSION = "filmscript"

    /** The template as text, stickers included. */
    suspend fun text(c: Context, t: Film): String = withContext(Dispatchers.IO) {
        val stickers = t.scenes.flatMap { it.layers }.filter { it.shape == null }.mapNotNull { it.image }.distinct().mapNotNull { name ->
            val b = BitmapFactory.decodeFile(File(MyTemplates.stickersDir(t.id), name).path) ?: return@mapNotNull null
            // WebP keeps transparency and is much smaller than PNG
            @Suppress("DEPRECATION") name to ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.WEBP, 88, it) }.toByteArray()
        }.toMap()
        Script.write(t, stickers, "image/webp") { c.getString(it.res) }.toString()
    }

    fun send(c: Context, t: Film, text: String, title: String) {
        val dir = File(c.cacheDir, "share").apply { deleteRecursively(); mkdirs() }
        val name = t.name.map { if (it.isLetterOrDigit() || it in " -_") it else '_' }.joinToString("").trim().ifEmpty { "template" }
        val file = File(dir, "$name.$EXTENSION").apply { writeText(text) }
        val uri = FileProvider.getUriForFile(c, "${c.packageName}.share", file)
        val send = Intent(Intent.ACTION_SEND).setType("application/octet-stream").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        send.clipData = android.content.ClipData.newRawUri(null, uri)
        // The app itself takes in templates too, but not its own
        c.startActivity(Intent.createChooser(send, title).putExtra(Intent.EXTRA_EXCLUDE_COMPONENTS, arrayOf(android.content.ComponentName(c, com.kaiec.videoapp.ReceiveActivity::class.java))))
    }

    /** Null when the file can't be read or is too large. */
    suspend fun open(c: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            c.contentResolver.openInputStream(uri)!!.use { s ->
                val out = ByteArrayOutputStream(); val buf = ByteArray(64 * 1024)
                while (true) { val n = s.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > Script.MAX_FILE) return@withContext null }
                out.toString("UTF-8").removePrefix("\uFEFF")
            }
        }.onFailure { android.util.Log.e("VideoApp", "open", it) }.getOrNull()
    }

    /** Saves the stickers that came along. Those that aren't pictures disappear from the template. */
    suspend fun unpack(film: Film, pictures: Map<String, ByteArray>): Film = withContext(Dispatchers.IO) {
        val good = pictures.filter { (name, bytes) ->
            runCatching {
                val b = ImageDecoder.decodeBitmap(ImageDecoder.createSource(ByteBuffer.wrap(bytes))) { d, info, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE; d.setTargetSampleSize((maxOf(info.size.width, info.size.height) / 1024).coerceAtLeast(1))
                }
                File(Films.stickersDir(film.id), name).outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
            }.onFailure { android.util.Log.e("VideoApp", "sticker", it) }.isSuccess
        }.keys
        film.copy(scenes = film.scenes.map { s -> s.copy(layers = s.layers.filter { it.image == null || it.image in good }) })
    }

    // ---- QR code

    private const val HEAD = "FILMSCRIPT1:"
    /** Larger codes have such small squares that cameras struggle with them on a phone's screen. */
    private const val MAX_CODE = 2300

    /** What the code says, or null when the template is too large for one. */
    fun code(text: String): String? {
        if (text.length > 60_000) return null
        val d = Deflater(9, true); d.setInput(text.toByteArray()); d.finish()
        val out = ByteArrayOutputStream(); val buf = ByteArray(4096); while (!d.finished()) out.write(buf, 0, d.deflate(buf)); d.end()
        return (HEAD + Base45.encode(out.toByteArray())).takeIf { it.length <= MAX_CODE }
    }

    /** The filmscript in a scanned code; null for all other codes. */
    fun decode(code: String): String? {
        if (!code.startsWith(HEAD)) return null
        return runCatching {
            val i = Inflater(true); i.setInput(Base45.decode(code.substring(HEAD.length)))
            val out = ByteArrayOutputStream(); val buf = ByteArray(8192)
            while (!i.finished()) { val n = i.inflate(buf); if (n == 0) break; out.write(buf, 0, n); if (out.size() > Script.MAX_TEXT) return null }
            i.end(); out.toString("UTF-8")
        }.getOrNull()
    }

    fun matrix(code: String): BitMatrix = QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.L, EncodeHintType.MARGIN to 4))

    /** What a QR code in the picture says. */
    fun scan(image: LuminanceSource): String? = runCatching { QRCodeReader().decode(BinaryBitmap(HybridBinarizer(image)), mapOf(DecodeHintType.TRY_HARDER to true)).text }.getOrNull()
}

/** RFC 9285: bytes in the 45 characters that QR codes store most tightly. */
internal object Base45 {
    private const val SIGNS = "0123456789ABCDEFGHIJKLMNOPQRSTUVWXYZ $%*+-./:"
    fun encode(b: ByteArray) = buildString {
        for (i in b.indices step 2) {
            var n = b[i].toInt() and 255; val two = i + 1 < b.size
            if (two) n = n * 256 + (b[i + 1].toInt() and 255)
            repeat(if (two) 3 else 2) { append(SIGNS[n % 45]); n /= 45 }
        }
    }
    fun decode(s: String): ByteArray {
        val out = ByteArrayOutputStream()
        for (part in s.chunked(3)) {
            require(part.length > 1); var n = 0
            for (c in part.reversed()) { val v = SIGNS.indexOf(c); require(v >= 0); n = n * 45 + v }
            require(n < if (part.length == 3) 65536 else 256)
            if (part.length == 3) out.write(n shr 8); out.write(n and 255)
        }
        return out.toByteArray()
    }
}
