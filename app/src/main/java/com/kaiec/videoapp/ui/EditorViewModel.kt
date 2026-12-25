@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kaiec.videoapp.film.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface ExportState {
    data class Running(val percent: Int) : ExportState
    data class Done(val uri: Uri) : ExportState
    data class Failed(val why: String) : ExportState
}

data class EditorUi(
    val film: Film, val selected: String? = null, val canUndo: Boolean = false, val canRedo: Boolean = false, val export: ExportState? = null,
) { val scene get() = film.scenes.find { it.id == selected } }

/** Immutable film plus undo history, same idea as in Sdigga. Every change is saved right away. */
class EditorViewModel(private val app: Application, id: String) : AndroidViewModel(app) {
    private val _ui = MutableStateFlow(EditorUi(Films.all.value.find { it.id == id } ?: Film(id)))
    val ui = _ui.asStateFlow()
    private val undo = ArrayDeque<Film>()
    private val redo = ArrayDeque<Film>()
    private var gestureStart: Film? = null
    private var exportJob: Job? = null
    private var saveJob: Job? = null

    private fun show(f: Film) {
        _ui.update { it.copy(film = f, canUndo = undo.isNotEmpty(), canRedo = redo.isNotEmpty(), selected = it.selected?.takeIf { s -> f.scenes.any { x -> x.id == s } }) }
        saveJob?.cancel()
        saveJob = viewModelScope.launch { delay(250); Films.save(f) }
    }

    fun flush() { if (saveJob?.isActive == true) { saveJob?.cancel(); Films.save(_ui.value.film) } }

    /** The user leaves the film: nothing can be undone after that, so unused files can go. */
    fun leave() {
        stopCaptions(); flush(); undo.clear(); redo.clear()
        _ui.update { it.copy(selected = null, canUndo = false, canRedo = false) }
        Films.clean(app, _ui.value.film)
    }

    private val _importing = MutableStateFlow(false)
    val importing = _importing.asStateFlow()
    private val _unreadable = MutableSharedFlow<Int>(extraBufferCapacity = 4)
    /** How many of the chosen files could not be used. */
    val unreadable = _unreadable.asSharedFlow()

    private suspend fun import(uris: List<Uri>, like: Scene? = null): List<Scene> {
        _importing.value = true
        try { return uris.mapNotNull { Pipeline.import(app, it, like) }.also { if (it.size < uris.size) _unreadable.tryEmit(uris.size - it.size) } } finally { _importing.value = false }
    }

    fun commit(f: (Film) -> Film) {
        val old = _ui.value.film; val new = f(old)
        if (new == old) return
        undo.addLast(old); if (undo.size > 60) undo.removeFirst()
        redo.clear(); show(new)
    }

    /** Continuous changes (sliders, dragging a card) become one undo step in [endGesture]. */
    fun gesture(f: (Film) -> Film) { if (gestureStart == null) gestureStart = _ui.value.film; show(f(_ui.value.film)) }
    fun endGesture() {
        val s = gestureStart ?: return
        gestureStart = null
        if (s != _ui.value.film) { undo.addLast(s); redo.clear(); show(_ui.value.film) }
    }

    fun undo() { undo.removeLastOrNull()?.let { redo.addLast(_ui.value.film); show(it) } }
    fun redo() { redo.removeLastOrNull()?.let { undo.addLast(_ui.value.film); show(it) } }

    fun select(id: String?) = _ui.update { it.copy(selected = id) }

    /** [format] is only given for a film that has no cards yet. */
    fun addScenes(uris: List<Uri>, format: Aspect? = null) = viewModelScope.launch {
        val new = import(uris)
        if (format != null && _ui.value.film.scenes.isEmpty()) commit { it.copy(aspect = format) }
        insert(new)
    }

    fun insert(new: List<Scene>) {
        if (new.isEmpty()) return
        val after = _ui.value.film.scenes.indexOfFirst { it.id == _ui.value.selected }
        commit { f -> f.copy(scenes = f.scenes.toMutableList().apply { addAll(if (after < 0) size else after + 1, new) }) }
        select(new.first().id)
    }

    fun fill(sceneId: String, uri: Uri) = viewModelScope.launch {
        val s = _ui.value.film.scenes.find { it.id == sceneId } ?: return@launch
        if (s.kind != Kind.EMPTY) { import(listOf(uri), s).firstOrNull()?.let { n -> commit { f -> f.update(sceneId) { n } } }; return@launch }
        // one clip may be asked for in several places
        val m = import(listOf(uri)).firstOrNull()?.let { Medium(uri.toString(), it.sourceMs) } ?: return@launch
        val still = _ui.value.film.scenes.any { x -> x.layers.any { it.isPicture && it.image == null && it.slot == s.slotId } }
        val picture = if (still) Layers.importPicture(app, _ui.value.film.id, uri) else null
        commit { f -> f.fill(s.slotId, m, picture) }
    }

