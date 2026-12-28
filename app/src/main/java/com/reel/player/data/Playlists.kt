package com.reel.player.data

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec

/** One playable line of an M3U playlist. [opts] are libVLC media options (user agent, referrer). */
data class M3uEntry(
    val title: String,
    val url: String,
    val logo: String = "",
    val group: String = "",
    val duration: Long = -1,
    val opts: List<String> = emptyList(),
)

/** M3U / M3U8 / extended IPTV playlist parser. Works line by line, so lists of any size stream through it. */
object M3u {
    /** True when the text is an HLS media or master playlist (a single stream), not a list of items. */
    fun isHls(text: String) = text.contains("#EXT-X-TARGETDURATION") || text.contains("#EXT-X-STREAM-INF") ||
        text.contains("#EXT-X-MEDIA-SEQUENCE") || text.contains("#EXT-X-MAP")

    fun parse(text: String, base: String?): List<M3uEntry> {
        val out = ArrayList<M3uEntry>()
        parseLines(text.lineSequence(), base, {}) { t, u, l, g, d, o, _ -> out += M3uEntry(t, u, l, g, d, o) }
        return out
    }

    /**
     * Calls [sink] with (title, url, logo, group, durationMs, opts, tvgId) for every item, and [header] with the
     * TV guide link from the #EXTM3U line (url-tvg / x-tvg-url) if there is one.
     */
    inline fun parseLines(lines: Sequence<String>, base: String?, header: (String) -> Unit, sink: (String, String, String, String, Long, List<String>, String) -> Unit) {
        var title = ""; var logo = ""; var group = ""; var dur = -1L; var grp = ""; var tvg = ""
        var opts: ArrayList<String>? = null
        val a = HashMap<String, String>(8)
        for (raw in lines) {
            val line = raw.trim().trimStart('﻿')
            if (line.isEmpty()) continue
            if (line[0] == '#') {
                when {
                    line.startsWith("#EXTM3U", ignoreCase = true) -> {
                        attrs(line, a)
                        (a["url-tvg"] ?: a["x-tvg-url"] ?: a["tvg-url"])?.split(',')?.map { it.trim() }?.firstOrNull { it.startsWith("http") }?.let(header)
                    }
                    line.startsWith("#EXTINF", ignoreCase = true) -> {
                        val body = line.substringAfter(':', "")
                        val comma = commaOutsideQuotes(body)
                        val head = if (comma >= 0) body.substring(0, comma) else body
                        title = if (comma >= 0) body.substring(comma + 1).trim() else ""
                        dur = head.trim().substringBefore(' ').toDoubleOrNull()?.takeIf { it > 0 }?.let { (it * 1000).toLong() } ?: -1L
                        attrs(head, a)
                        logo = a["tvg-logo"] ?: a["logo"] ?: ""
                        group = a["group-title"] ?: a["tvg-group"] ?: a["group"] ?: a["category"] ?: ""
                        if (title.isEmpty()) title = a["tvg-name"] ?: ""
                        tvg = a["tvg-id"] ?: ""
                    }
                    line.startsWith("#EXTGRP:", ignoreCase = true) -> grp = line.substringAfter(':').trim()
                    line.startsWith("#EXTVLCOPT:", ignoreCase = true) -> {
                        val o = line.substringAfter(':').trim()
                        if (o.isNotEmpty()) (opts ?: ArrayList<String>().also { opts = it }) += ":$o"
                    }
                }
                continue
            }
            var url = line
            var extra: List<String> = opts ?: emptyList()
            // Kodi style "url|User-Agent=x&Referer=y"
            val bar = url.indexOf('|')
            if (bar > 0) {
                val more = ArrayList(extra)
                url.substring(bar + 1).split('&').forEach { kv ->
                    val k = kv.substringBefore('=').trim().lowercase(); val v = Uri.decode(kv.substringAfter('=', "")).trim()
                    when (k) { "user-agent" -> more += ":http-user-agent=$v"; "referer", "referrer" -> more += ":http-referrer=$v" }
                }
                extra = more; url = url.substring(0, bar)
            }
            url = resolve(url, base)
            val name = title.ifEmpty { Uri.decode(url.substringAfterLast('/').substringBefore('?')).ifEmpty { url } }
            sink(name, url, logo, group.ifEmpty { grp }, dur, extra, tvg)
            title = ""; logo = ""; group = ""; dur = -1; opts = null; tvg = ""
        }
    }

    /** key="value" pairs of an #EXTINF head, keys lower-cased. Hand-rolled: it runs once per item on huge lists. */
    fun attrs(h: String, out: HashMap<String, String>) {
        out.clear()
        var i = 0
        while (true) {
            val eq = h.indexOf("=\"", i); if (eq < 0) break
            var k = eq - 1
            while (k >= 0 && !h[k].isWhitespace() && h[k] != '"') k--
            val end = h.indexOf('"', eq + 2); if (end < 0) break
            if (eq - k > 1) out[h.substring(k + 1, eq).lowercase()] = h.substring(eq + 2, end)
            i = end + 1
        }
    }

    fun commaOutsideQuotes(s: String): Int {
        var q = false
        for (i in s.indices) { val c = s[i]; if (c == '"') q = !q else if (c == ',' && !q) return i }
        return -1
    }

    fun resolve(url: String, base: String?): String {
        if (base == null || url.contains("://")) return url
        return runCatching { java.net.URI(base).resolve(url.replace(" ", "%20")).toString() }.getOrDefault(url)
    }
}

