package com.reel.player.screens

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.reel.player.data.*
import com.reel.player.playQueue
import com.reel.player.ui.*
import java.util.Calendar
import kotlin.math.roundToInt

/*
 * The seven ways to show phone videos (Home and folders): List, Grid, Big cards, Filmstrip, Spotlight, Mosaic and
 * Slide to peek. All of them use the frames from Thumbs.frames, so videos that open on a logo still look different.
 */

val LibLayout.icon: ImageVector get() = when (this) {
    LibLayout.List -> Icons.AutoMirrored.Rounded.ViewList
    LibLayout.Grid -> Icons.Rounded.GridView
    LibLayout.Big -> Icons.Rounded.ViewAgenda
    LibLayout.Strip -> Icons.Rounded.ViewColumn
    LibLayout.Spotlight -> Icons.Rounded.FeaturedVideo
    LibLayout.Mosaic -> Icons.Rounded.Dashboard
    LibLayout.Peek -> Icons.Rounded.Swipe
}

/** The layout for videos on servers. The Network tab has no Spotlight: its pinned preview would push the servers down. */
fun netLayout(tab: Boolean) = Prefs.netLayout.let { if (tab && it == LibLayout.Spotlight) LibLayout.Big else it }

/** The layout picker: an icon button that opens the list of layouts. [net]: for videos on servers, which have one picture each. */
@Composable
fun LayoutButton(net: Boolean = false, tab: Boolean = false) {
    val current = if (net) netLayout(tab) else Prefs.libraryLayout
    val t = LocalTokens.current
    var open by remember { mutableStateOf(false) }
    Box {
        IconBtn(current.icon, "Layout: ${current.label}", tint = t.muted) { open = true }
        DropdownMenu(open, { open = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.md),
            border = androidx.compose.foundation.BorderStroke(1.dp, t.hairline)) {
            (if (net) LibLayout.stills.filter { !tab || it != LibLayout.Spotlight } else LibLayout.entries).forEach { l ->
                val on = l == current
                MenuItem(
                    text = { Column { T(l.label, Type.bodyStrong, if (on) LocalTokens.current.accentText else LocalTokens.current.text); T(l.hint, Type.small, LocalTokens.current.muted, maxLines = 1) } },
                    leadingIcon = { Icon(l.icon, null, tint = if (on) LocalTokens.current.accentText else LocalTokens.current.muted) },
                    trailingIcon = { if (on) Icon(Icons.Rounded.Check, null, tint = LocalTokens.current.accentText) },
                    onClick = { if (net) Prefs.putNetLayout(l) else Prefs.putLibraryLayout(l); open = false })
            }
        }
    }
}

private fun play(ctx: Context, list: List<LocalItem>, i: Int, startMs: Long = -1) =
    playQueue(ctx, list.mapIndexed { j, v -> v.toPlay().let { if (j == i && startMs >= 0) it.copy(startMs = startMs) else it } }, i)

/** Where frame [k] of [FRAMES][Thumbs.FRAMES] sits in a video of [dur] ms (frames are at 10 %, 20 % … 90 %). */
private fun frameTime(dur: Long, k: Int, count: Int = Thumbs.FRAMES) = if (dur <= 0) 0L else dur * (k + 1) / (count + 1)

private enum class Tile { Wide, Square, Tall }
private sealed interface Cell {
    data class Head(val label: String) : Cell
    data class Video(val i: Int, val tile: Tile) : Cell
}

/** Mosaic cells: date headings (when sorted by date) and tiles in a repeating wide / pair / wide / pair pattern, so rows always fill. */
private fun mosaicCells(list: List<LocalItem>, byDate: Boolean): List<Cell> {
    val out = ArrayList<Cell>()
    val groups = if (byDate) list.indices.groupBy { dateGroup(list[it].added) }.entries.map { it.key to it.value } else listOf("" to list.indices.toList())
    for ((label, idx) in groups) {
        if (label.isNotEmpty()) out += Cell.Head(label)
        var i = 0; var slot = 0
        while (i < idx.size) {
            val pair = when (slot % 4) { 1 -> Tile.Square; 3 -> Tile.Tall; else -> null }
            if (pair != null && i + 1 < idx.size) { out += Cell.Video(idx[i], pair); out += Cell.Video(idx[i + 1], pair); i += 2 }
            else { out += Cell.Video(idx[i], Tile.Wide); i++ }
            slot++
        }
    }
    return out
}

