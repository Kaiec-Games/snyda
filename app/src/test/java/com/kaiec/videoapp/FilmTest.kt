package com.kaiec.videoapp

import com.kaiec.videoapp.film.*
import com.kaiec.videoapp.music.Sound
import com.kaiec.videoapp.music.*
import org.junit.Assert.*
import org.junit.Test
import kotlin.math.abs
import kotlin.math.roundToLong

class FilmTest {
    private fun clip(src: Long, a: Long, b: Long) = Scene(kind = Kind.VIDEO, sourceMs = src, startMs = a, endMs = b)

    @Test fun cutsLandOnBeats() {
        for (m in Mood.entries) {
            val f = Film(mood = m, scenes = listOf(clip(9000, 500, 4100), Scene(kind = Kind.PHOTO, endMs = 3000), clip(2600, 0, 2600), Scene(kind = Kind.TITLE, endMs = 1700))).snappedToBeat()
            var t = 0L
            for (s in f.scenes) {
                t += s.durationMs
                val b = Composer.beatMs(m)
                assertTrue("$m at $t", abs(t - ((t / b).roundToLong() * b)) <= 1.0)
                if (s.isClip) assertTrue(s.startMs >= 0 && s.endMs <= s.sourceMs)
            }
        }
    }

    @Test fun photosFollowTheEnergyOfTheMusic() {
        for (m in Mood.entries) {
            val photos = List(20) { Scene(id = "p$it", kind = Kind.PHOTO, endMs = 3000, energy = if (it < 10) 0.1f else 1f) } + Scene(id = "own", kind = Kind.PHOTO, endMs = 7000)
            val f = Film(mood = m, scenes = photos).snappedToBeat(); val b = Composer.beatMs(m)
            assertTrue("$m", f.scenes[0].durationMs > 1.5 * f.scenes[15].durationMs)
            assertTrue("$m", abs(f.scenes.last().durationMs - 7000) <= b / 2 + 1)
            assertEquals("$m", f, f.snappedToBeat())
            // films that were only rounded before
            val rounded = (3000 / b).roundToLong() * b
            assertEquals("$m", f.scenes[15].durationMs, Film(mood = m, scenes = photos.map { if (it.id == "own") it else it.copy(endMs = rounded.roundToLong()) }).snappedToBeat().scenes[15].durationMs)
        }
    }

    @Test fun emptyScenesTakeNoTime() {
        val f = Film(scenes = listOf(Scene(id = "a", kind = Kind.TITLE, endMs = 1000), Scene(kind = Kind.EMPTY), Scene(id = "b", kind = Kind.PHOTO, endMs = 2000)))
        assertEquals(3000, f.durationMs); assertEquals(1000, f.startOf("b")); assertEquals("b", f.sceneAt(1500)?.id)
    }

    @Test fun speedChangesLengthAndStillHitsBeats() {
        assertEquals(2000, clip(9000, 1000, 5000).copy(speed = 2f).durationMs)
        assertEquals(8000, clip(9000, 1000, 5000).copy(speed = 0.5f).durationMs)
        val f = Film(mood = Mood.SUMMER, scenes = listOf(clip(9000, 500, 8100).copy(speed = 2f), clip(3000, 0, 3000).copy(speed = 0.5f), clip(4000, 0, 4000).copy(speed = 1.5f))).snappedToBeat()
        val b = Composer.beatMs(Mood.SUMMER); var t = 0L
        for (s in f.scenes) { t += s.durationMs; assertTrue("$t", abs(t - ((t / b).roundToLong() * b)) <= 3.0); assertTrue(s.startMs >= 0 && s.endMs <= s.sourceMs) }
    }

    @Test fun filmSurvivesSaving() {
        val f = Film(name = "x", cues = mapOf("w.pcm" to listOf(Cue("q", 0, 900, listOf(Word("Hallo", 0, 300))), Cue("o", 2000, 3000, emptyList()))), caption = Layer("caption", y = 0.75f), speech = listOf(Speech("w.pcm", 0, 700, 40)), mood = Mood.LOFI, musicVolume = 0.5f, scenes = listOf(clip(9000, 500, 4100).copy(
            layers = listOf(Layer(text = "Hi", x = 0.25f, y = 0.5f, scale = 2f, rotation = -30f, color = 0xFF123456.toInt()), Layer(image = "a.png")),
            volume = 0.5f, speed = 2f, look = Look.MONO, lookAmount = 0.75f, speech = listOf(Speech("v.pcm", 10, 900, -5)), over = true, framing = Framing(3, true, false, 2f, -0.5f, 0.25f))))
        assertEquals(f, readFilm(org.json.JSONObject(writeFilm(f).toString())))
    }

