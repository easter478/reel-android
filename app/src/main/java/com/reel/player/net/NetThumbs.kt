package com.reel.player.net

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.view.PixelCopy
import android.view.Surface
import com.reel.player.data.NetLibrary
import com.reel.player.data.Proto
import com.reel.player.data.Servers
import com.reel.player.player.Engine
import com.reel.player.player.PlayerController
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.resume

/**
 * Pictures for videos on a share. Android can't open smb:// or nfs:// files, so a silent libVLC player opens the file,
 * starts 15 % of the way in and the first picture it draws is copied. Each one is kept as a small JPEG in the cache
 * folder, so it's only taken once. The file's length and size in pixels are learned on the way.
 */
object NetThumbs {
    private class Shot(val bmp: Bitmap?, val duration: Long, val width: Int, val height: Int)

    private const val DISK_LIMIT = 150L * 1024 * 1024
    private val gate = Semaphore(2)
    private val thread by lazy { HandlerThread("reel-net-thumbs").apply { start() } }
    private val handler by lazy { Handler(thread.looper) }
    private var vlc: LibVLC? = null

    /** Its own quiet libVLC: no sound, no subtitles, and no login or error pop-ups. */
    @Synchronized private fun lib(ctx: Context) = vlc ?: LibVLC(ctx.applicationContext, arrayListOf(
        "--no-audio", "--no-spu", "--no-osd", "--no-video-title-show", "--no-sub-autodetect-file", "--no-stats",
        "--network-caching=600", "--input-fast-seek", "--avcodec-fast", "-q")).also { vlc = it }

    fun handles(uri: Uri): Boolean = when (uri.scheme) {
        "smb", "nfs" -> true
        "http", "https" -> Servers.forUri(uri.toString()) != null
        else -> false
    }

    private fun dir(ctx: Context) = File(ctx.cacheDir, "net-thumbs").apply { mkdirs() }
    private fun fileFor(ctx: Context, key: String) =
        File(dir(ctx), MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(24) + ".jpg")

