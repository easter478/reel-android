package com.reel.player.screens

import com.reel.player.Nav

import com.reel.player.Route

import com.reel.player.data.Playlists

import android.widget.Toast

import android.Manifest
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ViewList
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.reel.player.data.*
import com.reel.player.hasMediaPermission
import com.reel.player.net.Discovery
import com.reel.player.playQueue
import com.reel.player.player.PlayItem
import com.reel.player.tabBarClearance
import com.reel.player.ui.*
import kotlinx.coroutines.launch


fun LocalItem.toPlay() = PlayItem(playUri, name, serverId)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HomeScreen() {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var granted by remember { mutableStateOf(hasMediaPermission(ctx)) }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    var openMenu by remember { mutableStateOf(false) }
    var streamDialog by remember { mutableStateOf(false) }

    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        granted = hasMediaPermission(ctx)
        if (granted) scope.launch { LocalLibrary.refresh(ctx) }
    }
    val openFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        uris.forEach { runCatching { ctx.contentResolver.takePersistableUriPermission(it, android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION) } }
        playQueue(ctx, uris.map { PlayItem(it.toString(), displayName(ctx, it)) }, 0)
    }
    LaunchedEffect(granted) { if (granted) LocalLibrary.refresh(ctx) }

    val all = LocalLibrary.videos
    val list = remember(all, query, Prefs.librarySort) {
        LocalLibrary.sorted(all, Prefs.librarySort).filter { query.isBlank() || it.name.contains(query, true) || (it.artist?.contains(query, true) == true) }
    }
    val cont = History.continueWatching()
    val layout = Prefs.libraryLayout

    val gridState = rememberLazyGridState()
    // the search box sits at the top of the list: jump there so it shows even when scrolled down
    LaunchedEffect(searching) { if (searching) gridState.animateScrollToItem(0) }
    LibraryGrid(list, layout, tabBarClearance(), gridState) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                ScreenHeader("Reel IPTV") {
                    IconBtn(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, if (searching) "Close search" else "Search") { searching = !searching; if (!searching) query = "" }
                    Box {
                        IconBtn(Icons.Rounded.Add, "Open", filled = true) { openMenu = true }
                        DropdownMenu(openMenu, { openMenu = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.md),
                            border = androidx.compose.foundation.BorderStroke(1.dp, t.hairline)) {
                            MenuItem({ T("Open files…") }, leadingIcon = { Icon(Icons.Rounded.FileOpen, null, tint = LocalTokens.current.muted) },
                                onClick = { openMenu = false; openFile.launch(arrayOf("video/*", "audio/*", "application/octet-stream", "application/x-matroska")) })
                            MenuItem({ T("Open network stream…") }, leadingIcon = { Icon(Icons.Rounded.Link, null, tint = LocalTokens.current.muted) },
                                onClick = { openMenu = false; streamDialog = true })
                        }
                    }
                }
                if (searching) SearchField(query, { query = it }, "Video name", Modifier.padding(bottom = Space.s))
            }
        }

        if (!granted) item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.fillMaxWidth().card(Radius.lg).padding(Space.l)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.VideoLibrary, null, tint = t.accentText); Spacer(Modifier.width(Space.m))
                    T("See the videos on this phone", Type.heading)
                }
                Spacer(Modifier.height(Space.s))
                T("Reel only reads them to list and play. Network shares and files you open work without this.", Type.small, t.muted)
                Spacer(Modifier.height(Space.m))
                PrimaryButton("Allow access", icon = Icons.Rounded.LockOpen) {
                    perm.launch(if (Build.VERSION.SDK_INT >= 33) arrayOf(Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.POST_NOTIFICATIONS)
                    else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE))
                }
            }
        }

        if (cont.isNotEmpty() && query.isBlank()) item(span = { GridItemSpan(maxLineSpan) }) {
            Column {
                SectionLabel("Continue watching")
                LazyRow(horizontalArrangement = Arrangement.spacedBy(Space.m), contentPadding = PaddingValues(end = Space.l)) {
                    items(cont, key = { it.uri }) { w -> ContinueCard(w) }
                }
            }
        }

        item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.padding(top = Space.m)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    T("Videos", Type.heading, modifier = Modifier.padding(start = Space.xs))
                    Spacer(Modifier.width(Space.s))
                    T("%,d".format(LocalLibrary.videos.size), Type.small, t.muted, Modifier.weight(1f))
                    SortButton()
                    LayoutButton()
                }
            }
        }

        if (granted && LocalLibrary.loaded && list.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            EmptyState(Icons.Rounded.Movie,
                if (query.isNotBlank()) "Nothing matches" else "No videos yet",
                if (query.isNotBlank()) "Try another word." else "Copy files to the phone, or play straight from a network share in the Network tab.")
        }
    }

    if (streamDialog) StreamDialog { streamDialog = false }
}

