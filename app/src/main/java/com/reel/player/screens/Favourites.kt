package com.reel.player.screens

import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.reel.player.Nav
import com.reel.player.data.*
import com.reel.player.tabBarClearance
import com.reel.player.ui.*
import com.reel.player.player.Preview
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** One starred channel or film, found in a saved playlist. */
private class Fav(val playlist: String, val idx: Int, val title: String, val logo: String, val kind: PlKind)
private class FavSet(val items: List<Fav>, val data: Map<String, PlaylistData>)

/**
 * TV first tab: every starred channel and film across the saved playlists as logo tiles, with the mini player and the
 * TV guide for the selected one on the right and what's coming up next below. OK plays it full screen (the other
 * favourites of that playlist become the channel list); hold OK to un-star.
 */
@Composable
fun FavouritesScreen() {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    var set by remember { mutableStateOf<FavSet?>(null) }
    val lists = Playlists.list.toList()
    LaunchedEffect(lists, PlLibrary.version, Prefs.plAdult) {
        set = withContext(Dispatchers.Default) {
            val out = ArrayList<Fav>(); val data = HashMap<String, PlaylistData>()
            for (p in lists) {
                val kinds = PlKind.entries.filter { it != PlKind.Series && (Prefs.plAdult || it != PlKind.Adult) && PlLibrary.favCount(p.id, it.ordinal) > 0 }
                if (kinds.isEmpty()) continue
                val d = Playlists.data(p) ?: continue
                data[p.id] = d
                val seen = HashSet<String>()
                for (i in 0 until d.size) {
                    val k = PlKind.entries[d.kindId(i)]
                    if (k !in kinds) continue
                    val title = d.title(i)
                    if (PlLibrary.isFav(p.id, k.ordinal, title) && seen.add("${k.ordinal}|$title")) out += Fav(p.id, i, title, d.logo(i), k)
                }
                // the TV guide for the "now" lines and the guide panel
                if (kinds.contains(PlKind.Live)) runCatching { Epg.ensure(p, d) }
            }
            FavSet(out.sortedBy { it.kind.ordinal }, data)
        }
    }
    val s = set
    var sel by remember { mutableStateOf<Fav?>(null) }
    var slot by remember { mutableStateOf<androidx.compose.ui.geometry.Rect?>(null) }
    var origin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }
    val restore = remember { FocusRequester() }
    fun open(f: Fav) {
        val d = s?.data?.get(f.playlist) ?: return
        val items = s.items.filter { it.playlist == f.playlist && it.kind == f.kind }.map { it.idx }.toIntArray()
        fullScreen(ctx, d, f.playlist, items, items.indexOf(f.idx).coerceAtLeast(0))
    }
    // the mini player follows the selected favourite once it has rested a moment
    LaunchedEffect(sel, Prefs.plPreview) {
        val f = sel ?: return@LaunchedEffect
        val d = s?.data?.get(f.playlist) ?: return@LaunchedEffect
        if (!Prefs.plPreview || (Preview.playlistId == f.playlist && Preview.key == f.idx)) return@LaunchedEffect
        kotlinx.coroutines.delay(650)
        Preview.play(ctx, f.playlist, f.idx, d.play(f.idx, f.playlist))
    }
    // back from full screen: the same tile is selected again
    LaunchedEffect(Preview.full) {
        if (!Preview.full) for (i in 0 until 20) { withFrameNanos { }; if (runCatching { restore.requestFocus() }.getOrDefault(false)) break; kotlinx.coroutines.delay(40) }
    }

    Box(Modifier.fillMaxSize().onGloballyPositioned { origin = it.positionInRoot() }) {
        Box(Modifier.fillMaxSize().focusProperties { onEnter = { if (Preview.full) cancelFocusChange() } }.focusGroup()) {
            Row(Modifier.fillMaxSize().padding(start = Space.xxxl, end = Space.xxxl, top = Space.l)) {
                Column(Modifier.weight(1f).fillMaxHeight()) {
                    Row(verticalAlignment = Alignment.Bottom) {
                        T("Favourites", Type.hero, maxLines = 1)
                        Spacer(Modifier.width(Space.m))
                        T(when { s == null || s.items.isEmpty() -> ""; s.items.size == 1 -> "1 favourite · hold OK to remove"; else -> "${s.items.size} favourites · hold OK to remove" },
                            Type.small, t.muted, Modifier.padding(bottom = 6.dp), maxLines = 1)
                    }
                    Spacer(Modifier.height(Space.m))
                    when {
                        s == null -> Box(Modifier.fillMaxWidth().padding(top = Space.xxxl), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = t.accent, strokeWidth = 3.dp) }
                        s.items.isEmpty() -> EmptyState(Icons.Rounded.StarBorder, "No favourites yet",
                            "Open a playlist, select a channel or film and hold OK to keep it here, with its logo.") {
                            SecondaryButton("Open Playlists", icon = Icons.AutoMirrored.Rounded.PlaylistPlay) { Nav.tab = Nav.TAB_PLAYLISTS }
                        }
                        else -> {
                            LaunchedEffect(s) { if (sel == null || s.items.none { it.playlist == sel?.playlist && it.idx == sel?.idx }) sel = s.items.first() }
                            LazyVerticalGrid(GridCells.Adaptive(140.dp), Modifier.fillMaxWidth().weight(1f),
                                contentPadding = PaddingValues(top = Space.xs, bottom = Space.m),
                                horizontalArrangement = Arrangement.spacedBy(Space.m), verticalArrangement = Arrangement.spacedBy(Space.m)) {
                                var lastKind: PlKind? = null
                                for (f in s.items) {
                                    if (f.kind != lastKind && s.items.any { it.kind != f.kind }) {
                                        lastKind = f.kind
                                        val label = when (f.kind) { PlKind.Live -> "Channels"; PlKind.Movie -> "Movies"; else -> f.kind.label }
                                        item(key = "h" + f.kind.name, span = { GridItemSpan(maxLineSpan) }) { SectionLabel(label) }
                                    }
                                    item(key = f.playlist + "|" + f.idx) {
                                        val d = s.data[f.playlist] ?: return@item
                                        val on = sel?.playlist == f.playlist && sel?.idx == f.idx
                                        FavTile(f, d, playing = Preview.playlistId == f.playlist && Preview.key == f.idx,
                                            modifier = (if (on) Modifier.focusRequester(restore) else Modifier).onFocusChanged { if (it.isFocused) sel = f }) { open(f) }
                                    }
                                }
                            }
                            ComingUp(s, Modifier.padding(bottom = tabBarClearance() - Space.s))
                        }
                    }
                }
                Spacer(Modifier.width(Space.xxl))
                Column(Modifier.width(360.dp).fillMaxHeight().padding(top = Space.xs, bottom = tabBarClearance() - Space.l)) {
                    PreviewSlot({ origin }, { slot = it }, Modifier.fillMaxWidth())
                    Spacer(Modifier.height(Space.m))
                    val f = sel; val d = f?.let { s?.data?.get(it.playlist) }
                    if (f != null && d != null) {
                        if (f.kind == PlKind.Live) GuidePanel(f.playlist, d, f.idx, Modifier.weight(1f), descLines = 2)
                        else Column(Modifier.fillMaxWidth().weight(1f).card(Radius.lg).padding(horizontal = Space.l, vertical = Space.m)) {
                            T(tileTitle(f.title), Type.heading, maxLines = 2)
                            Spacer(Modifier.height(Space.xs))
                            T("Film · OK plays it full screen", Type.small, t.muted)
                        }
                    }
                }
            }
        }
        val f = sel; val d = f?.let { s?.data?.get(it.playlist) }
        if (f != null && d != null) TvPreviewSurface(f.playlist, d, slot) { open(f) }
    }
}

