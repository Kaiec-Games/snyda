package com.kaiec.videoapp.music

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * What happens to a sound: [DUCK] breathes with the kick, [ECHO] gets a ping-pong delay, and all but [DRY] go into the hall.
 */
internal enum class Channel { DRY, WET, ECHO, DUCK }

/** One distinct sound at gain 1. [key] says everything about it. */
internal class Tone(val key: String, val seconds: Double, val make: Voices.(Bus) -> Unit)

/**
 * When a piece plays what. [step] is a sixteenth in samples, a whole number, so that a bar sounds the same wherever
 * it stands. A film never ends exactly on a beat; the last 16 beats make up for that, and nothing before them
 * depends on the length of the film.
 */
internal class Grid(bpm: Double, durationMs: Long) {
    val step = step(bpm)
    val size = (durationMs / 1000.0 * RATE).toInt()
    val beats = max(1, (size / (step * 4.0)).roundToInt())
    private val from = max(0, beats * 4 - 64)
    private val stretch = (size - beats * 4.0 * step) / (beats * 4 - from)
    /** Sample at which sixteenth [s] begins. */
    fun at(s: Double) = (s * step + max(0.0, s - from) * stretch).toInt()
    fun ms(s: Double) = at(s) * 1000.0 / RATE

    companion object { fun step(bpm: Double) = (60 / bpm / 4 * RATE).roundToInt() }
}

/**
 * A curve as the composer reads it: one of 21 levels per bar and a straight line between them. So a small change of
 * the film changes nothing in most bars.
 */
internal class Levels(private val curve: Curve, private val grid: Grid, private val bar: Int, private val lead: Int = 0) {
    private val values = HashMap<Int, Double>()
    private fun level(n: Int) = values.getOrPut(n) { (curve.at(grid.ms((lead + n * bar).toDouble().coerceIn(0.0, grid.beats * 4.0))) * 20).roundToInt() / 20.0 }
    /** At sixteenth [s]. */
    fun at(s: Double): Double { val x = (s - lead) / bar; val n = kotlin.math.floor(x).toInt(); return level(n) + (level(n + 1) - level(n)) * (x - n) }
}

/**
 * The notes of a piece, and how they are mixed. Writing them down takes next to no time; [Studio] turns them into sound.
 * Noise drums rotate through a few takes so that repeated hits don't sound like a machine gun.
 */
internal class Score(val grid: Grid, val seed: Int, val room: Double, val hall: Float, val drive: Double, val vinyl: Boolean, val energy: Levels) {
    class Note(val channel: Channel, val at: Int, val tone: Tone, val l: Float, val r: Float)
    val notes = ArrayList<Note>()
    /** Kicks the [Channel.DUCK] makes room for. */
    val kicks = ArrayList<Pair<Int, Double>>()
    /** Where a new part begins. */
    val cuts = ArrayList<Int>()
    private var turn = 0

    /** Bar [n] begins at sample [at]. */
    fun bar(n: Int, at: Int) { turn = 0; if (Math.floorMod(n, BARS) == 0 && at < grid.size) cuts += at }

    private fun play(b: Channel, at: Int, gain: Double, pan: Double, seconds: Double, key: String, make: Voices.(Bus) -> Unit) {
        notes += Note(b, at, Tone(key, seconds, make), (gain * min(1.0, 1 - pan)).toFloat(), (gain * min(1.0, 1 + pan)).toFloat())
    }
    private fun ms(x: Double) = (x * 1000).roundToInt()

