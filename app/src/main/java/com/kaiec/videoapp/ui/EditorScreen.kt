@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class, androidx.media3.common.util.ExperimentalApi::class)
@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.kaiec.videoapp.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Redo
import androidx.compose.material.icons.automirrored.rounded.Undo
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*
import com.kaiec.videoapp.music.RATE
import com.kaiec.videoapp.stopmotion.StopMotionScreen
import java.io.File
import kotlinx.coroutines.launch

@Composable
fun EditorScreen(vm: EditorViewModel, startWithCamera: StartWith?, onCameraStarted: () -> Unit, onClose: () -> Unit) {
    val ui by vm.ui.collectAsStateWithLifecycle()
    val film = ui.film
    /** null = closed, "" = new scene, otherwise the scene to continue. */
    var camera by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(if (startWithCamera == StartWith.STOP_MOTION) "" else null) }
    LaunchedEffect(Unit) { onCameraStarted() }
    camera?.let { id ->
        val s = film.scenes.find { it.id == id }
        StopMotionScreen(film, s, onClose = { camera = null }, onDone = { scene ->
            if (s == null) vm.insert(listOf(scene)) else vm.commit { it.update(s.id) { scene } }
            camera = null
        })
        return
    }
    /** What is being filmed: a [Target] and the ids that go with it. */
    var shooting by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(if (startWithCamera == StartWith.CLIPS) arrayListOf(Target.NEW.name) else null) }
    shooting?.let { t ->
        val s = film.scenes.find { it.id == t.getOrNull(1) }
        val context = LocalContext.current
        val shots = remember(t) { when (Target.valueOf(t[0])) {
            Target.FILL -> listOfNotNull(s?.let { film.shotFor(it) }?.copy(ask = s.ask ?: s.hint?.let { h -> context.getString(h.res) }))
            Target.PICTURE -> listOfNotNull(s?.layers?.find { it.id == t[2] }?.let { Shot(it.id, it.text.ifEmpty { null }, 0, true, 1 / it.ratio) })
            else -> emptyList()
        } }
        CaptureScreen(shots, film.aspect, chooseFormat = film.scenes.isEmpty(), onTake = { _, uri -> if (t[0] == Target.PICTURE.name) vm.setPicture(t[1], t[2], uri) else vm.fill(t[1], uri) },
            onDone = { l, a -> if (t[0] == Target.COVER.name) vm.coverWith(t[1], t[2].toLong(), l) else vm.addScenes(l, a); shooting = null }, onClose = { shooting = null })
        return
    }

    val trim = remember { Trimming() }
    /** Watching the film on the whole screen. */
    var cinema by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(false) }
    val pv = rememberPreview(film, if (cinema) CINEMA else SMALL, trim.held, cinema)
    /** Text being typed: scene and layer; a layer that isn't in the scene yet gets added. */
    var editText by remember { mutableStateOf<Pair<String, Layer>?>(null) }
    var layerId by remember { mutableStateOf<String?>(null) }
    /** The open panel and the card (null = film) it was opened for; with another selection it is closed. */
    var opened by remember { mutableStateOf<Pair<String?, Panel>?>(null) }
    val panel = opened?.takeIf { it.first == ui.selected }?.second
    fun open(p: Panel?, id: String? = ui.selected) { opened = p?.let { id to it } }
    LaunchedEffect(ui.selected, panel, pv.playing) { trim.close() }
    // the still stays until the preview has caught up
    LaunchedEffect(trim.held, trim.visible) { if (trim.visible && !trim.held) { kotlinx.coroutines.delay(300); while (pv.loading) kotlinx.coroutines.delay(40); trim.hide() } }
    val layer = ui.scene?.layers?.find { it.id == layerId }
    var stickerFor by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var stickerSheet by remember { mutableStateOf(false) }
    var noSdigga by remember { mutableStateOf(false) }
    var naming by remember { mutableStateOf(false) }
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val messages = remember { SnackbarHostState() }
    fun say(text: String) { scope.launch { messages.currentSnackbarData?.dismiss(); messages.showSnackbar(text, duration = if (text.length > 60) SnackbarDuration.Long else SnackbarDuration.Short) } }
    fun say(text: Int) = say(c.getString(text))

    LaunchedEffect(pv.skipped, cinema) { if (pv.skipped > 0 && !cinema) { say(c.getString(R.string.clip_unplayable, pv.skipped)); pv.skipped = 0 } }

    // ---- voice-over
    var recording by remember { mutableStateOf(false) }
    var level by remember { mutableFloatStateOf(0f) }
    /** For one card, which also ends the recording, or for the whole film from the current position on. */
    fun record(s: Scene?) {
        val f = vm.ui.value.film; val start = if (s != null) f.startOf(s.id) else pv.pos.takeIf { it < f.durationMs - 300 } ?: 0; val name = newId() + ".pcm"; val file = File(Films.voiceDir(f.id), name)
        recording = true; pv.steady = true; pv.player.volume = 0f; pv.seek(start); pv.play()
        scope.launch {
            try {
                Voice.record(file, s?.durationMs ?: (f.durationMs - start), { recording }) { level = it }
                // less than a third of a second is a slip of the finger
                if (file.length() > RATE * 2 / 3) vm.commit { it.record(name, file.length() * 1000 / 2 / RATE, start, s?.id) } else file.delete()
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.e("VideoApp", "voice", e); file.delete(); say(c.getString(R.string.voice_failed, Pipeline.why(c, e)))
            } finally { recording = false; pv.steady = false; pv.player.pause(); pv.player.volume = 1f; pv.seek(start) }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { recording = false }
    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) record(vm.ui.value.scene) else say(R.string.mic_needed)
    }

    // ---- captions
    val prefs = remember { c.getSharedPreferences("settings", 0) }
    var speechAllowed by remember { mutableStateOf(prefs.getBoolean("speech", false)) }
    var askSpeech by remember { mutableStateOf(false) }
    /** Language and recordings whose captions would be replaced. */
    var askReplace by remember { mutableStateOf<Pair<String, List<String>>?>(null) }
    /** What went wrong, and the details to pass on. */
    var speechTrouble by remember { mutableStateOf<Pair<String, String>?>(null) }
    /** The caption being typed, or the room for a new one. */
    var editCue by remember { mutableStateOf<Pair<Caption?, LongRange>?>(null) }
    var cue by remember { mutableStateOf<String?>(null) }
    fun captions(lang: String, files: List<String>) {
        pv.player.pause()
        vm.makeCaptions(lang, files, onLoad = { c.startActivity(it) }) { r, why ->
            val t = when (r) {
                EditorViewModel.CaptionResult.DONE -> R.string.captions_done
                EditorViewModel.CaptionResult.GAPS -> R.string.captions_gaps
                EditorViewModel.CaptionResult.NOTHING -> R.string.captions_nothing
                EditorViewModel.CaptionResult.LATER -> R.string.captions_later
                EditorViewModel.CaptionResult.NONE -> R.string.captions_failed
                null -> R.string.captions_failed
            }
            if (why != null) speechTrouble = (if (r == EditorViewModel.CaptionResult.NONE) Recogniser.help(c).text(c) else c.getString(t)) to why else say(t)
        }
    }

    // ---- pictures over a running clip
    var covering by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var coverAt by androidx.compose.runtime.saveable.rememberSaveable { mutableLongStateOf(0L) }
    val pickCover = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(10)) { l -> covering?.let { vm.coverWith(it, coverAt, l) }; covering = null }

    // ---- stickers: from Sdigga or any picture
    fun addSticker(uri: Uri?) {
        val id = stickerFor ?: return; stickerFor = null
        if (uri?.scheme == "content") vm.addSticker(id, uri) { l -> if (l != null) layerId = l.id else say(R.string.sticker_failed) }
    }
    val pickSticker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { addSticker(it) }
    val sdigga = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { addSticker(it.data?.data) }

    var curve by remember { mutableStateOf(CurveKind.ENERGY) }
    var adding by remember { mutableStateOf(false) }
    var filling by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    val close = { recording = false; vm.leave(); onClose() }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { vm.flush() }
    val importing by vm.importing.collectAsStateWithLifecycle()
    LaunchedEffect(vm) { vm.unreadable.collect { say(c.resources.getQuantityString(R.plurals.unreadable, it, it)) } }
    // nobody touches the screen while speaking or waiting for the export
    val view = androidx.compose.ui.platform.LocalView.current; val awake = recording || (cinema && pv.playing) || ui.export is ExportState.Running
    DisposableEffect(awake) { view.keepScreenOn = awake; onDispose { view.keepScreenOn = false } }
    BackHandler { when { recording -> recording = false; panel?.large == true -> open(null); layer != null -> layerId = null; panel != null -> open(null); ui.selected != null -> vm.select(null); else -> close() } }
    val pickMany = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { vm.addScenes(it) }
    val pickOne = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> val id = filling; if (u != null && id != null) vm.fill(id, u) }
    val media = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)

    var picturing by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    val pickPicture = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u -> picturing?.let { (s, l) -> if (u != null) vm.setPicture(s, l, u) }; picturing = null }

    /** Whether the picture for this place comes from the camera or the gallery is asked first. */
    var source by remember { mutableStateOf<ArrayList<String>?>(null) }
    fun choose(what: Target, vararg ids: String) { pv.player.pause(); source = arrayListOf(what.name, *ids) }

    if (cinema) { Cinema(pv, film) { pv.player.pause(); pv.autoplay = false; cinema = false }; return }

    Column(Modifier.fillMaxSize().blobBackground().statusBarsPadding().navigationBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(close) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
            Spacer(Modifier.weight(1f))
            IconButton(vm::undo, enabled = ui.canUndo) { Icon(Icons.AutoMirrored.Rounded.Undo, stringResource(R.string.undo), tint = if (ui.canUndo) Color.White else Skin.Faint) }
            IconButton(vm::redo, enabled = ui.canRedo) { Icon(Icons.AutoMirrored.Rounded.Redo, stringResource(R.string.redo), tint = if (ui.canRedo) Color.White else Skin.Faint) }
            Spacer(Modifier.width(6.dp))
            GradientButton(stringResource(R.string.export), { pv.player.pause(); vm.export() }, enabled = film.shown.isNotEmpty(), height = 42.dp)
        }

        // ---- preview
        Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 18.dp, vertical = 4.dp), Alignment.Center) {
            Box(
                Modifier.aspectRatio(film.aspect.ratio, matchHeightConstraintsFirst = film.aspect != Aspect.WIDE).background(Color.Black),
                Alignment.Center,
            ) {
                Screen(pv, film, SMALL, Modifier.fillMaxSize())
                ui.scene?.takeIf { it.id == trim.sceneId }?.let { TrimStage(it, trim, Modifier.fillMaxSize()) }
                if (film.shown.isEmpty()) Box(Modifier.fillMaxSize().background(Skin.Surface), Alignment.Center) {
                    Text(stringResource(R.string.hint_fill), color = Skin.Muted, textAlign = TextAlign.Center, modifier = Modifier.padding(20.dp))
                } else if ((pv.loading && !trim.visible) || importing) CircularProgressIndicator(color = Skin.Cyan)
                else if (!pv.playing && ui.scene == null) Icon(Icons.Rounded.PlayArrow, null, Modifier.size(64.dp).background(Color(0x88000000), CircleShape).padding(8.dp))
                if (film.shown.isNotEmpty()) {
                    val picture = film.sceneAt(pv.pos)
                    // captions join the layers of the scene, so they are drawn and moved the same way
                    val now = film.captionAt(pv.pos)?.let { l -> picture?.copy(layers = picture.layers + l) } ?: picture
                    val shown = if (trim.visible) ui.scene else now
                    val framed = ui.scene?.takeIf { panel == Panel.FRAME }
                    if (framed != null) FramingStage(film, framed, framed.startMs + ((pv.pos - film.startOf(framed.id)) * framed.speed).toLong().coerceIn(0, framed.endMs - framed.startMs), Modifier.fillMaxSize(),
                        onChange = { v -> vm.gesture { f -> f.update(framed.id) { it.copy(framing = v) } } }, onDone = vm::endGesture)
                    else LayerStage(film, shown, layerId.takeIf { !recording }, pv.playing, Modifier.fillMaxSize(),
                        onSelect = { l ->
                            if (l?.id == Layer.CAPTION) { open(Panel.CAPTIONS); cue = film.captions.find { pv.pos >= it.from && pv.pos < it.to && it.text.isNotEmpty() }?.cue } else if (l != null && now != null) vm.select(now.id)
                            layerId = l?.id
                        },
                        onChange = { l -> if (l.id == Layer.CAPTION) vm.gesture { it.copy(caption = l.copy(text = "")) } else now?.let { vm.gesture { f -> f.updateLayer(it.id, l) } } }, onDone = vm::endGesture,
                        onEdit = { l -> if (l.id == Layer.CAPTION) film.captions.find { pv.pos >= it.from && pv.pos < it.to && it.text.isNotEmpty() }?.let { editCue = it to 0L..0L } else if (l.isText && now != null) editText = now.id to l else if (l.isPicture && now != null) choose(Target.PICTURE, now.id, l.id) },
                        onDelete = { l -> if (l.id == Layer.CAPTION) vm.commit { it.copy(caption = null) } else now?.let { vm.deleteLayer(it.id, l.id) }; layerId = null },
                        onTap = {
                            if (recording) recording = false
                            else pv.toggle(film)
                        }, ms = pv.pos.takeIf { pv.playing }, complete = pv.complete && !trim.visible)
                }
                if (pv.mixing) Mixing(Modifier.align(Alignment.TopCenter))
                pv.error?.let { Text(stringResource(R.string.preview_failed, it), color = Skin.Orange, modifier = Modifier.align(Alignment.BottomCenter).background(Color(0xCC000000)).padding(8.dp)) }
            }
        }
        if (film.shown.isNotEmpty()) Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 14.dp, bottom = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
            Text(clock(pv.pos.coerceAtMost(film.durationMs)), color = Skin.Muted, style = MaterialTheme.typography.labelMedium)
            SeekBar(pv, film, Modifier.weight(1f))
            Text(clock(film.durationMs), color = Skin.Muted, style = MaterialTheme.typography.labelMedium)
            GradientButton(stringResource(R.string.watch), { recording = false; pv.player.pause(); pv.pos = 0; pv.autoplay = true; cinema = true }, icon = Icons.Rounded.PlayArrow, enabled = !recording, height = 38.dp)
        }

        /** Plays where a change is seen: the card, or for the end of a layer its last second. */
        fun show(s: Scene?, l: Layer?, atEnd: Boolean) {
            val f = vm.ui.value.film; val n = s?.let { x -> f.scenes.find { it.id == x.id } }
            if (n == null) { val from = pv.pos.takeIf { it < f.durationMs - 1500 } ?: 0; pv.show(from, from + 4000); return }
            val at = f.startOf(n.id); val k = n.layers.find { it.id == l?.id }
            val before = (if (l == null) n.sound else k?.sound)?.takeIf { it.lead && !atEnd }?.ms ?: 0
            pv.show((at + if (k == null) 0 else if (atEnd) ((k.until ?: n.durationMs) - 1200).coerceAtLeast(0) else (k.at - 300).coerceAtLeast(0)).let { (it - before).coerceAtLeast(0) }, minOf(at + n.durationMs, f.durationMs) - 60)
        }
        if (panel == Panel.MUSIC) { MusicBrowser(film, vm, onSnapped = { n -> say(if (n == 0) c.getString(R.string.snapped_none) else c.resources.getQuantityString(R.plurals.snapped, n, n)) }, onShow = {
            // the beginning is often quiet, the middle tells more
            val f = vm.ui.value.film; if (f.durationMs > 0) pv.show(f.durationMs * 2 / 5, f.durationMs)
        }) { open(null) }; return@Column }
        if (panel == Panel.EFFECTS) { EffectBrowser(film, ui.scene, layer, ui.scene ?: film.sceneAt(pv.pos), vm, onShow = { show(ui.scene, layer, it) }) { open(null) }; return@Column }
        if (panel == Panel.FONT && layer?.isText == true) { FontBrowser(layer, { k -> ui.scene?.let { s -> vm.commit { f -> f.updateLayer(s.id, layer.copy(style = k)) } } }) { open(null) }; return@Column }

        // ---- storyboard
        Board(film, ui.selected, pv.pos, pv.playing,
            onTap = { s ->
                recording = false; layerId = null
                if (s.kind == Kind.EMPTY) {
                    vm.select(null)
                    if (s.hint?.stopMotion == true) camera = s.id else choose(Target.FILL, s.id)
                } else if (ui.selected == s.id) vm.select(null)
                else {
                    // going from card to card with the voice or the captions stays in there
                    val stay = panel.takeIf { it == Panel.CAPTIONS || (it == Panel.VOICE && !film.covers(s.id)) }
                    vm.select(s.id); open(stay, s.id); pv.player.pause(); pv.seek(film.visibleFrom(s.id))
                }
            },
            curve = curve.takeIf { film.mood != null && panel != Panel.CAPTIONS }, onCurve = { id, v -> vm.gesture { f -> f.update(id) { if (curve == CurveKind.ENERGY) it.copy(energy = v) else it.copy(joy = v) } } },
            onVoice = { s -> recording = false; layerId = null; vm.select(s.id); open(Panel.VOICE, s.id); pv.player.pause(); pv.seek(film.startOf(s.id)) }, onMove = vm::move, onMoved = vm::endGesture, onAdd = { adding = true })

        // ---- tools: the whole film, or the selected card. Every tool starts at its top.
        val toolScroll = remember(ui.selected, panel, layerId) { androidx.compose.foundation.ScrollState(0) }
        Column(Modifier.fillMaxWidth().height(if (panel == Panel.CAPTIONS) 316.dp else if (ui.scene == null && film.mood == null) 206.dp else 248.dp).background(Skin.Surface, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).padding(horizontal = 16.dp, vertical = 12.dp).verticalScroll(toolScroll), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val s = ui.scene
            val p = panel
            val onRecord = { if (recording) recording = false else if (c.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) record(s) else askMic.launch(Manifest.permission.RECORD_AUDIO) }
            val ready = !pv.loading && pv.error == null && film.shown.isNotEmpty()
            /** Makes it plain whether this is about one card or everything. */
            @Composable fun title(what: Int) = stringResource(what) + " · " + if (s == null) stringResource(R.string.whole_film) else stringResource(R.string.scene_n, film.scenes.indexOf(s) + 1)
            if (p == Panel.CAPTIONS) {
                PanelHeader(title(R.string.captions)) { layerId = null; open(null) }
                CaptionPanel(film, s, vm, pv.pos, cue, speechAllowed, onScrub = { if (it == null) pv.settle() else pv.scrub(it) },
                    onPick = { q -> cue = q?.cue; if (q != null) { pv.player.pause(); pv.seek(q.from) } },
                    onNew = { pv.player.pause(); editCue = null to it },
                    onText = { q -> pv.player.pause(); pv.seek(q.from); editCue = q to 0L..0L },
                    onMake = { lang -> if (lang == null) askSpeech = true else vm.recordings(s).let { all ->
                        val fresh = all.filter { film.cues[it].isNullOrEmpty() }
                        if (fresh.isEmpty()) askReplace = lang to all else captions(lang, fresh)
                    } },
                    onRevoke = { prefs.edit().putBoolean("speech", false).apply(); speechAllowed = false })
            } else if (s == null && p == Panel.VOICE) {
                PanelHeader(title(R.string.voice)) { recording = false; open(null) }
                FilmVoicePanel(film, vm, recording, ready, level, clock(pv.pos.takeIf { it < film.durationMs - 300 } ?: 0), onRecord) { open(Panel.CAPTIONS) }
            } else if (s == null) FilmTools(film, vm, curve, onTemplate = { naming = true }, onPanel = { pv.player.pause(); open(it) }) { curve = it }
            else if (layer != null) LayerPanel(s, layer, vm, onEdit = { if (layer.isPicture) choose(Target.PICTURE, s.id, layer.id) else editText = s.id to layer }, onPanel = { pv.player.pause(); open(it) }) { layerId = it }
            else if (p != null) {
                PanelHeader(title(p.label)) { recording = false; open(null) }
                when (p) {
                    Panel.FRAME -> FramePanel(s, vm)
                    Panel.SPEED -> SpeedPanel(s, vm)
                    Panel.VOLUME -> {
                        BrandSlider(s.volume, 0f..1.5f, if (s.volume == 0f) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp, percent(s.volume), vm::endGesture) { v -> vm.gesture { f -> f.update(s.id) { it.copy(volume = v) } } }
                        BalancePill(film, vm)
                        Text(stringResource(R.string.balance_hint), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Panel.VOICE -> VoicePanel(film, s, vm, recording, ready, level, onRecord) { open(Panel.CAPTIONS) }
                    else -> {}
                }
            } else SceneTools(film, s, vm, pv.pos, trim, onSeek = pv::seek, onText = { editText = s.id to Layer(y = if (s.layers.isEmpty()) 0.8f else 0.5f) }, onSticker = { stickerSheet = true },
                onPanel = { pv.player.pause(); open(it) }, onCover = { choose(Target.COVER, s.id, "${pv.pos}") }, onReshoot = { camera = s.id }, onReplace = { choose(Target.FILL, s.id) })
        }
    }
    // Android cuts its own toasts after two lines; at the top it doesn't hide the tools
    Box(Modifier.fillMaxSize().statusBarsPadding().padding(top = 52.dp), Alignment.TopCenter) {
        SnackbarHost(messages) { Snackbar(it, containerColor = Color.White, contentColor = Skin.Bg, shape = RoundedCornerShape(18.dp)) }
    }
    if (adding) ModalBottomSheet({ adding = false }, containerColor = Skin.Surface2) {
        Column(Modifier.padding(18.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val titleText = stringResource(R.string.title_default)
            SheetRow(Icons.Rounded.PhotoLibrary, stringResource(R.string.add_clips)) { adding = false; pickMany.launch(media) }
            SheetRow(Icons.Rounded.Videocam, stringResource(R.string.cap_long)) { adding = false; shooting = arrayListOf(Target.NEW.name) }
            SheetRow(Icons.Rounded.Animation, stringResource(R.string.stop_motion)) { adding = false; camera = "" }
            SpareRow(film.spare) { m -> adding = false; vm.takeSpare(m, null) }
            SheetRow(Icons.Rounded.Title, stringResource(R.string.add_title)) { adding = false; vm.insert(listOf(Scene(kind = Kind.TITLE, layers = listOf(Layer.title(titleText)), endMs = 2500))) }
        }
    }
    source?.let { t ->
        val what = Target.valueOf(t[0]); val s = film.scenes.find { it.id == t[1] }
        ModalBottomSheet({ source = null }, containerColor = Skin.Surface2) {
            Column(Modifier.padding(18.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (what == Target.FILL && s?.kind == Kind.EMPTY) (s.ask ?: s.hint?.let { stringResource(it.res) })?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
                if (what == Target.FILL) SpareRow(film.spare) { m -> source = null; vm.takeSpare(m, t[1]) }
                SheetRow(Icons.Rounded.Videocam, stringResource(if (what == Target.PICTURE) R.string.cap_shoot else R.string.cap_long)) { source = null; shooting = t }
                SheetRow(Icons.Rounded.PhotoLibrary, stringResource(R.string.cap_pick)) {
                    source = null
                    when (what) {
                        Target.PICTURE -> { picturing = t[1] to t[2]; pickPicture.launch(media) }
                        Target.COVER -> { covering = t[1]; coverAt = t[2].toLong(); pickCover.launch(media) }
                        else -> { filling = t[1]; pickOne.launch(media) }
                    }
                }
            }
        }
    }
    if (stickerSheet) ModalBottomSheet({ stickerSheet = false }, containerColor = Skin.Surface2) {
        Column(Modifier.padding(18.dp).navigationBarsPadding(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SheetRow(Icons.Rounded.ContentCut, stringResource(R.string.from_sdigga)) {
                stickerSheet = false; stickerFor = ui.selected
                val found = listOf(SDIGGA, "$SDIGGA.test").any { pkg -> try { sdigga.launch(Intent(PICK_STICKER).setPackage(pkg)); true } catch (_: ActivityNotFoundException) { false } }
                if (!found) { stickerFor = null; noSdigga = true }
            }
            SheetRow(Icons.Rounded.PhotoLibrary, stringResource(R.string.from_picture)) { stickerSheet = false; stickerFor = ui.selected; pickSticker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }
        }
    }
    speechTrouble?.let { (text, details) ->
        val clip = androidx.compose.ui.platform.LocalClipboardManager.current
        AlertDialog({ speechTrouble = null }, containerColor = Skin.Surface2, title = { Text(stringResource(R.string.captions)) },
            text = { Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) { Text(text); Text(details, color = Skin.Muted, style = MaterialTheme.typography.bodySmall) } },
            confirmButton = {
                val h = remember { Recogniser.help(c) }
                h.action?.let { TextButton({ speechTrouble = null; h.open(c) }) { Text(stringResource(it)) } }
                TextButton({ speechTrouble = null }) { Text(stringResource(R.string.ok)) }
            },
            dismissButton = { TextButton({ clip.setText(androidx.compose.ui.text.AnnotatedString(details)) }) { Text(stringResource(R.string.copy_details)) } })
    }
    if (askSpeech) AlertDialog({ askSpeech = false }, containerColor = Skin.Surface2, title = { Text(stringResource(R.string.speech_ask)) }, text = { Text(stringResource(R.string.speech_ask_text)) },
        confirmButton = { TextButton({ askSpeech = false; prefs.edit().putBoolean("speech", true).apply(); speechAllowed = true }) { Text(stringResource(R.string.speech_allow)) } },
        dismissButton = { TextButton({ askSpeech = false }) { Text(stringResource(R.string.cancel)) } })
    askReplace?.let { (lang, files) ->
        AlertDialog({ askReplace = null }, containerColor = Skin.Surface2, title = { Text(stringResource(R.string.captions_replace)) }, text = { Text(stringResource(R.string.captions_replace_text)) },
            confirmButton = { TextButton({ askReplace = null; captions(lang, files) }) { Text(stringResource(R.string.replace)) } },
            dismissButton = { TextButton({ askReplace = null }) { Text(stringResource(R.string.cancel)) } })
    }
    editCue?.let { (old, room) ->
        TextDialog(stringResource(if (old == null) R.string.captions_new_title else R.string.captions_edit), null, old?.text ?: "", 160, { editCue = null }) { t ->
            if (old != null) vm.commit { it.withText(old, t) }
            else if (t.isNotEmpty()) {
                val id = newId()
                vm.commit { it.withCaption(t, room.first, minOf(room.last, room.first + maxOf(1500, 700 + 70L * t.length)), id) }
                cue = id; pv.seek(room.first)
            }
        }
    }
    if (noSdigga) AlertDialog({ noSdigga = false }, containerColor = Skin.Surface2, title = { Text(stringResource(R.string.no_sdigga)) }, text = { Text(stringResource(R.string.no_sdigga_text)) },
        confirmButton = { TextButton({ noSdigga = false; runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, "market://details?id=$SDIGGA".toUri())) } }) { Text(stringResource(R.string.open_store)) } },
        dismissButton = { TextButton({ noSdigga = false }) { Text(stringResource(R.string.cancel)) } })
    if (naming) TextDialog(stringResource(R.string.save_template), stringResource(R.string.save_template_hint), film.name, 40, { naming = false }) { t ->
        if (t.isNotEmpty()) { vm.saveAsTemplate(t); say(R.string.template_saved) }
    }
    editText?.let { (sceneId, l) ->
        TextDialog(stringResource(R.string.text_hint), null, l.text, 120, { editText = null }) { t ->
            val known = film.scenes.find { it.id == sceneId }?.layers?.any { it.id == l.id } == true
            when {
                t.isEmpty() -> if (known) vm.deleteLayer(sceneId, l.id)
                known -> vm.commit { f -> f.updateLayer(sceneId, l.copy(text = t)) }
                else -> { vm.addLayer(sceneId, l.copy(text = t)); layerId = l.id; if (film.sceneAt(pv.pos)?.id != sceneId) pv.seek(film.startOf(sceneId)) }
            }
        }
    }
    ui.export?.let { ExportDialog(it, film, film.scenes.size - film.shown.size, vm::closeExport) }
}