    /** Puts a clip that was left over on a card, whose own one is then left over, or on a new card. */
    fun takeSpare(m: Medium, sceneId: String?) = commit { f -> f.take(m, sceneId, _ui.value.selected) }

    fun move(id: String, by: Int) = gesture { f ->
        val i = f.scenes.indexOfFirst { it.id == id }; val j = i + by
        if (i < 0 || j !in f.scenes.indices) f else f.copy(scenes = f.scenes.toMutableList().apply { add(j, removeAt(i)) })
    }

    fun split(id: String, posMs: Long) {
        val f = _ui.value.film; val s = f.scenes.find { it.id == id } ?: return
        val cut = s.cutAt(posMs - f.startOf(id)) ?: return
        commit { it.cutScene(id, cut) }
        _ui.value.film.scenes.let { l -> select(l.getOrNull(l.indexOfFirst { it.id == id } + 1)?.id) }
    }

    fun addLayer(sceneId: String, l: Layer) = commit { f -> f.update(sceneId) { it.copy(layers = it.layers + l) } }
    fun deleteLayer(sceneId: String, id: String) = commit { f -> f.update(sceneId) { s -> s.copy(layers = s.layers.filter { it.id != id }) } }

    fun addSticker(sceneId: String, uri: Uri, onAdded: (Layer?) -> Unit) = viewModelScope.launch {
        val l = Layers.importSticker(app, _ui.value.film.id, uri)?.let { Layer(image = it, y = 0.5f) }
        if (l != null) { select(sceneId); addLayer(sceneId, l) }
        onAdded(l)
    }

    /** Exchanges the picture inside a shape, or fills it when it is still empty. */
    fun setPicture(sceneId: String, layerId: String, uri: Uri) = viewModelScope.launch {
        val name = Layers.importPicture(app, _ui.value.film.id, uri)
        if (name == null) _unreadable.tryEmit(1)
        else commit { f -> f.update(sceneId) { s -> s.copy(layers = s.layers.map { if (it.id == layerId) it.copy(image = name, text = "") else it }) } }
    }

    /** Pins the running voice to these cards, cutting in pauses. */
    fun pinSpeech(ids: List<String>) = viewModelScope.launch {
        val dir = Films.voiceDir(_ui.value.film.id)
        val pcm = withContext(Dispatchers.IO) { _ui.value.film.speech.map { it.file }.distinct().filter { File(dir, it).exists() }.associateWith { Voice.read(File(dir, it)) } }
        commit { f -> ids.fold(f) { x, id -> x.pinSpeech(id) { file, ms -> pcm[file]?.let { Voice.pauseNear(it, ms) } ?: ms } } }
    }
    fun unpinSpeech(ids: List<String>) = commit { f -> ids.fold(f) { x, id -> x.unpinSpeech(id) } }

    // ---- B-roll: pictures over a running clip

    /** Puts pictures over [id] from the current position on; the clip's sound keeps running. */
    fun coverWith(id: String, posMs: Long, uris: List<Uri>) = viewModelScope.launch {
        val new = import(uris).map { s ->
            val len = minOf(s.endMs - s.startMs, 3000)
            s.copy(over = true, startMs = 0, endMs = len)
        }
        val s = _ui.value.film.scenes.find { it.id == id }
        if (new.isEmpty() || s == null) return@launch
        val cut = s.cutAt(posMs - _ui.value.film.startOf(id))
        commit { f ->
            if (cut == null) f.copy(scenes = f.scenes.flatMap { x -> if (x.id != id) listOf(x) else new + x }) else f.cutScene(id, cut, new)
        }
        select(new.first().id)
    }

    /** A covering card has no place for a voice of its own, so that goes back to the running track. */
    fun setOver(id: String, on: Boolean) = commit { f -> (if (on) f.unpinSpeech(id) else f).update(id) { it.copy(over = on) } }

    // ---- captions

    private var captionJob: Job? = null
    private val _captioning = MutableStateFlow<Int?>(null)
    /** Progress in percent while the recogniser works, else null. */
    val captioning = _captioning.asStateFlow()

    enum class CaptionResult { DONE, GAPS, NOTHING, LATER, NONE }

    private val prefs = app.getSharedPreferences("settings", 0)
    private var languageJob: Job? = null
    private val _languages = MutableStateFlow<Recogniser.Languages?>(null)
    /** null = not asked yet. */
    val languages = _languages.asStateFlow()

