package com.reel.player.screens

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import com.reel.player.data.*
import com.reel.player.player.Preview
import com.reel.player.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

private val clock: java.text.DateFormat get() = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)

/** Shared by the three TV layouts: which channel is selected, the mini player's spot, OK / hold OK. */
private class TvLiveState(val id: String, val d: PlaylistData, val items: IntArray) {
    var sel by mutableIntStateOf(-1)          // position in [items] of the selected channel
    val restore = FocusRequester()            // the selected channel's row, to come back to after full screen
    var slot by mutableStateOf<Rect?>(null)   // where the mini player sits, relative to the browser
    var origin = Offset.Zero
    val selIdx get() = items.getOrNull(sel) ?: -1
    fun playing(idx: Int) = Preview.playlistId == id && Preview.key == idx
}

/**
 * Live channels on a TV: one of three layouts (Settings › Live TV › Layout). The mini player follows the
 * selected channel after a short pause; OK opens that channel full screen (the mini player itself grows, so
 * the stream isn't opened twice); hold OK stars it for Favourites.
 */
@Composable
internal fun TvLiveBrowser(
    id: String, d: PlaylistData?, items: IntArray?, title: String, sub: String,
    group: Int, onGroup: (Int) -> Unit, searching: Boolean, search: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit,
) {
    val ctx = LocalContext.current
    if (d == null || items == null) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = LocalTokens.current.accent, strokeWidth = 3.dp)
                Spacer(Modifier.height(Space.m)); T(Playlists.progress ?: "Opening…", Type.small, LocalTokens.current.muted)
            }
        }
        return
    }
    val st = remember(id, d, items) { TvLiveState(id, d, items) }
    // the mini player follows the selection once it has rested a moment (IPTV services allow few connections)
    LaunchedEffect(st, st.sel, Prefs.plPreview) {
        val idx = st.selIdx
        if (idx < 0 || !Prefs.plPreview || st.playing(idx)) return@LaunchedEffect
        delay(650)
        Preview.play(ctx, id, idx, d.play(idx, id))
    }
    // first visit: select the first channel; back from full screen: select the same one again
    LaunchedEffect(st) {
        if (items.isEmpty()) return@LaunchedEffect
        val at = items.indexOf(Preview.key).takeIf { Preview.playlistId == id && it >= 0 } ?: 0
        st.sel = at
        if (searching) return@LaunchedEffect // typing in the search box keeps the box selected
        for (i in 0 until 40) { withFrameNanos { }; if (runCatching { st.restore.requestFocus() }.getOrDefault(false)) break; delay(40) }
    }
    LaunchedEffect(Preview.full) {
        if (!Preview.full) for (i in 0 until 20) { withFrameNanos { }; if (runCatching { st.restore.requestFocus() }.getOrDefault(false)) break; delay(40) }
    }
    val open = { i: Int -> fullScreen(ctx, d, id, items, i) }
    val star = { i: Int -> toggleFav(ctx, id, d, items[i]) }

    Box(Modifier.fillMaxSize().onGloballyPositioned { st.origin = it.positionInRoot() }) {
        // while full screen, the remote stays with the player: nothing behind it can be selected
        Box(Modifier.fillMaxSize().focusProperties { onEnter = { if (Preview.full) cancelFocusChange() } }.focusGroup()) {
            when (Prefs.tvLayout) {
                TvLayout.Split -> SplitLayout(st, title, sub, searching, search, actions, open, star)
                TvLayout.Grid -> GridLayout(st, title, sub, group, onGroup, searching, search, actions, open, star)
                TvLayout.Timeline -> TimelineLayout(st, title, sub, searching, search, actions, open, star)
            }
        }
        TvPreviewSurface(id, d, st.slot) { if (st.sel >= 0) open(st.sel) }
    }
}

/* ---------------------------------------------------------------- pieces */

