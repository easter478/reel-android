package com.reel.player.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.reel.player.data.AppLog
import com.reel.player.data.SavedPlaylist
import com.reel.player.data.Validity
import com.reel.player.ui.*
import java.text.DateFormat
import java.util.Date

/** Big themed sheet used by the validity check and the log viewer. */
@Composable
private fun Sheet(onClose: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val t = LocalTokens.current
    Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
        Column(Modifier.fillMaxWidth(if (Tv.on) .72f else .94f).fillMaxHeight(.88f).clip(RoundedCornerShape(Radius.xl)).background(t.sheet)
            .padding(horizontal = Space.xl, vertical = Space.l), content = content)
    }
}

@Composable
private fun statusColor(s: Validity.Status): Color {
    val t = LocalTokens.current
    return when (s) { Validity.Status.Ok -> t.good; Validity.Status.Warn -> t.warn; Validity.Status.Bad -> t.bad; Validity.Status.Info -> t.muted }
}

/**
 * Checks each playlist in turn: IPTV account status and expiry, the link, a few channels and the TV guide.
 * Green = fine, amber = works with a warning, red = a failure.
 */
@Composable
fun ValidityDialog(playlists: List<SavedPlaylist>, onLogs: (() -> Unit)? = null, onClose: () -> Unit) {
    val t = LocalTokens.current
    var round by remember { mutableIntStateOf(0) }
    val reports = remember { mutableStateMapOf<String, Validity.Report>() }
    var step by remember { mutableStateOf<String?>(null) }
    var current by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(round) {
        reports.clear()
        for (p in playlists) {
            current = p.id
            reports[p.id] = Validity.check(p) { s -> step = s }
        }
        current = null; step = null
    }
    val first = remember { FocusRequester() }
    Sheet(onClose) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(if (playlists.size == 1) "Check \"${playlists[0].name}\"" else "Check playlists", Type.title, maxLines = 1)
                T("Account status, expiry date, working channels and TV guide", Type.small, t.muted, maxLines = 1)
            }
            if (current == null) DialogButton({ round++ }) { T("Check again", Type.bodyStrong, LocalTokens.current.accentText) }
            if (onLogs != null) DialogButton(onLogs) { T("Logs", Type.bodyStrong, LocalTokens.current.muted) }
            Box(Modifier.focusRequester(first)) { DialogButton(onClose) { T("Close", Type.bodyStrong, LocalTokens.current.muted) } }
        }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        Spacer(Modifier.height(Space.m))
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())) {
            playlists.forEach { p ->
                val r = reports[p.id]
                val src = remember { MutableInteractionSource() }
                Spot(src) {
                val t = LocalTokens.current
                // selectable so a TV remote can move down through the results (OK does nothing)
                Column(Modifier.fillMaxWidth().padding(bottom = Space.m).card(Radius.lg)
                    .clickable(interactionSource = src, indication = spot(radius = Radius.lg)) {}.padding(Space.l)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        T(p.name, Type.heading, maxLines = 1, modifier = Modifier.weight(1f))
                        when {
                            r != null -> {
                                val c = statusColor(r.worst)
                                Box(Modifier.size(10.dp).clip(CircleShape).background(c)); Spacer(Modifier.width(Space.s))
                                T(when (r.worst) { Validity.Status.Bad -> "Problems found"; Validity.Status.Warn -> "Works, with warnings"; else -> "Working" }, Type.bodyStrong, c)
                            }
                            current == p.id -> { CircularProgressIndicator(Modifier.size(16.dp), color = t.accent, strokeWidth = 2.dp); Spacer(Modifier.width(Space.s)); T(step ?: "Checking…", Type.small, t.muted) }
                            else -> T("Waiting…", Type.small, t.faint)
                        }
                    }
                    r?.lines?.forEach { l ->
                        Spacer(Modifier.height(Space.s))
                        Row {
                            Box(Modifier.padding(top = 6.dp).size(8.dp).clip(CircleShape).background(statusColor(l.status)))
                            Spacer(Modifier.width(Space.m))
                            T(l.label, Type.small, t.muted, Modifier.width(140.dp))
                            T(l.value, Type.small, if (l.status == Validity.Status.Bad) t.bad else t.text, Modifier.weight(1f))
                        }
                    }
                }
                }
            }
        }
    }
}

/**
 * Settings › Logs: what Reel did, newest first. Failures are on a red tint with an error mark, warnings amber.
 * Links show only their server; logins are never written.
 */