    @Test fun prototypeOneFilmsStayReadable() {
        val old = """{"id":"a","mood":"LOFI","seed":1,"aspect":"TALL","updated":1,"scenes":[
            {"id":"s","kind":"VIDEO","uri":"content://x","source":5000,"start":0,"end":3000,"text":"Hallo","muted":true,"fps":8,"frames":[]},
            {"id":"t","kind":"TITLE","source":0,"start":0,"end":2500,"text":"Titel","muted":false,"fps":8,"frames":[],"energy":0.5}]}"""
        val f = readFilm(org.json.JSONObject(old))
        assertEquals("Hallo", f.scenes[0].text); assertEquals(0f, f.scenes[0].volume); assertEquals(0.8f, f.scenes[0].layers[0].y)
        assertEquals("Titel", f.scenes[1].text); assertEquals(0.5f, f.scenes[1].layers[0].y); assertEquals(0.5f, f.scenes[1].energy)
    }

    @Test fun templateKeepsStyleButNoFootage() {
        val s = clip(9000, 1000, 5000).copy(uri = "content://secret", speed = 2f, look = Look.WARM, speech = listOf(Speech("v.pcm", 0, 900, 0)), layers = listOf(Layer(text = "Hi")))
        val t = Film(mood = Mood.LOFI, scenes = listOf(s, Scene(kind = Kind.STOPMOTION, sourceMs = 1000, endMs = 1000, frames = listOf(Frame("f.jpg"))))).asTemplate("T")
        val e = t.scenes[0]
        assertEquals(Kind.EMPTY, e.kind); assertNull(e.uri); assertTrue(e.speech.isEmpty()); assertEquals(2000, e.durationMs)
        assertEquals(Look.WARM, e.look); assertEquals("Hi", e.text); assertEquals(Hint.CLIP, e.hint)
        assertEquals(Hint.SHOOT, t.scenes[1].hint); assertTrue(t.scenes[1].frames.isEmpty())
    }

    /** Where a source pixel (from the top left) lands in the frame (also from the top left). */
    private fun Framing.map(x: Float, y: Float, w: Float, h: Float, ow: Float, oh: Float): Pair<Float, Float> {
        val m = affine(w, h, ow, oh); val a = x - w / 2; val b = y - h / 2
        return m[0] * a + m[1] * b + m[2] + ow / 2 to m[3] * a + m[4] * b + m[5] + oh / 2
    }
    private fun near(x: Float, y: Float, p: Pair<Float, Float>) { assertEquals(x, p.first, 0.1f); assertEquals(y, p.second, 0.1f) }

    @Test fun framing() {
        // landscape into portrait: full height, middle part; pan 1 shows the left edge
        near(960f - 960f + 540f, 960f, Framing().map(960f, 540f, 1920f, 1080f, 1080f, 1920f))
        near(0f, 0f, Framing(panX = 1f).map(0f, 0f, 1920f, 1080f, 1080f, 1920f))
        near(1080f, 1920f, Framing(panX = -1f).map(1920f, 1080f, 1920f, 1080f, 1080f, 1920f))
        // a clockwise quarter turn brings the top left corner to the top right
        near(1080f, 0f, Framing(turn = 1).map(0f, 0f, 1920f, 1080f, 1080f, 1920f))
        near(0f, 1920f, Framing(turn = 3).map(0f, 0f, 1920f, 1080f, 1080f, 1920f))
        near(1080f, 0f, Framing(flip = true).map(0f, 0f, 1080f, 1920f, 1080f, 1920f))
        near(0f, 656.25f, Framing(fit = true).map(0f, 0f, 1920f, 1080f, 1080f, 1920f))
    }

    @Test fun looksKeepGreyInRangeAndZeroMeansOriginal() {
        for (l in Look.entries) {
            assertArrayEquals(Look.NONE.matrix(1f), l.matrix(0f), 1e-6f)
            val a = l.matrix(1f)
            for (row in 0..2) { val grey = (a[row * 4] + a[row * 4 + 1] + a[row * 4 + 2]) * 0.5f + a[row * 4 + 3]; assertTrue("$l $grey", grey in 0.3f..0.72f) }
        }
    }

    @Test fun voiceDucksMusic() {
        val pcm = java.nio.ShortBuffer.wrap(ShortArray(RATE * 3) { 8000 })
        fun mix(music: Boolean, takes: List<Voice.Take>, ms: Long): Bus {
            val out = Bus((ms * RATE / 1000).toInt()); val x = Voice.Mix(1f, takes); val l = FloatArray(Voice.BLOCK); val r = FloatArray(Voice.BLOCK)
            for (p in 0 until out.size step Voice.BLOCK) { val n = minOf(Voice.BLOCK, out.size - p); l.fill(if (music) 0.5f else 0f); r.fill(if (music) 0.5f else 0f); x.run(l, r, p, n); l.copyInto(out.l, p, 0, n); r.copyInto(out.r, p, 0, n) }
            return out
        }
        val m = mix(true, listOf(Voice.Take(Speech("a", 500, 1500, 1000), pcm), Voice.Take(Speech("a", 0, 3000, 3500), pcm)), 4000)
        assertEquals(RATE * 4, m.size)
        assertEquals(0.5f, m.l[RATE / 2], 0.01f)
        assertEquals("speech plus quiet music", 0.85f + 0.15f, m.l[RATE * 19 / 10], 0.02f)
        assertEquals("music returns", 0.5f, m.l[RATE * 34 / 10], 0.05f)
        assertEquals(0f, mix(false, listOf(Voice.Take(Speech("a", 0, 500, 1000), pcm)), 4000).l[10])
    }

