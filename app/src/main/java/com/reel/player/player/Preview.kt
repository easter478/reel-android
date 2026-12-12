package com.reel.player.player

import android.content.Context
import android.net.Uri
import com.reel.player.data.PlLibrary
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IVLCVout
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * The small preview player at the top of playlist lists: tap a channel and it plays there while the list
 * stays below to scroll. Its own MediaPlayer, so it never touches the full player's queue, history or
 * media session. Only one stream at a time: IPTV services often allow a single connection, so the preview
 * is released before the full-screen player opens.
 */
object Preview {
    /** Playlist id + item index of what's previewing, so the list can mark it. -1 when nothing is. */
    var playlistId by mutableStateOf<String?>(null); private set
    var key by mutableIntStateOf(-1); private set
    var title by mutableStateOf(""); private set
    var playing by mutableStateOf(false); private set
    var buffering by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null); private set
    var hasVideo by mutableStateOf(true); private set
    var muted by mutableStateOf(false); private set
    /** True from the tap until the first picture or sound arrives (slow live streams can take a while). */
    var loading by mutableStateOf(false); private set
    val active get() = key >= 0

    private const val OFFLINE = "This one didn't start. It may be offline right now."
    /** Where the preview is in the video, for the seek bar and for handing over to full screen. */
    var position by mutableLongStateOf(0L); private set
    var length by mutableLongStateOf(0L); private set
    /** The stream can jump to a time (films and episodes; live channels can't). */
    var seekable by mutableStateOf(false); private set
    /** Full screen should carry on from [position]: anything that can seek, whatever the playlist files it under. */
    val canHandOver get() = seekable && length > 0 && position > 0
    private var item: PlayItem? = null
    /** Saved spot to resume at; the server may ignore :start-time, so it's checked on the first time update. */
    private var startWanted = 0L
    private var jumpAt = 0L
    private var mp: MediaPlayer? = null
    private var layout: VLCVideoLayout? = null
    private var surfacesReady = false
    private var pending = false
    private val vout = object : IVLCVout.Callback {
        override fun onSurfacesCreated(v: IVLCVout) { surfacesReady = true; if (pending) { pending = false; mp?.play() } }
        override fun onSurfacesDestroyed(v: IVLCVout) { surfacesReady = false }
    }

    fun play(c: Context, playlist: String, index: Int, item: PlayItem) {
        val vlc = Engine.get(c.applicationContext)
        val p = mp ?: MediaPlayer(vlc).also { mp = it; it.setEventListener(::onEvent); it.vlcVout.addCallback(vout); layout?.let(::attachTo) }
        // the full player and the preview shouldn't both pull a stream
        if (PlayerController.isActive && PlayerController.playing) PlayerController.pause()
        remember()
        this.item = item; position = 0; length = 0; seekable = false; startWanted = 0
        playlistId = playlist; key = index; title = item.label
        error = null; buffering = true; playing = false; hasVideo = true; loading = true
        p.stop()
        val media = runCatching { Media(vlc, Uri.parse(item.uri)) }.getOrElse { error = "Couldn't open this one."; buffering = false; return }
        item.opts.forEach { media.addOption(it) }
        media.addOption(":network-caching=1500")
        // movies and episodes pick up where they were left
        if (!item.live && item.playlist != null) PlLibrary.spot(item.playlist, item.title)?.takeIf { it.partial }?.let {
            media.addOption(":start-time=${it.pos / 1000.0}"); startWanted = it.pos; position = it.pos
        }
        media.setHWDecoderEnabled(true, false)
        p.media = media
        media.release()
        p.volume = if (muted) 0 else 100
        if (surfacesReady) p.play() else pending = true
    }

    class Handoff(val player: MediaPlayer, val position: Long, val length: Long, val seekable: Boolean, val hasVideo: Boolean)

    /**
     * Full screen in place: the preview box grows to fill the screen and the phone turns, while the same player
     * keeps drawing into the same surface. Nothing reconnects and the decoder never restarts, so there is no
     * black gap. The full player's controls ([PlayerController]) drive it until Back hands it back here.
     */
    var full by mutableStateOf(false); private set
    /** The queue position full screen started on: Back gives the player back only if it's still that item. */
    private var fullIndex = -1
    /** The preview box's video layout, so full screen can put the picture back after the app was in the background. */
    val videoLayout: VLCVideoLayout? get() = layout

    fun enterFull(c: Context, queue: List<PlayItem>, at: Int): Boolean {
        val p = mp ?: return false
        if (full || error != null || loading || startWanted != 0L || layout == null) return false
        remember()
        p.setEventListener(null); p.vlcVout.removeCallback(vout)
        mp = null; pending = false
        fullIndex = at
        PlayerController.adopt(c, queue, at, Handoff(p, position, length, seekable, hasVideo))
        // full screen means "watch it": a paused preview starts again (and its picture is redrawn at full size)
        if (!p.isPlaying) PlayerController.play()
        full = true
        return true
    }

    /** Back from full screen: the same film keeps playing in the box; a different one (or the end) closes it. */
    fun exitFull() {
        if (!full) return
        full = false
        val same = PlayerController.isActive && PlayerController.index == fullIndex && !PlayerController.ended && PlayerController.error == null
        val h = if (same) PlayerController.giveBack() else null
        fullIndex = -1
        if (h == null) { PlayerController.release(); stop(); return }
        val p = h.player
        mp = p.apply { setEventListener(::onEvent); vlcVout.addCallback(vout) }
        surfacesReady = p.vlcVout.areViewsAttached()
        if (!surfacesReady) layout?.let(::attachTo)
        position = p.time.coerceAtLeast(0); length = h.length; seekable = h.seekable; hasVideo = h.hasVideo
        playing = p.isPlaying; buffering = false; loading = false; error = null
        p.volume = if (muted) 0 else 100
        p.videoScale = MediaPlayer.ScaleType.SURFACE_BEST_FIT
    }

    fun seekTo(ms: Long) {
        val p = mp ?: return
        val t = ms.coerceIn(0, if (length > 0) length else Long.MAX_VALUE)
        p.setTime(t, false); position = t
    }

    fun toggle() { val p = mp ?: return; if (p.isPlaying) p.pause() else p.play() }
    fun toggleMute() { muted = !muted; mp?.volume = if (muted) 0 else 100 }

    /** The preview box is on screen: draw into it. */
    fun attach(l: VLCVideoLayout) { layout = l; mp?.let { attachTo(l) } }
    private fun attachTo(l: VLCVideoLayout) {
        val p = mp ?: return
        if (p.vlcVout.areViewsAttached()) p.detachViews()
        // with the subtitle surface, so full screen in place can show subtitles too
        p.attachViews(l, null, true, false)
        p.videoScale = MediaPlayer.ScaleType.SURFACE_BEST_FIT
    }
    fun detach(l: VLCVideoLayout) {
        if (layout !== l) return
        layout = null; surfacesReady = false
        mp?.let { if (it.vlcVout.areViewsAttached()) it.detachViews() }
    }

    /** Stops and frees the stream (leaving the screen, opening full screen, app in the background). */
    fun stop() {
        if (full) { full = false; fullIndex = -1; PlayerController.release() }
        remember()
        item = null
        pending = false
        mp?.let { it.setEventListener(null); it.vlcVout.removeCallback(vout); it.stop(); if (it.vlcVout.areViewsAttached()) it.detachViews(); it.release() }
        mp = null; surfacesReady = false
        playlistId = null; key = -1; title = ""; playing = false; buffering = false; error = null; loading = false
    }

    /** A movie watched for a while in the preview counts toward Continue watching. */
    private fun remember() {
        val it = item ?: return
        if (it.playlist != null && !it.live && length > 0 && position > 60_000) PlLibrary.record(it.playlist, it.title, it.kind, position, length)
    }

    private fun onEvent(e: MediaPlayer.Event) {
        when (e.type) {
            MediaPlayer.Event.LengthChanged -> length = e.lengthChanged
            MediaPlayer.Event.SeekableChanged -> seekable = e.seekable
            MediaPlayer.Event.Playing -> { playing = true; buffering = false }
            // events from the previous channel can land after the new one starts, so ask the player itself
            MediaPlayer.Event.Paused, MediaPlayer.Event.Stopped -> playing = mp?.isPlaying == true
            MediaPlayer.Event.TimeChanged -> if (startWanted > 0) {
                // still covered (loading): jump to the saved spot if the server started at 0:00, then show it
                val want = startWanted; val p = mp
                if (e.timeChanged + 5000 < want && p != null && p.isSeekable) { startWanted = -want; jumpAt = System.currentTimeMillis(); p.volume = 0; p.setTime(want, false); return }
                if (e.timeChanged + 5000 >= want || p?.isSeekable != true) startWanted = 0
                if (e.timeChanged > 0) position = e.timeChanged
            } else if (startWanted < 0) {
                // jump sent: wait until it lands
                if (e.timeChanged + 5000 < -startWanted && System.currentTimeMillis() - jumpAt < 15_000) return
                startWanted = 0; mp?.volume = if (muted) 0 else 100; position = e.timeChanged
            } else if (e.timeChanged > 0) position = e.timeChanged
        }
        when (e.type) {
            MediaPlayer.Event.TimeChanged -> if (loading || !playing) { if (mp?.isPlaying == true) { playing = true; loading = false; buffering = false } }
            MediaPlayer.Event.Buffering -> buffering = e.buffering < 100f
            MediaPlayer.Event.Vout -> hasVideo = e.voutCount > 0
            // a stream that ends before it ever showed anything never really started
            MediaPlayer.Event.EndReached -> { playing = false; buffering = false; if (loading) { error = OFFLINE; explain() }; loading = false }
            MediaPlayer.Event.EncounteredError -> { playing = false; buffering = false; loading = false; error = OFFLINE; explain() }
        }
    }

    /** Ask the server why the stream didn't start ("Refused by the server (401)") and show that instead. */
    private fun explain() {
        val it = item ?: return
        Thread {
            val r = com.reel.player.data.Validity.refusal(it.uri) ?: return@Thread
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                if (item == it && error != null) {
                    error = r.first
                    com.reel.player.data.AppLog.e("Preview", "\"${it.title}\": ${r.second}")
                }
            }
        }.start()
    }
}
