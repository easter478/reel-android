package com.reel.player.player

import android.app.Activity
import android.content.Context
import android.content.res.Configuration
import android.media.AudioManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.reel.player.data.Epg
import com.reel.player.data.Fmt
import com.reel.player.data.Prefs
import com.reel.player.ui.*
import android.view.KeyEvent
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.focusable
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import kotlinx.coroutines.delay
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class Panel { None, Audio, Subtitles, More, Speed, Zoom, Chapters, Sleep, Info, Queue }

private data class Feedback(val icon: ImageVector, val text: String, val level: Float? = null)

private val zoomModes = listOf(
    MediaPlayer.ScaleType.SURFACE_BEST_FIT to "Fit",
    MediaPlayer.ScaleType.SURFACE_FIT_SCREEN to "Fill (crop)",
    MediaPlayer.ScaleType.SURFACE_FILL to "Stretch",
    MediaPlayer.ScaleType.SURFACE_16_9 to "16:9",
    MediaPlayer.ScaleType.SURFACE_4_3 to "4:3",
    MediaPlayer.ScaleType.SURFACE_235_1 to "2.35:1",
    MediaPlayer.ScaleType.SURFACE_ORIGINAL to "Original size",
)
private fun zoomLabel(s: MediaPlayer.ScaleType) = zoomModes.firstOrNull { it.first == s }?.second ?: "Fit"