    private fun photo(id: String, ms: Long) = Scene(id = id, kind = Kind.PHOTO, endMs = ms)
    private val exact = { _: String, ms: Long -> ms }

    @Test fun pinningKeepsTimingUntilCardsMove() {
        val f = Film(scenes = listOf(photo("a", 2000), photo("b", 3000), photo("c", 1000)), speech = listOf(Speech("v", 0, 5500, 200)))
        // pauses lie 150 ms after the first and 200 ms before the second cut
        val p = listOf("a", "b", "c").fold(f) { x, id -> x.pinSpeech(id) { _, ms -> if (ms < 3000) 1950 else 4600 } }
        assertTrue(p.speech.isEmpty())
        assertEquals(listOf(Speech("v", 0, 1950, 200)), p.scenes[0].speech)
        assertEquals(listOf(Speech("v", 1950, 4600, 150)), p.scenes[1].speech)
        assertEquals(listOf(Speech("v", 4600, 5500, -200)), p.scenes[2].speech)
        assertEquals("heard exactly as before", listOf(200L to 2150L, 2150L to 4800L, 4800L to 5700L), p.spoken().map { it.first.at to it.first.end })
        assertEquals("back again", 5500, listOf("a", "b", "c").fold(p) { x, id -> x.unpinSpeech(id) }.speech.sumOf { it.to - it.from })

        val moved = p.copy(scenes = listOf(p.scenes[1], p.scenes[0], p.scenes[2]))
        assertEquals(listOf("b", "a", "c"), moved.spoken().map { it.second })
        assertEquals(3200, moved.spoken()[1].first.at)
    }

    @Test fun runningVoiceStaysWhenCardsMoveAndPinnedVoiceWins() {
        val f = Film(scenes = listOf(photo("a", 2000), photo("b", 2000)), speech = listOf(Speech("v", 0, 4000, 0)))
        assertEquals(f.spoken(), f.copy(scenes = f.scenes.reversed()).spoken())
        val p = f.pinSpeech("b", exact)
        assertEquals(listOf(Speech("v", 0, 2000, 0)), p.speech); assertEquals(listOf(Speech("v", 2000, 4000, 0)), p.scenes[1].speech)
        val m = p.copy(scenes = p.scenes.reversed()).spoken()
        assertEquals("pinned part now comes first, the covered ribbon is silent", listOf<Pair<Speech, String?>>(Speech("v", 2000, 4000, 0) to "b"), m)
        assertEquals(f, f.pinSpeech("nope", exact))
    }

    @Test fun recordingOverReplacesOnlyThatPart() {
        assertEquals(listOf(Speech("v", 0, 1000, 0), Speech("n", 0, 500, 1000), Speech("v", 1500, 4000, 1500)), listOf(Speech("v", 0, 4000, 0)).lay(Speech("n", 0, 500, 1000)))
    }

    @Test fun cutsGoIntoPauses() {
        val pcm = ShortArray(RATE * 3) { i -> if (i in RATE * 17 / 10..RATE * 18 / 10) 0 else if (i % 2 == 0) 9000 else -9000 }
        assertEquals(1750.0, Voice.pauseNear(pcm, 2000).toDouble(), 25.0)
        assertEquals("nothing quieter around", 1000, Voice.pauseNear(pcm, 1000))
    }

