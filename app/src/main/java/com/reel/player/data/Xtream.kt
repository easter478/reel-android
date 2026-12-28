package com.reel.player.data

import android.util.JsonReader
import android.util.JsonToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Details from IPTV services that use the common "Xtream" layout (links like http://host/movie/user/pass/123.mkv):
 * plot, cast, rating, genre, posters for movies and shows, and episode titles. The login comes from the item's own
 * link and is only used in memory for these requests; nothing with the login in it is written down.
 */
object Xtream {
    data class Creds(val base: String, val user: String, val pass: String) {
        fun api(action: String, vararg params: Pair<String, String>) =
            "$base/player_api.php?username=${enc(user)}&password=${enc(pass)}&action=$action" + params.joinToString("") { "&${it.first}=${enc(it.second)}" }
        fun login() = "$base/player_api.php?username=${enc(user)}&password=${enc(pass)}"
        fun xmltv() = "$base/xmltv.php?username=${enc(user)}&password=${enc(pass)}"
        private fun enc(s: String) = java.net.URLEncoder.encode(s, "UTF-8")
    }

    data class Info(
        val title: String = "", val plot: String = "", val cast: String = "", val director: String = "", val genre: String = "",
        val rating: String = "", val year: String = "", val runtime: String = "", val poster: String = "", val backdrop: String = "",
    ) {
        val empty get() = plot.isEmpty() && cast.isEmpty() && genre.isEmpty() && rating.isEmpty()
        /** "2023 · ★ 7.4 · Action, Drama · 2 h 05 min" */
        fun meta() = listOf(year, rating.takeIf { it.isNotEmpty() && it != "0" }?.let { "★ $it" } ?: "", genre, runtime).filter { it.isNotEmpty() }.joinToString(" · ")
    }

    data class Episode(val title: String, val plot: String, val runtime: String, val image: String)
    data class Series(val info: Info, val episodes: Map<String, Episode>)

    private val LINK = Regex("""^(https?://[^/]+)/(?:live|movie|movies|series)/([^/]+)/([^/]+)/(\d+)(?:\.\w+)?(?:\?.*)?$""")
    private val GET_PHP = Regex("""^(https?://[^/?]+)/(?:get|player_api)\.php\?(.*)$""")

    /** Login and server from an item link, or null when the link isn't in the Xtream layout. */
    fun creds(url: String): Creds? {
        LINK.find(url)?.let { m -> return Creds(m.groupValues[1], android.net.Uri.decode(m.groupValues[2]), android.net.Uri.decode(m.groupValues[3])) }
        GET_PHP.find(url)?.let { m ->
            val q = m.groupValues[2].split('&').associate { it.substringBefore('=') to android.net.Uri.decode(it.substringAfter('=', "")) }
            val u = q["username"]; val p = q["password"]
            if (!u.isNullOrEmpty() && !p.isNullOrEmpty()) return Creds(m.groupValues[1], u, p)
        }
        return null
    }

    /** The stream / episode number at the end of an Xtream link. */
    fun streamId(url: String): String? = LINK.find(url)?.groupValues?.get(4)

    private val http by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followRedirects(true).build() }
    private fun get(url: String): String? = runCatching {
        http.newCall(Request.Builder().url(url).header("User-Agent", "VLC/3.0.21 LibVLC/3.0.21").build()).execute().use { r ->
            if (r.isSuccessful) r.body.string() else null
        }
    }.getOrNull()

    private val vodCache = object : LinkedHashMap<String, Info>(64, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Info>?) = size > 300 }
    /** Episode details by episode stream id, filled when a show's details are fetched. */
    private val episodeCache = HashMap<String, Episode>()
    private val seriesCache = object : LinkedHashMap<String, Series>(16, .75f, true) { override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Series>?) = size > 40 }

    fun cachedVod(url: String): Info? = streamId(url)?.let { synchronized(vodCache) { vodCache[it] } }
    fun cachedEpisode(url: String): Episode? = streamId(url)?.let { synchronized(episodeCache) { episodeCache[it] } }

    suspend fun vodInfo(url: String): Info? = withContext(Dispatchers.IO) {
        val c = creds(url) ?: return@withContext null
        val id = streamId(url) ?: return@withContext null
        synchronized(vodCache) { vodCache[id] }?.let { return@withContext it }
        val body = get(c.api("get_vod_info", "vod_id" to id)) ?: return@withContext null
        runCatching {
            val o = JSONObject(body)
            val i = o.optJSONObject("info") ?: JSONObject()
            val md = o.optJSONObject("movie_data") ?: JSONObject()
            info(i, md.optString("name")).also { synchronized(vodCache) { vodCache[id] = it } }
        }.getOrNull()
    }

    private fun s(o: JSONObject, vararg keys: String): String {
        for (k in keys) { val v = o.opt(k); if (v != null && v != JSONObject.NULL) { val t = v.toString().trim(); if (t.isNotEmpty() && t != "null") return t } }
        return ""
    }

    private fun info(i: JSONObject, name: String): Info {
        val secs = i.optLong("duration_secs", 0L).takeIf { it > 0 } ?: i.optLong("episode_run_time", 0L).let { it * 60 }
        val runtime = when {
            secs >= 3600 -> "${secs / 3600} h ${"%02d".format(secs % 3600 / 60)} min"
            secs > 0 -> "${secs / 60} min"
            else -> s(i, "duration").takeIf { it.isNotEmpty() && it != "00:00:00" } ?: ""
        }
        val date = s(i, "releasedate", "releaseDate", "release_date")
        val back = i.optJSONArray("backdrop_path")?.let { a -> (0 until a.length()).map { a.optString(it) }.firstOrNull { it.startsWith("http") } }
            ?: s(i, "backdrop_path").takeIf { it.startsWith("http") } ?: ""
        val rating = s(i, "rating", "rating_5based").let { r -> r.toDoubleOrNull()?.let { if (it <= 0) "" else "%.1f".format(it) } ?: r }
        return Info(
            title = s(i, "name", "o_name").ifEmpty { name },
            plot = s(i, "plot", "description"), cast = s(i, "cast", "actors"), director = s(i, "director"), genre = s(i, "genre"),
            rating = rating, year = date.take(4).takeIf { y -> y.length == 4 && y.all { it.isDigit() } } ?: "",
            runtime = runtime, poster = s(i, "movie_image", "cover", "cover_big"), backdrop = back,
        )
    }

    // ── shows ──

    private val indexLock = Mutex()
    /** Normalised show name → series id, per server + login (read once a day from get_series, saved without the login). */
    private val indexes = HashMap<String, Map<String, String>>()
    private lateinit var cacheDir: File
    fun init(c: android.content.Context) { cacheDir = File(c.cacheDir, "xtream").apply { mkdirs() } }

    internal fun norm(name: String): String {
        var s = name.lowercase()
        s = s.replace(Regex("""\((19|20)\d\d\)|\[(19|20)\d\d]"""), " ")
        return s.filter { it.isLetterOrDigit() }
    }
    /** Without a leading "EN - ", "UK |", "[DE]" style prefix. */
    private fun bare(name: String): String {
        val r = Classify.region(name)
        if (r.isEmpty()) return name
        val k = name.indexOf(r); val rest = name.substring(k + r.length).trimStart(' ', '|', ']', ')', ':', '-')
        return rest.ifEmpty { name }
    }

    private suspend fun index(c: Creds, playlist: String): Map<String, String>? = indexLock.withLock {
        val key = playlist
        indexes[key]?.let { return it }
        val f = File(cacheDir, "series-${playlist}.idx")
        if (f.exists() && System.currentTimeMillis() - f.lastModified() < 24 * 3600_000L) {
            val m = HashMap<String, String>()
            f.forEachLine { l -> val t = l.indexOf('\t'); if (t > 0) m[l.substring(0, t)] = l.substring(t + 1) }
            indexes[key] = m; return m
        }
        val m = withContext(Dispatchers.IO) {
            runCatching {
                http.newCall(Request.Builder().url(c.api("get_series")).header("User-Agent", "VLC/3.0.21 LibVLC/3.0.21").build()).execute().use { r ->
                    if (!r.isSuccessful) return@use null
                    val out = HashMap<String, String>()
                    JsonReader(r.body.charStream()).use { j ->
                        if (j.peek() != JsonToken.BEGIN_ARRAY) return@use null
                        j.beginArray()
                        while (j.hasNext()) {
                            var name = ""; var id = ""
                            j.beginObject()
                            while (j.hasNext()) {
                                when (j.nextName()) {
                                    "name" -> name = if (j.peek() == JsonToken.NULL) { j.nextNull(); "" } else j.nextString()
                                    "series_id" -> id = if (j.peek() == JsonToken.NULL) { j.nextNull(); "" } else j.nextString()
                                    else -> j.skipValue()
                                }
                            }
                            j.endObject()
                            if (name.isNotEmpty() && id.isNotEmpty()) { out.putIfAbsent(norm(name), id); out.putIfAbsent(norm(bare(name)), id) }
                        }
                        j.endArray()
                    }
                    out
                }
            }.getOrNull()
        } ?: return null
        runCatching { f.bufferedWriter().use { w -> m.forEach { (k, v) -> w.write(k); w.write('\t'.code); w.write(v); w.write('\n'.code) } } }
        indexes[key] = m
        m
    }

    /** A show's details and episode titles. [episodeUrl] is any episode's link (it carries the server and login). */
    suspend fun series(playlist: String, show: String, episodeUrl: String): Series? {
        val c = creds(episodeUrl) ?: return null
        val cacheKey = "$playlist|$show"
        synchronized(seriesCache) { seriesCache[cacheKey] }?.let { return it }
        val idx = index(c, playlist) ?: return null
        val id = idx[norm(show)] ?: idx[norm(bare(show))] ?: return null
        val body = withContext(Dispatchers.IO) { get(c.api("get_series_info", "series_id" to id)) } ?: return null
        return runCatching {
            val o = JSONObject(body)
            val info = info(o.optJSONObject("info") ?: JSONObject(), show)
            val eps = HashMap<String, Episode>()
            val e = o.opt("episodes")
            val seasons: List<JSONArray> = when (e) {
                is JSONObject -> e.keys().asSequence().mapNotNull { e.optJSONArray(it) }.toList()
                is JSONArray -> (0 until e.length()).mapNotNull { e.optJSONArray(it) }
                else -> emptyList()
            }
            for (a in seasons) for (k in 0 until a.length()) {
                val ep = a.optJSONObject(k) ?: continue
                val ei = ep.optJSONObject("info") ?: JSONObject()
                val secs = ei.optLong("duration_secs", 0L)
                eps[s(ep, "id")] = Episode(
                    cleanTitle(s(ep, "title"), show), s(ei, "plot"),
                    if (secs > 0) "${secs / 60} min" else s(ei, "duration").takeIf { it.isNotEmpty() && it != "00:00:00" } ?: "",
                    s(ei, "movie_image", "cover_big"),
                )
            }
            synchronized(episodeCache) { if (episodeCache.size > 4000) episodeCache.clear(); episodeCache.putAll(eps) }
            Series(info, eps).also { synchronized(seriesCache) { seriesCache[cacheKey] = it } }
        }.getOrNull()
    }

    private val SE = Regex("""(?i)^S\d{1,3}\s*[._-]?\s*E\d{1,4}\b""")
    /** "EN - Toon Town - S01E03 - Lost in the Woods" → "Lost in the Woods"; "" when nothing but the show and number. */
    private fun cleanTitle(title: String, show: String): String {
        var t = title.trim()
        for (prefix in listOf(show, bare(show))) if (prefix.isNotEmpty() && t.startsWith(prefix, ignoreCase = true)) { t = t.substring(prefix.length); break }
        t = t.trimStart(' ', '-', '|', ':', '.', '_')
        SE.find(t)?.let { t = t.substring(it.range.last + 1).trimStart(' ', '-', '|', ':', '.', '_') }
        return t
    }

    fun forget(playlist: String) { File(cacheDir, "series-${playlist}.idx").delete(); synchronized(indexes) { indexes.remove(playlist) } }
}
