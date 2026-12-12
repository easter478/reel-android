package com.reel.player.screens

import androidx.compose.foundation.interaction.MutableInteractionSource
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.reel.player.Nav
import com.reel.player.Route
import com.reel.player.data.*
import com.reel.player.playQueue
import com.reel.player.player.Preview
import com.reel.player.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// Playlist browsing in three levels: categories (by kind) → a category's items → a show's episodes.

enum class PlSort(val label: String) { Playlist("Playlist order"), AZ("A–Z"), ZA("Z–A"), Newest("Newest first") }

// Year and quality are shown on the tile already: drop them from the end of the title.
private val TITLE_TAIL = Regex("""(?i)[\s\-|:]*(\((19|20)\d\d\)|\[(19|20)\d\d]|4K|UHD|FHD|HD|SD|HEVC|H\.?265|(2160|1080|720)p)\s*$""")
internal fun tileTitle(t: String): String {
    var s = t
    repeat(4) { val m = TITLE_TAIL.find(s) ?: return@repeat; s = s.substring(0, m.range.first) }
    return s.trim().ifEmpty { t }
}

private fun itemsLabel(n: Int) = if (n == 1) "1 item" else "${"%,d".format(n)} items"

private fun kindIcon(k: PlKind): ImageVector = when (k) {
    PlKind.Live -> Icons.Rounded.LiveTv
    PlKind.Movie -> Icons.Rounded.Movie
    PlKind.Series -> Icons.Rounded.VideoLibrary
    PlKind.Adult -> Icons.Rounded.Explicit
}

/** Full screen at queue position [i]; a movie that was previewing carries on from the preview's spot. */
internal fun fullScreen(ctx: android.content.Context, d: PlaylistData, id: String, items: IntArray, i: Int) {
    val idx = items.getOrNull(i) ?: return
    // carry on from the preview's spot whenever the stream can seek (some lists file films or clips under live TV)
    val pos = if (Preview.playlistId == id && Preview.key == idx && Preview.canHandOver) Preview.position else -1L
    val len = Preview.length
    // same item already playing in the preview: the box itself goes full screen, same player, same surface
    if (Preview.playlistId == id && Preview.key == idx && Preview.enterFull(ctx, PlaylistQueue(d, items, id, null), i)) return
    Preview.stop()
    playQueue(ctx, PlaylistQueue(d, items, id, if (pos > 0) Triple(i, pos, len) else null), i)
}

internal fun toggleFav(ctx: android.content.Context, id: String, d: PlaylistData, idx: Int) {
    val on = PlLibrary.toggleFav(id, d.kindId(idx), d.title(idx))
    Toast.makeText(ctx, if (on) "Added to Favourites" else "Removed from Favourites", Toast.LENGTH_SHORT).show()
}

/** "Now: News at Nine" for a live channel when the TV guide has it. */
@Composable
internal fun nowLine(id: String, d: PlaylistData, idx: Int): String? {
    if (d.kindId(idx) != PlKind.Live.ordinal) return null
    Epg.version // recompose when a guide loads
    return Epg.nowNext(id, Epg.key(d, idx)).first?.let { "Now: ${it.title}" }
}

/** Saved spot of a movie or episode (null for live channels or nothing watched). */
@Composable
internal fun spotOf(id: String, d: PlaylistData, idx: Int): PlLibrary.Spot? {
    PlLibrary.version
    if (d.kindId(idx) == PlKind.Live.ordinal) return null
    return PlLibrary.spot(id, d.title(idx))
}

@Composable
internal fun isFav(id: String, d: PlaylistData, idx: Int): Boolean { PlLibrary.version; return PlLibrary.isFav(id, d.kindId(idx), d.title(idx)) }

/** Group numbers below 0 in [Route.PlaylistGroup]: everything of a kind, favourites, started items. */
internal const val GROUP_ALL = -1
internal const val GROUP_FAVS = -2
internal const val GROUP_CONTINUE = -3

/** The playlist's parsed data (read once, kept by [Playlists]); null while loading. Second = couldn't be read. */
@Composable
private fun rememberPlaylist(p: SavedPlaylist): Pair<PlaylistData?, Boolean> {
    var data by remember(p.id) { mutableStateOf<PlaylistData?>(null) }
    var failed by remember(p.id) { mutableStateOf(false) }
    LaunchedEffect(p.id, p.updated) {
        val d = Playlists.data(p); data = d; failed = d == null
        // live channels: load (or refresh) the TV guide in the background
        if (d != null && d.kindCounts[PlKind.Live.ordinal] > 0) Epg.ensure(p, d)
    }
    return data to failed
}