    @Test fun picturesOnTopTakeNoTimeAndKeepSync() {
        val a = clip(20000, 1000, 5000).copy(id = "a"); val a2 = clip(20000, 5000, 12000).copy(id = "a2")
        val b = photo("b", 3000).copy(over = true)
        val f = Film(scenes = listOf(a, b, a2))
        assertEquals(11000, f.durationMs); assertEquals(4000, f.startOf("b")); assertEquals(4000, f.startOf("a2")); assertEquals(7000, f.visibleFrom("a2"))
        assertEquals(listOf("a" to 0L, "b" to 4000L, "a2" to 7000L), f.shots.map { it.scene.id to it.at })
        // three seconds are covered, so the picture comes back three seconds later in the source
        assertEquals(8000, f.shots[2].scene.startMs); assertEquals(12000, f.shots[2].scene.endMs)
        assertEquals("b", f.sceneAt(5000)?.id)
        // two in a row, the second reaches over the end of the next card
        val g = Film(scenes = listOf(b, photo("c", 5000).copy(over = true), a, a2))
        assertEquals(listOf("b" to 0L, "c" to 3000L, "a2" to 8000L), g.shots.map { it.scene.id to it.at })
        assertEquals(g.durationMs, g.shots.sumOf { it.scene.durationMs })
        // nothing below: an ordinary card
        assertEquals(7000, Film(scenes = listOf(a, b)).durationMs)
        // with speed and a remainder too short to see
        val h = Film(scenes = listOf(photo("p", 3950).copy(over = true), a.copy(speed = 1f), a2.copy(speed = 2f)))
        assertEquals(listOf("p" to 4000L, "a2" to 3500L), h.shots.map { it.scene.id to it.scene.durationMs })
        for (x in listOf(f, g, h)) { var t = 0L; for (s in x.shots) { assertEquals(t, s.at); t = s.end }; assertEquals(x.durationMs, t) }
    }

    private val said = listOf(Word("Hallo", 100, 500), Word("Welt.", 500, 900), Word("Zweiter", 2100, 2500), Word("Satz", 2500, 2900))

    @Test fun captionsFollowTheVoice() {
        val w = mapOf("v" to Captions.group(said))
        val f = Film(scenes = listOf(photo("a", 2000), photo("b", 2000)), speech = listOf(Speech("v", 0, 4000, 0)), cues = w, caption = Layer("caption"))
        assertEquals(listOf("Hallo Welt." to 100L, "Zweiter Satz" to 2100L), f.captions.map { it.text to it.from })
        val p = f.pinSpeech("a", exact).pinSpeech("b", exact)
        fun Film.seen() = captions.map { Triple(it.text, it.from, it.to) }
        assertEquals(f.seen(), p.seen())
        assertEquals(listOf("Zweiter Satz" to 100L, "Hallo Welt." to 2100L), p.copy(scenes = p.scenes.reversed()).captions.map { it.text to it.from })
        assertNull(f.copy(caption = null).captionAt(300)); assertEquals("Hallo Welt.", f.captionAt(300)?.text); assertNull(f.captionAt(1900))
    }

    @Test fun longSentencesBecomeShortLines() {
        val words = List(20) { Word("Wort$it", it * 300L, it * 300L + 280) }
        val c = Captions.group(words).map { q -> Caption(q.words.joinToString(" ") { it.text }, q.from, q.to, q.id, "", 0, q.words.indices) }
        assertTrue(c.all { it.text.length <= 25 }); assertEquals(words.joinToString(" ") { it.text }, c.joinToString(" ") { it.text })
        c.zipWithNext { a, b -> assertTrue(a.to <= b.from) }
    }

    /** One second of noise, a second of silence, one second of noise. */
    private val twoWords = ShortArray(RATE * 3) { i -> if (i / RATE == 1) 0 else if (i % 2 == 0) 5000 else -5000 }

    @Test fun typedTextFollowsTheVoice() {
        assertEquals(2, Captions.phrases(twoWords, 0).size)
        val w = Captions.spread("eins zwei", twoWords)
        assertTrue("$w", w[0].from < 100 && w[1].from in 1700..2100 && w[1].to in 2900..3000)
    }

    @Test fun correctingKeepsOtherTimes() {
        val old = listOf(Word("ich", 0, 200), Word("heise", 200, 600), Word("Kai", 600, 900), Word("und", 1500, 1600))
        val n = Captions.correct(old, "Ich heiße Kai, na und?", 0, 3000)
        assertEquals(listOf("Ich", "heiße", "Kai,", "na", "und?"), n.map { it.text })
        assertEquals(listOf(0L, 200L, 600L, 900L, 1500L), n.map { it.from })
        assertTrue(Captions.correct(old, "", 0, 3000).isEmpty())
    }

    @Test fun wordsBeginAfterThePause() {
        val w = Captions.afterPauses(listOf(Word("eins", 0, 900), Word("zwei", 950, 2900)), twoWords)
        assertEquals(0L, w[0].from)
        assertTrue("$w", w[1].from in 1900..2050 && w[1].to == 2900L)
    }

    @Test fun firstCardKeepsTheBeginningOfItsVoice() {
        val s = Scene("x", Kind.PHOTO, endMs = 3000, speech = listOf(Speech("v", 2700, 4000, -300), Speech("v", 5000, 5500, 1200)))
        assertEquals(listOf(0L, 1500L), s.speechFrom(0).map { it.at })
        assertEquals(listOf(2700L, 4200L), s.speechFrom(3000).map { it.at })
        assertEquals(1300L, s.speechFrom(0)[0].let { it.to - it.from })
    }

