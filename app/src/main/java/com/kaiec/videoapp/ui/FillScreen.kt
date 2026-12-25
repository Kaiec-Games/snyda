@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@file:OptIn(ExperimentalLayoutApi::class)

package com.kaiec.videoapp.ui

import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.SnapshotStateMap
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*

/** What was chosen for a slot: the clip for whole cards, a still for places inside shapes. */
private class Pick(val medium: Medium?, val picture: String?)

private val mapSaver = listSaver<SnapshotStateMap<String, String>, String>({ m -> m.flatMap { listOf(it.key, it.value) } }, { l -> mutableStateMapOf<String, String>().apply { l.chunked(2).forEach { put(it[0], it[1]) } } })

/** One page for everything a template asks for. The film above it is already the real one, with placeholders. */
@Composable
fun FillScreen(template: Film, onClose: () -> Unit, onDone: (Film) -> Unit) {
    val c = LocalContext.current
    val uris = rememberSaveable(saver = mapSaver) { mutableStateMapOf<String, String>() }
    val answers = rememberSaveable(saver = mapSaver) { mutableStateMapOf<String, String>() }
    val phrases = rememberSaveable(saver = mapSaver) { mutableStateMapOf<String, String>() }
    val picks = remember { mutableStateMapOf<String, Pick>() }
    val wanted = remember(template) { template.wanted() }
    val stills = remember(template) { template.scenes.flatMap { it.layers }.filter { it.isPicture && it.image == null }.mapNotNull { it.slot }.toSet() }
    var reading by remember { mutableIntStateOf(0) }

    // also brings everything back after Android has closed the app in the background
    for ((slot, uri) in uris.toMap()) key(slot) {
        LaunchedEffect(uri) {
            reading++
            try {
                val m = Pipeline.probe(c, uri.toUri())
                val p = if (m != null && slot in stills) Layers.importPicture(c, template.id, uri.toUri()) else null
                if (m == null || (slot in stills && p == null)) { uris.remove(slot); picks.remove(slot); Toast.makeText(c, c.resources.getQuantityString(R.plurals.unreadable, 1, 1), Toast.LENGTH_LONG).show() } else picks[slot] = Pick(m, p)
            } finally { reading-- }
        }
    }
    val film = remember(template, picks.toMap(), answers.toMap(), phrases.toMap()) {
        picks.entries.fold(template.write(answers, phrases)) { f, (slot, p) -> f.fill(slot, p.medium, p.picture) }
    }
    val demo = film.copy(demo = true)
    val scroll = rememberScrollState()
    var slot by rememberSaveable { mutableStateOf<String?>(null) }
    /** The places being filmed one after the other. */
    var filming by rememberSaveable { mutableStateOf<ArrayList<String>?>(null) }
    filming?.let { l ->
        CaptureScreen(l.mapNotNull { id -> wanted.find { it.slot == id } }.map { Shot(it.slot, it.ask ?: it.hint?.let { h -> c.getString(h.res) }, it.ms, it.still, it.ratio) }, film.aspect, false,
            onTake = { s, uri -> uris[s.id] = uri.toString() }, onDone = { _, _ -> }, onClose = { filming = null })
        return
    }
    val pv = rememberPreview(demo, SMALL, false)
    val pickOne = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { u: Uri? -> slot?.let { if (u != null) uris[it] = u.toString() } }
    val pickMany = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(maxOf(2, wanted.size))) { l ->
        // in the order of the film, first where nothing has been chosen yet
        val open = wanted.map { it.slot }.let { s -> s.filter { it !in uris } + s.filter { it in uris } }
        l.zip(open).forEach { (u, s) -> uris[s] = u.toString() }
    }
    val media = PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)
    BackHandler(onBack = onClose)
    val done = { pv.player.pause(); onDone(film.copy(name = "", emoji = null, fields = emptyList())) }

    Column(Modifier.fillMaxSize().blobBackground().statusBarsPadding().navigationBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClose) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
            Text("${template.emoji ?: "⭐"} ${template.name}", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium)
            GradientButton(stringResource(R.string.fill_done), done, enabled = reading == 0, height = 42.dp)
        }
        // makes room for the keyboard
        val typing = WindowInsets.isImeVisible
        DemoPlayer(pv, demo, reading > 0, Modifier.fillMaxWidth().weight(if (typing) 0.8f else 1.15f))
        /** Shows the spot in the film that is being filled in. */
        fun look(at: (Scene) -> Boolean) { demo.scenes.find(at)?.let { s -> pv.player.pause(); pv.seek((demo.startOf(s.id) + s.durationMs * 3 / 5)) } }
        Column(Modifier.fillMaxWidth().weight(1f).background(Skin.Surface, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).verticalScroll(scroll).padding(horizontal = 16.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (wanted.isNotEmpty()) Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.fill_media), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.fill_count, wanted.count { it.slot in uris }, wanted.size), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
                }
            }
            // stop motion has its own camera, later in the film
            val filmable = wanted.filter { it.hint?.stopMotion != true }
            if (wanted.size > 1) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Tool(Icons.Rounded.PhotoLibrary, stringResource(R.string.fill_all), tint = Skin.Cyan) { pickMany.launch(media) }
                val open = filmable.filter { it.slot !in uris }.map { it.slot }
                if (open.size > 1) Tool(Icons.Rounded.Videocam, stringResource(R.string.fill_shoot), tint = Skin.Lime) { pv.player.pause(); filming = ArrayList(open) }
            }
            for ((i, w) in wanted.withIndex()) Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Skin.Surface2).bouncyClick { slot = w.slot; pickOne.launch(media) }.padding(8.dp),
                Arrangement.spacedBy(12.dp), Alignment.CenterVertically,
            ) {
                val p = uris[w.slot]?.let { picks[w.slot]?.medium }
                Box(Modifier.size(56.dp).clip(RoundedCornerShape(12.dp)).background(Skin.Surface3), Alignment.Center) {
                    if (p != null) Thumb(Scene(kind = Kind.EMPTY).with(p), Aspect.SQUARE, Modifier.fillMaxSize()) else Icon(if (w.still) Icons.Rounded.Photo else Icons.Rounded.Add, null, tint = Skin.Lime)
                }
                Column(Modifier.weight(1f)) {
                    Text(w.ask ?: stringResource((w.hint ?: Hint.CLIP).res), style = MaterialTheme.typography.bodyMedium)
                    val short = p != null && p.ms in 1 until w.ms - 300
                    Text(when {
                        short -> stringResource(R.string.fill_short, secs(p!!.ms), secs(w.ms))
                        w.hint?.stopMotion == true && p == null -> stringResource(R.string.fill_stop)
                        w.still -> stringResource(R.string.fill_still)
                        else -> stringResource(R.string.fill_length, secs(w.ms))
                    }, color = if (short) Skin.Orange else Skin.Muted, style = MaterialTheme.typography.bodySmall)
                }
                Text("${i + 1}", color = Skin.Faint, style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(end = 6.dp))
                if (w in filmable) IconButton({ pv.player.pause(); filming = arrayListOf(w.slot) }, Modifier.background(Skin.Surface3, CircleShape)) { Icon(if (w.still) Icons.Rounded.PhotoCamera else Icons.Rounded.Videocam, stringResource(R.string.fill_shoot_one, i + 1), tint = Skin.Lime) }
            }
            val texts = remember(template) { template.phrases() }
            if (template.fields.isNotEmpty() || texts.isNotEmpty()) Text(stringResource(R.string.fill_texts), Modifier.padding(top = 8.dp), style = MaterialTheme.typography.titleMedium)
            for (f in template.fields) Entry(f.ask, answers[f.id] ?: f.example, { answers[f.id] = it }) { look { s -> template.scenes.find { it.id == s.id }?.layers.orEmpty().any { "{${f.id}}" in it.text } } }
            for (t in texts) Entry(null, phrases[t] ?: t, { phrases[t] = it }) { look { s -> template.scenes.find { it.id == s.id }?.layers.orEmpty().any { it.text == t } } }
            val open = wanted.count { it.slot !in uris }
            if (open > 0) Text(pluralStringResource(R.plurals.fill_open, open, open), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Entry(label: String?, text: String, onChange: (String) -> Unit, onFocus: () -> Unit) {
    var v by rememberSaveable { mutableStateOf(text) }
    var had by remember { mutableStateOf(false) }
    val focus by rememberUpdatedState(onFocus)
    OutlinedTextField(v, { if (it.length <= 160) { v = it; onChange(it) } }, Modifier.fillMaxWidth().onFocusChanged { f -> val it = f.isFocused; if (it && !had) focus(); had = it },
        label = label?.let { { Text(it) } }, maxLines = 3, shape = RoundedCornerShape(16.dp))
}
