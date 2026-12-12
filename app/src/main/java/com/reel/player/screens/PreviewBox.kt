package com.reel.player.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.focus.focusRequester
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.reel.player.player.Preview
import com.reel.player.player.PlayerController
import com.reel.player.player.PlayerScreen
import com.reel.player.player.PlaybackService
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalConfiguration
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import com.reel.player.data.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.layout.ContentScale
import coil3.compose.AsyncImage
import kotlinx.coroutines.delay
import com.reel.player.ui.*
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * The preview video pinned above a playlist list. It shows while something is previewing and pushes the list
 * down; the list keeps scrolling underneath. Tap the video (or ⤢) for full screen, ✕ to close it.
 * Leaving the screen, going to the background or pressing Back stops the stream.
 */
@Composable
fun PreviewArea(playlist: String, data: PlaylistData?, modifier: Modifier = Modifier, onFullScreen: () -> Unit) {
    PreviewLifecycle()
    BackHandler(Preview.active) { Preview.stop() }
    AnimatedVisibility(Preview.active, modifier, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
        Column(if (Preview.full) Modifier.fillMaxSize() else Modifier) {
            PreviewBox(playlist, data, onFullScreen)
            if (!Preview.full && data != null && Preview.playlistId == playlist && Preview.key in 0 until data.size) InfoStrip(playlist, data, Preview.key)
        }
    }
}

/**
 * TV live layouts: the mini player drawn over its place in the layout ([slot], relative to the parent box).
 * Full screen makes this same box fill the screen, so the video surface and the stream carry on.
 */
@Composable
internal fun TvPreviewSurface(playlist: String, data: PlaylistData?, slot: androidx.compose.ui.geometry.Rect?, onFullScreen: () -> Unit) {
    PreviewLifecycle()
    if (!Preview.active || (slot == null && !Preview.full)) return
    val density = androidx.compose.ui.platform.LocalDensity.current
    val shape = RoundedCornerShape(Radius.lg)
    val full = Preview.full
    Box(if (full) Modifier.fillMaxSize().background(Cinema.letterbox)
        else with(density) { Modifier.offset { androidx.compose.ui.unit.IntOffset(slot!!.left.toInt(), slot.top.toInt()) }.size(slot!!.width.toDp(), slot.height.toDp()) }
            .clip(shape).background(Cinema.letterbox).border(1.dp, Cinema.pillRim, shape)) {
        AndroidView(factory = { c -> VLCVideoLayout(c).also(Preview::attach) }, onRelease = { Preview.detach(it) }, modifier = Modifier.fillMaxSize())
        if (full) InPlaceFullScreen() else TvMiniOverlay()
    }
}

/** Over the TV mini player: nothing to select (the remote stays in the list), just state and a hint. */
@Composable
private fun BoxScope.TvMiniOverlay() {
    if (Preview.error != null || Preview.loading) Box(Modifier.fillMaxSize().background(Cinema.letterbox))
    if ((Preview.loading || Preview.buffering) && Preview.error == null) CircularProgressIndicator(Modifier.align(Alignment.Center).size(30.dp), color = Cinema.icon, strokeWidth = 3.dp)
    Preview.error?.let {
        Column(Modifier.align(Alignment.Center).padding(Space.l), horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.ErrorOutline, null, tint = Cinema.icon, modifier = Modifier.size(26.dp))
            Spacer(Modifier.height(Space.xs)); T(it, Type.small, Cinema.icon, Modifier, maxLines = 2)
        }
    }
    if (!Preview.seekable) T("LIVE", Type.label, Cinema.icon, Modifier.padding(Space.s).clip(RoundedCornerShape(Radius.sm)).background(androidx.compose.ui.graphics.Color(0xE6E11D48)).padding(horizontal = 6.dp, vertical = 2.dp))
    Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Cinema.scrimBottom).padding(start = Space.m, end = Space.m, top = Space.l, bottom = Space.s),
        verticalAlignment = Alignment.CenterVertically) {
        T(Preview.title, Type.caption, Cinema.icon, Modifier.weight(1f), maxLines = 1)
        T("OK · Full screen", Type.caption, Cinema.dim)
    }
}