    private fun Film.seen() = captions.map { Triple(it.text, it.from, it.to) }
    private val talk = Film(scenes = listOf(photo("a", 2000), photo("b", 2000), photo("c", 3000)), speech = listOf(Speech("v", 0, 4000, 0)), cues = mapOf("v" to Captions.group(said)))

    @Test fun captionsCanBeEditedOneByOne() {
        assertEquals(listOf(Triple("Hallo Welt.", 100L, 1150L), Triple("Zweiter Satz", 2100L, 3150L)), talk.seen())
        val t = talk.withText(talk.captions[0], "Hallo liebe Welt.")
        assertEquals(listOf("Hallo liebe Welt.", "Zweiter Satz"), t.captions.map { it.text }); assertEquals(100L, t.captions[0].from); assertNotNull(t.caption)
        assertEquals(listOf("Zweiter Satz"), talk.withText(talk.captions[0], " ").captions.map { it.text })
        val m = talk.withTimes(talk.captions[0], 400, 1800)
        assertEquals(Triple("Hallo Welt.", 400L, 1800L), m.seen()[0]); assertEquals(talk.captions[0].cue, m.captions[0].cue)
        assertEquals(1, talk.withoutCaption(talk.captions[1]).captions.size)
    }

    @Test fun newCaptionBelongsToTheVoiceOrElseToTheCard() {
        val v = talk.withCaption("Dazwischen", 1300, 2000)
        assertEquals(listOf("Hallo Welt.", "Dazwischen", "Zweiter Satz"), v.captions.map { it.text }); assertEquals("v", v.captions[1].owner)
        val c = talk.withCaption("Ohne Stimme", 5000, 6500)
        assertEquals("c", c.captions.last().owner); assertEquals(Triple("Ohne Stimme", 5000L, 6500L), c.seen().last())
        // the card takes it along, the voice stays
        assertEquals(Triple("Ohne Stimme", 1000L, 2100L), c.copy(scenes = listOf(c.scenes[2], c.scenes[0], c.scenes[1])).withoutCaption(c.captions[0]).seen()[0])
        assertEquals(c.captions, readFilm(org.json.JSONObject(writeFilm(c).toString())).captions)
    }

    @Test fun roomForNewCaptions() {
        assertEquals(1500L..2100L, talk.roomAt(1500))
        assertEquals("ends the one that is shown", 800L..2100L, talk.roomAt(800))
        assertEquals("that one has just begun", 1150L..2100L, talk.roomAt(200))
        assertEquals("a little earlier", 1150L..2100L, talk.roomAt(1900)); assertEquals(5500L..7000L, talk.roomAt(7000)); assertNull(Film().roomAt(0)); assertEquals(4000L..7000L, talk.roomAt(4000))
        val full = talk.withTimes(talk.captions[0], 100, 2100)
        assertEquals("shares the time of the one shown", 1100L..2100L, full.roomAt(100))
        val n = talk.withCaption("Neu", 800, 2000); assertEquals(listOf(100L to 800L, 800L to 2000L), n.captions.take(2).map { it.from to it.to })
    }

    @Test fun cutCaptionsStayEditable() {
        // the second line is cut apart: "Zweiter" stays with b, "Satz" goes to c
        val p = talk.copy(scenes = listOf(photo("a", 2000), photo("b", 500), photo("c", 3000))).let { listOf("a", "b", "c").fold(it) { f, id -> f.pinSpeech(id, exact) } }
        assertEquals("nothing moved yet", listOf("Hallo Welt.", "Zweiter Satz"), p.captions.map { it.text })
        val m = p.copy(scenes = listOf(p.scenes[2], p.scenes[0], p.scenes[1]))
        assertEquals(listOf("Satz", "Hallo Welt.", "Zweiter"), m.captions.map { it.text })
        val e = m.withText(m.captions[2], "Dritter"); assertEquals(listOf("Satz", "Hallo Welt.", "Dritter"), e.captions.map { it.text })
    }

    @Test fun speechWithoutWordsIsOffered() {
        val g = Captions.gaps(listOf(Word("eins", 100, 900)), twoWords)
        assertEquals(1, g.size); assertTrue("$g", g[0].from in 1700..2050 && g[0].to in 2900..3000)
        val f = talk.copy(caption = Layer.captions(), cues = mapOf("v" to talk.cues["v"]!!.take(1) + Cue("o", 2000, 3000, emptyList())))
        assertEquals(listOf("Hallo Welt.", ""), f.captions.map { it.text }); assertNull(f.captionAt(2500))
        assertEquals("Doch noch", f.withText(f.captions[1], "Doch noch").captionAt(2500)?.text)
        assertEquals("typed over it", listOf("Hallo Welt.", "Neu"), f.withCaption("Neu", 2200, 3400).captions.map { it.text })
    }

