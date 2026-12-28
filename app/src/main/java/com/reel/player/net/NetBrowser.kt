package com.reel.player.net

import android.content.Context
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import androidx.compose.runtime.mutableStateListOf
import com.reel.player.data.MediaKinds
import com.reel.player.data.Proto
import com.reel.player.data.Server
import com.reel.player.player.Engine
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.MediaBrowser

data class NetEntry(val name: String, val uri: String, val dir: Boolean, val size: Long = 0, val kind: Kind = Kind.Other) {
    enum class Kind { Folder, Video, Audio, Subtitle, Server, Other }
}

private val thread by lazy { HandlerThread("reel-browse").apply { start() } }
private val handler by lazy { Handler(thread.looper) }

private fun nameOf(m: IMedia): String {
    val t = m.getMeta(IMedia.Meta.Title)
    val seg = m.uri?.lastPathSegment
    return (t?.takeIf { it.isNotBlank() } ?: seg ?: m.uri?.host ?: "?").trimEnd('/')
}

/** Undoes %20 and the like, but leaves a name alone that simply has a % in it ("100% real.mkv"). */
fun plainName(s: String): String = if (Regex("%(?![0-9A-Fa-f]{2})").containsMatchIn(s)) s else Uri.decode(s)

private fun kindOf(name: String, type: Int): NetEntry.Kind = when {
    type == IMedia.Type.Directory -> NetEntry.Kind.Folder
    MediaKinds.isVideo(name) -> NetEntry.Kind.Video
    MediaKinds.isAudio(name) -> NetEntry.Kind.Audio
    MediaKinds.isSubtitle(name) -> NetEntry.Kind.Subtitle
    else -> NetEntry.Kind.Other
}

/** Browses smb:// nfs:// upnp:// folders with libVLC's MediaBrowser (the same code VLC uses). */
object NetBrowser {
    /** [quiet]: another libVLC to use for background searching, which never asks for a login on screen. */
    suspend fun list(ctx: Context, uri: String, server: Server?, quiet: LibVLC? = null): Result<List<NetEntry>> = withContext(Dispatchers.IO) {
        if (quiet == null) server?.let { Engine.loginContext = it.proto to it.host } ?: run {
            Uri.parse(uri).let { u -> if (u.scheme == "smb") Engine.loginContext = Proto.SMB to (u.host ?: "") }
        }
        val vlc = quiet ?: Engine.get(ctx)
        // About one listing in fifty never reports its end (a lost event inside libVLC), so ask again after a few silent
        // seconds. The last try waits long enough for a NAS to wake its drives.
        for (silence in longArrayOf(4_000, 8_000, 25_000)) attempt(vlc, uri, server, quiet == null, silence)?.let { return@withContext Result.success(sortEntries(it)) }
        Result.failure(Exception("The server didn't answer in time."))
    }

    /**
     * One listing, or null when nothing was heard for [silence] ms. It reads the folder as a media item and takes its
     * children when libVLC says it's done; libVLC's own MediaBrowser class lost that signal far too often.
     */
    private suspend fun attempt(vlc: LibVLC, uri: String, server: Server?, ask: Boolean, silence: Long): List<NetEntry>? {
        val done = CompletableDeferred<Unit>()
        val media = Media(vlc, Uri.parse(uri))
        try {
            Engine.applyLogin(media, uri, server)
            media.addOption(":ignore-filetypes=")
            media.addOption(":no-sub-autodetect-file")
            media.setEventListener { e -> if (e.type == IMedia.Event.ParsedChanged) done.complete(Unit) }
            if (!media.parseAsync(IMedia.Parse.ParseNetwork or (if (ask) IMedia.Parse.DoInteract else 0), 0)) return emptyList()
            var heard = SystemClock.elapsedRealtime()
            while (withTimeoutOrNull(500) { done.await() } == null) {
                if (ask && Engine.prompt != null) heard = SystemClock.elapsedRealtime() // someone is typing a login
                if (SystemClock.elapsedRealtime() - heard > silence) return null
            }
            val children = media.subItems()
            try {
                return (0 until children.count).mapNotNull { i ->
                    val m = children.getMediaAt(i) ?: return@mapNotNull null
                    try {
                        val u = m.uri?.toString() ?: return@mapNotNull null
                        val n = plainName(nameOf(m))
                        if (n.startsWith(".")) null else NetEntry(n, u, m.type == IMedia.Type.Directory, kind = kindOf(n, m.type))
                    } finally { m.release() }
                }
            } finally { children.release() }
        } finally { media.setEventListener(null); media.release() }
    }

    fun sortEntries(l: List<NetEntry>) = l.sortedWith(compareBy<NetEntry>({ !it.dir }, { it.name.lowercase() }))
}

/** Finds SMB hosts (NetBIOS/mDNS) and DLNA media servers on the local network while the Network tab is open. */
object Discovery {
    val found = mutableStateListOf<NetEntry>()
    private var browser: MediaBrowser? = null
    private var lock: WifiManager.MulticastLock? = null

    fun start(ctx: Context) {
        if (browser != null) return
        runCatching {
            lock = (ctx.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager)
                .createMulticastLock("reel-discovery").apply { setReferenceCounted(false); acquire() }
        }
        val vlc = Engine.get(ctx)
        handler.post {
            browser = MediaBrowser(vlc, object : MediaBrowser.EventListener {
                override fun onMediaAdded(index: Int, m: IMedia) {
                    val u = m.uri?.toString() ?: return
                    val n = nameOf(m)
                    val e = NetEntry(n, u, true, kind = NetEntry.Kind.Server)
                    android.os.Handler(android.os.Looper.getMainLooper()).post { if (found.none { it.uri == u }) found += e }
                }
                override fun onMediaRemoved(index: Int, m: IMedia) {
                    val u = m.uri?.toString() ?: return
                    android.os.Handler(android.os.Looper.getMainLooper()).post { found.removeAll { it.uri == u } }
                }
                override fun onBrowseEnd() {}
            }, handler).also { it.discoverNetworkShares() }
        }
    }

    fun stop() {
        handler.post { browser?.release(); browser = null }
        runCatching { lock?.release() }; lock = null
    }

    fun protoOf(uri: String): Proto? = when (Uri.parse(uri).scheme) {
        "smb" -> Proto.SMB; "nfs" -> Proto.NFS; "upnp" -> Proto.DLNA; "http", "https" -> Proto.WEBDAV; else -> null
    }
}
