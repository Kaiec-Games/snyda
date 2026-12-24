package com.kaiec.videoapp.film

import com.kaiec.videoapp.music.Composer
import com.kaiec.videoapp.music.Mood
import com.kaiec.videoapp.music.Sound
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Filmscript, the template language: JSON that a person or any AI can write, see res/raw/guide.txt.
 * It only names things the app can do, so a template from elsewhere can't run or load anything.
 *
 * Reading is forgiving: whatever the app doesn't know is left out and noted, in English and with its
 * place, so that the notes can be handed back to the AI. Only without any card there is no template.
 */
object Script {
    /** [film] is null when the text is no template at all. */
    class Result(val film: Film?, val notes: List<String>, /** The question was pasted instead of the answer. */ val question: Boolean = false,
        /** Stickers that came along, by the file name the layers use. */ val pictures: Map<String, ByteArray> = emptyMap())

    // Wider than what the guide tells an AI: a film of the user can be longer and fuller, but must not stall the app
    const val MAX_TEXT = 200_000; const val MAX_FILE = 16_000_000
    private const val MAX_CARDS = 200; private const val MAX_LAYERS = 30; private const val MAX_MS = 600_000L; private const val MAX_FX = 8; private const val MAX_BEATS = 600f; private const val MAX_WORDS = 500
    private const val MAX_STICKERS = 40; private const val MAX_STICKER = 2_000_000

    fun read(text: String, max: Int = MAX_TEXT): Result {
        val notes = ArrayList<String>()
        // AIs like to talk around their answer
        val a = text.indexOf('{'); val b = text.lastIndexOf('}')
        if (a < 0 || b < a) return Result(null, listOf("There is no JSON object in the text."))
        if ("You write a template for " in text) return Result(null, emptyList(), true)
        if (b - a > max) return Result(null, listOf("The template is too long."))
        val o = try { JSONObject(text.substring(a, b + 1)) } catch (e: Exception) { return Result(null, listOf("Not valid JSON: ${e.message}")) } catch (_: StackOverflowError) { return Result(null, listOf("Nested too deeply.")) }
        val reader = Reader(notes)
        val film = try { reader.film(o) } catch (e: Exception) { notes += "${e.message}"; null }
        return Result(film, notes.distinct().take(40), pictures = if (film == null) emptyMap() else reader.pictures.values.toMap())
    }

    private class Reader(val notes: MutableList<String>) {
        private var beat = 500.0
        private var aspect = Aspect.TALL
        private val media = LinkedHashMap<String, Pair<String, Boolean>>()
        /** Stickers by the name in the text, with a file name of our own. */
        val pictures = LinkedHashMap<String, Pair<String, ByteArray>>()