    fun pad(b: Channel, at: Int, note: Int, len: Double, gain: Double, bright: Double = 1400.0) {
        val q = (bright / 100).roundToInt() * 100.0
        play(b, at, gain, 0.0, len + 1.2, "pad $note ${ms(len)} $q") { pad(it, 0, note, len, 1.0, q) }
    }
    fun keys(b: Channel, at: Int, note: Int, len: Double, gain: Double, pan: Double = 0.0) =
        play(b, at, gain, pan, len + 0.8, "keys $note ${ms(len)}") { keys(it, 0, note, len, 1.0) }
    fun piano(b: Channel, at: Int, note: Int, len: Double, gain: Double, pan: Double = 0.0) =
        play(b, at, gain, pan, len + 1.6, "piano $note ${ms(len)}") { piano(it, 0, note, len, 1.0) }
    fun pluck(b: Channel, at: Int, note: Int, len: Double, gain: Double, pan: Double = 0.0, damp: Double = 0.5) =
        play(b, at, gain, pan, len + 0.5, "pluck $note ${ms(len)} $damp") { pluck(it, 0, note, len, 1.0, 0.0, damp) }
    fun bass(b: Channel, at: Int, note: Int, len: Double, gain: Double, cutoff: Double = 420.0) {
        val q = (cutoff / 40).roundToInt() * 40.0
        play(b, at, gain, 0.0, len + 0.12, "bass $note ${ms(len)} $q") { bass(it, 0, note, len, 1.0, q) }
    }
    fun chip(b: Channel, at: Int, note: Int, len: Double, gain: Double, duty: Double = 0.25, pan: Double = 0.0) =
        play(b, at, gain, pan, len + 0.04, "chip $note ${ms(len)} $duty") { chip(it, 0, note, len, 1.0, duty) }
    fun kick(b: Channel, at: Int, gain: Double, soft: Boolean = false) = play(b, at, gain, 0.0, 0.4, "kick $soft") { kick(it, 0, 1.0, soft) }
    fun snare(b: Channel, at: Int, gain: Double, soft: Boolean = false) = play(b, at, gain, 0.0, 0.28, "snare $soft ${turn++ % 3}") { snare(it, 0, 1.0, soft) }
    fun clap(b: Channel, at: Int, gain: Double) = play(b, at, gain, 0.0, 0.25, "clap ${turn++ % 3}") { clap(it, 0, 1.0) }
    fun hat(b: Channel, at: Int, gain: Double, open: Boolean = false, pan: Double = 0.15) =
        play(b, at, gain, pan, if (open) 0.3 else 0.07, "hat $open ${turn++ % 5}") { hat(it, 0, 1.0, open, 0.0) }
    fun tom(b: Channel, at: Int, gain: Double) = play(b, at, gain, 0.0, 1.2, "tom ${turn++ % 2}") { tom(it, 0, 1.0) }
    fun sleigh(b: Channel, at: Int, gain: Double) = play(b, at, gain, 0.0, 0.45, "sleigh ${turn++ % 4}") { sleigh(it, 0, 1.0) }
    fun mallet(b: Channel, at: Int, note: Int, gain: Double, kind: Mallet, pan: Double = 0.0) = play(b, at, gain, pan, kind.seconds, "$kind $note") { mallet(it, 0, note, 1.0, kind) }
    fun flute(b: Channel, at: Int, note: Int, len: Double, gain: Double) = play(b, at, gain, 0.0, len + 0.25, "flute $note ${ms(len)}") { flute(it, 0, note, len, 1.0) }
    fun brass(b: Channel, at: Int, note: Int, len: Double, gain: Double) = play(b, at, gain, 0.0, len + 0.5, "brass $note ${ms(len)}") { ensemble(it, 0, note, len, 1.0, 0.035, 3600.0, 0.07) }
    fun strings(b: Channel, at: Int, note: Int, len: Double, gain: Double, attack: Double = 0.16) = play(b, at, gain, 0.0, len + 0.5, "strings $note ${ms(len)} $attack") { ensemble(it, 0, note, len, 1.0, attack, 2400.0, 0.16) }
    fun stab(b: Channel, at: Int, note: Int, len: Double, gain: Double, bright: Double) {
        val q = (bright / 300).roundToInt() * 300.0
        play(b, at, gain, 0.0, len + 0.5, "stab $note ${ms(len)} $q") { ensemble(it, 0, note, len, 1.0, 0.004, q, 0.22) }
    }
    fun organ(b: Channel, at: Int, note: Int, len: Double, gain: Double) = play(b, at, gain, 0.0, len + 0.06, "organ $note ${ms(len)}") { organ(it, 0, note, len, 1.0) }
    fun choir(b: Channel, at: Int, note: Int, len: Double, gain: Double) = play(b, at, gain, 0.0, len + 1.0, "choir $note ${ms(len)}") { choir(it, 0, note, len, 1.0) }
    fun sub(b: Channel, at: Int, note: Int, len: Double, gain: Double) = play(b, at, gain, 0.0, len + 0.15, "sub $note ${ms(len)}") { sub(it, 0, note, len, 1.0) }
    fun acid(b: Channel, at: Int, note: Int, len: Double, gain: Double, open: Double) {
        val q = (open / 400).roundToInt() * 400.0
        play(b, at, gain, 0.0, len + 0.05, "acid $note ${ms(len)} $q") { acid(it, 0, note, len, 1.0, q) }
    }
    fun shaker(b: Channel, at: Int, gain: Double) = play(b, at, gain, 0.0, 0.1, "shaker ${turn++ % 4}") { shaker(it, 0, 1.0) }
    fun conga(b: Channel, at: Int, gain: Double, high: Boolean) = play(b, at, gain, 0.0, 0.32, "conga $high ${turn++ % 2}") { conga(it, 0, 1.0, high) }
    fun rim(b: Channel, at: Int, gain: Double) = play(b, at, gain, 0.0, 0.08, "rim") { rim(it, 0, 1.0) }
    fun ride(b: Channel, at: Int, gain: Double) = play(b, at, gain, 0.0, 0.9, "ride ${turn++ % 2}") { ride(it, 0, 1.0) }
    fun riser(b: Channel, at: Int, len: Double, gain: Double) = play(b, at, gain, 0.0, len, "riser ${ms(len)}") { riser(it, 0, len, 1.0) }