@Composable
fun PlayerScreen(
    pip: Boolean,
    onLayout: (VLCVideoLayout) -> Unit,
    onClose: () -> Unit,
    onPip: (() -> Unit)?,
    onRotate: () -> Unit,
    onLoadSubtitle: () -> Unit,
    /** False when drawn over the playlist preview box gone full screen: the picture is already underneath. */
    video: Boolean = true,
) {
    val pc = PlayerController
    val ctx = LocalContext.current
    var controls by remember { mutableStateOf(true) }
    var locked by remember { mutableStateOf(false) }
    var panel by remember { mutableStateOf(Panel.None) }
    var feedback by remember { mutableStateOf<Feedback?>(null) }
    var touchTick by remember { mutableIntStateOf(0) }
    var scrubbing by remember { mutableStateOf<Long?>(null) }

    // Auto-hide controls while playing.
    LaunchedEffect(controls, pc.playing, touchTick, panel, scrubbing) {
        if (controls && pc.playing && pc.hasVideo && panel == Panel.None && scrubbing == null) { delay(3500); controls = false }
    }
    LaunchedEffect(feedback) { if (feedback != null) { delay(900); feedback = null } }
    // Live TV: show the channel and what's on for a few seconds after each change.
    var banner by remember { mutableStateOf(false) }
    LaunchedEffect(pc.channelTick) { if (pc.current?.live == true) { banner = true; delay(4500); banner = false } }
    // TV: Back first hides the controls, then closes the player
    BackHandler(enabled = panel != Panel.None || locked || (Tv.on && controls && pc.error == null)) {
        if (panel != Panel.None) panel = Panel.None else if (locked) controls = true else controls = false
    }

    // TV remote: the activity hands every key here first (see PlayerKeys)
    val playFocus = remember { FocusRequester() }
    var focusPlay by remember { mutableStateOf(Tv.on) }
    val windowFocused = androidx.compose.ui.platform.LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(controls, focusPlay, windowFocused) {
        // only once the window has focus (right after opening it doesn't yet), and keep asking until the button has it
        if (controls && focusPlay && windowFocused) {
            for (i in 0 until 30) { withFrameNanos { }; if (runCatching { playFocus.requestFocus() }.getOrDefault(false)) break; kotlinx.coroutines.delay(50) }
            focusPlay = false
        }
    }
    val swallowUp = remember { mutableSetOf<Int>() }
    val onKey: (KeyEvent) -> Boolean = handler@{ e ->
        val code = e.keyCode
        if (e.action == KeyEvent.ACTION_UP && swallowUp.remove(code)) return@handler true
        val down = e.action == KeyEvent.ACTION_DOWN
        val first = down && e.repeatCount == 0
        fun take(): Boolean { if (down) swallowUp.add(code); return true }
        val step = Prefs.seekStep * 1000L * (if (e.repeatCount > 8) 3 else 1)
        fun seek(dir: Int) {
            if (!pc.seekable || pc.length <= 0) return
            pc.seekBy(dir * step)
            feedback = Feedback(if (dir > 0) Icons.Rounded.FastForward else Icons.Rounded.FastRewind, "${if (dir > 0) "+" else "−"}${step / 1000} s   ${Fmt.time(pc.time)}")
        }
        fun zap(dir: Int) { if (pc.current?.live == true && pc.items.size > 1) pc.channel(dir) else if (dir > 0) pc.next() else pc.prev() }
        when (code) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE, KeyEvent.KEYCODE_HEADSETHOOK -> {
                if (first) { pc.toggle(); feedback = Feedback(if (pc.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (pc.playing) "Paused" else "Playing") }
                return@handler take()
            }
            KeyEvent.KEYCODE_MEDIA_PLAY -> { if (first) { pc.play(); feedback = Feedback(Icons.Rounded.PlayArrow, "Playing") }; return@handler take() }
            KeyEvent.KEYCODE_MEDIA_PAUSE -> { if (first) { pc.pause(); feedback = Feedback(Icons.Rounded.Pause, "Paused") }; return@handler take() }
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> { if (down) seek(1); return@handler take() }
            KeyEvent.KEYCODE_MEDIA_REWIND -> { if (down) seek(-1); return@handler take() }
            KeyEvent.KEYCODE_MEDIA_NEXT -> { if (first) pc.next(); return@handler take() }
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> { if (first) pc.prev(); return@handler take() }
            KeyEvent.KEYCODE_CHANNEL_UP -> { if (first) zap(1); return@handler take() }
            KeyEvent.KEYCODE_CHANNEL_DOWN -> { if (first) zap(-1); return@handler take() }
            KeyEvent.KEYCODE_MEDIA_STOP -> { if (first) onClose(); return@handler take() }
            KeyEvent.KEYCODE_CAPTIONS -> { if (first) panel = Panel.Subtitles; return@handler take() }
            KeyEvent.KEYCODE_MENU -> { if (first) panel = if (panel == Panel.More) Panel.None else Panel.More; return@handler take() }
            KeyEvent.KEYCODE_INFO -> { if (first) { controls = !controls; if (controls) focusPlay = true }; return@handler take() }
        }
        if (pip || locked || panel != Panel.None || pc.error != null) return@handler false
        // controls on screen: the D-pad moves between the buttons; any key keeps them up
        if (controls) { if (down) touchTick++; return@handler false }
        when (code) {
            KeyEvent.KEYCODE_DPAD_LEFT -> { if (down) seek(-1); take() }
            KeyEvent.KEYCODE_DPAD_RIGHT -> { if (down) seek(1); take() }
            KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                // live TV: up/down change channel, like any TV; otherwise they bring the controls up
                if (first) {
                    if (pc.current?.live == true && pc.items.size > 1) pc.channel(if (code == KeyEvent.KEYCODE_DPAD_UP) 1 else -1)
                    else { controls = true; focusPlay = true }
                }
                take()
            }
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_BUTTON_A -> {
                if (first) { controls = true; focusPlay = true }
                take()
            }
            else -> false
        }
    }
    val latestKey by rememberUpdatedState(onKey)
    DisposableEffect(Unit) {
        val h: (KeyEvent) -> Boolean = { latestKey(it) }
        PlayerKeys.handler = h
        onDispose { if (PlayerKeys.handler === h) PlayerKeys.handler = null }
    }

    Box(Modifier.fillMaxSize().then(if (video) Modifier.background(Cinema.letterbox) else Modifier)) {
        // the picture never takes the remote's focus
        if (video) AndroidView(factory = { c -> VLCVideoLayout(c).apply { isFocusable = false; descendantFocusability = android.view.ViewGroup.FOCUS_BLOCK_DESCENDANTS }.also(onLayout) },
            modifier = Modifier.fillMaxSize().focusProperties { canFocus = false })
        // getting to the hand-over / resume spot: hide whatever the server sends before it
        if (pc.landing && pc.error == null) Box(Modifier.fillMaxSize().background(Cinema.letterbox))
        if (!pc.hasVideo && !pc.landing) AudioArt()

        if (!pip) GestureLayer(
            locked = locked,
            onTap = { controls = !controls; touchTick++ },
            onDoubleTap = { side ->
                when (side) {
                    -1 -> { pc.seekBy(-Prefs.seekStep * 1000L); feedback = Feedback(Icons.Rounded.FastRewind, "−${Prefs.seekStep} s") }
                    1 -> { pc.seekBy(Prefs.seekStep * 1000L); feedback = Feedback(Icons.Rounded.FastForward, "+${Prefs.seekStep} s") }
                    else -> { pc.toggle(); feedback = Feedback(if (pc.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (pc.playing) "Paused" else "Playing") }
                }
            },
            onFeedback = { feedback = it },
        )

        // Spinner while opening / buffering a network file.
        if ((pc.buffering < 100f || pc.landing) && pc.error == null && !pip) CircularProgressIndicator(Modifier.align(Alignment.Center).size(48.dp), color = Cinema.icon, strokeWidth = 3.dp)

        feedback?.let { f -> if (!pip) FeedbackPill(f, Modifier.align(Alignment.Center)) }

        AnimatedVisibility(controls && !locked && !pip && pc.error == null, enter = fadeIn(tween(Motion.fade)), exit = fadeOut(tween(Motion.fade))) {
            Controls(
                playFocus = playFocus,
                scrubbing = scrubbing,
                onScrub = { scrubbing = it; touchTick++ },
                onScrubEnd = { scrubbing?.let { pc.seekTo(it) }; scrubbing = null },
                onClose = onClose,
                onPanel = { panel = it; touchTick++ },
                onPip = onPip,
                onRotate = onRotate,
                onLock = { locked = true; controls = false },
                onTouch = { touchTick++ },
            )
        }

        if (locked && controls && !pip) Box(Modifier.align(Alignment.CenterStart).safeDrawingPadding().padding(Space.xl)) {
            CinemaButton(Icons.Rounded.LockOpen, "Unlock controls", size = 52.dp) { locked = false; controls = true }
        }

        if (!pip) PanelHost(panel, onDismiss = { panel = Panel.None }, onPanel = { panel = it }, onLoadSubtitle = onLoadSubtitle)

        AnimatedVisibility(banner && !controls && !pip && pc.error == null, Modifier.align(Alignment.TopStart),
            enter = fadeIn(tween(Motion.fade)), exit = fadeOut(tween(Motion.fade))) { ChannelBanner() }
        if (pc.upNextAt > 0 && !pip) UpNextCard(Modifier.align(Alignment.BottomEnd))

        pc.error?.let { msg -> if (!pip) ErrorOverlay(msg, onClose) }
        if (!pip && video) PromptHost()
    }
}

/* ---------------- gestures ---------------- */

