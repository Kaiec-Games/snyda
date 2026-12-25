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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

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
    /** The reason for [error]. */
    var cause: Throwable? = null
    /** Number of the card whose clip can't be played on this phone; the preview goes on without it. */
    var skipped by mutableIntStateOf(0)
    fun seek(ms: Long) { pos = ms; live.from = ms; if (player.playbackState != Player.STATE_IDLE) player.seekTo(ms) }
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
            last[0]?.let { p.autoplay = it.autoplay; p.skipped = it.skipped }
            last[0] = p
            p.player.addListener(object : Player.Listener {
                override fun onPlayerError(e: PlaybackException) {
                    android.util.Log.e("VideoApp", "preview", e); p.cause = e; p.autoplay = p.autoplay || p.player.playWhenReady; p.error = Pipeline.why(c, e); p.loading = false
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
    val stuck = remember { longArrayOf(-9999) }
    var retried by remember { mutableStateOf<Triple<Film, Float, List<Hit>>?>(null) }
    val lastError = remember { longArrayOf(-99999) }
    LaunchedEffect(p.error) {
        if (p.error == null) return@LaunchedEffect
        val e = p.cause
        if (e != null) withContext(Dispatchers.IO) { Report.note(c, "error at ${p.pos} ms: ${generateSequence(e) { it.cause }.take(5).joinToString(" < ") { it.javaClass.simpleName + ((it as? PlaybackException)?.errorCodeName?.let { n -> " $n" } ?: "") }}; ${Pipeline.describe(c, film, p.pos)}") }
        val now = android.os.SystemClock.elapsedRealtime(); val rare = now - lastError[0] > 15_000; lastError[0] = now
        if (retried != picture || rare) { retried = picture; delay(200); generation++ }
        else if (e != null) Pipeline.culprit(c, film, live, p.pos, e)?.let { s -> live.leaveOut(s.uri!!); p.skipped = film.scenes.indexOfFirst { it.id == s.id } + 1; generation++ }
    }
    // Should the player get stuck for whatever reason, a new one goes on, and if that doesn't help either, with the next card
    LaunchedEffect(p) {
        var at = -1L; var since = 0L; var drawn = 0
        while (true) {
            delay(500)
            val x = p.player; val state = x.playbackState; val now = x.currentPosition; val t = android.os.SystemClock.elapsedRealtime()
            val busy = x.playWhenReady && !p.loading && p.error == null && (state == Player.STATE_READY || state == Player.STATE_BUFFERING)
            if (!busy || now != at || live.drawn != drawn) { at = now; drawn = live.drawn; since = t; continue }
            if (t - since < if (state == Player.STATE_READY) 3000 else 8000) continue
            val f = live.film
            withContext(Dispatchers.IO) { Report.note(c, "stuck at $now ms, state $state; ${Pipeline.describe(c, f, now)}") }
            if (p.steady) { since = t; continue }
            val again = abs(now - stuck[0]) < 1500; stuck[0] = now
            val go = if (again) f.shots.map { it.at }.filter { it > now }.minOrNull() else now
            p.autoplay = go != null; p.pos = go ?: 0; generation++; break
        }
    }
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
            val t0 = System.nanoTime(); val comp = Pipeline.compose(c, film, scale, live, hits); val t1 = System.nanoTime()
            p.player.pause()
            val at = p.pos.coerceIn(0, (film.durationMs - 50).coerceAtLeast(0))
            live.from = at; p.player.setComposition(comp, at)
            p.player.prepare()
            // there is no event when the player was ready before and still is
            do delay(60) while (p.error == null && p.player.playbackState == Player.STATE_BUFFERING)
            p.loading = false
            android.util.Log.i("VideoApp", "preview: put together in ${(t1 - t0) / 1_000_000} ms, ready after ${(System.nanoTime() - t1) / 1_000_000} ms")
            if ((p.autoplay || on) && p.error == null) { p.autoplay = false; p.play() }
        }
        try {
            // after a small change the music is there in a moment, and one new picture is better than two
            val silent = !Pipeline.hasSound(c, film, hits) && withTimeoutOrNull(600) { Pipeline.makeSound(c, film, hits) } == null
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
