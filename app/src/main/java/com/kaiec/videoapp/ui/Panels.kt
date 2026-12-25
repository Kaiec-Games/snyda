@file:OptIn(ExperimentalLayoutApi::class, ExperimentalTextApi::class)

package com.kaiec.videoapp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.RotateRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.*
import androidx.compose.ui.unit.dp
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*
import java.util.Locale
import kotlin.math.roundToInt

/** Second level of the scene tools: one topic at a time, with a way back. */
enum class Panel(val label: Int) { EFFECTS(R.string.effects), FONT(R.string.font), MUSIC(R.string.music), FRAME(R.string.frame), SPEED(R.string.speed), VOLUME(R.string.volume), VOICE(R.string.voice), CAPTIONS(R.string.captions);
    /** Needs the room of the storyboard as well. */
    val large get() = this == EFFECTS || this == FONT || this == MUSIC
}

private val COLORS = listOf(0xFFFFFFFF, 0xFFFFD84D, 0xFFFF4FA3, 0xFF2EE6F5, 0xFFC6FF4A, 0xFFFF8A3D, 0xFF8B5CF6, 0xFF0E0A1F).map { it.toInt() }
private val SPEEDS = listOf(0.25f, 0.5f, 1f, 1.5f, 2f, 4f, 8f)

@Composable
fun PanelHeader(title: String, onBack: () -> Unit) = Row(verticalAlignment = Alignment.CenterVertically) {
    IconButton(onBack, Modifier.size(36.dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
    Text(title, style = MaterialTheme.typography.titleMedium)
}

@Composable
fun Tool(icon: ImageVector, label: String, enabled: Boolean = true, tint: Color = Color.White, on: Boolean = false, onClick: () -> Unit) =
    Pill(on, onClick, enabled = enabled) { Icon(icon, null, Modifier.size(18.dp), tint = tint); Text(label, style = MaterialTheme.typography.labelMedium) }

@Composable
fun BrandSlider(value: Float, range: ClosedFloatingPointRange<Float>, icon: ImageVector, label: String, onDone: () -> Unit, onChange: (Float) -> Unit) =
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(icon, null, Modifier.size(20.dp), tint = Skin.Muted)
        Slider(value, onChange, Modifier.weight(1f), valueRange = range, onValueChangeFinished = onDone,
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Skin.Pink, inactiveTrackColor = Skin.Surface3))
        Text(label, Modifier.width(48.dp), color = Skin.Lime, style = MaterialTheme.typography.labelMedium)
    }

fun percent(v: Float) = "${(v * 100).roundToInt()} %"

@Composable
internal fun ColorRow(color: Int, onPick: (Int) -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
    for (col in COLORS) Box(
        Modifier.size(38.dp).clip(CircleShape).background(Color(col)).border(3.dp, if (color == col) Skin.brandWide else SolidColor(Skin.Surface3), CircleShape).bouncyClick { onPick(col) },
    )
}

@Composable
fun LayerPanel(s: Scene, l: Layer, vm: EditorViewModel, onEdit: () -> Unit, onPanel: (Panel) -> Unit, onSelect: (String?) -> Unit) {
    PanelHeader(stringResource(if (l.isText) R.string.text else if (l.isPicture) R.string.picture else if (l.shape != null) R.string.shape else R.string.sticker)) { onSelect(null) }
    fun set(n: Layer) = vm.commit { f -> f.updateLayer(s.id, n) }
    if (l.image == null && !l.isPicture) ColorRow(l.color) { col -> vm.commit { f -> f.updateLayer(s.id, l.copy(color = col)) } }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Tool(Icons.Rounded.AutoAwesome, stringResource(R.string.effects), on = l.fx.isNotEmpty() || l.enter != Enter.NONE || l.until != null, tint = Skin.Pink) { onPanel(Panel.EFFECTS) }
        if (l.isText) Tool(Icons.Rounded.FontDownload, stringResource(R.string.font) + " · " + stringResource(l.style.label), tint = Skin.Yellow) { onPanel(Panel.FONT) }
        if (l.isText) Tool(Icons.Rounded.Edit, stringResource(R.string.edit_text), onClick = onEdit)
        if (l.isPicture) Tool(Icons.Rounded.SwapHoriz, stringResource(if (l.image == null) R.string.choose_picture else R.string.replace), onClick = onEdit)
        Tool(Icons.Rounded.ContentCopy, stringResource(R.string.duplicate)) {
            val n = l.copy(id = newId(), x = (l.x + 0.06f).coerceAtMost(0.95f), y = (l.y + 0.06f).coerceAtMost(0.95f))
            vm.commit { f -> f.update(s.id) { it.copy(layers = it.layers + n) } }; onSelect(n.id)
        }
        if (s.layers.size > 1) Tool(Icons.Rounded.FlipToFront, stringResource(R.string.to_front), enabled = s.layers.last().id != l.id) {
            vm.commit { f -> f.update(s.id) { it.copy(layers = it.layers.filter { x -> x.id != l.id } + l) } }
        }
        Tool(Icons.Rounded.Delete, stringResource(R.string.delete), tint = Color(0xFFFF5C7A)) { vm.deleteLayer(s.id, l.id); onSelect(null) }
    }
    if (l.shape != null) Choice(R.string.shape, Shape.entries, l.shape, { it.label }) { set(l.copy(shape = it)) }
    val last = (s.durationMs - 300).coerceAtLeast(0)
    if (l.enter != Enter.NONE || l.at > 0) BrandSlider((l.at / 1000f).coerceAtMost(last / 1000f), 0f..last.coerceAtLeast(1) / 1000f, Icons.Rounded.Schedule, secs(l.at), vm::endGesture) { v -> vm.gesture { f -> f.updateLayer(s.id, l.copy(at = (v * 10).roundToInt() * 100L)) } }
    Text(stringResource(R.string.layer_hint), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
}

