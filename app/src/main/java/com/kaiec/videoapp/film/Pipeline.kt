@file:androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)

package com.kaiec.videoapp.film

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.ImageDecoder
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Shader
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import android.webkit.MimeTypeMap
import androidx.core.graphics.createBitmap
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.Effect
import androidx.media3.common.MediaItem
import androidx.media3.common.Metadata
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.ChannelMixingAudioProcessor
import androidx.media3.common.audio.ChannelMixingMatrix
import androidx.media3.common.audio.SpeedProvider
import androidx.media3.common.util.Size
import androidx.media3.container.Mp4LocationData
import androidx.media3.container.Mp4TimestampData
import androidx.media3.effect.MatrixTransformation
import androidx.media3.effect.RgbMatrix
import androidx.media3.exoplayer.ExoPlaybackException
import androidx.media3.transformer.Composition
import androidx.media3.transformer.EditedMediaItem
import androidx.media3.transformer.EditedMediaItemSequence
import androidx.media3.transformer.Effects
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMp4Muxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import com.kaiec.videoapp.R
import com.kaiec.videoapp.music.Composer
import com.kaiec.videoapp.music.Hit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * What the effects of a running composition look at. The preview exchanges [film] while it plays, so
 * texts and effects change without building everything anew. Without [on] only the bare pictures are
 * shown: then the editor draws the rest itself, where it can be touched.
 */
class Live(@Volatile var film: Film, @Volatile var on: Boolean = true) {
    /** Where in the film playing was started last. */
    @Volatile var from = 0L
    /** Counts the pictures: while they come, the preview is slow but not stuck. */
    @Volatile var drawn = 0
    /** Clips this phone can't decode. The preview goes on without them. */
    private val broken = ConcurrentHashMap.newKeySet<String>()
    fun leaveOut(uri: String) { broken += uri }
    fun plays(uri: String?) = uri == null || uri !in broken
}

/** Turns a [Film] into a Media3 Composition. Preview and export both go through [compose]. */
object Pipeline {
    /** Raise when Composer changes, so cached pieces are rendered again. */
    private const val MUSIC_VERSION = 6

    /**
     * Not in cacheDir: Android empties that whenever storage runs low, even while the player still
     * reads from it. The date is renewed on every use, so that cleaning up never hits the current file.
     */
    private fun generated(c: Context, name: String) = File(c.noBackupFilesDir, "generated/$name").also { if (it.exists()) it.setLastModified(System.currentTimeMillis()) }

    /** Only one soundtrack at a time: each takes long and about 50 MB, and a change to the film asks for the next one. */
    private val workshop = Workshop(CoroutineScope(SupervisorJob() + Dispatchers.Default))

    /** Where the music for this film is, or will be. */
    private fun music(c: Context, film: Film): File? {
        val mood = film.mood ?: return null
        if (film.durationMs <= 0) return null
        return generated(c, "music/${UUID.nameUUIDFromBytes("$MUSIC_VERSION $mood ${film.seed} ${film.durationMs} ${film.energyCurve} ${film.joyCurve}".toByteArray())}.wav")
    }

    /** The music, and the voices and noises that are added while it plays. */
    private class Sound(val film: Film, val music: File?, val gain: Float, val voices: List<Speech>, val hits: List<Hit>, val room: FloatArray?, val levels: Map<String, Float>, val unheard: Map<String, List<Int>>) {
        val ready get() = (music == null || music.exists()) && hits.all { it.sound.ready } && unheard.isEmpty()
        /** Has to be the same for all pieces of a clip, or cuts would be heard. */
        fun level(s: Scene) = s.volume * (levels[s.uri] ?: 1f)
    }

    private var ears: Loudness? = null
    private fun loudness(c: Context) = synchronized(this) { ears ?: Loudness(File(c.noBackupFilesDir, "generated/loud")).also { ears = it } }