@Composable
private fun GestureLayer(locked: Boolean, onTap: () -> Unit, onDoubleTap: (Int) -> Unit, onFeedback: (Feedback) -> Unit) {
    val ctx = LocalContext.current
    val activity = ctx as Activity
    val pc = PlayerController
    val audio = remember { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var size by remember { mutableStateOf(IntSize.Zero) }
    Box(Modifier.fillMaxSize().onSizeChanged { size = it }
        .pointerInput(locked) {
            detectTapGestures(
                onTap = { onTap() },
                onDoubleTap = { p -> if (!locked) onDoubleTap(when { p.x < size.width / 3f -> -1; p.x > size.width * 2f / 3f -> 1; else -> 0 }) },
            )
        }
        .pointerInput(locked, Prefs.gestures) {
            if (locked || !Prefs.gestures) return@pointerInput
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                var mode = 0 // 1 seek, 2 brightness, 3 volume, 4 pinch, 5 change channel
                // Live TV with more than one channel: up/down in the middle third changes channel
                val zapping = pc.current?.live == true && pc.items.size > 1
                var total = Offset.Zero
                var zoom = 1f
                val startTime = pc.time
                var seekTarget = startTime
                val maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val startVol = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                var vol = startVol
                val wa = activity.window.attributes
                val startBright = if (wa.screenBrightness >= 0) wa.screenBrightness
                    else runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(.5f)
                var bright = startBright
                // Ignore drags that start in the system gesture strips (top/bottom edges).
                val edge = 48.dp.toPx()
                if (down.position.y < edge || down.position.y > size.height - edge) return@awaitEachGesture
                do {
                    val ev = awaitPointerEvent()
                    if (ev.changes.count { it.pressed } >= 2) {
                        mode = 4
                        zoom *= ev.calculateZoom()
                        ev.changes.forEach { it.consume() }
                        continue
                    }
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    val d = ch.positionChange()
                    total += d
                    if (mode == 0 && total.getDistance() > viewConfiguration.touchSlop * 1.5f) {
                        mode = when {
                            abs(total.x) > abs(total.y) -> if (pc.seekable && pc.length > 0) 1 else -1
                            zapping && down.position.x > size.width / 3f && down.position.x < size.width * 2f / 3f -> 5
                            down.position.x < size.width / 2f -> 2
                            else -> 3
                        }
                    }
                    when (mode) {
                        1 -> {
                            // Full screen width ≈ 2 minutes, scaled down for short clips.
                            val span = minOf(120_000L, pc.length).toFloat()
                            seekTarget = (startTime + total.x / size.width * span).toLong().coerceIn(0, pc.length)
                            val diff = (seekTarget - startTime) / 1000
                            onFeedback(Feedback(if (diff >= 0) Icons.Rounded.FastForward else Icons.Rounded.FastRewind,
                                "${if (diff >= 0) "+" else "−"}${Fmt.time(abs(diff) * 1000)}   ${Fmt.time(seekTarget)}"))
                            ch.consume()
                        }
                        2 -> {
                            bright = (startBright - total.y / (size.height * .8f)).coerceIn(0.01f, 1f)
                            activity.window.attributes = activity.window.attributes.apply { screenBrightness = bright }
                            onFeedback(Feedback(Icons.Rounded.LightMode, "Brightness ${(bright * 100).roundToInt()}%", bright))
                            ch.consume()
                        }
                        3 -> {
                            vol = (startVol - total.y / (size.height * .8f) * maxVol).coerceIn(0f, maxVol.toFloat())
                            audio.setStreamVolume(AudioManager.STREAM_MUSIC, vol.roundToInt(), 0)
                            onFeedback(Feedback(Icons.AutoMirrored.Rounded.VolumeUp, "Volume ${(vol / maxVol * 100).roundToInt()}%", vol / maxVol))
                            ch.consume()
                        }
                        5 -> {
                            val dir = if (total.y < 0) 1 else -1
                            val armed = abs(total.y) > size.height * .12f
                            onFeedback(Feedback(if (dir > 0) Icons.Rounded.KeyboardArrowUp else Icons.Rounded.KeyboardArrowDown,
                                (if (armed) "" else if (dir > 0) "Next: " else "Previous: ") + (pc.channelAt(dir)?.label ?: "")))
                            ch.consume()
                        }
                        -1 -> ch.consume()
                    }
                } while (ev.changes.any { it.pressed })
                if (mode == 1) pc.seekTo(seekTarget)
                if (mode == 5 && abs(total.y) > size.height * .12f) pc.channel(if (total.y < 0) 1 else -1)
                if (mode == 4) {
                    val s = if (zoom > 1.08f) MediaPlayer.ScaleType.SURFACE_FIT_SCREEN else if (zoom < .92f) MediaPlayer.ScaleType.SURFACE_BEST_FIT else null
                    s?.let { pc.setScaleType(it); onFeedback(Feedback(Icons.Rounded.AspectRatio, zoomLabel(it))) }
                }
            }
        })
}

@Composable
private fun FeedbackPill(f: Feedback, modifier: Modifier) {
    Column(modifier.clip(RoundedCornerShape(Radius.lg)).background(Cinema.pill).border(1.dp, Cinema.pillRim, RoundedCornerShape(Radius.lg))
        .padding(horizontal = Space.xl, vertical = Space.m), horizontalAlignment = Alignment.CenterHorizontally) {
        Icon(f.icon, null, tint = Cinema.icon, modifier = Modifier.size(28.dp))
        Spacer(Modifier.height(6.dp))
        Text(f.text, style = Type.clock.copy(shadow = Cinema.shadow), color = Cinema.icon)
        f.level?.let { l ->
            Spacer(Modifier.height(Space.s))
            Box(Modifier.width(120.dp).height(4.dp).clip(CircleShape).background(Cinema.track)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(l.coerceIn(0f, 1f)).background(Cinema.icon))
            }
        }
    }
}

/* ---------------- controls ---------------- */

@Composable
private fun CinemaButton(icon: ImageVector, label: String, size: Dp = 44.dp, iconSize: Dp = size * .5f, pill: Boolean = true, tint: Color = Cinema.icon, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    Spot(src) {
        Box(modifier.size(size).clip(CircleShape).then(if (pill) Modifier.background(Cinema.pill).border(1.dp, Cinema.pillRim, CircleShape) else Modifier)
            .clickable(interactionSource = src, indication = spot(), role = Role.Button, onClickLabel = label, onClick = onClick), contentAlignment = Alignment.Center) {
            Icon(icon, label, tint = if (LocalSpotOn.current) LocalTokens.current.text else tint, modifier = Modifier.size(iconSize))
        }
    }
}