private fun LazyGridScope.full(content: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { content() }

private fun LazyGridScope.loadingOrFailed(data: PlaylistData?, failed: Boolean, ready: Boolean): Boolean {
    when {
        failed -> full { EmptyState(Icons.Rounded.ErrorOutline, "Couldn't read this playlist", "Reel's saved copy couldn't be opened. Remove the playlist and add it again.") }
        data == null || !ready -> full {
            val t = LocalTokens.current
            Column(Modifier.fillMaxWidth().padding(top = Space.xxxl), horizontalAlignment = Alignment.CenterHorizontally) {
                CircularProgressIndicator(color = t.accent, strokeWidth = 3.dp)
                Spacer(Modifier.height(Space.m)); T(Playlists.progress ?: "Opening…", Type.small, t.muted)
            }
        }
        else -> return false
    }
    return true
}

// ───────────────────────── Level 1: kinds and categories ─────────────────────────

private val lastKind = HashMap<String, Int>()
private val lastRegion = HashMap<String, Int>()

@Composable
fun PlaylistScreen(id: String) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val p = Playlists.byId(id)
    if (p == null) { LaunchedEffect(Unit) { Nav.back() }; return }
    val (data, failed) = rememberPlaylist(p)
    // the tab and region stay picked when coming back from a category or the player
    var kindSel by remember(id) { mutableIntStateOf(lastKind[id] ?: -1) }
    var region by remember(id) { mutableIntStateOf(lastRegion[id] ?: -1) }
    LaunchedEffect(kindSel, region) { lastKind[id] = kindSel; lastRegion[id] = region }
    var query by rememberSaveable(id) { mutableStateOf("") }
    var searching by rememberSaveable(id) { mutableStateOf(false) }
    var refreshing by remember { mutableStateOf(false) }
    var regionsOpen by remember { mutableStateOf(false) }

    val showAdult = Prefs.plAdult
    val kinds = data?.let { d -> PlKind.entries.filter { d.kindCounts[it.ordinal] > 0 && (showAdult || it != PlKind.Adult) } }.orEmpty()
    val kind = kinds.firstOrNull { it.ordinal == kindSel } ?: kinds.firstOrNull()

    var regions by remember(id) { mutableStateOf<List<Pair<Int, Int>>>(emptyList()) }
    LaunchedEffect(data, kind) { val d = data ?: return@LaunchedEffect; val k = kind ?: return@LaunchedEffect; regions = withContext(Dispatchers.Default) { d.regionsOf(k) } }

    /** groups = (kind, group, count); while searching they come from every tab. */
    class Tiles(val groups: List<Triple<Int, Int, Int>>, val total: Int, val matches: IntArray, val matchCount: Int)
    var tiles by remember(id) { mutableStateOf<Tiles?>(null) }
    LaunchedEffect(data, kind, region, query, showAdult) {
        val d = data ?: return@LaunchedEffect; val k = kind ?: return@LaunchedEffect
        if (query.isNotBlank()) delay(150)
        val q = query.trim()
        tiles = withContext(Dispatchers.Default) {
            val count = IntArray(d.groupNames.size); val m = IntArray(100); var mc = 0; var total = 0
            val nk = PlKind.entries.size
            val all = if (q.isNotEmpty()) IntArray(d.groupNames.size * nk) else null // [group * nk + kind]
            for (i in 0 until d.size) {
                if (all != null && (region < 0 || d.regionId(i) == region)) all[d.groupId(i) * nk + d.kindId(i)]++
                // titles are searched in every tab, so a movie or show turns up while Live TV is open
                if (q.isNotEmpty() && (showAdult || d.kindId(i) != PlKind.Adult.ordinal) && d.title(i).contains(q, ignoreCase = true)) { if (mc < m.size) m[mc] = i; mc++ }
                if (d.kindId(i) != k.ordinal || (region >= 0 && d.regionId(i) != region)) continue
                count[d.groupId(i)]++; total++
            }
            val groups = if (all == null) d.groupNames.indices.filter { count[it] > 0 }.map { Triple(k.ordinal, it, count[it]) }
                else buildList {
                    // this tab's matching categories first, then the other tabs'
                    for (kk in listOf(k.ordinal) + (0 until nk).filter { it != k.ordinal }) {
                        if (kk == PlKind.Adult.ordinal && !showAdult) continue
                        for (g in d.groupNames.indices) if (all[g * nk + kk] > 0 && d.groupNames[g].contains(q, ignoreCase = true)) add(Triple(kk, g, all[g * nk + kk]))
                    }
                }
            Tiles(groups, total, m.copyOf(minOf(mc, m.size)), mc)
        }
    }

    fun tapMatch(d: PlaylistData, items: IntArray, i: Int) {
        val idx = items[i]
        if (!Prefs.plPreview || (Preview.playlistId == id && Preview.key == idx)) { fullScreen(ctx, d, id, items, i); return }
        Preview.play(ctx, id, idx, d.play(idx, id))
    }

    Column(Modifier.fillMaxSize()) {
        // the preview box gone full screen in place has the whole screen
        if (!Preview.full) run {
            val sub = when {
                refreshing -> Playlists.progress ?: "Updating…"
                data == null && !failed -> Playlists.progress ?: "Opening…"
                else -> itemsLabel(data?.size ?: p.count) + (Epg.status?.let { " · $it" } ?: "")
            }
            ScreenHeader(p.name, sub, onBack = { Nav.back() }) {
                IconBtn(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, if (searching) "Close search" else "Search") {
                    searching = !searching; if (!searching) query = ""
                }
                if (p.isUrl) {
                    if (refreshing) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = t.accent)
                    } else IconBtn(Icons.Rounded.Refresh, "Update from the link", tint = t.muted) {
                        refreshing = true
                        scope.launch {
                            Playlists.refresh(p).onFailure { Toast.makeText(ctx, it.message ?: "Couldn't update the playlist.", Toast.LENGTH_LONG).show() }
                            refreshing = false
                        }
                    }
                }
            }
        }
        if (searching && !Preview.full) SearchField(query, { query = it }, "Search all channels, movies and shows", Modifier.padding(horizontal = Space.l).padding(bottom = Space.s))
        PreviewArea(id, data, if (Preview.full) Modifier.weight(1f) else Modifier) {
            val d = data; val m = tiles?.matches; val at = m?.indexOf(Preview.key) ?: -1
            if (d != null && m != null && at >= 0) fullScreen(ctx, d, id, m, at)
        }
    LazyVerticalGrid(GridCells.Adaptive(156.dp), Modifier.fillMaxWidth().then(if (Preview.full) Modifier.height(0.dp) else Modifier.weight(1f)),
        contentPadding = PaddingValues(start = Space.l, end = Space.l, bottom = Space.xxxl + 48.dp),
        horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        if (loadingOrFailed(data, failed, tiles != null && kind != null)) return@LazyVerticalGrid
        val d = data!!; val k = kind!!; val tl = tiles!!
        if (kinds.size > 1) full {
            Column {
                Segmented(kinds, k, { it.label }) { kindSel = it.ordinal; region = -1 }
                Spacer(Modifier.height(Space.xs))
                T(kinds.joinToString("  ·  ") { "${it.label} ${"%,d".format(d.kindCounts[it.ordinal])}" }, Type.small, t.muted, Modifier.padding(start = Space.xs))
            }
        }
        if (regions.size > 1) full {
            RegionButton(if (region < 0) "All regions" else d.regionNames[region], regions.size, region >= 0) { regionsOpen = true }
        }
        if (query.isBlank()) full { SectionLabel("${k.label} · ${"%,d".format(tl.groups.size)} categories") }
        else if (tl.groups.isNotEmpty()) full { SectionLabel("Matching categories in all tabs · ${"%,d".format(tl.groups.size)}") }
        if (query.isBlank()) {
            PlLibrary.version
            val started = if (k != PlKind.Live) PlLibrary.inProgress(id, k.ordinal).size else 0
            val favs = PlLibrary.favCount(id, k.ordinal)
            if (started > 0) item { CategoryTile("Continue watching", started, Icons.Rounded.History, accent = true) { Nav.go(Route.PlaylistGroup(id, k.ordinal, GROUP_CONTINUE)) } }
            if (favs > 0) item { CategoryTile("Favourites", favs, Icons.Rounded.Star, accent = true) { Nav.go(Route.PlaylistGroup(id, k.ordinal, GROUP_FAVS)) } }
            item { CategoryTile("All ${k.label}", tl.total, kindIcon(k), accent = true) { Nav.go(Route.PlaylistGroup(id, k.ordinal, GROUP_ALL, region)) } }
        }
        items(tl.groups.size, key = { "g" + tl.groups[it].first + "-" + tl.groups[it].second }) { i ->
            val (kk, g, n) = tl.groups[i]
            val gk = PlKind.entries[kk]
            CategoryTile(d.groupNames[g].ifEmpty { "No category" }, n, kindIcon(gk), tab = if (kk != k.ordinal) gk.label else null) {
                Nav.go(Route.PlaylistGroup(id, kk, g, region))
            }
        }
        if (query.isNotBlank()) {
            if (tl.groups.isEmpty() && tl.matchCount == 0) full { EmptyState(Icons.Rounded.SearchOff, "Nothing matches", "Nothing in Live TV, Movies or Series has that name. Try a shorter word.") }
            if (tl.matchCount > 0) {
                full { SectionLabel("Matching titles in all tabs · ${"%,d".format(tl.matchCount)}") }
                items(tl.matches.size, key = { "m" + tl.matches[it] }, span = { GridItemSpan(maxLineSpan) }) { i ->
                    val idx = tl.matches[i]
                    EntryRow(d.entry(idx), selected = Preview.playlistId == id && Preview.key == idx, sub = nowLine(id, d, idx),
                        progress = spotOf(id, d, idx)?.takeIf { it.partial }?.fraction ?: -1f, fav = isFav(id, d, idx),
                        onLongClick = { toggleFav(ctx, id, d, idx) }) { tapMatch(d, tl.matches, i) }
                }
                if (tl.matchCount > tl.matches.size) full {
                    T("Showing the first ${tl.matches.size}. Open a category, or type more, to narrow it down.", Type.small, t.muted, Modifier.padding(Space.s))
                }
            }
        }
    }

    }

    val d = data
    if (regionsOpen && d != null) RegionSheet(d, regions, region, { region = it }) { regionsOpen = false }
}