@Composable
fun LogsDialog(onClose: () -> Unit) {
    val t = LocalTokens.current
    var problemsOnly by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val all = AppLog.entries.toList().asReversed()
    val shown = if (problemsOnly) all.filter { it.level != AppLog.Level.Info } else all
    val problems = all.filter { it.level != AppLog.Level.Info }
    val errors = problems.count { it.level == AppLog.Level.Error }
    val first = remember { FocusRequester() }
    Sheet(onClose) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T("Logs", Type.title)
                T("Kept on this device only. Links show just the server; logins are never written.", Type.small, t.muted, maxLines = 1)
            }
            if (all.isNotEmpty()) DialogButton({ confirmClear = true }) { T("Clear", Type.bodyStrong, LocalTokens.current.muted) }
            Box(Modifier.focusRequester(first)) { DialogButton(onClose) { T("Close", Type.bodyStrong, LocalTokens.current.muted) } }
        }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        Spacer(Modifier.height(Space.m))
        // summary: the one line that says whether anything went wrong
        val latest = problems.firstOrNull()
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md))
            .background(if (latest == null) t.good.copy(.12f) else if (errors > 0) t.bad.copy(.14f) else t.warn.copy(.14f)).padding(Space.m),
            verticalAlignment = Alignment.CenterVertically) {
            Icon(if (latest == null) Icons.Rounded.CheckCircle else if (errors > 0) Icons.Rounded.Error else Icons.Rounded.Warning, null,
                tint = if (latest == null) t.good else if (errors > 0) t.bad else t.warn, modifier = Modifier.size(22.dp))
            Spacer(Modifier.width(Space.m))
            Column(Modifier.weight(1f)) {
                T(when {
                    latest == null -> "No failures recorded"
                    else -> listOfNotNull(errors.takeIf { it > 0 }?.let { if (it == 1) "1 failure" else "$it failures" },
                        (problems.size - errors).takeIf { it > 0 }?.let { if (it == 1) "1 warning" else "$it warnings" }).joinToString(" · ")
                }, Type.bodyStrong)
                if (latest != null) T("Latest, ${when_(latest.time)}: ${latest.area} · ${latest.msg}", Type.small, t.muted, maxLines = 2)
            }
        }
        Spacer(Modifier.height(Space.m))
        Segmented(listOf(false, true), problemsOnly, { if (it) "Failures and warnings (${problems.size})" else "Everything (${all.size})" }, Modifier.fillMaxWidth()) { problemsOnly = it }
        Spacer(Modifier.height(Space.s))
        if (shown.isEmpty()) Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
            T(if (problemsOnly) "Nothing went wrong." else "Nothing logged yet.", Type.body, t.muted)
        } else LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(vertical = Space.xs)) {
            items(shown, key = { System.identityHashCode(it) }) { e -> LogRow(e) }
        }
    }
    if (confirmClear) androidx.compose.material3.AlertDialog(
        onDismissRequest = { confirmClear = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.xl),
        title = { T("Clear the logs?", Type.title) },
        text = { T("Every line is removed from this device.", Type.small, t.muted) },
        confirmButton = { DialogButton({ AppLog.clear(); confirmClear = false }) { T("Clear", Type.bodyStrong, LocalTokens.current.bad) } },
        dismissButton = { DialogButton({ confirmClear = false }) { T("Cancel", Type.bodyStrong, LocalTokens.current.muted) } },
    )
}

@Composable
private fun LogRow(e: AppLog.Entry) {
    val src = remember { MutableInteractionSource() }
    val base = LocalTokens.current
    val tint = when (e.level) { AppLog.Level.Error -> base.bad; AppLog.Level.Warn -> base.warn; else -> Color.Transparent }
    Spot(src) {
        val t = LocalTokens.current
        val on = LocalSpotOn.current
        // focusable so a TV remote can scroll through it; OK does nothing
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(Radius.sm))
            .background(if (on) Color.Transparent else tint.copy(alpha = if (e.level == AppLog.Level.Info) 0f else .13f))
            .clickable(interactionSource = src, indication = spot(radius = Radius.sm)) {}
            .padding(horizontal = Space.m, vertical = Space.s)) {
            val icon = when (e.level) { AppLog.Level.Error -> Icons.Rounded.Error; AppLog.Level.Warn -> Icons.Rounded.Warning; else -> Icons.Rounded.Circle }
            Box(Modifier.padding(top = 2.dp).size(16.dp), contentAlignment = Alignment.Center) {
                Icon(icon, e.level.name, tint = if (e.level == AppLog.Level.Info) t.faint else tint, modifier = Modifier.size(if (e.level == AppLog.Level.Info) 8.dp else 16.dp))
            }
            Spacer(Modifier.width(Space.m))
            T(when_(e.time), Type.clock, t.muted, Modifier.width(118.dp))
            T(e.area, Type.caption, if (e.level == AppLog.Level.Info) t.muted else t.text, Modifier.width(96.dp), maxLines = 1)
            T(e.msg, Type.small, if (e.level == AppLog.Level.Error && !on) t.bad else t.text, Modifier.weight(1f))
        }
    }
}