@Composable
private fun TvHeader(title: String, sub: String, actions: @Composable RowScope.() -> Unit) {
    Row(Modifier.fillMaxWidth().height(48.dp), verticalAlignment = Alignment.CenterVertically) {
        IconBtn(Icons.AutoMirrored.Rounded.ArrowBack, "Back") { com.reel.player.Nav.back() }
        Spacer(Modifier.width(Space.s))
        T(title, Type.title, maxLines = 1, modifier = Modifier.weight(1f, fill = false))
        Spacer(Modifier.width(Space.m))
        T(sub, Type.small, LocalTokens.current.muted, maxLines = 1, modifier = Modifier.weight(1f))
        actions()
    }
}

/** The mini player's place in a layout; the video itself is drawn over it by [TvPreviewSurface]. */
@Composable
private fun PreviewSlot(st: TvLiveState, modifier: Modifier) = PreviewSlot({ st.origin }, { st.slot = it }, modifier)

/** The mini player's place in a TV layout; [onPlaced] gets its spot relative to the box at [origin]. */
@Composable
internal fun PreviewSlot(origin: () -> Offset, onPlaced: (Rect) -> Unit, modifier: Modifier) {
    Box(modifier.aspectRatio(16f / 9f).clip(RoundedCornerShape(Radius.lg)).background(Cinema.letterbox)
        .onGloballyPositioned { val p = it.positionInRoot() - origin(); onPlaced(Rect(p, androidx.compose.ui.geometry.Size(it.size.width.toFloat(), it.size.height.toFloat()))) },
        contentAlignment = Alignment.Center) {
        if (!Preview.active) Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(Icons.Rounded.LiveTv, null, tint = Cinema.dim, modifier = Modifier.size(32.dp))
            Spacer(Modifier.height(Space.xs))
            T(if (Prefs.plPreview) "Select a channel" else "Preview is off in Settings", Type.small, Cinema.dim)
        }
    }
}

/** Channel logo, or its initials while there is none. */
@Composable
internal fun ChannelLogo(logo: String, title: String, size: androidx.compose.ui.unit.Dp, modifier: Modifier = Modifier) {
    val t = LocalTokens.current
    var ok by remember(logo) { mutableStateOf(false) }
    Box(modifier.size(size).clip(RoundedCornerShape(Radius.sm)).background(t.row), contentAlignment = Alignment.Center) {
        if (!ok) T(initials(title), if (size >= 40.dp) Type.bodyStrong else Type.caption, t.muted)
        if (logo.isNotEmpty()) AsyncImage(logo, null, contentScale = ContentScale.Fit, onSuccess = { ok = true }, modifier = Modifier.fillMaxSize().padding(3.dp))
    }
}

/** Three small bars in the accent colour: this channel is the one in the mini player. */
@Composable
private fun PlayingBars(modifier: Modifier = Modifier) {
    val c = LocalTokens.current.accentText
    Row(modifier.height(14.dp), verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        for (h in listOf(8, 14, 10)) Box(Modifier.width(3.dp).height(h.dp).clip(RoundedCornerShape(1.dp)).background(c))
    }
}

/** Now / next / later for the selected channel. */
@Composable
private fun GuidePanel(st: TvLiveState, modifier: Modifier) = GuidePanel(st.id, st.d, st.selIdx, modifier)