/** "Region: UK ▾" — opens the region list. */
@Composable
private fun RegionButton(current: String, count: Int, active: Boolean, onClick: () -> Unit) {
    val t = LocalTokens.current
    val spotSrc = remember { MutableInteractionSource() }
    Spot(spotSrc) {
    val t = LocalTokens.current
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).card(Radius.md).clickable(interactionSource = spotSrc, indication = spot(), onClickLabel = "Choose a region", role = Role.Button, onClick = onClick)
        .padding(horizontal = Space.m, vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Public, null, tint = if (active) t.accentText else t.muted, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            T("Region", Type.small, t.muted)
            T(current, Type.bodyStrong, if (active) t.accentText else t.text, maxLines = 1)
        }
        T("$count regions", Type.small, t.muted)
        Icon(Icons.Rounded.ExpandMore, null, tint = t.muted)
    }
    }
}

/** Every region as a plain top-to-bottom list, biggest first. */
@Composable
private fun RegionRows(d: PlaylistData, regions: List<Pair<Int, Int>>, selected: Int, onPick: (Int) -> Unit) {
    val t = LocalTokens.current
    Column(Modifier.fillMaxWidth().card(Radius.lg)) {
        (listOf(-1 to regions.sumOf { it.second }) + regions).forEachIndexed { i, (r, n) ->
            if (i > 0) HorizontalDivider(color = t.hairline, modifier = Modifier.padding(start = Space.l))
            val on = selected == r
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.RadioButton, onClickLabel = "Show ${if (r < 0) "all regions" else d.regionNames[r]}") { onPick(r) }
                .padding(horizontal = Space.l, vertical = Space.s), verticalAlignment = Alignment.CenterVertically) {
                T(if (r < 0) "All regions" else d.regionNames[r], Type.bodyStrong, if (on) t.accentText else t.text, Modifier.weight(1f), maxLines = 1)
                T("%,d".format(n), Type.small, t.muted)
                Box(Modifier.width(32.dp), contentAlignment = Alignment.CenterEnd) {
                    if (on) Icon(Icons.Rounded.Check, "Selected", tint = t.accentText, modifier = Modifier.size(20.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RegionSheet(d: PlaylistData, regions: List<Pair<Int, Int>>, selected: Int, onPick: (Int) -> Unit, onDone: () -> Unit) {
    val t = LocalTokens.current
    ModalBottomSheet(onDone, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = t.sheet,
        shape = RoundedCornerShape(topStart = Radius.xl, topEnd = Radius.xl), dragHandle = if (com.reel.player.ui.Tv.on) null else ({ BottomSheetDefaults.DragHandle(color = t.faint) })) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.xl).padding(bottom = Space.xxl).navigationBarsPadding()) {
            T("Region", Type.title, modifier = Modifier.padding(bottom = Space.m))
            RegionRows(d, regions, selected) { onPick(it); onDone() }
        }
    }
}

@Composable
private fun CategoryTile(title: String, count: Int, icon: ImageVector, accent: Boolean = false, tab: String? = null, onClick: () -> Unit) {
    val t = LocalTokens.current
    val spotSrc = remember { MutableInteractionSource() }
    Spot(spotSrc) {
    val t = LocalTokens.current
    Column(Modifier.fillMaxWidth().height(112.dp).card(Radius.lg).clickable(interactionSource = spotSrc, indication = spot(), onClickLabel = "Open $title", onClick = onClick).padding(Space.m)) {
        Box(Modifier.size(32.dp).clip(RoundedCornerShape(Radius.sm)).background(if (accent) t.accentSoft else t.row), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = if (accent) t.accentText else t.muted, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.weight(1f))
        T(title, Type.bodyStrong, maxLines = 2)
        T(if (tab != null) "$tab · ${itemsLabel(count)}" else itemsLabel(count), Type.small, t.muted, maxLines = 1)
    }
    }
}

// ───────────────────────── Level 2: one category ─────────────────────────

private val DECADES = listOf(2020, 2010, 2000, 1990, 1980, 1)
private fun decadeLabel(d: Int) = if (d == 1) "Older" else "${d}s"

@Composable
fun PlaylistGroupScreen(id: String, kindOrd: Int, group0: Int, region0: Int) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val p = Playlists.byId(id)
    if (p == null) { LaunchedEffect(Unit) { Nav.back() }; return }
    val (data, failed) = rememberPlaylist(p)
    val kind = PlKind.entries[kindOrd]
    // TV logo-grid layout: the category rail switches category without leaving the screen
    var group by rememberSaveable { mutableIntStateOf(group0) }
    var region by rememberSaveable { mutableIntStateOf(region0) }
    var quality by rememberSaveable { mutableIntStateOf(-1) }
    var decade by rememberSaveable { mutableIntStateOf(-1) }
    var sort by rememberSaveable { mutableStateOf(PlSort.Playlist) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var filtersOpen by remember { mutableStateOf(false) }
    val grid = kind.name in Prefs.plGrid

    // Everything in this category, and which filter values exist in it.
    class Base(val items: IntArray, val regions: List<Pair<Int, Int>>, val qualities: List<PlQuality>, val decades: List<Int>)
    var base by remember { mutableStateOf<Base?>(null) }
    // Favourites / Continue watching follow changes (un-starring removes the item from the list)
    val libVersion = if (group <= GROUP_FAVS) PlLibrary.version else 0
    LaunchedEffect(data, libVersion, group) {
        val d = data ?: return@LaunchedEffect
        val started = if (group == GROUP_CONTINUE) PlLibrary.inProgress(id, kindOrd) else emptyList()
        val rank = started.withIndex().associate { it.value to it.index }
        base = withContext(Dispatchers.Default) {
            val out = IntArray(d.size); var n = 0
            val rc = IntArray(d.regionNames.size); val qs = BooleanArray(PlQuality.entries.size); val ds = HashSet<Int>()
            fun inGroup(i: Int) = when (group) {
                GROUP_ALL -> true
                GROUP_FAVS -> PlLibrary.isFav(id, kindOrd, d.title(i))
                GROUP_CONTINUE -> d.title(i) in rank
                else -> d.groupId(i) == group
            }
            val seen = HashSet<String>()
            for (i in 0 until d.size) if (d.kindId(i) == kindOrd && inGroup(i) && (group != GROUP_CONTINUE || seen.add(d.title(i)))) {
                out[n++] = i; rc[d.regionId(i)]++
                d.quality(i)?.let { qs[it.ordinal] = true }
                d.year(i).takeIf { it > 0 }?.let { ds += if (it < 1980) 1 else it / 10 * 10 }
            }
            var items = out.copyOf(n)
            if (group == GROUP_CONTINUE) items = items.sortedBy { rank[d.title(it)] ?: Int.MAX_VALUE }.toIntArray()
            Base(items, d.regionNames.indices.filter { d.regionNames[it].isNotEmpty() && rc[it] > 0 }.map { it to rc[it] }.sortedByDescending { it.second },
                PlQuality.entries.filter { qs[it.ordinal] }.reversed(), DECADES.filter { it in ds })
        }
    }

    class View(val items: IntArray, val shows: List<PlShow>?)
    var view by remember { mutableStateOf<View?>(null) }
    LaunchedEffect(base, region, quality, decade, sort, query) {
        val d = data ?: return@LaunchedEffect; val b = base ?: return@LaunchedEffect
        if (query.isNotBlank()) delay(150)
        val q = query.trim()
        view = withContext(Dispatchers.Default) {
            val out = IntArray(b.items.size); var n = 0
            for (i in b.items) {
                if (region >= 0 && d.regionId(i) != region) continue
                if (quality >= 0 && d.quality(i)?.ordinal != quality) continue
                if (decade >= 0) { val y = d.year(i); if (y == 0 || (if (decade == 1) y >= 1980 else y / 10 * 10 != decade)) continue }
                if (q.isNotEmpty() && !d.title(i).contains(q, ignoreCase = true)) continue
                out[n++] = i
            }
            var items = out.copyOf(n)
            val byTitle = compareBy<Int, String>(String.CASE_INSENSITIVE_ORDER) { d.title(it) }
            items = when (sort) {
                PlSort.Playlist -> items
                PlSort.AZ -> items.sortedWith(byTitle).toIntArray()
                PlSort.ZA -> items.sortedWith(byTitle.reversed()).toIntArray()
                PlSort.Newest -> items.sortedWith(compareByDescending<Int> { d.year(it) }.then(byTitle)).toIntArray()
            }
            val shows = if (kind == PlKind.Series && group != GROUP_CONTINUE) d.shows(items).let { s ->
                when (sort) { PlSort.AZ -> s.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }); PlSort.ZA -> s.sortedWith(compareByDescending(String.CASE_INSENSITIVE_ORDER) { it.name }); else -> s }
            } else null
            View(items, shows)
        }
    }

    val title = when (group) {
        GROUP_ALL -> "All ${kind.label}"
        GROUP_FAVS -> "Favourites"
        GROUP_CONTINUE -> "Continue watching"
        else -> data?.groupNames?.getOrNull(group)?.ifEmpty { "No category" } ?: "…"
    }
    val active = listOfNotNull(
        region.takeIf { it >= 0 }?.let { r -> (data?.regionNames?.getOrNull(r) ?: "") to { region = -1 } },
        quality.takeIf { it >= 0 }?.let { PlQuality.entries[it].label to { quality = -1 } },
        decade.takeIf { it >= 0 }?.let { decadeLabel(it) to { decade = -1 } },
        sort.takeIf { it != PlSort.Playlist }?.let { it.label to { sort = PlSort.Playlist } },
    )
    val cols = when {
        !grid -> GridCells.Fixed(1)
        kind == PlKind.Live -> GridCells.Adaptive(104.dp)
        else -> GridCells.Adaptive(112.dp)
    }
    // full screen: the preview lets go of the stream first (IPTV services often allow one connection)
    fun play(items: IntArray, i: Int) { val d = data ?: return; fullScreen(ctx, d, id, items, i) }
    var previewQueue by remember { mutableStateOf(IntArray(0)) }
    /** Tap: preview at the top (tap the same one again for full screen). With previews off in Settings: full screen. */
    fun tap(items: IntArray, i: Int) {
        val d = data ?: return; val idx = items[i]
        if (!Prefs.plPreview || (Preview.playlistId == id && Preview.key == idx)) { play(items, i); return }
        previewQueue = items
        Preview.play(ctx, id, idx, d.play(idx, id))
    }

    if (Tv.on && kind == PlKind.Live) {
        val v = view
        TvLiveBrowser(id, data, if (base == null) null else v?.items, title,
            sub = if (v == null) Playlists.progress ?: "Opening…" else itemsLabel(v.items.size) + (Epg.status?.let { " · $it" } ?: ""),
            group = group, onGroup = { group = it }, searching = searching,
            search = { SearchField(query, { query = it }, "Channel", Modifier.padding(bottom = Space.s)) }) {
            IconBtn(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, if (searching) "Close search" else "Search") {
                searching = !searching; if (!searching) query = ""
            }
            IconBtn(Icons.Rounded.Tune, if (active.isEmpty()) "Filters and sort" else "Filters and sort, ${active.size} on",
                tint = if (active.isEmpty()) t.text else t.accentText) { filtersOpen = true }
        }
    } else Column(Modifier.fillMaxSize()) {
        if (!Preview.full) run {
            val v = view
            val sub = when {
                v == null -> Playlists.progress ?: "Opening…"
                v.shows != null -> "${"%,d".format(v.shows.size)} shows · ${"%,d".format(v.items.size)} episodes"
                else -> itemsLabel(v.items.size)
            }
            ScreenHeader(title, sub, onBack = { Nav.back() }) {
                IconBtn(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, if (searching) "Close search" else "Search") {
                    searching = !searching; if (!searching) query = ""
                }
                IconBtn(Icons.Rounded.Tune, if (active.isEmpty()) "Filters and sort" else "Filters and sort, ${active.size} on",
                    tint = if (active.isEmpty()) t.text else t.accentText) { filtersOpen = true }
                IconBtn(if (grid) Icons.AutoMirrored.Rounded.ViewList else Icons.Rounded.GridView, if (grid) "Show as list" else "Show as grid") {
                    Prefs.putPlGrid(kind.name, !grid)
                }
                if (kind != PlKind.Series && (v?.items?.size ?: 0) > 0) IconBtn(Icons.Rounded.PlayArrow, "Play all", filled = true) { play(v!!.items, 0) }
            }
        }
        if (searching && !Preview.full) SearchField(query, { query = it }, if (kind == PlKind.Series) "Show or episode" else "Title", Modifier.padding(horizontal = Space.l).padding(bottom = Space.s))
        PreviewArea(id, data, if (Preview.full) Modifier.weight(1f) else Modifier) { val q = previewQueue; val at = q.indexOf(Preview.key); if (at >= 0) play(q, at) }

    LazyVerticalGrid(cols, Modifier.fillMaxWidth().then(if (Preview.full) Modifier.height(0.dp) else Modifier.weight(1f)),
        contentPadding = PaddingValues(start = Space.l, end = Space.l, bottom = Space.xxxl + 48.dp),
        horizontalArrangement = Arrangement.spacedBy(if (grid) Space.m else Space.s), verticalArrangement = Arrangement.spacedBy(if (grid) Space.l else Space.s)) {
        if (active.isNotEmpty()) full {
            FlowRow(Modifier.padding(vertical = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                active.forEach { (label, clear) -> Chip(label, true, icon = Icons.Rounded.Close, actionLabel = "Remove filter $label") { clear() } }
            }
        }
        if (loadingOrFailed(data, failed, view != null)) return@LazyVerticalGrid
        val d = data!!; val v = view!!
        val shows = v.shows
        when {
            (shows?.isEmpty() ?: v.items.isEmpty()) -> full {
                when {
                    group == GROUP_FAVS && query.isBlank() && active.isEmpty() -> EmptyState(Icons.Rounded.StarBorder, "No favourites yet",
                        "Press and hold a channel, movie or show, or tap the star on the preview, to keep it here.")
                    group == GROUP_CONTINUE && query.isBlank() && active.isEmpty() -> EmptyState(Icons.Rounded.History, "Nothing started yet",
                        "Movies and episodes you stop part-way through appear here, ready to pick up.")
                    else -> EmptyState(Icons.Rounded.FilterAltOff, "Nothing matches", if (active.isNotEmpty()) "Clear a filter above, or try another word." else "Try another word.")
                }
            }
            shows != null -> items(shows.size, key = { "s" + shows[it].name }) { i ->
                val s = shows[i]
                val open = { if (s.items.size == 1) tap(s.items, 0) else Nav.go(Route.PlaylistShow(id, group, s.name)) }
                val logo = if (s.logoItem >= 0) d.logo(s.logoItem) else ""
                val sub = if (s.items.size == 1) "1 episode" else "${s.seasons.size.let { n -> if (n > 1) "$n seasons · " else "" }}${s.items.size} episodes"
                val fav = run { PlLibrary.version; PlLibrary.isFav(id, kind.ordinal, s.name) }
                val star = { val on = PlLibrary.toggleFav(id, kind.ordinal, s.name); Toast.makeText(ctx, if (on) "Added to Favourites" else "Removed from Favourites", Toast.LENGTH_SHORT).show() }
                if (grid) PosterTile(s.name, logo, if (s.seasons.size > 1) "${s.seasons.size} seasons" else sub, null, kindIcon(kind), fav = fav, onLongClick = star, onClick = open)
                else MediaListRow(s.name, logo, sub, kindIcon(kind), fav, star, open)
            }
            else -> items(v.items.size, key = { "i" + v.items[it] }) { i ->
                val idx = v.items[i]
                val on = Preview.playlistId == id && Preview.key == idx
                val fav = isFav(id, d, idx)
                val spot = spotOf(id, d, idx)
                val prog = spot?.takeIf { it.partial }?.fraction ?: -1f
                val star = { toggleFav(ctx, id, d, idx) }
                when {
                    !grid -> EntryRow(d.entry(idx), selected = on, sub = nowLine(id, d, idx), progress = prog, fav = fav, onLongClick = star) { tap(v.items, i) }
                    kind == PlKind.Live -> LogoTile(tileTitle(d.title(idx)), d.logo(idx), d.quality(idx)?.label, on, nowLine(id, d, idx), fav, star) { tap(v.items, i) }
                    else -> PosterTile(tileTitle(d.title(idx)), d.logo(idx), d.year(idx).takeIf { it > 0 }?.toString(), d.quality(idx)?.label, kindIcon(kind), on,
                        fav = fav, progress = prog, watched = spot?.finished == true, onLongClick = star) { tap(v.items, i) }
                }
            }
        }
    }
    }

    val b = base
    if (filtersOpen && b != null && data != null) FilterSheet(
        kind, data, b.regions, b.qualities, b.decades,
        region, { region = it }, quality, { quality = it }, decade, { decade = it }, sort, { sort = it },
        onReset = { region = -1; quality = -1; decade = -1; sort = PlSort.Playlist },
    ) { filtersOpen = false }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun LogoTile(title: String, logo: String, badge: String?, selected: Boolean = false, now: String? = null, fav: Boolean = false,
    onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val t = LocalTokens.current
    val spotSrc = remember { MutableInteractionSource() }
    Spot(spotSrc) {
    val t = LocalTokens.current
    Column(Modifier.fillMaxWidth().combinedClickable(interactionSource = spotSrc, indication = spot(), onClickLabel = if (selected) "Play $title full screen" else "Preview $title", role = Role.Button, onClick = onClick,
        onLongClickLabel = if (fav) "Remove from Favourites" else "Add to Favourites", onLongClick = onLongClick)) {
        var ok by remember(logo) { mutableStateOf(false) }
        Box(Modifier.fillMaxWidth().aspectRatio(1f).card(Radius.md)
            .then(if (selected) Modifier.border(2.dp, t.accent, RoundedCornerShape(Radius.md)) else Modifier), contentAlignment = Alignment.Center) {
            if (!ok) Icon(Icons.Rounded.LiveTv, null, tint = t.muted, modifier = Modifier.size(28.dp))
            if (logo.isNotEmpty()) AsyncImage(logo, null, contentScale = ContentScale.Fit, onSuccess = { ok = true },
                modifier = Modifier.fillMaxSize().padding(Space.m))
            if (badge != null) Badge(badge, Modifier.align(Alignment.TopEnd).padding(Space.xs))
            if (fav) FavMark(Modifier.align(Alignment.TopStart).padding(Space.xs))
        }
        Spacer(Modifier.height(Space.xs))
        T(title, Type.caption, maxLines = 2)
        if (now != null) T(now, Type.caption, t.muted, maxLines = 1)
    }
    }
}

/** Small star in the corner of a favourite's tile. */
@Composable
private fun FavMark(modifier: Modifier) {
    val t = LocalTokens.current
    Box(modifier.size(24.dp).clip(RoundedCornerShape(Radius.sm)).background(t.sheet.copy(alpha = .85f)), contentAlignment = Alignment.Center) {
        Icon(Icons.Rounded.Star, "Favourite", tint = t.accentText, modifier = Modifier.size(16.dp))
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PosterTile(title: String, art: String, sub: String?, badge: String?, icon: ImageVector, selected: Boolean = false,
    fav: Boolean = false, progress: Float = -1f, watched: Boolean = false, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val t = LocalTokens.current
    val spotSrc = remember { MutableInteractionSource() }
    Spot(spotSrc) {
    val t = LocalTokens.current
    Column(Modifier.fillMaxWidth().combinedClickable(interactionSource = spotSrc, indication = spot(), onClickLabel = "Open $title", role = Role.Button, onClick = onClick,
        onLongClickLabel = if (fav) "Remove from Favourites" else "Add to Favourites", onLongClick = onLongClick)) {
        var ok by remember(art) { mutableStateOf(false) }
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(Radius.md))
            .background(Brush.linearGradient(listOf(t.accent.copy(.20f), t.glowB.copy(.5f), t.row)))
            .border(if (selected) 2.dp else 1.dp, if (selected) t.accent else t.hairline, RoundedCornerShape(Radius.md)), contentAlignment = Alignment.Center) {
            if (!ok) Icon(icon, null, tint = t.muted, modifier = Modifier.size(28.dp))
            if (art.isNotEmpty()) AsyncImage(art, null, contentScale = ContentScale.Crop, onSuccess = { ok = true }, modifier = Modifier.fillMaxSize())
            if (badge != null) Badge(badge, Modifier.align(Alignment.TopEnd).padding(Space.xs))
            if (fav) FavMark(Modifier.align(Alignment.TopStart).padding(Space.xs))
            if (watched) Box(Modifier.align(Alignment.BottomEnd).padding(Space.xs).size(24.dp).clip(RoundedCornerShape(Radius.sm)).background(t.sheet.copy(alpha = .85f)),
                contentAlignment = Alignment.Center) { Icon(Icons.Rounded.Check, "Watched", tint = t.accentText, modifier = Modifier.size(16.dp)) }
            if (progress >= 0f) ProgressLine(progress, Modifier.align(Alignment.BottomCenter).padding(horizontal = Space.s, vertical = Space.s))
        }
        Spacer(Modifier.height(Space.xs))
        T(title, Type.caption, maxLines = 2)
        if (sub != null) T(sub, Type.caption, t.muted, maxLines = 1)
    }
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun MediaListRow(title: String, art: String, sub: String, icon: ImageVector, fav: Boolean = false, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val t = LocalTokens.current
    val spotSrc = remember { MutableInteractionSource() }
    Spot(spotSrc) {
    val t = LocalTokens.current
    Row(Modifier.fillMaxWidth().card(Radius.md).combinedClickable(interactionSource = spotSrc, indication = spot(), onClickLabel = "Open $title", onClick = onClick,
        onLongClickLabel = if (fav) "Remove from Favourites" else "Add to Favourites", onLongClick = onLongClick).padding(Space.m),
        verticalAlignment = Alignment.CenterVertically) {
        var ok by remember(art) { mutableStateOf(false) }
        Box(Modifier.size(width = 40.dp, height = 56.dp).clip(RoundedCornerShape(Radius.sm)).background(t.row), contentAlignment = Alignment.Center) {
            if (!ok) Icon(icon, null, tint = t.muted, modifier = Modifier.size(20.dp))
            if (art.isNotEmpty()) AsyncImage(art, null, contentScale = ContentScale.Crop, onSuccess = { ok = true }, modifier = Modifier.fillMaxSize())
        }
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (fav) { Icon(Icons.Rounded.Star, "Favourite", tint = t.accentText, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(Space.xs)) }
                T(title, Type.bodyStrong, maxLines = 2)
            }
            T(sub, Type.small, t.muted, maxLines = 1)
        }
        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = t.muted)
    }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun FilterSheet(
    kind: PlKind, d: PlaylistData, regions: List<Pair<Int, Int>>, qualities: List<PlQuality>, decades: List<Int>,
    region: Int, setRegion: (Int) -> Unit, quality: Int, setQuality: (Int) -> Unit, decade: Int, setDecade: (Int) -> Unit,
    sort: PlSort, setSort: (PlSort) -> Unit, onReset: () -> Unit, onDone: () -> Unit,
) {
    val t = LocalTokens.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDone, sheetState = state, containerColor = t.sheet, shape = RoundedCornerShape(topStart = Radius.xl, topEnd = Radius.xl),
        dragHandle = if (com.reel.player.ui.Tv.on) null else ({ BottomSheetDefaults.DragHandle(color = t.faint) })) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(horizontal = Space.xl).padding(bottom = Space.m),
            verticalArrangement = Arrangement.spacedBy(Space.xs)) {
            T("Filters and sort", Type.title, modifier = Modifier.padding(bottom = Space.s))

            SectionLabel("Sort")
            val sorts = if (kind == PlKind.Movie && decades.isNotEmpty()) PlSort.entries else PlSort.entries - PlSort.Newest
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                sorts.forEach { s -> Chip(s.label, sort == s) { setSort(s) } }
            }

            if (regions.size > 1) {
                SectionLabel("Region")
                var all by remember { mutableStateOf(false) }
                val shown = if (all || regions.size <= 6) regions else regions.take(5).let { top -> if (region >= 0 && top.none { it.first == region }) top + regions.first { it.first == region } else top }
                RegionRows(d, shown, region) { setRegion(it) }
                if (shown.size < regions.size) T("Show all ${regions.size} regions", Type.bodyStrong, t.accentText,
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.md)).clickable(role = Role.Button) { all = true }.padding(Space.m))
            }
            if (qualities.isNotEmpty()) {
                SectionLabel("Quality")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    Chip("Any", quality < 0) { setQuality(-1) }
                    qualities.forEach { q -> Chip(q.label, quality == q.ordinal) { setQuality(q.ordinal) } }
                }
            }
            if (decades.isNotEmpty()) {
                SectionLabel("Year")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    Chip("Any", decade < 0) { setDecade(-1) }
                    decades.forEach { y -> Chip(decadeLabel(y), decade == y) { setDecade(y) } }
                }
            }
        }
        // Reset / Done stay in view however long the region list gets.
        Row(Modifier.fillMaxWidth().padding(horizontal = Space.xl).padding(top = Space.s, bottom = Space.xxl).navigationBarsPadding(),
            horizontalArrangement = Arrangement.spacedBy(Space.m)) {
            SecondaryButton("Reset", Modifier.weight(1f), icon = Icons.Rounded.RestartAlt) { onReset() }
            PrimaryButton("Done", Modifier.weight(1f)) { onDone() }
        }
    }
}

