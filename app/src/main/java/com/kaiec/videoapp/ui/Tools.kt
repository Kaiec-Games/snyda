@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)

package com.kaiec.videoapp.ui

import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*

@Composable
internal fun FilmTools(film: Film, vm: EditorViewModel, curve: CurveKind, onTemplate: () -> Unit, onPanel: (Panel) -> Unit, onCurve: (CurveKind) -> Unit) {
    Text(stringResource(R.string.whole_film), style = MaterialTheme.typography.titleSmall)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Tool(Icons.Rounded.MusicNote, stringResource(R.string.music) + (film.mood?.let { " · " + stringResource(it.label) } ?: ""), on = film.mood != null, tint = Skin.Lime) { onPanel(Panel.MUSIC) }
        if (film.shown.isNotEmpty()) {
            Tool(Icons.Rounded.AutoAwesome, stringResource(R.string.effects), on = film.fx.isNotEmpty() || film.look != Look.NONE, tint = Skin.Pink) { onPanel(Panel.EFFECTS) }
            Tool(Icons.Rounded.Mic, stringResource(R.string.voice), on = film.spoken().isNotEmpty(), tint = Skin.Cyan) { onPanel(Panel.VOICE) }
            Tool(Icons.Rounded.Subtitles, stringResource(R.string.captions), on = film.caption != null && film.captions.isNotEmpty(), tint = Skin.Yellow) { onPanel(Panel.CAPTIONS) }
        }
    }
    if (film.mood != null) FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        for (k in CurveKind.entries) Pill(curve == k, { onCurve(k) }) { Text(k.emoji); Text(stringResource(k.label), style = MaterialTheme.typography.labelMedium) }
        Text(stringResource(curve.hint), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.format), style = MaterialTheme.typography.titleSmall)
        for (a in Aspect.entries) Pill(film.aspect == a, { vm.commit { it.copy(aspect = a) } }) { Text(a.label, style = MaterialTheme.typography.labelMedium) }
    }
    if (film.scenes.isNotEmpty()) Tool(Icons.Rounded.DashboardCustomize, stringResource(R.string.save_template), tint = Skin.Muted, onClick = onTemplate)
    Text(stringResource(R.string.hint_board), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
}

@Composable
internal fun SceneTools(film: Film, s: Scene, vm: EditorViewModel, pos: Long, trim: Trimming, onSeek: (Long) -> Unit, onText: () -> Unit, onSticker: () -> Unit, onPanel: (Panel) -> Unit, onCover: () -> Unit, onReshoot: () -> Unit, onReplace: () -> Unit) {
    val over = film.covers(s.id)
    if (over) Text(stringResource(R.string.over_hint), color = Skin.Cyan, style = MaterialTheme.typography.bodySmall)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(R.string.scene_n, film.scenes.indexOfFirst { it.id == s.id } + 1), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        if (!s.isClip) LengthPill(s, vm)
        else Text(if (s.kind == Kind.STOPMOTION) s.usedFrames.size.let { pluralStringResource(R.plurals.frames_n, it, it, secs(s.durationMs)) } else secs(s.durationMs), color = Skin.Lime, style = MaterialTheme.typography.labelMedium)
    }
    if (s.isClip) TrimBar(film, s, vm, trim) {
        // stay at the end that was moved
        onSeek(if (trim.end) film.startOf(s.id) + (vm.ui.value.scene ?: s).durationMs - 40 else film.startOf(s.id))
    } else Slider(s.durationMs.toFloat(), { v -> vm.gesture { f -> f.update(s.id) { it.copy(startMs = 0, endMs = (v / 100).toLong() * 100) } } },
        valueRange = 500f..10000f, onValueChangeFinished = vm::endGesture, colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Skin.Pink, inactiveTrackColor = Skin.Surface3))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Tool(Icons.Rounded.TextFields, stringResource(R.string.text), tint = Skin.Yellow, onClick = onText)
        Tool(Icons.Rounded.EmojiEmotions, stringResource(R.string.sticker), tint = Skin.Yellow, onClick = onSticker)
        Tool(Icons.Rounded.AutoAwesome, stringResource(R.string.effects), on = s.look != Look.NONE || s.fx.isNotEmpty() || s.move != Move.NONE || s.sound != null, tint = Skin.Pink) { onPanel(Panel.EFFECTS) }
        if (s.kind != Kind.TITLE) Tool(Icons.Rounded.Crop, stringResource(R.string.frame), on = s.framing != Framing() || s.window != null, tint = Skin.Pink) { onPanel(Panel.FRAME) }
        else Tool(Icons.Rounded.Wallpaper, stringResource(R.string.back_label), on = s.back != null, tint = Skin.Pink) { onPanel(Panel.FRAME) }
        if (s.isClip) Tool(Icons.Rounded.Speed, stringResource(R.string.speed), on = s.speed != 1f, tint = Skin.Pink) { onPanel(Panel.SPEED) }
        if (s.kind == Kind.VIDEO && !over) Tool(if (s.volume == 0f) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp, stringResource(R.string.volume), on = s.volume != 1f, tint = Skin.Cyan) { onPanel(Panel.VOLUME) }
        if (!over) Tool(Icons.Rounded.Mic, stringResource(R.string.voice), on = s.speech.isNotEmpty(), tint = Skin.Cyan) { onPanel(Panel.VOICE) }
        Tool(Icons.Rounded.Subtitles, stringResource(R.string.captions), tint = Skin.Yellow) { onPanel(Panel.CAPTIONS) }
        if (s.isClip) {
            Tool(Icons.Rounded.ContentCut, stringResource(R.string.split), enabled = s.cutAt(pos - film.startOf(s.id)) != null) { vm.split(s.id, pos) }
        }
        if (s.kind == Kind.VIDEO && !over) Tool(Icons.Rounded.AddPhotoAlternate, stringResource(R.string.cover), tint = Skin.Lime, onClick = onCover)
        if (over || film.base.lastOrNull()?.scene?.id != s.id) Tool(Icons.Rounded.Layers, stringResource(R.string.over), on = over, tint = Skin.Lime) { vm.setOver(s.id, !over) }
        if (s.kind == Kind.STOPMOTION) Tool(Icons.Rounded.PhotoCamera, stringResource(R.string.reshoot), tint = Skin.Cyan, onClick = onReshoot)
        if (s.kind == Kind.VIDEO || s.kind == Kind.PHOTO) Tool(Icons.Rounded.SwapHoriz, stringResource(R.string.replace), onClick = onReplace)
        Tool(Icons.Rounded.ContentCopy, stringResource(R.string.duplicate)) { vm.insert(listOf(s.copy(id = newId(), speech = emptyList()))) }
        Tool(Icons.Rounded.Delete, stringResource(R.string.delete), tint = Color(0xFFFF5C7A)) { vm.commit { it.copy(scenes = it.scenes.filter { x -> x.id != s.id }) } }
    }
}
