package com.reel.player.player

import com.reel.player.data.AppLog
import com.reel.player.data.PlLibrary

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import com.reel.player.data.Decoder
import com.reel.player.data.Fmt
import com.reel.player.data.History
import com.reel.player.data.MediaKinds
import com.reel.player.data.Prefs
import com.reel.player.data.Proto
import com.reel.player.data.Servers
import com.reel.player.data.Watched
import com.reel.player.net.WebDav
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.interfaces.IMedia
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * One thing to play. [opts] are extra libVLC media options (an M3U entry's user agent or referrer).
 * [keepHistory] is false for playlist items: their links often carry an IPTV login, so they never go into history.json.
 */
data class PlayItem(
    val uri: String, val title: String, val serverId: String? = null, val opts: List<String> = emptyList(), val keepHistory: Boolean = true,
    /** Playlist items: which playlist, what kind ([com.reel.player.data.PlKind] ordinal), TV guide key, logo. */
    val playlist: String? = null, val kind: Int = -1, val epg: String = "", val logo: String = "",
    /** Start here instead of the saved spot (handing over from the preview). */
    val startMs: Long = -1,
    /** Length already known from the preview, so the seek bar is right before the stream reports it. */
    val lengthHint: Long = 0,
) {
    val live get() = playlist != null && kind == com.reel.player.data.PlKind.Live.ordinal
    val episode get() = playlist != null && kind == com.reel.player.data.PlKind.Series.ordinal
    /** Title to show: a file name loses its media extension; other titles ("5.1 Surround") stay whole. */
    val label: String get() = if (MediaKinds.isPlayable(title)) title.substringBeforeLast('.').ifEmpty { title } else title
}

data class Track(val id: Int, val name: String)

/** What's inside the file, for the Info panel. */
data class StreamInfo(val video: List<String>, val audio: List<String>, val subs: List<String>, val bitrate: Float, val dropped: Int)

/** Hands a queue from a screen to the player activity (lists can be too big for an Intent). */
object PlayQueue {
    var items: List<PlayItem> = emptyList()
    var index: Int = 0
}

/**
 * Owns the libVLC MediaPlayer for the whole app, so playback can continue in the background or in
 * picture-in-picture while the activity comes and goes.
 */
private const val UP_NEXT_MS = 8000L

object PlayerController {
    @Volatile var isActive = false; private set
    private var mp: MediaPlayer? = null
    private var app: Context? = null
    private var pfd: ParcelFileDescriptor? = null
    private var session: MediaSessionCompat? = null
    private var softwareRetry = false
    private var lastSaved = 0L
    /** Where this item should start; checked on the first time update in case the server ignored :start-time. */
    private var startWanted = 0L
    private var landSeekSent = false
    /**
     * True while the player is getting to [startWanted] (handing over from the preview, resuming). Some IPTV servers
     * ignore :start-time and send the film from 0:00 first: meanwhile the picture is covered, the sound is off and the
     * seek bar stays on the spot, so the jump isn't seen.
     */
    var landing by mutableStateOf(false); private set
    private val landTimeout = Runnable { finishLanding() }
    private fun finishLanding() {
        main.removeCallbacks(landTimeout)
        if (!landing && startWanted == 0L) return
        landing = false; startWanted = 0; landSeekSent = false
        mp?.volume = 100
    }
    /** Called on Playing and each time update while landing. Returns true while still on the way. */
    private fun land(p: MediaPlayer, now: Long): Boolean {
        val want = startWanted
        if (want <= 0) return false
        if (now + 5000 >= want) { finishLanding(); return false }
        if (!landSeekSent && p.isSeekable) { landSeekSent = true; p.setTime(want, false) }
        else if (!p.isSeekable && now > 0) { finishLanding(); return false } // can't jump: play from where it is
        p.volume = 0
        time = want
        return true
    }
    private var focus: AudioFocusRequest? = null
    private var pausedByFocus = false

    var items by mutableStateOf<List<PlayItem>>(emptyList()); private set
    var index by mutableIntStateOf(0); private set
    val current: PlayItem? get() = items.getOrNull(index)
    var playing by mutableStateOf(false); private set
    var buffering by mutableFloatStateOf(100f); private set
    var time by mutableLongStateOf(0L); private set
    var length by mutableLongStateOf(0L); private set
    var seekable by mutableStateOf(true); private set
    var hasVideo by mutableStateOf(true); private set
    var videoW by mutableIntStateOf(0); private set
    var videoH by mutableIntStateOf(0); private set
    var rate by mutableFloatStateOf(1f); private set
    var scale by mutableStateOf(MediaPlayer.ScaleType.SURFACE_BEST_FIT); private set
    var audioTracks by mutableStateOf<List<Track>>(emptyList()); private set
    var spuTracks by mutableStateOf<List<Track>>(emptyList()); private set
    var audioTrack by mutableIntStateOf(-1); private set
    var spuTrack by mutableIntStateOf(-1); private set
    var chapters by mutableStateOf<List<MediaPlayer.Chapter>>(emptyList()); private set
    var audioDelay by mutableLongStateOf(0L); private set
    var spuDelay by mutableLongStateOf(0L); private set
    var error by mutableStateOf<String?>(null)
    var ended by mutableStateOf(false)
    var badge by mutableStateOf(""); private set
    var sleepAt by mutableLongStateOf(0L); private set
    var sleepAtEnd by mutableStateOf(false); private set
    var decodedBy by mutableStateOf(""); private set
    /** When the next episode starts on its own (epoch ms), 0 = no countdown. */
    var upNextAt by mutableLongStateOf(0L); private set
    /** Bumped when a live channel changes, so the player can show the channel banner. */
    var channelTick by mutableIntStateOf(0); private set
    private var liveRetries = 0
    private val upNext = Runnable { if (upNextAt > 0) { upNextAt = 0; load(index + 1) } }

    // Software-decoded video (AV1 via dav1d, for example) can lose a race with the video surface: if the first
    // picture arrives before the SurfaceView exists, libVLC gives up on video for that file. So while the player
    // screen is on its way, play() waits for the surfaces (or 1.5 s at most).
    private var viewWanted = false
    private var surfacesReady = false
    private var pendingPlay = false
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private val vout = object : org.videolan.libvlc.interfaces.IVLCVout.Callback {
        override fun onSurfacesCreated(v: org.videolan.libvlc.interfaces.IVLCVout) { surfacesReady = true; if (pendingPlay) { pendingPlay = false; mp?.play() } }
        override fun onSurfacesDestroyed(v: org.videolan.libvlc.interfaces.IVLCVout) { surfacesReady = false }
    }
    private fun startPlayback(p: MediaPlayer) {
        if (viewWanted && !surfacesReady) {
            pendingPlay = true
            main.postDelayed({ if (pendingPlay) { pendingPlay = false; mp?.play() } }, 1500)
        } else p.play()
    }

    fun start(ctx: Context, queue: List<PlayItem>, at: Int) {
        app = ctx.applicationContext
        viewWanted = true // only the player screen calls start(); its video layout attaches right after
        val c = app!!
        if (mp == null) {
            mp = MediaPlayer(Engine.get(c)).apply { setEventListener(::onEvent); vlcVout.addCallback(vout) }
            surfacesReady = false
            isActive = true
            setupSession(c)
            ContextCompat.registerReceiver(c, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        items = queue
        val i = at.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
        index = -1 // so load() sees a change
        load(i)
    }

    /**
     * Full screen from the preview: take over the preview's MediaPlayer while it keeps playing, instead of opening
     * the stream again. No second connection to the IPTV service, no jump to a start time, no black screen.
     */
    fun adopt(ctx: Context, queue: List<PlayItem>, at: Int, h: Preview.Handoff) {
        app = ctx.applicationContext
        viewWanted = true
        val c = app!!
        // a film paused in the full player earlier gives way to this one
        mp?.let { old -> saveProgress(); old.setEventListener(null); old.vlcVout.removeCallback(vout); old.stop(); if (old.vlcVout.areViewsAttached()) old.detachViews(); old.release() }
        runCatching { pfd?.close() }; pfd = null
        val p = h.player
        mp = p.apply { setEventListener(::onEvent); vlcVout.addCallback(vout) }
        // still drawing into the preview box's surface: nothing to wait for
        surfacesReady = p.vlcVout.areViewsAttached(); pendingPlay = false
        if (!isActive) {
            isActive = true
            setupSession(c)
            ContextCompat.registerReceiver(c, noisy, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        }
        items = queue
        val i = at.coerceIn(0, (queue.size - 1).coerceAtLeast(0))
        val item = queue.getOrNull(i)
        cancelUpNext(); main.removeCallbacks(landTimeout)
        startWanted = 0; landSeekSent = false; landing = false; softwareRetry = false
        if (item?.live == true && i != index) { liveRetries = 0; channelTick++ }
        index = i
        error = null; ended = false; buffering = 100f
        time = h.position; length = h.length; seekable = h.seekable; playing = p.isPlaying
        audioDelay = 0; spuDelay = 0; badge = ""; rate = p.rate.takeIf { it > 0f } ?: 1f
        hasVideo = h.hasVideo
        decodedBy = if (Prefs.decoder == Decoder.Software) "Software" else if (Prefs.decoder == Decoder.Hardware) "Hardware" else "Automatic"
        p.volume = 100
        refreshTracks(); refreshVideoSize()
        p.videoScale = scale
        lastSaved = h.position
        requestFocus(); updateSession(); PlaybackService.refresh(c)
    }

    fun load(i: Int) {
        val c = app ?: return
        val p = mp ?: return
        saveProgress()
        val item = items.getOrNull(i) ?: return
        if (i != index && item.live) { liveRetries = 0; channelTick++ }
        cancelUpNext()
        index = i
        error = null; ended = false; time = 0; length = item.lengthHint.coerceAtLeast(0); buffering = 0f
        audioTracks = emptyList(); spuTracks = emptyList(); chapters = emptyList(); badge = ""
        audioDelay = 0; spuDelay = 0; videoW = 0; videoH = 0
        hasVideo = !MediaKinds.isAudio(item.title) && !MediaKinds.isAudio(item.uri.substringBefore('?'))
        val vlc = Engine.get(c)
        val server = Servers.byId(item.serverId) ?: Servers.forUri(item.uri)
        val uri = Uri.parse(item.uri)
        runCatching { pfd?.close() }; pfd = null
        val media: Media = runCatching {
            when {
                uri.scheme == "content" -> {
                    pfd = c.contentResolver.openFileDescriptor(uri, "r")
                    Media(vlc, pfd!!.fileDescriptor)
                }
                server?.proto == Proto.WEBDAV -> Media(vlc, Uri.parse(WebDav.playUrl(item.uri, server)))
                else -> Media(vlc, uri)
            }
        }.getOrElse { error = "Couldn't open this file: ${it.message}"; AppLog.e("Playback", "Couldn't open \"${item.title}\" (${AppLog.link(item.uri)}): ${it.message}"); return }
        AppLog.i("Playback", "Opening \"${item.title}\"${if (item.live) " (live)" else ""} from ${AppLog.link(item.uri)}${if (softwareRetry) " with the software decoder" else ""}")
        Engine.applyLogin(media, item.uri, server)
        item.opts.forEach { media.addOption(it) }
        server?.let { Engine.loginContext = it.proto to it.host }
        when (if (softwareRetry) Decoder.Software else Prefs.decoder) {
            Decoder.Auto -> media.setHWDecoderEnabled(true, false)
            Decoder.Hardware -> media.setHWDecoderEnabled(true, true)
            Decoder.Software -> media.setHWDecoderEnabled(false, false)
        }
        decodedBy = if (softwareRetry || Prefs.decoder == Decoder.Software) "Software" else if (Prefs.decoder == Decoder.Hardware) "Hardware" else "Automatic"
        val start = when {
            item.startMs > 0 -> item.startMs
            Prefs.resume && item.keepHistory -> History.resumeAt(item.uri)
            Prefs.resume && item.playlist != null && !item.live -> PlLibrary.spot(item.playlist, item.title)?.takeIf { it.partial }?.pos ?: 0
            else -> 0
        }
        if (start > 0) media.addOption(":start-time=${start / 1000.0}")
        main.removeCallbacks(landTimeout)
        startWanted = start; landSeekSent = false; landing = start > 0
        if (landing) { time = start; main.postDelayed(landTimeout, 20_000) }
        p.media = media
        media.release()
        p.setAudioDigitalOutputEnabled(Prefs.passthrough)
        startPlayback(p)
        changeRate(Prefs.defaultSpeed)
        requestFocus()
        updateSession()
    }

    private fun onEvent(e: MediaPlayer.Event) {
        val p = mp ?: return
        when (e.type) {
            MediaPlayer.Event.Playing -> { if (landing) land(p, p.time); playing = true; buffering = 100f; refreshTracks(); updateSession(); PlaybackService.refresh(app) }
            MediaPlayer.Event.Paused -> { playing = false; saveProgress(); updateSession(); PlaybackService.refresh(app) }
            MediaPlayer.Event.Stopped -> { playing = false; updateSession() }
            MediaPlayer.Event.Buffering -> buffering = e.buffering
            MediaPlayer.Event.LengthChanged -> length = e.lengthChanged
            MediaPlayer.Event.SeekableChanged -> seekable = e.seekable
            MediaPlayer.Event.TimeChanged -> {
                // on the way to the hand-over / resume spot: don't show or save 0:00
                if (landing && land(p, e.timeChanged)) return
                time = e.timeChanged
                if (length <= 0) length = p.length
                if (time > 30_000) liveRetries = 0
                if (time - lastSaved > 5000 || lastSaved > time) saveProgress()
                if (sleepAt > 0 && System.currentTimeMillis() >= sleepAt) { sleepAt = 0; pause() }
            }
            MediaPlayer.Event.Vout -> { hasVideo = e.voutCount > 0; refreshVideoSize() }
            MediaPlayer.Event.ESAdded, MediaPlayer.Event.ESDeleted, MediaPlayer.Event.ESSelected -> refreshTracks()
            MediaPlayer.Event.EndReached -> {
                val item = current
                // a live channel that drops is usually a hiccup: reconnect (twice), never jump to the next channel
                if (item?.live == true) {
                    softwareRetry = false
                    if (liveRetries < 2) { liveRetries++; AppLog.w("Playback", "\"${item.title}\" stopped sending; reconnecting ($liveRetries of 2)"); load(index) }
                    else { playing = false; error = "This channel stopped sending. It may be offline right now."; AppLog.e("Playback", "\"${item.title}\" stopped sending and didn't come back after 2 reconnects (${AppLog.link(item.uri)})"); explain(item) }
                    return
                }
                time = length; saveProgress(finished = true); softwareRetry = false
                if (sleepAtEnd) { sleepAtEnd = false; playing = false; ended = true; return }
                if (Prefs.autoNext && index < items.lastIndex) {
                    // episodes: show "Up next" for a few seconds so it can be stopped
                    if (item?.episode == true) { playing = false; upNextAt = System.currentTimeMillis() + UP_NEXT_MS; main.postDelayed(upNext, UP_NEXT_MS); updateSession() }
                    else load(index + 1)
                } else { playing = false; ended = true; updateSession() }
            }
            MediaPlayer.Event.EncounteredError -> {
                val item = current
                if (!softwareRetry && Prefs.decoder != Decoder.Software) { softwareRetry = true; AppLog.w("Playback", "\"${item?.title}\" failed to start; trying again with the software decoder"); load(index) }
                else { softwareRetry = false; playing = false; error = "Reel couldn't play this. The file may be damaged, or the share stopped answering."
                    AppLog.e("Playback", "Couldn't play \"${item?.title}\" (${AppLog.link(item?.uri)}): the stream didn't answer or isn't a format Reel can read")
                    item?.let { explain(it) } }
            }
        }
    }

    private fun refreshVideoSize() {
        val v = mp?.currentVideoTrack ?: return
        var w = v.width; var h = v.height
        if (v.sarNum > 0 && v.sarDen > 0 && v.sarNum != v.sarDen) w = w * v.sarNum / v.sarDen
        if (v.orientation in 4..7) { val t = w; w = h; h = t } // rotated 90/270
        videoW = w; videoH = h
    }

    private fun refreshTracks() {
        val p = mp ?: return
        audioTracks = p.audioTracks?.map { Track(it.id, it.name ?: "Track ${it.id}") } ?: emptyList()
        spuTracks = p.spuTracks?.map { Track(it.id, it.name ?: "Track ${it.id}") } ?: emptyList()
        audioTrack = p.audioTrack; spuTrack = p.spuTrack
        chapters = p.getChapters(-1)?.toList() ?: emptyList()
        if (p.videoTracksCount > 0) hasVideo = true
        refreshVideoSize()
        badge = info()?.let { si -> listOfNotNull(si.video.firstOrNull()?.substringBefore(" ·· "), si.audio.firstOrNull()?.substringBefore(" ·· ")).joinToString("  ·  ") } ?: ""
    }

    /** The video stream's format, once libVLC has seen it: codec name, size, 10-bit. */
    private fun videoFormat(): Triple<String, Pair<Int, Int>, Boolean>? = runCatching {
        val m = mp?.media ?: return null
        for (i in 0 until m.trackCount) {
            val t = m.getTrack(i)
            if (t is IMedia.VideoTrack) {
                val name = codecName(t)
                val tenBit = when (name) { "HEVC" -> t.profile == 2; "H.264" -> t.profile == 110; "VP9" -> t.profile == 2; "AV1" -> false; else -> false }
                return Triple(name, t.width to t.height, tenBit)
            }
        }
        null
    }.getOrNull()

    /**
     * After a failure, find out why and say it plainly: the server refusing the stream (401 = account or connections),
     * a missing channel, no answer, or a video format this TV can't decode.
     */
    private fun explain(item: PlayItem) {
        val fmt = videoFormat()
        Thread {
            val refused = com.reel.player.data.Validity.refusal(item.uri)
            val msg = refused?.second ?: fmt?.let { (codec, size, tenBit) ->
                com.reel.player.data.Codecs.verdict(codec, size.first, size.second, tenBit)?.takeIf { it.first != com.reel.player.data.Codecs.Level.Hardware }?.second
                    ?.let { "Reel couldn't play this video. $it Settings › Problems › Codecs on this device lists what this TV supports." }
            }
            if (msg != null) main.post {
                AppLog.e("Playback", "\"${item.title}\": $msg")
                if (current == item && !playing) error = msg
            }
        }.start()
    }

    private fun fourcc(v: Int): String = String(charArrayOf((v and 0xff).toChar(), (v shr 8 and 0xff).toChar(), (v shr 16 and 0xff).toChar(), (v shr 24 and 0xff).toChar()))

    private fun codecName(t: IMedia.Track): String {
        val c = fourcc(t.fourcc).trim().lowercase()
        return when (c) {
            "h264", "avc1", "x264" -> "H.264"; "hevc", "h265", "hvc1", "hev1" -> "HEVC"; "av01" -> "AV1"; "vp90", "vp9" -> "VP9"
            "vp80", "vp8" -> "VP8"; "mpgv", "mp2v" -> "MPEG-2"; "mp4v", "xvid", "divx", "dx50" -> "MPEG-4"; "wvc1", "vc-1" -> "VC-1"
            "wmv3" -> "WMV9"; "apch", "apcn", "apcs", "apco", "ap4h" -> "ProRes"; "theo" -> "Theora"; "mjpg" -> "MJPEG"
            "mlp ", "mlp", "trhd", "mlpa" -> "TrueHD"; "dts", "dts ", "dtsh", "dtsl" -> "DTS"; "a52", "a52 ", "ac-3" -> "Dolby Digital"; "eac3" -> "Dolby Digital+"
            "flac" -> "FLAC"; "alac" -> "ALAC"; "mp4a" -> "AAC"; "mpga", "mp3" -> "MP3"; "opus" -> "Opus"; "vorb" -> "Vorbis"
            "araw", "s16l", "s24l", "s32l", "fl32", "lpcm", "bpcm" -> "PCM"; "wma2", "wmap", "wmal" -> "WMA"; "ape" -> "APE"; "wvpk" -> "WavPack"
            "dsd", "dsdl", "dsdm" -> "DSD"; "tta1" -> "TTA"
            "subt" -> "Text"; "ssa" -> "ASS/SSA"; "pgs" -> "PGS"; "dvbs" -> "DVB"; "spu", "spu " -> "VobSub"; "tx3g" -> "MP4 text"; "wvtt" -> "WebVTT"
            else -> t.codec?.substringBefore(" (")?.takeIf { it.isNotBlank() } ?: c.uppercase().ifEmpty { "?" }
        }
    }

    fun info(): StreamInfo? {
        val p = mp ?: return null
        val m = p.media ?: return null
        val v = ArrayList<String>(); val a = ArrayList<String>(); val s = ArrayList<String>()
        try {
            for (i in 0 until m.trackCount) {
                when (val t = m.getTrack(i)) {
                    is IMedia.VideoTrack -> {
                        val fps = if (t.frameRateDen > 0) t.frameRateNum.toFloat() / t.frameRateDen else 0f
                        v += listOfNotNull("${Fmt.res(t.width, t.height).ifEmpty { "Video" }} ${codecName(t)}", "${t.width}×${t.height}",
                            if (fps > 0) "%.3g fps".format(fps) else null).joinToString(" ·· ")
                    }
                    is IMedia.AudioTrack -> a += listOfNotNull("${codecName(t)} ${Fmt.channels(t.channels)}".trim(),
                        if (t.rate > 0) "${t.rate / 1000.0} kHz" else null, t.language?.takeIf { it.isNotBlank() }?.uppercase(), t.description).joinToString(" ·· ")
                    is IMedia.SubtitleTrack -> s += listOfNotNull(codecName(t), t.language?.uppercase(), t.description).joinToString(" ·· ")
                    else -> {}
                }
            }
            val st = m.stats
            return StreamInfo(v, a, s, st?.demuxBitrate ?: 0f, st?.lostPictures ?: 0)
        } finally { m.release() }
    }

    /** Back from full screen in place: let go of the player without stopping it, for the preview to keep. */
    fun giveBack(): Preview.Handoff? {
        val p = mp ?: return null
        saveProgress()
        val h = Preview.Handoff(p, time, length, seekable, hasVideo)
        p.setEventListener(null); p.vlcVout.removeCallback(vout)
        mp = null; isActive = false; playing = false; pendingPlay = false
        session?.run { isActive = false; release() }; session = null
        app?.let { runCatching { it.unregisterReceiver(noisy) }; abandonFocus(it); PlaybackService.stop(it) }
        sleepAt = 0; sleepAtEnd = false; softwareRetry = false; cancelUpNext()
        return h
    }

    fun attach(layout: VLCVideoLayout) {
        val p = mp ?: return
        if (p.vlcVout.areViewsAttached()) p.detachViews()
        viewWanted = true
        p.attachViews(layout, null, true, false)
        p.videoScale = scale
    }

    fun detach() { viewWanted = false; mp?.let { if (it.vlcVout.areViewsAttached()) it.detachViews() } }

    fun toggle() { if (playing) pause() else play() }
    fun play() { val p = mp ?: return; if (ended) { ended = false; load(index); return }; requestFocus(); p.play() }
    fun pause() { mp?.pause() }
    fun seekTo(ms: Long) { val p = mp ?: return; val t = ms.coerceIn(0, if (length > 0) length else Long.MAX_VALUE); p.setTime(t, false); time = t }
    fun seekBy(ms: Long) = seekTo(time + ms)
    fun next() { if (index < items.lastIndex) load(index + 1) else if (current?.live == true && items.size > 1) load(0) }
    fun prev() {
        if (current?.live == true) { if (items.size > 1) load(if (index > 0) index - 1 else items.lastIndex); return }
        if (time > 5000 || index == 0) seekTo(0) else load(index - 1)
    }
    /** Live channels: +1 next, −1 previous, wrapping around the list. */
    fun channel(delta: Int) { if (items.size > 1) load(((index + delta) % items.size + items.size) % items.size) }
    fun channelAt(delta: Int): PlayItem? = if (items.size > 1) items.getOrNull(((index + delta) % items.size + items.size) % items.size) else null
    fun cancelUpNext() { if (upNextAt > 0) { upNextAt = 0; main.removeCallbacks(upNext) } }
    /** "Cancel" on the Up next card: no next episode; the player closes like at the end of anything else. */
    fun stopAfterEpisode() { cancelUpNext(); ended = true; updateSession() }
    fun playUpNext() { if (upNextAt > 0) { upNextAt = 0; main.removeCallbacks(upNext); load(index + 1) } }
    fun changeRate(r: Float) { mp?.rate = r; rate = r }
    fun setScaleType(s: MediaPlayer.ScaleType) { mp?.videoScale = s; scale = s }
    fun selectAudio(id: Int) { mp?.setAudioTrack(id); audioTrack = id }
    fun selectSpu(id: Int) { mp?.setSpuTrack(id); spuTrack = id }
    fun setAudioDelayMs(ms: Long) { mp?.setAudioDelay(ms * 1000); audioDelay = ms }
    fun setSpuDelayMs(ms: Long) { mp?.setSpuDelay(ms * 1000); spuDelay = ms }
    fun chapter(c: MediaPlayer.Chapter) = seekTo(c.timeOffset)
    fun sleepIn(minutes: Int) { sleepAtEnd = false; sleepAt = if (minutes > 0) System.currentTimeMillis() + minutes * 60_000L else 0 }
    fun sleepAtEndOfItem() { sleepAt = 0; sleepAtEnd = true }

    /** Adds an external subtitle file (already copied somewhere libVLC can read). */
    fun addSubtitle(path: String) { mp?.addSlave(IMedia.Slave.Type.Subtitle, Uri.parse(path), true) }

    fun saveProgress(finished: Boolean = false) {
        val item = current ?: return
        // playlist movies and episodes: their own encrypted store (their links carry logins, History is plain)
        if (item.playlist != null) {
            if (!item.live && length > 0) PlLibrary.record(item.playlist, item.title, item.kind, if (finished) length else time, length)
            lastSaved = time
            return
        }
        if (!item.keepHistory) return
        if (length <= 0 && !finished) return
        lastSaved = time
        History.record(Watched(item.uri, item.label, if (finished) length else time, length,
            System.currentTimeMillis(), item.serverId, !hasVideo))
    }

    fun release() {
        saveProgress()
        val c = app
        pendingPlay = false
        mp?.let { it.setEventListener(null); it.vlcVout.removeCallback(vout); it.stop(); it.detachViews(); it.release() }
        mp = null; isActive = false; playing = false
        runCatching { pfd?.close() }; pfd = null
        session?.run { isActive = false; release() }; session = null
        c?.let { runCatching { it.unregisterReceiver(noisy) }; abandonFocus(it); PlaybackService.stop(it) }
        sleepAt = 0; sleepAtEnd = false; softwareRetry = false; cancelUpNext()
    }

    /* ---------- audio focus, headphones, media session ---------- */

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { if (playing) pause() }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { f ->
        when (f) {
            AudioManager.AUDIOFOCUS_LOSS -> pause()
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> if (playing) { pausedByFocus = true; pause() }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> mp?.volume = 35
            AudioManager.AUDIOFOCUS_GAIN -> { mp?.volume = 100; if (pausedByFocus) { pausedByFocus = false; play() } }
        }
    }

    private fun requestFocus() {
        val c = app ?: return
        val am = c.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val req = focus ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            .setOnAudioFocusChangeListener(focusListener).build().also { focus = it }
        am.requestAudioFocus(req)
    }

    private fun abandonFocus(c: Context) {
        focus?.let { (c.getSystemService(Context.AUDIO_SERVICE) as AudioManager).abandonAudioFocusRequest(it) }
        focus = null
    }

    val sessionToken get() = session?.sessionToken

    private fun setupSession(c: Context) {
        session = MediaSessionCompat(c, "Reel").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = play()
                override fun onPause() = pause()
                override fun onSkipToNext() = next()
                override fun onSkipToPrevious() = prev()
                override fun onSeekTo(pos: Long) = seekTo(pos)
                override fun onFastForward() = seekBy(Prefs.seekStep * 1000L)
                override fun onRewind() = seekBy(-Prefs.seekStep * 1000L)
                override fun onStop() { pause() }
            })
            isActive = true
        }
    }

    private fun updateSession() {
        val s = session ?: return
        val item = current ?: return
        s.setMetadata(MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, item.label)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, "Reel IPTV")
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, length).build())
        s.setPlaybackState(PlaybackStateCompat.Builder()
            .setActions(PlaybackStateCompat.ACTION_PLAY or PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_PLAY_PAUSE or
                PlaybackStateCompat.ACTION_SKIP_TO_NEXT or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or PlaybackStateCompat.ACTION_SEEK_TO or
                PlaybackStateCompat.ACTION_FAST_FORWARD or PlaybackStateCompat.ACTION_REWIND or PlaybackStateCompat.ACTION_STOP)
            .setState(if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED, time, if (playing) rate else 0f)
            .build())
    }
}