    /** Asks the recogniser on the phone, so only after the user has agreed to use it. */
    fun findLanguages() {
        if (languageJob?.isActive == true || captionJob?.isActive == true) return
        languageJob = viewModelScope.launch { _languages.value = Recogniser.languages(app, prefs.getStringSet("languages", null).orEmpty()) }
    }

    /** Recordings heard in the film, or on one card only. */
    fun recordings(scene: Scene?): List<String> {
        val f = _ui.value.film; val a = scene?.let { f.startOf(it.id) }
        return f.spoken().map { it.first }.filter { a == null || it.part(a, a + scene.durationMs) != null }.map { it.file }.distinct().filter { File(Films.voiceDir(f.id), it).exists() }
    }

    /** [onLoad] opens the dialog with which the user loads a missing language. */
    fun makeCaptions(lang: String, files: List<String>, onLoad: (android.content.Intent) -> Unit, onEnd: (CaptionResult?, String?) -> Unit) {
        if (captionJob?.isActive == true) return
        captionJob = viewModelScope.launch {
            _captioning.value = 0
            languageJob?.join()
            val open = ArrayList<android.speech.SpeechRecognizer>(); val notes = ArrayList<String>()
            try {
                val e = Recogniser.engine(app, lang, open, notes)
                android.util.Log.i("VideoApp", "speech: " + notes.joinToString(" | "))
                if (e == null || android.os.Build.VERSION.SDK_INT < 33) { onEnd(CaptionResult.NONE, notes.joinToString("\n")); return@launch }
                val r = e.r; val tag = e.tag
                if (e.load && e.pkg != null) { onLoad(Recogniser.loader(e)); onEnd(CaptionResult.LATER, null); return@launch }
                if (e.load && !Recogniser.download(app, r, tag) { p -> _captioning.value = p }) { onEnd(CaptionResult.LATER, null); return@launch }
                val dir = Films.voiceDir(_ui.value.film.id)
                suspend fun read() = files.withIndex().associate { (i, name) ->
                    val pcm = withContext(Dispatchers.IO) { Voice.read(File(dir, name)) }
                    name to Recogniser.transcribe(r, pcm, tag) { p -> _captioning.value = (100 * i + p) / files.size }.let { words -> words to Captions.gaps(words, pcm) }
                }
                val got = try { read() } catch (x: Recogniser.LanguageMissing) {
                    notes += "${x.message}"
                    if (e.pkg == null) throw x
                    onLoad(Recogniser.loader(e)); onEnd(CaptionResult.LATER, null); return@launch
                }
                if (got.values.all { it.first.isEmpty() && it.second.isEmpty() }) onEnd(CaptionResult.NOTHING, null)
                else {
                    commit { f -> f.copy(cues = f.cues + got.mapValues { (_, v) -> (Captions.group(v.first) + v.second).sortedBy { it.from } }, caption = f.caption ?: Layer.captions()) }
                    if (got.values.any { it.first.isNotEmpty() }) prefs.edit().putStringSet("languages", prefs.getStringSet("languages", null).orEmpty() + tag).apply()
                    onEnd(if (got.values.all { it.first.isEmpty() }) CaptionResult.NOTHING else if (got.values.any { it.second.isNotEmpty() }) CaptionResult.GAPS else CaptionResult.DONE, null)
                }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.e("VideoApp", "captions", e); onEnd(null, (notes + "$e").joinToString("\n"))
            } finally { open.forEach { it.destroy() }; _captioning.value = null }
        }
    }

    fun stopCaptions() { captionJob?.cancel() }

    fun saveAsTemplate(name: String) = viewModelScope.launch(Dispatchers.IO) { MyTemplates.add(_ui.value.film, name) }

    fun export() {
        if (exportJob?.isActive == true) return
        _ui.update { it.copy(export = ExportState.Running(0)) }
        exportJob = viewModelScope.launch {
            try {
                val out = File(app.cacheDir, "export/${Gallery.name("mp4")}")
                Pipeline.export(app, Pipeline.compose(app, _ui.value.film, 1f), out) { p -> _ui.update { it.copy(export = ExportState.Running(p)) } }
                val uri = Gallery.save(app, out, Gallery.FILMS)
                out.delete()
                _ui.update { it.copy(export = ExportState.Done(uri)) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.e("VideoApp", "export", e)
                _ui.update { it.copy(export = ExportState.Failed(Pipeline.why(app, e))) }
            }
        }
    }

    fun closeExport() { exportJob?.cancel(); _ui.update { it.copy(export = null) } }
}