        fun film(o: JSONObject): Film? {
            o.only("", "filmscript", "name", "emoji", "author", "license", "format", "music", "bpm", "variation", "music_volume", "stickers", "look", "look_amount", "effects", "sound", "fields", "media", "cards")
            val version = o.optInt("filmscript", 1); if (version > 1) notes += "filmscript: version $version is newer than this app, which knows version 1."
            val mood = o.pick("", "music", Mood.entries, null) { it.name }
            aspect = o.pick("", "format", Aspect.entries, Aspect.TALL) { it.label }!!
            // the app's own music sets the tempo; without it the cuts keep the tempo the author had in mind
            beat = if (mood == null) 60_000.0 / o.number("", "bpm", 120f, 60f, 240f) else Composer.beatMs(mood)
            o.obj("", "stickers")?.let { m ->
                for (k in m.keys().asSequence().take(MAX_STICKERS)) {
                    val b = m.optString(k).takeIf { it.startsWith("data:image/") && it.length < MAX_STICKER }?.substringAfter(";base64,", "")?.let { runCatching { java.util.Base64.getDecoder().decode(it) }.getOrNull() }
                    if (b == null || b.isEmpty()) notes += "stickers.$k: must be a small picture as data:image/png;base64." else pictures[k] = "${newId()}.png" to b
                }
            }
            o.obj("", "media")?.let { m ->
                for (k in m.keys().asSequence().take(40)) {
                    val x = m.opt(k)
                    media[k] = if (x is JSONObject) { x.only("media.$k", "ask", "kind"); (x.str("media.$k", "ask", 90) ?: k) to (x.optString("kind") == "stopmotion") } else "$x".take(90) to false
                }
            }
            val fields = o.obj("", "fields")?.let { f ->
                f.keys().asSequence().take(20).mapNotNull { k ->
                    val x = f.optJSONObject(k); if (x == null) { notes += "fields.$k: must be an object with ask and example."; return@mapNotNull null }
                    x.only("fields.$k", "ask", "example"); Field(k, x.str("fields.$k", "ask", 90) ?: k, x.str("fields.$k", "example", 90) ?: k)
                }.toList()
            }.orEmpty()
            val cards = o.optJSONArray("cards")
            if (cards == null || cards.length() == 0) { notes += "cards: at least one card is needed."; return null }
            if (cards.length() > MAX_CARDS) notes += "cards: only the first $MAX_CARDS are used."
            // Works on running totals, so that rounding doesn't add up and every cut falls on a beat
            var beats = 0.0; val scenes = ArrayList<Scene>()
            for (i in 0 until minOf(cards.length(), MAX_CARDS)) {
                val w = "cards[$i]"; val c = cards.optJSONObject(i)
                if (c == null) { notes += "$w: must be an object."; continue }
                val n = c.number(w, "beats", 4f, 0.05f, MAX_BEATS).toDouble()
                val from = (beats * beat).roundToLong(); val to = ((beats + n) * beat).roundToLong()
                if (to > MAX_MS) { notes += "$w: the film ends here, it can't be longer than ${MAX_MS / 60000} minutes."; break }
                beats += n; scenes += card(w, c, to - from)
            }
            val known = fields.map { it.id }.toSet(); val used = scenes.flatMap { it.layers }.flatMap { l -> Regex("\\{(\\w+)\\}").findAll(l.text).map { it.groupValues[1] } }.toSet()
            for (u in used - known) notes += "fields: {$u} is used in a text but not described."
            for (k in media.keys - scenes.flatMap { s -> s.layers.mapNotNull { it.slot } + listOfNotNull(s.slot) }.toSet()) notes += "media.$k: is never used."
            if (scenes.isEmpty()) return null
            return Film(name = o.str("", "name", 40) ?: "Template", emoji = o.str("", "emoji", 8), author = o.str("", "author", 60), license = o.str("", "license", 60), aspect = aspect,
                seed = o.number("", "variation", 1f, 1f, 10_000f).toInt(), musicVolume = o.number("", "music_volume", 1f, 0f, 1.5f),
                mood = mood, fields = fields.filter { it.id in used }, scenes = scenes,
                look = o.pick("", "look", Look.entries, Look.NONE) { it.name }!!, lookAmount = o.number("", "look_amount", 1f, 0f, 1f), fx = effects("effects", o) { it.card },
                sound = o.pick("", "sound", Sound.entries.filter { it.loop }, null) { it.name })
        }

