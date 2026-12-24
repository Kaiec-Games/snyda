package com.kaiec.videoapp

import com.kaiec.videoapp.film.*
import com.kaiec.videoapp.music.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToLong

class ScriptTest {
    private fun raw(dir: String) = File("src/main/res/$dir").listFiles()!!.filter { it.extension == "json" }.sortedBy { it.name }
    private fun shape(f: Film) = f.scenes.map { s -> listOf(s.kind, s.durationMs, s.slot, s.speed, s.look, s.move, s.window, s.back, s.fx, s.sound) + s.layers.map { it.copy(id = "", text = "") } }

    @Test fun builtInTemplatesUseTheLanguageCorrectly() {
        val en = raw("raw"); val de = raw("raw-de")
        assertEquals(9, en.size); assertEquals(en.map { it.name }, de.map { it.name })
        for ((a, b) in en.zip(de)) {
            val x = Script.read(a.readText()); val y = Script.read(b.readText())
            assertEquals(a.name, emptyList<String>(), x.notes + y.notes)
            assertEquals(a.name, shape(x.film!!), shape(y.film!!))
            assertEquals(x.film!!.wanted().map { it.slot }, y.film!!.wanted().map { it.slot })
        }
    }

    @Test fun theGuideTellsTheTruth() {
        val guide = File("src/main/res/raw/guide.txt").readText()
        assertTrue(Script.read(guide).question)
        val example = guide.substringAfter("EXAMPLE").substringBefore("\nFILM")
        assertEquals(emptyList<String>(), Script.read(example).notes)
        // every name the reader knows is explained, and the other way round
        val names = Look.entries + Move.entries + Shape.entries + Style.entries + Enter.entries + Pattern.entries + Effect.entries + Ease.entries + Sound.entries
        for (n in names) assertTrue("$n", Regex("\\b${n.name.lowercase()}\\b").containsMatchIn(guide.substringAfter("\nFILM")))
        for (m in Mood.entries) assertTrue(m.name, "${m.name.lowercase()} (${m.bpm.toInt()}" in guide)
    }

    @Test fun cutsFallOnBeatsWithoutDrift() {
        val f = Script.read("""{"music":"lofi","cards":[${List(20) { """{"beats":${if (it % 2 == 0) 0.5 else 3}}""" }.joinToString()}]}""").film!!
        val half = Composer.beatMs(Mood.LOFI) / 2; var t = 0L
        for (s in f.scenes) { t += s.durationMs; assertTrue(abs(t - (t / half).roundToLong() * half) <= 1) }
    }

    @Test fun oneClipRunsOnThroughItsCards() {
        val f = Script.read("""Gern! ```json {"media":{"m":"Tanz"},"cards":[{"beats":1,"media":"m","speed":2},{"beats":4,"media":"m","speed":0.5},{"beats":2,"layers":[{"photo":"m","shape":"heart"}]}]}``` Viel Spaß""")
        assertEquals(emptyList<String>(), f.notes)
        val w = f.film!!.wanted().single(); assertEquals("Tanz", w.ask); assertEquals(2000, w.ms); assertFalse(w.still)
        val full = f.film!!.fill("m", Medium("content://x", 10_000), "p.jpg")
        assertTrue(full.wanted().isEmpty()); assertEquals(3500, full.durationMs)
        val (a, b) = full.scenes; assertEquals(4000, a.startMs); assertEquals(a.endMs, b.startMs); assertEquals(6000, b.endMs)
        assertEquals("p.jpg", full.scenes[2].layers[0].image)
        // too short: nothing outside the clip, and it still covers beginning and end
        val short = f.film!!.fill("m", Medium("content://x", 1500), null)
        for (s in short.scenes.take(2)) assertTrue(s.startMs >= 0 && s.endMs <= 1500 && s.durationMs > 0)
        assertEquals(0, short.scenes[0].startMs); assertEquals(1500, short.scenes[1].endMs)
        val photo = f.film!!.fill("m", Medium("content://x", 0), null); assertEquals(3500, photo.durationMs); assertEquals(Kind.PHOTO, photo.scenes[0].kind)
    }