    private suspend fun sound(c: Context, film: Film, all: List<Hit>): Sound {
        readLengths(c, film)
        val dir = Films.voiceDir(film.id); val voices = film.spoken().map { it.first }.filter { it.at < film.durationMs && File(dir, it.file).exists() }
        val clips = film.base.filter { it.scene.kind == Kind.VIDEO && it.scene.volume > 0 && audible(c, it.scene) }
        // leave headroom when clips bring their own sound
        val less = 0.65f
        if (!film.balance || clips.isEmpty()) (if (clips.isEmpty()) 1f else less).let { k -> return Sound(film, music(c, film), film.musicVolume * k, voices, all.map { it.copy(gain = it.gain * k) }, null, emptyMap(), emptyMap()) }
        val ears = loudness(c); fun Scene.part() = startMs..endMs
        val parts = clips.groupBy({ it.scene.uri!! }) { it.scene.part() }
        val unheard = parts.mapValues { (u, p) -> ears.missing(u, p) }.filterValues { it.isNotEmpty() }
        val known = parts.filterKeys { it !in unheard && ears.canHear(it) }
        val cards = clips.map { s ->
            val u = s.scene.uri!!; val there = if (u in known) ears.heard(u, listOf(s.scene.part()))?.presence ?: 0f else 1f
            Balance.Card(s.at, s.end, 1 - (1 - Balance.BACK) * there * minOf(1f, s.scene.volume))
        }
        val hits = all.map { h ->
            val end = h.at + maxOf(h.ms, h.sound.ms); val music = cards.filter { it.from < end && it.to > h.at }.minOfOrNull { it.music } ?: 1f
            h.copy(gain = h.gain * (1 - (1 - less) * (1 - music) / (1 - Balance.BACK)))
        }
        return Sound(film, music(c, film), film.musicVolume, voices, hits, Balance.room(cards, film.durationMs), known.mapValues { (u, p) -> ears.heard(u, p)?.gain ?: 1f }, unheard)
    }

    private var sight: Eyes? = null
    private fun eyes(c: Context) = synchronized(this) { sight ?: Eyes(File(c.noBackupFilesDir, "generated/seen")).also { sight = it } }

    /** Looks at and listens to everything that was chosen, for [Auto]. What was seen before is there at once. [onSeen] counts. */
    suspend fun see(c: Context, all: List<Medium>, onSeen: (Int) -> Unit): List<Seen> = coroutineScope {
        val t = System.nanoTime(); val few = Dispatchers.IO.limitedParallelism(3); val done = java.util.concurrent.atomic.AtomicInteger()
        all.map { m -> async(few) {
            val go = currentCoroutineContext()::ensureActive; val ears = loudness(c)
            // of very long clips only the beginning is listened to
            val part = listOf(0L..minOf(m.ms, 120_000L))
            if (m.ms > 0 && soundEnd(c, m.uri) > 0) ears.missing(m.uri, part).let { if (it.isNotEmpty()) ears.listen(c, m.uri, it, go) }
            val v = if (m.ms == 0L) eyes(c).look(c, m, go) else decoders.withPermit { eyes(c).look(c, m, go) }
            onSeen(done.incrementAndGet()); Seen(m, v.taken, v.ratio, v.glances, if (m.ms == 0L) ByteArray(0) else ears.levels(m.uri, m.ms))
        } }.awaitAll().also {
            trim(File(c.noBackupFilesDir, "generated/loud"), 4L shl 20); trim(File(c.noBackupFilesDir, "generated/seen"), 8L shl 20)
            android.util.Log.i("VideoApp", "saw ${all.size} clips and photos in ${(System.nanoTime() - t) / 1_000_000} ms")
        }
    }

    /** Reading what is in a file takes a moment, so a big film asks for several at once. */
    private suspend fun readLengths(c: Context, film: Film) = coroutineScope {
        film.shown.mapNotNull { it.uri?.takeIf { u -> it.kind == Kind.VIDEO && !soundEnds.containsKey(u) } }.distinct().map { u -> async(Dispatchers.IO.limitedParallelism(4)) { soundEnd(c, u) } }.awaitAll()
    }

    /** Whether [compose] can put in all sound without having to make it first. */
    suspend fun hasSound(c: Context, film: Film, hits: List<Hit>) = withContext(Dispatchers.IO) { sound(c, film, hits).ready }

    /** Makes the music of a film and listens to its clips: all of it takes seconds, after a change only what is new. */
    suspend fun makeSound(c: Context, film: Film, hits: List<Hit>) = make(c, withContext(Dispatchers.IO) { sound(c, film, hits) })