        private fun card(w: String, c: JSONObject, ms: Long): Scene {
            c.only(w, "beats", "media", "speed", "look", "look_amount", "move", "frame", "background", "layers", "energy", "joy", "volume", "over", "effects", "sound")
            val slot = c.str(w, "media", 60); val stop = slot?.let { asked(w, it).second } == true
            val frame = c.obj(w, "frame")?.let { f ->
                f.only("$w.frame", "shape", "x", "y", "width", "height")
                Window(f.pick("$w.frame", "shape", Shape.entries, Shape.RECT) { it.name }!!, f.number("$w.frame", "x", 0.5f, 0f, 1f), f.number("$w.frame", "y", 0.5f, 0f, 1f), f.number("$w.frame", "width", 0.8f, 0.1f, 1.5f), f.number("$w.frame", "height", 0.6f, 0.05f, 1.5f))
            }
            if (frame != null && slot == null) notes += "$w.frame: needs media on the same card."
            val list = c.optJSONArray("layers")
            if (list != null && list.length() > MAX_LAYERS) notes += "$w.layers: only the first $MAX_LAYERS are used."
            return Scene(
                kind = if (slot == null) Kind.TITLE else Kind.EMPTY, endMs = ms, slot = slot, ask = slot?.let { asked(w, it).first }, hint = if (stop) Hint.SHOOT else null,
                over = slot != null && c.optBoolean("over"), speed = if (stop) 1f else c.number(w, "speed", 1f, SLOWEST, FASTEST), look = c.pick(w, "look", Look.entries, Look.NONE) { it.name }!!, lookAmount = c.number(w, "look_amount", 1f, 0f, 1f),
                move = c.pick(w, "move", Move.entries, Move.NONE) { it.name }!!, window = frame.takeIf { slot != null }, back = c.opt("background")?.let { back("$w.background", it) },
                volume = c.number(w, "volume", 1f, 0f, 1.5f), energy = if (c.has("energy")) c.number(w, "energy", 0.5f, 0f, 1f) else null, joy = if (c.has("joy")) c.number(w, "joy", 0.7f, 0f, 1f) else null,
                fx = effects("$w.effects", c) { it.card }, sound = c.pick(w, "sound", Sound.entries, null) { it.name },
                layers = (0 until minOf(list?.length() ?: 0, MAX_LAYERS)).mapNotNull { i ->
                    val l = list!!.optJSONObject(i); if (l == null) notes += "$w.layers[$i]: must be an object."
                    l?.let { layer("$w.layers[$i]", it, ms) }
                },
            )
        }

        private fun asked(w: String, slot: String) = media.getOrPut(slot) { notes += "$w: media \"$slot\" is not described under media."; slot to false }

        /** One kind of layer for each thing: text, photo, or a coloured shape. Sizes are parts of the frame. */
        private fun layer(w: String, l: JSONObject, cardMs: Long): Layer? {
            val x = l.number(w, "x", 0.5f, -0.5f, 1.5f); val y = l.number(w, "y", 0.5f, -0.5f, 1.5f)
            val at = (l.number(w, "at", 0f, 0f, MAX_BEATS) * beat).roundToLong(); val until = if (l.isNull("until")) null else (l.number(w, "until", 0f, 0f, MAX_BEATS) * beat).roundToLong()
            val leave = l.pick(w, "leave", Enter.entries - Enter.TYPE, null) { it.name }
            if (at >= cardMs) notes += "$w.at: is after the end of the card."
            if (until != null && until <= at) notes += "$w.until: must be later than at."
            val common = Layer(x = x, y = y, rotation = l.number(w, "rotate", 0f, -360f, 360f), enter = l.pick(w, "enter", Enter.entries, Enter.NONE) { it.name }!!,
                at = at.takeIf { it < cardMs } ?: 0, until = until?.takeIf { it > at && it < cardMs } ?: if (leave != null) cardMs else null, leave = leave,
                ease = l.pick(w, "ease", Ease.entries, null) { it.name }, pace = if (l.isNull("pace")) null else (l.number(w, "pace", 1f, 0.1f, 8f) * beat).roundToLong().coerceIn(50, 5000),
                fx = effects("$w.effects", l) { it.layer }, sound = l.pick(w, "sound", Sound.entries, null) { it.name })
            if (common.fx.any { it.kind == Effect.COUNT } && l.optString("text").let { !it.counts() && "{" !in it }) notes += "$w.effects: count needs a number in the text."
            val place = arrayOf("x", "y", "rotate", "enter", "at", "until", "leave", "ease", "pace", "effects", "sound")
            if (l.has("text")) {
                l.only(w, "text", "size", "font", "color", "align", "width", *place)
                val text = l.str(w, "text", MAX_WORDS) ?: return null
                return common.copy(text = text, scale = l.number(w, "size", 1f, 0.15f, 6f), style = l.pick(w, "font", Style.entries, Style.LOUD) { it.name }!!, color = color("$w.color", l.opt("color"), Layer.WHITE),
                    align = l.pick(w, "align", Align.entries, Align.CENTER) { it.name }!!, wrap = if (l.optString("width") == "auto") null else l.number(w, "width", 0.9f, 0.1f, 1f))
            }
            if (l.has("photo") || l.has("shape")) {
                l.only(w, "photo", "shape", "width", "height", "color", *place)
                val slot = l.str(w, "photo", 60)
                return common.copy(slot = slot, text = slot?.let { asked(w, it).first } ?: "", shape = l.pick(w, "shape", Shape.entries, Shape.RECT) { it.name }, color = color("$w.color", l.opt("color"), Layer.WHITE))
                    .sized(l.number(w, "width", 0.4f, 0.002f, 3f), l.number(w, "height", 0.3f, 0.002f, 3f))
            }
            if (l.has("sticker")) {
                l.only(w, "sticker", "size", *place)
                val name = l.str(w, "sticker", 60); val file = pictures[name]?.first
                if (file == null) { notes += "$w.sticker: \"$name\" is not among the stickers."; return null }
                return common.copy(image = file, scale = l.number(w, "size", 1f, 0.15f, 6f))
            }
            notes += "$w: needs text, photo or shape."
            return null
        }