    @Test fun effectsAreRead() {
        val r = Script.read("""{"look":"mono","effects":["vignette",{"effect":"flash","on_beat":true}],"cards":[{"beats":4,"effects":"shake","sound":"boom","layers":[
            {"text":"100 %","effects":["count",{"effect":"glow","amount":0.9,"color":"#00FF00"}],"leave":"top","ease":"bounce","pace":2,"sound":"tick"}]}]}""")
        assertEquals(emptyList<String>(), r.notes)
        val f = r.film!!; assertEquals(Look.MONO, f.look); assertEquals(listOf(Fx(Effect.VIGNETTE), Fx(Effect.FLASH, beat = true)), f.fx)
        val s = f.scenes[0]; assertEquals(listOf(Fx(Effect.SHAKE)), s.fx); assertEquals(Sound.BOOM, s.sound)
        val l = s.layers[0]; assertEquals(listOf(Fx(Effect.COUNT), Fx(Effect.GLOW, 0.9f, 0xFF00FF00.toInt())), l.fx); assertEquals(2000L, l.until); assertEquals(Enter.TOP, l.leave); assertEquals(Ease.BOUNCE, l.ease); assertEquals(1000L, l.pace); assertEquals(Sound.TICK, l.sound)
        // what doesn't fit is named
        val x = Script.read("""{"cards":[{"effects":["count","explode"],"layers":[{"text":"Hallo","effects":["flash","count"],"sound":"bang"}]}]}""")
        assertTrue(x.film!!.scenes[0].fx.isEmpty()); assertEquals("${x.notes}", 5, x.notes.size)
    }

    @Test fun aWholeFilmCanRattle() {
        val f = Script.read("""{"effects":["oldfilm"],"sound":"projector","cards":[{"beats":4}]}""").film!!
        assertEquals(Sound.PROJECTOR, f.sound); assertEquals(f.sound, Script.read(write(f)).film!!.sound); assertEquals(f, readFilm(JSONObject(writeFilm(f).toString())))
        val r = Script.read("""{"sound":"boom","cards":[{"beats":4}]}"""); assertNull(r.film!!.sound); assertEquals(1, r.notes.size)
    }

    @Test fun mistakesAreNotedAndLeftOut() {
        val r = Script.read("""{"format":"4:5","music":"techno","cards":[{"beats":900,"media":"x","look":"neon","spin":1,"layers":[{"text":"{who} da","color":"beige?","at":"bald"},{"video":"x"},7]},"zwei"]}""")
        val f = r.film!!; assertEquals(1, f.scenes.size); assertEquals(1, f.scenes[0].layers.size); assertEquals(Look.NONE, f.scenes[0].look); assertEquals(300_000, f.copy(demo = true).durationMs)
        for (x in listOf("format", "music", "cards[0].beats", "media \"x\"", "cards[0].look", "cards[0].spin", "{who}", "color", ".at:", "layers[1]", "layers[2]", "cards[1]")) assertTrue(x + r.notes, r.notes.any { x in it })
        assertNull(Script.read("Tut mir leid, das kann ich nicht.").film); assertNull(Script.read("""{"cards":[]}""").film); assertNull(Script.read("{" + "[".repeat(50_000) + "}").film)
        assertNull(Script.read("""{"cards":[{"beats":1}""").film)
        assertNotNull(Script.read("""{"cards":[{"beats":NaN,"layers":[{"text":"a","x":"Infinity"}]}]}""").film!!.scenes[0].layers[0].x.takeIf { it.isFinite() })
    }

    @Test fun answersGoIntoTheTexts() {
        val f = Script.read("""{"fields":{"who":{"ask":"Wer?","example":"Mia"}},"cards":[{"layers":[{"text":"{who} feiert"},{"text":"Hallo"},{"text":"🎂"},{"shape":"star"}]}]}""").film!!
        assertEquals(listOf("Hallo"), f.phrases())
        assertEquals(listOf("Mia feiert", "Hallo", "🎂", ""), f.write(emptyMap(), emptyMap()).scenes[0].layers.map { it.text })
        assertEquals(listOf("Ben feiert", "🎂", ""), f.write(mapOf("who" to "Ben"), mapOf("Hallo" to " ")).scenes[0].layers.map { it.text })
    }