@Composable
private fun Controls(
    playFocus: FocusRequester,
    scrubbing: Long?, onScrub: (Long) -> Unit, onScrubEnd: () -> Unit, onClose: () -> Unit, onPanel: (Panel) -> Unit,
    onPip: (() -> Unit)?, onRotate: () -> Unit, onLock: () -> Unit, onTouch: () -> Unit,
) {
    val pc = PlayerController
    val item = pc.current
    var remaining by rememberSaveable { mutableStateOf(false) }
    Box(Modifier.fillMaxSize()) {
        // Top scrim + bar
        Box(Modifier.fillMaxWidth().height(140.dp).background(Cinema.scrimTop).align(Alignment.TopCenter))
        Box(Modifier.fillMaxWidth().height(200.dp).background(Cinema.scrimBottom).align(Alignment.BottomCenter))

        // TV remote: Up from the middle goes to the top bar, Down from the top bar back to play/pause
        val topBar = remember { FocusRequester() }
        Row(Modifier.fillMaxWidth().safeDrawingPadding().padding(horizontal = Space.s, vertical = Space.xs).align(Alignment.TopCenter)
            .focusProperties { down = playFocus }.focusRequester(topBar).focusRestorer().focusGroup(),
            verticalAlignment = Alignment.CenterVertically) {
            CinemaButton(Icons.AutoMirrored.Rounded.ArrowBack, "Close player", pill = false, onClick = onClose)
            Column(Modifier.weight(1f).padding(horizontal = Space.s)) {
                Text(item?.label ?: "", style = Type.heading.copy(shadow = Cinema.shadow), color = Cinema.icon, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val onNow = item?.takeIf { it.live }?.let { Epg.nowNext(it.playlist, it.epg).first }
                val line = listOfNotNull(onNow?.let { "Now: ${it.title}" }, pc.badge.ifEmpty { null }).joinToString("  ·  ")
                if (line.isNotEmpty()) Text(line, style = Type.caption.copy(shadow = Cinema.shadow), color = Cinema.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            CinemaButton(Icons.Rounded.ClosedCaption, "Subtitles", pill = false) { onPanel(Panel.Subtitles) }
            CinemaButton(Icons.Rounded.GraphicEq, "Audio track", pill = false) { onPanel(Panel.Audio) }
            if (pc.hasVideo && onPip != null) CinemaButton(Icons.Rounded.PictureInPictureAlt, "Picture-in-picture", pill = false, onClick = onPip)
            CinemaButton(Icons.Rounded.MoreVert, "More", pill = false) { onPanel(Panel.More) }
        }

        // Centre transport (for music it moves down into the bottom block, under the artwork)
        if (pc.hasVideo) Row(Modifier.align(Alignment.Center).focusProperties { up = topBar }.focusGroup(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.l)) {
            if (pc.items.size > 1) CinemaButton(Icons.Rounded.SkipPrevious, "Previous", size = 48.dp) { pc.prev(); onTouch() }
            CinemaButton(Icons.Rounded.Replay10, "Back ${Prefs.seekStep} seconds", size = 52.dp) { pc.seekBy(-Prefs.seekStep * 1000L); onTouch() }
            CinemaButton(if (pc.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (pc.playing) "Pause" else "Play", size = 72.dp, iconSize = 40.dp, modifier = Modifier.focusRequester(playFocus)) { pc.toggle(); onTouch() }
            CinemaButton(Icons.Rounded.Forward10, "Forward ${Prefs.seekStep} seconds", size = 52.dp) { pc.seekBy(Prefs.seekStep * 1000L); onTouch() }
            if (pc.items.size > 1) CinemaButton(Icons.Rounded.SkipNext, "Next", size = 48.dp, tint = if (pc.index < pc.items.lastIndex) Cinema.icon else Cinema.dim) { pc.next(); onTouch() }
        }

        // Bottom: seek + tools
        Column(Modifier.fillMaxWidth().align(Alignment.BottomCenter).safeDrawingPadding().padding(horizontal = Space.l, vertical = Space.s)) {
            if (!pc.hasVideo) Row(Modifier.fillMaxWidth().padding(bottom = Space.s), horizontalArrangement = Arrangement.spacedBy(Space.l, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically) {
                if (pc.items.size > 1) CinemaButton(Icons.Rounded.SkipPrevious, "Previous", size = 48.dp) { pc.prev(); onTouch() }
                CinemaButton(Icons.Rounded.Replay10, "Back ${Prefs.seekStep} seconds", size = 52.dp) { pc.seekBy(-Prefs.seekStep * 1000L); onTouch() }
                CinemaButton(if (pc.playing) Icons.Rounded.Pause else Icons.Rounded.PlayArrow, if (pc.playing) "Pause" else "Play", size = 64.dp, iconSize = 36.dp, modifier = Modifier.focusRequester(playFocus)) { pc.toggle(); onTouch() }
                CinemaButton(Icons.Rounded.Forward10, "Forward ${Prefs.seekStep} seconds", size = 52.dp) { pc.seekBy(Prefs.seekStep * 1000L); onTouch() }
                if (pc.items.size > 1) CinemaButton(Icons.Rounded.SkipNext, "Next", size = 48.dp) { pc.next(); onTouch() }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                val shown = scrubbing ?: pc.time
                Text(Fmt.time(shown), style = Type.clock.copy(shadow = Cinema.shadow), color = Cinema.icon, modifier = Modifier.widthIn(min = 52.dp))
                SeekBar(pc.time, pc.length, scrubbing, pc.chapters.map { it.timeOffset }, onScrub, onScrubEnd, Modifier.weight(1f).padding(horizontal = Space.s))
                Text(if (pc.length <= 0 && pc.time > 0 && !pc.landing) "LIVE" else if (remaining) "−" + Fmt.time(pc.length - shown) else Fmt.time(pc.length), style = Type.clock.copy(shadow = Cinema.shadow), color = Cinema.icon,
                    modifier = Modifier.widthIn(min = 52.dp).heightIn(min = 44.dp).clickable(onClickLabel = "Switch between length and time left") { remaining = !remaining }.wrapContentHeight())
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (!Tv.on) {
                    CinemaButton(Icons.Rounded.Lock, "Lock controls", pill = false, onClick = onLock)
                    CinemaButton(Icons.Rounded.ScreenRotation, "Rotate", pill = false, onClick = onRotate)
                }
                ToolChip(Icons.Rounded.AspectRatio, zoomLabel(pc.scale)) {
                    val i = zoomModes.indexOfFirst { it.first == pc.scale }
                    pc.setScaleType(zoomModes[(i + 1) % 3].first); onTouch()
                }
                ToolChip(Icons.Rounded.Speed, if (pc.rate == 1f) "1×" else "${pc.rate}×") { onPanel(Panel.Speed) }
                Spacer(Modifier.weight(1f))
                if (pc.chapters.size > 1) ToolChip(Icons.Rounded.Bookmarks, "Chapters") { onPanel(Panel.Chapters) }
                if (pc.items.size > 1) ToolChip(Icons.Rounded.QueueMusic, "${pc.index + 1} / ${pc.items.size}") { onPanel(Panel.Queue) }
            }
        }
    }
}

@Composable
private fun ToolChip(icon: ImageVector, text: String, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    Spot(src) {
        val c = if (LocalSpotOn.current) LocalTokens.current.text else Cinema.icon
        Row(Modifier.padding(horizontal = 4.dp).minimumInteractiveComponentSize().height(36.dp).clip(RoundedCornerShape(Radius.pill)).background(Cinema.pill).border(1.dp, Cinema.pillRim, RoundedCornerShape(Radius.pill))
            .clickable(interactionSource = src, indication = spot(radius = Radius.pill), role = Role.Button, onClick = onClick).padding(horizontal = Space.m), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, null, tint = c, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(text, style = Type.caption, color = c, maxLines = 1)
        }
    }
}

@Composable
internal fun SeekBar(time: Long, length: Long, scrubbing: Long?, marks: List<Long>, onScrub: (Long) -> Unit, onEnd: () -> Unit, modifier: Modifier) {
    val accent = LocalTokens.current.accent
    var w by remember { mutableIntStateOf(1) }
    val shown = scrubbing ?: time
    val frac = if (length > 0) (shown.toFloat() / length).coerceIn(0f, 1f) else 0f
    fun at(x: Float) = if (length > 0) (x / w * length).toLong().coerceIn(0, length) else 0L
    var focused by remember { mutableStateOf(false) }
    Box(modifier.height(44.dp).onSizeChanged { w = it.width.coerceAtLeast(1) }
        // TV remote: select the bar, then Left/Right move along it; letting go jumps there
        .onFocusChanged { focused = it.isFocused }
        .onKeyEvent { ev ->
            val dir = when (ev.key) { Key.DirectionLeft -> -1; Key.DirectionRight -> 1; else -> 0 }
            if (dir == 0 || length <= 0) return@onKeyEvent false
            when (ev.type) {
                KeyEventType.KeyDown -> {
                    val step = Prefs.seekStep * 1000L * (if (ev.nativeKeyEvent.repeatCount > 8) 4 else 1)
                    onScrub(((scrubbing ?: time) + dir * step).coerceIn(0, length))
                }
                KeyEventType.KeyUp -> onEnd()
            }
            true
        }
        .focusable(enabled = length > 0)
        .pointerInput(length) {
            detectTapGestures(onTap = { if (length > 0) { onScrub(at(it.x)); onEnd() } })
        }
        .pointerInput(length) {
            detectHorizontalDragGestures(onDragStart = { onScrub(at(it.x)) }, onDragEnd = onEnd, onDragCancel = onEnd) { ch, _ -> onScrub(at(ch.position.x)); ch.consume() }
        }, contentAlignment = Alignment.CenterStart) {
        Canvas(Modifier.fillMaxWidth().height(if (scrubbing != null || focused) 8.dp else 4.dp)) {
            val r = CornerRadius(size.height / 2)
            drawRoundRect(Cinema.track, size = size, cornerRadius = r)
            drawRoundRect(accent, size = Size(size.width * frac, size.height), cornerRadius = r)
            if (length > 0) marks.filter { it > 0 }.forEach { m ->
                val x = size.width * (m.toFloat() / length)
                drawRect(Cinema.tick, topLeft = Offset(x - 1.dp.toPx(), 0f), size = Size(2.dp.toPx(), size.height))
            }
        }
        val knob = if (focused) 24.dp else 16.dp
        Box(Modifier.offset { androidx.compose.ui.unit.IntOffset((w * frac - (knob / 2).toPx()).roundToInt(), 0) }.size(knob).clip(CircleShape).background(Cinema.thumb)
            .then(if (focused) Modifier.border(3.dp, accent, CircleShape) else Modifier))
    }
}

/* ---------------- audio-only view ---------------- */

private val clockFmt: java.text.DateFormat get() = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)

/** Live TV: channel number, name and what's on now / next, shown briefly after switching. */
@Composable
private fun ChannelBanner() {
    val pc = PlayerController
    val item = pc.current ?: return
    Epg.version
    val (now, next) = Epg.nowNext(item.playlist, item.epg)
    Column(Modifier.safeDrawingPadding().padding(Space.l).widthIn(max = 420.dp).clip(RoundedCornerShape(Radius.lg)).background(Cinema.pill)
        .border(1.dp, Cinema.pillRim, RoundedCornerShape(Radius.lg)).padding(Space.m)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (item.logo.isNotEmpty()) {
                coil3.compose.AsyncImage(item.logo, null, contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    modifier = Modifier.size(40.dp).clip(RoundedCornerShape(Radius.sm)).background(Cinema.tile).padding(Space.xs))
                Spacer(Modifier.width(Space.m))
            }
            Column(Modifier.weight(1f, fill = false)) {
                Text("${pc.index + 1} / ${pc.items.size}", style = Type.caption.copy(shadow = Cinema.shadow), color = Cinema.dim)
                Text(item.label, style = Type.title.copy(shadow = Cinema.shadow), color = Cinema.icon, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        now?.let { p ->
            Spacer(Modifier.height(Space.s))
            Text("Now  ${p.title}", style = Type.small.copy(shadow = Cinema.shadow), color = Cinema.icon, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Spacer(Modifier.height(Space.xs))
            Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(Cinema.track)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(p.progress(System.currentTimeMillis()).coerceAtLeast(.02f)).background(Cinema.icon))
            }
        }
        next?.let { p ->
            Spacer(Modifier.height(Space.xs))
            Text("Next  ${clockFmt.format(p.start)}  ${p.title}", style = Type.caption.copy(shadow = Cinema.shadow), color = Cinema.dim, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (now == null && next == null) Text("Swipe up or down in the middle for the next channel", style = Type.caption.copy(shadow = Cinema.shadow), color = Cinema.dim)
    }
}

/** After an episode: the next one starts in a few seconds unless stopped. */
@Composable
private fun UpNextCard(modifier: Modifier) {
    val pc = PlayerController
    val next = pc.items.getOrNull(pc.index + 1) ?: return
    var left by remember(pc.upNextAt) { mutableIntStateOf(((pc.upNextAt - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0)) }
    LaunchedEffect(pc.upNextAt) { while (left > 0) { delay(1000); left = ((pc.upNextAt - System.currentTimeMillis()) / 1000).toInt().coerceAtLeast(0) } }
    Column(modifier.safeDrawingPadding().padding(Space.xl).widthIn(max = 360.dp).clip(RoundedCornerShape(Radius.lg)).background(Cinema.pill)
        .border(1.dp, Cinema.pillRim, RoundedCornerShape(Radius.lg)).padding(Space.l)) {
        Text("Up next · in $left s", style = Type.caption.copy(shadow = Cinema.shadow), color = Cinema.dim)
        Spacer(Modifier.height(Space.xs))
        Text(next.label, style = Type.title.copy(shadow = Cinema.shadow), color = Cinema.icon, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Spacer(Modifier.height(Space.m))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
            val cSrc = remember { MutableInteractionSource() }
            Spot(cSrc) {
                Box(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(Radius.md)).border(1.dp, Cinema.pillRim, RoundedCornerShape(Radius.md))
                    .clickable(interactionSource = cSrc, indication = spot(radius = Radius.md), role = Role.Button, onClickLabel = "Don't play the next episode") { pc.stopAfterEpisode() }.padding(horizontal = Space.l), contentAlignment = Alignment.Center) {
                    Text("Cancel", style = Type.bodyStrong, color = if (LocalSpotOn.current) LocalTokens.current.text else Cinema.icon)
                }
            }
            Box(Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(Radius.md)).background(Cinema.icon)
                .clickable(role = Role.Button, onClickLabel = "Play the next episode now") { pc.playUpNext() }.padding(horizontal = Space.l), contentAlignment = Alignment.Center) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = Cinema.letterbox, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(Space.xs))
                    Text("Play now", style = Type.bodyStrong, color = Cinema.letterbox)
                }
            }
        }
    }
}

@Composable
private fun AudioArt() {
    val pc = PlayerController
    val accent = LocalTokens.current.accent
    BoxWithConstraints(Modifier.fillMaxSize().background(Brush.radialGradient(listOf(accent.copy(.35f), Cinema.audioBase), radius = 1400f))) {
        // Artwork + title fill the space between the top bar and the bottom controls.
        val art = minOf(180.dp, maxHeight * .26f, maxWidth * .5f)
        Column(Modifier.fillMaxWidth().padding(top = 72.dp, bottom = 190.dp).fillMaxHeight().padding(horizontal = Space.xxl),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
            Box(Modifier.size(art).clip(RoundedCornerShape(Radius.xl)).background(Cinema.tile).border(1.dp, Cinema.pillRim, RoundedCornerShape(Radius.xl)),
                contentAlignment = Alignment.Center) { Icon(Icons.Rounded.MusicNote, null, tint = Cinema.dim, modifier = Modifier.size(art * .45f)) }
            Spacer(Modifier.height(Space.l))
            Text(pc.current?.label ?: "", style = Type.title, color = Cinema.icon, maxLines = 2, overflow = TextOverflow.Ellipsis)
            if (pc.badge.isNotEmpty()) { Spacer(Modifier.height(Space.xs)); Text(pc.badge, style = Type.small, color = Cinema.dim) }
        }
    }
}

@Composable
private fun ErrorOverlay(msg: String, onClose: () -> Unit) {
    Box(Modifier.fillMaxSize().background(Cinema.errorScrim), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(Space.xxl).widthIn(max = 420.dp)) {
            Icon(Icons.Rounded.ErrorOutline, null, tint = Cinema.icon, modifier = Modifier.size(44.dp))
            Spacer(Modifier.height(Space.m))
            Text(msg, style = Type.body, color = Cinema.icon)
            Spacer(Modifier.height(Space.l))
            Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                ToolChip(Icons.Rounded.Refresh, "Try again") { PlayerController.error = null; PlayerController.load(PlayerController.index) }
                if (PlayerController.index < PlayerController.items.lastIndex) ToolChip(Icons.Rounded.SkipNext, if (PlayerController.current?.live == true) "Next channel" else "Next file") { PlayerController.next() }
                ToolChip(Icons.Rounded.Close, "Close") { onClose() }
            }
        }
    }
}

/* ---------------- panels (follow the theme) ---------------- */

@Composable
private fun PanelHost(panel: Panel, onDismiss: () -> Unit, onPanel: (Panel) -> Unit, onLoadSubtitle: () -> Unit) {
    val t = LocalTokens.current
    val landscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    AnimatedVisibility(panel != Panel.None, enter = fadeIn(tween(Motion.fade)), exit = fadeOut(tween(Motion.fade))) {
        Box(Modifier.fillMaxSize().background(Cinema.panelScrim).focusProperties { canFocus = false }.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onDismiss))
    }
    Box(Modifier.fillMaxSize(), contentAlignment = if (landscape) Alignment.CenterEnd else Alignment.BottomCenter) {
        AnimatedVisibility(panel != Panel.None,
            enter = if (landscape) slideInHorizontally(tween(Motion.screen)) { it } else slideInVertically(tween(Motion.screen)) { it },
            exit = if (landscape) slideOutHorizontally(tween(Motion.fade)) { it } else slideOutVertically(tween(Motion.fade)) { it }) {
            val shape = if (landscape) RoundedCornerShape(topStart = Radius.xl, bottomStart = Radius.xl) else RoundedCornerShape(topStart = Radius.xl, topEnd = Radius.xl)
            var last by remember { mutableStateOf(panel) }
            if (panel != Panel.None) last = panel
            val into = remember { FocusRequester() }
            LaunchedEffect(last) { if (Tv.on) { withFrameNanos { }; withFrameNanos { }; runCatching { into.requestFocus() } } }
            Column(
                (if (landscape) Modifier.fillMaxHeight().width(380.dp) else Modifier.fillMaxWidth().heightIn(max = 520.dp))
                    .clip(shape).background(t.sheetTint).border(1.dp, t.hairline, shape)
                    .focusProperties { canFocus = false }.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    .focusRequester(into).focusGroup()
                    .safeDrawingPadding().padding(Space.l).verticalScroll(rememberScrollState()),
            ) {
                when (last) {
                    Panel.Audio -> AudioPanel()
                    Panel.Subtitles -> SubtitlePanel(onLoadSubtitle)
                    Panel.More -> MorePanel(onPanel)
                    Panel.Speed -> SpeedPanel()
                    Panel.Zoom -> ZoomPanel()
                    Panel.Chapters -> ChaptersPanel(onDismiss)
                    Panel.Sleep -> SleepPanel(onDismiss)
                    Panel.Info -> InfoPanel()
                    Panel.Queue -> QueuePanel(onDismiss)
                    Panel.None -> {}
                }
            }
        }
    }
}

