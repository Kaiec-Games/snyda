package com.kaiec.videoapp.film

/** A chosen video, or a photo when it has no length. */
data class Medium(val uri: String, val ms: Long)

/** Puts a clip or photo on a card, which keeps its length and look. Long clips are used from [from] on, else from the middle, where clips are usually best. */
fun Scene.with(m: Medium, from: Long? = null): Scene {
    if (m.ms == 0L) return copy(kind = Kind.PHOTO, uri = m.uri, framing = Framing(), sourceMs = 0, startMs = 0, endMs = durationMs, speed = 1f, frames = emptyList())
    val len = minOf(m.ms, (durationMs * speed).toLong()); val start = (from ?: ((m.ms - len) / 2)).coerceIn(0, m.ms - len)
    return copy(kind = Kind.VIDEO, uri = m.uri, framing = Framing(), sourceMs = m.ms, startMs = start, endMs = start + len, frames = emptyList())
}

/** Something a template asks for. [still] = only seen as a picture; [ms] of film are needed otherwise. [ratio] = width by height of the place. */
data class Wanted(val slot: String, val ask: String?, val hint: Hint?, val still: Boolean, val ms: Long, val ratio: Float)

/** Width by height of the picture on a card. */
fun Film.ratioOf(s: Scene) = s.window?.let { it.width * aspect.w / (it.height * aspect.h) } ?: aspect.ratio

val Scene.slotId get() = slot ?: id

/** What is missing, in the order in which it is seen. */
fun Film.wanted(): List<Wanted> {
    val found = LinkedHashMap<String, Wanted>()
    // seen in places of different shapes, it is best filmed like the film itself
    fun both(a: Wanted, b: Wanted) = if (kotlin.math.abs(a.ratio - b.ratio) < 0.02f) a.ratio else aspect.ratio
    for (s in scenes) {
        if (s.kind == Kind.EMPTY) found.merge(s.slotId, Wanted(s.slotId, s.ask, s.hint, false, (s.durationMs * s.speed).toLong(), ratioOf(s))) { a, b -> Wanted(a.slot, a.ask ?: b.ask, a.hint ?: b.hint, false, a.ms + b.ms, both(a, b)) }
        for (l in s.layers) if (l.isPicture && l.image == null) found.merge(l.slot!!, Wanted(l.slot, l.text.ifEmpty { null }, null, true, 0, 1 / l.ratio)) { a, b -> a.copy(ask = a.ask ?: b.ask, ratio = both(a, b)) }
    }
    return found.values.toList()
}

/**
 * Fills all empty places that share a slot. A video runs on from card to card; when it is too short
 * for that, its parts overlap. [picture] is the file with its still for places inside shapes.
 */
fun Film.fill(slot: String, m: Medium?, picture: String?): Film {
    val mine = scenes.filter { it.kind == Kind.EMPTY && it.slotId == slot }
    val from = HashMap<String, Long>()
    if (m != null && m.ms > 0) {
        val need = mine.map { minOf(m.ms, (it.durationMs * it.speed).toLong()) }; val total = need.sum(); var t = 0L
        mine.forEachIndexed { i, s ->
            from[s.id] = if (total <= m.ms) (m.ms - total) / 2 + t else if (total > need[i]) (m.ms - need[i]) * t / (total - need[i]) else 0
            t += need[i]
        }
    }
    return copy(scenes = scenes.map { s ->
        val x = if (picture == null) s else s.copy(layers = s.layers.map { if (it.isPicture && it.image == null && it.slot == slot) it.copy(image = picture, text = "") else it })
        if (m != null && x.kind == Kind.EMPTY && x.slotId == slot) x.with(m, from[x.id]) else x
    })
}

/** Texts a user may want to change: what they consist of, without duplicates. Mere symbols are decoration. */
fun Film.phrases(): List<String> = scenes.flatMap { it.layers }.filter { it.isText && it.text.any(Char::isLetterOrDigit) && fields.none { f -> "{${f.id}}" in it.text } }.map { it.text }.distinct()

/** Writes the answers into the blanks and exchanges whole texts. Empty texts disappear. */
fun Film.write(answers: Map<String, String>, phrases: Map<String, String>): Film = copy(scenes = scenes.map { s ->
    s.copy(layers = s.layers.mapNotNull { l ->
        if (!l.isText) l else l.copy(text = (phrases[l.text] ?: fields.fold(l.text) { t, f -> t.replace("{${f.id}}", answers[f.id] ?: f.example) }).trim()).takeIf { it.text.isNotEmpty() }
    })
})

/** Puts a clip that was left over ([Film.spare]) on a card, whose own one is then left over, or on a new card behind [after]. */
fun Film.take(m: Medium, sceneId: String?, after: String? = null): Film {
    val rest = spare.filter { it != m }; val old = scenes.find { it.id == sceneId }
    if (old == null) return copy(spare = rest, scenes = scenes.toMutableList().apply { add(indexOfFirst { it.id == after }.let { if (it < 0) size else it + 1 }, Scene(kind = Kind.EMPTY, endMs = if (m.ms > 0) minOf(m.ms, 4000) else PHOTO_MS).with(m)) })
    val gone = old.uri?.takeIf { u -> (old.kind == Kind.VIDEO || old.kind == Kind.PHOTO) && scenes.none { it.id != old.id && it.uri == u } }?.let { Medium(it, if (old.kind == Kind.VIDEO) old.sourceMs else 0) }
    return copy(spare = rest + listOfNotNull(gone), scenes = scenes.map { if (it.id == sceneId) it.with(m).let { s -> if (m.ms > 0 && old.kind == Kind.PHOTO) s.copy(move = Move.NONE) else s } else it })
}
