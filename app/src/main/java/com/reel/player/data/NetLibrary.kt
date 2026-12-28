package com.reel.player.data

import android.content.Context
import android.os.SystemClock
import androidx.compose.runtime.mutableStateMapOf
import com.reel.player.Nav
import com.reel.player.net.NetBrowser
import com.reel.player.net.NetEntry
import com.reel.player.net.NetThumbs
import com.reel.player.net.WebDav
import com.reel.player.net.plainName
import com.reel.player.player.PlayerController
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.videolan.libvlc.LibVLC
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** One video on a share. [path] is its folder below the server's address; [seen] is when Reel first found it. */
data class NetVideo(val uri: String, val name: String, val path: String, val size: Long, val seen: Long,
                    val duration: Long = 0, val width: Int = 0, val height: Int = 0) {
    val folder get() = path.substringAfterLast('/')
}

/**
 * The videos on the saved servers: in the saved address itself, its folders and their subfolders, and no deeper (a NAS can
 * hold tens of thousands of folders that have nothing to do with films). A server is searched in the background and the result is kept
 * (encrypted, like the rest of Reel's lists), so it opens straight away next time and only changes are looked for.
 */
object NetLibrary {
    /** What's known about one server. [checked] is when a search last finished, 0 if never. */
    data class State(val videos: List<NetVideo> = emptyList(), val scanning: Boolean = false,
                     val checked: Long = 0, val error: String? = null, val capped: Boolean = false)

    val states = mutableStateMapOf<String, State>()
    fun of(id: String) = states[id] ?: State()

    private const val WORKERS = 3
    /** Folder, subfolder. */
    private const val LEVELS = 2
    private const val MAX_FOLDERS = 5_000
    private const val MAX_VIDEOS = 30_000
    private const val SEP = "\u001F"

    /** Folders of NAS boxes, Windows and code projects that never hold anyone's films. */
    private val SKIP = setOf("@eadir", "#recycle", "@recycle", "#snapshot", "\$recycle.bin", "recycler", "system volume information", "lost+found",
        "windows", "program files", "program files (x86)", "programdata", "appdata", "node_modules", "bdmv", "certificate")
    /** Listed when browsing folders, but not films: DVD menus, playlists, and disc images (on a NAS mostly system installers). */
    private val NOT_FILMS = setOf("ifo", "img", "iso", "m3u8", "mpd", "bik", "ivf", "y4m")
    /** Files that sit next to TypeScript, whose .ts ending is also used by TV recordings. */
    private val CODE = setOf("js", "jsx", "tsx", "mjs", "cjs", "json", "vue", "svelte")

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = ConcurrentHashMap<String, Job>()
    private val loaded = ConcurrentHashMap<String, Boolean>()
    /** One server at a time, so two slow boxes don't fight over the Wi-Fi. */
    private val turn = Mutex()
    private val libs = arrayOfNulls<LibVLC>(WORKERS)
    private lateinit var ctx: Context

    fun init(c: Context) { ctx = c.applicationContext }

    private fun file(id: String) = File(File(ctx.filesDir, "netlib").apply { mkdirs() }, "$id.bin")

    /** Shows what's saved for [s] and searches it again when that's older than [maxAge] ms. */
    fun open(s: Server, maxAge: Long) {
        scope.launch {
            if (loaded.putIfAbsent(s.id, true) == null) load(s)
            if (System.currentTimeMillis() - of(s.id).checked > maxAge) scan(s)
        }
    }

    fun scan(s: Server) {
        synchronized(jobs) {
            if (jobs[s.id]?.isActive == true) return
            put(s.id) { it.copy(scanning = true, error = null) }
            jobs[s.id] = scope.launch {
                try { turn.withLock { search(s) } }
                catch (e: Throwable) {
                    put(s.id) { it.copy(scanning = false, error = if (e is CancellationException) null else "Couldn't look through ${s.name}.") }
                    if (e is CancellationException) throw e
                    AppLog.e("Network", "Looking through ${s.name} failed: ${e.message ?: e.javaClass.simpleName}")
                }
            }
        }
    }

    fun stop(id: String) { jobs.remove(id)?.cancel() }

    /** The server's address or login was edited: what was found before may not be there any more. */
    fun changed(id: String) { stop(id); put(id) { it.copy(checked = 0, error = null) } }

    fun forget(id: String) {
        stop(id)
        val gone = states.remove(id)?.videos.orEmpty().map { it.uri }
        loaded.remove(id); file(id).delete()
        scope.launch { NetThumbs.forget(ctx, gone) }
    }

    @Synchronized private fun put(id: String, change: (State) -> State) { states[id] = change(states[id] ?: State()) }

    private class Folder(val uri: String, val path: String, val depth: Int)