@Composable
fun FramePanel(s: Scene, vm: EditorViewModel) {
    fun set(g: (Framing) -> Framing) = vm.commit { f -> f.update(s.id) { it.copy(framing = g(it.framing)) } }
    if (s.kind == Kind.TITLE) { BackChoice(s, vm); return }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Tool(Icons.AutoMirrored.Rounded.RotateRight, stringResource(R.string.turn)) { set { it.copy(turn = (it.turn + 1) % 4, panX = 0f, panY = 0f) } }
        Tool(Icons.Rounded.Flip, stringResource(R.string.mirror), on = s.framing.flip) { set { it.copy(flip = !it.flip, panX = -it.panX) } }
        Tool(Icons.Rounded.FitScreen, stringResource(R.string.fit), on = s.framing.fit) { set { it.copy(fit = !it.fit, zoom = 1f, panX = 0f, panY = 0f) } }
        Tool(Icons.Rounded.RestartAlt, stringResource(R.string.reset), enabled = s.framing != Framing()) { set { Framing() } }
    }
    BrandSlider(s.framing.zoom, 1f..5f, Icons.Rounded.ZoomIn, String.format(Locale.getDefault(), "%.1f×", s.framing.zoom), vm::endGesture) { v -> vm.gesture { f -> f.update(s.id) { it.copy(framing = it.framing.copy(zoom = v)) } } }
    Text(stringResource(R.string.frame_hint), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
    Choice(R.string.shape, listOf(null) + Shape.entries, s.window?.shape, { it?.label ?: R.string.shape_full }) { k ->
        vm.commit { f -> f.update(s.id) { it.copy(window = k?.window(f.aspect, it.window)) } }
    }
    if (s.window != null) BackChoice(s, vm)
}

/** Keeps place and width; what is round or pointed all around gets equal sides. */
private fun Shape.window(a: Aspect, old: Window?): Window {
    fun Shape.even() = this in listOf(Shape.CIRCLE, Shape.HEART, Shape.STAR, Shape.BADGE)
    val free = if (a == Aspect.TALL) 0.6f else 0.8f
    val w = old ?: Window(width = if (a == Aspect.WIDE) 0.5f else 0.8f, height = free)
    return w.copy(shape = this, height = if (even()) (w.width * a.ratio).coerceAtMost(0.9f) else if (w.shape.even()) free else w.height)
}

internal val FAMILIES = Style.entries.associateWith { s ->
    FontFamily(s.weight?.let { Font(s.font, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) } ?: Font(s.font))
}

/** Label and all possibilities in one row. */
@Composable
private fun <T> Choice(label: Int, all: List<T>, now: T, name: (T) -> Int, onPick: (T) -> Unit) = Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    Text(stringResource(label), color = Skin.Muted, style = MaterialTheme.typography.labelMedium)
    for (x in all) Pill(x == now, { onPick(x) }) { Text(stringResource(name(x)), style = MaterialTheme.typography.labelMedium) }
}

@Composable
private fun BackChoice(s: Scene, vm: EditorViewModel) {
    fun set(b: Backdrop) = vm.commit { f -> f.update(s.id) { it.copy(back = b) } }
    val b = s.back ?: Backdrop()
    Choice(R.string.back_label, Pattern.entries, s.back?.pattern, { it!!.label }) { set(b.copy(pattern = it!!)) }
    ColorRow(b.a) { set(b.copy(a = it)) }
    if (b.pattern != Pattern.PLAIN) ColorRow(b.b) { set(b.copy(b = it)) }
}

@Composable
fun SpeedPanel(s: Scene, vm: EditorViewModel) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        // a speed that came from a length has a pill of its own
        for (v in if (SPEEDS.any { it == s.speed }) SPEEDS else (SPEEDS + s.speed).sorted()) Pill(s.speed == v, { vm.commit { f -> f.update(s.id) { it.copy(speed = v) } } }, filled = true) {
            Text((if (v % 1f == 0f) v.toInt().toString() else String.format(Locale.getDefault(), if (v * 10 % 1f == 0f) "%.1f" else "%.2f", v)) + "×", style = MaterialTheme.typography.labelLarge)
        }
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(stringResource(R.string.length), style = MaterialTheme.typography.titleSmall)
        LengthPill(s, vm)
    }
    Text(stringResource(R.string.speed_hint), color = Skin.Muted, style = MaterialTheme.typography.bodySmall)
}

/** For the whole film, but shown where volume is set. */
@Composable
internal fun BalancePill(film: Film, vm: EditorViewModel) = Tool(Icons.Rounded.GraphicEq, stringResource(R.string.balance), tint = Skin.Yellow, on = film.balance) { vm.commit { it.copy(balance = !it.balance) } }

/** How long the card is shown; a tap opens the field for any other time. */
@Composable
internal fun LengthPill(s: Scene, vm: EditorViewModel) {
    var typing by remember { mutableStateOf(false) }
    Tool(Icons.Rounded.Timer, exact(s.durationMs), tint = Skin.Lime) { typing = true }
    if (typing) TimeDialog(stringResource(R.string.length), if (s.isClip) stringResource(R.string.length_hint) else null, s.durationMs, s.lengths, { typing = false }) { ms -> vm.commit { f -> f.update(s.id) { it.lasting(ms) } } }
}
