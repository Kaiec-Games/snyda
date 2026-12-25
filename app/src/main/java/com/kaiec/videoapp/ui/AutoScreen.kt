@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*
import com.kaiec.videoapp.music.Mood

private val LENGTHS = listOf(30_000L, 60_000L, 120_000L)
/** As many as the gallery lets one choose at once. */
internal const val MOST_MEDIA = 100

/** Makes a short film out of many clips and photos. What is in it and what isn't is seen below, and can be demanded or refused. */
@Composable
fun AutoScreen(id: String, chosen: List<String>, onClose: () -> Unit, onDone: (Film) -> Unit) {
    val c = LocalContext.current
    var uris by rememberSaveable { mutableStateOf(ArrayList(chosen)) }
    var marked by rememberSaveable { mutableStateOf(HashMap<String, String>()) }
    var length by rememberSaveable { mutableLongStateOf(LENGTHS[1]) }
    var mood by rememberSaveable { mutableStateOf<Mood?>(Mood.SUMMER) }
    var seed by rememberSaveable { mutableIntStateOf(0) }
    /** What stays when something is marked. */
    var kept by rememberSaveable { mutableStateOf(ArrayList<String>()) }
    var typing by remember { mutableStateOf(false) }
    var count by remember { mutableIntStateOf(0) }
    val seen by produceState<List<Seen>?>(null, uris) {
        value = null; count = 0
        val media = Pipeline.probe(c, uris.map { it.toUri() })
        value = Pipeline.see(c, media) { count = it }
    }
    val marks = remember(marked) { marked.mapValues { Auto.Mark.valueOf(it.value) } }
    val film = remember(seen, marks, length, mood, seed) { seen?.let { Auto.film(it, marks, length, mood, seed, id, kept.toSet()) } ?: Film(id) }
    val pv = rememberPreview(film, SMALL, false)
    val more = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(MOST_MEDIA)) { l -> if (l.isNotEmpty()) uris = ArrayList((uris + l.map { it.toString() }).distinct()) }
    BackHandler(onBack = onClose)

    Column(Modifier.fillMaxSize().blobBackground().statusBarsPadding().navigationBarsPadding()) {
        TopRow(stringResource(R.string.auto), onClose) { GradientButton(stringResource(R.string.fill_done), { pv.player.pause(); onDone(film) }, enabled = film.scenes.isNotEmpty(), height = 42.dp) }
        val all = seen
        if (all == null) Column(Modifier.fillMaxWidth().weight(1f), Arrangement.spacedBy(14.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
            CircularProgressIndicator({ count / uris.size.toFloat() }, color = Skin.Cyan, trackColor = Skin.Surface3)
            Text(stringResource(R.string.auto_looking, count, uris.size), color = Skin.Muted)
        } else DemoPlayer(pv, film, false, Modifier.fillMaxWidth().weight(1f))
        Column(Modifier.fillMaxWidth().weight(1.1f).background(Skin.Surface, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp)).padding(start = 16.dp, end = 16.dp, top = 14.dp), Arrangement.spacedBy(10.dp)) {
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(Icons.Rounded.Timer, stringResource(R.string.length), Modifier.size(20.dp), tint = Skin.Muted)
                for (l in LENGTHS) Pill(length == l, { length = l }) { Text(if (l < 60_000) stringResource(R.string.auto_sec, (l / 1000).toInt()) else stringResource(R.string.auto_min, (l / 60_000).toInt()), style = MaterialTheme.typography.labelMedium) }
                Pill(length !in LENGTHS, { typing = true }) { Text(if (length in LENGTHS) stringResource(R.string.auto_own) else exact(length), style = MaterialTheme.typography.labelMedium) }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                Icon(Icons.Rounded.MusicNote, stringResource(R.string.music), Modifier.size(20.dp), tint = Skin.Muted)
                for (m in Mood.entries + null) Pill(mood == m, { mood = m }) { Text(stringResource(m?.label ?: R.string.music_none), style = MaterialTheme.typography.labelMedium) }
            }
            if (all != null) {
                val used = film.scenes.map { it.uri }.toSet(); val row = remember(all) { Auto.ordered(all) }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(pluralStringResource(R.plurals.auto_used, all.size, used.size, all.size), style = MaterialTheme.typography.titleSmall)
                        Text(stringResource(R.string.auto_hint), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
                    }
                    Tool(Icons.Rounded.Casino, stringResource(R.string.variation), tint = Skin.Cyan) { kept = ArrayList(); seed++ }
                }
                LazyVerticalGrid(GridCells.Adaptive(76.dp), Modifier.weight(1f), contentPadding = PaddingValues(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(row, key = { it.medium.uri }) { s ->
                        val u = s.medium.uri
                        Choice(s.medium, u in used, marks[u]) {
                            kept = ArrayList(used.filterNotNull())
                            marked = HashMap(marked).apply { when (marks[u]) { null -> put(u, Auto.Mark.IN.name); Auto.Mark.IN -> put(u, Auto.Mark.OUT.name); Auto.Mark.OUT -> remove(u) } }
                        }
                    }
                    item {
                        Box(Modifier.aspectRatio(0.8f).clip(RoundedCornerShape(14.dp)).background(Skin.Surface2).bouncyClick { pv.player.pause(); more.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }, Alignment.Center) { Icon(Icons.Rounded.Add, stringResource(R.string.auto_more), tint = Skin.Lime) }
                    }
                }
            }
        }
    }
    if (typing) TimeDialog(stringResource(R.string.length), null, length, 5_000L..600_000L, { typing = false }) { length = it }
}

/** Bright if it is in the film. */
@Composable
private fun Choice(m: Medium, used: Boolean, mark: Auto.Mark?, onTap: () -> Unit) {
    val shape = RoundedCornerShape(14.dp)
    val label = stringResource(when (mark) { Auto.Mark.IN -> R.string.auto_in; Auto.Mark.OUT -> R.string.auto_out; null -> if (used) R.string.auto_yes else R.string.auto_no })
    Box(Modifier.aspectRatio(0.8f).clip(shape).background(Skin.Surface2).border(2.5.dp, if (used) Skin.brandWide else SolidColor(Color.Transparent), shape).bouncyClick(onClick = onTap).semantics { contentDescription = label }) {
        Thumb(remember(m) { Scene(kind = Kind.EMPTY).with(m) }, Aspect.TALL, Modifier.fillMaxSize().alpha(if (used) 1f else 0.35f))
        if (m.ms > 0) Text(secs(m.ms), Modifier.align(Alignment.BottomEnd).padding(5.dp).background(Color(0xAA000000), RoundedCornerShape(6.dp)).padding(horizontal = 5.dp, vertical = 1.dp), style = MaterialTheme.typography.labelSmall)
        if (mark != null) Icon(if (mark == Auto.Mark.IN) Icons.Rounded.Favorite else Icons.Rounded.Close, null, Modifier.align(Alignment.TopEnd).padding(5.dp).size(24.dp).background(if (mark == Auto.Mark.IN) Skin.Pink else Color(0xFFFF5C7A), CircleShape).padding(4.dp), tint = Color.White)
    }
}
