package com.reel.player.net

import android.content.Context
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.HandlerThread
import androidx.compose.runtime.mutableStateListOf
import com.reel.player.data.MediaKinds
import com.reel.player.data.Proto
import com.reel.player.data.Server
import com.reel.player.player.Engine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.videolan.libvlc.Media
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.MediaBrowser
import kotlin.coroutines.resume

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

private fun kindOf(name: String, type: Int): NetEntry.Kind = when {
    type == IMedia.Type.Directory -> NetEntry.Kind.Folder
    MediaKinds.isVideo(name) -> NetEntry.Kind.Video
    MediaKinds.isAudio(name) -> NetEntry.Kind.Audio
    MediaKinds.isSubtitle(name) -> NetEntry.Kind.Subtitle
    else -> NetEntry.Kind.Other
}

/** Browses smb:// nfs:// upnp:// folders with libVLC's MediaBrowser (the same code VLC uses). */
object NetBrowser {
    suspend fun list(ctx: Context, uri: String, server: Server?): Result<List<NetEntry>> = withContext(Dispatchers.IO) {
        server?.let { Engine.loginContext = it.proto to it.host } ?: run {
            Uri.parse(uri).let { u -> if (u.scheme == "smb") Engine.loginContext = Proto.SMB to (u.host ?: "") }
        }
        val vlc = Engine.get(ctx)
        val result = withTimeoutOrNull(25_000) {
            suspendCancellableCoroutine<List<NetEntry>> { cont ->
                val found = ArrayList<NetEntry>()
                var browser: MediaBrowser? = null
                val media = Media(vlc, Uri.parse(uri))
                Engine.applyLogin(media, uri, server)
                browser = MediaBrowser(vlc, object : MediaBrowser.EventListener {
                    override fun onMediaAdded(index: Int, m: IMedia) {
                        val u = m.uri?.toString() ?: return
                        val n = Uri.decode(nameOf(m))
                        if (n.startsWith(".")) return
                        found += NetEntry(n, u, m.type == IMedia.Type.Directory, kind = kindOf(n, m.type))
                    }
                    override fun onMediaRemoved(index: Int, m: IMedia) {}
                    override fun onBrowseEnd() {
                        handler.post { browser?.release(); browser = null }
                        if (cont.isActive) cont.resume(found.toList())
                    }
                }, handler)
                handler.post { browser?.browse(media, MediaBrowser.Flag.Interact or MediaBrowser.Flag.NoSlavesAutodetect); media.release() }
                cont.invokeOnCancellation { handler.post { browser?.release(); browser = null } }
            }
        }
        if (result == null) Result.failure(Exception("The server didn't answer in time.")) else Result.success(sortEntries(result))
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