/** Strings that share long beginnings (stream links, logo links): the part up to the last '/' is stored once. */
private class SplitPool {
    private val index = HashMap<String, Int>()
    private val prefixes = ArrayList<String>()
    private var pre = IntArray(1024)
    private val suf = ArrayList<String>(1024)
    val size get() = suf.size

    fun add(s: String) {
        val cut = s.lastIndexOf('/') + 1
        val p = if (cut > 0) s.substring(0, cut) else ""
        val id = index.getOrPut(p) { prefixes.add(p); prefixes.size - 1 }
        if (suf.size == pre.size) pre = pre.copyOf(pre.size * 2)
        pre[suf.size] = id
        suf.add(if (cut > 0) s.substring(cut) else s)
    }

    operator fun get(i: Int): String = prefixes[pre[i]] + suf[i]
    fun trim() { pre = pre.copyOf(suf.size); suf.trimToSize(); index.clear() }
}

private class IntList(cap: Int = 1024) {
    var a = IntArray(cap); var size = 0
    fun add(v: Int) { if (size == a.size) a = a.copyOf(size * 2); a[size++] = v }
    operator fun get(i: Int) = a[i]
    fun trim() { a = a.copyOf(size) }
}

/** What an item is, guessed from its link, group and title (IPTV lists mix all three). */
enum class PlKind(val label: String) { Live("Live TV"), Movie("Movies"), Series("Series"), Adult("Adult 18+") }

/** Quality tag found in a title. */
enum class PlQuality(val label: String) { SD("SD"), HD("HD"), FHD("FHD"), UHD("4K") }

/** One show inside a Series category: its episodes as item indexes, sorted by season and episode. */
class PlShow(val name: String, val items: IntArray, val season: IntArray, val episode: IntArray, val logoItem: Int) {
    val seasons: List<Int> get() = season.distinct().sorted()
}

/**
 * A parsed playlist kept compact in memory, so lists with hundreds of thousands of channels fit:
 * groups, regions, option sets and link/logo prefixes are stored once; each [M3uEntry] is built only when shown or played.
 * Per item it also keeps a kind (live/movie/series), a quality tag and a year, for the category screens and filters.
 */
