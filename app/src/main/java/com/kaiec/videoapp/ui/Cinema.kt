@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@file:OptIn(ExperimentalMaterial3Api::class)

package com.kaiec.videoapp.ui

import android.content.pm.ActivityInfo
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Replay
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.kaiec.videoapp.R
import com.kaiec.videoapp.film.*
import kotlinx.coroutines.delay

/** The system scales a surface of fixed size, so the picture stays right while the layout changes. */
@Composable
internal fun Screen(pv: FilmPlayer, film: Film, scale: Float, modifier: Modifier) = key(film.aspect, pv, scale) {
    AndroidView({ SurfaceView(it).also { v -> v.holder.setFixedSize((film.aspect.w * scale).toInt() / 2 * 2, (film.aspect.h * scale).toInt() / 2 * 2); pv.player.setVideoSurfaceView(v) } }, modifier)
}

/** Shows the picture under the finger while it is dragged. */
@Composable
internal fun SeekBar(pv: FilmPlayer, film: Film, modifier: Modifier = Modifier) {
    val label = stringResource(R.string.position)
    Slider(pv.pos.toFloat().coerceIn(0f, film.durationMs.toFloat()), { pv.scrub(it.toLong().coerceAtMost(film.durationMs - 40)) }, modifier.height(36.dp).semantics { contentDescription = label },
        valueRange = 0f..film.durationMs.coerceAtLeast(1).toFloat(), onValueChangeFinished = pv::settle,
        thumb = { Box(Modifier.size(18.dp).background(Color.White, CircleShape)) },
        track = { SliderDefaults.Track(it, Modifier.height(5.dp), colors = SliderDefaults.colors(activeTrackColor = Skin.Pink, inactiveTrackColor = Skin.Surface3), drawStopIndicator = null, thumbTrackGapSize = 0.dp) })
}

/** Says why there is no music yet. */
@Composable
internal fun Mixing(modifier: Modifier) = Row(modifier.padding(8.dp).background(Color(0x99000000), CircleShape).padding(horizontal = 12.dp, vertical = 6.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
    CircularProgressIndicator(Modifier.size(12.dp), color = Skin.Cyan, strokeWidth = 2.dp)
    Text(stringResource(R.string.mixing), style = MaterialTheme.typography.labelSmall)
}

/** The film as others will see it: the whole screen, nothing else until it is touched. */
@Composable
internal fun Cinema(pv: FilmPlayer, film: Film, onClose: () -> Unit) {
    val activity = LocalActivity.current
    val wide = film.aspect == Aspect.WIDE
    DisposableEffect(wide) {
        val w = activity?.window
        val bars = w?.let { WindowCompat.getInsetsController(it, it.decorView) }
        bars?.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars?.hide(WindowInsetsCompat.Type.systemBars())
        if (wide) activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        onDispose { bars?.show(WindowInsetsCompat.Type.systemBars()); if (wide) activity?.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT }
    }
    BackHandler(onBack = onClose)
    var controls by remember { mutableStateOf(false) }
    val atEnd = pv.pos >= film.durationMs - 80
    LaunchedEffect(controls, pv.playing) { if (controls && pv.playing) { delay(2500); controls = false } }
    Box(Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) { detectTapGestures { controls = !controls } }, Alignment.Center) {
        Box(Modifier.aspectRatio(film.aspect.ratio, matchHeightConstraintsFirst = wide)) {
            Screen(pv, film, CINEMA, Modifier.fillMaxSize())
        }
        if (pv.loading) CircularProgressIndicator(color = Skin.Cyan)
        if (pv.mixing) Mixing(Modifier.align(Alignment.TopCenter).safeDrawingPadding())
        pv.error?.let { Text(stringResource(R.string.preview_failed, it), color = Skin.Orange, modifier = Modifier.background(Color(0xCC000000)).padding(12.dp)) }
        AnimatedVisibility(!pv.loading && (controls || !pv.playing), Modifier.fillMaxSize(), enter = fadeIn(), exit = fadeOut()) {
            Box(Modifier.fillMaxSize()) {
                IconButton(onClose, Modifier.safeDrawingPadding().padding(8.dp).size(48.dp).background(Color(0x88000000), CircleShape)) { Icon(Icons.Rounded.Close, stringResource(R.string.close), tint = Color.White) }
                IconButton({ pv.toggle(film) }, Modifier.align(Alignment.Center).size(84.dp).background(Color(0x99000000), CircleShape)) {
                    Icon(if (pv.playing) Icons.Rounded.Pause else if (atEnd) Icons.Rounded.Replay else Icons.Rounded.PlayArrow, stringResource(if (pv.playing) R.string.pause else R.string.play), Modifier.size(52.dp), tint = Color.White)
                }
                Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Brush.verticalGradient(listOf(Color.Transparent, Color(0xCC000000)))).safeDrawingPadding().padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.spacedBy(10.dp), Alignment.CenterVertically) {
                    Text(clock(pv.pos.coerceAtMost(film.durationMs)), style = MaterialTheme.typography.labelMedium)
                    SeekBar(pv, film, Modifier.weight(1f))
                    Text(clock(film.durationMs), style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** Preview size as part of the export size: small in the editor, 720p on the whole screen. */
internal const val SMALL = 0.5f
internal const val CINEMA = 2 / 3f