@Composable
private fun PanelTitle(text: String) = T(text, Type.title, modifier = Modifier.padding(bottom = Space.m))

@Composable
private fun Choice(text: String, selected: Boolean, sub: String? = null, onClick: () -> Unit) {
    val src = remember { MutableInteractionSource() }
    Spot(src) {
    val t = LocalTokens.current
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(Radius.md)).background(if (selected) t.accentSoft else Color.Transparent)
        .clickable(interactionSource = src, indication = spot(radius = Radius.md), role = Role.RadioButton, onClick = onClick).padding(horizontal = Space.m, vertical = Space.m), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            T(text, Type.bodyStrong, if (selected) t.accentText else t.text, maxLines = 2)
            sub?.let { T(it, Type.small, t.muted, maxLines = 2) }
        }
        if (selected) Icon(Icons.Rounded.Check, null, tint = t.accentText, modifier = Modifier.size(20.dp))
    }
    }
}

@Composable
private fun DelayRow(label: String, ms: Long, onChange: (Long) -> Unit) {
    val t = LocalTokens.current
    Column(Modifier.fillMaxWidth().padding(top = Space.m).card(Radius.md).padding(Space.m)) {
        T(label, Type.caption, t.muted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconBtn(Icons.Rounded.Remove, "50 ms earlier", filled = true) { onChange(ms - 50) }
            T(if (ms == 0L) "In sync" else "${if (ms > 0) "+" else ""}$ms ms", Type.bodyStrong, modifier = Modifier.weight(1f).padding(horizontal = Space.m))
            if (ms != 0L) IconBtn(Icons.Rounded.RestartAlt, "Reset", tint = t.muted) { onChange(0) }
            IconBtn(Icons.Rounded.Add, "50 ms later", filled = true) { onChange(ms + 50) }
        }
    }
}