private fun dateGroup(t: Long): String {
    if (t <= 0) return "Older"
    val now = Calendar.getInstance()
    val c = Calendar.getInstance().apply { timeInMillis = t }
    val days = ((startOfDay(now) - startOfDay(c)) / 86_400_000L).toInt()
    return when {
        days <= 0 -> "Today"
        days == 1 -> "Yesterday"
        days < 7 -> "This week"
        c.get(Calendar.YEAR) == now.get(Calendar.YEAR) && c.get(Calendar.MONTH) == now.get(Calendar.MONTH) -> "Earlier this month"
        else -> java.text.SimpleDateFormat("MMMM yyyy", java.util.Locale.getDefault()).format(c.time)
    }
}
private fun startOfDay(c: Calendar) = (c.clone() as Calendar).apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis

/**
 * A scrolling list of phone media in the chosen layout. [header] adds the screen's own rows (title, search, tabs) at the
 * top. Spotlight pins its big preview above the list. Music always shows as rows.
 */
@Composable
fun LibraryGrid(list: List<LocalItem>, layout: LibLayout, bottom: androidx.compose.ui.unit.Dp, state: LazyGridState = rememberLazyGridState(), byDate: Boolean = Prefs.librarySort == LibSort.Date, header: LazyGridScope.() -> Unit) {
    val ctx = LocalContext.current
    val videos = list.filter { !it.audio }
    val spot = layout == LibLayout.Spotlight && videos.isNotEmpty()
    var spotKey by remember { mutableStateOf<String?>(null) }
    val spotIdx = list.indexOfFirst { it.uri.toString() == spotKey }.takeIf { it >= 0 } ?: list.indexOfFirst { !it.audio }

    Column(Modifier.fillMaxSize()) {
        AnimatedVisibility(spot, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            if (spotIdx >= 0) SpotlightHero(list[spotIdx], Modifier.statusBarsPadding().padding(top = Space.s)) { play(ctx, list, spotIdx) }
        }
        val columns = when (layout) {
            LibLayout.Grid -> GridCells.Adaptive(168.dp)
            LibLayout.Mosaic -> GridCells.Fixed(2)
            else -> GridCells.Fixed(1)
        }
        LazyVerticalGrid(
            columns = columns, state = state,
            contentPadding = PaddingValues(start = Space.l, end = Space.l, bottom = bottom),
            horizontalArrangement = Arrangement.spacedBy(if (layout == LibLayout.Mosaic) Space.s else Space.m),
            verticalArrangement = Arrangement.spacedBy(if (layout == LibLayout.Mosaic) Space.s else if (layout == LibLayout.Spotlight) Space.s else Space.m),
            modifier = Modifier.weight(1f).then(if (spot) Modifier.consumeWindowInsets(WindowInsets.statusBars) else Modifier),
        ) {
            header()
            when (layout) {
                LibLayout.Grid -> itemsIndexed(list, key = { _, v -> v.uri.toString() }) { i, v -> if (v.audio) MediaRow(v) { play(ctx, list, i) } else VideoCard(v) { play(ctx, list, i) } }
                LibLayout.List -> itemsIndexed(list, key = { _, v -> v.uri.toString() }) { i, v -> MediaRow(v) { play(ctx, list, i) } }
                LibLayout.Big -> itemsIndexed(list, key = { _, v -> v.uri.toString() }) { i, v -> if (v.audio) MediaRow(v) { play(ctx, list, i) } else BigCard(v) { play(ctx, list, i) } }
                LibLayout.Strip -> itemsIndexed(list, key = { _, v -> v.uri.toString() }) { i, v -> if (v.audio) MediaRow(v) { play(ctx, list, i) } else StripCard(v) { at -> play(ctx, list, i, at) } }
                LibLayout.Peek -> itemsIndexed(list, key = { _, v -> v.uri.toString() }) { i, v -> if (v.audio) MediaRow(v) { play(ctx, list, i) } else PeekCard(v) { at -> play(ctx, list, i, at) } }
                LibLayout.Spotlight -> itemsIndexed(list, key = { _, v -> v.uri.toString() }) { i, v ->
                    if (v.audio) MediaRow(v) { play(ctx, list, i) }
                    else SpotRow(v, i == spotIdx) { if (i == spotIdx) play(ctx, list, i) else spotKey = v.uri.toString() }
                }
                LibLayout.Mosaic -> {
                    val cells = mosaicCells(list, byDate)
                    items(cells.size, key = { n -> when (val c = cells[n]) { is Cell.Head -> "h:" + c.label; is Cell.Video -> list[c.i].uri.toString() } },
                        span = { n -> val c = cells[n]; if (c is Cell.Head || (c is Cell.Video && c.tile == Tile.Wide)) GridItemSpan(maxLineSpan) else GridItemSpan(1) }) { n ->
                        when (val c = cells[n]) {
                            is Cell.Head -> T(c.label.uppercase(), Type.label, LocalTokens.current.muted, Modifier.padding(start = Space.xs, top = Space.m))
                            is Cell.Video -> { val v = list[c.i]; if (v.audio) MediaRow(v) { play(ctx, list, c.i) } else MosaicTile(v, c.tile) { play(ctx, list, c.i) } }
                        }
                    }
                }
            }
        }
    }
}