    private companion object { const val BARS = 2 }
}

/**
 * Plays a [Score] into a file. It is cut into parts of a few bars, and each is computed with everything that rings on
 * after it, independent of the others. A block of the file is the sum of all parts that can be heard in it. Parts and
 * blocks have names made of all that goes into them: parts are kept in [parts], and blocks are copied from an [older]
 * version of the file. So after a change only what sounds different is computed, several parts at a time.
 */
internal class Studio(private val parts: File, private val older: List<File>, private val workers: Int = (Runtime.getRuntime().availableProcessors() - 1).coerceIn(1, 3)) {
    /** [body] samples until the next part begins. */
    private class Part(val name: String, val start: Int, val body: Int, val notes: List<Score.Note>, val kicks: List<Pair<Int, Double>>)
    private class Audio(val l: FloatArray, val r: FloatArray)

    /** How many blocks there are, how many had to be put together, and how many parts were computed for that. */
    class Work(val blocks: Int, val new: Int, val parts: Int) { override fun toString() = "$new of $blocks blocks new, $parts parts computed" }

    private class Name { val bytes = ByteArrayOutputStream(); val o = DataOutputStream(bytes); override fun toString() = UUID.nameUUIDFromBytes(bytes.toByteArray()).toString() }

    private fun split(s: Score): List<Part> {
        val cuts = (listOf(0) + s.cuts + s.grid.size).distinct().sorted(); val notes = s.notes.filter { it.at < s.grid.size }.sortedBy { it.at }
        var n = 0
        return cuts.zipWithNext { from, to ->
            val mine = ArrayList<Score.Note>(); while (n < notes.size && notes[n].at < to) mine += notes[n++]
            // what rings on also makes room for the next kicks
            val kicks = if (mine.none { it.channel == Channel.DUCK }) emptyList() else s.kicks.filter { it.first in from until to + RATE * 3 / 2 }.map { it.first - from to it.second }
            val name = Name()
            with(name.o) {
                writeInt(VERSION); writeInt(s.seed); writeInt(s.grid.step); writeDouble(s.room); writeFloat(s.hall); writeInt(to - from)
                for ((at, v) in kicks) { writeInt(at); writeDouble(v) }
                for (x in mine) { writeByte(x.channel.ordinal); writeInt(x.at - from); writeUTF(x.tone.key); writeFloat(x.l); writeFloat(x.r) }
            }
            Part(name.toString(), from, to - from, mine, kicks)
        }
    }

    /** [go] is asked often and throws to stop. */
    fun play(s: Score, file: File, go: () -> Unit = {}): Work {
        val all = split(s); parts.mkdirs()
        /** The first part that may still be heard when part [k] begins. */
        val first = IntArray(all.size); for (k in all.indices) first[k] = (0..k).first { it == k || all[it].start + all[it].body + RING > all[k].start }
        val shape = all.map { Shape(s, it.start, it.body) }
        val names = all.indices.map { k -> Name().also { n ->
            for (j in first[k]..k) { n.o.writeUTF(all[j].name); n.o.writeInt(all[k].start - all[j].start) }
            shape[k].write(n.o); if (s.vinyl) n.o.writeInt(k); n.o.writeDouble(s.drive)
        }.toString() }
        val old = HashMap<String, WavFile.Block>(); for (f in older) for (b in WavFile.blocks(f)) old.putIfAbsent(b.name, b)
        val needed = all.indices.filter { names[it] !in old }.flatMap { first[it]..it }.distinct()

        val stop = AtomicBoolean(); val made = AtomicInteger(); var next = 0
        val pool = Executors.newFixedThreadPool(workers) { Thread(it, "music") }; val sounds = HashMap<Int, Future<Audio>>()
        try {
            WavFile.write(file, s.grid.size) { w ->
                for (k in all.indices) {
                    go(); val copy = old[names[k]]
                    if (copy != null) { w.copy(copy); continue }
                    sounds.keys.removeAll { it < first[k] }
                    // a few ahead, not all, for they are big
                    while (next < needed.size && (needed[next] <= k || sounds.size < workers + 3)) { val p = all[needed[next]]; sounds[needed[next++]] = pool.submit<Audio> { sound(s, p, made) { if (stop.get()) throw InterruptedException() } } }
                    val p = all[k]; val l = FloatArray(p.body); val r = FloatArray(p.body)
                    for (j in first[k]..k) {
                        val a = sounds.getValue(j).wait(go); val o = p.start - all[j].start
                        for (i in 0 until min(p.body, a.l.size - o)) { l[i] += a.l[o + i]; r[i] += a.r[o + i] }
                    }
                    if (s.vinyl) { val v = Vinyl(s.seed * 1000 + k); for (i in l.indices) { val x = v.next(); l[i] += x; r[i] += x } }
                    shape[k].apply(l, r, s.drive.toFloat()); w.add(names[k], l, r)
                }
            }
        } finally { stop.set(true); pool.shutdownNow(); pool.awaitTermination(5, TimeUnit.SECONDS) }
        return Work(all.size, names.count { it !in old }, made.get())
    }

