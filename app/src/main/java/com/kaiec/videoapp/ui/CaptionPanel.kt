@file:OptIn(ExperimentalLayoutApi::class)

package com.kaiec.videoapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.OpenInNew
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*

private fun speechApp(c: android.content.Context) = runCatching { c.packageManager.run { getApplicationLabel(getApplicationInfo(Recogniser.SPEECH_APP, 0)).toString() } }.getOrNull() ?: "Speech Recognition & Synthesis"

fun Recogniser.Help.text(c: android.content.Context): String = when (this) {
    Recogniser.Help.OLD_ANDROID -> c.getString(R.string.speech_old, android.os.Build.VERSION.RELEASE)
    Recogniser.Help.INSTALL -> c.getString(R.string.speech_install, speechApp(c))
    Recogniser.Help.ENABLE -> c.getString(R.string.speech_enable, speechApp(c))
    Recogniser.Help.UPDATE -> c.getString(R.string.speech_update, speechApp(c))
}

val Recogniser.Help.action: Int? get() = when (this) {
    Recogniser.Help.OLD_ANDROID -> null
    Recogniser.Help.ENABLE -> R.string.speech_open_settings
    else -> R.string.speech_open_store
}

/** Leaves the app for the place where the user can fix it. */
fun Recogniser.Help.open(c: android.content.Context) {
    val id = Recogniser.SPEECH_APP
    val ways = if (this == Recogniser.Help.ENABLE) listOf(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS to "package:$id")
        else listOf(android.content.Intent.ACTION_VIEW to "market://details?id=$id", android.content.Intent.ACTION_VIEW to "https://play.google.com/store/apps/details?id=$id")
    if (ways.none { (a, u) -> runCatching { c.startActivity(android.content.Intent(a, android.net.Uri.parse(u))) }.isSuccess })
        android.widget.Toast.makeText(c, R.string.speech_no_store, android.widget.Toast.LENGTH_LONG).show()
}

@Composable
private fun HelpText(h: Recogniser.Help?) { if (h != null) Text(h.text(androidx.compose.ui.platform.LocalContext.current), color = Skin.Cyan, style = MaterialTheme.typography.bodySmall) }

/** "Deutsch", or "English (United Kingdom)" when there are several of a kind. */
private fun languageName(tag: String, all: List<String>, c: android.content.Context): String {
    val l = java.util.Locale.forLanguageTag(tag.replace('_', '-')); val app = c.resources.configuration.locales[0]
    val twins = all.count { java.util.Locale.forLanguageTag(it.replace('_', '-')).language == l.language } > 1
    return (if (twins) l.getDisplayName(app) else l.getDisplayLanguage(app)).replaceFirstChar { it.titlecase(app) }
}

/** The recogniser's part: agree first, then one button for each language that is on the phone. */
@Composable
private fun Recognise(vm: EditorViewModel, allowed: Boolean, onMake: (String?) -> Unit) {
    // checked again when the user comes back from the settings or the store
    val c = androidx.compose.ui.platform.LocalContext.current
    var help by remember { mutableStateOf(Recogniser.missing(c)) }
    val languages by vm.languages.collectAsStateWithLifecycle()
    var more by remember { mutableStateOf(false) }
    androidx.lifecycle.compose.LifecycleResumeEffect(allowed) { help = Recogniser.missing(c); if (allowed && help == null) vm.findLanguages(); onPauseOrDispose { } }
    val h = help; val l = languages
    HelpText(h)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        when {
            h != null -> h.action?.let { Tool(Icons.AutoMirrored.Rounded.OpenInNew, stringResource(it), tint = Skin.Lime) { h.open(c) } }
            !allowed -> Tool(Icons.Rounded.AutoAwesome, stringResource(R.string.captions_auto), tint = Skin.Lime) { onMake(null) }
            l == null -> CircularProgressIndicator(Modifier.size(24.dp), color = Skin.Cyan)
            else -> {
                for (tag in l.ready) Tool(Icons.Rounded.AutoAwesome, stringResource(R.string.captions_make, languageName(tag, l.ready, c)), tint = Skin.Lime) { onMake(tag) }
                if (l.more.isNotEmpty()) Tool(Icons.Rounded.Language, stringResource(R.string.captions_more), tint = Skin.Muted) { more = true }
            }
        }
    }
    if (more && l != null) AlertDialog({ more = false }, containerColor = Skin.Surface2, title = { Text(stringResource(R.string.captions_more)) },
        text = {
            Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.captions_more_hint), Modifier.padding(bottom = 8.dp), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
                for ((name, tag) in l.more.map { languageName(it, l.more, c) to it }.sortedBy { it.first })
                    Text(name, Modifier.fillMaxWidth().clickable { more = false; onMake(tag) }.padding(vertical = 11.dp))
            }
        }, confirmButton = { TextButton({ more = false }) { Text(stringResource(R.string.cancel)) } })
}

