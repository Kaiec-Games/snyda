package com.kaiec.videoapp.film

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import android.webkit.MimeTypeMap
import androidx.core.net.toUri
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject

/**
 * The file format: a zip with snyda.json (how much there is) and one folder per film or template, like
 * in [Store] but with the clips from the gallery inside. film.json comes last in its folder, so what
 * arrives with one is complete, even when the end of the file is missing.
 */
internal object Archive {
    private const val HEAD = "snyda.json"
    private const val FILM = "film.json"
    private const val MAX_JSON = 8 shl 20
    private val KINDS = listOf("frames", "stickers", "voice")
    /** The only names accepted; none of them can lead out of the folder. */
    private val NAME = Regex("(films|templates)/([A-Za-z0-9_-]{1,64})/(?:(frames|stickers|voice)/)?([A-Za-z0-9_-][A-Za-z0-9._-]{0,127})")

    /** [folder] is "films" or "templates", [dir] where the film's own files are. */
    class Item(val folder: String, val film: Film, val dir: File)
    /** [bad] = unreadable films, [expected] = how many the file says it holds. */
    class Content(val items: List<Item>, val bad: Int, val expected: Int)
    class NoBackup : IOException()

    private fun Item.own(name: String) = KINDS.map { File(File(dir, it), name) }.plus(File(dir, name)).firstOrNull { it.isFile }
    private fun String.isFile() = startsWith("file:")

    /** Clips that lie outside the film's folder. */
    fun clips(film: Film) = film.scenes.mapNotNull { it.uri }.filter { !it.isFile() }.distinct()
    fun ownFiles(i: Item) = i.film.files().mapNotNull { i.own(it) }

    /** Returns how many clips could not be read. [open] gives a clip and the ending for its name. */
    fun write(out: OutputStream, items: List<Item>, open: (String) -> Pair<InputStream, String>?, onBytes: (Int) -> Unit = {}): Int {
        var missing = 0
        ZipOutputStream(out.buffered(1 shl 16)).use { z ->
            fun put(name: String, squeeze: Boolean, from: InputStream) {
                z.setLevel(if (squeeze) 1 else 0); z.putNextEntry(ZipEntry(name)); from.use { it.pour(z, onBytes) }; z.closeEntry()
            }
            put(HEAD, true, JSONObject().put("snyda", 1).put("films", items.size).toString().byteInputStream())
            for (i in items) {
                val at = "${i.folder}/${i.film.id}/"
                for (f in ownFiles(i)) put(at + f.relativeTo(i.dir).invariantSeparatorsPath, f.extension in listOf("pcm", "wav"), f.inputStream())
                val names = clips(i.film).associateWith { uri ->
                    val clip = open(uri)
                    // the card stays and says that its clip is missing
                    if (clip == null) { missing++; "clip-missing" } else "clip-${newId()}.${clip.second}".also { put(at + it, false, clip.first) }
                }
                val film = i.film.copy(spare = emptyList(), scenes = i.film.scenes.map { s -> s.copy(uri = s.uri?.let { names[it] ?: it.substringAfterLast('/') }) })
                put(at + FILM, true, writeFilm(film).toString().byteInputStream())
            }
        }
        return missing
    }

    /** Unpacks into [tmp]. The films still name their clips by file only, see [placed]. */
    fun read(input: InputStream, tmp: File, onBytes: (Int) -> Unit = {}): Content {
        val items = mutableListOf<Item>(); var bad = 0; var expected = -1
        val z = ZipInputStream(input.buffered(1 shl 16))
        try {
            while (true) {
                val e = z.nextEntry ?: break
                if (expected < 0) {
                    if (e.name != HEAD) throw NoBackup()
                    expected = runCatching { JSONObject(z.text()).also { require(it.getInt("snyda") >= 1) }.getInt("films") }.getOrElse { throw NoBackup() }
                    continue
                }
                val (folder, id, kind, name) = NAME.matchEntire(e.name)?.destructured ?: continue
                val dir = File(tmp, "$folder/$id")
                if (kind.isEmpty() && name == FILM) {
                    val text = z.text()
                    val film = runCatching { readFilm(JSONObject(text)).copy(id = id) }.getOrNull()
                    if (film != null) { dir.mkdirs(); items += Item(folder, film, dir) } else bad++
                } else {
                    val f = File(if (kind.isEmpty()) dir else File(dir, kind), name); f.parentFile!!.mkdirs()
                    f.outputStream().use { z.pour(it, onBytes) }
                }
            }
        } catch (e: java.io.EOFException) { /* cut off: what is complete counts */ } catch (e: java.util.zip.ZipException) { if (expected < 0) throw NoBackup() }
        if (expected < 0) throw NoBackup()
        return Content(items, bad, expected)
    }