    private fun Future<Audio>.wait(go: () -> Unit): Audio {
        while (true) { go(); try { return get(50, TimeUnit.MILLISECONDS) } catch (_: TimeoutException) {} catch (e: ExecutionException) { throw e.cause ?: e } }
    }

    /**
     * Glue: energy also shapes dynamics, so the top of the curve still adds punch once everyone plays; then a soft
     * clip and a fade at the very end.
     */
    private class Shape(s: Score, start: Int, private val body: Int) {
        private val steps = FloatArray(body / STEP + 2) { (0.6 + 0.5 * s.energy.at(min(start + it * STEP, s.grid.size).toDouble() / s.grid.step)).toFloat() }
        private val fade = (min(1.2, s.grid.size / RATE.toDouble() / 4) * RATE).toInt().coerceAtLeast(1)
        /** Samples until the film ends, if this is where it fades. */
        private val left = (s.grid.size - start).let { if (it - body < fade) it else 0 }
        fun write(o: DataOutputStream) { for (x in steps) o.writeFloat(x); o.writeInt(left); if (left > 0) o.writeInt(fade) }
        fun apply(l: FloatArray, r: FloatArray, drive: Float) {
            for (i in 0 until body) {
                val a = steps[i / STEP]; val g = drive * (a + (steps[i / STEP + 1] - a) * (i % STEP) / STEP); val f = if (left > 0 && left - i < fade) (left - i) / fade.toFloat() else 1f
                l[i] = softClip(l[i] * g) * f; r[i] = softClip(r[i] * g) * f
            }
        }
        private companion object { const val STEP = 4410 }
    }

    private fun sound(s: Score, p: Part, made: AtomicInteger, go: () -> Unit): Audio {
        val f = File(parts, p.name)
        if (f.exists()) { f.setLastModified(System.currentTimeMillis()); return load(f) }
        return render(s, p, go).also { made.incrementAndGet(); save(f, it) }
    }