    @Test fun layersComeAndGo() {
        val l = Layer(text = "a", enter = Enter.FADE, at = 1000, until = 3000)
        assertEquals(0f, Layers.presence(l, 900)); assertEquals(1f, Layers.presence(l, 2000)); assertEquals(0f, Layers.presence(l, 3000)); assertTrue(Layers.presence(l, 1200) in 0.1f..0.9f)
        assertEquals(1f, Layers.presence(Layer(text = "a"), 0))
        assertEquals(1f, Move.PUNCH.zoom(2000, 4000)); assertEquals(1.25f, Move.IN.zoom(4000, 4000)); assertEquals(1f, Move.NONE.zoom(5, 0))
    }

    @Test fun everythingNewSurvivesSaving() {
        for (file in raw("raw")) { val f = Script.read(file.readText()).film!!; assertEquals(f, readFilm(JSONObject(writeFilm(f).toString()))) }
    }

    @Test fun aSplitClipIsAskedForOnlyOnceInOwnTemplates() {
        val a = Scene(kind = Kind.VIDEO, uri = "content://a", sourceMs = 9000, startMs = 0, endMs = 2000, speed = 2f)
        val pic = Layer(shape = Shape.HEART, image = "x.jpg")
        val t = Film(scenes = listOf(a, a.copy(id = "2", startMs = 2000, endMs = 5000, speed = 1f), a.copy(id = "3", uri = "content://b", layers = listOf(pic)))).asTemplate("T")
        assertEquals(3, t.wanted().size); assertEquals(5000, t.wanted()[0].ms); assertNull(t.scenes[2].layers[0].image)
    }

    private fun write(f: Film, stickers: Map<String, ByteArray> = emptyMap()) = Script.write(f, stickers) { it.name }.toString()
    /** Without what is made up anew on reading, and with times that may be a millisecond off. */
    private fun close(a: Film, b: Film) {
        fun near(x: Long?, y: Long?) = assertTrue("$x $y", (x == null) == (y == null) && abs((x ?: 0) - (y ?: 0)) <= 1)
        assertEquals(a.scenes.size, b.scenes.size)
        for ((s, t) in a.scenes.zip(b.scenes)) {
            near(s.durationMs, t.durationMs); assertEquals(s.layers.size, t.layers.size)
            for ((l, m) in s.layers.zip(t.layers)) {
                near(l.at, m.at); near(l.until, m.until); near(l.pace, m.pace)
                for ((x, y) in listOf(l.scale to m.scale, l.ratio to m.ratio)) assertEquals(x, y, x * 0.02f)
                assertEquals(l.copy(id = "", at = 0, until = null, pace = null, scale = 1f, ratio = 1f, image = null), m.copy(id = "", at = 0, until = null, pace = null, scale = 1f, ratio = 1f, image = null))
            }
            assertEquals(s.copy(id = "", endMs = 0, layers = emptyList()), t.copy(id = "", endMs = 0, layers = emptyList()))
        }
        assertEquals(a.copy(id = "", updated = 0, scenes = emptyList()), b.copy(id = "", updated = 0, scenes = emptyList()))
    }

    @Test fun templatesCanBeWrittenAndReadAgain() {
        for (file in raw("raw") + raw("raw-de")) {
            val f = Script.read(file.readText()).film!!; val r = Script.read(write(f))
            assertEquals(file.name, emptyList<String>(), r.notes); close(f, r.film!!)
        }
    }