    @Test fun cuttingACardKeepsItsCaptions() {
        val f = Film(scenes = listOf(clip(9000, 1000, 7000).copy(id = "a"))).withCaption("Früh", 500, 1500).withCaption("Spät", 4000, 5000)
        val c = f.cutScene("a", 4000, listOf(photo("x", 1000)))
        assertEquals(3, c.scenes.size); assertEquals(listOf(Triple("Früh", 500L, 1500L), Triple("Spät", 5000L, 6000L)), c.seen())
    }

    @Test fun newRecordingIsAlwaysHeard() {
        val f = Film(scenes = listOf(photo("a", 2000), photo("b", 2000).copy(speech = listOf(Speech("old", 0, 2000, 0))), photo("c", 2000)))
        val g = f.record("new", 3000, 0, null)
        assertEquals(listOf<Pair<Speech, String?>>(Speech("new", 0, 3000, 0) to null, Speech("old", 1000, 2000, 3000) to "b"), g.spoken())
        val h = talk.record("card", 1500, 0, "b")
        assertEquals(listOf(Speech("v", 0, 2000, 0), Speech("v", 3500, 4000, 3500)), h.speech); assertEquals(listOf(Speech("card", 0, 1500, 0)), h.scenes[1].speech)
    }

    @Test fun prototypeFourCaptionsStayReadable() {
        val o = writeFilm(talk); o.remove("cues"); o.put("words", org.json.JSONObject("""{"v":[["Hallo",100,500],["Welt.",500,900],["Zweiter",2100,2500],["Satz",2500,2900]]}"""))
        assertEquals(talk.seen(), readFilm(org.json.JSONObject(o.toString())).seen())
    }

    @Test fun namesCannotLeaveTheFolder() {
        for (bad in listOf("../../x", "/etc/hosts", "..", "a/b", "")) for (f in listOf(Film(id = bad), Film(speech = listOf(Speech(bad, 0, 900, 0))), Film(scenes = listOf(photo("a", 900).copy(layers = listOf(Layer(image = bad)))))))
            assertTrue(bad, runCatching { readFilm(org.json.JSONObject(writeFilm(f).toString())) }.isFailure)
    }

    @Test fun filmKnowsItsFiles() {
        val f = Film(speech = listOf(Speech("v.pcm", 0, 900, 0)), scenes = listOf(photo("a", 900).copy(uri = "file:///x/stop-1.mp4", frames = listOf(Frame("f.jpg")), speech = listOf(Speech("w.pcm", 0, 900, 0)), layers = listOf(Layer(image = "s.png")))))
        assertEquals(setOf("v.pcm", "w.pcm", "stop-1.mp4", "f.jpg", "s.png"), f.files())
    }

    @Test fun trimmingKeepsAPieceAndStaysInTheSource() {
        val s = clip(5000, 1000, 3000)
        assertEquals(2800L, s.withStart(4000).startMs); assertEquals(0L, s.withStart(-50).startMs)
        assertEquals(1200L, s.withEnd(0).endMs); assertEquals(5000L, s.withEnd(9000).endMs)
    }

    @Test fun effectsSurviveStoring() {
        val l = Layer(text = "100 %", leave = Enter.TOP, ease = Ease.ELASTIC, pace = 700, until = 900, sound = Sound.TICK, fx = listOf(Fx(Effect.COUNT, 0.3f), Fx(Effect.GLOW, 0.5f, 0xFF112233.toInt(), true)))
        val f = Film(look = Look.WARM, lookAmount = 0.5f, fx = listOf(Fx(Effect.VIGNETTE)), scenes = listOf(photo("a", 2000).copy(fx = listOf(Fx(Effect.FLASH)), sound = Sound.BOOM, layers = listOf(l))))
        assertEquals(f, readFilm(org.json.JSONObject(writeFilm(f).toString())))
        val t = f.asTemplate("x"); assertEquals(f.scenes[0].fx, t.scenes[0].fx); assertEquals(Sound.BOOM, t.scenes[0].sound); assertEquals(f.fx, t.fx)
    }

    @Test fun movementsBeginAndEndWhereTheyShould() {
        for (e in Ease.entries) { assertEquals(0f, e.at(0f), 0f); assertEquals(1f, e.at(1f), 0f); assertEquals("$e", 1f, e.at(0.999f), 0.02f); assertEquals("$e", 0f, e.at(0.001f), 0.05f) }
        for (e in Effect.entries) for (t in 0L..5000L step 37) for (p in listOf(0f, 1f)) listOf(Fx(e, 1f)).let { fx ->
            val s = fx.sway(t, p, WHOLE); val m = fx.margin(WHOLE)
            // a 9:16 picture that is moved must still cover the frame: its corners in the picture's own coordinates
            val a = Math.toRadians(-s.turn.toDouble()); if (e.card) for (x in listOf(-0.5, 0.5)) for (y in listOf(-0.89, 0.89)) {
                val dx = x - s.x; val dy = y - s.y; val u = (dx * Math.cos(a) - dy * Math.sin(a)) / (s.scale * m); val v = (dx * Math.sin(a) + dy * Math.cos(a)) / (s.scale * m)
                assertTrue("$e $t $u $v", Math.abs(u) <= 0.5001 && Math.abs(v) <= 0.8901)
            }
        }
    }

