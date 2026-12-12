package com.reel.player.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * Settings › Check playlists, and "Check validity" on a playlist: is the IPTV account still active, when does it end,
 * does the link answer, do a few channels actually send video, and how much of the TV guide is there.
 * Every result is also written to [AppLog].
 */
object Validity {
    enum class Status { Ok, Warn, Bad, Info }
    class Line(val label: String, val value: String, val status: Status)
    class Report(val playlist: String, val lines: List<Line>) {
        val worst: Status get() = when {
            lines.any { it.status == Status.Bad } -> Status.Bad
            lines.any { it.status == Status.Warn } -> Status.Warn
            else -> Status.Ok
        }
    }

    private const val UA = "VLC/3.0.21 LibVLC/3.0.21"
    private val http by lazy { OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).followRedirects(true).build() }
    private val day = DateFormat.getDateInstance(DateFormat.MEDIUM)

    /** Checks one playlist. [onStep] says what it's doing ("Testing channel 2 of 5…"). */
    suspend fun check(p: SavedPlaylist, onStep: (String) -> Unit = {}): Report = withContext(Dispatchers.IO) {
        val out = ArrayList<Line>()
        // the list itself
        onStep("Reading the playlist…")
        val d = Playlists.data(p)
        if (d == null) out += Line("Playlist", "Reel's saved copy can't be read. Update or add it again.", Status.Bad)
        else out += Line("Playlist", "${d.size} items · updated ${ago(p.updated)}", if (System.currentTimeMillis() - p.updated > 7 * 86_400_000L && p.isUrl) Status.Warn else Status.Ok)

        // the IPTV account (Xtream-style servers report status and expiry)
        val creds = (if (p.isUrl) Xtream.creds(p.source) else null)
            ?: d?.let { dd -> (0 until minOf(dd.size, 50)).firstNotNullOfOrNull { Xtream.creds(dd.url(it)) } }
        if (creds != null) {
            onStep("Asking the IPTV server about the account…")
            out += account(creds)
        } else if (p.isUrl) {
            onStep("Checking the playlist link…")
            out += reach(p.source)
        }

        // a few channels: do they really send something?
        if (d != null) {
            val live = (0 until d.size).filter { d.kindId(it) == PlKind.Live.ordinal }
            val sample = (if (live.isNotEmpty()) live else (0 until d.size).toList()).let { all ->
                if (all.size <= 5) all else listOf(0, all.size / 4, all.size / 2, 3 * all.size / 4, all.size - 1).map { all[it] }.distinct()
            }
            if (sample.isNotEmpty()) {
                com.reel.player.player.Preview.let { pv -> withContext(Dispatchers.Main) { runCatching { pv.stop() } } } // one connection at a time
                var ok = 0; val fails = ArrayList<String>()
                sample.forEachIndexed { n, i ->
                    onStep("Testing ${if (live.isNotEmpty()) "channel" else "item"} ${n + 1} of ${sample.size}…")
                    val why = probe(d.url(i))
                    if (why == null) ok++ else fails += "${d.title(i)}: $why"
                }
                out += Line(if (live.isNotEmpty()) "Channels tested" else "Items tested", "$ok of ${sample.size} answered" +
                    (if (fails.isEmpty()) "" else "\n" + fails.joinToString("\n")),
                    when { ok == sample.size -> Status.Ok; ok == 0 -> Status.Bad; else -> Status.Warn })
            }
            // TV guide
            if (live.isNotEmpty()) {
                onStep("Checking the TV guide…")
                runCatching { Epg.ensure(p, d) }
                val now = System.currentTimeMillis()
                val withGuide = live.count { Epg.nowNext(p.id, Epg.key(d, it), now).first != null }
                out += Line("TV guide", if (withGuide == 0) "No programme information for these channels" else "$withGuide of ${live.size} channels have programme information",
                    when { withGuide == 0 -> Status.Warn; else -> Status.Ok })
            }
        }
        Report(p.name, out).also { r -> log(r) }
    }

    private fun account(c: Xtream.Creds): List<Line> {
        val url = "${c.base}/player_api.php?username=${enc(c.user)}&password=${enc(c.pass)}"
        val body = runCatching {
            http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
                if (!r.isSuccessful) return listOf(Line("IPTV account", "The server answered ${r.code}${hint(r.code)}", Status.Bad))
                r.body.string()
            }
        }.getOrElse { return listOf(Line("IPTV account", "The server didn't answer (${it.message ?: it.javaClass.simpleName})", Status.Bad)) }
        val j = runCatching { JSONObject(body) }.getOrNull()
        val u = j?.optJSONObject("user_info") ?: return listOf(Line("IPTV account", "The server answered, but not with account details", Status.Warn))
        if (u.optInt("auth", 1) == 0) return listOf(Line("IPTV account", "The server refused the user name or password", Status.Bad))
        val out = ArrayList<Line>()
        val status = u.optString("status").ifEmpty { "Unknown" }
        out += Line("Account status", status, if (status.equals("Active", true)) Status.Ok else Status.Bad)
        val exp = u.optString("exp_date").toLongOrNull()
        if (exp == null || exp == 0L) out += Line("Expires", "Never (no end date)", Status.Ok)
        else {
            val ms = exp * 1000; val days = ((ms - System.currentTimeMillis()) / 86_400_000L)
            out += Line("Expires", day.format(Date(ms)) + when { days < 0 -> " · ended ${-days} days ago"; days == 0L -> " · today"; else -> " · in $days days" },
                when { days < 0 -> Status.Bad; days < 7 -> Status.Warn; else -> Status.Ok })
        }
        val max = u.optString("max_connections").toIntOrNull(); val act = u.optString("active_cons").toIntOrNull()
        if (max != null) out += Line("Connections", "${act ?: 0} in use of $max allowed", if (act != null && act >= max) Status.Warn else Status.Ok)
        if (u.optString("is_trial") == "1") out += Line("Trial", "This is a trial account", Status.Warn)
        return out
    }

    private fun reach(url: String): Line = runCatching {
        http.newCall(Request.Builder().url(url).header("User-Agent", UA).header("Range", "bytes=0-4095").build()).execute().use { r ->
            if (!r.isSuccessful) return Line("Playlist link", "The server answered ${r.code}${hint(r.code)}", Status.Bad)
            val head = r.body.source().let { s -> s.request(16); s.buffer.snapshot().utf8().take(16) }
            if (head.trimStart('﻿', ' ', '\n', '\r').startsWith("#EXTM3U")) Line("Playlist link", "Answers with a playlist", Status.Ok)
            else Line("Playlist link", "Answers, but not with an M3U playlist", Status.Warn)
        }
    }.getOrElse { Line("Playlist link", "Didn't answer (${it.message ?: it.javaClass.simpleName})", Status.Bad) }

    /** Null when the stream sends data; otherwise a short reason. */
    private fun probe(url: String): String? {
        if (!url.startsWith("http", true)) return null // rtsp/udp/files: not tested here
        return runCatching {
            http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
                if (!r.isSuccessful) return "server answered ${r.code}${hint(r.code)}"
                val s = r.body.source()
                if (!s.request(1024)) "no video data" else null
            }
        }.getOrElse { if (it is java.net.SocketTimeoutException) "no answer in time" else (it.message ?: it.javaClass.simpleName) }
    }

    /**
     * Why an http(s) stream didn't open, asked straight from its server: (short line for the mini player, full sentence
     * for the player). Null when the server answers normally (then the cause is the video itself) or for other links.
     */
    fun refusal(url: String): Pair<String, String>? {
        if (!url.startsWith("http", true)) return null
        return runCatching {
            http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).execute().use { r ->
                val c = r.code
                when {
                    r.isSuccessful -> null
                    c == 401 || c == 403 -> "Refused by the server ($c)" to "The IPTV server refused this channel (HTTP $c). Usually the subscription has ended, " +
                        "the login was refused, or another device is using the account's only connection. Settings › Problems › Check playlists shows which."
                    c == 404 || c == 410 -> "Channel not found ($c)" to "The server says this channel doesn't exist any more (HTTP $c). Update the playlist from its link."
                    c == 429 || c == 458 || c == 509 -> "Too many connections ($c)" to "The IPTV server says too many devices are watching on this account (HTTP $c). Stop it on the other device and try again."
                    c in 500..599 -> "Server problem ($c)" to "The IPTV server has a problem right now (HTTP $c). Try again later."
                    else -> "Server answered $c" to "The server answered HTTP $c instead of the video."
                }
            }
        }.getOrElse {
            val why = if (it is java.net.SocketTimeoutException) "it didn't answer in time" else (it.message ?: it.javaClass.simpleName)
            "No answer from the server" to "Reel couldn't reach the server for this channel: $why. The channel, the server or the internet connection may be down."
        }
    }

    private fun hint(code: Int) = when (code) {
        401, 403 -> " (login refused, account ended, or too many connections)"
        404 -> " (not found)"
        458, 509 -> " (too many connections)"
        in 500..599 -> " (server problem)"
        else -> ""
    }

    private fun log(r: Report) {
        val summary = r.lines.joinToString(" · ") { "${it.label}: ${it.value.substringBefore('\n')}" }
        when (r.worst) {
            Status.Bad -> AppLog.e("Validity", "\"${r.playlist}\" has problems. $summary")
            Status.Warn -> AppLog.w("Validity", "\"${r.playlist}\" works with warnings. $summary")
            else -> AppLog.i("Validity", "\"${r.playlist}\" is working. $summary")
        }
        r.lines.flatMap { l -> l.value.split('\n').drop(1) }.forEach { AppLog.w("Validity", "\"${r.playlist}\" · $it") }
    }

    private fun ago(t: Long): String {
        val m = (System.currentTimeMillis() - t) / 60_000
        return when { m < 2 -> "just now"; m < 60 -> "$m min ago"; m < 48 * 60 -> "${m / 60} h ago"; else -> "${m / 1440} days ago" }
    }
    private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
}