// ── Big cards ──

@Composable
private fun BigCard(v: LocalItem, onClick: () -> Unit) {
    val t = LocalTokens.current
    val w = History.get(v.playUri)
    Column(Modifier.fillMaxWidth().card(Radius.lg).combinedClickableCompat(onClick, "Play ${v.title}")) {
        Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f)) {
            Thumb(v.uri, Icons.Rounded.Movie, Modifier.fillMaxSize(), dots = true)
            Fmt.res(v.width, v.height).takeIf { it.isNotEmpty() }?.let { Badge(it, Modifier.align(Alignment.TopStart).padding(Space.s)) }
            if (v.duration > 0) Badge(Fmt.time(v.duration), Modifier.align(Alignment.BottomEnd).padding(Space.s))
            if (w != null && w.progress > 0.02f) ProgressLine(w.progress, Modifier.align(Alignment.BottomStart))
        }
        Column(Modifier.padding(horizontal = Space.m, vertical = Space.m)) {
            T(v.title, Type.heading, maxLines = 2)
            T(listOf(Fmt.ago(v.added), Fmt.size(v.size), v.folder).filter { it.isNotEmpty() }.joinToString(" · "), Type.small, t.muted, maxLines = 1)
        }
    }
}

// ── Filmstrip ──

@Composable
private fun StripCard(v: LocalItem, onPlay: (Long) -> Unit) {
    val t = LocalTokens.current
    val frames = rememberFrames(v.uri, true)
    val w = History.get(v.playUri)
    Column(Modifier.fillMaxWidth().card(Radius.lg).padding(Space.m)) {
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.sm)).clickable(onClickLabel = "Play ${v.title}") { onPlay(-1) },
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(v.title, Type.bodyStrong, maxLines = 1)
                T(listOf(Fmt.res(v.width, v.height), Fmt.size(v.size), Fmt.ago(v.added)).filter { it.isNotEmpty() }.joinToString(" · "), Type.small, t.muted, maxLines = 1)
            }
            if (v.duration > 0) T(Fmt.time(v.duration), Type.small, t.muted)
        }
        Spacer(Modifier.height(Space.s))
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.sm)), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            val f = frames
            if (f == null) {
                // frames not ready (or the file has none): the normal picture until they are
                repeat(5) { Thumb(v.uri, null, Modifier.weight(1f).aspectRatio(16 / 9f), cycle = false, loadFrames = false) }
            } else {
                // always five equal slots: short clips with fewer different frames leave the rest empty
                val picks = if (f.size <= 5) f else List(5) { f[it * (f.size - 1) / 4] }
                picks.forEach { fr ->
                    val at = (fr.pos * v.duration).toLong()
                    Box(Modifier.weight(1f).aspectRatio(16 / 9f).background(t.row)
                        .clickable(onClickLabel = "Play from ${Fmt.time(at)}", role = Role.Button) { onPlay(at) }) {
                        androidx.compose.foundation.Image(fr.bmp.asImageBitmap(), null, contentScale = androidx.compose.ui.layout.ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        T(if (v.duration > 0) Fmt.time(at) else "${(fr.pos * 100).roundToInt()}%", Type.caption, Cinema.icon,
                            Modifier.align(Alignment.BottomStart).background(Cinema.badge, RoundedCornerShape(topEnd = 4.dp)).padding(horizontal = 3.dp), maxLines = 1)
                    }
                }
                repeat(5 - picks.size) { Spacer(Modifier.weight(1f).aspectRatio(16 / 9f)) }
            }
        }
        if (w != null && w.progress > 0.02f) { Spacer(Modifier.height(Space.xs)); ProgressLine(w.progress, Modifier.clip(RoundedCornerShape(2.dp))) }
    }
}