    @Test fun ownTemplatesKeepEverythingOnTheWay() {
        val sticker = Layer(image = "abc.png", x = 0.123f, scale = 5.5f, rotation = 725f, fx = listOf(Fx(Effect.RING, 0.7f, 0xFF123456.toInt(), true)))
        val clip = Scene(kind = Kind.VIDEO, uri = "content://a", sourceMs = 90_000, startMs = 137, endMs = 61_234, layers = listOf(sticker, Layer(text = "Hallo \"Welt\"\n{x} ".trim(), at = 333, until = 1777, pace = 211)))
        val film = Film(scenes = listOf(clip, clip.copy(id = "b", uri = "content://b", endMs = 400, over = true, layers = emptyList()), Scene(kind = Kind.TITLE, endMs = 1234, layers = listOf(Layer(shape = Shape.HEART, image = "p.jpg", ratio = 1.7f, scale = 4f)))),
            mood = Mood.LOFI, seed = 7, musicVolume = 0.4f, author = "Anna", license = "CC0")
        val t = film.asTemplate("Mein Fest"); val bytes = byteArrayOf(1, 2, 3)
        val r = Script.read(write(t, mapOf("abc.png" to bytes)), Script.MAX_FILE); val f = r.film!!
        assertEquals("${r.notes}", 1, r.notes.size) // only {x}, which is a plain text here
        assertEquals("Anna", f.author); assertEquals("CC0", f.license); assertEquals(7, f.seed); assertEquals(0.4f, f.musicVolume); assertTrue(f.scenes[1].over)
        val s = f.scenes[0].layers[0]; assertArrayEquals(bytes, r.pictures[s.image]); assertEquals(5.5f, s.scale); assertEquals(5f, s.rotation); assertEquals(sticker.fx, s.fx)
        for ((a, b) in t.scenes.zip(f.scenes)) assertTrue(abs(a.durationMs - b.durationMs) <= 1)
        assertNull(f.scenes[0].layers[1].wrap); assertTrue(abs(f.scenes[0].layers[1].until!! - 1777) <= 1); assertEquals(t.scenes[0].layers[1].text, f.scenes[0].layers[1].text)
        assertEquals(1.7f, f.scenes[2].layers[0].ratio, 0.01f); assertEquals(t.wanted().map { it.still }, f.wanted().map { it.still })
        assertFalse("nothing of the user's clips", "content://" in write(t))
        // nothing but pictures counts as a sticker, and none can choose its file name
        val bad = Script.read("""{"stickers":{"../../x":"data:image/png;base64,AQID","b":"http://x.de/a.png"},"cards":[{"layers":[{"sticker":"../../x"},{"sticker":"b"}]}]}""")
        assertEquals(1, bad.film!!.scenes[0].layers.size); assertTrue(bad.pictures.keys.single().matches(Regex("[0-9a-f]{8}\\.png"))); assertEquals(2, bad.notes.size)
    }

    @Test fun otherMusicKeepsItsTempo() {
        val f = Script.read("""{"filmscript":1,"music":"techno","bpm":150,"cards":[{"beats":4}]}""").film!!
        assertNull(f.mood); assertEquals(1600, f.scenes[0].durationMs)
    }

    @Test fun aTemplateFitsIntoAQrCode() {
        for (n in 0..50) ByteArray(n) { (it * 37 + n).toByte() }.let { assertArrayEquals(it, Base45.decode(Base45.encode(it))) }
        assertEquals("BB8", Base45.encode("AB".toByteArray()))
        for (file in raw("raw") + raw("raw-de")) {
            val text = write(Script.read(file.readText()).film!!); val code = Share.code(text)!!
            assertEquals(text, Share.decode(code))
            // as a camera sees it: 5 pixels a square
            val m = Share.matrix(code); val k = 5; val w = m.width * k; println("${file.name} ${text.length} ${code.length} ${m.width}")
            val px = IntArray(w * w) { if (m[it % w / k, it / w / k]) 0xFF202020.toInt() else -1 }
            assertEquals(code, Share.scan(com.google.zxing.RGBLuminanceSource(w, w, px)))
        }
        // the largest code there can be
        val big = "FILMSCRIPT1:" + java.util.Random(2).let { r -> List(2288) { 'A' + r.nextInt(26) }.joinToString("") }; val m = Share.matrix(big); val w = m.width * 5
        assertEquals(big, Share.scan(com.google.zxing.RGBLuminanceSource(w, w, IntArray(w * w) { if (m[it % w / 5, it / w / 5]) 0 else -1 })))
        assertNull(Share.code(java.util.Random(1).let { r -> List(9000) { 'a' + r.nextInt(26) }.joinToString("") }))
        assertNull(Share.decode("https://example.com")); assertNull(Share.decode("FILMSCRIPT1:%%%")); assertNull(Share.decode("FILMSCRIPT1:abc"))
    }
}