/** Stops the preview when its screen goes away; full screen in place keeps playing like the player screen. */
@Composable
private fun PreviewLifecycle() {
    val life = LocalLifecycleOwner.current
    val ctx = LocalContext.current
    DisposableEffect(life) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                // full screen in place behaves like the player screen: keeps playing in the background if set to
                Lifecycle.Event.ON_STOP -> if (!Preview.full) Preview.stop()
                    else if (Prefs.backgroundPlay && PlayerController.playing) { PlayerController.detach(); PlaybackService.start(ctx) }
                    else { PlayerController.pause(); PlayerController.saveProgress() }
                Lifecycle.Event.ON_START -> if (Preview.full) { PlaybackService.stop(ctx); Preview.videoLayout?.let { PlayerController.attach(it) } }
                else -> {}
            }
        }
        life.lifecycle.addObserver(obs)
        onDispose { life.lifecycle.removeObserver(obs); Preview.stop() }
    }
}

private val clock: java.text.DateFormat get() = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)

/** Under the video: what's on now / next (live), or the plot, rating and cast (movies, episodes). Tap to read more. */
@Composable
private fun InfoStrip(playlist: String, d: PlaylistData, idx: Int) {
    val t = LocalTokens.current
    var more by remember(idx) { mutableStateOf(false) }
    val kind = d.kind(idx)
    val url = remember(idx) { d.url(idx) }
    Column(Modifier.padding(horizontal = Space.l).padding(bottom = Space.s).fillMaxWidth().animateContentSize()
        .clip(RoundedCornerShape(Radius.md)).clickable(onClickLabel = if (more) "Show less" else "Show more") { more = !more }
        .padding(horizontal = Space.xs, vertical = Space.xs)) {
        when (kind) {
            PlKind.Live -> {
                Epg.version
                var now by remember(idx) { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(idx) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
                val (cur, next) = Epg.nowNext(playlist, Epg.key(d, idx), now)
                if (cur == null && next == null) return@Column
                cur?.let { p ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        T("Now", Type.caption, t.accentText); Spacer(Modifier.width(Space.s))
                        T(p.title, Type.bodyStrong, t.text, Modifier.weight(1f), maxLines = 1)
                        T("${clock.format(p.start)} – ${clock.format(p.stop)}", Type.small, t.muted)
                    }
                    Spacer(Modifier.height(Space.xs)); ProgressLine(p.progress(now))
                    if (p.desc.isNotEmpty()) { Spacer(Modifier.height(Space.xs)); T(p.desc, Type.small, t.muted, maxLines = if (more) 8 else 2) }
                }
                next?.let { p ->
                    Spacer(Modifier.height(Space.xs))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        T("Next", Type.caption, t.muted); Spacer(Modifier.width(Space.s))
                        T(p.title, Type.small, t.text, Modifier.weight(1f), maxLines = 1)
                        T(clock.format(p.start), Type.small, t.muted)
                    }
                }
            }
            PlKind.Series -> {
                val ep = Xtream.cachedEpisode(url) ?: return@Column
                if (ep.title.isNotBlank()) T(ep.title, Type.bodyStrong, maxLines = 2)
                val meta = ep.runtime
                if (meta.isNotEmpty()) T(meta, Type.small, t.muted)
                if (ep.plot.isNotEmpty()) { Spacer(Modifier.height(Space.xs)); T(ep.plot, Type.small, t.muted, maxLines = if (more) 12 else 3) }
            }
            else -> {
                var info by remember(idx) { mutableStateOf(Xtream.cachedVod(url)) }
                LaunchedEffect(idx) { if (info == null) info = Xtream.vodInfo(url) }
                val i = info?.takeIf { !it.empty } ?: return@Column
                val meta = i.meta()
                if (meta.isNotEmpty()) T(meta, Type.small, t.accentText, maxLines = 1)
                if (i.plot.isNotEmpty()) { Spacer(Modifier.height(Space.xs)); T(i.plot, Type.small, t.text, maxLines = if (more) 14 else 3) }
                if (more) {
                    if (i.director.isNotEmpty()) { Spacer(Modifier.height(Space.xs)); T("Director: ${i.director}", Type.small, t.muted) }
                    if (i.cast.isNotEmpty()) { Spacer(Modifier.height(Space.xs)); T("Cast: ${i.cast}", Type.small, t.muted, maxLines = 4) }
                }
            }
        }
    }
}

