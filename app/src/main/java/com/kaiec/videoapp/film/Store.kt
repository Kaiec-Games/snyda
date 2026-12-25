package com.kaiec.videoapp.film

import android.content.Context
import android.content.Intent
import android.util.AtomicFile
import android.util.Log
import com.kaiec.videoapp.music.Mood
import com.kaiec.videoapp.music.Sound
import java.io.File
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/** One folder per film: film.json plus stop motion frames, rendered clips, stickers, voice recordings and clips from a backup. */
open class Store(private val folder: String) {
    private lateinit var root: File
    private val _all = MutableStateFlow<List<Film>>(emptyList())
    val all = _all.asStateFlow()
    /** One after the other, so that a late save can't overtake a newer one or bring back a deleted film. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private val disk = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(1) + CoroutineExceptionHandler { _, e -> Log.e("VideoApp", "storage", e) })

    fun init(c: Context) {
        root = File(c.filesDir, folder).apply { mkdirs() }
        // left over when a template was not turned into a film
        root.listFiles().orEmpty().filter { d -> d.listFiles().orEmpty().none { it.name.startsWith("film.json") } }.forEach { it.deleteRecursively() }
        _all.value = root.listFiles().orEmpty().filter { File(it, "film.json").exists() }
            .mapNotNull { d -> runCatching { readFilm(JSONObject(AtomicFile(File(d, "film.json")).readFully().decodeToString())) }.onFailure { Log.e("VideoApp", "can't read ${d.name}", it) }.getOrNull() }
            .sortedByDescending { it.updated }
    }

    fun dir(filmId: String) = File(root, filmId).apply { mkdirs() }
    fun framesDir(filmId: String) = File(dir(filmId), "frames").apply { mkdirs() }
    fun stickersDir(filmId: String) = File(dir(filmId), "stickers").apply { mkdirs() }
    fun voiceDir(filmId: String) = File(dir(filmId), "voice").apply { mkdirs() }

    fun save(film: Film) {
        val f = film.copy(updated = System.currentTimeMillis())
        _all.update { l -> listOf(f) + l.filter { it.id != f.id } }
        disk.launch {
            val a = AtomicFile(File(dir(f.id), "film.json")); val o = a.startWrite()
            try { o.write(writeFilm(f).toString().toByteArray()); a.finishWrite(o) } catch (e: Exception) { a.failWrite(o); throw e }
        }
    }

    /** Stickers are files, so they have to move along when a film becomes a template or the other way round. */
    fun takeStickers(from: Store, fromId: String, film: Film) {
        for (name in film.scenes.flatMap { it.layers }.mapNotNull { it.image }.distinct()) {
            val f = File(from.stickersDir(fromId), name)
            if (f.exists()) f.copyTo(File(stickersDir(film.id), name), overwrite = true)
        }
    }

    /**
     * Takes in a film from a backup together with its folder [dir], without touching what is here.
     * False when it is here already; a film that has changed since then comes back as a second one.
     */
    suspend fun adopt(film: Film, dir: File): Boolean = disk.async {
        if (all.value.any { it.updated == film.updated && it.scenes.map { s -> s.id } == film.scenes.map { s -> s.id } }) return@async false
        val to = File(root, film.id).takeIf { t -> !t.exists() && all.value.none { it.id == film.id } } ?: File(root, newId())
        if (!dir.renameTo(to)) throw java.io.IOException("can't move ${dir.name}")
        val f = Archive.placed(film, to)
        val a = AtomicFile(File(to, "film.json")); val o = a.startWrite()
        try { o.write(writeFilm(f).toString().toByteArray()); a.finishWrite(o) } catch (e: Exception) { a.failWrite(o); to.deleteRecursively(); throw e }
        _all.update { l -> (l + f).sortedByDescending { it.updated } }
        true
    }.await()

    fun delete(id: String) {
        _all.update { l -> l.filter { it.id != id } }
        disk.launch { File(root, id).deleteRecursively() }
    }