/** Now / next / later for channel [idx] of playlist [id]. */
@Composable
internal fun GuidePanel(id: String, d: PlaylistData, idx: Int, modifier: Modifier, descLines: Int = 3) {
    val t = LocalTokens.current
    Column(modifier.fillMaxWidth().card(Radius.lg).padding(horizontal = Space.l, vertical = Space.m)) {
        if (idx < 0) return@Column
        Row(verticalAlignment = Alignment.CenterVertically) {
            ChannelLogo(d.logo(idx), d.title(idx), 36.dp)
            Spacer(Modifier.width(Space.s))
            T(d.title(idx), Type.bodyStrong, maxLines = 1)
        }
        Spacer(Modifier.height(Space.s))
        Epg.version
        var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
        val progs = Epg.programmes(id, Epg.key(d, idx), now, now + 8 * 3600_000L)
        val cur = progs.firstOrNull { it.start <= now }
        val later = progs.filter { it.start > now }
        if (cur == null && later.isEmpty()) { T(if (Epg.status != null) "Loading the TV guide…" else "No TV guide for this channel.", Type.small, t.muted); return@Column }
        cur?.let { p ->
            // the title gets its own line: in the narrow layouts a time beside it would cut it short
            Row(verticalAlignment = Alignment.CenterVertically) {
                T("NOW", Type.label, t.accentText); Spacer(Modifier.weight(1f))
                T("${clock.format(p.start)} – ${clock.format(p.stop)}", Type.small, t.muted)
            }
            T(p.title, Type.heading, maxLines = 2)
            Spacer(Modifier.height(Space.xs)); ProgressLine(p.progress(now))
            if (p.desc.isNotEmpty()) { Spacer(Modifier.height(Space.xs)); T(p.desc, Type.small, t.muted, maxLines = descLines) }
        }
        Spacer(Modifier.weight(1f))
        later.take(2).forEachIndexed { i, p ->
            Row(Modifier.padding(top = Space.xs), verticalAlignment = Alignment.CenterVertically) {
                T(if (i == 0) "Next" else "Later", Type.small, t.muted, Modifier.width(44.dp))
                T(p.title, Type.small, modifier = Modifier.weight(1f), maxLines = 1)
                T(clock.format(p.start), Type.small, t.muted)
            }
        }
    }
}

/** A focusable channel entry; every layout's items go through here for selection, OK and hold OK. */
@OptIn(ExperimentalFoundationApi::class)
private fun Modifier.channel(st: TvLiveState, i: Int, title: String, open: (Int) -> Unit, star: (Int) -> Unit,
    source: MutableInteractionSource, indication: androidx.compose.foundation.Indication): Modifier =
    this.onFocusChanged { if (it.isFocused) st.sel = i }
        .then(if (i == st.sel) Modifier.focusRequester(st.restore) else Modifier)
        .okHold({ open(i) }, { star(i) })
        .combinedClickable(interactionSource = source, indication = indication, onClickLabel = "Play $title full screen", role = Role.Button,
            onClick = { open(i) }, onLongClickLabel = "Add to or remove from Favourites", onLongClick = { star(i) })

@Composable
private fun Empty() = EmptyState(Icons.Rounded.FilterAltOff, "Nothing matches", "Try another word, or clear a filter.")

/* ---------------------------------------------------------------- A · split guide */

@Composable
private fun SplitLayout(st: TvLiveState, title: String, sub: String, searching: Boolean, search: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit, open: (Int) -> Unit, star: (Int) -> Unit) {
    val t = LocalTokens.current
    val list = rememberLazyListState(initialFirstVisibleItemIndex = st.sel.coerceAtLeast(0))
    Row(Modifier.fillMaxSize().padding(start = Space.xxxl, end = Space.xxxl, top = Space.m, bottom = Space.l)) {
        Column(Modifier.weight(.56f).fillMaxHeight()) {
            TvHeader(title, sub, actions)
            if (searching) search()
            if (st.items.isEmpty()) Empty()
            LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(vertical = Space.s), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(st.items.size, key = { st.items[it] }) { i ->
                    val idx = st.items[i]; val d = st.d
                    val name = d.title(idx)
                    val src = remember { MutableInteractionSource() }
                    Spot(src) {
                    val t = LocalTokens.current
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).background(t.glassTint).channel(st, i, name, open, star, src, spot(radius = Radius.md))
                        .padding(horizontal = Space.m, vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
                        T("${i + 1}", Type.clock, t.muted, Modifier.width(32.dp))
                        ChannelLogo(d.logo(idx), name, 40.dp)
                        Spacer(Modifier.width(Space.m))
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                if (isFav(st.id, d, idx)) { Icon(Icons.Rounded.Star, "Favourite", tint = t.accentText, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(Space.xs)) }
                                T(name, Type.bodyStrong, maxLines = 1)
                            }
                            T(nowLine(st.id, d, idx)?.removePrefix("Now: ") ?: d.quality(idx)?.label ?: " ", Type.small, t.muted, maxLines = 1)
                        }
                        if (st.playing(idx)) { Spacer(Modifier.width(Space.s)); PlayingBars() }
                    }
                    }
                }
            }
        }
        Spacer(Modifier.width(Space.xxl))
        Column(Modifier.weight(.44f).fillMaxHeight().padding(top = Space.s)) {
            PreviewSlot(st, Modifier.fillMaxWidth())
            Spacer(Modifier.height(Space.m))
            GuidePanel(st, Modifier.weight(1f))
        }
    }
}