@Composable
private fun AudioPanel() {
    val pc = PlayerController
    PanelTitle("Audio")
    if (pc.audioTracks.isEmpty()) T("No audio tracks.", Type.small, LocalTokens.current.muted)
    pc.audioTracks.forEach { tr -> Choice(tr.name, tr.id == pc.audioTrack) { pc.selectAudio(tr.id) } }
    DelayRow("Audio delay (fix lip-sync)", pc.audioDelay) { pc.setAudioDelayMs(it) }
    if (Prefs.passthrough) T("Passthrough is on: Dolby and DTS go to your receiver untouched.", Type.small, LocalTokens.current.muted, Modifier.padding(top = Space.m))
}

@Composable
private fun SubtitlePanel(onLoad: () -> Unit) {
    val pc = PlayerController
    val t = LocalTokens.current
    PanelTitle("Subtitles")
    pc.spuTracks.forEach { tr -> Choice(if (tr.id == -1) "Off" else tr.name, tr.id == pc.spuTrack) { pc.selectSpu(tr.id) } }
    if (pc.spuTracks.isEmpty()) T("This video has no subtitles built in.", Type.small, t.muted)
    Spacer(Modifier.height(Space.s))
    val loadSrc = remember { MutableInteractionSource() }
    Spot(loadSrc) {
        val t = LocalTokens.current
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).clickable(interactionSource = loadSrc, indication = spot(radius = Radius.md), onClick = onLoad).padding(Space.m), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.UploadFile, null, tint = t.accentText); Spacer(Modifier.width(Space.m))
            Column { T("Load a subtitle file…", Type.bodyStrong, t.accentText); T("SRT, ASS/SSA, VTT, SUB/IDX, SUP", Type.small, t.muted) }
        }
    }
    DelayRow("Subtitle delay", pc.spuDelay) { pc.setSpuDelayMs(it) }
}