class PlaylistData private constructor(
    private val titles: ArrayList<String>,
    private val urls: SplitPool,
    private val logos: SplitPool,
    private val hasLogo: java.util.BitSet,
    private val groupOf: IntList,
    val groupNames: List<String>,
    private val durs: IntList,
    private val optOf: IntList,
    private val optSets: List<List<String>>,
    private val kinds: ByteArray,
    private val quals: ByteArray,
    private val years: ShortArray,
    private val regionOf: IntList,
    val regionNames: List<String>,
    /** tvg-id of live channels that have one. */
    private val tvgIds: HashMap<Int, String>,
    /** TV guide (XMLTV) link from the playlist header, or "". */
    val epgUrl: String,
) {
    val size get() = titles.size
    fun title(i: Int) = titles[i]
    fun group(i: Int) = groupNames[groupOf[i]]
    fun groupId(i: Int) = groupOf[i]
    fun kind(i: Int) = PlKind.entries[kinds[i].toInt()]
    fun kindId(i: Int) = kinds[i].toInt()
    fun quality(i: Int): PlQuality? = quals[i].toInt().let { if (it < 0) null else PlQuality.entries[it] }
    fun year(i: Int) = years[i].toInt()
    fun regionId(i: Int) = regionOf[i]
    fun logo(i: Int) = if (hasLogo[i]) logos[logoSlot[i]] else ""
    fun url(i: Int) = urls[i]
    fun tvgId(i: Int) = tvgIds[i] ?: ""
    /** First live channel link, for working out the provider's TV guide address. */
    fun firstOf(kind: PlKind): Int { for (i in 0 until size) if (kinds[i].toInt() == kind.ordinal) return i; return -1 }
    fun entry(i: Int) = M3uEntry(
        titles[i], urls[i], logo(i), groupNames[groupOf[i]],
        durs[i].toLong().let { if (it > 0) it * 1000 else -1 }, optSets[optOf[i]],
    )

    // logos are only stored for items that have one; map item index → logo slot
    private val logoSlot: IntArray by lazy { IntArray(size).also { var n = 0; for (i in 0 until size) if (hasLogo[i]) it[i] = n++ } }

    /** Item count per kind. */
    val kindCounts: IntArray by lazy { IntArray(PlKind.entries.size).also { for (i in 0 until size) it[kinds[i].toInt()]++ } }

    private val kindGroup: Array<IntArray> by lazy {
        Array(PlKind.entries.size) { IntArray(groupNames.size) }.also { c -> for (i in 0 until size) c[kinds[i].toInt()][groupOf[i]]++ }
    }

    /** Groups that hold items of [kind], with their counts, in playlist order. */
    fun groupsOf(kind: PlKind): List<Pair<Int, Int>> {
        val c = kindGroup[kind.ordinal]
        return groupNames.indices.filter { c[it] > 0 }.map { it to c[it] }
    }

    /** Regions present in [kind], most items first. */
    fun regionsOf(kind: PlKind): List<Pair<Int, Int>> {
        val c = IntArray(regionNames.size)
        for (i in 0 until size) if (kinds[i].toInt() == kind.ordinal) c[regionOf[i]]++
        return regionNames.indices.filter { regionNames[it].isNotEmpty() && c[it] > 0 }.map { it to c[it] }.sortedByDescending { it.second }
    }

    /** (group, item count) in first-seen order, without the empty group. */
    val groupCounts: List<Pair<Int, Int>> by lazy {
        val c = IntArray(groupNames.size); for (i in 0 until size) c[groupOf[i]]++
        groupNames.indices.filter { groupNames[it].isNotEmpty() && c[it] > 0 }.map { it to c[it] }
    }

    /** Groups episodes in [items] into shows by their "Name S01 E02" titles. */
    fun shows(items: IntArray): List<PlShow> {
        val byShow = LinkedHashMap<String, MutableList<Triple<Int, Int, Int>>>()
        for (i in items) {
            val t = titles[i]
            val m = EPISODE.find(t)
            val (name, se, ep) = if (m != null) Triple(t.substring(0, m.range.first).trim(' ', '-', '_', '.', ':', '|').ifEmpty { t },
                m.groupValues[1].toInt(), m.groupValues[2].toInt()) else Triple(t, 0, 0)
            byShow.getOrPut(name) { ArrayList() } += Triple(i, se, ep)
        }
        return byShow.map { (name, eps) ->
            eps.sortWith(compareBy({ it.second }, { it.third }))
            PlShow(name, IntArray(eps.size) { eps[it].first }, IntArray(eps.size) { eps[it].second }, IntArray(eps.size) { eps[it].third },
                eps.firstOrNull { hasLogo[it.first] }?.first ?: -1)
        }
    }

    /** Numbers for the saved-playlist card. */
    fun stats(): PlStats {
        val c = kindCounts
        val names = HashSet<String>()
        for (i in 0 until size) if (kinds[i].toInt() == PlKind.Series.ordinal) {
            val t = titles[i]; val m = EPISODE.find(t)
            names += if (m != null) t.substring(0, m.range.first).trim(' ', '-', '_', '.', ':', '|').lowercase() else t.lowercase()
        }
        return PlStats(c[PlKind.Live.ordinal], c[PlKind.Movie.ordinal], names.size, c[PlKind.Series.ordinal], c[PlKind.Adult.ordinal])
    }

    companion object {
        private val EPISODE = Regex("""(?i)\bS(\d{1,3})\s*[._-]?\s*E(\d{1,4})\b""")
    }

    class Builder {
        private val titles = ArrayList<String>(1024)
        private val urls = SplitPool(); private val logos = SplitPool(); private val hasLogo = java.util.BitSet()
        private val groupIdx = HashMap<String, Int>(); private val groupNames = ArrayList<String>()
        private val groupRegion = IntList(); private val groupKind = ArrayList<Int>()
        private val groupOf = IntList(); private val durs = IntList(); private val optOf = IntList()
        private val optIdx = HashMap<List<String>, Int>(); private val optSets = ArrayList<List<String>>()
        private val titlePool = HashMap<String, String>()
        private var kinds = ByteArray(1024); private var quals = ByteArray(1024); private var years = ShortArray(1024)
        private val regionIdx = HashMap<String, Int>(); private val regionNames = ArrayList<String>(); private val regionOf = IntList()
        private val tvgIds = HashMap<Int, String>()
        var epgUrl = ""
        val size get() = titles.size

        init { optIdx[emptyList()] = 0; optSets += emptyList<String>(); regionIdx[""] = 0; regionNames += "" }

        private fun regionId(r: String) = regionIdx.getOrPut(r) { regionNames += r; regionNames.size - 1 }

        fun add(title: String, url: String, logo: String, group: String, durMs: Long, opts: List<String>, tvgId: String = "") {
            val i = titles.size
            // Series episodes and multi-quality channels repeat titles: keep one copy of each short title.
            titles += if (title.length <= 48) titlePool.getOrPut(title) { title } else title
            urls.add(url)
            if (logo.isNotEmpty()) { hasLogo.set(i); logos.add(logo) }
            // No group in the list (some IPTV lists leave live channels ungrouped): use the title's "US:" prefix.
            val group = group.ifEmpty { if (Classify.adultTitle(title)) "Adult" else Classify.region(title) }
            val g = groupIdx.getOrPut(group) {
                groupNames += group; groupRegion.add(regionId(Classify.region(group))); groupKind += Classify.groupKind(group)
                groupNames.size - 1
            }
            groupOf.add(g)
            durs.add(if (durMs > 0) (durMs / 1000).coerceAtMost(Int.MAX_VALUE.toLong()).toInt() else 0)
            optOf.add(if (opts.isEmpty()) 0 else optIdx.getOrPut(opts) { optSets += opts; optSets.size - 1 })
            if (i == kinds.size) { val n = i * 2; kinds = kinds.copyOf(n); quals = quals.copyOf(n); years = years.copyOf(n) }
            val k = Classify.kind(url, groupKind[g], title, durMs)
            kinds[i] = k.toByte()
            if (tvgId.isNotEmpty() && k == PlKind.Live.ordinal) tvgIds[i] = tvgId
            quals[i] = Classify.quality(title).toByte()
            years[i] = if (k == PlKind.Movie.ordinal) Classify.year(title).toShort() else 0
            regionOf.add(groupRegion[g].takeIf { it != 0 } ?: regionId(Classify.region(title)))
        }

        fun build(): PlaylistData {
            titles.trimToSize(); urls.trim(); logos.trim(); groupOf.trim(); durs.trim(); optOf.trim(); regionOf.trim(); titlePool.clear()
            val n = titles.size
            return PlaylistData(titles, urls, logos, hasLogo, groupOf, groupNames, durs, optOf, optSets,
                kinds.copyOf(n), quals.copyOf(n), years.copyOf(n), regionOf, regionNames, tvgIds, epgUrl)
        }
    }
}

