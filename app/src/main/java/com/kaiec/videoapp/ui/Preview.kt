@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class, androidx.media3.common.util.ExperimentalApi::class)

package com.kaiec.videoapp.ui

import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.exoplayer.image.BitmapFactoryImageDecoder
import androidx.media3.transformer.CompositionPlayer
import com.kaiec.videoapp.film.*
import com.kaiec.videoapp.music.Hit
import kotlinx.coroutines.delay

/** Longest side of a photo in the preview. In full size each would take 50 MB. */
private const val PHOTO = 1920

/** Preview player state that the rest of the screen needs. */
internal class FilmPlayer(val player: CompositionPlayer, start: Long, val live: Live) {
    /** The player shows texts and effects itself; otherwise they have to be drawn on top of it. */
    var complete by mutableStateOf(false)
    private var stopAt = Long.MAX_VALUE
    var pos by mutableLongStateOf(start)
    var playing by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)
    var loading by mutableStateOf(false)
    /** The picture is there, but the soundtrack is still being made. */
    var mixing by mutableStateOf(false)
    /** Someone speaks to the picture, so nothing may interrupt it. */
    var steady = false
    /** Starts as soon as the next version of the film is ready. */
    var autoplay = false
    fun seek(ms: Long) { pos = ms; if (player.playbackState != Player.STATE_IDLE) player.seekTo(ms) }
    /** Many seeks in a row while a finger moves; [settle] ends it. */
    fun scrub(ms: Long) { player.setScrubbingModeEnabled(true); seek(ms.coerceAtLeast(0)) }
    fun settle() = player.setScrubbingModeEnabled(false)
    fun play() {
        // what has been prepared doesn't have the texts yet
        if (!live.on) { live.on = true; seek(pos) }
        player.play()
    }
    fun toggle(film: Film) {
        stopAt = Long.MAX_VALUE
        if (playing) player.pause() else { if (player.currentPosition >= film.durationMs - 80) seek(0); play() }
    }

    /** Counts up with every wish to see a part of the film; [rememberPreview] fulfils it. */
    var wish by mutableIntStateOf(0)
    /** Plays from..to after the change that is on its way. */
    fun show(from: Long, to: Long) { player.pause(); seek(from); stopAt = to; autoplay = true; wish++ }
    internal fun tick() { pos = player.currentPosition; if (pos >= stopAt) { player.pause(); stopAt = Long.MAX_VALUE } }
}

/**
 * [hold] keeps the current version while a finger is still changing the film. With [cinema] texts and
 * effects are part of the picture also while it stands still.
 */
@Composable
internal fun rememberPreview(film: Film, scale: Float, hold: Boolean, cinema: Boolean = false): FilmPlayer {
    val c = LocalContext.current
    // The player doesn't recover from an error, so a new one takes over
    var generation by remember { mutableIntStateOf(0) }
    val last = remember { arrayOfNulls<FilmPlayer>(1) }
    val live = remember { Live(film, cinema) }
    live.film = film; if (cinema) live.on = true
    val p = remember(generation) {
        FilmPlayer(CompositionPlayer.Builder(c).setImageDecoderFactory(BitmapFactoryImageDecoder.Factory(c).setMaxOutputSize(PHOTO)).build(), last[0]?.pos ?: 0, live).also { p ->
            last[0] = p
            p.player.addListener(object : Player.Listener {
                override fun onPlayerError(e: PlaybackException) {
                    android.util.Log.e("VideoApp", "preview", e); p.error = Pipeline.why(c, e); p.loading = false
                }
                override fun onIsPlayingChanged(isPlaying: Boolean) { p.playing = isPlaying }
                override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_READY) p.loading = false }
            })
        }
    }
    DisposableEffect(p) { onDispose { p.player.release() } }
    // texts and effects reach the player through live, so only what changes pictures or sound counts here
    val hits = remember(film) { film.hits() }
    val kept = remember { arrayOfNulls<Triple<Film, Float, List<Hit>>>(1) }
    if (!hold || kept[0] == null) kept[0] = Triple(film.copy(updated = 0, name = "", cues = emptyMap(), caption = null, look = Look.NONE, lookAmount = 1f, fx = emptyList(), sound = null, scenes = film.shown.map { it.copy(layers = emptyList(), ask = null, fx = emptyList(), sound = null) }), scale, hits)
    val picture = kept[0]
    var retried by remember { mutableStateOf<Triple<Film, Float, List<Hit>>?>(null) }
    LaunchedEffect(p.error) { if (p.error != null && retried != picture) { retried = picture; delay(200); generation++ } }
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { p.player.pause() }
    // Rebuild a moment after the last change, so dragging a slider stays smooth
    LaunchedEffect(p, picture) {
        if (p.error != null) { generation++; return@LaunchedEffect }
        if (film.shown.isEmpty()) { p.player.pause(); return@LaunchedEffect }
        p.mixing = false
        delay(180)
        p.error = null
        /** [on]: goes on playing after that. */
        suspend fun build(on: Boolean) {
            p.loading = true
            val comp = Pipeline.compose(c, film, scale, live, hits)
            p.player.pause()
            p.player.setComposition(comp, p.pos.coerceIn(0, (film.durationMs - 50).coerceAtLeast(0)))
            p.player.prepare()
            // there is no event when the player was ready before and still is
            do delay(60) while (p.error == null && p.player.playbackState == Player.STATE_BUFFERING)
            p.loading = false
            if ((p.autoplay || on) && p.error == null) { p.autoplay = false; p.play() }
        }
        try {
            val silent = !Pipeline.hasSound(c, film, hits)
            build(false)
            if (silent) {
                p.mixing = true
                Pipeline.makeSound(c, film, hits)
                while (p.steady) delay(100)
                p.mixing = false; build(p.playing)
            }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.e("VideoApp", "compose", e); p.error = Pipeline.why(c, e); p.loading = false; p.mixing = false
        }
    }
    // a picture that stands still is only drawn again when asked for
    val drawn = remember { arrayOf<Any?>(null) }
    val shader = listOf(film.look, film.lookAmount, film.fx, film.scenes.map { it.fx })
    LaunchedEffect(p, shader) { val old = drawn[0]; drawn[0] = shader; if (old != null && old != shader) { delay(60); if (!p.playing && !p.loading && !p.autoplay && p.error == null) p.seek(p.pos) } }
    LaunchedEffect(p, p.wish) { if (p.wish > 0) { delay(260); if (!p.loading && p.autoplay && p.error == null) { p.autoplay = false; p.play() } } }
    LaunchedEffect(p, p.playing, cinema) {
        if (p.playing) {
            // the first pictures may still be without texts
            val from = p.player.currentPosition
            while (true) { p.tick(); if (cinema || p.pos > from + 120) p.complete = true; delay(40) }
        } else if (cinema) p.complete = true
        else {
            p.complete = false
            // the picture that stands still must not contain the texts, they are drawn on top of it
            if (live.on) { delay(30); live.on = false; if (!p.loading) p.seek(p.pos.coerceIn(0, (film.durationMs - 40).coerceAtLeast(0))) }
        }
    }
    return p
}