@Composable
private fun MorePanel(onPanel: (Panel) -> Unit) {
    val pc = PlayerController
    val t = LocalTokens.current
    PanelTitle("More")
    @Composable fun row(icon: ImageVector, title: String, value: String, p: Panel) =
        RowItem(icon, title, trailing = { val tt = LocalTokens.current; Row(verticalAlignment = Alignment.CenterVertically) { T(value, Type.small, tt.muted); Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = tt.faint) } }) { onPanel(p) }
    Group {
        row(Icons.Rounded.Speed, "Playback speed", if (pc.rate == 1f) "Normal" else "${pc.rate}×", Panel.Speed); GroupDivider()
        row(Icons.Rounded.AspectRatio, "Zoom & aspect", zoomLabel(pc.scale), Panel.Zoom); GroupDivider()
        if (pc.chapters.size > 1) { row(Icons.Rounded.Bookmarks, "Chapters", "${pc.chapters.size}", Panel.Chapters); GroupDivider() }
        row(Icons.Rounded.Bedtime, "Sleep timer", when { pc.sleepAtEnd -> "End of file"; pc.sleepAt > 0 -> "${((pc.sleepAt - System.currentTimeMillis()) / 60000) + 1} min"; else -> "Off" }, Panel.Sleep); GroupDivider()
        row(Icons.Rounded.Info, "File info", pc.decodedBy, Panel.Info)
    }
}