    private fun render(s: Score, p: Part, go: () -> Unit): Audio {
        val bus = Array(4) { Bus(BLOCK) }; val gain = FloatArray(BLOCK); val sendL = FloatArray(BLOCK); val sendR = FloatArray(BLOCK)
        val delay = Delay(s.grid.step * 3, BLOCK); val hallL = Reverb(s.room, 0, BLOCK); val hallR = Reverb(s.room, 23, BLOCK); val hall = s.hall
        var l = FloatArray(p.body + 4 * RATE); var r = FloatArray(l.size)
        val sounding = ArrayList<Pair<Score.Note, Bus>>(); var next = 0; var from = 0; val rel = s.grid.step * 3
        while (from + BLOCK <= p.body + RING) {
            go()
            for (b in bus) { b.l.fill(0f); b.r.fill(0f) }
            while (next < p.notes.size && p.notes[next].at - p.start < from + BLOCK) { val n = p.notes[next++]; sounding += n to Takes.get(s.seed, n.tone) }
            for ((n, take) in sounding) { val b = bus[n.channel.ordinal]; val o = n.at - p.start - from; add(take.l, b.l, o, n.l); add(take.r, b.r, o, n.r) }
            sounding.removeAll { (n, take) -> n.at - p.start + take.size <= from + BLOCK }
            val dryL = bus[0].l; val dryR = bus[0].r; val wetL = bus[1].l; val wetR = bus[1].r; val echoL = bus[2].l; val echoR = bus[2].r; val duckL = bus[3].l; val duckR = bus[3].r
            // sidechain: pads and bass breathe with the kick
            if (p.kicks.isNotEmpty()) {
                gain.fill(1f)
                for ((k, v) in p.kicks) for (i in max(0, from - k) until min(rel, from + BLOCK - k)) gain[k - from + i] = min(gain[k - from + i], (1 - 0.75 * v * (1 - i.toDouble() / rel)).toFloat())
                for (i in 0 until BLOCK) { duckL[i] *= gain[i]; duckR[i] *= gain[i] }
            }
            delay.run(echoL, echoR, BLOCK); val lateL = delay.l; val lateR = delay.r
            for (i in 0 until BLOCK) { sendL[i] = wetL[i] + echoL[i] + duckL[i] * 0.4f; sendR[i] = wetR[i] + echoR[i] + duckR[i] * 0.4f }
            hallL.run(sendL, BLOCK); hallR.run(sendR, BLOCK); val roomL = hallL.out; val roomR = hallR.out
            if (from + BLOCK > l.size) { l = l.copyOf(l.size + 3 * RATE); r = r.copyOf(l.size) }
            var loud = 0f
            for (i in 0 until BLOCK) {
                val x = dryL[i] + duckL[i] + (wetL[i] + echoL[i]) * 0.9f + lateL[i] * 0.7f + roomL[i] * hall
                val y = dryR[i] + duckR[i] + (wetR[i] + echoR[i]) * 0.9f + lateR[i] * 0.7f + roomR[i] * hall
                l[from + i] = x; r[from + i] = y; loud = max(loud, max(abs(x), abs(y)))
            }
            from += BLOCK
            if (from >= p.body && next == p.notes.size && sounding.isEmpty() && loud < 3e-4f) break
        }
        return Audio(l.copyOf(from), r.copyOf(from))
    }

    /** Adds [x] times [g] to [y], shifted by [o]. */
    private fun add(x: FloatArray, y: FloatArray, o: Int, g: Float) { for (i in max(0, -o) until min(x.size, y.size - o)) y[o + i] += x[i] * g }

    /** 16 bit, as loud as possible, which is far more exact than anyone can hear. */
    private fun save(f: File, a: Audio) {
        var peak = 1e-6f; for (i in a.l.indices) peak = max(peak, max(abs(a.l[i]), abs(a.r[i])))
        val g = 32767 / peak; val s = ShortArray(a.l.size * 2)
        for (i in a.l.indices) { s[2 * i] = (a.l[i] * g).toInt().toShort(); s[2 * i + 1] = (a.r[i] * g).toInt().toShort() }
        val b = ByteBuffer.allocate(8 + s.size * 2); b.putInt(a.l.size).putFloat(peak); b.asShortBuffer().put(s)
        val tmp = File(f.path + ".${Thread.currentThread().id}.tmp"); tmp.writeBytes(b.array()); if (!tmp.renameTo(f)) tmp.delete()
    }

    private fun load(f: File): Audio {
        val b = ByteBuffer.wrap(f.readBytes()); val n = b.getInt(); val g = b.getFloat() / 32767; val s = ShortArray(n * 2); b.asShortBuffer().get(s)
        val l = FloatArray(n); val r = FloatArray(n)
        for (i in 0 until n) { l[i] = s[2 * i] * g; r[i] = s[2 * i + 1] * g }
        return Audio(l, r)
    }

    private companion object {
        /** Raise when the same notes shall sound different. */
        const val VERSION = 1
        const val BLOCK = 4096
        /** So long a part may ring on. */
        const val RING = 7 * RATE
    }
}

/** Every distinct sound is synthesised once, because patterns repeat a lot. The next change needs most of them again, unless memory runs short. */
private object Takes {
    private const val HOLD = 90 * RATE
    /** Least recently used first; long pieces need many different pads, so the oldest make room. */
    private class Shelf(val seed: Int) { val takes = LinkedHashMap<String, Bus>(64, 0.75f, true); var held = 0 }
    private var shelf = java.lang.ref.SoftReference<Shelf>(null)

    fun get(seed: Int, t: Tone): Bus {
        val s = synchronized(this) { shelf.get()?.takeIf { it.seed == seed } ?: Shelf(seed).also { shelf = java.lang.ref.SoftReference(it) } }
        synchronized(s) { s.takes[t.key] }?.let { return it }
        // two may do the same at once, with the same result
        val b = Bus((t.seconds * RATE).toInt()); t.make(Voices(seed * 31 + t.key.hashCode()), b)
        synchronized(s) {
            if (s.takes.put(t.key, b) == null) s.held += b.size
            val old = s.takes.values.iterator(); while (s.held > HOLD && s.takes.size > 1) { s.held -= old.next().size; old.remove() }
        }
        return b
    }
}