/** A show's poster, rating line, plot (tap for all of it) and cast, at the top of its episode list. */
@Composable
internal fun DetailsBlock(info: Xtream.Info, poster: String) {
    val t = LocalTokens.current
    var more by remember(info) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().animateContentSize().card(Radius.lg).clickable(onClickLabel = if (more) "Show less" else "Read more") { more = !more }.padding(Space.m)) {
        if (poster.isNotEmpty()) {
            AsyncImage(poster, null, contentScale = ContentScale.Crop, modifier = Modifier.size(width = 84.dp, height = 126.dp).clip(RoundedCornerShape(Radius.sm)))
            Spacer(Modifier.width(Space.m))
        }
        Column(Modifier.weight(1f)) {
            val meta = info.meta()
            if (meta.isNotEmpty()) T(meta, Type.small, t.accentText, maxLines = 2)
            if (info.plot.isNotEmpty()) { Spacer(Modifier.height(Space.xs)); T(info.plot, Type.small, t.text, maxLines = if (more) 20 else 5) }
            if (more && info.cast.isNotEmpty()) { Spacer(Modifier.height(Space.xs)); T("Cast: ${info.cast}", Type.small, t.muted, maxLines = 4) }
            if (more && info.director.isNotEmpty()) { Spacer(Modifier.height(Space.xs)); T("Created by: ${info.director}", Type.small, t.muted) }
        }
    }
}

@Composable
private fun PreviewBox(playlist: String, data: PlaylistData?, onFullScreen: () -> Unit) {
    val ctx = LocalContext.current
    val shape = RoundedCornerShape(Radius.lg)
    val full = Preview.full
    // full screen in place: the same box (and the same video surface) grows to fill the screen
    Box(if (full) Modifier.fillMaxSize().background(Cinema.letterbox)
        else Modifier.padding(horizontal = Space.l).padding(bottom = Space.s).fillMaxWidth().aspectRatio(16f / 9f)
            .clip(shape).background(Cinema.letterbox).border(1.dp, Cinema.pillRim, shape)
            .clickable(onClickLabel = "Play ${Preview.title} full screen", role = Role.Button, onClick = onFullScreen)) {
        AndroidView(factory = { c -> VLCVideoLayout(c).also(Preview::attach) }, onRelease = { Preview.detach(it) }, modifier = Modifier.fillMaxSize())
        if (full) InPlaceFullScreen() else PreviewControls(playlist, data, onFullScreen)
    }
}

/** The full player's controls over the preview box gone full screen; the window turns and hides its bars. */
@Composable
private fun BoxScope.InPlaceFullScreen() {
    val act = LocalActivity.current ?: return
    val pc = PlayerController
    val scope = rememberCoroutineScope()
    var manual by remember { mutableStateOf<Int?>(null) }
    val landscapeNow = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val want = manual ?: when (Prefs.orientation) {
        Orientation.Sensor -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
        Orientation.Landscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        Orientation.Portrait -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
        // a picture whose size isn't known yet is almost always wide: turn now rather than wait for it
        Orientation.Video -> when {
            !pc.hasVideo -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            pc.videoW > 0 && pc.videoH > pc.videoW -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        }
    }
    SideEffect { if (act.requestedOrientation != want) act.requestedOrientation = want }
    DisposableEffect(Unit) {
        val w = act.window
        val bars = WindowCompat.getInsetsController(w, w.decorView)
        bars.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        bars.hide(WindowInsetsCompat.Type.systemBars())
        val cutout = w.attributes.layoutInDisplayCutoutMode
        w.attributes = w.attributes.apply { layoutInDisplayCutoutMode = (if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES) }
        onDispose {
            bars.show(WindowInsetsCompat.Type.systemBars())
            w.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            w.attributes = w.attributes.apply { layoutInDisplayCutoutMode = cutout; screenBrightness = WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE }
            act.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        }
    }
    LaunchedEffect(pc.playing) {
        if (pc.playing) act.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else act.window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
    }
    // the film ended, or the notification's ✕ closed the player
    LaunchedEffect(Unit) { while (true) { delay(400); if (pc.ended || !pc.isActive) { Preview.exitFull(); break } } }
    val pickSubtitle = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@rememberLauncherForActivityResult
        scope.launch(Dispatchers.IO) {
            runCatching {
                val dir = File(act.cacheDir, "subs").apply { mkdirs() }
                val f = File(dir, displayName(act, uri).replace('/', '_'))
                act.contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { i.copyTo(it) } }
                PlayerController.addSubtitle("file://" + f.absolutePath)
            }
        }
    }
    BackHandler { Preview.exitFull() }
    PlayerScreen(
        pip = false,
        onLayout = {},
        onClose = { Preview.exitFull() },
        onPip = null,
        onRotate = { manual = if (landscapeNow) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE },
        onLoadSubtitle = { pickSubtitle.launch(arrayOf("*/*")) },
        video = false,
    )
}

