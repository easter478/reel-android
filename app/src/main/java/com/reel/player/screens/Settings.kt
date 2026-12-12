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

@Composable
fun SettingsScreen() {
    val t = LocalTokens.current
    var clear by remember { mutableStateOf(false) }
    var phone by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = Space.l).padding(bottom = tabBarClearance())) {
        ScreenHeader("Settings")

        SectionLabel("Appearance")
        Group {
            Column(Modifier.padding(Space.l)) {
                T("Theme", Type.bodyStrong); Spacer(Modifier.height(Space.s))
                Segmented(ThemeMode.entries, Prefs.theme, { it.label }) { Prefs.putTheme(it) }
            }
        }

        SectionLabel("On this phone")
        Group {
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
            GroupDivider()
            ToggleRow(Icons.Rounded.Headphones, "Keep playing in the background", "Sound continues with the screen off or in another app. Controls stay in the notification shade.", Prefs.backgroundPlay) { Prefs.putBackgroundPlay(it) }
            GroupDivider()
            ToggleRow(Icons.Rounded.PictureInPicture, "Picture-in-picture on Home", "Going home while a video plays shrinks it to a floating window.", Prefs.autoPip) { Prefs.putAutoPip(it) }
            GroupDivider()
            ToggleRow(Icons.Rounded.Swipe, "Swipe gestures", "Left side: brightness. Right side: volume. Sideways: seek. Double-tap: skip. Pinch: fill the screen.", Prefs.gestures) { Prefs.putGestures(it) }
            GroupDivider()
            ChoiceRow(Icons.Rounded.FastForward, "Skip step", listOf(5, 10, 15, 30, 60), Prefs.seekStep, { "$it s" }) { Prefs.putSeekStep(it) }
            GroupDivider()
            ChoiceRow(Icons.Rounded.Speed, "Default speed", listOf(.75f, 1f, 1.25f, 1.5f, 2f), Prefs.defaultSpeed, { if (it == 1f) "Normal" else "${it}×" }) { Prefs.putDefaultSpeed(it) }
            GroupDivider()
            ChoiceRow(Icons.Rounded.ScreenRotation, "Screen rotation", Orientation.entries, Prefs.orientation, { it.label }) { Prefs.putOrientation(it) }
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
            ToggleRow(Icons.Rounded.SmartDisplay, "Preview on tap", "Tapping a channel or video plays it in a box at the top while the list stays below. Tap it again, or the video, for full screen. Off: taps go straight to full screen.", Prefs.plPreview) { Prefs.putPlPreview(it) }
            GroupDivider()
            ToggleRow(Icons.Rounded.Explicit, "Show the Adult 18+ tab", "Playlists put XXX / 18+ channels and videos in their own tab. Turn off to hide that tab and leave them out of search.", Prefs.plAdult) { Prefs.putPlAdult(it) }
        }

        SectionLabel("Phone remote")
        Group {
            RowItem(Icons.Rounded.PhonelinkRing, "Control from your phone",
                if (Prefs.remoteOn) "On · scan the QR code to add playlists and pick channels from a phone" else "Off · add playlists and pick channels from a phone on the same Wi-Fi") { phone = true }
        }

        SectionLabel("History")
        Group {
            RowItem(Icons.Rounded.DeleteSweep, "Clear watch history", "${History.items.size} items · resume spots and Continue watching") { clear = true }
        }

        SectionLabel("About")
        Group {
            RowItem(Icons.Rounded.Info, "Reel ${BuildConfig.VERSION_NAME}", "Plays every common and rare format: MKV, MP4, AVI, TS/M2TS, ISO; HEVC, AV1, VP9, VC-1, MPEG-2, ProRes; TrueHD/Atmos, DTS-HD MA, FLAC, ALAC, DSD; ASS, PGS, VobSub subtitles.")
            GroupDivider()
            RowItem(Icons.Rounded.Settings, "Engine", "libVLC ${runCatching { LibVLC.loadLibraries(); LibVLC.version() }.getOrDefault("3")} (FFmpeg, dav1d, libsmb2, libnfs, libupnp)")
        }
        Spacer(Modifier.height(Space.l))
    }

    if (phone) com.reel.player.remote.PhoneRemoteDialog { phone = false }
    if (clear) AlertDialog(
        onDismissRequest = { clear = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.xl),
        title = { T("Clear watch history?", Type.title) },
        text = { T("Resume spots and the Continue watching row are wiped. Your files stay where they are.", Type.small, t.muted) },
        confirmButton = { TextButton({ History.clear(); clear = false }) { T("Clear", Type.bodyStrong, t.bad) } },
        dismissButton = { TextButton({ clear = false }) { T("Cancel", Type.bodyStrong, t.muted) } },
    )
}
