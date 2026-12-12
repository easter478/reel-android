package com.reel.player.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Subtitles
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import com.reel.player.BuildConfig
import com.reel.player.data.*
import com.reel.player.Nav
import com.reel.player.Route
import com.reel.player.tabBarClearance
import com.reel.player.ui.*
import org.videolan.libvlc.LibVLC
import kotlinx.coroutines.launch
import androidx.compose.ui.unit.dp

@Composable
fun SettingsScreen() {
    val t = LocalTokens.current
    var clear by remember { mutableStateOf(false) }
    var phone by remember { mutableStateOf(false) }
    var showNotes by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var logs by remember { mutableStateOf(false) }
    var codecs by remember { mutableStateOf(false) }
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val scope = rememberCoroutineScope()
    val up = Updater.state
    // back from Android's "Install unknown apps" page: carry on with the update
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) Updater.retryAfterPermission(ctx)?.let { r -> scope.launch { Updater.install(ctx, r) } }
        }
        owner.lifecycle.addObserver(obs); onDispose { owner.lifecycle.removeObserver(obs) }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.l).padding(bottom = tabBarClearance())) {
        ScreenHeader("Settings")

        SectionLabel("Appearance")
        Group {
            Column(Modifier.padding(Space.l)) {
                T("Theme", Type.bodyStrong); Spacer(Modifier.height(Space.s))
                Segmented(ThemeMode.entries, Prefs.theme, { it.label }) { Prefs.putTheme(it) }
            }
        }

        val tv = com.reel.player.ui.Tv.on
        if (tv) {
            SectionLabel("Live TV")
            Group {
                ChoiceRow(Icons.Rounded.Dashboard, "Layout", TvLayout.entries, Prefs.tvLayout, { it.label }, hint = { it.hint }) { Prefs.putTvLayout(it) }
                GroupDivider()
                ToggleRow(Icons.Rounded.SmartDisplay, "Preview while browsing", "The mini player plays the channel you've selected. OK on a channel always opens it full screen.", Prefs.plPreview) { Prefs.putPlPreview(it) }
            }
        }

        if (!tv) SectionLabel("On this phone")
        if (!tv) Group {
            val n = remember(LocalLibrary.videos, LocalLibrary.music) { LocalLibrary.folders.size }
            RowItem(Icons.Rounded.Folder, "Folders", if (n == 0) "Browse the phone's video folders" else "$n folders with videos",
                trailing = { androidx.compose.material3.Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = t.muted) }) { Nav.go(Route.Folders) }
            GroupDivider()
            ToggleRow(Icons.Rounded.Animation, "Moving thumbnails", "Video pictures slowly flip through frames from across each video, so you can tell them apart instead of seeing an intro or logo. Frames are taken once and kept.", Prefs.thumbCycle) { Prefs.putThumbCycle(it) }
        }

        SectionLabel("Playback")
        Group {
            ToggleRow(Icons.Rounded.History, "Resume where you left off", "Picks up each video at the spot you stopped.", Prefs.resume) { Prefs.putResume(it) }
            GroupDivider()
            ToggleRow(Icons.Rounded.SkipNext, "Play the next file or episode", "When one ends, the next in the folder starts. Episodes show Up next with a few seconds to cancel.", Prefs.autoNext) { Prefs.putAutoNext(it) }
            if (!tv) GroupDivider()
            if (!tv) ToggleRow(Icons.Rounded.Headphones, "Keep playing in the background", "Sound continues with the screen off or in another app. Controls stay in the notification shade.", Prefs.backgroundPlay) { Prefs.putBackgroundPlay(it) }
            if (!tv) GroupDivider()
            if (!tv) ToggleRow(Icons.Rounded.PictureInPicture, "Picture-in-picture on Home", "Going home while a video plays shrinks it to a floating window.", Prefs.autoPip) { Prefs.putAutoPip(it) }
            if (!tv) GroupDivider()
            if (!tv) ToggleRow(Icons.Rounded.Swipe, "Swipe gestures", "Left side: brightness. Right side: volume. Sideways: seek. Double-tap: skip. Pinch: fill the screen.", Prefs.gestures) { Prefs.putGestures(it) }
            GroupDivider()
            ChoiceRow(Icons.Rounded.FastForward, "Skip step", listOf(5, 10, 15, 30, 60), Prefs.seekStep, { "$it s" }) { Prefs.putSeekStep(it) }
            GroupDivider()
            ChoiceRow(Icons.Rounded.Speed, "Default speed", listOf(.75f, 1f, 1.25f, 1.5f, 2f), Prefs.defaultSpeed, { if (it == 1f) "Normal" else "${it}×" }) { Prefs.putDefaultSpeed(it) }
            if (!tv) GroupDivider()
            if (!tv) ChoiceRow(Icons.Rounded.ScreenRotation, "Screen rotation", Orientation.entries, Prefs.orientation, { it.label }) { Prefs.putOrientation(it) }
        }

        SectionLabel("Decoding")
        Group {
            ChoiceRow(Icons.Rounded.Memory, "Decoder", Decoder.entries, Prefs.decoder, { it.label }, hint = { it.hint }) { Prefs.putDecoder(it) }
            GroupDivider()
            ToggleRow(Icons.Rounded.SurroundSound, "Audio passthrough", "Sends Dolby TrueHD / Atmos, DTS-HD MA and Dolby Digital untouched to an HDMI receiver or soundbar. Leave off for phone speakers and headphones.", Prefs.passthrough) { Prefs.putPassthrough(it) }
        }

        SectionLabel("Subtitles")
        Group {
            ChoiceRow(Icons.Rounded.Subtitles, "Text size", SubSize.entries, Prefs.subSize, { it.label }) { Prefs.putSubSize(it) }
            GroupDivider()
            ToggleRow(Icons.Rounded.FormatColorFill, "Shaded background", "A dark box behind subtitles for bright scenes.", Prefs.subBackground) { Prefs.putSubBackground(it) }
        }

        SectionLabel("Network")
        Group {
            ChoiceRow(Icons.Rounded.CloudSync, "Buffer", listOf(600, 1500, 3000, 6000, 10000), Prefs.networkCache,
                { "${it / 1000.0} s" }, hint = { "More buffer rides out slow Wi-Fi with big remuxes; less starts faster." }) { Prefs.putNetworkCache(it) }
        }

        SectionLabel("Playlists")
        Group {
            if (!tv) ToggleRow(Icons.Rounded.SmartDisplay, "Preview on tap", "Tapping a channel or video plays it in a box at the top while the list stays below. Tap it again, or the video, for full screen. Off: taps go straight to full screen.", Prefs.plPreview) { Prefs.putPlPreview(it) }
            if (!tv) GroupDivider()
            ToggleRow(Icons.Rounded.Explicit, "Show the Adult 18+ tab", "Playlists put XXX / 18+ channels and videos in their own tab. Turn off to hide that tab and leave them out of search.", Prefs.plAdult) { Prefs.putPlAdult(it) }
        }

        SectionLabel("Phone remote")
        Group {
            RowItem(Icons.Rounded.PhonelinkRing, "Control from your phone",
                if (Prefs.remoteOn) "On · scan the QR code to add playlists and pick channels from a phone" else "Off · add playlists and pick channels from a phone on the same Wi-Fi") { phone = true }
        }

        SectionLabel("Problems")
        Group {
            if (Playlists.list.isNotEmpty()) {
                RowItem(Icons.Rounded.FactCheck, "Check playlists", "Account status, expiry date, working channels and TV guide for each playlist") { checking = true }
                GroupDivider()
            }
            RowItem(Icons.Rounded.Memory, "Codecs on this device", "Which video and audio formats this ${if (tv) "TV" else "device"} plays in hardware, in software, or not at all") { codecs = true }
            GroupDivider()
            val errs = AppLog.entries.count { it.level == AppLog.Level.Error }
            val warns = AppLog.entries.count { it.level == AppLog.Level.Warn }
            RowItem(Icons.Rounded.ReceiptLong, "Logs", when {
                errs + warns == 0 -> "No failures recorded · what Reel did, newest first"
                else -> listOfNotNull(errs.takeIf { it > 0 }?.let { if (it == 1) "1 failure" else "$it failures" }, warns.takeIf { it > 0 }?.let { if (it == 1) "1 warning" else "$it warnings" }).joinToString(" · ") +
                    " · latest: " + (AppLog.entries.lastOrNull { it.level != AppLog.Level.Info }?.msg ?: "")
            }, trailing = if (errs > 0) { { T("$errs", Type.bodyStrong, LocalTokens.current.bad) } } else null) { logs = true }
        }

        SectionLabel("History")
        Group {
            RowItem(Icons.Rounded.DeleteSweep, "Clear watch history", if (tv) "Resume spots of films and episodes" else "${History.items.size} items · resume spots and Continue watching") { clear = true }
        }

        SectionLabel("About")
        Group {
            RowItem(Icons.Rounded.SystemUpdate, "Check for updates", when (up) {
                Updater.State.Idle -> "Looks for a newer version on GitHub"
                Updater.State.Checking -> "Checking GitHub…"
                Updater.State.UpToDate -> "You have the newest version (${BuildConfig.VERSION_NAME})"
                is Updater.State.Available -> "Version ${up.r.version} is ready · select to download and install"
                is Updater.State.Downloading -> "Downloading ${up.r.version}… ${up.pct}%"
                Updater.State.Installing -> "Android will ask you to confirm the update"
                is Updater.State.NeedsPermission -> "Allow Reel IPTV to install apps, then come back"
                is Updater.State.Failed -> up.msg
            }, trailing = when (up) {
                is Updater.State.Available -> { { T("New", Type.bodyStrong, LocalTokens.current.accentText) } }
                else -> null
            }) {
                when (up) {
                    is Updater.State.Available -> showNotes = true
                    is Updater.State.NeedsPermission -> if (!Updater.openInstallPermission(ctx))
                        android.widget.Toast.makeText(ctx, "Turn on \"Apps from unknown sources\" for Reel IPTV in the TV's settings (Fire TV: My Fire TV › Developer options).", android.widget.Toast.LENGTH_LONG).show()
                    is Updater.State.Downloading, Updater.State.Installing, Updater.State.Checking -> {}
                    else -> scope.launch { if (Updater.check() != null) showNotes = true }
                }
            }
            GroupDivider()
            ToggleRow(Icons.Rounded.NotificationsActive, "Tell me when there's a new version", "Checks GitHub once a day", Prefs.updateNotify) { Prefs.putUpdateNotify(it) }
            GroupDivider()
            RowItem(Icons.Rounded.Info, "Reel IPTV ${BuildConfig.VERSION_NAME}", if (tv) "IPTV player for M3U playlists and IPTV logins, with a TV guide and a phone remote." else "Plays every common and rare format: MKV, MP4, AVI, TS/M2TS, ISO; HEVC, AV1, VP9, VC-1, MPEG-2, ProRes; TrueHD/Atmos, DTS-HD MA, FLAC, ALAC, DSD; ASS, PGS, VobSub subtitles.")
            GroupDivider()
            RowItem(Icons.Rounded.Settings, "Engine", "libVLC ${runCatching { LibVLC.loadLibraries(); LibVLC.version() }.getOrDefault("3")} (FFmpeg, dav1d, libsmb2, libnfs, libupnp)")
        }
        Spacer(Modifier.height(Space.l))
    }

    if (phone) com.reel.player.remote.PhoneRemoteDialog { phone = false }
    if (checking) ValidityDialog(Playlists.list.toList(), onLogs = { checking = false; logs = true }) { checking = false }
    if (logs) LogsDialog { logs = false }
    if (codecs) CodecsDialog { codecs = false }
    val avail = (up as? Updater.State.Available)?.r
    if (showNotes && avail != null) AlertDialog(
        onDismissRequest = { showNotes = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.xl),
        title = { T("Reel IPTV ${avail.version} is available", Type.title) },
        text = {
            Column(Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState())) {
                T("You have ${BuildConfig.VERSION_NAME}. Your playlists, favourites and settings stay.", Type.small, t.muted)
                val notes = avail.notes.lines().map { it.trim() }.filter { !it.startsWith("#") && !it.startsWith("![") && !it.startsWith("|") }.map { it.removePrefix("- ").removePrefix("* ").replace("**", "") }.filter { it.isNotBlank() }.take(10)
                if (notes.isNotEmpty()) { Spacer(Modifier.height(Space.m)); notes.forEach { T("• $it", Type.small, maxLines = 3) } }
            }
        },
        confirmButton = { PrimaryButton("Download and install") { showNotes = false; scope.launch { Updater.install(ctx, avail) } } },
        dismissButton = { SecondaryButton("Later") { showNotes = false } },
    )
    if (clear) AlertDialog(
        onDismissRequest = { clear = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.xl),
        title = { T("Clear watch history?", Type.title) },
        text = { T("Resume spots and the Continue watching row are wiped. Your files stay where they are.", Type.small, t.muted) },
        confirmButton = { DialogButton({ History.clear(); clear = false }) { T("Clear", Type.bodyStrong, LocalTokens.current.bad) } },
        dismissButton = { DialogButton({ clear = false }) { T("Cancel", Type.bodyStrong, LocalTokens.current.muted) } },
    )
}
