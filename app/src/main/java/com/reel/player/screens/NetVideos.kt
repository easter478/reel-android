package com.reel.player.screens

import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.reel.player.Nav
import com.reel.player.data.*
import com.reel.player.playQueue
import com.reel.player.ui.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/*
 * Videos on network servers, shown the way Home shows the phone's own: all of them in one place with a picture each,
 * sorting, search and the same layouts. NetLibrary finds them, NetThumbs takes the pictures.
 */

private const val MINUTE = 60_000L
/** The Network tab looks again after half a day, opening a server after ten minutes. */
private const val TAB_AGE = 12 * 60 * MINUTE
private const val SERVER_AGE = 10 * MINUTE

private fun NetVideo.toItem(s: Server) = LocalItem(uri = Uri.parse(uri), name = name, path = null, duration = duration, size = size, added = 0,
    width = width, height = height, folder = folder.ifEmpty { s.name }, folderPath = path, audio = false, serverId = s.id)

private fun build(lists: List<Pair<Server, List<NetVideo>>>, query: String, sort: NetSort): List<LocalItem> {
    val all = lists.flatMap { (s, l) -> l.map { s to it } }
        .filter { (_, v) -> query.isBlank() || v.name.contains(query, true) || v.path.contains(query, true) }
        .distinctBy { it.second.uri } // one computer can be saved twice
    val sorted = when (sort) {
        NetSort.Name -> all.sortedBy { it.second.name.lowercase() }
        NetSort.Folder -> all.sortedWith(compareBy({ it.first.name.lowercase() }, { it.second.path.lowercase() }, { it.second.name.lowercase() }))
        NetSort.Found -> all.sortedWith(compareByDescending<Pair<Server, NetVideo>> { it.second.seen }.thenBy { it.second.name.lowercase() })
    }
    return sorted.map { (s, v) -> v.toItem(s) }
}

/** The videos of [servers], filtered and sorted off the main thread (a NAS can hold tens of thousands). */
@Composable
fun rememberNetItems(servers: List<Server>, query: String): List<LocalItem> {
    val lists = servers.map { it to NetLibrary.of(it.id).videos }
    val sort = Prefs.netSort
    val first = remember { if (lists.sumOf { it.second.size } < 2000) build(lists, query, sort) else emptyList() }
    val items by produceState(first, lists, query, sort) { value = withContext(Dispatchers.Default) { build(lists, query, sort) } }
    return items
}

/** A saved server's page: every video on it, or its folders. */
@Composable
fun ServerVideosScreen(s: Server) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var editLogin by remember { mutableStateOf(false) }
    LaunchedEffect(s) { NetLibrary.open(s, SERVER_AGE) }
    val st = NetLibrary.of(s.id)
    val list = rememberNetItems(listOf(s), query)
    val grid = rememberLazyGridState()
    LaunchedEffect(searching) { if (searching) grid.animateScrollToItem(0) }

    LibraryGrid(list, Prefs.netLayout, Space.xxxl + 48.dp, grid, byDate = false) {
        item(key = "head", span = { GridItemSpan(maxLineSpan) }) {
            Column {
                ScreenHeader(s.name, "${s.proto.label} · ${s.host}", onBack = { Nav.back() }) {
                    if (st.videos.isNotEmpty()) IconBtn(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, if (searching) "Close search" else "Search", tint = t.muted) {
                        searching = !searching; if (!searching) query = "" }
                    if (!st.scanning) IconBtn(Icons.Rounded.Refresh, "Look for videos again", tint = t.muted) { Thumbs.retry(); NetLibrary.scan(s) }
                    if (list.isNotEmpty()) IconBtn(Icons.Rounded.PlayArrow, "Play all", filled = true) { playQueue(ctx, list.map { it.toPlay() }, 0) }
                }
                ServerViewSwitch()
                if (searching) SearchField(query, { query = it }, "Video or folder name", Modifier.padding(top = Space.s))
            }
        }
        netVideos(listOf(s), list, query, onEdit = { editLogin = true })
    }
    if (editLogin) ServerSheet(s) { editLogin = false; Servers.byId(s.id)?.let { NetLibrary.open(it, 0) } }
}

/** Videos or Folders, at the top of a saved server. */
@Composable
fun ServerViewSwitch() = Segmented(listOf(true, false), Prefs.netVideos, { if (it) "Videos" else "Folders" }) { Prefs.putNetVideos(it) }

/** Looks through the saved servers whenever the Network tab is open and they haven't been for a while. */
@Composable
fun KeepServersFresh() {
    val servers = Servers.list.toList()
    LaunchedEffect(servers) { servers.forEach { NetLibrary.open(it, TAB_AGE) } }
}

