package com.kaiec.videoapp.film

import android.app.LocaleManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.icu.util.ULocale
import android.media.AudioFormat
import android.os.Build
import android.os.Bundle
import android.os.ParcelFileDescriptor
import android.speech.ModelDownloadListener
import android.speech.RecognitionListener
import android.speech.RecognitionPart
import android.speech.RecognitionService
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.annotation.RequiresApi
import com.kaiec.videoapp.music.RATE
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Android's own speech recognition, on the device only. */
object Recogniser {
    /** The language isn't on the phone yet; only some services find that out when they start. */
    class LanguageMissing(code: Int) : Exception("speech error $code")

    /** What the user can do when recognition isn't available. */
    enum class Help { OLD_ANDROID, INSTALL, ENABLE, UPDATE }
    const val SPEECH_APP = "com.google.android.tts"

    private fun services(c: Context) = c.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0).map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }

    /** Only looks at what is installed, without contacting any service. null = worth a try. */
    fun missing(c: Context): Help? {
        if (Build.VERSION.SDK_INT < 33) return Help.OLD_ANDROID
        val s = services(c)
        return if (s.any { it.packageName in LOCAL } || (s.isNotEmpty() && SpeechRecognizer.isOnDeviceRecognitionAvailable(c))) null else help(c)
    }

    /** The step that is most likely to help, also after a failed try. */
    fun help(c: Context): Help {
        if (Build.VERSION.SDK_INT < 33) return Help.OLD_ANDROID
        val app = runCatching { c.packageManager.getApplicationInfo(SPEECH_APP, 0) }.getOrNull() ?: return Help.INSTALL
        return if (!app.enabled) Help.ENABLE else Help.UPDATE
    }

    private fun intent(tag: String) = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
        .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag).putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)

    /** A recogniser for the language, which is on the phone already or has to be [load]ed first. pkg = null: Android's own choice. */
    class Engine(val r: SpeechRecognizer, val tag: String, val load: Boolean, val pkg: String?)

    /**
     * Google's dialog for loading a language. Android doesn't let the service open it from the background
     * (it then neither loads nor answers), so the app does.
     */
    fun loader(e: Engine): Intent = Intent("com.google.recognition.action.DOWNLOAD_LANGUAGE").setPackage(e.pkg).putExtra(RecognizerIntent.EXTRA_LANGUAGE, e.tag)

    /** Google's speech services; they work on the device for the languages they list as such. */
    private val LOCAL = listOf("com.google.android.as", "com.google.android.tts")

    /**
     * Looks for recognition on the device: Android's own choice first, then Google's speech services,
     * which many phones have without naming them as that choice. Other services might send the voice
     * away, so they are only noted. [open] collects what has to be destroyed at the very end (closing one
     * connection while opening the next breaks both), [notes] says what was found. Main thread only.
     */
    suspend fun engine(c: Context, wanted: String, open: MutableList<SpeechRecognizer>, notes: MutableList<String>): Engine? {
        notes += "${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})"
        val services = services(c)
        notes += "services: " + services.joinToString { it.packageName }.ifEmpty { "-" }
        notes += "$SPEECH_APP: " + (runCatching { c.packageManager.getPackageInfo(SPEECH_APP, 0) }.getOrNull()?.let { "${it.versionName}, enabled ${it.applicationInfo?.enabled}" } ?: "not installed")
        if (Build.VERSION.SDK_INT < 33) { notes += "needs API 33"; return null }
        var later: Engine? = null
        for ((name, make) in makers(c, notes)) {
            val e = try { val r = make(); open += r; support(c, r, wanted, name, notes) } catch (e: CancellationException) { throw e } catch (e: Exception) { notes += "$name: $e"; null }
            if (e != null && !e.load) return e
            if (later == null) later = e
        }
        return later
    }

    private fun makers(c: Context, notes: MutableList<String>): List<Pair<String, () -> SpeechRecognizer>> = buildList {
        val own = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(c); val services = services(c)
        notes += "on-device default: $own"
        if (own) add("default" to { SpeechRecognizer.createOnDeviceSpeechRecognizer(c) })
        for (p in LOCAL) services.find { it.packageName == p }?.let { add(p to { SpeechRecognizer.createSpeechRecognizer(c, it) }) }
    }

    /** What a service says about its languages, or an error; null = no answer at all. */
    @RequiresApi(33)
    private suspend fun ask(c: Context, r: SpeechRecognizer, tag: String): Pair<RecognitionSupport?, Int>? = withTimeoutOrNull(5000) {
        suspendCancellableCoroutine { k ->
            r.checkRecognitionSupport(intent(tag), c.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(s: RecognitionSupport) { if (k.isActive) k.resume(s to 0) }
                override fun onError(error: Int) { if (k.isActive) k.resume(null to error) }
            })
        }
    }

    /** Languages as tags. [sure] = false: a service doesn't tell what it has, so [ready] is a guess from the phone's own languages. */
    data class Languages(val ready: List<String>, val more: List<String>, val sure: Boolean)

    /** Which languages can be recognised right now, and which could be loaded. [known] have worked before. Main thread only. */
    suspend fun languages(c: Context, known: Set<String>): Languages {
        if (Build.VERSION.SDK_INT < 33) return Languages(emptyList(), emptyList(), true)
        val open = ArrayList<SpeechRecognizer>(); val notes = ArrayList<String>()
        val ready = LinkedHashSet<String>(); val more = LinkedHashSet<String>(); var sure = true; var listed = false
        val phone = c.getSystemService(LocaleManager::class.java).systemLocales.let { l -> List(l.size()) { full(l[it]) } }
        try {
            for ((name, make) in makers(c, notes)) try {
                val r = make(); open += r
                val a = ask(c, r, phone.firstOrNull() ?: "en-US")
                a?.first?.let { listed = true; ready += it.installedOnDeviceLanguages; more += it.supportedOnDeviceLanguages + it.pendingOnDeviceLanguages }
                if (a?.second == SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT) sure = false
                notes += "$name: ${a?.first?.installedOnDeviceLanguages ?: a?.second}"
            } catch (e: CancellationException) { throw e } catch (e: Exception) { notes += "$name: $e" }
        } finally { open.forEach { it.destroy() } }
        if (listed) sure = true
        if (!sure) {
            for (t in known + phone) if (ready.none { base(it) == base(t) }) ready += t
            more += GOOGLE
        }
        android.util.Log.i("VideoApp", "languages: ${notes.joinToString(" | ")} -> $ready")
        return Languages(ready.sortedBy { t -> phone.indexOfFirst { base(it) == base(t) }.let { if (it < 0) 99 else it } }, more.filter { it !in ready }, sure)
    }

    private fun base(tag: String) = tag.replace('_', '-').substringBefore('-')
    /** "de" alone isn't enough for the services: they want a region as well. */
    private fun full(l: Locale) = ULocale.addLikelySubtags(ULocale.forLocale(l)).let { if (l.country.isNotEmpty()) "${l.language}-${l.country}" else "${it.language}-${it.country}" }

    /** Offered for loading when the service itself can't list its languages; it says so when it lacks one. */
    private val GOOGLE = listOf("de-DE", "en-US", "en-GB", "es-ES", "es-US", "fr-FR", "hi-IN", "id-ID", "it-IT", "ja-JP", "ko-KR", "pl-PL", "pt-BR", "ru-RU", "th-TH", "tr-TR", "vi-VN", "cmn-Hans-CN")

    @RequiresApi(33)
    private suspend fun support(c: Context, r: SpeechRecognizer, wanted: String, name: String, notes: MutableList<String>): Engine? {
        val lang = base(wanted); val pkg = name.takeIf { it in LOCAL }
        val answer = ask(c, r, wanted); val s = answer?.first
        if (s == null) { notes += "$name: " + if (answer == null) "no answer" else "error ${answer.second}"
            // then only trying helps
            return if (answer?.second == SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT) Engine(r, wanted, false, pkg) else null
        }
        fun List<String>.pick() = find { it == wanted } ?: find { base(it) == lang }
        fun List<String>.mine() = filter { base(it) == lang }
        notes += "$name: installed ${s.installedOnDeviceLanguages.mine()}, pending ${s.pendingOnDeviceLanguages.mine()}, available ${s.supportedOnDeviceLanguages.mine()} of ${s.supportedOnDeviceLanguages.size}, online ${s.onlineLanguages.mine()}"
        s.installedOnDeviceLanguages.pick()?.let { return Engine(r, it, false, pkg) }
        return (s.supportedOnDeviceLanguages + s.pendingOnDeviceLanguages).pick()?.let { Engine(r, it, true, pkg) }
    }

    /** Asks Android to fetch the language. True = ready now, false = Android does it later in the background. */
    @RequiresApi(33)
    suspend fun download(c: Context, r: SpeechRecognizer, tag: String, onProgress: (Int) -> Unit): Boolean {
        if (Build.VERSION.SDK_INT < 34) { r.triggerModelDownload(intent(tag)); return false }
        return withTimeoutOrNull(180_000) { load34(c, r, tag, onProgress) } ?: false
    }

    @RequiresApi(34)
    private suspend fun load34(c: Context, r: SpeechRecognizer, tag: String, onProgress: (Int) -> Unit): Boolean = suspendCancellableCoroutine { k ->
        r.triggerModelDownload(intent(tag), c.mainExecutor, object : ModelDownloadListener {
            override fun onProgress(completedPercent: Int) = onProgress(completedPercent)
            override fun onSuccess() { if (k.isActive) k.resume(true) }
            override fun onScheduled() { if (k.isActive) k.resume(false) }
            override fun onError(error: Int) { if (k.isActive) k.resumeWith(Result.failure(IllegalStateException("download error $error"))) }
        })
    }

    @RequiresApi(33)
    suspend fun transcribe(r: SpeechRecognizer, pcm: ShortArray, tag: String, onProgress: (Int) -> Unit): List<Word> {
        val parts = withContext(Dispatchers.Default) { Captions.phrases(pcm) }
        val words = parts.flatMapIndexed { i, part ->
            onProgress(100 * i / parts.size)
            val a = (part.first * RATE / 1000).toInt(); val b = (part.last * RATE / 1000).toInt().coerceAtMost(pcm.size)
            val (text, times) = withTimeoutOrNull(60_000) { recognise(r, to16k(pcm, a, b), tag) } ?: error("no answer from speech recognition")
            val len = part.last - part.first
            // some recognisers leave the times out or count differently
            if (times.size > 1 && times.zipWithNext().all { (x, y) -> x.second <= y.second } && times.last().second in 1..len) times.mapIndexed { k, (w, t) ->
                val next = times.getOrNull(k + 1)?.second ?: len
                Word(w, part.first + t, part.first + max(t + 1, min(next, t + 300 + 90L * w.length)))
            } else withContext(Dispatchers.Default) { Captions.spread(text, pcm, part) }
        }
        return withContext(Dispatchers.Default) { Captions.afterPauses(words, pcm) }
    }

    /** Recognisers are made for 16 kHz; averaging keeps higher tones from folding down. */
    private fun to16k(pcm: ShortArray, a: Int, b: Int): ByteArray {
        val k = RATE / 16000.0; val n = ((b - a) / k).toInt(); val tail = 8000
        val out = ByteBuffer.allocate((n + tail) * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) {
            val x = a + (i * k).toInt(); val y = min(b, a + ((i + 1) * k).toInt() + 1)
            var s = 0; for (j in x until y) s += pcm[j]; out.putShort((s / max(1, y - x)).toShort())
        }
        return out.array()
    }

    @RequiresApi(33)
    private suspend fun recognise(r: SpeechRecognizer, audio: ByteArray, tag: String): Pair<String, List<Pair<String, Long>>> {
        val (read, write) = ParcelFileDescriptor.createPipe()
        try {
            return suspendCancellableCoroutine { k ->
                r.setRecognitionListener(object : RecognitionListener {
                    val text = StringBuilder(); val timed = ArrayList<Pair<String, Long>>(); var untimed = false
                    fun take(b: Bundle) {
                        val t = b.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty().trim(); if (t.isEmpty()) return
                        text.append(' ').append(t)
                        val parts = if (Build.VERSION.SDK_INT >= 34) b.getParcelableArrayList(SpeechRecognizer.RECOGNITION_PARTS, RecognitionPart::class.java).orEmpty()
                            .map { (it.formattedText ?: it.rawText).trim() to it.timestampMillis }.filter { it.first.isNotEmpty() } else emptyList()
                        android.util.Log.i("VideoApp", "speech: ${t.length} characters, ${parts.size} timed words, ${parts.firstOrNull()?.second}..${parts.lastOrNull()?.second} ms")
                        if (parts.isEmpty()) untimed = true else timed += parts
                    }
                    fun end() { if (k.isActive) k.resume(text.toString().trim() to if (untimed) emptyList() else timed) }
                    // the recogniser splits speech into segments of its own and hands them over one by one
                    override fun onSegmentResults(b: Bundle) = take(b)
                    override fun onEndOfSegmentedSession() = end()
                    override fun onResults(b: Bundle) { take(b); end() }
                    override fun onError(e: Int) {
                        if (!k.isActive) return
                        if (e == SpeechRecognizer.ERROR_NO_MATCH || e == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) end()
                        else k.resumeWith(Result.failure(
                            if (e == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE || e == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED) LanguageMissing(e) else IllegalStateException("speech error $e")))
                    }
                    override fun onReadyForSpeech(p: Bundle?) {}
                    override fun onBeginningOfSpeech() {}
                    override fun onRmsChanged(v: Float) {}
                    override fun onBufferReceived(b: ByteArray?) {}
                    override fun onEndOfSpeech() {}
                    override fun onPartialResults(b: Bundle?) {}
                    override fun onEvent(t: Int, b: Bundle?) {}
                })
                r.startListening(intent(tag).putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE, read)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_CHANNEL_COUNT, 1).putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_ENCODING, AudioFormat.ENCODING_PCM_16BIT)
                    .putExtra(RecognizerIntent.EXTRA_AUDIO_SOURCE_SAMPLING_RATE, 16000).putExtra(RecognizerIntent.EXTRA_SEGMENTED_SESSION, RecognizerIntent.EXTRA_AUDIO_SOURCE).putExtra(RecognizerIntent.EXTRA_ENABLE_FORMATTING, RecognizerIntent.FORMATTING_OPTIMIZE_QUALITY)
                    .apply { if (Build.VERSION.SDK_INT >= 34) putExtra(RecognizerIntent.EXTRA_REQUEST_WORD_TIMING, true) })
                // fails harmlessly when the recogniser closes its end first
                thread { runCatching { ParcelFileDescriptor.AutoCloseOutputStream(write).use { it.write(audio) } } }
            }
        } finally { runCatching { read.close() }; runCatching { write.close() } }
    }
}
