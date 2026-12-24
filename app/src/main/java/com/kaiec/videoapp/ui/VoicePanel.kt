@file:OptIn(ExperimentalLayoutApi::class)

package com.kaiec.videoapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*

@Composable
private fun RecordRow(recording: Boolean, ready: Boolean, level: Float, onRecord: () -> Unit, more: @Composable () -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        GradientButton(
            stringResource(if (recording) R.string.stop else R.string.record), onRecord,
            icon = if (recording) Icons.Rounded.Stop else Icons.Rounded.Mic, enabled = recording || ready, brush = if (recording) SolidColor(Color(0xFFFF4D6D)) else Skin.brand,
        )
        if (recording) Box(Modifier.weight(1f).height(14.dp).clip(CircleShape).background(Skin.Surface3)) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(kotlin.math.sqrt(level).coerceIn(0f, 1f)).background(Skin.limeBrush))
        } else more()
    }

/** Whether a voice stays at its place in the film or belongs to the cards. null = some of both. */
@Composable
private fun Belongs(toCard: Boolean?, cardLabel: Int, hint: Int, onChange: (Boolean) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill(toCard == false, { if (toCard != false) onChange(false) }) { Box(Modifier.size(10.dp).background(Skin.Cyan, CircleShape)); Text(stringResource(R.string.voice_runs), style = MaterialTheme.typography.labelMedium) }
        Pill(toCard == true, { if (toCard != true) onChange(true) }) { Box(Modifier.size(10.dp).background(Skin.Pink, CircleShape)); Text(stringResource(cardLabel), style = MaterialTheme.typography.labelMedium) }
    }
    Text(stringResource(hint), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
}

/** Voice of one card: record it here, or take over the part of the running voice above it. */
@Composable
fun VoicePanel(film: Film, s: Scene, vm: EditorViewModel, recording: Boolean, ready: Boolean, level: Float, onRecord: () -> Unit, onCaptions: () -> Unit) {
    val start = film.startOf(s.id); val own = s.speech.isNotEmpty(); val runs = !own && film.speech.any { it.part(start, start + s.durationMs) != null }
    RecordRow(recording, ready, level, onRecord) {
        Text(stringResource(R.string.voice_card, secs(s.durationMs)), color = Skin.Muted, style = MaterialTheme.typography.labelMedium)
    }
    if (recording) { Text(stringResource(R.string.voice_running), color = Skin.Muted, style = MaterialTheme.typography.bodySmall); return }
    if (own || runs) Belongs(own, R.string.voice_sticks, if (own) R.string.voice_sticks_hint else R.string.voice_runs_hint) { if (it) vm.pinSpeech(listOf(s.id)) else vm.unpinSpeech(listOf(s.id)) }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Tool(Icons.Rounded.Subtitles, stringResource(R.string.captions), tint = Skin.Yellow, onClick = onCaptions)
        if (own) Tool(Icons.Rounded.Delete, stringResource(R.string.voice_delete), tint = Color(0xFFFF5C7A)) { vm.commit { f -> f.update(s.id) { it.copy(speech = emptyList()) } } }
    }
    if (!own && !runs) Text(stringResource(R.string.voice_hint), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
}

@Composable
fun FilmVoicePanel(film: Film, vm: EditorViewModel, recording: Boolean, ready: Boolean, level: Float, from: String, onRecord: () -> Unit, onCaptions: () -> Unit) {
    val pinned = film.shown.filter { it.speech.isNotEmpty() }.map { it.id }; val runs = film.speech.isNotEmpty(); val cards = pinned.isNotEmpty()
    RecordRow(recording, ready, level, onRecord) { Text(stringResource(R.string.voice_from, from), color = Skin.Muted, style = MaterialTheme.typography.labelMedium) }
    if (recording) { Text(stringResource(R.string.voice_running_film), color = Skin.Muted, style = MaterialTheme.typography.bodySmall); return }
    if (runs || cards) Belongs(if (runs && cards) null else cards, R.string.voice_sticks_all, if (runs && cards) R.string.voice_mixed_hint else if (cards) R.string.voice_sticks_all_hint else R.string.voice_runs_hint) {
        if (it) vm.pinSpeech(film.base.map { b -> b.scene.id }) else vm.unpinSpeech(pinned)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Tool(Icons.Rounded.Subtitles, stringResource(R.string.captions), tint = Skin.Yellow, onClick = onCaptions)
        if (runs) Tool(Icons.Rounded.Delete, stringResource(R.string.voice_delete), tint = Color(0xFFFF5C7A)) { vm.commit { it.copy(speech = emptyList()) } }
    }
    if (!runs && !cards) Text(stringResource(R.string.voice_hint), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
}
