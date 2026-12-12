package com.reel.player.remote

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.PhonelinkRing
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import com.reel.player.data.Prefs
import com.reel.player.ui.LocalTokens
import com.reel.player.ui.PrimaryButton
import com.reel.player.ui.Radius
import com.reel.player.ui.SecondaryButton
import com.reel.player.ui.Space
import com.reel.player.ui.T
import com.reel.player.ui.ToggleRow
import com.reel.player.ui.Tv
import com.reel.player.ui.Type
import com.reel.player.ui.card

/**
 * A QR code. Always dark squares on a white card, in both themes: phone cameras read that most reliably,
 * so this is a deliberate exception to the theme colours (like the on-video chrome).
 */
@Composable
fun QrCode(text: String, modifier: Modifier = Modifier) {
    val m = remember(text) {
        runCatching {
            QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 0, EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M))
        }.getOrNull()
    }
    Box(modifier.clip(RoundedCornerShape(Radius.lg)).background(Color.White).padding(14.dp)) {
        if (m != null) Canvas(Modifier.size(196.dp)) {
            val cell = size.width / m.width
            for (y in 0 until m.height) for (x in 0 until m.width) if (m.get(x, y))
                drawRect(Color(0xFF111114), Offset(x * cell, y * cell), Size(cell + .6f, cell + .6f))
        }
    }
}

/** The QR code and address for the phone remote, with its switch. Opening it turns the phone remote on. */
@Composable
fun PhoneRemoteDialog(onDismiss: () -> Unit) {
    val t = LocalTokens.current
    LaunchedEffect(Unit) {
        if (!Prefs.remoteOn) Prefs.putRemoteOn(true)
        RemoteServer.start()
    }
    val device = if (Tv.on) "TV" else "device"
    // TV remote: start on Done, so OK can't switch the phone remote off by accident
    val done = remember { androidx.compose.ui.focus.FocusRequester() }
    if (Tv.on) LaunchedEffect(Unit) {
        for (i in 0 until 30) { androidx.compose.runtime.withFrameNanos { }; if (runCatching { done.requestFocus() }.getOrDefault(false)) break; kotlinx.coroutines.delay(50) }
    }
    Dialog(onDismiss, DialogProperties(usePlatformDefaultWidth = false)) {
        BoxWithConstraints(Modifier.padding(Space.l)) {
            val wide = maxWidth > 620.dp
            Column(Modifier.widthIn(max = if (wide) 760.dp else 440.dp).fillMaxWidth().clip(RoundedCornerShape(Radius.xl)).background(t.sheet)
                .border(1.dp, t.hairline, RoundedCornerShape(Radius.xl)).verticalScroll(rememberScrollState()).padding(Space.xl)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.PhonelinkRing, null, tint = t.accentText, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(Space.s))
                    T("Phone remote", Type.title)
                }
                Spacer(Modifier.height(Space.m))
                val info: @Composable () -> Unit = {
                    Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                        T("Scan this with your phone's camera. Your phone needs to be on the same Wi-Fi as this $device.", Type.body)
                        T("On your phone you can add a playlist (a link, an IPTV login or an .m3u file), pick channels, films and episodes, and play, pause or skip here.",
                            Type.small, t.muted)
                        RemoteServer.shortUrl?.let { T(it, Type.bodyStrong, t.accentText, maxLines = 1) }
                        if (RemoteServer.running && RemoteServer.url == null) T("This $device isn't on a network right now.", Type.small, t.bad)
                        RemoteServer.lastAction?.let { T(it, Type.small, t.good) }
                    }
                }
                val qr: @Composable () -> Unit = {
                    val u = RemoteServer.url
                    if (u != null) QrCode(u) else Box(Modifier.size(224.dp).card(Radius.lg), contentAlignment = Alignment.Center) {
                        T(if (Prefs.remoteOn) "Starting…" else "Phone remote is off", Type.small, t.muted)
                    }
                }
                if (wide) Row(verticalAlignment = Alignment.CenterVertically) { qr(); Spacer(Modifier.width(Space.xl)); Box(Modifier.weight(1f)) { info() } }
                else Column(horizontalAlignment = Alignment.CenterHorizontally) { qr(); Spacer(Modifier.height(Space.l)); info() }
                Spacer(Modifier.height(Space.l))
                Column(Modifier.fillMaxWidth().card(Radius.lg)) {
                    ToggleRow(Icons.Rounded.PhonelinkRing, "Phone remote on", "Turn off to stop phones reaching this $device.", Prefs.remoteOn) { on ->
                        Prefs.putRemoteOn(on); if (on) RemoteServer.start() else RemoteServer.stop()
                    }
                }
                Spacer(Modifier.height(Space.l))
                Row(horizontalArrangement = Arrangement.spacedBy(Space.s)) {
                    SecondaryButton("New code", Modifier.weight(1f)) { if (RemoteServer.running) RemoteServer.newKey() }
                    PrimaryButton("Done", Modifier.weight(1f).focusRequester(done)) { onDismiss() }
                }
                Spacer(Modifier.height(Space.xs))
                T("New code unpairs every phone that scanned this one.", Type.small, t.muted, Modifier.padding(top = Space.xs))
            }
        }
    }
}