@Composable
private fun SpeedPanel() {
    val pc = PlayerController
    val t = LocalTokens.current
    PanelTitle("Playback speed")
    T(if (pc.rate == 1f) "Normal" else "%.2f×".format(pc.rate), Type.hero, t.accentText)
    BeadSlider(pc.rate, { pc.changeRate((it * 20).roundToInt() / 20f) }, .25f..4f, step = .05f,
        bubble = if (pc.rate == 1f) "1×" else "%.2f×".format(pc.rate), desc = "Playback speed", modifier = Modifier.padding(vertical = Space.s))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        listOf(.5f, .75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 3f).forEach { r -> Chip(if (r == 1f) "Normal" else "${r}×", pc.rate == r) { pc.changeRate(r) } }
    }
    T("Pitch stays natural at every speed.", Type.small, t.muted, Modifier.padding(top = Space.m))
}

@Composable
private fun ZoomPanel() {
    val pc = PlayerController
    PanelTitle("Zoom & aspect")
    zoomModes.forEach { (s, label) ->
        Choice(label, pc.scale == s, when (s) {
            MediaPlayer.ScaleType.SURFACE_BEST_FIT -> "Whole picture, bars if needed"
            MediaPlayer.ScaleType.SURFACE_FIT_SCREEN -> "Fills the screen, trims the edges (pinch out)"
            MediaPlayer.ScaleType.SURFACE_FILL -> "Fills the screen, may squash the picture"
            else -> null
        }) { pc.setScaleType(s) }
    }
}

@Composable
private fun ChaptersPanel(onDone: () -> Unit) {
    val pc = PlayerController
    PanelTitle("Chapters")
    pc.chapters.forEachIndexed { i, c ->
        val current = pc.time >= c.timeOffset && (i == pc.chapters.lastIndex || pc.time < pc.chapters[i + 1].timeOffset)
        Choice(c.name?.takeIf { it.isNotBlank() } ?: "Chapter ${i + 1}", current, Fmt.time(c.timeOffset)) { pc.chapter(c); onDone() }
    }
}

@Composable
private fun SleepPanel(onDone: () -> Unit) {
    val pc = PlayerController
    PanelTitle("Sleep timer")
    Choice("Off", pc.sleepAt == 0L && !pc.sleepAtEnd) { pc.sleepIn(0); onDone() }
    listOf(15, 30, 45, 60, 90).forEach { m -> Choice("$m minutes", false) { pc.sleepIn(m); onDone() } }
    Choice("At the end of this file", pc.sleepAtEnd) { pc.sleepAtEndOfItem(); onDone() }
}

@Composable
private fun InfoPanel() {
    val pc = PlayerController
    val t = LocalTokens.current
    var info by remember { mutableStateOf(pc.info()) }
    LaunchedEffect(Unit) { while (true) { delay(1500); info = pc.info() } }
    PanelTitle("File info")
    @Composable fun section(title: String, lines: List<String>) {
        if (lines.isEmpty()) return
        SectionLabel(title)
        Group { lines.forEachIndexed { i, l -> if (i > 0) GroupDivider(); RowItem(null, l.substringBefore(" ·· "), l.substringAfter(" ·· ", "").replace(" ·· ", " · ").ifEmpty { null }) } }
    }
    T(pc.current?.title ?: "", Type.bodyStrong)
    T(pc.current?.uri?.let { android.net.Uri.decode(it) }?.replace(Regex("//[^/@]+@"), "//") ?: "", Type.small, t.muted, maxLines = 3)
    info?.let { i ->
        section("Video", i.video); section("Audio", i.audio); section("Subtitles", i.subs)
        SectionLabel("Playback")
        Group {
            RowItem(null, "Decoder", pc.decodedBy); GroupDivider()
            RowItem(null, "Bitrate", if (i.bitrate > 0) "%.1f Mbit/s".format(i.bitrate * 8000 / 1000) else "—"); GroupDivider()
            RowItem(null, "Dropped frames", "${i.dropped}")
        }
    }
}

@Composable
private fun QueuePanel(onDone: () -> Unit) {
    val pc = PlayerController
    PanelTitle("Up next")
    // Big IPTV lists can hold tens of thousands of channels: start just above the one playing and show the next 120.
    val from = (pc.index - 2).coerceAtLeast(0); val to = (from + 120).coerceAtMost(pc.items.size)
    for (i in from until to) { val it = pc.items[i]; Choice(it.title, i == pc.index, if (i == pc.index) "Playing" else null) { pc.load(i); onDone() } }
}

/**
 * TV remote and media keys for the player. The player screen (or the playlist box gone full screen) hands every
 * key event here before the normal handling, because with the controls hidden nothing on screen has focus.
 */
object PlayerKeys {
    var handler: ((KeyEvent) -> Boolean)? = null
    fun dispatch(e: KeyEvent) = handler?.invoke(e) == true
}