/** All captions of the film or of one card. Recognition is optional; every caption can be typed, moved and removed by itself. */
@Composable
fun CaptionPanel(film: Film, scene: Scene?, vm: EditorViewModel, pos: Long, picked: String?, allowed: Boolean, onScrub: (Long?) -> Unit, onPick: (Caption?) -> Unit, onNew: (LongRange) -> Unit, onText: (Caption) -> Unit, onMake: (String?) -> Unit, onRevoke: () -> Unit) {
    val progress by vm.captioning.collectAsStateWithLifecycle()
    progress?.let {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            CircularProgressIndicator(Modifier.size(24.dp), color = Skin.Cyan); Text(stringResource(R.string.captions_running, it), Modifier.weight(1f))
            Tool(Icons.Rounded.Close, stringResource(R.string.cancel)) { vm.stopCaptions() }
        }
        return
    }
    val start = scene?.let { film.startOf(it.id) } ?: 0L; val end = scene?.let { start + it.durationMs } ?: film.durationMs
    val list = film.captions.filter { it.from < end && it.to > start }
    val voice = remember(film, scene?.id) { vm.recordings(scene).isNotEmpty() }
    val room = remember(film, pos) { film.roomAt(pos) }
    room?.let { Tool(Icons.Rounded.Add, stringResource(R.string.captions_new, clock(it.first)), tint = Skin.Yellow) { onNew(it) } }
    for (q in list) key(q.cue, q.from) { CaptionRow(film, q, vm, picked == q.cue, pos in q.from until q.to, onScrub, onPick, onText) }
    if (voice) Recognise(vm, allowed, onMake) else Text(stringResource(if (list.isEmpty()) R.string.captions_empty else R.string.captions_no_voice), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
    film.caption?.let { cap -> if (list.isNotEmpty()) ColorRow(cap.color) { col -> vm.commit { it.copy(caption = cap.copy(color = col)) } } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (film.captions.isNotEmpty()) Tool(if (film.caption != null) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, stringResource(if (film.caption != null) R.string.captions_hide else R.string.captions_show)) {
            vm.commit { it.copy(caption = if (it.caption != null) null else Layer.captions()) }
        }
        if (allowed) Tool(Icons.Rounded.Block, stringResource(R.string.speech_revoke), tint = Skin.Muted, onClick = onRevoke)
    }
    if (list.isNotEmpty()) Text(stringResource(R.string.captions_hint), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
}

/** One caption; when picked it opens and can be changed. */
@Composable
private fun CaptionRow(film: Film, q: Caption, vm: EditorViewModel, picked: Boolean, now: Boolean, onScrub: (Long?) -> Unit, onPick: (Caption?) -> Unit, onText: (Caption) -> Unit) {
    val open = q.text.isEmpty()
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (picked) Skin.Surface3 else Skin.Surface2)
        .border(2.dp, if (now) Skin.Yellow else Color.Transparent, RoundedCornerShape(16.dp))) {
        Row(Modifier.fillMaxWidth().clickable { if (open) onText(q) else onPick(if (picked) null else q) }.padding(horizontal = 12.dp, vertical = 10.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
            Text(clock(q.from), color = Skin.Lime, style = MaterialTheme.typography.labelMedium)
            Text(if (open) stringResource(R.string.captions_unknown) else q.text, Modifier.weight(1f), color = if (open) Skin.Yellow else Color.White, style = MaterialTheme.typography.bodyMedium)
            if (open) IconButton({ vm.commit { it.withoutCaption(q) } }, Modifier.size(28.dp)) { Icon(Icons.Rounded.Close, stringResource(R.string.delete), tint = Skin.Muted) }
        }
        if (picked && !open) Column(Modifier.padding(start = 12.dp, end = 12.dp, bottom = 10.dp)) {
            // the range stays put while a handle is dragged, then makes room again
            var round by remember { mutableIntStateOf(0) }
            val room = remember(round) {
                val said = film.captions.filter { it.text.isNotEmpty() }; val i = said.indexOfFirst { it.cue == q.cue && it.from == q.from }
                val a = maxOf(said.getOrNull(i - 1)?.let { it.from + Captions.SHORTEST } ?: 0, q.from - 4000); val b = minOf(said.getOrNull(i + 1)?.from ?: film.durationMs, q.to + 4000)
                a.toFloat()..maxOf(b, a + Captions.SHORTEST).toFloat()
            }
            RangeSlider(q.from.toFloat().coerceIn(room)..q.to.toFloat().coerceIn(room), { r ->
                val a = r.start.toLong(); val b = r.endInclusive.toLong()
                onScrub(if (a != q.from) a else b - 40)
                if (b - a >= Captions.SHORTEST) vm.gesture { f -> f.captions.find { it.cue == q.cue }?.let { f.withTimes(it, a, b) } ?: f }
            }, valueRange = room, onValueChangeFinished = { vm.endGesture(); onScrub(null); round++ },
                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Skin.Yellow, inactiveTrackColor = Skin.Surface))
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Tool(Icons.Rounded.Edit, stringResource(R.string.text)) { onText(q) }
                Tool(Icons.Rounded.Delete, stringResource(R.string.delete), tint = Color(0xFFFF5C7A)) { vm.commit { it.withoutCaption(q) }; onPick(null) }
                Text("${clock(q.from)} – ${clock(q.to)}", Modifier.weight(1f), color = Skin.Muted, style = MaterialTheme.typography.labelMedium, textAlign = androidx.compose.ui.text.style.TextAlign.End)
            }
        }
    }
}
