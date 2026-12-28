package com.reel.player.ui

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.LruCache
import android.util.Size
import android.graphics.BitmapFactory
import com.reel.player.net.NetThumbs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/**
 * Thumbnails for phone videos: the MediaStore thumbnail first (fast, cached by Android), then a frame grab
 * at 15 % of the way in. Files neither can decode keep the gradient placeholder.
 */
object Thumbs {
    private val cache = LruCache<String, Bitmap>(160)
    private val misses = HashSet<String>()
    private val gate = Semaphore(3)

    fun cached(uri: Uri): Bitmap? = cache.get(uri.toString())
    fun missed(uri: Uri) = synchronized(misses) { uri.toString() in misses }
    /** Try again for pictures that couldn't be taken before (the server may have been off). */
    fun retry() = synchronized(misses) { misses.clear() }

    suspend fun load(ctx: Context, uri: Uri): Bitmap? {
        val key = uri.toString()
        cache.get(key)?.let { return it }
        if (missed(uri)) return null
        // videos on a share: Android can't open those, libVLC takes the picture
        if (NetThumbs.handles(uri)) return NetThumbs.load(ctx, uri).also { b -> if (b != null) cache.put(key, b) else synchronized(misses) { misses += key } }
        return gate.withPermit {
            withContext(Dispatchers.IO) {
                val bmp = (if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) runCatching { ctx.contentResolver.loadThumbnail(uri, Size(512, 288), null) }.getOrNull() else null)
                    ?: runCatching {
                        MediaMetadataRetriever().useCompat { r ->
                            r.setDataSource(ctx, uri)
                            val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                            r.getScaledFrameAtTime(dur * 150, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 512, 288)
                        }
                    }.getOrNull()
                if (bmp != null) cache.put(key, bmp) else synchronized(misses) { misses += key }
                bmp
            }
        }
    }

    // ── moving thumbnails: frames from 10 % to 90 % of the way in ──

    const val FRAMES = 9
    /** One frame and where it is in the video, 0…1. */
    class Frame(val bmp: Bitmap, val pos: Float)
    private const val DISK_LIMIT = 80L * 1024 * 1024
    private val frameCache = object : LruCache<String, List<Frame>>(48 * 1024 * 1024) {
        override fun sizeOf(key: String, value: List<Frame>) = value.sumOf { it.bmp.allocationByteCount }.coerceAtLeast(1)
    }
    private val noFrames = HashSet<String>()
    private val frameGate = Semaphore(2)
    private val locks = HashMap<String, Mutex>()
    private fun lockFor(key: String) = synchronized(locks) { locks.getOrPut(key) { Mutex() } }

    fun cachedFrames(uri: Uri): List<Frame>? = frameCache.get(uri.toString())

    /**
     * Frames spread across the video, for thumbnails that flip through it. Taken once with MediaMetadataRetriever,
     * then kept as small JPEGs in the cache folder (cleared by Android when space runs low, trimmed here past 80 MB).
     * [emit] gets the frames found so far each time one more is ready, on the main thread.
     */
    suspend fun frames(ctx: Context, uri: Uri, emit: (List<Frame>) -> Unit) {
        val key = uri.toString()
        frameCache.get(key)?.let { emit(it); return }
        if (synchronized(noFrames) { key in noFrames } || NetThumbs.handles(uri)) return // one still picture for videos on a share
        // one grab per video even when two tiles show it (Spotlight shows the same video twice)
        lockFor(key).withLock { frameGate.withPermit {
            frameCache.get(key)?.let { withContext(Dispatchers.Main) { emit(it) }; return@withPermit }
            val dir = File(ctx.cacheDir, "frames").apply { mkdirs() }
            val h = MessageDigest.getInstance("SHA-1").digest(key.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
            val done = File(dir, "$h.done")
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.RGB_565 }
            val fromDisk = withContext(Dispatchers.IO) {
                // "v2:1,2,5,9" = which tenths of the video the saved frames are from
                val txt = runCatching { done.readText().trim() }.getOrNull()?.takeIf { it.startsWith("v2:") } ?: return@withContext null
                val ks = txt.removePrefix("v2:").split(',').mapNotNull { it.toIntOrNull() }
                ks.mapIndexedNotNull { i, k -> File(dir, "$h-$i.jpg").takeIf(File::exists)?.let { f -> BitmapFactory.decodeFile(f.path, opts) }?.let { Frame(it, k / (FRAMES + 1f)) } }
                    .takeIf { it.size == ks.size }?.also { done.setLastModified(System.currentTimeMillis()) }
            }
            if (fromDisk != null) {
                if (fromDisk.isEmpty()) synchronized(noFrames) { noFrames += key } else frameCache.put(key, fromDisk)
                withContext(Dispatchers.Main) { if (fromDisk.isNotEmpty()) emit(fromDisk) }
                return@withPermit
            }
            val got = ArrayList<Frame>()
            val ks = ArrayList<Int>()
            withContext(Dispatchers.IO) {
                runCatching {
                    MediaMetadataRetriever().useCompat { r ->
                        r.setDataSource(ctx, uri)
                        val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                        if (dur < 2000) return@useCompat
                        var fails = 0
                        for (k in 1..FRAMES) {
                            ensureActive()
                            val us = dur * 1000 * k / (FRAMES + 1)
                            fun grab(opt: Int) = r.getScaledFrameAtTime(us, opt, 384, 216)?.let { raw -> (raw.copy(Bitmap.Config.RGB_565, false) ?: raw).also { if (it !== raw) raw.recycle() } }
                            var b = grab(MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            if (b == null) { if (++fails >= 2) break else continue } // the phone can't decode this file
                            fails = 0
                            // short clips have few keyframes, so the nearest one repeats: take the exact frame instead
                            val prev = got.lastOrNull()?.bmp
                            if (prev != null && b.sameAs(prev)) {
                                b.recycle()
                                b = grab(MediaMetadataRetriever.OPTION_CLOSEST)?.takeUnless { it.sameAs(prev) } ?: continue
                            }
                            runCatching { File(dir, "$h-${got.size}.jpg").outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 80, it) } }
                            got += Frame(b, k / (FRAMES + 1f)); ks += k
                            val snap = got.toList()
                            withContext(Dispatchers.Main) { emit(snap) }
                        }
                    }
                }
                ensureActive()
                if (got.size < 2) synchronized(noFrames) { noFrames += key } else frameCache.put(key, got.toList())
                runCatching { done.writeText("v2:" + if (got.size < 2) "" else ks.joinToString(",")) }
                trim(dir)
            }
        } }
    }

    private fun trim(dir: File) {
        val files = dir.listFiles() ?: return
        var total = files.sumOf { it.length() }
        if (total <= DISK_LIMIT) return
        // whole videos at a time, least recently used first
        val groups = files.groupBy { it.name.substringBefore('-').substringBefore('.') }
            .entries.sortedBy { (_, fs) -> fs.firstOrNull { it.name.endsWith(".done") }?.lastModified() ?: 0L }
        for ((_, fs) in groups) {
            if (total <= DISK_LIMIT * 3 / 4) break
            fs.forEach { total -= it.length(); it.delete() }
        }
    }
}

/** MediaMetadataRetriever is only AutoCloseable from Android 10; Fire OS 7 is Android 9. */
private inline fun <T> MediaMetadataRetriever.useCompat(block: (MediaMetadataRetriever) -> T): T =
    try { block(this) } finally { runCatching { release() } }