/* ---------------------------------------------------------------- B · categories + logo grid */

@Composable
private fun GridLayout(st: TvLiveState, title: String, sub: String, group: Int, onGroup: (Int) -> Unit, searching: Boolean,
    search: @Composable () -> Unit, actions: @Composable RowScope.() -> Unit, open: (Int) -> Unit, star: (Int) -> Unit) {
    val t = LocalTokens.current
    // the playlist's live categories, for the rail
    var groups by remember(st.d) { mutableStateOf<List<Pair<Int, Int>>>(emptyList()) }
    LaunchedEffect(st.d) {
        groups = withContext(Dispatchers.Default) {
            val c = IntArray(st.d.groupNames.size)
            for (i in 0 until st.d.size) if (st.d.kindId(i) == PlKind.Live.ordinal) c[st.d.groupId(i)]++
            st.d.groupNames.indices.filter { c[it] > 0 }.map { it to c[it] }
        }
    }
    val favs = run { PlLibrary.version; PlLibrary.favCount(st.id, PlKind.Live.ordinal) }
    val rail = buildList {
        add(GROUP_ALL to "All channels")
        if (favs > 0) add(GROUP_FAVS to "Favourites")
        groups.forEach { (g, _) -> add(g to st.d.groupNames[g].ifEmpty { "No category" }) }
    }
    Row(Modifier.fillMaxSize()) {
        LazyColumn(Modifier.width(196.dp).fillMaxHeight().background(t.glassTint), contentPadding = PaddingValues(vertical = Space.l)) {
            item { T("CATEGORIES", Type.label, t.muted, Modifier.padding(start = Space.xl, bottom = Space.s)) }
            items(rail.size, key = { "g" + rail[it].first }) { r ->
                val (g, name) = rail[r]
                val on = g == group
                val src = remember { MutableInteractionSource() }
                Spot(src) {
                    val t = LocalTokens.current
                    Row(Modifier.fillMaxWidth().padding(horizontal = Space.s).clip(RoundedCornerShape(Radius.md))
                        .then(if (on) Modifier.background(t.text.copy(.08f)) else Modifier)
                        .clickable(interactionSource = src, indication = spot(radius = Radius.md), role = Role.Tab, onClickLabel = name) { onGroup(g) }
                        .padding(horizontal = Space.m, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        if (on) Box(Modifier.width(3.dp).height(18.dp).clip(RoundedCornerShape(2.dp)).background(t.text))
                        if (on) Spacer(Modifier.width(Space.s))
                        T(name, if (on) Type.bodyStrong else Type.body, if (on) t.text else t.muted, maxLines = 1)
                    }
                }
            }
        }
        Column(Modifier.weight(1f).fillMaxHeight().padding(start = Space.xxl, end = Space.l, top = Space.m)) {
            TvHeader(title, sub, actions)
            if (searching) search()
            if (st.items.isEmpty()) Empty()
            val grid = rememberLazyGridState(initialFirstVisibleItemIndex = st.sel.coerceAtLeast(0))
            LazyVerticalGrid(GridCells.Adaptive(112.dp), Modifier.fillMaxSize(), state = grid,
                contentPadding = PaddingValues(top = Space.s, bottom = Space.xxl), horizontalArrangement = Arrangement.spacedBy(Space.m), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                items(st.items.size, key = { st.items[it] }) { i ->
                    val idx = st.items[i]; val d = st.d; val name = d.title(idx)
                    val src = remember { MutableInteractionSource() }
                    Spot(src) {
                    val t = LocalTokens.current
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).channel(st, i, name, open, star, src, spot(radius = Radius.md))
                        .padding(Space.xs)) {
                        Box(Modifier.fillMaxWidth().aspectRatio(16f / 10f).card(Radius.md), contentAlignment = Alignment.Center) {
                            var ok by remember(idx) { mutableStateOf(false) }
                            if (!ok) T(initials(name), Type.title, t.muted)
                            val logo = d.logo(idx)
                            if (logo.isNotEmpty()) AsyncImage(logo, null, contentScale = ContentScale.Fit, onSuccess = { ok = true }, modifier = Modifier.fillMaxSize().padding(Space.m))
                            if (st.playing(idx)) Box(Modifier.align(Alignment.TopEnd).padding(Space.s).size(10.dp).clip(CircleShape).background(t.accent))
                            if (isFav(st.id, d, idx)) Icon(Icons.Rounded.Star, "Favourite", tint = t.accentText, modifier = Modifier.align(Alignment.TopStart).padding(Space.xs).size(14.dp))
                        }
                        Spacer(Modifier.height(Space.xs))
                        T(tileTitle(name), Type.caption, maxLines = 1)
                        T(nowLine(st.id, d, idx)?.removePrefix("Now: ") ?: " ", Type.caption, t.muted, maxLines = 1)
                    }
                    }
                }
            }
        }
        Column(Modifier.width(300.dp).fillMaxHeight().padding(end = Space.xxl, top = Space.l, bottom = Space.l)) {
            PreviewSlot(st, Modifier.fillMaxWidth())
            Spacer(Modifier.height(Space.m))
            GuidePanel(st, Modifier.weight(1f))
        }
    }
}