/** What was chosen for the film but isn't in it. */
@Composable
private fun SpareRow(spare: List<Medium>, onPick: (Medium) -> Unit) {
    if (spare.isEmpty()) return
    Text(stringResource(R.string.spare), color = Skin.Muted, style = MaterialTheme.typography.labelMedium)
    androidx.compose.foundation.lazy.LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items(spare.size, { spare[it].uri }) { i -> val name = stringResource(R.string.spare_n, i + 1); Thumb(remember(spare[i]) { Scene(kind = Kind.EMPTY).with(spare[i]) }, Aspect.TALL, Modifier.size(64.dp, 80.dp).clip(RoundedCornerShape(12.dp)).bouncyClick { onPick(spare[i]) }.semantics { contentDescription = name }) }
    }
}

/** What a new picture is for: new cards, one card, a place inside a shape, or over a running clip. */
private enum class Target { NEW, FILL, PICTURE, COVER }

/** What to film for a card that is there already. */
private fun Film.shotFor(s: Scene) = wanted().find { s.kind == Kind.EMPTY && it.slot == s.slotId }?.let { Shot(it.slot, it.ask, it.ms, false, it.ratio) } ?: Shot(s.id, null, (s.durationMs * s.speed).toLong(), false, ratioOf(s))

private const val SDIGGA = "com.kaiec.stickerapp"
private const val PICK_STICKER = "com.kaiec.stickerapp.action.PICK_STICKER"