/** The "Videos" heading with its sort and layout buttons, how the search is going, and what to say when there are none. */
fun LazyGridScope.netVideos(servers: List<Server>, list: List<LocalItem>, query: String, tab: Boolean = false, onEdit: ((Server) -> Unit)? = null) {
    item(key = "videos", span = { GridItemSpan(maxLineSpan) }) {
        val t = LocalTokens.current
        val states = servers.map { it to NetLibrary.of(it.id) }
        Column(Modifier.padding(top = Space.m)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                T(if (tab) "Videos on your servers" else "Videos", Type.heading, modifier = Modifier.padding(start = Space.xs))
                Spacer(Modifier.width(Space.s))
                T("%,d".format(list.size), Type.small, t.muted, Modifier.weight(1f))
                NetSortButton()
                LayoutButton(net = true, tab = tab)
            }
            states.forEach { (s, st) -> ScanStatus(s, st) }
        }
    }
    val states = servers.map { NetLibrary.of(it.id) }
    if (list.isEmpty() && query.isNotBlank()) item(key = "none", span = { GridItemSpan(maxLineSpan) }) { EmptyState(Icons.Rounded.Search, "Nothing matches", "Try another word.") }
    else if (list.isEmpty() && states.none { it.scanning } && states.all { it.checked > 0 || it.error != null }) item(key = "none", span = { GridItemSpan(maxLineSpan) }) {
        val failed = states.any { it.error != null }
        val s = servers.first()
        EmptyState(if (failed) Icons.Rounded.CloudOff else Icons.Rounded.Movie, if (failed) "No videos to show" else "No videos found",
            if (failed) "Reel couldn't look through ${if (servers.size == 1) s.name else "your servers"}." else "Reel looks in the saved address, its folders and their subfolders. If your videos are deeper, open Folders, long-press the folder they're in and add it to your saved servers.",
            action = if (servers.size == 1) ({
                Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                    SecondaryButton("Try again", icon = Icons.Rounded.Refresh) { NetLibrary.scan(s) }
                    if (onEdit != null) PrimaryButton("Edit server", icon = Icons.Rounded.Edit) { onEdit(s) }
                }
            }) else null)
    }
}

/** One quiet line per server: searching (with a Stop), something went wrong (with Try again), or a limit that was hit. */
@Composable
private fun ScanStatus(s: Server, st: NetLibrary.State) {
    val t = LocalTokens.current
    when {
        st.scanning -> Row(Modifier.fillMaxWidth().padding(start = Space.xs), verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp, color = t.accent)
            Spacer(Modifier.width(Space.s))
            T("Looking for videos on ${s.name}…", Type.small, t.muted, Modifier.weight(1f), maxLines = 1)
            DialogButton({ NetLibrary.stop(s.id) }) { T("Stop", Type.small, LocalTokens.current.accentText) }
        }
        st.error != null -> Row(Modifier.fillMaxWidth().padding(start = Space.xs), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.CloudOff, null, tint = t.muted, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(Space.s))
            T(st.error + if (st.videos.isNotEmpty() && st.checked > 0) " Showing what was found ${Fmt.ago(st.checked).lowercase()}." else "", Type.small, t.muted, Modifier.weight(1f), maxLines = 3)
            DialogButton({ Thumbs.retry(); NetLibrary.scan(s) }) { T("Try again", Type.small, LocalTokens.current.accentText) }
        }
        st.capped -> T("${s.name} is very large, so only part of it is listed. To see the rest, open Folders, long-press a folder and add it to your saved servers.", Type.small, t.muted, Modifier.padding(start = Space.xs), maxLines = 3)
    }
}

@Composable
private fun NetSortButton() {
    val t = LocalTokens.current
    var open by remember { mutableStateOf(false) }
    Box {
        IconBtn(Icons.Rounded.Sort, "Sort: ${Prefs.netSort.label}", tint = t.muted) { open = true }
        DropdownMenu(open, { open = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.md), border = BorderStroke(1.dp, t.hairline)) {
            NetSort.entries.forEach { o ->
                MenuItem({ T(o.label, color = if (o == Prefs.netSort) LocalTokens.current.accentText else LocalTokens.current.text) },
                    trailingIcon = { if (o == Prefs.netSort) Icon(Icons.Rounded.Check, null, tint = LocalTokens.current.accentText) },
                    onClick = { Prefs.putNetSort(o); open = false })
            }
        }
    }
}