// ───────────────────────── Level 3: one show ─────────────────────────

@Composable
fun PlaylistShowScreen(id: String, group: Int, show: String) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val p = Playlists.byId(id)
    if (p == null) { LaunchedEffect(Unit) { Nav.back() }; return }
    val (data, failed) = rememberPlaylist(p)
    var found by remember { mutableStateOf<PlShow?>(null) }
    var searched by remember { mutableStateOf(false) }
    LaunchedEffect(data) {
        val d = data ?: return@LaunchedEffect
        searched = false
        found = withContext(Dispatchers.Default) {
            val out = IntArray(d.size); var n = 0
            for (i in 0 until d.size) if (d.kindId(i) == PlKind.Series.ordinal && (group < 0 || d.groupId(i) == group)) out[n++] = i
            d.shows(out.copyOf(n)).firstOrNull { it.name == show }
        }
        searched = true
    }
    var season by rememberSaveable { mutableIntStateOf(-1) }
    val s = found
    val seasons = s?.seasons.orEmpty()
    val sel = if (season in seasons) season else seasons.firstOrNull() ?: 0
    val eps = remember(s, sel) { s?.let { sh -> sh.items.indices.filter { sh.season[it] == sel || seasons.size <= 1 } }.orEmpty() }
    val queue = remember(s, eps) { s?.let { sh -> IntArray(eps.size) { sh.items[eps[it]] } } ?: IntArray(0) }

    fun full(k: Int) { val d = data ?: return; fullScreen(ctx, d, id, queue, k) }
    // Show details from the provider (Xtream-style services): poster, plot, cast, episode titles.
    var series by remember { mutableStateOf<Xtream.Series?>(null) }
    LaunchedEffect(s) { val sh = s ?: return@LaunchedEffect; val d = data ?: return@LaunchedEffect; series = Xtream.series(id, show, d.url(sh.items[0])) }
    PlLibrary.version
    val fav = PlLibrary.isFav(id, PlKind.Series.ordinal, show)
    // "Continue": the first episode of this season that isn't finished (a started one resumes at its spot)
    val resumeAt = data?.let { d -> queue.indexOfFirst { PlLibrary.spot(id, d.title(it))?.finished != true } } ?: -1
    val anyWatched = data?.let { d -> queue.any { PlLibrary.spot(id, d.title(it)) != null } } == true
    Column(Modifier.fillMaxSize()) {
        if (!Preview.full) ScreenHeader(show, s?.let { "${seasons.size.let { n -> if (n > 1) "$n seasons · " else "" }}${it.items.size} episodes" } ?: "Opening…", onBack = { Nav.back() }) {
            IconBtn(if (fav) Icons.Rounded.Star else Icons.Rounded.StarBorder, if (fav) "Remove from Favourites" else "Add to Favourites", tint = if (fav) t.accentText else t.text) {
                val on = PlLibrary.toggleFav(id, PlKind.Series.ordinal, show)
                Toast.makeText(ctx, if (on) "Added to Favourites" else "Removed from Favourites", Toast.LENGTH_SHORT).show()
            }
            if (queue.isNotEmpty()) IconBtn(Icons.Rounded.PlayArrow, if (anyWatched) "Continue watching" else "Play season", filled = true) { full(resumeAt.coerceAtLeast(0)) }
        }
        PreviewArea(id, data, if (Preview.full) Modifier.weight(1f) else Modifier) { val at = queue.indexOf(Preview.key); if (at >= 0) full(at) }
    LazyVerticalGrid(GridCells.Fixed(1), Modifier.fillMaxWidth().then(if (Preview.full) Modifier.height(0.dp) else Modifier.weight(1f)),
        contentPadding = PaddingValues(start = Space.l, end = Space.l, bottom = Space.xxxl + 48.dp), verticalArrangement = Arrangement.spacedBy(Space.s)) {
        if (searched && s == null && data != null) {
            full { EmptyState(Icons.Rounded.SearchOff, "Show not found", "The playlist may have changed. Go back and open it again.") }
            return@LazyVerticalGrid
        }
        if (loadingOrFailed(data, failed, s != null)) return@LazyVerticalGrid
        val d = data!!; val sh = s!!
        series?.info?.takeIf { !it.empty }?.let { info -> full { DetailsBlock(info, info.poster.ifEmpty { if (sh.logoItem >= 0) d.logo(sh.logoItem) else "" }) } }
        if (seasons.size > 1) full {
            FlowRow(Modifier.padding(vertical = Space.xs), horizontalArrangement = Arrangement.spacedBy(Space.s), verticalArrangement = Arrangement.spacedBy(Space.s)) {
                seasons.forEach { n -> Chip(if (n == 0) "Other" else "Season $n", sel == n) { season = n } }
            }
        }
        items(eps.size, key = { sh.items[eps[it]] }) { k ->
            val j = eps[k]; val idx = sh.items[j]
            val on = Preview.playlistId == id && Preview.key == idx
            val ep = series?.let { Xtream.cachedEpisode(d.url(idx)) }
            val spot = spotOf(id, d, idx)
            val spotSrc = remember { MutableInteractionSource() }
            Spot(spotSrc) {
            val t = LocalTokens.current
            Row(Modifier.fillMaxWidth().card(Radius.md)
                .then(if (on) Modifier.background(t.accentSoft, RoundedCornerShape(Radius.md)).border(1.5.dp, t.accent, RoundedCornerShape(Radius.md)) else Modifier)
                .clickable(interactionSource = spotSrc, indication = com.reel.player.ui.spot(), onClickLabel = if (on) "Play ${d.title(idx)} full screen" else "Play ${d.title(idx)}") {
                    if (!Prefs.plPreview || on) full(k) else Preview.play(ctx, id, idx, d.play(idx, id))
                }
                .padding(Space.m), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(Radius.sm)).background(t.accentSoft), contentAlignment = Alignment.Center) {
                    if (spot?.finished == true) Icon(Icons.Rounded.Check, "Watched", tint = t.accentText, modifier = Modifier.size(20.dp))
                    else T(if (sh.episode[j] > 0) sh.episode[j].toString() else "•", Type.bodyStrong, t.accentText)
                }
                Spacer(Modifier.width(Space.m))
                Column(Modifier.weight(1f)) {
                    val epTitle = ep?.title?.takeIf { it.isNotBlank() && !it.equals(d.title(idx), true) }
                    T(epTitle ?: if (sh.episode[j] > 0) "Episode ${sh.episode[j]}" else d.title(idx), Type.bodyStrong, maxLines = 2)
                    val meta = listOfNotNull(if (sh.episode[j] > 0 && epTitle != null) "Episode ${sh.episode[j]}" else null, ep?.runtime?.ifEmpty { null }).joinToString(" · ")
                    T(ep?.plot?.ifEmpty { null } ?: meta.ifEmpty { d.title(idx) }, Type.small, t.muted, maxLines = 2)
                    if (spot?.partial == true) { Spacer(Modifier.height(Space.xs)); ProgressLine(spot.fraction) }
                }
                if (on) Icon(Icons.Rounded.Fullscreen, null, tint = t.accentText) else Icon(Icons.Rounded.PlayArrow, null, tint = t.muted)
            }
            }
        }
    }
    }
}