/* ---------------------------------------------------------------- C · guide timeline */

@Composable
private fun TimelineLayout(st: TvLiveState, title: String, sub: String, searching: Boolean, search: @Composable () -> Unit,
    actions: @Composable RowScope.() -> Unit, open: (Int) -> Unit, star: (Int) -> Unit) {
    val t = LocalTokens.current
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    val half = 30 * 60_000L
    val from = now / half * half
    val span = 4 * half // two hours across
    Epg.version
    Column(Modifier.fillMaxSize().padding(start = Space.xxxl, end = Space.xxxl, top = Space.m, bottom = Space.l)) {
        TvHeader(title, sub, actions)
        if (searching) search()
        Row(Modifier.fillMaxWidth().height(176.dp).padding(top = Space.xs)) {
            val idx = st.selIdx
            Column(Modifier.weight(1f).fillMaxHeight().padding(end = Space.xxl)) {
                if (idx >= 0) {
                    val d = st.d
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        ChannelLogo(d.logo(idx), d.title(idx), 32.dp); Spacer(Modifier.width(Space.s))
                        T("${st.sel + 1} · ${d.title(idx)}", Type.small, t.muted, maxLines = 1)
                    }
                    val progs = Epg.programmes(st.id, Epg.key(d, idx), now, now + 8 * 3600_000L)
                    val cur = progs.firstOrNull { it.start <= now }
                    val next = progs.firstOrNull { it.start > now }
                    Spacer(Modifier.height(Space.s))
                    T(cur?.title ?: tileTitle(d.title(idx)), androidx.compose.ui.text.TextStyle(fontSize = 26.sp, fontWeight = FontWeight.Bold), maxLines = 1)
                    if (cur != null) {
                        Spacer(Modifier.height(Space.xs))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            T("${clock.format(cur.start)} – ${clock.format(cur.stop)}", Type.small, t.muted)
                            Spacer(Modifier.width(Space.m)); ProgressLine(cur.progress(now), Modifier.width(140.dp)); Spacer(Modifier.width(Space.m))
                            T("${((cur.stop - now) / 60_000).coerceAtLeast(0)} min left", Type.small, t.muted)
                        }
                        if (cur.desc.isNotEmpty()) { Spacer(Modifier.height(Space.xs)); T(cur.desc, Type.small, t.muted, maxLines = 2) }
                    } else { Spacer(Modifier.height(Space.xs)); T(if (Epg.status != null) "Loading the TV guide…" else "No TV guide for this channel.", Type.small, t.muted) }
                    if (next != null) { Spacer(Modifier.height(Space.xs)); T("Next · ${next.title} · ${clock.format(next.start)}", Type.small, t.text, maxLines = 1) }
                }
            }
            PreviewSlot(st, Modifier.fillMaxHeight())
        }
        Spacer(Modifier.height(Space.m))
        Column(Modifier.fillMaxWidth().weight(1f).card(Radius.lg)) {
            // time ruler
            Row(Modifier.fillMaxWidth().height(28.dp), verticalAlignment = Alignment.CenterVertically) {
                T("Today", Type.caption, t.muted, Modifier.width(210.dp).padding(start = Space.l))
                BoxWithConstraints(Modifier.weight(1f).fillMaxHeight()) {
                    val w = maxWidth
                    for (k in 0 until 4) T(clock.format(from + k * half), Type.caption, t.muted, Modifier.offset(x = w * (k / 4f) + 4.dp, y = 6.dp))
                    val nx = w * ((now - from).toFloat() / span)
                    Box(Modifier.offset(x = nx - 1.dp).width(2.dp).fillMaxHeight().background(t.accent))
                }
            }
            if (st.items.isEmpty()) Empty()
            val list = rememberLazyListState(initialFirstVisibleItemIndex = st.sel.coerceAtLeast(0))
            LazyColumn(Modifier.fillMaxSize(), state = list) {
                items(st.items.size, key = { st.items[it] }) { i ->
                    val idx = st.items[i]; val d = st.d; val name = d.title(idx)
                    val src = remember { MutableInteractionSource() }
                    val focused by src.collectIsFocusedAsState()
                    Spot(src) {
                    val t = LocalTokens.current
                    Row(Modifier.fillMaxWidth().height(46.dp).channel(st, i, name, open, star, src, spot(radius = Radius.sm, inset = 2.dp)),
                        verticalAlignment = Alignment.CenterVertically) {
                        Row(Modifier.width(210.dp).padding(start = Space.l, end = Space.s), verticalAlignment = Alignment.CenterVertically) {
                            T("${i + 1}", Type.clock, t.muted, Modifier.width(30.dp))
                            ChannelLogo(d.logo(idx), name, 28.dp); Spacer(Modifier.width(Space.s))
                            T(tileTitle(name), if (focused) Type.bodyStrong else Type.body, maxLines = 1, modifier = Modifier.weight(1f))
                            if (st.playing(idx)) PlayingBars(Modifier.padding(start = Space.xs))
                        }
                        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().padding(vertical = 5.dp)) {
                            val w = maxWidth
                            val progs = Epg.programmes(st.id, Epg.key(d, idx), from, from + span)
                            if (progs.isEmpty()) Box(Modifier.fillMaxSize().padding(horizontal = 2.dp).clip(RoundedCornerShape(Radius.sm)).background(t.text.copy(.04f)).padding(horizontal = Space.m),
                                contentAlignment = Alignment.CenterStart) { T("No guide", Type.small, t.muted, maxLines = 1) }
                            for (p in progs) {
                                val a = ((p.start - from).coerceAtLeast(0L)).toFloat() / span
                                val b = ((p.stop - from).coerceAtMost(span)).toFloat() / span
                                val live = p.start <= now && p.stop > now
                                val shape = RoundedCornerShape(Radius.sm)
                                Box(Modifier.offset(x = w * a + 2.dp).width((w * (b - a) - 4.dp).coerceAtLeast(2.dp)).fillMaxHeight().clip(shape)
                                    .background(if (live && focused) t.text.copy(.20f) else if (live) t.text.copy(.09f) else t.text.copy(.05f))
                                    .then(if (live && focused) Modifier.border(2.dp, t.text, shape) else Modifier)
                                    .padding(horizontal = Space.m), contentAlignment = Alignment.CenterStart) {
                                    if (live) Box(Modifier.align(Alignment.TopStart).fillMaxWidth().height(2.dp).background(t.accent))
                                    T(p.title, if (live && focused) Type.bodyStrong else Type.small, if (live) t.text else t.muted, maxLines = 1)
                                }
                            }
                        }
                    }
                    }
                }
            }
        }
    }
}
