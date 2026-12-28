package com.reel.player.data

import android.net.Uri
import android.util.JsonReader
import android.util.JsonToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.io.OutputStream
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit

/**
 * Signing in to an IPTV service with a server, user name and password (the "Xtream" login most providers give out).
 * [signIn] checks the login and returns the playlist link it stands for, which [Playlists] then downloads and keeps
 * encrypted like any other link. Providers that switched that download off are read through [writeM3u] instead.
 */
object IptvLogin {
    private const val UA = "VLC/3.0.21 LibVLC/3.0.21"
    private val http by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).followRedirects(true).build() }
    private val SERVER = Regex("""^(?:(https?)://)?([^/?#@\s]+)(?:[/?#]\S*)?$""", RegexOption.IGNORE_CASE)

    /** "host:8080", "http://host:8080/" or a longer portal address → the server addresses to try, best first. */
    internal fun bases(server: String): List<String> {
        val m = SERVER.find(server.trim()) ?: return emptyList()
        if (m.groupValues[1].isEmpty() && "://" in server) return emptyList() // ftp://, rtsp://…
        val host = m.groupValues[2]
        val schemes = when {
            m.groupValues[1].isNotEmpty() -> listOf(m.groupValues[1].lowercase())
            host.endsWith(":443") -> listOf("https", "http")
            else -> listOf("http", "https")
        }
        return schemes.map { "$it://$host" }.filter { "$it/".toHttpUrlOrNull() != null }
    }

    private fun link(base: String, user: String, pass: String) =
        "$base/get.php?username=${Uri.encode(user)}&password=${Uri.encode(pass)}&type=m3u_plus&output=ts"

    /** Checks the login with the server and returns its playlist link. Failures carry a sentence to show as it is. */
    suspend fun signIn(server: String, user: String, pass: String): Result<String> = withContext(Dispatchers.IO) {
        val job = coroutineContext.job
        val u = user.trim(); val p = pass.trim()
        val r = runCatching {
            if (server.isBlank() || u.isEmpty() || p.isEmpty()) error("Fill in the server, user name and password.")
            val tries = bases(server).ifEmpty { error("That server address doesn't look right. It's usually like http://example.com:8080.") }
            var first: IOException? = null
            for (base in tries) {
                val body = try { get(Xtream.Creds(base, u, p).login(), job) } catch (e: IOException) {
                    if (!job.isActive) throw CancellationException()
                    if (first == null) first = e
                    continue
                }
                if (body.code == 401 || body.code == 403) error("The server refused this login (${body.code}). Check the user name and password.")
                refused(body.text)?.let { error(it) }
                // any other odd answer: let the playlist download decide, it has its own messages
                return@runCatching link(base, u, p)
            }
            error(when (first) {
                is java.net.UnknownHostException -> "Couldn't find this server. Check the address."
                is java.net.SocketTimeoutException -> "The server didn't answer in time. Check the address and port, or try again later."
                else -> "Couldn't connect to this server. Check the address and port."
            })
        }
        (r.exceptionOrNull() as? CancellationException)?.let { throw it }
        r.onFailure { AppLog.e("Playlist", "IPTV login failed (${bases(server).firstOrNull()?.let { b -> AppLog.link(b) } ?: "bad address"}): ${it.message}") }
        r
    }

    /** Why the account can't be used, or null when it can (or the server doesn't say). */
    private fun refused(text: String): String? {
        val u = runCatching { JSONObject(text) }.getOrNull()?.optJSONObject("user_info") ?: return null
        if (u.optInt("auth", 1) == 0) return "The server refused this login. Check the user name and password."
        val end = u.optString("exp_date").toLongOrNull()?.takeIf { it > 0 }?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it * 1000)) }
        return when (u.optString("status").lowercase()) {
            "expired" -> "This IPTV account has ended${end?.let { " ($it)" } ?: ""}. Renew it with your provider."
            "banned", "disabled" -> "The provider has switched this IPTV account off. Ask them why."
            else -> null
        }
    }

    private class Body(val code: Int, val text: String)
    private fun call(url: String, job: Job): Call =
        http.newCall(Request.Builder().url(url).header("User-Agent", UA).build()).also { c -> job.invokeOnCompletion { if (it != null) c.cancel() } }
    /** A short answer (account details); never more than 1 MB of it. */
    private fun get(url: String, job: Job): Body = call(url, job).execute().use { r ->
        val s = r.body.source(); s.request(1L shl 20)
        Body(r.code, s.buffer.readUtf8(minOf(s.buffer.size, 1L shl 20)))
    }

    /**
     * Writes the account's live channels and films to [out] as an M3U list, read from the service's own catalogue.
     * Used when the playlist download is switched off. Returns how many items were written; 0 means nothing was
     * written at all. Shows are left out: their episodes need one request per show.
     */
    fun writeM3u(c: Xtream.Creds, out: OutputStream, job: Job, progress: (String) -> Unit): Int {
        progress("Reading channels from the server…")
        val live = section(c, "get_live_categories", "get_live_streams", "live", out, job, 0) { progress("Reading ${"%,d".format(it)} channels…") }
        progress("Reading films from the server…")
        val films = section(c, "get_vod_categories", "get_vod_streams", "movie", out, job, live) { progress("Reading ${"%,d".format(it)} films…") }
        return live + films
    }

    private fun section(c: Xtream.Creds, cats: String, streams: String, path: String, out: OutputStream, job: Job, before: Int, step: (Int) -> Unit): Int {
        val names = HashMap<String, String>()
        each(c.api(cats), job) { o -> names[o["category_id"] ?: ""] = o["category_name"] ?: "" }
        var n = 0
        each(c.api(streams), job) { o ->
            val id = o["stream_id"]?.takeIf { it.isNotEmpty() } ?: return@each
            val ext = if (path == "live") "ts" else o["container_extension"]?.takeIf { it.isNotEmpty() } ?: "mp4"
            val title = (o["name"] ?: "").replace(BREAKS, " ").trim().ifEmpty { "No. $id" }
            val line = "#EXTINF:-1 tvg-id=\"${attr(o["epg_channel_id"])}\" tvg-logo=\"${attr(o["stream_icon"])}\" group-title=\"${attr(names[o["category_id"] ?: ""])}\",$title\n" +
                "${c.base}/$path/${Uri.encode(c.user)}/${Uri.encode(c.pass)}/$id.$ext\n"
            if (before + n == 0) out.write("#EXTM3U\n".toByteArray())
            out.write(line.toByteArray())
            if (++n % 2000 == 0) step(n)
        }
        return n
    }

    private val BREAKS = Regex("[\\r\\n]+")
    private fun attr(s: String?) = (s ?: "").replace('"', '\'').replace(BREAKS, " ").trim()

    /** Calls [item] with the plain fields of every object in a JSON array answer, read as it arrives (lists can be huge). */
    private fun each(url: String, job: Job, item: (Map<String, String>) -> Unit) {
        call(url, job).execute().use { r ->
            if (!r.isSuccessful) return
            val j = JsonReader(r.body.charStream()).apply { isLenient = true }
            if (runCatching { j.peek() }.getOrNull() != JsonToken.BEGIN_ARRAY) return
            j.beginArray()
            val m = HashMap<String, String>(24)
            while (j.hasNext()) {
                if (!job.isActive) throw CancellationException()
                if (j.peek() != JsonToken.BEGIN_OBJECT) { j.skipValue(); continue }
                m.clear(); j.beginObject()
                while (j.hasNext()) {
                    val k = j.nextName()
                    when (j.peek()) { JsonToken.STRING, JsonToken.NUMBER -> m[k] = j.nextString(); else -> j.skipValue() }
                }
                j.endObject(); item(m)
            }
        }
    }
}