    private suspend fun make(c: Context, s: Sound) { if (!s.ready) workshop.make("${s.music} ${s.hits.map { it.sound }.distinct()} ${s.unheard}") { coroutineScope {
        val go = currentCoroutineContext()::ensureActive
        if (s.unheard.isNotEmpty()) launch(Dispatchers.IO) {
            val t = System.nanoTime(); val some = Dispatchers.IO.limitedParallelism(3)
            s.unheard.map { (u, p) -> async(some) { loudness(c).listen(c, u, p, go) } }.awaitAll()
            trim(File(c.noBackupFilesDir, "generated/loud"), 4L shl 20)
            android.util.Log.i("VideoApp", "listened to ${s.unheard.size} clips, ${s.unheard.values.sumOf { it.size }} pieces in ${(System.nanoTime() - t) / 1_000_000} ms")
        }
        for (h in s.hits) { go(); h.sound.prepare() }
        if (s.music != null && !s.music.exists()) write(s.music) { tmp ->
            val t = System.nanoTime(); val film = s.film; val dir = s.music.parentFile!!; val parts = File(dir.parentFile, "parts")
            val work = Composer.render(tmp, film.mood!!, film.durationMs, film.seed, film.energyCurve, film.joyCurve, parts, dir.listFiles { f -> f.extension == "wav" }.orEmpty().sortedByDescending { it.lastModified() }, go)
            trim(parts, PARTS)
            android.util.Log.i("VideoApp", "music: ${film.durationMs} ms film in ${(System.nanoTime() - t) / 1_000_000} ms, $work")
        }
    } } }

    /** What plays beside the clips; null if there is nothing. Voices and noises that are ready don't wait for the music, but need something they can be added to. */
    private fun track(c: Context, s: Sound): EditedMediaItem? {
        val music = s.music?.takeIf { it.exists() }; val hits = s.hits.filter { it.sound.ready }
        if (music == null && s.voices.isEmpty() && hits.isEmpty()) return null
        val file = music ?: generated(c, "silence/${s.film.durationMs}.wav").also { if (!it.exists()) { trim(it.parentFile!!.apply { mkdirs() }, 0, 5); Composer.silence(it, s.film.durationMs) } }
        val dir = Films.voiceDir(s.film.id); val pcm = s.voices.map { it.file }.distinct().associateWith { File(dir, it).let { f -> val b = Voice.open(f); b to levels.getOrPut("$f ${f.length()} ${f.lastModified()}") { Voice.level(b) } } }
        val mix = Voice.Mix(if (music == null) 0f else s.gain * Composer.level(music), s.voices.map { v -> pcm.getValue(v.file).let { (b, g) -> Voice.Take(v, b, g) } }, hits, s.room)
        return EditedMediaItem.Builder(MediaItem.fromUri(file.toUri())).setDurationUs(s.film.durationMs * 1000).setEffects(Effects(listOf(MixProcessor(mix)), emptyList())).build()
    }
    private val levels = ConcurrentHashMap<String, Float>()

    /** Long films have big soundtracks, so a few recent ones are kept and more only while they are small. */
    private inline fun write(f: File, write: (File) -> Unit) {
        f.parentFile?.mkdirs()
        trim(f.parentFile!!, KEEP, 2)
        val tmp = File(f.path + ".${newId()}.tmp")
        try { write(tmp); check(tmp.renameTo(f)) } catch (e: Throwable) { tmp.delete(); throw e }
    }
    private const val KEEP = 120L shl 20
    /** The music in pieces, from which the next version is put together. Enough for a film of ten minutes. */
    private const val PARTS = 200L shl 20

    private fun trim(dir: File, most: Long, least: Int = 0) {
        var held = 0L
        dir.listFiles()?.sortedByDescending { it.lastModified() }?.forEachIndexed { i, old -> held += old.length(); if (i >= least && held > most) old.delete() }
    }