    @Test fun numbersCountUp() {
        assertEquals("1.250 €", "1.250 €".counted(1f)); assertEquals("0 €", "1.250 €".counted(0f)); assertEquals("625 €", "1.250 €".counted(0.5f)); assertEquals("1.125 €", "1.250 €".counted(0.9f))
        assertEquals("1,7 von 5", "3,4 von 10".counted(0.5f)); assertEquals("0,0", "3,4".counted(0f)); assertEquals("1,000,000", "2,000,000".counted(0.5f)); assertEquals("Hallo", "Hallo".counted(0.2f))
        assertTrue("7 Tage".counts()); assertFalse("Tage".counts())
    }

    /** More than three flashes a second can trigger seizures, however they come together. */
    @Test fun flashesStayHarmless() {
        val quick = List(30) { photo("$it", 100L + it * 10).copy(fx = listOf(Fx(Effect.FLASH), Fx(Effect.SHAKE))) }
        for (f in listOf(Film(scenes = quick), Film(scenes = quick, fx = listOf(Fx(Effect.FLASH, 1f))), Film(scenes = quick, mood = com.kaiec.videoapp.music.Mood.PIXEL, fx = listOf(Fx(Effect.FLASH, 1f, beat = true)))))
            run { assertTrue(f.flashes.size > 5); assertTrue(f.flashes.zipWithNext().all { (a, b) -> b.at - a.at >= 334 }) }
        for (t in 0L until 3000) assertTrue((0 until 1000 step 1).count { flicker(t + it, 1f) != flicker(t + it + 1, 1f) } <= 3)
    }

    @Test fun soundsComeWhenThingsHappen() {
        val f = Film(scenes = listOf(photo("a", 2000).copy(sound = Sound.BOOM), photo("b", 4000).copy(layers = listOf(
            Layer(text = "Hey du", enter = Enter.TYPE, at = 500, sound = Sound.KEYS), Layer(text = "12", at = 1000, sound = Sound.TICK, fx = listOf(Fx(Effect.COUNT))), Layer(text = "x", at = 9000, sound = Sound.POP)))))
        val h = f.hits(); assertEquals(listOf(0L), h.filter { it.sound == Sound.BOOM }.map { it.at })
        assertEquals(5, h.count { it.sound == Sound.KEYS }); assertEquals(2500L, h.first { it.sound == Sound.KEYS }.at)
        h.filter { it.sound == Sound.TICK }.let { t -> assertEquals(22, t.size); assertEquals(3000L + Fx(Effect.COUNT).countMs(), t.last().at) }
        assertTrue(h.none { it.sound == Sound.POP })
    }

    @Test fun soundsLeadUpAndGoOn() {
        val f = Film(sound = Sound.PROJECTOR, scenes = listOf(photo("a", 4000).copy(sound = Sound.RISER), photo("b", 3000).copy(sound = Sound.RISER, layers = listOf(Layer(text = "x", at = 500, until = 2000, sound = Sound.PROJECTOR)))))
        val h = f.hits()
        // the second one ends with the cut; before the first card there is no time for it
        assertEquals(listOf(0L, 2000L), h.filter { it.sound == Sound.RISER }.map { it.at })
        assertEquals(listOf(0L to 7000L, 4500L to 1500L), h.filter { it.sound == Sound.PROJECTOR }.map { it.at to it.ms })
        // cutting a card doesn't stop what goes on, but what marks its beginning isn't repeated
        val c = Film(scenes = listOf(photo("a", 4000).copy(sound = Sound.PROJECTOR, fx = listOf(Fx(Effect.OLDFILM), Fx(Effect.BLUR))))).cutScene("a", 2000)
        assertEquals(Sound.PROJECTOR, c.scenes[1].sound); assertEquals(listOf(Fx(Effect.OLDFILM)), c.scenes[1].fx)
    }