fun displayName(ctx: android.content.Context, uri: Uri): String = runCatching {
    ctx.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
}.getOrNull() ?: uri.lastPathSegment?.substringAfterLast('/') ?: "Video"

@Composable
private fun SortButton() {
    val t = LocalTokens.current
    var open by remember { mutableStateOf(false) }
    Box {
        IconBtn(Icons.Rounded.Sort, "Sort: ${Prefs.librarySort.label}", tint = t.muted) { open = true }
        DropdownMenu(open, { open = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.md),
            border = androidx.compose.foundation.BorderStroke(1.dp, t.hairline)) {
            LibSort.entries.forEach { s ->
                MenuItem({ T(s.label, color = if (s == Prefs.librarySort) LocalTokens.current.accentText else LocalTokens.current.text) },
                    trailingIcon = { if (s == Prefs.librarySort) Icon(Icons.Rounded.Check, null, tint = LocalTokens.current.accentText) },
                    onClick = { Prefs.putLibrarySort(s); open = false })
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ContinueCard(w: Watched) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    var menu by remember { mutableStateOf(false) }
    val local = w.uri.startsWith("file://") || w.uri.startsWith("content://")
    val picture = local || (Servers.forUri(w.uri) != null)
    Box {
        Column(Modifier.width(220.dp).card(Radius.md).combinedClickable(onClick = { playQueue(ctx, listOf(PlayItem(w.uri, w.title, w.serverId)), 0) },
            onLongClick = { menu = true }, onClickLabel = "Resume ${w.title}")) {
            Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f)) {
                Thumb(if (picture && !w.audioOnly) Uri.parse(w.uri) else null, null, Modifier.fillMaxSize())
                val where = if (w.audioOnly) "Music" else if (local) null else Discovery.protoOf(w.uri)?.label ?: Uri.parse(w.uri).scheme?.uppercase()
                where?.let { Badge(it, Modifier.align(Alignment.TopStart).padding(6.dp)) }
                Box(Modifier.align(Alignment.Center).size(44.dp).clip(CircleShape).background(Cinema.pill), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.PlayArrow, null, tint = Cinema.icon)
                }
                Badge("${Fmt.time(w.length - w.position)} left", Modifier.align(Alignment.BottomEnd).padding(6.dp))
                ProgressLine(w.progress, Modifier.align(Alignment.BottomStart))
            }
            Column(Modifier.padding(Space.m)) {
                T(w.title, Type.bodyStrong, maxLines = 1)
                T(Fmt.ago(w.lastPlayed), Type.small, t.muted, maxLines = 1)
            }
        }
        DropdownMenu(menu, { menu = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.md),
            border = androidx.compose.foundation.BorderStroke(1.dp, t.hairline)) {
            MenuItem({ T("Play from the start") }, leadingIcon = { Icon(Icons.Rounded.Replay, null, tint = LocalTokens.current.muted) }, onClick = {
                menu = false; History.record(w.copy(position = 0)); playQueue(ctx, listOf(PlayItem(w.uri, w.title, w.serverId)), 0)
            })
            MenuItem({ T("Remove from this row") }, leadingIcon = { Icon(Icons.Rounded.RemoveCircleOutline, null, tint = LocalTokens.current.muted) },
                onClick = { menu = false; History.remove(w.uri) })
        }
    }
}