/** Cheap guesses run once per item while a list is read: no regex, no per-item allocations. */
internal object Classify {
    private val MOVIE_EXT = setOf("mkv", "mp4", "avi", "m4v", "mov", "wmv", "mpg", "mpeg", "webm", "flv", "divx", "ogm", "iso")
    private val NOT_REGION = setOf("VOD", "VIP", "HD", "FHD", "UHD", "SD", "4K", "8K", "PPV", "NEW", "TOP", "ALL", "TV", "HEVC", "LIVE",
        "24/7", "RAW", "MULTI", "SUB", "DUB", "VO", "VF", "VOSTFR", "KIDS", "NEWS", "XXX", "FILM", "FILMS", "SERIE", "MOVIE", "SPORT")

    /** -1 unknown, else the [PlKind] ordinal the group name suggests. */
    fun groupKind(g: String): Int = when {
        adultGroup(g) -> PlKind.Adult.ordinal
        g.contains("series", true) || g.contains("serie", true) || g.contains("tv show", true) || g.contains("seasons", true) -> PlKind.Series.ordinal
        g.contains("vod", true) || g.contains("movie", true) || g.contains("film", true) || g.contains("cinema", true) || g.contains("kino", true) -> PlKind.Movie.ordinal
        else -> -1
    }

    fun kind(url: String, groupKind: Int, title: String, durMs: Long): Int {
        if (groupKind == PlKind.Adult.ordinal || adultTitle(title)) return PlKind.Adult.ordinal
        when {
            url.contains("/series/") -> return PlKind.Series.ordinal
            url.contains("/movie/") || url.contains("/movies/") || url.contains("/vod/") -> return PlKind.Movie.ordinal
            url.contains("/live/") -> return PlKind.Live.ordinal
        }
        if (groupKind >= 0) return groupKind
        if (hasEpisode(title)) return PlKind.Series.ordinal
        val path = url.substringBefore('?')
        val ext = path.substringAfterLast('/').substringAfterLast('.', "").lowercase()
        return if (ext in MOVIE_EXT || durMs > 0) PlKind.Movie.ordinal else PlKind.Live.ordinal
    }

    /** "S01E02", "S1 E2", "s01.e02" */
    private fun hasEpisode(t: String): Boolean {
        var i = 0
        while (true) {
            val s = t.indexOf('S', i, ignoreCase = true); if (s < 0 || s + 3 >= t.length) return false
            var j = s + 1; var d = 0
            while (j < t.length && t[j].isDigit()) { j++; d++ }
            if (d in 1..3 && (s == 0 || !t[s - 1].isLetterOrDigit())) {
                while (j < t.length && (t[j] == ' ' || t[j] == '.' || t[j] == '_' || t[j] == '-')) j++
                if (j + 1 < t.length && (t[j] == 'E' || t[j] == 'e') && t[j + 1].isDigit()) return true
            }
            i = s + 1
        }
    }

    /** Ordinal of [PlQuality] or -1. */
    fun quality(t: String): Int = when {
        token(t, "4K") || token(t, "UHD") || t.contains("2160") || token(t, "8K") -> PlQuality.UHD.ordinal
        token(t, "FHD") || t.contains("1080") -> PlQuality.FHD.ordinal
        token(t, "HD") || t.contains("720") -> PlQuality.HD.ordinal
        token(t, "SD") || t.contains("480p", true) || t.contains("576p", true) -> PlQuality.SD.ordinal
        else -> -1
    }

    /** [w] as a separate word (not inside another word), any case. */
    private fun token(t: String, w: String): Boolean {
        var i = 0
        while (true) {
            val k = t.indexOf(w, i, ignoreCase = true); if (k < 0) return false
            val before = k == 0 || !t[k - 1].isLetterOrDigit(); val after = k + w.length >= t.length || !t[k + w.length].isLetterOrDigit()
            if (before && after) return true
            i = k + 1
        }
    }

    /** A 4-digit year 1900–2039 standing on its own, preferring the last one; 0 if none. */
    fun year(t: String): Int {
        var best = 0; var i = 0
        while (i + 4 <= t.length) {
            if ((t[i] == '1' && t[i + 1] == '9' || t[i] == '2' && t[i + 1] == '0') && t[i + 2].isDigit() && t[i + 3].isDigit() &&
                (i == 0 || !t[i - 1].isDigit()) && (i + 4 == t.length || !t[i + 4].isDigit())) {
                val y = (t[i] - '0') * 1000 + (t[i + 1] - '0') * 100 + (t[i + 2] - '0') * 10 + (t[i + 3] - '0')
                if (y in 1900..2039) best = y
                i += 4
            } else i++
        }
        return best
    }

    /** "UK | Sports" → "UK", "|FR| Cinema" → "FR", "US: News" → "US"; "" when the name has no short country-like prefix. */
    private val ADULT_WORDS = listOf("adult", "porn", "erotic", "18+", "+18")
    /** Group names like "XXX | Brazzers", "Adults only", "18+ Channels", "|XXX|". */
    fun adultGroup(g: String): Boolean = hasWord(g, "xxx") || ADULT_WORDS.any { g.contains(it, ignoreCase = true) }
    /** Only clear title marks ("XXX: …", "[XXX] …", "(18+)"), so a film like "WrestleMania XXX" stays a movie. */
    fun adultTitle(t: String): Boolean {
        val s = t.trimStart()
        if (s.startsWith("xxx", true) && (s.length == 3 || !s[3].isLetterOrDigit())) return true
        return t.contains("[XXX]", true) || t.contains("(XXX)", true) || t.contains("|XXX|", true) || t.contains("(18+)") || t.contains("[18+]")
    }
    /** [w] as a whole word (not inside "MaXXXine"). */
    private fun hasWord(s: String, w: String): Boolean {
        var i = s.indexOf(w, ignoreCase = true)
        while (i >= 0) {
            val before = i == 0 || !s[i - 1].isLetterOrDigit(); val after = i + w.length >= s.length || !s[i + w.length].isLetterOrDigit()
            if (before && after) return true
            i = s.indexOf(w, i + 1, ignoreCase = true)
        }
        return false
    }