    suspend fun load(ctx: Context, uri: Uri): Bitmap? {
        val key = uri.toString()
        val f = fileFor(ctx, key)
        withContext(Dispatchers.IO) {
            if (f.exists()) BitmapFactory.decodeFile(f.path)?.also { f.setLastModified(System.currentTimeMillis()) } else null
        }?.let { return it }
        return gate.withPermit {
            // a film that's playing needs the network more than the list behind it does
            while (PlayerController.isActive && PlayerController.playing) delay(700)
            val s = grab(ctx, uri)
            if (s.duration > 0 || s.width > 0) NetLibrary.learned(key, s.duration, s.width, s.height)
            s.bmp?.also { b ->
                withContext(Dispatchers.IO) { runCatching { f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 82, it) }; trim(ctx) } }
            }
        }
    }

    /** Deletes the pictures of [uris] (their server was removed). */
    fun forget(ctx: Context, uris: List<String>) { uris.forEach { fileFor(ctx, it).delete() } }

    private fun trim(ctx: Context) {
        val files = dir(ctx).listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= DISK_LIMIT) return
        for (f in files.sortedBy { it.lastModified() }) { if (total <= DISK_LIMIT * 3 / 4) break; total -= f.length(); f.delete() }
    }

    private suspend fun grab(ctx: Context, uri: Uri): Shot = withContext(Dispatchers.IO) {
        val lib = lib(ctx)
        val server = Servers.forUri(uri.toString())
        val link = if (server?.proto == Proto.WEBDAV) Uri.parse(WebDav.playUrl(uri.toString(), server)) else uri
        fun media() = Media(lib, link).also { Engine.applyLogin(it, uri.toString(), server); it.setHWDecoderEnabled(false, false) }

        var dur = 0L; var w = 0; var h = 0; var shape = 16 / 9f
        // asked twice: now and then libVLC never says it's done
        var probe = media()
        var ok = parsed(probe, 5_000)
        if (ok == null) { probe.setEventListener(null); probe.release(); probe = media(); ok = parsed(probe, 12_000) }
        try {
            if (ok != true) return@withContext Shot(null, 0, 0, 0)
            dur = probe.duration.coerceAtLeast(0)
            val v = (0 until probe.trackCount).firstNotNullOfOrNull { i -> (probe.getTrack(i) as? IMedia.VideoTrack)?.takeIf { it.width > 0 && it.height > 0 } }
            if (v != null) {
                val turned = v.orientation >= IMedia.VideoTrack.Orientation.LeftTop
                w = if (turned) v.height else v.width; h = if (turned) v.width else v.height
                val sar = if (v.sarNum > 0 && v.sarDen > 0) v.sarNum.toFloat() / v.sarDen else 1f
                shape = (if (turned) v.height / (v.width * sar) else v.width * sar / v.height).coerceIn(.4f, 2.8f)
            }
        } finally { probe.setEventListener(null); probe.release() }

        // the surface has the film's own shape, so the picture has no black bars
        val sw: Int; val sh: Int
        if (shape >= 1f) { sw = 512; sh = (512 / shape).toInt() and 1.inv() } else { sh = 512; sw = (512 * shape).toInt() and 1.inv() }
        var bmp = frame(lib, ::media, dur * 15 / 100, sw, sh)
        // a fade or a dark scene: look further in
        for (at in intArrayOf(40, 65)) {
            if (bmp == null || dur < 20_000 || !dark(bmp)) break
            bmp = frame(lib, ::media, dur * at / 100, sw, sh) ?: break
        }
        Shot(bmp, dur, w, h)
    }

    /** True once the file's details are known, false if it can't be read, null when nothing was heard for [wait] ms. */
    private suspend fun parsed(m: Media, wait: Long): Boolean? {
        val done = CompletableDeferred<Boolean>()
        m.setEventListener { e -> if (e.type == IMedia.Event.ParsedChanged) done.complete(e.parsedStatus == IMedia.ParsedStatus.Done) }
        if (!m.parseAsync(IMedia.Parse.ParseNetwork, wait.toInt())) return false
        return withTimeoutOrNull(wait + 1_000) { done.await() }
    }

    /** The first picture drawn when playing from [atMs], or null when nothing was drawn in time. */
    private suspend fun frame(lib: LibVLC, media: () -> Media, atMs: Long, w: Int, h: Int): Bitmap? {
        val texture = SurfaceTexture(false).apply { setDefaultBufferSize(w, h) }
        val surface = Surface(texture)
        val drawn = CompletableDeferred<Boolean>()
        texture.setOnFrameAvailableListener({ drawn.complete(true) }, handler)
        val p = MediaPlayer(lib)
        try {
            p.setEventListener { e -> if (e.type == MediaPlayer.Event.EncounteredError || e.type == MediaPlayer.Event.EndReached) drawn.complete(false) }
            withContext(Dispatchers.Main) { p.vlcVout.setVideoSurface(surface, null); p.vlcVout.setWindowSize(w, h); p.vlcVout.attachViews() }
            val m = media()
            if (atMs > 0) m.addOption(":start-time=${atMs / 1000.0}")
            p.media = m; m.release()
            p.play()
            if (withTimeoutOrNull(14_000) { drawn.await() } != true) return null
            return suspendCancellableCoroutine { c ->
                val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                PixelCopy.request(surface, b, { r -> if (c.isActive) c.resume(if (r == PixelCopy.SUCCESS) b else null) }, handler)
            }
        } finally {
            withContext(NonCancellable + Dispatchers.IO) {
                p.setEventListener(null)
                // the surface goes first: a player waiting for a free buffer would otherwise never stop
                surface.release(); texture.release()
                p.stop()
                withContext(Dispatchers.Main) { p.vlcVout.detachViews() }
                p.release()
            }
        }
    }

    private fun dark(b: Bitmap): Boolean {
        var sum = 0L; var n = 0
        for (y in 1..9) for (x in 1..16) {
            val c = b.getPixel(b.width * x / 17, b.height * y / 10)
            sum += (Color.red(c) * 299 + Color.green(c) * 587 + Color.blue(c) * 114) / 1000; n++
        }
        return sum / n < 16
    }
}