    /**
     * Removes recordings, frames, stickers and rendered clips the film no longer uses, and gives back
     * access to clips no film uses (Android limits their number). Only when nothing can be undone any more.
     */
    fun clean(c: Context, film: Film) {
        val now = System.currentTimeMillis(); val used = film.files()
        val media = all.value.flatMap { f -> f.scenes.mapNotNull { it.uri } + f.spare.map { it.uri } }.toSet()
        disk.launch {
            val d = File(root, film.id)
            for (f in listOf("frames", "stickers", "voice").flatMap { File(d, it).listFiles().orEmpty().toList() } + d.listFiles().orEmpty().filter { it.name.startsWith("stop-") || it.name.startsWith("clip-") })
                if (f.name !in used && f.lastModified() < now) f.delete()
            for (p in c.contentResolver.persistedUriPermissions) if (p.uri.toString() !in media && p.persistedTime < now)
                runCatching { c.contentResolver.releasePersistableUriPermission(p.uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        }
    }
}

object Films : Store("films")

/** Names of the files in its folder that a film uses. */
internal fun Film.files(): Set<String> = (speech.map { it.file } + scenes.flatMap { s -> s.speech.map { it.file } + s.frames.map { it.file } + s.layers.mapNotNull { it.image } + listOfNotNull(s.uri?.substringAfterLast('/')) }).toSet()

/** Templates made by the user: films whose clips are empty slots. */
object MyTemplates : Store("templates") {
    fun add(film: Film, name: String) { val t = film.asTemplate(name); takeStickers(Films, film.id, t); save(t) }
    /** A film made from a template; it keeps the name until it is filled in. */
    fun start(template: Film, id: String): Film {
        val f = template.copy(id = id, scenes = template.scenes.map { it.copy(id = newId()) })
        Films.takeStickers(this, template.id, f)
        return f
    }
}

// Internal rather than private so that tests can check that old files stay readable
internal fun writeFilm(f: Film) = JSONObject().put("id", f.id).put("name", f.name).put("mood", f.mood?.name).put("seed", f.seed)
    .put("aspect", f.aspect.name).put("updated", f.updated).put("musicVolume", f.musicVolume.toDouble()).put("balance", f.balance).put("spare", if (f.spare.isEmpty()) null else JSONArray(f.spare.map { JSONObject().put("uri", it.uri).put("ms", it.ms) })).put("speech", f.speech.json())
    .put("cues", JSONObject().also { o ->
        // what belonged to deleted cards and recordings is dropped here
        val alive = f.scenes.map { it.id } + (f.speech + f.scenes.flatMap { it.speech }).map { it.file }
        for ((k, l) in f.cues) if (l.isNotEmpty() && k in alive) o.put(k, JSONArray(l.map { JSONObject().put("id", it.id).put("from", it.from).put("to", it.to).put("words", it.words.json()) }))
    })
    .put("caption", f.caption?.json()).put("emoji", f.emoji).put("author", f.author).put("license", f.license).put("look", f.look.takeIf { it != Look.NONE }?.name).put("lookAmount", f.lookAmount.toDouble()).put("fx", f.fx.json()).put("sound", f.sound?.name)
    .put("fields", if (f.fields.isEmpty()) null else JSONArray(f.fields.map { JSONObject().put("id", it.id).put("ask", it.ask).put("example", it.example) }))
    .put("scenes", JSONArray(f.scenes.map { s ->
        JSONObject().put("id", s.id).put("kind", s.kind.name).put("uri", s.uri).put("source", s.sourceMs)
            .put("start", s.startMs).put("end", s.endMs).put("volume", s.volume.toDouble())
            .put("hint", s.hint?.name).put("fps", s.fps).put("frames", JSONArray(s.frames.map { if (it.ms == null) it.file else JSONObject().put("file", it.file).put("ms", it.ms) }))
            .put("energy", s.energy?.toDouble()).put("joy", s.joy?.toDouble())
            .put("speed", s.speed.toDouble()).put("look", s.look.name).put("lookAmount", s.lookAmount.toDouble()).put("speech", s.speech.json()).put("over", s.over)
            .put("framing", s.framing.let { r ->
                JSONObject().put("turn", r.turn).put("flip", r.flip).put("fit", r.fit)
                    .put("zoom", r.zoom.toDouble()).put("panX", r.panX.toDouble()).put("panY", r.panY.toDouble())
            })
            .put("ask", s.ask).put("slot", s.slot).put("move", s.move.takeIf { it != Move.NONE }?.name)
            .put("window", s.window?.let { JSONObject().put("shape", it.shape.name).put("x", it.x.toDouble()).put("y", it.y.toDouble()).put("width", it.width.toDouble()).put("height", it.height.toDouble()) })
            .put("back", s.back?.let { JSONObject().put("pattern", it.pattern.name).put("a", it.a).put("b", it.b) })
            .put("fx", s.fx.json()).put("sound", s.sound?.name)
            .put("layers", JSONArray(s.layers.map { it.json() }))
    }))

private fun Layer.json() = JSONObject().put("id", id).put("text", text).put("image", image).put("x", x.toDouble()).put("y", y.toDouble())
    .put("scale", scale.toDouble()).put("rotation", rotation.toDouble()).put("color", color)
    // the rest only where it is used, most layers are plain texts and stickers
    .also { o ->
        if (shape != null) o.put("shape", shape.name).put("ratio", ratio.toDouble())
        if (slot != null) o.put("slot", slot)
        if (style != Style.LOUD) o.put("style", style.name)
        if (align != Align.CENTER) o.put("align", align.name)
        if (wrap != null) o.put("wrap", wrap.toDouble())
        if (enter != Enter.NONE) o.put("enter", enter.name)
        if (at != 0L) o.put("at", at)
        if (until != null) o.put("until", until)
        o.put("leave", leave?.name).put("ease", ease?.name).put("pace", pace).put("sound", sound?.name).put("fx", fx.json())
    }
@JvmName("fxJson") private fun List<Fx>.json() = if (isEmpty()) null else JSONArray(map { JSONObject().put("kind", it.kind.name).put("amount", it.amount.toDouble()).put("color", it.color).put("beat", it.beat) })
private fun JSONObject.fx() = list("fx").orEmpty().map { Fx(Effect.valueOf(it.getString("kind")), it.num("amount")!!, if (it.isNull("color")) null else it.getInt("color"), it.optBoolean("beat")) }
private fun JSONObject.sound() = str("sound")?.let { Sound.valueOf(it) }
/** Names become paths, so nothing may lead out of the film's folder, whatever a file says. */
private fun String.safe() = also { require(it.isNotEmpty() && it.first() != '.' && it.none { c -> c == '/' || c == '\\' }) { "bad name" } }
private fun JSONObject.layer() = Layer(getString("id"), getString("text"), str("image")?.safe(), num("x")!!, num("y")!!, num("scale")!!, num("rotation")!!, getInt("color"),
    shape = str("shape")?.let { Shape.valueOf(it) }, ratio = num("ratio") ?: 1f, slot = str("slot"), style = str("style")?.let { Style.valueOf(it) } ?: Style.LOUD,
    align = str("align")?.let { Align.valueOf(it) } ?: Align.CENTER, wrap = num("wrap"), enter = str("enter")?.let { Enter.valueOf(it) } ?: Enter.NONE,
    at = optLong("at"), until = if (isNull("until")) null else getLong("until"),
    leave = str("leave")?.let { Enter.valueOf(it) }, ease = str("ease")?.let { Ease.valueOf(it) }, pace = if (isNull("pace")) null else getLong("pace"), fx = fx(), sound = sound())
private fun List<Speech>.json() = JSONArray(map { JSONObject().put("file", it.file).put("from", it.from).put("to", it.to).put("at", it.at) })
@JvmName("wordsJson") private fun List<Word>.json() = JSONArray(map { JSONArray(listOf(it.text, it.from, it.to)) })
private fun JSONArray.words() = List(length()) { getJSONArray(it).let { x -> Word(x.getString(0), x.getLong(1), x.getLong(2)) } }
private fun <T> JSONObject.each(read: (JSONArray) -> T) = keys().asSequence().associateWith { read(getJSONArray(it)) }
private fun JSONObject.speech() = list("speech").orEmpty().map { Speech(it.getString("file").safe(), it.getLong("from"), it.getLong("to"), it.getLong("at")) }
private fun JSONObject.str(k: String) = if (isNull(k)) null else getString(k)
private fun JSONObject.num(k: String) = if (isNull(k)) null else getDouble(k).toFloat()
private fun JSONObject.list(k: String) = optJSONArray(k)?.let { a -> List(a.length()) { a.getJSONObject(it) } }

internal fun readFilm(o: JSONObject) = Film(
    id = o.getString("id").safe(), mood = o.str("mood")?.let { Mood.valueOf(it) }, seed = o.getInt("seed"),
    aspect = Aspect.valueOf(o.getString("aspect")), updated = o.getLong("updated"),
    name = o.str("name") ?: "", musicVolume = o.num("musicVolume") ?: 1f, speech = o.speech(), spare = o.list("spare").orEmpty().map { Medium(it.getString("uri"), it.getLong("ms")) },
    // up to prototype 4 only words were stored
    cues = o.optJSONObject("cues")?.each { a -> List(a.length()) { a.getJSONObject(it).let { q -> Cue(q.getString("id"), q.getLong("from"), q.getLong("to"), q.getJSONArray("words").words()) } } }
        ?: o.optJSONObject("words")?.each { Captions.group(it.words()) } ?: emptyMap(),
    caption = o.optJSONObject("caption")?.layer(), emoji = o.str("emoji"), author = o.str("author"), license = o.str("license"), look = o.str("look")?.let { Look.valueOf(it) } ?: Look.NONE, lookAmount = o.num("lookAmount") ?: 1f, fx = o.fx(), sound = o.sound(),
    fields = o.list("fields").orEmpty().map { Field(it.getString("id"), it.getString("ask"), it.getString("example")) },
    scenes = o.list("scenes")!!.map { s ->
        val kind = Kind.valueOf(s.getString("kind"))
        Scene(
            id = s.getString("id"), kind = kind, uri = s.str("uri"), sourceMs = s.getLong("source"),
            startMs = s.getLong("start"), endMs = s.getLong("end"),
            // prototype 1 stored a single "text" and a "muted" flag
            layers = s.list("layers")?.map { it.layer() } ?: s.str("text")?.takeIf { it.isNotBlank() }?.let { listOf(if (kind == Kind.TITLE) Layer.title(it) else Layer(text = it)) } ?: emptyList(),
            volume = s.num("volume") ?: if (s.optBoolean("muted")) 0f else 1f,
            hint = s.str("hint")?.let { Hint.valueOf(it) }, fps = s.getInt("fps"),
            frames = s.getJSONArray("frames").let { a -> List(a.length()) { a.optJSONObject(it)?.let { o -> Frame(o.getString("file").safe(), o.getLong("ms")) } ?: Frame(a.getString(it).safe()) } },
            energy = s.num("energy"), joy = s.num("joy"),
            speed = s.num("speed") ?: 1f, look = s.str("look")?.let { Look.valueOf(it) } ?: Look.NONE, lookAmount = s.num("lookAmount") ?: 1f,
            speech = s.speech(), over = s.optBoolean("over"),
            ask = s.str("ask"), slot = s.str("slot"), move = s.str("move")?.let { Move.valueOf(it) } ?: Move.NONE,
            window = s.optJSONObject("window")?.let { Window(Shape.valueOf(it.getString("shape")), it.num("x")!!, it.num("y")!!, it.num("width")!!, it.num("height")!!) },
            back = s.optJSONObject("back")?.let { Backdrop(Pattern.valueOf(it.getString("pattern")), it.getInt("a"), it.getInt("b")) },
            fx = s.fx(), sound = s.sound(),
            framing = s.optJSONObject("framing")?.let { r ->
                Framing(r.getInt("turn"), r.getBoolean("flip"), r.getBoolean("fit"), r.num("zoom")!!, r.num("panX")!!, r.num("panY")!!)
            } ?: Framing(),
        )
    },
).let { f ->
    // in older films someone may have made up for quiet clips by hand
    f.copy(balance = o.optBoolean("balance", f.scenes.all { it.volume == 0f || it.volume == 1f }))
}