    /** "UK | News", "[DE] Sport", "VOD | EN | Action", "SERIES: FR - Drama" → the country/language code, or "". */
    fun region(name: String): String {
        var s = name
        repeat(2) {
            s = s.trim().trimStart('|', '[', '(', ' ', '-', ':')
            var end = 0
            while (end < s.length && end < 8 && (s[end].isLetter() || s[end] == '-')) end++
            if (end < 2 || end >= s.length) return ""
            val sep = s[end]
            if (sep != '|' && sep != ':' && sep != ']' && sep != ')' && !(sep == ' ' && s.indexOf('|') == end + 1) && !(sep == ' ' && s.startsWith("- ", end + 1))) return ""
            val tok = s.substring(0, end)
            if (!tok.all { it.isUpperCase() || it == '-' }) return ""
            // a leading "VOD |" or "SERIES:" isn't a region: look at the next part instead
            if (tok in NOT_REGION || tok in KIND_WORDS) { s = s.substring(end + 1); return@repeat }
            return if (end <= 4) tok else ""
        }
        return ""
    }
    private val KIND_WORDS = setOf("SERIES", "MOVIES", "SHOWS", "SPORTS", "ADULT", "CINEMA", "KINO", "DOCS")
}

/**
 * Files encrypted in 1 MB chunks (AES-256-GCM with the Keystore-sealed data key), so a playlist of any size
 * streams to and from disk without being held in memory. Each chunk's IV carries its number and the last chunk
 * is marked, so chunks can't be reordered or cut off unnoticed.
 */
internal object Sealed {
    private val MAGIC = byteArrayOf('R'.code.toByte(), 'C'.code.toByte(), 'H'.code.toByte(), '1'.code.toByte())
    private const val CHUNK = 1 shl 20

    private fun cipher(mode: Int, base: ByteArray, n: Int, last: Boolean): Cipher {
        val iv = base.copyOf(12); ByteBuffer.wrap(iv, 8, 4).putInt(n)
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretBox.streamKey(), GCMParameterSpec(128, iv)); updateAAD(byteArrayOf(if (last) 1 else 0))
        }
    }

    fun writer(f: File): OutputStream = object : OutputStream() {
        private val out = f.outputStream().buffered(1 shl 16)
        private val base = ByteArray(8).also { SecureRandom().nextBytes(it) }
        private val buf = ByteArray(CHUNK); private var len = 0; private var n = 0; private var closed = false
        init { out.write(MAGIC); out.write(base) }
        private fun flushChunk(last: Boolean) {
            val ct = cipher(Cipher.ENCRYPT_MODE, base, n++, last).doFinal(buf, 0, len)
            out.write(ByteBuffer.allocate(4).putInt(ct.size).array()); out.write(ct); len = 0
        }
        override fun write(b: Int) { if (len == CHUNK) flushChunk(false); buf[len++] = b.toByte() }
        override fun write(b: ByteArray, off: Int, l: Int) {
            var o = off; var r = l
            while (r > 0) { if (len == CHUNK) flushChunk(false); val k = minOf(r, CHUNK - len); System.arraycopy(b, o, buf, len, k); len += k; o += k; r -= k }
        }
        override fun close() { if (closed) return; closed = true; flushChunk(true); out.close() }
    }

    /** Opens a sealed file; also reads the single-blob format that 1.1.0 wrote. */
    fun reader(f: File): InputStream {
        val inp = java.io.DataInputStream(f.inputStream().buffered(1 shl 16))
        val head = ByteArray(4); inp.readFully(head)
        if (!head.contentEquals(MAGIC)) {
            inp.close()
            val plain = SecretBox.openBytes(f.readBytes()) ?: error("Reel's saved copy of this playlist couldn't be opened.")
            return plain.inputStream()
        }
        val base = ByteArray(8); inp.readFully(base)
        return object : InputStream() {
            private var cur = ByteArray(0); private var pos = 0; private var n = 0; private var done = false
            private fun next(): Boolean {
                if (done) return false
                val size = try { inp.readInt() } catch (e: java.io.EOFException) { error("Reel's saved copy of this playlist is incomplete.") }
                val ct = ByteArray(size); inp.readFully(ct)
                cur = runCatching { cipher(Cipher.DECRYPT_MODE, base, n, false).doFinal(ct) }.getOrNull()
                    ?: runCatching { cipher(Cipher.DECRYPT_MODE, base, n, true).doFinal(ct).also { done = true } }.getOrNull()
                    ?: error("Reel's saved copy of this playlist couldn't be opened.")
                n++; pos = 0
                return true
            }
            override fun read(): Int { while (pos >= cur.size) if (!next()) return -1; return cur[pos++].toInt() and 0xFF }
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (len == 0) return 0
                while (pos >= cur.size) if (!next()) return -1
                val k = minOf(len, cur.size - pos); System.arraycopy(cur, pos, b, off, k); pos += k; return k
            }
            override fun close() = inp.close()
        }
    }
}

