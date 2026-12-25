package com.kaiec.videoapp.film

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import com.kaiec.videoapp.BuildConfig
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Why the app was closed lately, for the user to send if they like. Android keeps a list of that, but the place
 * in the code only for some cases, so the last crash is written down here. No names, texts or paths of films.
 */
object Report {
    private const val CRASH = "last-crash.txt"
    private const val PREVIEW = "last-preview.txt"
    private fun time(ms: Long) = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(ms))
    private fun mb(bytes: Long) = "${bytes shr 20} MB"

    /** From now on crashes are written down; what Android does about them stays the same. */
    fun watch(c: Context) {
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val r = Runtime.getRuntime()
                File(c.filesDir, CRASH).writeText("${time(System.currentTimeMillis())}  ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})  thread ${t.name}, heap ${mb(r.totalMemory() - r.freeMemory())} of ${mb(r.maxMemory())}\n" + trace(e))
            }
            before?.uncaughtException(t, e)
        }
    }

    /** Trouble in the preview, the latest 20 times. */
    fun note(c: Context, what: String) = runCatching {
        val f = File(c.filesDir, PREVIEW)
        f.writeText((f.takeIf { it.exists() }?.readLines().orEmpty().takeLast(19) + "${time(System.currentTimeMillis())}  ${BuildConfig.VERSION_CODE}  ${what.replace('\n', ' ')}").joinToString("\n"))
    }

    /** The messages are left out, apart from memory: they may name files. */
    internal fun trace(e: Throwable): String = generateSequence(e) { it.cause }.take(5).joinToString("\ncaused by ") { x ->
        x.javaClass.name + (if (x is OutOfMemoryError) ": ${x.message}" else "") + x.stackTrace.take(25).joinToString("") { "\n    at $it" }
    }

    fun text(c: Context): String = buildString {
        val am = c.getSystemService(ActivityManager::class.java); val memory = ActivityManager.MemoryInfo().also(am::getMemoryInfo)
        appendLine("Snyda ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}), ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
        appendLine("memory: ${mb(memory.totalMem)}, free ${mb(memory.availMem)}, for this app ${am.memoryClass} MB; storage free ${mb(c.filesDir.usableSpace)}")
        appendLine("\nFilms")
        for (f in Films.all.value) appendLine("- ${f.scenes.size} cards (${f.scenes.groupingBy { it.kind }.eachCount().entries.joinToString { "${it.value} ${it.key}" }}), ${f.durationMs / 1000} s, ${f.aspect}, music ${f.mood ?: "none"}, ${f.scenes.sumOf { it.layers.size }} layers, ${f.scenes.sumOf { it.fx.size } + f.fx.size} effects")
        appendLine("\nClosed")
        if (Build.VERSION.SDK_INT >= 30) for (x in am.getHistoricalProcessExitReasons(null, 0, 12)) {
            appendLine("- ${time(x.timestamp)}  ${reason(x.reason)}, status ${x.status}, ${if (x.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND) "in use" else "in the background"}, ${x.pss / 1024} MB, ${x.rss / 1024} MB resident")
            // where the app hung; other traces aren't text
            if (x.reason == ApplicationExitInfo.REASON_ANR) runCatching { x.traceInputStream?.bufferedReader()?.useLines { l -> l.dropWhile { !it.startsWith("\"main\"") }.takeWhile { it.isNotBlank() }.take(40).forEach { appendLine("    $it") } } }
        }
        File(c.filesDir, PREVIEW).takeIf { it.exists() }?.let { appendLine("\nPreview"); appendLine(it.readText()) }
        File(c.filesDir, CRASH).takeIf { it.exists() }?.let { appendLine("\nLast crash"); appendLine(it.readText()) }
    }

    private fun reason(r: Int) = listOf("unknown", "closed itself", "signal", "LOW MEMORY", "CRASH", "NATIVE CRASH", "NOT RESPONDING", "failed to start", "permission changed", "TOO MUCH IN USE", "closed by the user", "user stopped", "dependency died", "other", "frozen", "package changed", "updated").getOrElse(r) { "$r" }
}