        /** A list of names, or of objects that say more: { "effect", "amount", "color", "on_beat" }. */
        private fun effects(w: String, o: JSONObject, fits: (Effect) -> Boolean): List<Fx> {
            if (o.isNull("effects")) return emptyList()
            val all = Effect.entries.filter(fits); val v = o.get("effects"); val list = v as? JSONArray ?: JSONArray().put(v)
            if (list.length() > MAX_FX) notes += "$w: only the first $MAX_FX are used."
            return (0 until minOf(list.length(), MAX_FX)).mapNotNull { i ->
                val e = list.get(i); val x = if (e is JSONObject) e.also { it.only("$w[$i]", "effect", "amount", "color", "on_beat") } else JSONObject().put("effect", "$e")
                val kind = x.pick("$w[$i]", "effect", all, null) { it.name } ?: return@mapNotNull null
                Fx(kind, x.number("$w[$i]", "amount", 0.5f, 0f, 1f), if (x.isNull("color")) null else color("$w[$i].color", x.opt("color"), kind.color ?: -1), x.optBoolean("on_beat") && kind.beat)
            }.distinctBy { it.kind }
        }

        /** Layers.size counts from the shorter side of the frame, like for stickers. */
        private fun Layer.sized(width: Float, height: Float) = copy(scale = width * aspect.w / (minOf(aspect.w, aspect.h) * 0.42f), ratio = height * aspect.h / (width * aspect.w))

        private fun back(w: String, v: Any): Backdrop? {
            if (v is String) return Backdrop(Pattern.PLAIN, color(w, v, Layer.WHITE))
            if (v !is JSONObject) { notes += "$w: must be a colour or an object."; return null }
            v.only(w, "pattern", "colors"); val l = v.optJSONArray("colors")
            val a = color("$w.colors", l?.opt(0), Layer.WHITE)
            return Backdrop(v.pick(w, "pattern", Pattern.entries, Pattern.PLAIN) { it.name }!!, a, color("$w.colors", l?.opt(1), a))
        }

        private fun color(w: String, v: Any?, other: Int): Int {
            if (v == null || v == JSONObject.NULL) return other
            val h = "$v".trim().removePrefix("#").let { if (it.length == 3) it.map { c -> "$c$c" }.joinToString("") else it }
            return h.takeIf { it.length == 6 }?.toIntOrNull(16)?.let { it or 0xFF000000.toInt() } ?: NAMED["$v".lowercase()] ?: other.also { notes += "$w: \"${"$v".take(20)}\" is no colour, write #RRGGBB." }
        }

