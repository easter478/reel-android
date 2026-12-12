package com.reel.player.remote

import android.content.Context
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.reel.player.data.Epg
import com.reel.player.data.PlKind
import com.reel.player.data.PlaylistData
import com.reel.player.data.Playlists
import com.reel.player.data.Prefs
import com.reel.player.data.SavedPlaylist
import com.reel.player.data.SecretBox
import com.reel.player.player.PlayerController
import com.reel.player.player.Preview
import com.reel.player.playQueue
import com.reel.player.screens.PlaylistQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketException
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * Phone remote: a small web server inside Reel. A phone on the same network scans the QR code (which holds this
 * device's address and a private pairing key), and the page it opens can add playlists (link, Xtream login or file),
 * browse channels, films and series, and play and control them here.
 *
 * Only requests carrying the pairing key (header X-Reel-Key) can read or change anything; the page itself is public.
 * "New code" makes a new key, which unpairs every phone. The key is kept sealed with the Android Keystore.
 */
object RemoteServer {
    const val FIRST_PORT = 8770
    private const val MAX_HEADER = 16 * 1024
    private const val MAX_JSON = 64 * 1024
    private const val MAX_FILE = 1L shl 30 // 1 GB playlist file

    var running by mutableStateOf(false); private set
    /** The address phones open (with the key), or null when off or not on a network. */
    var url by mutableStateOf<String?>(null); private set
    /** Address without the key, to show under the QR code. */
    var shortUrl by mutableStateOf<String?>(null); private set
    /** Last thing a phone did, for the sheet ("Phone added a playlist"). */
    var lastAction by mutableStateOf<String?>(null); private set

    private lateinit var ctx: Context
    private var socket: ServerSocket? = null
    private var scope: CoroutineScope? = null
    @Volatile private var key: String = ""

    fun init(c: Context) {
        ctx = c.applicationContext
        if (Prefs.remoteOn) start()
    }

    private fun sp() = ctx.getSharedPreferences("remote", Context.MODE_PRIVATE)

    private fun loadKey(): String {
        sp().getString("key", null)?.let { s -> runCatching { SecretBox.open(s) }.getOrNull()?.takeIf { it.length >= 20 }?.let { return it } }
        return makeKey()
    }

    private fun makeKey(): String {
        val b = ByteArray(18).also { SecureRandom().nextBytes(it) }
        val k = android.util.Base64.encodeToString(b, android.util.Base64.URL_SAFE or android.util.Base64.NO_WRAP or android.util.Base64.NO_PADDING)
        sp().edit().putString("key", SecretBox.seal(k)).apply()
        return k
    }

    /** New pairing key: phones that scanned the old code can no longer control this device. */
    fun newKey() { key = makeKey(); refreshUrl() }

    @Synchronized fun start() {
        if (socket != null) { refreshUrl(); return }
        key = loadKey()
        val s = (FIRST_PORT until FIRST_PORT + 20).firstNotNullOfOrNull { p -> runCatching { ServerSocket(p, 16) }.getOrNull() }
            ?: run { com.reel.player.data.AppLog.e("Phone remote", "Couldn't start: ports $FIRST_PORT–${FIRST_PORT + 19} are all in use"); return }
        com.reel.player.data.AppLog.i("Phone remote", "Started on port ${s.localPort}")
        socket = s
        val sc = CoroutineScope(SupervisorJob() + Dispatchers.IO).also { scope = it }
        running = true
        refreshUrl()
        sc.launch {
            while (true) {
                val client = try { s.accept() } catch (_: SocketException) { break }
                launch { client.use { runCatching { serve(it) } } }
            }
        }
    }

    @Synchronized fun stop() {
        runCatching { socket?.close() }; socket = null
        scope?.cancel(); scope = null
        running = false; url = null; shortUrl = null
    }

    /** Re-reads this device's network address (it can change when Wi-Fi reconnects). */
    fun refreshUrl() {
        val s = socket ?: return
        // debug builds on an offline emulator: loopback, reached from the computer with adb forward
        val ip = lanAddress() ?: if (com.reel.player.BuildConfig.DEBUG) "127.0.0.1" else null
        shortUrl = ip?.let { "http://$it:${s.localPort}" }
        url = shortUrl?.let { "$it/#k=$key" }
    }

    private fun lanAddress(): String? {
        val all = runCatching { NetworkInterface.getNetworkInterfaces().toList() }.getOrDefault(emptyList())
            .filter { runCatching { it.isUp && !it.isLoopback && !it.isVirtual }.getOrDefault(false) }
        fun ips(n: NetworkInterface) = n.inetAddresses.toList().filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }
        // Wi-Fi or Ethernet first; phone hotspots and VPN tunnels last
        val ordered = all.sortedBy { n -> when { n.name.startsWith("wlan") || n.name.startsWith("eth") -> 0; n.name.startsWith("tun") -> 2; else -> 1 } }
        return ordered.firstNotNullOfOrNull { ips(it).firstOrNull() }?.hostAddress
    }

    /* ---------------- HTTP ---------------- */

    private class Req(val method: String, val path: String, val query: Map<String, String>, val headers: Map<String, String>, val body: InputStream, val length: Long)

    private fun serve(sock: Socket) {
        sock.soTimeout = 30_000
        val input = BufferedInputStream(sock.getInputStream())
        val out = sock.getOutputStream()
        val head = readHead(input) ?: return
        val lines = head.split("\r\n")
        val parts = lines.first().split(" ")
        if (parts.size < 2) return send(out, 400, "text/plain", "Bad request".toByteArray())
        val target = parts[1]
        val path = target.substringBefore('?')
        val query = target.substringAfter('?', "").split('&').filter { it.isNotEmpty() }.associate {
            Uri.decode(it.substringBefore('=')) to Uri.decode(it.substringAfter('=', ""))
        }
        val headers = lines.drop(1).filter { ':' in it }.associate { it.substringBefore(':').trim().lowercase() to it.substringAfter(':').trim() }
        val len = headers["content-length"]?.toLongOrNull() ?: 0L
        val req = Req(parts[0].uppercase(), path, query, headers, input, len)

        when {
            req.method == "GET" && (path == "/" || path == "/index.html") ->
                return send(out, 200, "text/html; charset=utf-8", ctx.assets.open("remote/index.html").use { it.readBytes() })
            !path.startsWith("/api/") -> return send(out, 404, "text/plain", "Not found".toByteArray())
        }
        if (!sameKey(headers["x-reel-key"] ?: "")) return json(out, 401, JSONObject().put("error", "This phone isn't paired. Scan the QR code on the screen again."))
        val res = runCatching { kotlinx.coroutines.runBlocking { api(req) } }.getOrElse {
            JSONObject().put("error", it.message ?: "Something went wrong.")
        }
        json(out, if (res.has("error")) 400 else 200, res)
    }

    private fun sameKey(k: String) = key.isNotEmpty() && MessageDigest.isEqual(k.toByteArray(), key.toByteArray())

    private fun readHead(input: InputStream): String? {
        val buf = ByteArrayOutputStream()
        var last4 = 0
        while (buf.size() < MAX_HEADER) {
            val b = input.read(); if (b < 0) return null
            buf.write(b)
            last4 = (last4 shl 8) or b
            if (last4 == 0x0D0A0D0A) return buf.toString(Charsets.ISO_8859_1.name()).trimEnd()
        }
        return null
    }

    private fun send(out: OutputStream, code: Int, type: String, body: ByteArray, cache: Boolean = false) {
        val reason = when (code) { 200 -> "OK"; 400 -> "Bad Request"; 401 -> "Unauthorized"; 404 -> "Not Found"; else -> "Error" }
        val h = "HTTP/1.1 $code $reason\r\nContent-Type: $type\r\nContent-Length: ${body.size}\r\n" +
            "Cache-Control: ${if (cache) "max-age=86400" else "no-store"}\r\nX-Content-Type-Options: nosniff\r\n" +
            "Referrer-Policy: no-referrer\r\nConnection: close\r\n\r\n"
        out.write(h.toByteArray(Charsets.ISO_8859_1)); out.write(body); out.flush()
    }

    private fun json(out: OutputStream, code: Int, o: JSONObject) = send(out, code, "application/json; charset=utf-8", o.toString().toByteArray())

    private fun bodyJson(r: Req): JSONObject {
        if (r.length > MAX_JSON) error("Too much data.")
        val b = ByteArray(r.length.toInt()); var n = 0
        while (n < b.size) { val k = r.body.read(b, n, b.size - n); if (k < 0) break; n += k }
        return if (n == 0) JSONObject() else JSONObject(String(b, 0, n, Charsets.UTF_8))
    }

    /* ---------------- API ---------------- */

    private suspend fun api(r: Req): JSONObject = when ("${r.method} ${r.path}") {
        "GET /api/state" -> state()
        "GET /api/playlists" -> JSONObject().put("playlists", playlists())
        "POST /api/playlists/url" -> bodyJson(r).let { b -> addUrl(b.optString("url").trim(), b.optString("name").trim()) }
        "POST /api/playlists/xtream" -> bodyJson(r).let { b -> addXtream(b.optString("server").trim(), b.optString("user").trim(), b.optString("pass"), b.optString("name").trim()) }
        "POST /api/playlists/file" -> addFile(r)
        "POST /api/playlists/refresh" -> bodyJson(r).let { b -> refresh(b.optString("playlist")) }
        "GET /api/groups" -> groups(r.query)
        "GET /api/items" -> items(r.query)
        "GET /api/shows" -> shows(r.query)
        "GET /api/episodes" -> episodes(r.query)
        "POST /api/play" -> play(bodyJson(r))
        "POST /api/control" -> control(bodyJson(r))
        else -> JSONObject().put("error", "Unknown request.")
    }

    private fun deviceName(): String =
        runCatching { Settings.Global.getString(ctx.contentResolver, Settings.Global.DEVICE_NAME) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: Build.MODEL ?: "Reel IPTV"

    private fun kinds() = PlKind.entries.filter { it != PlKind.Adult || Prefs.plAdult }

    private fun playlists() = JSONArray().apply {
        Playlists.list.forEach { p ->
            put(JSONObject().put("id", p.id).put("name", p.name).put("count", p.count).put("link", p.isUrl).apply {
                p.stats?.let { s -> put("stats", JSONObject().put("live", s.live).put("movies", s.movies).put("shows", s.shows)
                    .put("episodes", s.episodes).put("adult", if (Prefs.plAdult) s.adult else 0)) }
            })
        }
    }

    private suspend fun state(): JSONObject = withContext(Dispatchers.Main) {
        val o = JSONObject().put("device", deviceName()).put("progress", Playlists.progress ?: JSONObject.NULL)
            .put("kinds", JSONArray().apply { kinds().forEach { put(JSONObject().put("id", it.ordinal).put("name", it.label)) } })
        val pc = PlayerController
        val now = when {
            pc.isActive && pc.current != null -> JSONObject().put("where", "player").put("title", pc.current!!.title)
                .put("playing", pc.playing).put("time", pc.time).put("length", pc.length).put("seekable", pc.seekable && pc.length > 0)
                .put("live", pc.current!!.live).put("index", pc.index).put("count", pc.items.size).put("ended", pc.ended)
                .put("error", pc.error ?: JSONObject.NULL)
            Preview.title.isNotEmpty() && Preview.playlistId != null -> JSONObject().put("where", "preview").put("title", Preview.title)
                .put("playing", Preview.playing).put("time", Preview.position).put("length", Preview.length)
                .put("seekable", Preview.seekable && Preview.length > 0).put("live", !(Preview.seekable && Preview.length > 0))
                .put("error", Preview.error ?: JSONObject.NULL)
            else -> null
        }
        o.put("now", now ?: JSONObject.NULL)
        val am = ctx.getSystemService(AudioManager::class.java)
        o.put("volume", JSONObject().put("level", am.getStreamVolume(AudioManager.STREAM_MUSIC)).put("max", am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
            .put("muted", am.isStreamMute(AudioManager.STREAM_MUSIC)))
        o.put("foreground", ForegroundWatch.visible)
    }

    private fun note(s: String) { lastAction = s }

    private suspend fun addUrl(url: String, name: String): JSONObject {
        val u = Uri.parse(url)
        if (u.scheme !in setOf("http", "https") || u.host.isNullOrEmpty()) error("That doesn't look like a playlist link (it should start with http:// or https://).")
        note("A phone is adding a playlist…")
        val p = Playlists.addUrl(url, name).getOrElse { note("A phone's playlist couldn't be added"); error(it.message ?: "Couldn't download that playlist.") }
        note("A phone added “${p.name}”")
        return JSONObject().put("ok", true).put("playlist", p.id).put("name", p.name).put("count", p.count)
    }

    private suspend fun addXtream(server: String, user: String, pass: String, name: String): JSONObject {
        if (server.isEmpty() || user.isEmpty() || pass.isEmpty()) error("Fill in the server, user name and password.")
        var base = server.trimEnd('/')
        if (!base.startsWith("http://") && !base.startsWith("https://")) base = "http://$base"
        val h = Uri.parse(base)
        if (h.host.isNullOrEmpty()) error("That server address doesn't look right.")
        val url = "$base/get.php?username=${Uri.encode(user)}&password=${Uri.encode(pass)}&type=m3u_plus&output=ts"
        return addUrl(url, name.ifEmpty { h.host ?: "IPTV" })
    }

    private suspend fun addFile(r: Req): JSONObject {
        if (r.length <= 0) error("The file is empty.")
        if (r.length > MAX_FILE) error("That file is too big.")
        val name = (r.query["name"] ?: "Playlist").substringBeforeLast('.').take(80).ifBlank { "Playlist" }
        val dir = File(ctx.filesDir, "remote-uploads").apply { mkdirs() }
        val f = File(dir, "${System.currentTimeMillis()}.m3u")
        note("A phone is sending a playlist file…")
        try {
            f.outputStream().use { o ->
                val buf = ByteArray(64 * 1024); var left = r.length
                while (left > 0) { val k = r.body.read(buf, 0, minOf(buf.size.toLong(), left).toInt()); if (k < 0) break; o.write(buf, 0, k); left -= k }
                if (left > 0) error("The upload stopped part-way. Try again.")
            }
            val p = Playlists.addFile(Uri.fromFile(f), name).getOrElse { error(it.message ?: "Couldn't read that playlist file.") }
            note("A phone added “${p.name}”")
            return JSONObject().put("ok", true).put("playlist", p.id).put("name", p.name).put("count", p.count)
        } finally { f.delete() } // Reel keeps its own encrypted copy
    }

    private suspend fun refresh(id: String): JSONObject {
        val p = Playlists.byId(id) ?: error("That playlist is gone.")
        if (!p.isUrl) error("Only playlists added from a link can be updated.")
        val n = Playlists.refresh(p).getOrElse { error(it.message ?: "Couldn't update it.") }
        return JSONObject().put("ok", true).put("count", n.count)
    }

    private suspend fun dataOf(q: Map<String, String>): Pair<SavedPlaylist, PlaylistData> {
        val p = Playlists.byId(q["playlist"] ?: "") ?: error("That playlist is gone.")
        val d = Playlists.data(p) ?: error("Couldn't open that playlist.")
        return p to d
    }

    private fun kindOf(q: Map<String, String>): PlKind =
        PlKind.entries.getOrNull(q["kind"]?.toIntOrNull() ?: 0)?.takeIf { it in kinds() } ?: PlKind.Live

    /** Item indexes of [kind] in [group] (or every group when -1), filtered by a search. */
    private fun select(d: PlaylistData, kind: PlKind, group: Int, search: String): IntArray {
        val s = search.trim()
        var out = IntArray(256); var n = 0
        for (i in 0 until d.size) {
            if (d.kindId(i) != kind.ordinal) continue
            if (group >= 0 && d.groupId(i) != group) continue
            if (s.isNotEmpty() && !d.title(i).contains(s, ignoreCase = true)) continue
            if (n == out.size) out = out.copyOf(n * 2)
            out[n++] = i
        }
        return out.copyOf(n)
    }

    private suspend fun groups(q: Map<String, String>): JSONObject {
        val (_, d) = dataOf(q)
        val kind = kindOf(q)
        return JSONObject().put("groups", JSONArray().apply {
            d.groupsOf(kind).forEach { (g, n) -> put(JSONObject().put("id", g).put("name", d.groupNames[g].ifEmpty { "Other" }).put("count", n)) }
        })
    }

    private fun itemJson(p: SavedPlaylist, d: PlaylistData, i: Int) = JSONObject().put("i", i).put("title", d.title(i)).put("logo", d.logo(i))
        .put("group", d.group(i)).apply {
            if (d.kindId(i) == PlKind.Live.ordinal) Epg.nowNext(p.id, Epg.key(d, i)).first?.let { put("now", it.title) }
            d.quality(i)?.let { put("quality", it.label) }
            d.year(i).takeIf { it > 0 }?.let { put("year", it) }
        }

    private suspend fun items(q: Map<String, String>): JSONObject {
        val (p, d) = dataOf(q)
        val sel = select(d, kindOf(q), q["group"]?.toIntOrNull() ?: -1, q["q"] ?: "")
        val off = (q["offset"]?.toIntOrNull() ?: 0).coerceAtLeast(0)
        val lim = (q["limit"]?.toIntOrNull() ?: 60).coerceIn(1, 200)
        return JSONObject().put("total", sel.size).put("offset", off).put("items", JSONArray().apply {
            for (k in off until minOf(sel.size, off + lim)) put(itemJson(p, d, sel[k]).put("pos", k))
        })
    }

    private suspend fun shows(q: Map<String, String>): JSONObject {
        val (_, d) = dataOf(q)
        val list = d.shows(select(d, PlKind.Series, q["group"]?.toIntOrNull() ?: -1, ""))
        val s = (q["q"] ?: "").trim()
        return JSONObject().put("shows", JSONArray().apply {
            list.forEachIndexed { n, sh ->
                if (s.isNotEmpty() && !sh.name.contains(s, ignoreCase = true)) return@forEachIndexed
                put(JSONObject().put("id", n).put("name", sh.name).put("episodes", sh.items.size).put("seasons", sh.seasons.size)
                    .put("logo", if (sh.logoItem >= 0) d.logo(sh.logoItem) else ""))
            }
        })
    }

    private suspend fun episodes(q: Map<String, String>): JSONObject {
        val (p, d) = dataOf(q)
        val sh = d.shows(select(d, PlKind.Series, q["group"]?.toIntOrNull() ?: -1, "")).getOrNull(q["show"]?.toIntOrNull() ?: -1) ?: error("That show is gone.")
        return JSONObject().put("name", sh.name).put("items", JSONArray().apply {
            sh.items.forEachIndexed { k, i -> put(itemJson(p, d, i).put("pos", k).put("season", sh.season[k]).put("episode", sh.episode[k])) }
        })
    }

    private suspend fun play(b: JSONObject): JSONObject {
        val q = mapOf("playlist" to b.optString("playlist"), "kind" to b.optString("kind"))
        val (p, d) = dataOf(q)
        val group = b.optInt("group", -1)
        val list = if (b.has("show")) d.shows(select(d, PlKind.Series, group, "")).getOrNull(b.optInt("show"))?.items ?: error("That show is gone.")
            else select(d, kindOf(q), group, b.optString("q"))
        val pos = b.optInt("pos", -1).takeIf { it in list.indices } ?: list.indexOf(b.optInt("i", -1)).takeIf { it >= 0 } ?: error("That item is gone.")
        if (!ForegroundWatch.visible) error("Open Reel on ${deviceName()} first, then try again.")
        withContext(Dispatchers.Main) {
            Preview.stop()
            playQueue(ctx, PlaylistQueue(d, list, p.id, null), pos)
        }
        note("A phone started “${d.title(list[pos])}”")
        return JSONObject().put("ok", true).put("title", d.title(list[pos]))
    }

    private suspend fun control(b: JSONObject): JSONObject = withContext(Dispatchers.Main) {
        val pc = PlayerController
        val inPlayer = pc.isActive && pc.current != null
        val am = ctx.getSystemService(AudioManager::class.java)
        when (b.optString("action")) {
            "toggle" -> if (inPlayer) pc.toggle() else Preview.toggle()
            "play" -> if (inPlayer) pc.play() else if (!Preview.playing) Preview.toggle()
            "pause" -> if (inPlayer) pc.pause() else if (Preview.playing) Preview.toggle()
            "seekBy" -> if (inPlayer) pc.seekBy(b.optLong("ms")) else Preview.seekTo((Preview.position + b.optLong("ms")).coerceAtLeast(0))
            "seekTo" -> if (inPlayer) pc.seekTo(b.optLong("ms")) else Preview.seekTo(b.optLong("ms"))
            "next" -> if (inPlayer) pc.next()
            "prev" -> if (inPlayer) pc.prev()
            "stop" -> if (inPlayer) pc.ended = true else Preview.stop()
            "volUp" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, AudioManager.FLAG_SHOW_UI)
            "volDown" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI)
            "mute" -> am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_TOGGLE_MUTE, AudioManager.FLAG_SHOW_UI)
            else -> return@withContext JSONObject().put("error", "Unknown control.")
        }
        JSONObject().put("ok", true)
    }
}

/** Whether one of Reel's screens is showing: Android only lets an app open the player while it's in front. */
object ForegroundWatch : android.app.Application.ActivityLifecycleCallbacks {
    @Volatile private var started = 0
    val visible get() = started > 0
    override fun onActivityStarted(a: android.app.Activity) { started++ }
    override fun onActivityStopped(a: android.app.Activity) { started = (started - 1).coerceAtLeast(0) }
    override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {}
    override fun onActivityResumed(a: android.app.Activity) {}
    override fun onActivityPaused(a: android.app.Activity) {}
    override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
    override fun onActivityDestroyed(a: android.app.Activity) {}
}