    /** The film as it lies in its final folder [dir]. */
    fun placed(film: Film, dir: File) = film.copy(id = dir.name, scenes = film.scenes.map { s -> s.copy(uri = s.uri?.let { "file://${dir.path}/${it.substringAfterLast('/')}" }) })

    private fun InputStream.text(): String {
        val out = ByteArrayOutputStream(); pour(out) { if (out.size() > MAX_JSON) throw NoBackup() }
        return out.toString("UTF-8")
    }
    private fun InputStream.pour(out: OutputStream, onBytes: (Int) -> Unit) {
        val buf = ByteArray(1 shl 16)
        while (true) { val n = read(buf); if (n < 0) break; out.write(buf, 0, n); onBytes(n) }
    }
}

/** All films and templates as one file, and back. Runs on when the screen is left. */
object Backup {
    sealed interface State {
        data class Running(val saving: Boolean, val percent: Int) : State
        data class Saved(val count: Int, val missing: Int) : State
        /** [known] = were there already, [lost] = unreadable or cut off. */
        data class Loaded(val added: Int, val known: Int, val lost: Int) : State
        /** [why] is null when the file is no backup. */
        data class Failed(val why: String?) : State
    }
    private val _state = MutableStateFlow<State?>(null)
    val state = _state.asStateFlow()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    private fun items() = Films.all.value.filter { it.scenes.isNotEmpty() }.map { Archive.Item("films", it, Films.dir(it.id)) } + MyTemplates.all.value.map { Archive.Item("templates", it, MyTemplates.dir(it.id)) }

    /** Bytes the backup will roughly need. */
    suspend fun size(c: Context): Long = withContext(Dispatchers.IO) { size(c, items()) }
    private fun size(c: Context, items: List<Archive.Item>) = items.sumOf { i ->
        Archive.ownFiles(i).sumOf { it.length() } + Archive.clips(i.film).sumOf { u -> runCatching { c.contentResolver.openAssetFileDescriptor(u.toUri(), "r")!!.use { it.length } }.getOrDefault(0L).coerceAtLeast(0) }
    }

    fun save(c: Context, to: Uri) = run(c, true) { onBytes ->
        val items = items(); val all = size(c, items).coerceAtLeast(1); val r = c.contentResolver
        try {
            val missing = Archive.write(checkNotNull(r.openOutputStream(to, "wt")), items, { u ->
                runCatching { r.openInputStream(u.toUri())!! to (r.getType(u.toUri())?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) } ?: "mp4") }.getOrNull()
            }, { onBytes(it, all) })
            State.Saved(items.size, missing)
        } catch (e: Throwable) { runCatching { DocumentsContract.deleteDocument(r, to) }; throw e }
    }

    fun load(c: Context, from: Uri) = run(c, false) { onBytes ->
        val tmp = File(c.filesDir, TMP); tmp.deleteRecursively()
        try {
            val all = runCatching { c.contentResolver.openAssetFileDescriptor(from, "r")!!.use { it.length } }.getOrDefault(-1L).coerceAtLeast(1)
            val content = c.contentResolver.openInputStream(from)!!.use { s ->
                Archive.read(object : FilterInputStream(s) {
                    override fun read(b: ByteArray, off: Int, len: Int) = super.read(b, off, len).also { if (it > 0) onBytes(it, all) }
                }, tmp)
            }
            var added = 0
            for (i in content.items) if ((if (i.folder == "films") Films else MyTemplates).adopt(i.film, i.dir)) added++
            State.Loaded(added, content.items.size - added, maxOf(content.bad, content.expected - content.items.size))
        } finally { tmp.deleteRecursively() }
    }

    fun cancel() { job?.cancel() }
    fun seen() { if (_state.value !is State.Running) _state.value = null }

    private fun run(c: Context, saving: Boolean, work: suspend CoroutineScope.(onBytes: (Int, Long) -> Unit) -> State) {
        if (job?.isActive == true) return
        _state.value = State.Running(saving, 0)
        job = scope.launch {
            _state.value = try {
                withContext(Dispatchers.IO) {
                    var done = 0L
                    work { n, all -> ensureActive(); done += n; _state.value = State.Running(saving, (done * 100 / all).toInt().coerceIn(0, 100)) }
                }
            } catch (e: CancellationException) { _state.value = null; throw e
            } catch (e: Archive.NoBackup) { State.Failed(null)
            } catch (e: Exception) { android.util.Log.e("VideoApp", "backup", e); State.Failed(Pipeline.why(c, e)) }
        }
    }

    /** Where a backup is unpacked; [Pipeline.cleanUp] removes what an interrupted run leaves there. */
    internal const val TMP = "restoring"
}