        private fun JSONObject.only(w: String, vararg known: String) { for (k in keys()) if (k !in known) notes += "${path(w, k)}: unknown, left out. Known here: ${known.joinToString(", ")}." }
        private fun path(w: String, k: String) = if (w.isEmpty()) k else "$w.$k"
        private fun JSONObject.obj(w: String, k: String): JSONObject? = if (isNull(k)) null else optJSONObject(k) ?: null.also { notes += "${path(w, k)}: must be an object." }
        private fun JSONObject.str(w: String, k: String, max: Int): String? = if (isNull(k)) null else optString(k).filter { it >= ' ' || it == '\n' }.trim().also { if (it.length > max) notes += "${path(w, k)}: is cut to $max characters." }.take(max).ifEmpty { null }
        private fun JSONObject.number(w: String, k: String, other: Float, min: Float, max: Float): Float {
            if (isNull(k)) return other
            val v = optDouble(k).toFloat(); if (!v.isFinite()) { notes += "${path(w, k)}: must be a number."; return other }
            if (v < min || v > max) notes += "${path(w, k)}: must be between $min and $max."
            return v.coerceIn(min, max)
        }
        private fun <T> JSONObject.pick(w: String, k: String, all: List<T>, other: T?, name: (T) -> String): T? {
            val v = str(w, k, 40) ?: return other
            return all.find { name(it).equals(v, true) } ?: other.also { if (!v.equals("none", true)) notes += "${path(w, k)}: \"$v\" is unknown. Possible: ${all.joinToString(", ") { name(it).lowercase() }}." }
        }
    }

    // ---- writing