    @Test fun shadersKnowWhatToDo() {
        val f = Film(fx = listOf(Fx(Effect.TAPE, 0.9f), Fx(Effect.BLUR)), scenes = listOf(photo("a", 3000).copy(fx = listOf(Fx(Effect.TAPE, 0.3f), Fx(Effect.GLITCH, 1f), Fx(Effect.GLOW))), photo("b", 3000)))
        fun at(ms: Long, still: Boolean = false) = f.optics(f.sceneAt(ms), ms, still)
        assertEquals(setOf(Effect.TAPE, Effect.BLUR, Effect.GLITCH), at(0).keys); assertEquals(0.9f, at(0).getValue(Effect.TAPE).amount)
        // after the cut it is quickly sharp again, and a picture that stands still for editing is never torn
        assertTrue(Effect.BLUR !in at(1500)); assertTrue(Effect.BLUR in at(3000)); assertEquals(setOf(Effect.TAPE), at(0, true).keys)
        val torn = (0L until 3000 step 10).count { Effect.GLITCH in at(it) }; assertTrue("$torn", torn in 30..200)
        val shine = listOf(Fx(Effect.SHINE)); assertTrue(shine.optics(400, 0f).getValue(Effect.SHINE).way in 0.4f..0.6f); assertTrue(shine.optics(1500, 0f).isEmpty())
        val beat = listOf(Fx(Effect.PIXELATE, 0.5f, beat = true)); assertTrue(beat.optics(0, 1f).getValue(Effect.PIXELATE).amount > 3 * beat.optics(0, 0f).getValue(Effect.PIXELATE).amount)
    }

    @Test fun wantedPlacesKnowTheirFormat() {
        val f = Film(aspect = Aspect.TALL, scenes = listOf(
            Scene(kind = Kind.EMPTY, endMs = 2000, slot = "a"),
            Scene(kind = Kind.EMPTY, endMs = 2000, slot = "b", window = Window(width = 0.8f, height = 0.45f)),
            Scene(kind = Kind.TITLE, endMs = 2000, layers = listOf(Layer(shape = Shape.ROUNDED, ratio = 0.5f, slot = "c"), Layer(shape = Shape.ROUNDED, ratio = 2f, slot = "b"))),
        ))
        val w = f.wanted().associateBy { it.slot }
        assertEquals(9 / 16f, w.getValue("a").ratio, 0.01f)
        assertEquals(2f, w.getValue("c").ratio, 0.01f); assertTrue(w.getValue("c").still)
        // used in differently shaped places: like the film
        assertEquals(9 / 16f, w.getValue("b").ratio, 0.01f); assertFalse(w.getValue("b").still)
        assertEquals(1f, f.copy(scenes = f.scenes.take(2)).wanted()[1].ratio, 0.01f)
    }

    private val stop = Scene(id = "s", kind = Kind.STOPMOTION, fps = 8, sourceMs = 1625, endMs = 1625, frames = listOf(Frame("a"), Frame("b", 1000), Frame("c"), Frame("d"), Frame("e"), Frame("f")))

    @Test fun stopMotionIsCutBetweenPictures() {
        assertEquals(listOf(0L, 125, 1125, 1250, 1375, 1500, 1625), stop.edges)
        assertEquals(125, stop.withStart(300).startMs); assertEquals(1125, stop.withStart(900).startMs)
        assertEquals(1375, stop.withEnd(1400).endMs); assertEquals(1625, stop.withEnd(9999).endMs)
        assertEquals(1125L, stop.cutAt(1000)); assertEquals(1125L, stop.cutAt(130)); assertNull(stop.cutAt(1610)); assertEquals(1375L, stop.cutAt(1450)); assertNull(stop.copy(endMs = 125).cutAt(60))
        assertEquals(1125L, stop.copy(speed = 2f).cutAt(550))
        val f = Film(scenes = listOf(stop)).cutScene("s", 1125)
        assertEquals(listOf(listOf("a", "b"), listOf("c", "d", "e", "f")), f.scenes.map { s -> s.usedFrames.map { it.file } })
        assertEquals(1625, f.durationMs); assertEquals(stop.frames, stop.usedFrames)
        // a file that turned out a little shorter than its pictures
        assertEquals(1600, stop.copy(sourceMs = 1600, endMs = 1600).edges.last()); assertEquals(6, stop.copy(sourceMs = 1600, endMs = 1600).usedFrames.size)
        assertTrue(clip(9000, 0, 9000).edges.isEmpty()); assertEquals(4000L, clip(9000, 0, 9000).cutAt(4000))
        assertEquals(Film(scenes = listOf(stop)).scenes, readFilm(org.json.JSONObject(writeFilm(Film(scenes = listOf(stop))).toString())).scenes)
    }

    @Test fun cardsLastAsLongAsWanted() {
        assertEquals(3370, Scene(kind = Kind.PHOTO).lasting(3370).durationMs); assertEquals(45_000, Scene(kind = Kind.TITLE).lasting(45_000).durationMs)
        for (ms in listOf(400L, 1234L, 5000L, 33_330L)) clip(9000, 1000, 5000).lasting(ms).let { assertEquals(ms.toDouble(), it.durationMs.toDouble(), 2.0); assertEquals(1000, it.startMs); assertEquals(5000, it.endMs) }
        assertEquals(40_000L, clip(9000, 1000, 5000).lengths.last); assertEquals(FASTEST, clip(90_000, 0, 90_000).lasting(200).speed)
    }
}