// ── Spotlight ──

@Composable
private fun SpotlightHero(v: LocalItem, modifier: Modifier, onPlay: () -> Unit) {
    val shape = RoundedCornerShape(Radius.lg)
    Box(modifier.padding(horizontal = Space.l).padding(bottom = Space.s).fillMaxWidth().aspectRatio(16 / 9f)
        .clip(shape).background(Cinema.letterbox).border(1.dp, Cinema.pillRim, shape)
        .clickable(onClickLabel = "Play ${v.title}", role = Role.Button, onClick = onPlay)) {
        androidx.compose.animation.Crossfade(v.uri, Modifier.fillMaxSize(), label = "spot") { u ->
            Thumb(u, Icons.Rounded.Movie, Modifier.fillMaxSize(), cycle = true, dots = true)
        }
        Fmt.res(v.width, v.height).takeIf { it.isNotEmpty() }?.let { Badge(it, Modifier.align(Alignment.TopStart).padding(Space.s)) }
        Box(Modifier.align(Alignment.Center).size(52.dp).clip(CircleShape).background(Cinema.pill), contentAlignment = Alignment.Center) {
            Icon(Icons.Rounded.PlayArrow, null, tint = Cinema.icon, modifier = Modifier.size(30.dp))
        }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Cinema.scrimBottom).padding(start = Space.m, end = Space.m, top = Space.xl, bottom = Space.m)) {
            T(v.title, Type.bodyStrong, Cinema.icon, maxLines = 1)
            T(listOf(Fmt.time(v.duration).takeIf { v.duration > 0 } ?: "", Fmt.size(v.size), Fmt.ago(v.added)).filter { it.isNotEmpty() }.joinToString(" · "),
                Type.small, Cinema.dim, maxLines = 1)
        }
    }
}

@Composable
private fun SpotRow(v: LocalItem, selected: Boolean, onClick: () -> Unit) {
    val t = LocalTokens.current
    val w = History.get(v.playUri)
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).background(if (selected) t.accentSoft else t.row)
        .border(1.dp, if (selected) androidx.compose.ui.graphics.Color.Transparent else t.hairline, RoundedCornerShape(Radius.md))
        .combinedClickableCompat(onClick, if (selected) "Play ${v.title}" else "Show ${v.title} on top").padding(Space.s),
        verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(96.dp).aspectRatio(16 / 9f).clip(RoundedCornerShape(Radius.sm))) {
            Thumb(v.uri, Icons.Rounded.Movie, Modifier.fillMaxSize())
            if (w != null && w.progress > 0.02f) ProgressLine(w.progress, Modifier.align(Alignment.BottomStart))
        }
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            T(v.title, Type.bodyStrong, if (selected) t.accentText else t.text, maxLines = 2)
            T(listOfNotNull(Fmt.time(v.duration).takeIf { v.duration > 0 }, Fmt.res(v.width, v.height).takeIf { it.isNotEmpty() }, Fmt.size(v.size).takeIf { it.isNotEmpty() })
                .joinToString(" · "), Type.small, t.muted, maxLines = 1)
        }
        if (selected) Icon(Icons.Rounded.PlayCircle, "Play", tint = t.accentText, modifier = Modifier.padding(end = Space.xs).size(28.dp))
    }
}

// ── Mosaic ──

@Composable
private fun MosaicTile(v: LocalItem, tile: Tile, onClick: () -> Unit) {
    val w = History.get(v.playUri)
    val shape = RoundedCornerShape(Radius.md)
    val ratio = when (tile) { Tile.Wide -> 16 / 9f; Tile.Square -> 1f; Tile.Tall -> 3 / 4f }
    Box(Modifier.fillMaxWidth().aspectRatio(ratio).clip(shape).border(1.dp, LocalTokens.current.hairline, shape).combinedClickableCompat(onClick, "Play ${v.title}")) {
        Thumb(v.uri, Icons.Rounded.Movie, Modifier.fillMaxSize())
        if (tile == Tile.Wide) Fmt.res(v.width, v.height).takeIf { it.isNotEmpty() }?.let { Badge(it, Modifier.align(Alignment.TopStart).padding(Space.s)) }
        Column(Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Cinema.scrimBottom)
            .padding(start = Space.s + 2.dp, end = Space.s, top = Space.l, bottom = Space.s)) {
            T(v.title, if (tile == Tile.Wide) Type.bodyStrong else Type.small, Cinema.icon, maxLines = 1)
            if (v.duration > 0) T(if (tile == Tile.Wide) listOf(Fmt.time(v.duration), Fmt.size(v.size)).filter { it.isNotEmpty() }.joinToString(" · ") else Fmt.time(v.duration),
                Type.caption, Cinema.dim, maxLines = 1)
        }
        if (w != null && w.progress > 0.02f) ProgressLine(w.progress, Modifier.align(Alignment.BottomStart))
    }
}