/** The next programme on each favourite channel, soonest first. */
@Composable
private fun ComingUp(s: FavSet, modifier: Modifier) {
    val t = LocalTokens.current
    Epg.version
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { kotlinx.coroutines.delay(60_000); now = System.currentTimeMillis() } }
    val soon = s.items.filter { it.kind == PlKind.Live }.mapNotNull { f ->
        val d = s.data[f.playlist] ?: return@mapNotNull null
        Epg.programmes(f.playlist, Epg.key(d, f.idx), now, now + 6 * 3600_000L).firstOrNull { it.start > now }?.let { it to f }
    }.sortedBy { it.first.start }.take(3)
    if (soon.isEmpty()) return
    val clock = java.text.DateFormat.getTimeInstance(java.text.DateFormat.SHORT)
    Column(modifier.fillMaxWidth()) {
        T("COMING UP ON YOUR FAVOURITES", Type.label, t.muted)
        Spacer(Modifier.height(Space.s))
        Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            soon.forEach { (p, f) ->
                Column(Modifier.weight(1f).card(Radius.md).padding(horizontal = Space.m, vertical = Space.s)) {
                    T("${clock.format(p.start)} · ${tileTitle(f.title)}", Type.caption, t.accentText, maxLines = 1)
                    T(p.title, Type.bodyStrong, maxLines = 1)
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FavTile(f: Fav, d: PlaylistData, playing: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val live = f.kind == PlKind.Live
    val unstar = {
        PlLibrary.toggleFav(f.playlist, f.kind.ordinal, f.title)
        Toast.makeText(ctx, "Removed from Favourites", Toast.LENGTH_SHORT).show()
    }
    val src = remember { MutableInteractionSource() }
    Spot(src) {
        val t = LocalTokens.current
        Column(modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).okHold(onClick, unstar).combinedClickable(
            interactionSource = src, indication = spot(radius = Radius.md),
            onClickLabel = "Play ${f.title}", role = Role.Button, onClick = onClick,
            onLongClickLabel = "Remove from Favourites", onLongClick = unstar).padding(Space.xs)) {
            var ok by remember(f.logo) { mutableStateOf(false) }
            Box(Modifier.fillMaxWidth().aspectRatio(if (live) 16f / 10f else 2f / 3f).card(Radius.md), contentAlignment = Alignment.Center) {
                if (!ok) T(initials(f.title), Type.title, t.muted)
                if (f.logo.isNotEmpty()) AsyncImage(f.logo, null, contentScale = if (live) ContentScale.Fit else ContentScale.Crop, onSuccess = { ok = true },
                    modifier = Modifier.fillMaxSize().then(if (live) Modifier.padding(Space.m) else Modifier))
                if (playing) Box(Modifier.align(Alignment.TopEnd).padding(Space.s).size(10.dp).clip(androidx.compose.foundation.shape.CircleShape).background(t.accent))
            }
            Spacer(Modifier.height(Space.xs))
            T(tileTitle(f.title), Type.bodyStrong, maxLines = 1)
            if (live) {
                Epg.version
                val now = Epg.nowNext(f.playlist, Epg.key(d, f.idx)).first
                T(now?.title ?: " ", Type.caption, t.muted, maxLines = 1)
            }
        }
    }
}

/** "Nat Geo HD" → "NG": stands in for a logo that hasn't loaded or doesn't exist. */
internal fun initials(title: String): String {
    val words = tileTitle(title).substringAfter('|').replace(Regex("[^\\p{L}\\p{N} ]"), " ").split(' ').filter { it.isNotBlank() && it.uppercase() !in setOf("HD", "FHD", "UHD", "SD", "4K") }
    return words.take(2).joinToString("") { it.take(1).uppercase() }.ifEmpty { "TV" }
}