@Composable
private fun BoxScope.PreviewControls(playlist: String, data: PlaylistData?, onFullScreen: () -> Unit) {
    val ctx = LocalContext.current
    run {
        // cover the last frame of the previous channel while the next one loads or fails
        if (Preview.error != null || Preview.loading) Box(Modifier.fillMaxSize().background(Cinema.letterbox))

        if (!Preview.hasVideo && Preview.playing) Icon(Icons.Rounded.GraphicEq, null, tint = Cinema.dim, modifier = Modifier.align(Alignment.Center).size(40.dp))
        if ((Preview.loading || Preview.buffering) && Preview.error == null) CircularProgressIndicator(Modifier.align(Alignment.Center).size(32.dp), color = Cinema.icon, strokeWidth = 3.dp)
        Preview.error?.let {
            Column(Modifier.align(Alignment.Center).padding(Space.l), horizontalAlignment = Alignment.CenterHorizontally) {
                Icon(Icons.Rounded.ErrorOutline, null, tint = Cinema.icon, modifier = Modifier.size(28.dp))
                Spacer(Modifier.height(Space.xs))
                T(it, Type.small, Cinema.icon, Modifier, maxLines = 2)
            }
        }

        // title and close along the top
        Row(Modifier.fillMaxWidth().background(Cinema.scrimTop).padding(start = Space.m, end = Space.xs, top = Space.xs, bottom = Space.l),
            verticalAlignment = Alignment.CenterVertically) {
            T(Preview.title, Type.caption, Cinema.icon, Modifier.weight(1f), maxLines = 1)
            val idx = Preview.key
            if (data != null && idx in 0 until data.size) {
                PlLibrary.version
                val fav = PlLibrary.isFav(playlist, data.kindId(idx), data.title(idx))
                IconBtn(if (fav) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (fav) "Remove from Favourites" else "Add to Favourites", tint = Cinema.icon) {
                    toggleFav(ctx, playlist, data, idx)
                }
            }
            IconBtn(Icons.Rounded.Close, "Close preview", tint = Cinema.icon) { Preview.stop() }
        }
        // play/pause, sound, full screen along the bottom
        Row(Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Cinema.scrimBottom).padding(horizontal = Space.xs, vertical = Space.xs),
            verticalAlignment = Alignment.CenterVertically) {
            IconBtn(if (Preview.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (Preview.playing) "Pause" else "Play", tint = Cinema.icon) { Preview.toggle() }
            IconBtn(if (Preview.muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                if (Preview.muted) "Sound on" else "Mute", tint = Cinema.icon) { Preview.toggleMute() }
            if (Preview.seekable && Preview.length > 0) {
                // films and episodes: drag or tap to jump; live channels have nothing to seek
                var scrub by remember { mutableStateOf<Long?>(null) }
                T(Fmt.time(scrub ?: Preview.position), Type.caption, Cinema.icon)
                com.reel.player.player.SeekBar(Preview.position, Preview.length, scrub, emptyList(),
                    onScrub = { scrub = it }, onEnd = { scrub?.let { Preview.seekTo(it) }; scrub = null },
                    modifier = Modifier.weight(1f).padding(horizontal = Space.s))
                T(Fmt.time(Preview.length), Type.caption, Cinema.dim)
            } else Spacer(Modifier.weight(1f))
            // TV remote: a newly opened preview hands its selection to Full screen, so OK goes straight to it
            val fsFocus = remember { androidx.compose.ui.focus.FocusRequester() }
            if (com.reel.player.ui.Tv.on) LaunchedEffect(Preview.key) {
                for (i in 0 until 30) { androidx.compose.runtime.withFrameNanos { }; if (runCatching { fsFocus.requestFocus() }.getOrDefault(false)) break; delay(50) }
            }
            IconBtn(Icons.Rounded.Fullscreen, "Full screen", androidx.compose.ui.Modifier.focusRequester(fsFocus), tint = Cinema.icon) { onFullScreen() }
        }
    }
}
