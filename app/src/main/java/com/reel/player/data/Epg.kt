package com.reel.player.data

import android.content.Context
import android.util.Xml
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.BufferedInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.InputStream
import java.util.Calendar
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream

/**
 * TV guide (XMLTV) for a playlist's live channels: what's on now and next. The guide link comes from the playlist
 * header (url-tvg) or, for Xtream-style services, the provider's xmltv.php. Guides can be hundreds of MB, so the XML
 * is streamed and only the next few programmes of channels in the playlist are kept (about 10 hours ahead). The
 * trimmed guide is saved encrypted and refreshed every 6 hours.
 */
object Epg {
    class Prog(val start: Long, val stop: Long, val title: String, val desc: String) {
        fun progress(now: Long) = if (stop > start) ((now - start).toFloat() / (stop - start)).coerceIn(0f, 1f) else 0f
    }

    /** Bumped when a guide is loaded, so rows recompose. */
    var version by mutableIntStateOf(0); private set
    /** "Updating the TV guide…" while a download runs, for the playlist header. */
    var status by mutableStateOf<String?>(null); private set

    @Volatile private var loadedFor: String? = null
    @Volatile private var guide: Map<String, Array<Prog>> = emptyMap()
    private val lock = Mutex()
    private lateinit var dir: File
    private const val REFRESH = 6 * 3600_000L
    private const val AHEAD = 10 * 3600_000L
    private const val PER_CHANNEL = 5
    private const val FORMAT = 1

    private val http by lazy { OkHttpClient.Builder().connectTimeout(20, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).followRedirects(true).build() }

    fun init(c: Context) { dir = File(c.filesDir, "epg").apply { mkdirs() } }
    private fun file(id: String) = File(dir, "$id.bin")

    /** The guide key for a channel: its tvg-id, else its name. */
    fun key(d: PlaylistData, i: Int): String = d.tvgId(i).lowercase().ifEmpty { "~" + Xtream.norm(d.title(i)) }

    /** (now, next) for a channel of the loaded playlist. */
    fun nowNext(playlist: String?, key: String, now: Long = System.currentTimeMillis()): Pair<Prog?, Prog?> {
        if (key.isEmpty() || playlist == null || loadedFor != playlist) return null to null
        val a = guide[key] ?: return null to null
        var cur: Prog? = null; var next: Prog? = null
        for (p in a) {
            if (p.stop <= now) continue
            if (p.start <= now) cur = p else { next = p; break }
        }
        return cur to next
    }

    /** A channel's programmes that overlap [from]..[to], in order (the guide keeps a few hours ahead). */
    fun programmes(playlist: String?, key: String, from: Long, to: Long): List<Prog> {
        if (key.isEmpty() || playlist == null || loadedFor != playlist) return emptyList()
        return guide[key]?.filter { it.stop > from && it.start < to }.orEmpty()
    }

    fun hasGuide(playlist: String) = loadedFor == playlist && guide.isNotEmpty()

    /** Loads the playlist's guide from disk, downloading a fresh one when it's missing or old. Safe to call often. */
    suspend fun ensure(p: SavedPlaylist, d: PlaylistData) = withContext(Dispatchers.IO) {
        lock.withLock {
            val f = file(p.id)
            val age = if (f.exists()) System.currentTimeMillis() - f.lastModified() else Long.MAX_VALUE
            if (loadedFor == p.id && age < REFRESH) return@withLock
            if (age < REFRESH && loadedFor != p.id) {
                runCatching { read(f) }.getOrNull()?.let { guide = it; loadedFor = p.id; version++ }
                if (loadedFor == p.id) return@withLock
            }
            val url = guideUrl(d) ?: return@withLock
            // what the playlist needs: tvg-ids and (for channels without one) names
            val wanted = HashSet<String>()
            for (i in 0 until d.size) if (d.kindId(i) == PlKind.Live.ordinal) wanted += key(d, i)
            if (wanted.isEmpty()) return@withLock
            status = "Updating the TV guide…"
            try {
                val g = runCatching { download(url, wanted) }
                    .onFailure { AppLog.w("TV guide", "Couldn't download the guide for \"${p.name}\" from ${AppLog.link(url)}: ${it.message ?: it.javaClass.simpleName}") }
                    .getOrNull() ?: return@withLock
                if (g.isNotEmpty()) {
                    guide = g; loadedFor = p.id; version++
                    runCatching { write(f, g) }
                    AppLog.i("TV guide", "Updated the guide for \"${p.name}\": ${g.size} of ${wanted.size} channels")
                } else AppLog.w("TV guide", "The guide for \"${p.name}\" has no programmes for its channels (${AppLog.link(url)})")
            } finally { status = null }
        }
    }

    private fun guideUrl(d: PlaylistData): String? {
        d.epgUrl.takeIf { it.startsWith("http") }?.let { return it }
        val i = d.firstOf(PlKind.Live).takeIf { it >= 0 } ?: return null
        return Xtream.creds(d.url(i))?.xmltv()
    }

    fun forget(id: String) { file(id).delete(); if (loadedFor == id) { loadedFor = null; guide = emptyMap() } }

    // ── XMLTV ──