    private suspend fun search(s: Server) {
        val t0 = SystemClock.elapsedRealtime(); val now = System.currentTimeMillis()
        val before = of(s.id).videos
        val old = before.associateBy { it.uri }
        val found = LinkedHashMap<String, NetVideo>()
        val todo = ArrayDeque<Folder>().apply { add(Folder(s.rootUri(), "", 0)) }
        val visited = hashSetOf(s.rootUri())
        // a computer saved without a share lists its shares first: those don't count as a folder level
        val levels = if (s.proto == Proto.SMB && s.path.isBlank()) LEVELS + 1 else LEVELS
        var busy = 0; var folders = 0; var failed = 0; var inARow = 0; var rootSize = -1; var rootError: String? = null; var capped = false
        val lock = Any()
        // while it runs: what was known plus what's new, so nothing disappears under your finger
        fun merged(): List<NetVideo> = synchronized(lock) { if (old.isEmpty()) found.values.toList() else before.filter { it.uri !in found } + found.values }

        suspend fun visit(f: Folder, worker: Int) {
            while (PlayerController.isActive && PlayerController.playing) delay(700)
            val r = list(f.uri, s, worker)
            synchronized(lock) {
                folders++
                val all = r.getOrElse { e -> failed++; inARow++; if (f.depth == 0) rootError = if (e is java.io.IOException) "Couldn't reach ${s.name}. Is it switched on, and on the same network?" else e.message; return }
                inARow = 0
                if (f.depth == 0) rootSize = all.size
                val code = all.any { MediaKinds.ext(it.name) in CODE }
                for (e in all) when (e.kind) {
                    NetEntry.Kind.Folder -> {
                        val low = e.name.lowercase()
                        if (f.depth >= levels || low in SKIP || low.endsWith("$") || !visited.add(e.uri)) continue
                        if (visited.size > MAX_FOLDERS) { capped = true; continue }
                        todo += Folder(e.uri, if (f.path.isEmpty()) e.name else f.path + "/" + e.name, f.depth + 1)
                    }
                    NetEntry.Kind.Video -> {
                        val ext = MediaKinds.ext(e.name)
                        if (ext in NOT_FILMS || (ext == "ts" && code)) continue
                        if (found.size >= MAX_VIDEOS) { capped = true; continue }
                        val o = old[e.uri]
                        found[e.uri] = NetVideo(e.uri, e.name, f.path, e.size, o?.seen ?: now, o?.duration ?: 0, o?.width ?: 0, o?.height ?: 0)
                    }
                    else -> {}
                }
            }
        }

        coroutineScope {
            val show = launch { while (true) { delay(800); val m = merged(); put(s.id) { it.copy(videos = m) } } }
            coroutineScope {
                repeat(WORKERS) { w ->
                    launch {
                        while (true) {
                            val f = synchronized(lock) { if (inARow >= 5) null else todo.removeFirstOrNull()?.also { busy++ } }
                            if (f == null) { if (synchronized(lock) { busy == 0 || inARow >= 5 }) break; delay(30); continue }
                            try { visit(f, w) } finally { synchronized(lock) { busy-- } }
                        }
                    }
                }
            }
            show.cancel()
        }

        var error = when {
            rootError != null -> rootError
            rootSize == 0 && s.proto == Proto.SMB && s.path.isNotBlank() -> wrongShare(s) ?: return
            rootSize == 0 -> "Couldn't open ${s.name}, or it's empty. Is it switched on, and is the login right?"
            inARow >= 5 -> "${s.name} stopped answering part of the way through."
            else -> null
        }
        // libVLC reports a lost connection as an empty folder: before dropping videos, make sure the server still answers
        if (error == null && old.keys.any { it !in found } && list(s.rootUri(), s, 0).getOrNull().isNullOrEmpty())
            error = "${s.name} stopped answering part of the way through."
        val result = if (error == null && failed == 0) synchronized(lock) { found.values.toList() } else merged()
        put(s.id) { it.copy(videos = result.map(::withLearned), scanning = false, error = error, capped = capped,
            checked = if (error == null) System.currentTimeMillis() else it.checked) }
        save(s)
        val secs = (SystemClock.elapsedRealtime() - t0) / 1000.0
        val line = "Looked through ${s.name}: ${found.size} videos in $folders folders in ${"%.1f".format(secs)} s" + (if (failed > 0) ", $failed folders didn't answer" else "") + (error?.let { ". $it" } ?: "")
        if (error == null) AppLog.i("Network", line) else AppLog.w("Network", line)
    }