/**
 * A playlist the user added. The link (which often carries an IPTV login) is sealed with the Keystore, and the
 * downloaded or copied list is cached encrypted in filesDir/playlists so it opens offline and stays the same.
 */
/** Breakdown shown on a saved playlist's card. */
data class PlStats(val live: Int, val movies: Int, val shows: Int, val episodes: Int, val adult: Int) {
    fun toJson() = JSONObject().put("live", live).put("movies", movies).put("shows", shows).put("episodes", episodes).put("adult", adult)
    companion object {
        fun from(o: JSONObject?) = o?.let { PlStats(it.optInt("live"), it.optInt("movies"), it.optInt("shows"), it.optInt("episodes"), it.optInt("adult")) }
    }
}

data class SavedPlaylist(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val sealedSource: String,
    val isUrl: Boolean,
    val count: Int = 0,
    val groups: Int = 0,
    val updated: Long = System.currentTimeMillis(),
    /** Null until the list has been read once by this version. */
    val stats: PlStats? = null,
) {
    val source: String get() = SecretBox.open(sealedSource)
    fun toJson() = JSONObject().put("id", id).put("name", name).put("src", sealedSource).put("url", isUrl)
        .put("count", count).put("groups", groups).put("updated", updated).apply { stats?.let { put("stats", it.toJson()) } }
    companion object {
        fun from(o: JSONObject) = SavedPlaylist(o.getString("id"), o.getString("name"), o.optString("src"), o.optBoolean("url"),
            o.optInt("count"), o.optInt("groups"), o.optLong("updated"), PlStats.from(o.optJSONObject("stats")))
    }
}

object Playlists {
    val list = mutableStateListOf<SavedPlaylist>()

    /** What a long add/update/open is doing right now ("Downloading 120 MB…"), for the UI. */
    var progress by mutableStateOf<String?>(null); private set
    /** The add or update on screen now. Only it may change [progress]: a background read or an attempt that was just
     *  stopped would otherwise wipe its text. */
    @Volatile private var front: Job? = null
    private fun say(job: Job, text: String) { if (front == null || front === job) progress = text }
    private fun hush(job: Job) { if (front == null || front === job) { front = null; progress = null } }
    /** Something worth telling once after an add ("shows aren't included"); the Add sheet shows and clears it. */
    @Volatile var note: String? = null
    /** The playlist being read from disk right now, so its card can show progress. */
    var readingId by mutableStateOf<String?>(null); private set
    /** One big list in memory at a time: reads wait for each other instead of doubling the memory. */
    private val readLock = kotlinx.coroutines.sync.Mutex()