// ── Slide to peek ──

@Composable
private fun PeekCard(v: LocalItem, onPlay: (Long) -> Unit) {
    val t = LocalTokens.current
    val frames = rememberFrames(v.uri, true)
    var x by remember(v.uri) { mutableFloatStateOf(-1f) } // -1: not looked yet
    val n = frames?.size ?: Thumbs.FRAMES
    val k = if (x < 0) null else (x * (n - 1)).roundToInt()
    val at = if (k == null) -1L else frames?.getOrNull(k)?.let { (it.pos * v.duration).toLong() } ?: frameTime(v.duration, k, n)
    Column(Modifier.fillMaxWidth().card(Radius.lg)) {
        Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f)
            .pointerInput(v.uri) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> x = (o.x / size.width).coerceIn(0f, 1f) },
                ) { change, _ -> change.consume(); x = (change.position.x / size.width).coerceIn(0f, 1f) }
            }
            // TV remote: Left/Right step through the frames; past either end they move on to the next card as usual
            .onKeyEvent { e ->
                if (e.type != KeyEventType.KeyDown) return@onKeyEvent false
                val step = 1f / (n - 1).coerceAtLeast(1)
                when (e.key) {
                    Key.DirectionRight -> if (x < 1f) { x = if (x < 0) 0f else (x + step).coerceAtMost(1f); true } else false
                    Key.DirectionLeft -> if (x > 0f) { x = (x - step).coerceAtLeast(0f); true } else false
                    else -> false
                }
            }
            .clickable(onClickLabel = if (at >= 0) "Play from ${Fmt.time(at)}" else "Play ${v.title}") { onPlay(at) }) {
            Thumb(v.uri, Icons.Rounded.Movie, Modifier.fillMaxSize(), cycle = false, frame = k, loadFrames = true)
            Fmt.res(v.width, v.height).takeIf { it.isNotEmpty() }?.let { Badge(it, Modifier.align(Alignment.TopStart).padding(Space.s)) }
            if (x < 0 && (frames?.size ?: 0) > 1) Row(Modifier.align(Alignment.TopEnd).padding(Space.s).clip(RoundedCornerShape(Radius.sm)).background(Cinema.badge).padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Swipe, null, tint = Cinema.icon, modifier = Modifier.size(12.dp)); Spacer(Modifier.width(4.dp))
                T(if (Tv.on) "◀ ▶ to peek" else "Slide to peek", Type.caption, Cinema.icon)
            }
            else if (x >= 0 && v.duration > 0) Badge(Fmt.time(at), Modifier.align(Alignment.Center))
            if (v.duration > 0) Badge(Fmt.time(v.duration), Modifier.align(Alignment.BottomEnd).padding(start = Space.s, end = Space.s, bottom = Space.m))
            // where in the video the picture is from
            Box(Modifier.align(Alignment.BottomStart).fillMaxWidth().height(3.dp).background(Cinema.track)) {
                if (x >= 0) Box(Modifier.fillMaxHeight().fillMaxWidth((at.toFloat() / v.duration.coerceAtLeast(1)).coerceIn(0f, 1f)).background(t.accent))
            }
        }
        Row(Modifier.padding(start = Space.m, end = Space.s, top = Space.s, bottom = Space.s), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                T(v.title, Type.bodyStrong, maxLines = 2)
                T(listOf(Fmt.ago(v.added), Fmt.size(v.size)).filter { it.isNotEmpty() }.joinToString(" · "), Type.small, t.muted, maxLines = 1)
            }
            IconBtn(Icons.Rounded.PlayArrow, if (at >= 0) "Play from ${Fmt.time(at)}" else "Play ${v.title}", filled = true) { onPlay(at) }
        }
    }
}
