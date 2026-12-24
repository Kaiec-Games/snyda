package com.kaiec.videoapp

import com.kaiec.videoapp.film.*
import com.kaiec.videoapp.music.Mood
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class BackupTest {
    @get:Rule val tmp = TemporaryFolder()
    private val clips = mapOf("content://a" to ByteArray(300_000) { (it * 7).toByte() }, "content://b" to ByteArray(10) { 1 })

    private fun item(id: String = "f1", folder: String = "films"): Archive.Item {
        val dir = tmp.newFolder()
        fun file(name: String, n: Int) = File(dir, name).apply { parentFile!!.mkdirs(); writeBytes(ByteArray(n) { (it + n).toByte() }) }
        file("frames/x.jpg", 50); file("stickers/s.png", 60); file("voice/v.pcm", 70_000); file("stop-1.mp4", 80); file("frames/unused.jpg", 5)
        return Archive.Item(folder, Film(id = id, name = "Ausflug", mood = Mood.LOFI, updated = 42, speech = listOf(Speech("v.pcm", 0, 700, 40)), scenes = listOf(
            Scene(kind = Kind.VIDEO, uri = "content://a", sourceMs = 9000, endMs = 2000), Scene(kind = Kind.VIDEO, uri = "content://a", sourceMs = 9000, startMs = 2000, endMs = 5000),
            Scene(kind = Kind.PHOTO, uri = "content://b", layers = listOf(Layer(image = "s.png"))), Scene(kind = Kind.VIDEO, uri = "content://gone"),
            Scene(kind = Kind.STOPMOTION, uri = "file:///data/films/f1/stop-1.mp4", sourceMs = 500, endMs = 500, frames = listOf(Frame("x.jpg"))), Scene(kind = Kind.TITLE))), dir)
    }
    private fun pack(vararg i: Archive.Item): Pair<ByteArray, Int> {
        val o = ByteArrayOutputStream()
        val missing = Archive.write(o, i.toList(), { u -> clips[u]?.let { it.inputStream() to (if (u == "content://b") "jpg" else "mp4") } })
        return o.toByteArray() to missing
    }

    @Test fun everythingComesBack() {
        val i = item(); val (bytes, missing) = pack(i, item("t1", "templates")); assertEquals("one lost clip in each", 2, missing)
        val r = Archive.read(ByteArrayInputStream(bytes), tmp.newFolder())
        assertEquals(listOf("films", "templates"), r.items.map { it.folder }); assertEquals(2, r.expected); assertEquals(0, r.bad)
        val x = r.items[0]; val f = Archive.placed(x.film, x.dir)
        assertEquals(i.film.copy(scenes = emptyList()), f.copy(scenes = emptyList()))
        assertEquals(i.film.scenes.map { it.copy(uri = null) }, f.scenes.map { it.copy(uri = null) })
        fun bytes(n: Int) = File(f.scenes[n].uri!!.removePrefix("file://")).readBytes()
        assertArrayEquals(clips["content://a"], bytes(0)); assertArrayEquals(clips["content://b"], bytes(2)); assertEquals(80, bytes(4).size)
        assertEquals("a split clip is packed once", f.scenes[0].uri, f.scenes[1].uri); assertTrue(f.scenes[2].uri!!.endsWith(".jpg"))
        assertFalse("a lost clip stays lost", File(f.scenes[3].uri!!.removePrefix("file://")).exists()); assertNull(f.scenes[5].uri)
        for ((n, size) in listOf("frames/x.jpg" to 50, "stickers/s.png" to 60, "voice/v.pcm" to 70_000)) assertEquals(n, size, File(x.dir, n).readBytes().size)
        assertFalse(File(x.dir, "frames/unused.jpg").exists())
    }

    @Test fun aRestoredFilmCanBeBackedUpAgain() {
        val r = Archive.read(ByteArrayInputStream(pack(item()).first), tmp.newFolder()).items[0]
        val again = Archive.read(ByteArrayInputStream(pack(Archive.Item("films", Archive.placed(r.film, r.dir), r.dir)).first), tmp.newFolder()).items[0]
        assertArrayEquals(clips["content://a"], File(again.dir, again.film.scenes[0].uri!!).readBytes())
    }

    @Test fun aCutOffFileStillGivesTheCompleteFilms() {
        val one = pack(item()).first.size; val all = pack(item(), item("f2")).first
        val r = Archive.read(ByteArrayInputStream(all.copyOf(one + 20_000)), tmp.newFolder())
        assertEquals(listOf("f1"), r.items.map { it.film.id }); assertEquals(2, r.expected)
    }

    @Test fun otherFilesAreRefused() {
        for (b in listOf(ByteArray(0), "Hallo, das ist keine Sicherung".toByteArray(), zip("a.txt" to "x"), zip("snyda.json" to "x")))
            assertThrows(Archive.NoBackup::class.java) { Archive.read(ByteArrayInputStream(b), tmp.newFolder()) }
    }

    @Test fun nothingLeavesTheFolder() {
        val to = File(tmp.newFolder(), "in")
        val good = writeFilm(Film(id = "ok")).toString()
        val r = Archive.read(ByteArrayInputStream(zip("snyda.json" to """{"snyda":1,"films":2}""", "films/../../evil" to "x", "../evil" to "x", "/evil" to "x", "films/a/../../../evil" to "x", "films/a/voice/..\\evil" to "x",
            "films/a/.evil" to "x", "other/a/evil" to "x", "films/a/film.json" to good.replace("\"ok\"", "\"../x\""), "films/b/film.json" to good)), to)
        assertEquals(listOf("b"), r.items.map { it.film.id }); assertEquals(1, r.bad)
        assertTrue(to.parentFile!!.walk().none { "evil" in it.name })
        // a clip can only be a file of its own film
        val f = Archive.placed(Film(scenes = listOf(Scene(kind = Kind.VIDEO, uri = "file:///data/user/0/secret"))), File("/x/films/b"))
        assertEquals("file:///x/films/b/secret", f.scenes[0].uri)
    }

    private fun zip(vararg e: Pair<String, String>) = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> for ((n, t) in e) { z.putNextEntry(ZipEntry(n)); z.write(t.toByteArray()); z.closeEntry() } } }.toByteArray()
}