    private lateinit var dir: File
    private lateinit var ctx: Context
    /** Only the playlist on screen stays parsed in memory; big IPTV lists are large even when compact. */
    @Volatile private var cached: Pair<String, PlaylistData>? = null
    private val http by lazy {
        OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS).followRedirects(true).build()
    }

    fun init(c: Context) {
        ctx = c.applicationContext
        dir = File(c.filesDir, "playlists").apply { mkdirs(); listFiles { f -> f.name.endsWith(".tmp") }?.forEach { it.delete() } }
        val arr = runCatching { JSONArray(sp().getString("list", "[]")) }.getOrDefault(JSONArray())
        list.clear()
        for (i in 0 until arr.length()) runCatching { list += SavedPlaylist.from(arr.getJSONObject(i)) }
    }

    private fun sp() = ctx.getSharedPreferences("playlists", Context.MODE_PRIVATE)
    private fun save() = sp().edit().putString("list", JSONArray().apply { list.forEach { put(it.toJson()) } }.toString()).apply()
    private fun file(id: String) = File(dir, "$id.bin")
    fun byId(id: String) = list.firstOrNull { it.id == id }

    /** Adds a playlist from a link: downloads it now and keeps a copy. No size limit. */
    suspend fun addUrl(url: String, name: String): Result<SavedPlaylist> = withContext(Dispatchers.IO) {
        val job = coroutineContext.job; front = job
        note = null
        runCatching {
            val old = list.firstOrNull { it.isUrl && it.source == url }
            val p = old?.copy(updated = System.currentTimeMillis(), name = name.ifBlank { old.name })
                ?: SavedPlaylist(name = name.ifBlank { nameFromUrl(url) }, sealedSource = SecretBox.seal(url), isUrl = true)
            store(p, url, job) { tmp -> download(url, tmp, job) }
        }.also { done(it, job); logResult("Added", name.ifBlank { nameFromUrl(url) }, url, it) }
    }

    /** Adds a playlist from a file (content:// or file://): it's copied, so it stays even if the file moves. */
    suspend fun addFile(uri: Uri, name: String): Result<SavedPlaylist> = withContext(Dispatchers.IO) {
        val job = coroutineContext.job; front = job
        note = null
        runCatching {
            val old = list.firstOrNull { !it.isUrl && it.source == uri.toString() }
            val p = old?.copy(updated = System.currentTimeMillis()) ?: SavedPlaylist(name = name, sealedSource = SecretBox.seal(uri.toString()), isUrl = false)
            store(p, if (uri.scheme == "file") uri.toString() else null, job) { tmp ->
                ctx.contentResolver.openInputStream(uri)?.use { copy(it, tmp, -1, job, "Copying") } ?: error("Couldn't read this file.")
            }
        }.also { done(it, job); logResult("Added", name, null, it) }
    }

    /** Downloads a link playlist again. */
    suspend fun refresh(p: SavedPlaylist): Result<SavedPlaylist> = withContext(Dispatchers.IO) {
        val job = coroutineContext.job; front = job
        runCatching { val url = p.source; store(p.copy(updated = System.currentTimeMillis()), url, job) { tmp -> download(url, tmp, job) } }
            .also { done(it, job); logResult("Updated", p.name, p.source, it) }
    }

    // ── backup: Reel's copy of a playlist, written out as a normal .m3u file ──

    private val saver = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    /** The playlist being backed up and how far it is, for its card. */
    var backup by mutableStateOf<Pair<String, String>?>(null); private set

    /** About how big the backup of [p] will be, in bytes. */
    fun backupSize(p: SavedPlaylist) = file(p.id).length()

    /** "My provider 2026-12-28.m3u" */
    fun backupName(p: SavedPlaylist) = p.name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), " ").trim().take(80).ifEmpty { "Playlist" } +
        " " + java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date()) + ".m3u"

    /** Writes [p] to a file the user picked, or to the Downloads folder when [to] is null (TVs have no file picker). Carries on if the screen is left. */
    fun startBackup(p: SavedPlaylist, to: Uri?, done: (Result<String>) -> Unit) {
        if (backup != null) return
        backup = p.id to "Saving…"
        saver.launch {
            var target = to
            val r = runCatching {
                val src = file(p.id); if (!src.exists()) error("Reel has no saved copy of this playlist. Update it from the link first.")
                val name = backupName(p)
                val (out, where) = when {
                    target != null -> (ctx.contentResolver.openOutputStream(target!!, "wt") ?: error("Couldn't write to that place.")) to name
                    android.os.Build.VERSION.SDK_INT >= 29 -> {
                        val v = android.content.ContentValues().apply {
                            put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name); put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "audio/x-mpegurl")
                            put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, "Download/Reel")
                        }
                        target = ctx.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, v) ?: error("Couldn't write to the Downloads folder.")
                        (ctx.contentResolver.openOutputStream(target!!) ?: error("Couldn't write to the Downloads folder.")) to "Download/Reel/$name"
                    }
                    else -> {
                        @Suppress("DEPRECATION")
                        val f = File(File(android.os.Environment.getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS), "Reel").apply { mkdirs() }, name)
                        target = Uri.fromFile(f); f.outputStream() to "Download/Reel/$name"
                    }
                }
                val total = src.length() / (1024 * 1024)
                out.use { o -> Sealed.reader(src).use { i ->
                    val buf = ByteArray(256 * 1024); var n = 0L; var shown = -1L
                    while (true) {
                        val k = i.read(buf); if (k < 0) break
                        o.write(buf, 0, k); n += k
                        val mb = n / (1024 * 1024)
                        if (mb != shown) { shown = mb; backup = p.id to if (total > 0) "Saving $mb of $total MB…" else "Saving…" }
                    }
                } }
                where
            }.onFailure {
                // don't leave half a file behind
                target?.let { u -> runCatching {
                    if (u.scheme == "file") File(u.path!!).delete()
                    else if (to != null) android.provider.DocumentsContract.deleteDocument(ctx.contentResolver, u) else ctx.contentResolver.delete(u, null, null)
                } }
            }
            r.onSuccess { AppLog.i("Playlist", "Backed up \"${p.name}\" (${p.count} items)") }.onFailure { AppLog.e("Playlist", "Backing up \"${p.name}\" failed: ${it.message ?: it.javaClass.simpleName}") }
            withContext(Dispatchers.Main) { backup = null; done(r) }
        }
    }

    fun rename(id: String, name: String) {
        val i = list.indexOfFirst { it.id == id }.takeIf { it >= 0 } ?: return
        list[i] = list[i].copy(name = name.ifBlank { list[i].name }); save()
    }

    fun remove(id: String) {
        list.removeAll { it.id == id }; if (cached?.first == id) cached = null; file(id).delete(); save()
        PlLibrary.forgetPlaylist(id); Epg.forget(id)
    }

    /** The playlist's items, from memory or Reel's encrypted copy. Null if the copy can't be read. */
    suspend fun data(p: SavedPlaylist): PlaylistData? = withContext(Dispatchers.Default) {
        cached?.takeIf { it.first == p.id }?.second ?: readLock.withLock { cached?.takeIf { it.first == p.id }?.second ?: runCatching {
            cached = null // let the previous list go before reading the next one
            readingId = p.id
            try { read(file(p.id), p.source.takeIf { p.isUrl }, p.name, coroutineContext.job).also { cached = p.id to it } }
            finally { readingId = null }
        }.onFailure { if (it !is CancellationException) AppLog.e("Playlist", "Couldn't open \"${p.name}\": ${it.message ?: it.javaClass.simpleName}") }.getOrNull() }.also { d ->
            hush(coroutineContext.job)
            // lists saved by 1.2.0 or older have no breakdown yet: add it now that the list is read
            if (d != null && byId(p.id)?.stats == null) {
                val st = d.stats()
                withContext(Dispatchers.Main) {
                    val i = list.indexOfFirst { it.id == p.id }
                    if (i >= 0) { list[i] = list[i].copy(stats = st, groups = d.groupCounts.size); save() }
                }
            }
        }
    }

    private fun logResult(verb: String, name: String, url: String?, r: Result<SavedPlaylist>) {
        r.onSuccess { AppLog.i("Playlist", "$verb \"${it.name}\": ${it.count} items${url?.let { u -> " from " + AppLog.link(u) } ?: ""}") }
        r.onFailure { if (it !is CancellationException) AppLog.e("Playlist", "$verb \"$name\" failed${url?.let { u -> " (" + AppLog.link(u) + ")" } ?: ""}: ${it.message ?: it.javaClass.simpleName}") }
    }

    private fun done(r: Result<*>, job: Job) {
        hush(job)
        (r.exceptionOrNull() as? CancellationException)?.let { throw it }
    }

    /** Fills a temp file via [fill], reads it, and only then replaces the saved copy, so a failed update keeps the old one. */
    private fun store(p: SavedPlaylist, base: String?, job: Job, fill: (OutputStream) -> Unit): SavedPlaylist {
        val tmp = File(dir, "${p.id}.tmp")
        try {
            Sealed.writer(tmp).use(fill)
            cached = null // let any other list go first: two lists of a million items don't fit in memory together
            val data = read(tmp, base, p.name, job)
            if (data.size == 0) error("No videos or streams were found in this playlist.")
            file(p.id).delete(); if (!tmp.renameTo(file(p.id))) error("Couldn't save the playlist on this phone.")
            say(job, "Sorting channels, films and shows…")
            cached = p.id to data
            val saved = p.copy(count = data.size, groups = data.groupCounts.size, stats = data.stats())
            val i = list.indexOfFirst { it.id == p.id }
            if (i >= 0) list[i] = saved else list += saved
            save()
            return saved
        } finally { tmp.delete() }
    }

    /** Streams a sealed file through the parser into a compact [PlaylistData]. */
    private fun read(f: File, base: String?, name: String, job: Job): PlaylistData {
        say(job, "Reading the playlist…")
        // Peek at the start: HLS stream link? old Latin-1 file?
        val head = Sealed.reader(f).use { s -> val b = ByteArray(64 * 1024); var n = 0; while (n < b.size) { val k = s.read(b, n, b.size - n); if (k < 0) break; n += k }; b.copyOf(n) }
        // Cut the sample on a character boundary so a split multi-byte character isn't mistaken for bad UTF-8.
        var end = head.size
        if (end == 64 * 1024) { end--; while (end > 0 && (head[end].toInt() and 0xC0) == 0x80) end-- }
        val utf8 = runCatching {
            Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(head, 0, end))
        }.isSuccess
        val headText = String(head, if (utf8) Charsets.UTF_8 else Charsets.ISO_8859_1)
        val b = PlaylistData.Builder()
        if (M3u.isHls(headText) && base != null) { b.add(name, base, "", "", -1, emptyList()); return b.build() }
        val dec = (if (utf8) Charsets.UTF_8 else Charsets.ISO_8859_1).newDecoder()
            .onMalformedInput(CodingErrorAction.REPLACE).onUnmappableCharacter(CodingErrorAction.REPLACE)
        BufferedReader(InputStreamReader(Sealed.reader(f), dec), 1 shl 16).use { r ->
            M3u.parseLines(r.lineSequence(), base, { b.epgUrl = it }) { t, u, l, g, d, o, tvg ->
                b.add(t, u, l, g, d, o, tvg)
                if (b.size % 5000 == 0) {
                    if (!job.isActive) throw CancellationException()
                    say(job, "Reading ${"%,d".format(b.size)} items…")
                }
            }
        }
        return b.build()
    }

    private fun download(url: String, out: OutputStream, job: Job) {
        say(job, "Waiting for the server to send the list…")
        val req = Request.Builder().url(url).header("User-Agent", "VLC/3.0.21 LibVLC/3.0.21").build()
        val call = http.newCall(req)
        job.invokeOnCompletion { if (it != null) call.cancel() }
        call.execute().use { r ->
            // an IPTV login whose provider switched the M3U download off: read the service's own catalogue instead
            val creds = Xtream.creds(url)
            if (creds != null && !(r.isSuccessful && r.body.source().let { s -> s.request(512); s.buffer.snapshot(minOf(s.buffer.size, 512L).toInt()).utf8().contains("#EXT") })) {
                val n = IptvLogin.writeM3u(creds, out, job) { say(job, it) }
                if (n > 0) {
                    note = "TV shows aren't included: this provider doesn't offer its full list."
                    AppLog.w("Playlist", "${AppLog.link(url)} doesn't offer the M3U download, so Reel read the channels and films from the service itself. Shows aren't included.")
                    return
                }
            }
            if (!r.isSuccessful) error(when (r.code) {
                401, 403 -> "The server refused the link (${r.code}). Check the login in it."
                404 -> "Nothing was found at this link (404)."
                else -> "The server answered ${r.code}."
            })
            copy(r.body.byteStream(), out, r.body.contentLength(), job, "Downloading")
        }
    }

    private fun copy(inp: InputStream, out: OutputStream, total: Long, job: Job, verb: String) {
        val buf = ByteArray(64 * 1024); var n = 0L; var shown = -1L
        while (true) {
            if (!job.isActive) throw CancellationException()
            val k = inp.read(buf); if (k < 0) break
            out.write(buf, 0, k); n += k
            val mb = n / (1024 * 1024)
            if (mb != shown) {
                shown = mb
                say(job, if (total > 0) "$verb ${mb} of ${total / (1024 * 1024)} MB…" else "$verb ${mb} MB…")
            }
        }
    }

    private fun nameFromUrl(url: String): String {
        val u = Uri.parse(url)
        val seg = u.lastPathSegment?.substringBeforeLast('.')?.takeIf { it.isNotBlank() && it != "get" && it != "playlist" }
        return seg ?: u.host ?: "Playlist"
    }
}
