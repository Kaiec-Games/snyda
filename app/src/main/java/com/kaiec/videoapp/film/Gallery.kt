package com.kaiec.videoapp.film

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Whatever is filmed or finished in the app also lies in the gallery, like pictures of any camera. */
object Gallery {
    /** Finished films. */
    val FILMS = Environment.DIRECTORY_MOVIES + "/Snyda"
    /** What was taken with the camera. */
    val CAMERA = Environment.DIRECTORY_DCIM + "/Snyda"

    fun name(ending: String) = "Snyda-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + "." + ending

    fun entry(ending: String, folder: String = CAMERA, name: String = name(ending)) = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, name); put(MediaStore.MediaColumns.MIME_TYPE, if (ending == "jpg") "image/jpeg" else "video/mp4")
        put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
    }

    /** Copies a finished video. */
    suspend fun save(c: Context, file: File, folder: String): Uri = withContext(Dispatchers.IO) {
        val uri = checkNotNull(c.contentResolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, entry("mp4", folder).apply { put(MediaStore.MediaColumns.IS_PENDING, 1) }))
        try { c.contentResolver.openOutputStream(uri)!!.use { o -> file.inputStream().use { it.copyTo(o) } } }
        catch (e: Exception) { c.contentResolver.delete(uri, null, null); throw e }
        c.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        uri
    }
}