    /**
     * Nothing at the saved SMB address: look at what the computer really shares. A path that starts with the computer's name
     * ("NAS/Films" for the share Films on NAS) is put right and searched again (null); otherwise says what's wrong.
     */
    private suspend fun wrongShare(s: Server): String? {
        val shares = list(s.copy(path = "").rootUri(), s, 0).getOrNull().orEmpty().filter { it.dir }.map { it.name }.filter { !it.endsWith("$") }
        val parts = s.path.trim('/').split('/').filter { it.isNotEmpty() }
        fun shared(p: String?) = p != null && shares.any { it.equals(plainName(p), true) }
        if (shares.isEmpty() || parts.isEmpty() || shared(parts[0])) return "Couldn't open ${s.name}, or it's empty. Is it switched on, and is the login right?"
        if (!shared(parts.getOrNull(1))) return "${s.host} has no share called ${plainName(parts[0])}. It shares: ${shares.take(6).joinToString(", ")}."
        val fixed = s.copy(path = parts.drop(1).joinToString("/"))
        scope.launch(Dispatchers.Main) {
            if (Servers.byId(s.id) != s) { put(s.id) { it.copy(scanning = false) }; return@launch }
            AppLog.i("Network", "${s.name}: ${parts[0]} is the computer's name, not a share. Using ${plainName(fixed.path)}.")
            Servers.upsert(fixed); Nav.moved(s, fixed); open(fixed, 0)
        }
        return null
    }

    private suspend fun list(uri: String, s: Server, worker: Int): Result<List<NetEntry>> =
        if (s.proto == Proto.WEBDAV) WebDav.list(uri, s) else NetBrowser.list(ctx, uri, s, quiet = lib(worker))

    /** libVLC lists one folder at a time, so each worker has its own. No pop-ups: a refused login just finds nothing. */
    private fun lib(i: Int): LibVLC = synchronized(libs) { libs[i] ?: LibVLC(ctx, arrayListOf("--no-audio", "--no-video", "-q")).also { libs[i] = it } }

    // ── length and picture size, learned while taking the thumbnails ──

    private class Facts(val duration: Long, val width: Int, val height: Int)
    private val learnt = ConcurrentHashMap<String, Facts>()
    private var saving: Job? = null

    fun learned(uri: String, duration: Long, width: Int, height: Int) {
        learnt[uri] = Facts(duration, width, height)
        synchronized(learnt) {
            if (saving?.isActive == true) return
            // several at a time, so the list isn't rebuilt for every picture
            saving = scope.launch {
                delay(1500)
                Servers.list.toList().forEach { s ->
                    if (of(s.id).videos.any { v -> learnt[v.uri]?.let { it.duration != v.duration || it.width != v.width } == true }) {
                        put(s.id) { st -> st.copy(videos = st.videos.map(::withLearned)) }
                        if (!of(s.id).scanning) save(s)
                    }
                }
            }
        }
    }

    private fun withLearned(v: NetVideo) = learnt[v.uri]?.let { v.copy(duration = it.duration, width = it.width, height = it.height) } ?: v

    // ── saved copy ──

    private val disk = Mutex()

    private suspend fun save(s: Server) = disk.withLock {
        val st = of(s.id); val f = file(s.id); val tmp = File(f.path + ".tmp")
        runCatching {
            Sealed.writer(tmp).bufferedWriter().use { w ->
                w.write(listOf("1", s.rootUri(), st.checked).joinToString(SEP)); w.write("\n")
                st.videos.forEach { v -> w.write(listOf(v.uri, v.name, v.path, v.size, v.seen, v.duration, v.width, v.height).joinToString(SEP).replace('\n', ' ')); w.write("\n") }
            }
            if (Servers.byId(s.id) == null) tmp.delete() else { f.delete(); tmp.renameTo(f) }
        }.onFailure { tmp.delete(); AppLog.w("Network", "Couldn't save the videos found on ${s.name}: ${it.message}") }
    }

    private suspend fun load(s: Server) = withContext(Dispatchers.IO) {
        val f = file(s.id)
        if (!f.exists()) return@withContext
        runCatching {
            Sealed.reader(f).bufferedReader().useLines { lines ->
                val it = lines.iterator()
                val head = it.next().split(SEP)
                if (head[0] != "1" || head[1] != s.rootUri()) return@runCatching // the address was changed since
                val out = ArrayList<NetVideo>()
                while (it.hasNext()) {
                    val p = it.next().split(SEP); if (p.size < 8) continue
                    out += NetVideo(p[0], p[1], p[2], p[3].toLongOrNull() ?: 0, p[4].toLongOrNull() ?: 0, p[5].toLongOrNull() ?: 0, p[6].toIntOrNull() ?: 0, p[7].toIntOrNull() ?: 0)
                }
                put(s.id) { st -> st.copy(videos = out, checked = head[2].toLongOrNull() ?: 0) }
            }
        }.onFailure { AppLog.w("Network", "Couldn't open the saved list of ${s.name}: ${it.message}") }
        Unit
    }
}