    private fun download(url: String, wanted: Set<String>): Map<String, Array<Prog>>? {
        val call = http.newCall(Request.Builder().url(url).header("User-Agent", "VLC/3.0.21 LibVLC/3.0.21").build())
        return call.execute().use { r ->
            if (!r.isSuccessful) error("the server answered ${r.code}")
            var inp: InputStream = BufferedInputStream(r.body.byteStream(), 1 shl 16)
            inp.mark(2); val b0 = inp.read(); val b1 = inp.read(); inp.reset()
            if (b0 == 0x1f && b1 == 0x8b) inp = BufferedInputStream(GZIPInputStream(inp, 1 shl 16), 1 shl 16)
            parse(inp, wanted)
        }
    }

    private fun parse(inp: InputStream, wanted: Set<String>): Map<String, Array<Prog>> {
        val now = System.currentTimeMillis()
        val from = now - 30 * 60_000L; val until = now + AHEAD
        val px = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false); setInput(inp, null) }
        val alias = HashMap<String, MutableList<String>>() // channel id → keys it stands for
        val out = HashMap<String, MutableList<Prog>>()
        var chId: String? = null
        var pCh: String? = null; var pStart = 0L; var pStop = 0L; var pTitle = ""; var pDesc = ""
        var ev = px.eventType
        while (ev != XmlPullParser.END_DOCUMENT) {
            if (ev == XmlPullParser.START_TAG) when (px.name) {
                "channel" -> {
                    chId = px.getAttributeValue(null, "id")
                    chId?.lowercase()?.let { id -> if (id in wanted) alias.getOrPut(id) { ArrayList() }.add(id) }
                }
                "display-name" -> if (chId != null) {
                    val n = "~" + Xtream.norm(px.nextText())
                    if (n in wanted) alias.getOrPut(chId.lowercase()) { ArrayList() }.let { if (n !in it) it.add(n) }
                }
                "programme" -> {
                    val c = px.getAttributeValue(null, "channel")?.lowercase()
                    pCh = null
                    if (c != null) {
                        val keys = alias[c] ?: if (c in wanted) arrayListOf(c).also { alias[c] = it } else null
                        if (keys != null) {
                            pStart = time(px.getAttributeValue(null, "start")); pStop = time(px.getAttributeValue(null, "stop"))
                            if (pStop > from && pStart < until && pStart > 0) { pCh = c; pTitle = ""; pDesc = "" }
                        }
                    }
                }
                "title" -> if (pCh != null && pTitle.isEmpty()) pTitle = px.nextText().trim()
                "desc" -> if (pCh != null && pDesc.isEmpty()) pDesc = px.nextText().trim().take(320)
            } else if (ev == XmlPullParser.END_TAG) when (px.name) {
                "channel" -> chId = null
                "programme" -> {
                    val c = pCh
                    if (c != null && pTitle.isNotEmpty()) {
                        val list = out.getOrPut(c) { ArrayList() }
                        if (list.size < PER_CHANNEL * 3) list += Prog(pStart, pStop, pTitle, pDesc)
                    }
                    pCh = null
                }
            }
            ev = px.next()
        }
        val g = HashMap<String, Array<Prog>>()
        for ((c, list) in out) {
            list.sortBy { it.start }
            val arr = list.take(PER_CHANNEL).mapIndexed { i, p -> if (i < 2) p else Prog(p.start, p.stop, p.title, "") }.toTypedArray()
            for (k in alias[c] ?: listOf(c)) g[k] = arr
        }
        return g
    }

    /** "20261128200000 +0100" → epoch ms (0 when it can't be read). */
    private fun time(s: String?): Long {
        if (s == null || s.length < 14) return 0
        return runCatching {
            val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                clear()
                set(s.substring(0, 4).toInt(), s.substring(4, 6).toInt() - 1, s.substring(6, 8).toInt(), s.substring(8, 10).toInt(), s.substring(10, 12).toInt(), s.substring(12, 14).toInt())
            }
            var ms = cal.timeInMillis
            val tz = s.substring(14).trim()
            if (tz.length >= 5 && (tz[0] == '+' || tz[0] == '-')) {
                val off = (tz.substring(1, 3).toInt() * 60 + tz.substring(3, 5).toInt()) * 60_000L
                ms -= if (tz[0] == '+') off else -off
            }
            ms
        }.getOrDefault(0)
    }

    // ── saved copy (encrypted) ──

    private fun write(f: File, g: Map<String, Array<Prog>>) {
        val tmp = File(f.path + ".tmp")
        DataOutputStream(Sealed.writer(tmp).buffered(1 shl 16)).use { o ->
            o.writeInt(FORMAT); o.writeInt(g.size)
            for ((k, a) in g) {
                o.writeUTF(k); o.writeByte(a.size)
                for (p in a) { o.writeLong(p.start); o.writeLong(p.stop); o.writeUTF(p.title.take(200)); o.writeUTF(p.desc) }
            }
        }
        tmp.renameTo(f)
    }

    private fun read(f: File): Map<String, Array<Prog>> = DataInputStream(Sealed.reader(f).buffered(1 shl 16)).use { i ->
        if (i.readInt() != FORMAT) error("old guide")
        val n = i.readInt(); val g = HashMap<String, Array<Prog>>(n * 2)
        repeat(n) { val k = i.readUTF(); val c = i.readByte().toInt(); g[k] = Array(c) { Prog(i.readLong(), i.readLong(), i.readUTF(), i.readUTF()) } }
        g
    }
}