    /**
     * scale = 1 for export, smaller for a lighter preview, which also brings its own [live]. The preview doesn't
     * wait for the soundtrack either: what isn't there yet is left out.
     */
    suspend fun compose(c: Context, film: Film, scale: Float, live: Live? = null, hits: List<Hit> = film.hits()): Composition {
        var sound = withContext(Dispatchers.IO) { sound(c, film, hits) }
        if (live == null && !sound.ready) { make(c, sound); sound = withContext(Dispatchers.IO) { sound(c, film, hits) } }
        return withContext(Dispatchers.IO) {
            val w = (film.aspect.w * scale).toInt() / 2 * 2
            val h = (film.aspect.h * scale).toInt() / 2 * 2
            // As long as no card covers another, picture and sound of a clip can stay together
            val apart = film.slots.any { it.over }
            val picture = EditedMediaItemSequence.Builder(if (apart) setOf(C.TRACK_TYPE_VIDEO) else setOf(C.TRACK_TYPE_VIDEO, C.TRACK_TYPE_AUDIO))
            val now = live ?: Live(film)
            for (s in film.shots) picture.addItem(item(c, film, now, s, w, h, sound.takeIf { !apart }))
            val sequences = mutableListOf(picture.build())
            fun Scene.heard() = kind == Kind.VIDEO && volume > 0 && now.plays(uri) && audible(c, this)
            if (apart && film.base.any { it.scene.heard() }) sequences += EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO)).apply {
                for (b in film.base) if (b.scene.heard()) addItem(clipSound(c, now, b.scene, b.at, sound)) else addGap(b.scene.durationMs * 1000)
            }.build()
            track(c, sound)?.let { sequences += EditedMediaItemSequence.Builder(setOf(C.TRACK_TYPE_AUDIO)).addItem(it).build() }
            Composition.Builder(sequences)
                .apply { if (live != null || film.look != Look.NONE || film.fx.isNotEmpty() || film.captions.isNotEmpty() || film.shown.any { it.layers.isNotEmpty() || it.window != null || it.fx.isNotEmpty() }) setEffects(Effects(emptyList(), listOf(Veil(now, w, h)))) }
                .setHdrMode(Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL)
                .build()
        }
    }

    /** The mixer takes over the format of the first clip, so one mono clip would make the whole film mono. */
    private fun stereo(gain: Float = 1f) = ChannelMixingAudioProcessor().apply {
        putChannelMixingMatrix(ChannelMixingMatrix(1, 2, floatArrayOf(gain, gain)))
        putChannelMixingMatrix(ChannelMixingMatrix(2, 2, floatArrayOf(gain, 0f, 0f, gain)))
    }

    /**
     * The sound of a clip begins with the next whole packet, up to 23 ms late, and slow motion stretches that. At the
     * beginning of the film it would push back all sound that follows, so that clip gives up as much at its end.
     */
    private fun heard(c: Context, live: Live, s: Scene, atMs: Long, sound: Sound): List<AudioProcessor> {
        val late = if (atMs > 0) 0 else runCatching {
            val x = MediaExtractor()
            try {
                x.setDataSource(c, s.uri!!.toUri(), null)
                x.selectTrack((0 until x.trackCount).first { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME)!!.startsWith("audio/") })
                x.seekTo(s.startMs * 1000, MediaExtractor.SEEK_TO_CLOSEST_SYNC)
                while (x.sampleTime in 0 until s.startMs * 1000) x.advance()
                ((x.sampleTime / 1000 - s.startMs) / s.speed).toLong().coerceIn(0, s.durationMs / 2)
            } finally { x.release() }
        }.getOrDefault(0)
        val end = ((minOf(s.endMs, soundEnd(c, s.uri!!)) - s.startMs) / s.speed).toLong().coerceIn(0, s.durationMs)
        // changing the speed always holds back the last bit
        val slack = if (s.speed == 1f) 50 else 50 + (60 / s.speed).toLong()
        return (if (sound.film.balance) listOf(stereo(), LevelProcessor(sound.level(s))) else listOf(stereo(s.volume))) + listOf(Exactly(s.durationMs, atMs, late, end, slack) { live.from })
    }

    /** Where the sound of a file ends in ms, 0 without any. */
    private val soundEnds = ConcurrentHashMap<String, Long>()
    private fun soundEnd(c: Context, uri: String) = soundEnds[uri] ?: runCatching {
        val x = MediaExtractor()
        try {
            x.setDataSource(c, uri.toUri(), null)
            val i = (0 until x.trackCount).firstOrNull { x.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
            if (i == null) 0L else {
                val f = x.getTrackFormat(i); val long = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else Long.MAX_VALUE / 2
                // the length doesn't say when the sound begins, the last packet is certain
                x.selectTrack(i); x.seekTo(long, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                var last = -1L; while (x.sampleTime >= 0) { last = x.sampleTime; x.advance() }
                (if (last < 0) long else last + 21_000) / 1000
            }
        } finally { x.release() }
    }.onSuccess { soundEnds[uri] = it }.getOrDefault(0)
    private fun audible(c: Context, s: Scene) = s.startMs + 60 < soundEnd(c, s.uri!!)

    private fun tracks(c: Context, uri: String): List<MediaFormat> {
        val x = MediaExtractor()
        try { x.setDataSource(c, uri.toUri(), null); return List(x.trackCount) { x.getTrackFormat(it) } } finally { x.release() }
    }

    /**
     * The clip the preview failed at, if its decoder is to blame. The player prepares clips ahead of time, so it may
     * be one of the next ones; what kind of picture it was looking for tells which.
     */
    suspend fun culprit(c: Context, film: Film, live: Live, atMs: Long, e: Throwable): Scene? = withContext(Dispatchers.IO) {
        val x = generateSequence(e) { it.cause }.take(8).filterIsInstance<ExoPlaybackException>().firstOrNull() ?: return@withContext null
        if (x.errorCode !in setOf(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODING_FAILED, PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED, PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES)) return@withContext null
        val next = film.shots.filter { it.scene.isClip && live.plays(it.scene.uri) && it.at + it.scene.durationMs > atMs - 100 }.sortedBy { it.at }.take(4).map { it.scene }
        val f = x.rendererFormat
        next.find { s -> f != null && runCatching { tracks(c, s.uri!!) }.getOrDefault(emptyList()).any { t -> t.getString(MediaFormat.KEY_MIME) == f.sampleMimeType && (f.width <= 0 || t.getInteger(MediaFormat.KEY_WIDTH) == f.width && t.getInteger(MediaFormat.KEY_HEIGHT) == f.height) } }
    }

    /** What the card at [atMs] is made of, for the error report; nothing that says what can be seen in it. */
    suspend fun describe(c: Context, film: Film, atMs: Long): String = withContext(Dispatchers.IO) {
        film.shots.withIndex().filter { (_, s) -> s.at + s.scene.durationMs > atMs - 500 }.take(3).joinToString { (i, s) ->
            val t = s.scene.uri?.takeIf { s.scene.isClip }?.let { runCatching { tracks(c, it) }.getOrNull() }.orEmpty().joinToString("; ") { f ->
                listOf(MediaFormat.KEY_MIME, MediaFormat.KEY_WIDTH, MediaFormat.KEY_HEIGHT, MediaFormat.KEY_FRAME_RATE, MediaFormat.KEY_PROFILE, MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.KEY_SAMPLE_RATE, MediaFormat.KEY_CHANNEL_COUNT, MediaFormat.KEY_DURATION)
                    .filter(f::containsKey).joinToString(" ") { k -> "$k ${if (k == MediaFormat.KEY_MIME) f.getString(k) else f.getNumber(k)}" }
            }
            "card ${i + 1} at ${s.at} ms ${s.scene.kind} ${s.scene.startMs}-${s.scene.endMs} of ${s.scene.sourceMs} x${s.scene.speed} [$t]"
        }
    }

    /** Clips from a backup are files, which the resolver doesn't know. */
    private fun typeOf(c: Context, uri: Uri) = c.contentResolver.getType(uri) ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(uri.lastPathSegment.orEmpty().substringAfterLast('.').lowercase())

    /** The clip or photo behind a card was deleted, or access to it is gone. */
    private fun lost(c: Context, s: Scene) = s.uri != null && runCatching { c.contentResolver.openAssetFileDescriptor(s.uri.toUri(), "r")!!.close() }.isFailure
    suspend fun lost(c: Context, film: Film): Int = withContext(Dispatchers.IO) { film.shown.count { lost(c, it) } }

    /** What to tell the user about an error; a full phone is the one they can do something about. */
    fun why(c: Context, e: Throwable): String {
        val all = generateSequence(e) { it.cause }.take(8).toList()
        return if (all.any { "ENOSPC" in it.message.orEmpty() || "No space left" in it.message.orEmpty() }) c.getString(R.string.no_space) else all.last().message ?: e.javaClass.simpleName
    }

    /** Leftovers of work that was interrupted when the app was closed. */
    fun cleanUp(c: Context) {
        File(c.noBackupFilesDir, "generated").walk().filter { ".tmp" in it.name }.forEach { it.delete() }
        File(c.cacheDir, "export").listFiles()?.forEach { it.delete() }
        File(c.filesDir, Backup.TMP).deleteRecursively()
        // soundtracks with voices in them, as versions up to 18 made them
        File(c.noBackupFilesDir, "generated/mix").deleteRecursively()
    }

    private fun clip(s: Scene) = EditedMediaItem.Builder(MediaItem.Builder().setUri(s.uri).setClippingConfiguration(
        MediaItem.ClippingConfiguration.Builder().setStartPositionMs(s.startMs).setEndPositionMs(s.endMs).build()
    ).build()).setDurationUs(s.sourceMs * 1000).apply { if (s.speed != 1f) setSpeed(ConstantSpeed(s.speed)) }

    private fun clipSound(c: Context, live: Live, s: Scene, atMs: Long, sound: Sound) = clip(s).setRemoveVideo(true).setEffects(Effects(heard(c, live, s, atMs, sound), emptyList())).build()

    /** Crop, turn, mirror and all movement in one go, sampled from the full source so zooming stays sharp. */
    private class FramingEffect(val live: Live, val s: Scene, val w: Int, val h: Int, val clock: Clock) : MatrixTransformation {
        private var base = FloatArray(6)
        private val m = Matrix()
        private var iw = 1f; private var ih = 1f
        private val area = s.area(w.toFloat(), h.toFloat())
        override fun configure(inputWidth: Int, inputHeight: Int): Size {
            iw = inputWidth / 2f; ih = inputHeight / 2f
            base = (if (s.kind == Kind.TITLE || s.kind == Kind.EMPTY) Framing() else s.framing).affine(inputWidth.toFloat(), inputHeight.toFloat(), area.width(), area.height())
            return Size(w, h)
        }
        override fun getMatrix(presentationTimeUs: Long) = m.apply {
            val film = live.film; val card = film.scenes.find { it.id == s.id }
            // a full picture is a little larger when it moves, so that its edges stay out of sight
            val z = s.move.zoom(clock.ms(presentationTimeUs), clock.durationMs) * if (s.window == null) film.margin(card) else 1f
            val v = base; val ow = w / 2f; val oh = h / 2f
            setValues(floatArrayOf(v[0] * z, v[1] * z, v[2] * z + area.centerX() - ow, v[3] * z, v[4] * z, v[5] * z + area.centerY() - oh, 0f, 0f, 1f))
            if (live.on) film.sway(card, presentationTimeUs / 1000).let { g -> postScale(g.scale, g.scale); postRotate(g.turn); postTranslate(g.x * minOf(w, h), g.y * minOf(w, h)) }
            // GL coordinates run from -1 to 1 with y pointing up
            preScale(iw, -ih); postScale(1 / ow, -1 / oh)
        }
    }

    /** Time since a card began, also when only a piece of it is seen. */
    private class Clock(val itemAtMs: Long, val offsetMs: Long, val durationMs: Long) { fun ms(us: Long) = us / 1000 - itemAtMs + offsetMs }

    private class ConstantSpeed(val s: Float) : SpeedProvider {
        override fun getSpeed(timeUs: Long) = s
        override fun getNextSpeedChangeTimeUs(timeUs: Long) = C.TIME_UNSET
    }

    private fun item(c: Context, film: Film, live: Live, shot: Film.Shot, w: Int, h: Int, sound: Sound?): EditedMediaItem {
        val card = shot.scene; val slot = film.slots.first { it.scene.id == card.id }
        // one missing clip must not keep the whole film from playing
        val s = if (!live.plays(card.uri) || lost(c, card)) card.copy(kind = Kind.TITLE, uri = null, startMs = 0, endMs = card.durationMs) else card
        val fx = mutableListOf<Effect>()
        fx += FramingEffect(live, s, w, h, Clock(shot.at, shot.at - slot.at, slot.scene.durationMs))
        if (s.look != Look.NONE) { val m = s.look.gl(s.lookAmount); fx += RgbMatrix { _, _ -> m } }
        // time-lapse would otherwise bring every picture of the source, hundreds in a second. Last, when they are small already
        if (s.isClip && s.speed > 1f) fx += Thin()
        val media = MediaItem.Builder()
        val loud = sound != null && s.kind == Kind.VIDEO && s.volume > 0 && audible(c, s)
        val b = if (s.isClip) clip(s).setRemoveAudio(!loud) else {
            val own = s.kind == Kind.TITLE || s.kind == Kind.EMPTY
            val uri = if (own) titleFile(c, s, w, h).toUri() else s.uri!!.toUri()
            media.setUri(uri).setImageDurationMs(s.durationMs)
                .setMimeType(if (own) MimeTypes.IMAGE_PNG else typeOf(c, uri))
            EditedMediaItem.Builder(media.build()).setDurationUs(s.durationMs * 1000).setFrameRate(30)
        }
        return b.setEffects(Effects(if (loud) heard(c, live, s, shot.at, sound!!) else emptyList(), fx)).build()
    }

    /** Stands in for a clip that is still missing; movement can be seen on it. */
    private val BLANK = Backdrop(Pattern.CHECKS, 0xFF3A2C66.toInt(), 0xFF46367A.toInt())

    private fun titleBackground(s: Scene, w: Int, h: Int): Bitmap = createBitmap(w, h).also {
        val b = if (s.kind == Kind.EMPTY) BLANK else s.back
        if (b != null) Shapes.paint(b, Canvas(it), w.toFloat(), h.toFloat())
        else Canvas(it).drawPaint(Paint().apply {
            shader = LinearGradient(0f, 0f, w.toFloat(), h.toFloat(), intArrayOf(0xFFFF4FA3.toInt(), 0xFF8B5CF6.toInt(), 0xFF2EE6F5.toInt()), null, Shader.TileMode.CLAMP)
        })
    }

    private fun titleFile(c: Context, s: Scene, w: Int, h: Int): File {
        val b = if (s.kind == Kind.EMPTY) BLANK else s.back
        val f = generated(c, "titles/bg-${w}x$h${b?.let { "-${it.pattern}-${it.a}-${it.b}" } ?: ""}.png")
        if (!f.exists()) {
            f.parentFile?.mkdirs()
            f.parentFile?.listFiles()?.sortedByDescending { it.lastModified() }?.drop(40)?.forEach { it.delete() }
            f.outputStream().use { titleBackground(s, w, h).compress(Bitmap.CompressFormat.PNG, 100, it) }
        }
        return f
    }

    // ---- reading media ----------------------------------------------------------------------

    suspend fun probe(c: Context, uri: Uri): Medium? = withContext(Dispatchers.IO) {
        runCatching { c.contentResolver.takePersistableUriPermission(uri, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) }
        if (typeOf(c, uri)?.startsWith("image/") == true) Medium(uri.toString(), 0) else durationOf(c, uri)?.let { Medium(uri.toString(), it) }
    }

    /** Several at once, in the same order; what can't be read is left out. */
    suspend fun probe(c: Context, uris: List<Uri>): List<Medium> = coroutineScope { val some = Dispatchers.IO.limitedParallelism(4); uris.map { u -> async(some) { probe(c, u) } }.awaitAll().filterNotNull() }

    suspend fun import(c: Context, uri: Uri, like: Scene? = null): Scene? = probe(c, uri)?.let { m -> (like ?: Scene(kind = Kind.EMPTY, endMs = if (m.ms > 0) m.ms else 3000)).with(m) }

    fun durationOf(c: Context, uri: Uri): Long? = runCatching {
        MediaMetadataRetriever().use { it.setDataSource(c, uri); it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)!!.toLong() }
    }.getOrNull()

    /** Finished thumbnails, and few at a time: every clip needs one of the phone's few video decoders, which the preview wants too. */
    private val thumbs = object : LruCache<String, Bitmap>(24 shl 20) { override fun sizeOf(key: String, value: Bitmap) = value.allocationByteCount }
    private val decoders = Semaphore(2)

    /** The unedited picture; turning, cropping and filters are applied when it is drawn. */
    suspend fun thumb(c: Context, s: Scene, atMs: Long, aspect: Aspect, side: Int = 320): Bitmap? {
        if (s.uri == null || side > 320) return draw(c, s, atMs, aspect, side)
        val key = "${s.uri} $atMs $side"
        return thumbs[key] ?: decoders.withPermit { thumbs[key] ?: draw(c, s, atMs, aspect, side)?.also { thumbs.put(key, it) } }
    }

    private suspend fun draw(c: Context, s: Scene, atMs: Long, aspect: Aspect, side: Int): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            when (s.kind) {
                Kind.VIDEO, Kind.STOPMOTION -> MediaMetadataRetriever().use {
                    it.setDataSource(c, s.uri!!.toUri()); it.getScaledFrameAtTime(atMs * 1000, if (side > 320 || s.kind == Kind.STOPMOTION) MediaMetadataRetriever.OPTION_CLOSEST else MediaMetadataRetriever.OPTION_CLOSEST_SYNC, side, side)
                }
                Kind.PHOTO -> ImageDecoder.decodeBitmap(ImageDecoder.createSource(c.contentResolver, s.uri!!.toUri())) { d, info, _ ->
                    d.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    d.setTargetSampleSize((minOf(info.size.width, info.size.height) / side).coerceAtLeast(1))
                }
                Kind.TITLE -> titleBackground(s, aspect.w / 5, aspect.h / 5)
                Kind.EMPTY -> null
            }
        }.getOrNull()
    }

    // ---- writing ----------------------------------------------------------------------------

    /** Otherwise a film gets date and place of its first clip, and galleries sort it in years ago. */
    private fun madeNow(entries: MutableSet<Metadata.Entry>) {
        entries.removeAll { it is Mp4TimestampData || it is Mp4LocationData }
        val now = Mp4TimestampData.unixTimeToMp4TimeSeconds(System.currentTimeMillis())
        entries.add(Mp4TimestampData(now, now))
    }

    /** Runs a Transformer export; call on the main thread. */
    suspend fun export(c: Context, comp: Composition, out: File, onProgress: (Int) -> Unit = {}): Unit = coroutineScope {
        out.parentFile?.mkdirs()
        var done: ((Result<Unit>) -> Unit)? = null
        val t = Transformer.Builder(c).setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC).setMuxerFactory(InAppMp4Muxer.Factory(::madeNow))
            .addListener(object : Transformer.Listener {
                override fun onCompleted(composition: Composition, exportResult: ExportResult) { done?.invoke(Result.success(Unit)) }
                override fun onError(composition: Composition, exportResult: ExportResult, e: ExportException) { done?.invoke(Result.failure(e)) }
            }).build()
        val poll = launch {
            val p = ProgressHolder()
            while (true) { if (t.getProgress(p) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(p.progress); delay(150) }
        }
        try {
            suspendCancellableCoroutine { k ->
                done = { r -> r.fold({ k.resume(Unit) }, { k.resumeWithException(it) }) }
                t.start(comp, out.absolutePath)
            }
        } catch (e: Exception) { if (e is CancellationException) t.cancel(); out.delete(); throw e } finally { poll.cancel() }
    }

    /** Stop motion frames become one clip, so preview and trimming treat them like any video. */
    suspend fun renderFrames(c: Context, dir: File, frames: List<Frame>, fps: Int, out: File, onProgress: (Int) -> Unit) {
        val items = frames.map {
            val ms = it.lasts(fps)
            EditedMediaItem.Builder(MediaItem.Builder().setUri(File(dir, it.file).toUri()).setMimeType(MimeTypes.IMAGE_JPEG).setImageDurationMs(ms).build())
                .setDurationUs(ms * 1000).setFrameRate(fps).build()
        }
        export(c, Composition.Builder(EditedMediaItemSequence.withVideoFrom(items)).build(), out, onProgress)
    }
}