    /**
     * The other direction, so that templates made in the app can travel. [stickers] are the pictures the
     * layers use, by file name; [ask] words what a card asks for when the template has no words of its own.
     * The look of captions stays out: they belong to what somebody says, and that isn't in a template.
     */
    fun write(film: Film, stickers: Map<String, ByteArray> = emptyMap(), mime: String = "image/png", ask: (Hint) -> String): JSONObject {
        val beat = film.mood?.let { Composer.beatMs(it) } ?: 500.0
        val media = LinkedHashMap<String, JSONObject>(); val names = LinkedHashMap<String, String>()
        /** Whole and quarter beats stay what they are although times are kept in milliseconds. */
        fun beats(ms: Double): Double = ((ms / beat * 4).roundToLong() / 4.0).takeIf { abs(it * beat - ms) <= 1 } ?: (ms / beat).to(5)
        fun JSONObject.effects(l: List<Fx>) = apply {
            if (l.isNotEmpty()) put("effects", JSONArray(l.map { f ->
                if (f == Fx(f.kind)) f.kind.id else JSONObject().put("effect", f.kind.id).put("amount", f.amount.to(3)).also { if (f.color != null) it.put("color", hex(f.color)); if (f.beat) it.put("on_beat", true) }
            }))
        }
        fun slot(name: String, words: String, stop: Boolean) = name.also { media.getOrPut(it) { JSONObject().put("ask", words).also { o -> if (stop) o.put("kind", "stopmotion") } } }
        fun layer(l: Layer): JSONObject? {
            val o = JSONObject(); val short = minOf(film.aspect.w, film.aspect.h) * 0.42f
            when {
                l.shape != null -> {
                    if (l.isPicture) (l.slot ?: l.id).let { o.put("photo", slot(it, l.text.ifBlank { ask(Hint.DETAIL) }, false)) }
                    o.put("shape", l.shape.id).put("width", (l.scale * short / film.aspect.w).to(4)).put("height", (l.scale * short * l.ratio / film.aspect.h).to(4))
                    if (!l.isPicture) o.put("color", hex(l.color))
                }
                l.image != null -> { if (l.image !in stickers) return null; o.put("sticker", names.getOrPut(l.image) { "sticker${names.size + 1}" }).put("size", l.scale.to(3)) }
                l.text.isBlank() -> return null
                else -> {
                    o.put("text", l.text).put("size", l.scale.to(3)).put("width", l.wrap?.to(3) ?: "auto").put("font", l.style.id).put("color", hex(l.color))
                    if (l.align != Align.CENTER) o.put("align", l.align.id)
                }
            }
            o.put("x", l.x.to(4)).put("y", l.y.to(4))
            if (l.rotation % 360 != 0f) o.put("rotate", (l.rotation % 360).to(2))
            if (l.enter != Enter.NONE) o.put("enter", l.enter.id)
            if (l.at > 0) o.put("at", beats(l.at.toDouble()))
            if (l.until != null) o.put("until", beats(l.until.toDouble()))
            l.leave?.let { o.put("leave", it.id) }; l.ease?.let { o.put("ease", it.id) }; l.pace?.let { o.put("pace", beats(it.toDouble())) }; l.sound?.let { o.put("sound", it.id) }
            return o.effects(l.fx)
        }
        var ms = 0L; var total = 0.0
        val cards = film.scenes.mapIndexed { i, s ->
            val o = JSONObject()
            // from the running total, so that nothing adds up
            ms += s.durationMs; val end = beats(ms.toDouble()); o.put("beats", (end - total).to(5)); total = end
            val asked = s.kind != Kind.TITLE; val stop = s.hint?.stopMotion == true
            if (asked) o.put("media", slot(s.slot ?: "clip${i + 1}", s.ask ?: ask(s.hint ?: Hint.CLIP), stop))
            if (s.over) o.put("over", true)
            if (asked && s.speed != 1f) o.put("speed", s.speed.to(3))
            if (s.look != Look.NONE) { o.put("look", s.look.id); if (s.lookAmount != 1f) o.put("look_amount", s.lookAmount.to(3)) }
            if (s.move != Move.NONE) o.put("move", s.move.id)
            if (asked) s.window?.let { o.put("frame", JSONObject().put("shape", it.shape.id).put("x", it.x.to(4)).put("y", it.y.to(4)).put("width", it.width.to(4)).put("height", it.height.to(4))) }
            s.back?.let { o.put("background", if (it.pattern == Pattern.PLAIN) hex(it.a) else JSONObject().put("pattern", it.pattern.id).put("colors", JSONArray(listOf(hex(it.a), hex(it.b))))) }
            if (s.volume != 1f) o.put("volume", s.volume.to(3))
            s.energy?.let { o.put("energy", it.to(3)) }; s.joy?.let { o.put("joy", it.to(3)) }; s.sound?.let { o.put("sound", it.id) }
            s.layers.mapNotNull(::layer).let { if (it.isNotEmpty()) o.put("layers", JSONArray(it)) }
            o.effects(s.fx)
        }
        val o = JSONObject().put("filmscript", 1).put("name", film.name)
        film.emoji?.let { o.put("emoji", it) }; film.author?.let { o.put("author", it) }; film.license?.let { o.put("license", it) }
        // the tempo as a number is for programs that don't know the app's music
        o.put("format", film.aspect.label).put("music", film.mood?.id ?: "none").put("bpm", (60_000 / beat).to(2))
        if (film.mood != null && film.seed != 1) o.put("variation", film.seed)
        if (film.musicVolume != 1f) o.put("music_volume", film.musicVolume.to(3))
        if (film.look != Look.NONE) { o.put("look", film.look.id); if (film.lookAmount != 1f) o.put("look_amount", film.lookAmount.to(3)) }
        o.effects(film.fx); film.sound?.let { o.put("sound", it.id) }
        if (film.fields.isNotEmpty()) o.put("fields", JSONObject().also { f -> for (x in film.fields) f.put(x.id, JSONObject().put("ask", x.ask).put("example", x.example)) })
        if (media.isNotEmpty()) o.put("media", JSONObject().also { m -> for ((k, v) in media) m.put(k, v) })
        if (names.isNotEmpty()) o.put("stickers", JSONObject().also { m -> for ((file, name) in names) m.put(name, "data:$mime;base64," + java.util.Base64.getEncoder().encodeToString(stickers.getValue(file))) })
        return o.put("cards", JSONArray(cards))
    }
    private val Enum<*>.id get() = name.lowercase()
    private fun hex(c: Int) = "#%06X".format(c and 0xFFFFFF)
    private fun Number.to(places: Int): Double = java.math.BigDecimal(toString()).setScale(places, java.math.RoundingMode.HALF_UP).toDouble()

    private val NAMED = mapOf("white" to 0xFFFFFF, "black" to 0, "red" to 0xE53935, "pink" to 0xFF4FA3, "yellow" to 0xFFD84D, "blue" to 0x3B82F6, "green" to 0x43A047, "orange" to 0xFF8A3D, "purple" to 0x8B5CF6, "gray" to 0x808080, "grey" to 0x808080).mapValues { it.value or 0xFF000000.toInt() }
}