private fun when_(time: Long): String {
    val today = System.currentTimeMillis() / 86_400_000L == time / 86_400_000L
    return if (today) DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(time))
    else DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(time))
}

/**
 * Settings › Codecs on this device: which video formats the TV's video chip decodes (smooth, needed for 4K), which only
 * Reel's software decoders can play (fine for HD, often too slow for 4K on TV boxes), HDR the screen accepts, and audio
 * formats with soundbar passthrough.
 */
@Composable
fun CodecsDialog(onClose: () -> Unit) {
    val t = LocalTokens.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val video = remember { com.reel.player.data.Codecs.video() }
    val hdr = remember { com.reel.player.data.Codecs.hdr(ctx) }
    val audio = remember { com.reel.player.data.Codecs.audio(ctx) }
    val first = remember { FocusRequester() }
    Sheet(onClose) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T("Codecs on this device", Type.title)
                T("${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL} · Android ${android.os.Build.VERSION.RELEASE}", Type.small, t.muted, maxLines = 1)
            }
            Box(Modifier.focusRequester(first)) { DialogButton(onClose) { T("Close", Type.bodyStrong, LocalTokens.current.muted) } }
        }
        LaunchedEffect(Unit) { runCatching { first.requestFocus() } }
        Spacer(Modifier.height(Space.s))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.l)) {
            Legend(t.good, "Plays smoothly")
            Legend(t.warn, "Software only: fine for HD, may stutter in 4K")
            Legend(t.bad, "Not supported")
        }
        Spacer(Modifier.height(Space.m))
        LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
            item { SectionLabel("Video") }
            items(video, key = { "v" + it.mime }) { v ->
                val level = v.level
                CodecRow(v.name, level, when {
                    v.hw -> listOfNotNull("Hardware", if (v.hw4k) "4K" else v.hwMax?.let { "up to $it" }, if (v.hw10bit) "10-bit / HDR" else null).joinToString(" · ") +
                        (if (v.software) " · software too" else "")
                    v.software -> "Software only (Reel's own decoder)"
                    else -> "Not supported"
                } + (v.note?.let { "\n$it" } ?: ""))
            }
            item { SectionLabel("HDR and screen", Modifier.padding(top = Space.m)) }
            items(hdr, key = { "h" + it.name }) { r -> CodecRow(r.name, r.level, r.detail) }
            item { SectionLabel("Audio", Modifier.padding(top = Space.m)) }
            items(audio, key = { "a" + it.name }) { r ->
                CodecRow(r.name, com.reel.player.data.Codecs.Level.Hardware, r.detail)
            }
            item {
                T("Reel plays almost every format with its own software decoders (FFmpeg and dav1d), so \"software only\" still plays — " +
                    "it just needs a fast enough processor. 4K HEVC or AV1 without hardware support usually stutters on TV boxes.",
                    Type.small, t.muted, Modifier.padding(top = Space.m, bottom = Space.s))
            }
        }
    }
}

@Composable
private fun Legend(c: Color, text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(c)); Spacer(Modifier.width(Space.xs)); T(text, Type.caption, LocalTokens.current.muted, maxLines = 1)
    }
}

@Composable
private fun CodecRow(name: String, level: com.reel.player.data.Codecs.Level, detail: String) {
    val src = remember { MutableInteractionSource() }
    val base = LocalTokens.current
    val c = when (level) { com.reel.player.data.Codecs.Level.Hardware -> base.good; com.reel.player.data.Codecs.Level.Software -> base.warn; else -> base.bad }
    Spot(src) {
        val t = LocalTokens.current
        Row(Modifier.fillMaxWidth().padding(vertical = 2.dp).clip(RoundedCornerShape(Radius.sm))
            .clickable(interactionSource = src, indication = spot(radius = Radius.sm)) {}
            .padding(horizontal = Space.m, vertical = Space.s)) {
            Box(Modifier.padding(top = 6.dp).size(10.dp).clip(CircleShape).background(c))
            Spacer(Modifier.width(Space.m))
            T(name, Type.bodyStrong, modifier = Modifier.width(220.dp), maxLines = 1)
            T(detail, Type.small, t.muted, Modifier.weight(1f))
        }
    }
}
