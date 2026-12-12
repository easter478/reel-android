package com.reel.player.data

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.setValue
import java.io.File
import java.util.concurrent.Executors

/**
 * What Reel did, for Settings › Logs: playlists, TV guide, playback, updates, phone remote, validity checks, crashes.
 * Kept on the device only (last [MAX] lines, survives restarts). Links are cut down to their server
 * and logins are never written: see [link] and [clean].
 */
object AppLog {
    enum class Level { Info, Warn, Error }
    class Entry(val time: Long, val level: Level, val area: String, val msg: String)

    private const val MAX = 600
    val entries = mutableStateListOf<Entry>()
    /** Bumped on each new problem, so a badge can show "new problems". */
    var problems by mutableIntStateOf(0); private set

    private lateinit var file: File
    private val io = Executors.newSingleThreadExecutor()
    private val main = android.os.Handler(android.os.Looper.getMainLooper())

    fun init(c: Context) {
        file = File(c.filesDir, "reel.log")
        runCatching {
            file.readLines().takeLast(MAX).mapNotNull { parse(it) }.let { entries.addAll(it) }
        }
        problems = entries.count { it.level != Level.Info }
        // a crash is written down before Android closes the app, so the next start shows what happened
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val line = format(Entry(System.currentTimeMillis(), Level.Error, "Crash", clean("${e.javaClass.simpleName}: ${e.message ?: ""} · ${e.stackTrace.take(3).joinToString(" ← ") { "${it.fileName}:${it.lineNumber}" }}")))
                file.appendText(line + "\n")
            }
            prev?.uncaughtException(t, e)
        }
    }

    fun i(area: String, msg: String) = add(Level.Info, area, msg)
    fun w(area: String, msg: String) = add(Level.Warn, area, msg)
    fun e(area: String, msg: String) = add(Level.Error, area, msg)

    private fun add(level: Level, area: String, msg: String) {
        val e = Entry(System.currentTimeMillis(), level, area, clean(msg))
        val apply = {
            entries.add(e)
            if (entries.size > MAX) entries.removeRange(0, entries.size - MAX)
            if (level != Level.Info) problems++
        }
        if (android.os.Looper.myLooper() == android.os.Looper.getMainLooper()) apply() else main.post(apply)
        if (::file.isInitialized) io.execute {
            runCatching {
                file.appendText(format(e) + "\n")
                if (file.length() > 400_000) file.writeText(file.readLines().takeLast(MAX).joinToString("\n", postfix = "\n"))
            }
        }
    }

    fun clear() {
        entries.clear(); problems = 0
        if (::file.isInitialized) io.execute { runCatching { file.writeText("") } }
    }

    /** "http://server.example:8080/…": the server only, never the path or query where logins live. */
    fun link(url: String?): String {
        if (url.isNullOrBlank()) return "(no link)"
        return runCatching {
            val u = android.net.Uri.parse(url)
            when (u.scheme) {
                null -> "a file"
                "content", "file" -> "a file on this device"
                else -> "${u.scheme}://${u.host ?: "?"}${if (u.port > 0) ":${u.port}" else ""}/…"
            }
        }.getOrDefault("(link)")
    }

    /** Any link inside a message is cut down the same way, and "username=… / password=…" are hidden. */
    fun clean(msg: String): String = msg
        .replace(Regex("""\b([a-zA-Z][a-zA-Z0-9+.-]*)://([^/\s"'?#]+)[^\s"']*""")) { m ->
            val host = m.groupValues[2].substringAfter('@')
            "${m.groupValues[1]}://$host/…"
        }
        .replace(Regex("""(?i)(user(name)?|pass(word)?|token|key)=[^&\s]+"""), "$1=•••")

    private fun format(e: Entry) = "${e.time}\t${e.level.name}\t${e.area.replace('\t', ' ')}\t${e.msg.replace('\n', ' ').replace('\t', ' ')}"
    private fun parse(line: String): Entry? {
        val p = line.split('\t', limit = 4)
        if (p.size < 4) return null
        return Entry(p[0].toLongOrNull() ?: return null, runCatching { Level.valueOf(p[1]) }.getOrDefault(Level.Info), p[2], p[3])
    }
}
