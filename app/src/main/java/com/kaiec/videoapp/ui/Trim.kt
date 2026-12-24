@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp.ui

import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.view.TextureView
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.VideoSize
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.SeekParameters
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*
import java.util.Locale
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Hundredths, because a frame is shorter than a tenth of a second. */
internal fun precise(ms: Long) = String.format(Locale.getDefault(), "%d:%05.2f", ms / 60000, ms % 60000 / 1000.0)

/** What the ends of a clip look like while they are moved. The preview can't show that: it only has the used part. */
@Stable
internal class Trimming {
    /** Kept after the first touch, so the player is ready for the next one. */
    var sceneId by mutableStateOf<String?>(null); private set
    var end by mutableStateOf(false); private set
    /** The finger is on a handle: the preview waits with its update. */
    var held by mutableStateOf(false); private set
    var visible by mutableStateOf(false); private set
    var frameMs by mutableLongStateOf(33L)

    fun move(id: String, atEnd: Boolean) { sceneId = id; end = atEnd; held = true; visible = true }
    fun release() { held = false }
    fun hide() { if (!held) visible = false }
    fun close() { sceneId = null; held = false; visible = false }

    /** The first or the last picture that stays in the film. */
    fun spot(s: Scene) = if (end) (s.edges.lastOrNull { it < s.endMs } ?: (s.endMs - frameMs)).coerceAtLeast(s.startMs) else s.startMs.coerceAtMost(s.sourceMs - frameMs)
}

/** Shows any spot of the source, cropped and coloured like the card. */
@Composable
internal fun TrimStage(s: Scene, t: Trimming, modifier: Modifier) {
    val c = LocalContext.current
    val at = t.spot(s)
    var size by remember(s.uri) { mutableStateOf(VideoSize.UNKNOWN) }
    var ready by remember(s.uri) { mutableStateOf(false) }
    val player = remember(s.uri) {
        ExoPlayer.Builder(c).build().apply {
            trackSelectionParameters = trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true).build()
            setSeekParameters(SeekParameters.EXACT); setMediaItem(MediaItem.fromUri(s.uri!!), at)
            addListener(object : Player.Listener {
                override fun onVideoSizeChanged(v: VideoSize) { size = v }
                override fun onRenderedFirstFrame() { ready = true; videoFormat?.frameRate?.let { if (it > 1) t.frameMs = (1000 / it).toLong().coerceIn(33, 200) } }
            })
            setScrubbingModeEnabled(true); prepare()
        }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    LaunchedEffect(player, at) { player.seekTo(at) }
    val show = t.visible && ready && size.width > 0
    Box(modifier.alpha(if (show) 1f else 0f).background(Color.Black).clipToBounds()) {
        AndroidView({ TextureView(it).also { v -> v.isOpaque = false; player.setVideoTextureView(v) } }, Modifier.fillMaxSize()) { v ->
            val vw = size.width * size.pixelWidthHeightRatio; val vh = size.height.toFloat(); val look = s.look; val framing = s.framing; val card = s; val amount = s.lookAmount
            v.setLayerPaint(Paint().apply { if (look != Look.NONE) colorFilter = ColorMatrixColorFilter(look.android(amount)) })
            v.post {
                val w = v.width.toFloat(); val h = v.height.toFloat()
                if (vw > 0 && w > 0) {
                    val r = card.area(w, h); val a = framing.affine(vw, vh, r.width(), r.height())
                    // the view stretches the picture over its whole area, so that is undone first
                    v.setTransform(Matrix().apply {
                        setValues(floatArrayOf(a[0], a[1], a[2] + r.centerX(), a[3], a[4], a[5] + r.centerY(), 0f, 0f, 1f))
                        preScale(vw / w, vh / h); preTranslate(-w / 2, -h / 2)
                    }); v.invalidate()
                }
            }
        }
        Text("${stringResource(if (t.end) R.string.trim_end else R.string.trim_start)} ${precise(if (t.end) s.endMs else s.startMs)}", style = MaterialTheme.typography.labelMedium,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 10.dp).background(Color(0xAA0E0A1F), RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

/** Film strip of the whole source with a handle at each end, and buttons that move an end by one picture. */
@Composable
internal fun TrimBar(film: Film, s: Scene, vm: EditorViewModel, t: Trimming, onDone: () -> Unit) {
    fun set(atEnd: Boolean, ms: Long) { t.move(s.id, atEnd); vm.gesture { f -> f.update(s.id) { if (atEnd) it.withEnd(ms) else it.withStart(ms) } } }
    val done = { vm.endGesture(); t.release(); onDone() }
    Box(Modifier.fillMaxWidth().height(52.dp), Alignment.Center) {
        Row(Modifier.fillMaxWidth().height(44.dp).clip(RoundedCornerShape(12.dp))) {
            repeat(8) { Thumb(s.copy(window = null), film.aspect, Modifier.weight(1f).fillMaxHeight(), atMs = s.sourceMs * (2 * it + 1) / 16) }
        }
        RangeSlider(
            s.startMs.toFloat()..s.endMs.toFloat(),
            { r -> val a = r.start.toLong(); val b = r.endInclusive.toLong(); if (a != s.startMs) set(false, a) else if (b != s.endMs) set(true, b) },
            valueRange = 0f..s.sourceMs.toFloat(), onValueChangeFinished = done,
            colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = Skin.Pink.copy(alpha = 0.55f), inactiveTrackColor = Color(0xAA0E0A1F)),
        )
    }
    val now by rememberUpdatedState(s)
    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        for (atEnd in listOf(false, true)) Row(Modifier.clip(RoundedCornerShape(50)).background(Skin.Surface2), verticalAlignment = Alignment.CenterVertically) {
            fun step(d: Int) {
                val x = now; val from = if (atEnd) x.endMs else x.startMs; val e = x.edges
                set(atEnd, if (e.isEmpty()) from + d * t.frameMs else (if (d < 0) e.lastOrNull { it < from } else e.firstOrNull { it > from }) ?: from)
            }
            StepButton(Icons.AutoMirrored.Rounded.KeyboardArrowLeft, stringResource(if (atEnd) R.string.end_back else R.string.start_back), { step(-1) }, done)
            Text(precise(if (atEnd) s.endMs else s.startMs), color = if (t.visible && t.end == atEnd) Color.White else Skin.Muted, style = MaterialTheme.typography.labelMedium)
            StepButton(Icons.AutoMirrored.Rounded.KeyboardArrowRight, stringResource(if (atEnd) R.string.end_on else R.string.start_on), { step(1) }, done)
        }
    }
}

/** One step per tap; keeps going while it is held. */
@Composable
private fun StepButton(icon: ImageVector, label: String, onStep: () -> Unit, onDone: () -> Unit) {
    val step by rememberUpdatedState(onStep); val done by rememberUpdatedState(onDone)
    Box(Modifier.size(44.dp, 38.dp).semantics { role = Role.Button; contentDescription = label; onClick { step(); done(); true } }.pointerInput(Unit) {
        coroutineScope {
            awaitEachGesture {
                awaitFirstDown().consume()
                step() // not inside launch: a quick tap would be over before that starts
                val run = launch { delay(400); while (true) { step(); delay(90) } }
                try { waitForUpOrCancellation() } finally { run.cancel(); done() }
            }
        }
    }, Alignment.Center) { Icon(icon, null, tint = Color.White) }
}