@Composable
fun VideoCard(v: LocalItem, onClick: () -> Unit) {
    val t = LocalTokens.current
    val w = History.get(v.playUri)
    Column(Modifier.fillMaxWidth().card(Radius.md).combinedClickableCompat(onClick, "Play ${v.title}")) {
        Box(Modifier.fillMaxWidth().aspectRatio(16 / 9f)) {
            Thumb(v.uri, Icons.Rounded.Movie, Modifier.fillMaxSize())
            if (v.duration > 0) Badge(Fmt.time(v.duration), Modifier.align(Alignment.BottomEnd).padding(6.dp))
            Fmt.res(v.width, v.height).takeIf { it.isNotEmpty() }?.let { Badge(it, Modifier.align(Alignment.TopStart).padding(6.dp)) }
            if (w != null && w.progress > 0.02f) ProgressLine(w.progress, Modifier.align(Alignment.BottomStart))
        }
        Column(Modifier.padding(horizontal = Space.m, vertical = Space.s)) {
            T(v.title, Type.bodyStrong, maxLines = 2)
            T(listOf(Fmt.size(v.size), v.folder).filter { it.isNotEmpty() }.joinToString(" · "), Type.small, t.muted, maxLines = 1)
        }
    }
}

@Composable
fun MediaRow(v: LocalItem, onClick: () -> Unit) {
    val t = LocalTokens.current
    val w = History.get(v.playUri)
    Row(Modifier.fillMaxWidth().card(Radius.md).combinedClickableCompat(onClick, "Play ${v.title}").padding(Space.s), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(if (v.audio) 52.dp else 112.dp).aspectRatio(if (v.audio) 1f else 16 / 9f).clip(RoundedCornerShape(Radius.sm))) {
            Thumb(if (v.audio) null else v.uri, if (v.audio) Icons.Rounded.MusicNote else Icons.Rounded.Movie, Modifier.fillMaxSize())
            if (w != null && w.progress > 0.02f && !v.audio) ProgressLine(w.progress, Modifier.align(Alignment.BottomStart))
        }
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            T(v.title, Type.bodyStrong, maxLines = 2)
            T(listOfNotNull(v.artist, Fmt.time(v.duration).takeIf { v.duration > 0 }, MediaKinds.ext(v.name).uppercase(), Fmt.size(v.size).takeIf { it.isNotEmpty() })
                .joinToString(" · "), Type.small, t.muted, maxLines = 1)
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Modifier.combinedClickableCompat(onClick: () -> Unit, label: String) = this.combinedClickable(onClickLabel = label, onClick = onClick)

@Composable
fun StreamDialog(onDismiss: () -> Unit) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val ok = url.contains("://")
    AlertDialog(
        onDismissRequest = onDismiss, containerColor = t.sheet, shape = RoundedCornerShape(Radius.xl),
        icon = { Icon(Icons.Rounded.Link, null, tint = t.accentText) },
        title = { T("Open network stream", Type.title) },
        text = {
            Field("Address", url, { url = it.trim() }, placeholder = "https://… · rtsp://… · smb://…", keyboard = KeyboardType.Uri,
                helper = "Works with http(s), HLS (.m3u8), DASH, RTSP, RTMP, UDP/RTP, SMB and NFS links. M3U playlist links are saved under Playlists.")
        },
        confirmButton = { DialogButton({
            if (!ok || busy) return@DialogButton
            if (isM3uLink(url)) {
                // A playlist link: save it under Playlists and open it there.
                busy = true
                scope.launch {
                    Playlists.addUrl(url, "").onSuccess { p -> onDismiss(); Nav.tab = Nav.TAB_PLAYLISTS; Nav.go(Route.Playlist(p.id)) }
                        .onFailure { busy = false; Toast.makeText(ctx, it.message ?: "Couldn't add this playlist.", Toast.LENGTH_LONG).show() }
                }
            } else { onDismiss(); playQueue(ctx, listOf(PlayItem(url, Uri.parse(url).lastPathSegment ?: url)), 0) }
        }, enabled = ok && !busy) {
            T(if (busy) "Adding…" else if (isM3uLink(url)) "Add playlist" else "Play", Type.bodyStrong, if (ok && !busy) LocalTokens.current.accentText else LocalTokens.current.faint) } },
        dismissButton = { DialogButton(onDismiss) { T("Cancel", Type.bodyStrong, LocalTokens.current.muted) } },
    )
}

/** An M3U playlist link (not an HLS .m3u8 stream): .m3u files and IPTV "get.php?...type=m3u" links. */
fun isM3uLink(url: String): Boolean {
    val u = Uri.parse(url); val path = (u.path ?: "").lowercase(); val q = (u.query ?: "").lowercase()
    return path.endsWith(".m3u") || path.endsWith("get.php") || q.contains("type=m3u")
}
