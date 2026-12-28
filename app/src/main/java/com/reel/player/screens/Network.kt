package com.reel.player.screens

import android.net.Uri
import androidx.compose.foundation.background
import android.widget.Toast
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import com.reel.player.Nav
import com.reel.player.Route
import com.reel.player.data.*
import com.reel.player.net.Discovery
import com.reel.player.net.NetBrowser
import com.reel.player.net.NetEntry
import com.reel.player.net.WebDav
import com.reel.player.net.plainName
import com.reel.player.playQueue
import com.reel.player.player.Engine
import com.reel.player.player.PlayItem
import com.reel.player.tabBarClearance
import com.reel.player.ui.*
import kotlinx.coroutines.delay

@Composable
fun NetworkScreen() {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    var editing by remember { mutableStateOf<Server?>(null) }
    var adding by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<Server?>(null) }
    var url by rememberSaveable { mutableStateOf("") }
    var query by rememberSaveable { mutableStateOf("") }
    var searching by rememberSaveable { mutableStateOf(false) }
    DisposableEffect(Unit) { Discovery.start(ctx); onDispose { Discovery.stop() } }
    KeepServersFresh()
    val servers = Servers.list.toList()
    val videos = rememberNetItems(servers, query)
    val grid = rememberLazyGridState()
    LaunchedEffect(searching) { if (searching) grid.animateScrollToItem(0) }
    val clear = WindowInsets.statusBars.getTop(LocalDensity.current) // so the heading stops below the clock
    LaunchedEffect(Nav.toServerVideos) {
        if (!Nav.toServerVideos) return@LaunchedEffect
        delay(500) // first the new entry under Saved, then down to its videos
        grid.animateScrollToItem(HEAD_ITEMS, -clear); Nav.toServerVideos = false
    }

    // the servers' videos come last, below everything that was already on this tab
    LibraryGrid(videos, if (servers.isEmpty()) LibLayout.Grid else netLayout(tab = true), tabBarClearance(), grid, byDate = false) {
        fun item(content: @Composable () -> Unit) = item(span = { GridItemSpan(maxLineSpan) }) { content() }
        item {
            Column {
                ScreenHeader("Network", "SMB · NFS · WebDAV · DLNA") {
                    if (servers.isNotEmpty()) IconBtn(if (searching) Icons.Rounded.Close else Icons.Rounded.Search, if (searching) "Close search" else "Search your servers") {
                        searching = !searching; if (!searching) query = "" }
                    IconBtn(Icons.Rounded.Add, "Add a server", filled = true) { adding = true }
                }
                if (searching) SearchField(query, { query = it }, "Video or folder name", Modifier.padding(bottom = Space.s))
            }
        }

        if (query.isBlank()) {
        item { SectionLabel("Saved") }
        if (Servers.list.isEmpty()) item {
            Column(Modifier.fillMaxWidth().card(Radius.lg).padding(Space.l)) {
                T("No saved servers yet", Type.heading)
                Spacer(Modifier.height(Space.xs))
                T("Add your NAS or PC share once, with its login, and it's one tap from here. Logins are encrypted with the phone's keystore.", Type.small, t.muted)
                Spacer(Modifier.height(Space.m))
                PrimaryButton("Add a server", icon = Icons.Rounded.Add) { adding = true }
            }
        } else item {
            Group {
                Servers.list.forEachIndexed { i, s ->
                    if (i > 0) GroupDivider()
                    ServerRow(s, onEdit = { editing = s }) { Nav.go(Route.Browse(s.rootUri(), s.name, s.id)) }
                }
            }
        }

        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SectionLabel("On this network", Modifier.weight(1f))
                if (Discovery.found.isEmpty()) CircularProgressIndicator(Modifier.size(16.dp).padding(top = Space.s), strokeWidth = 2.dp, color = t.muted)
            }
        }
        item {
            Group {
                if (Discovery.found.isEmpty()) RowItem(Icons.Rounded.Radar, "Looking for shares and media servers…",
                    "SMB computers and DLNA servers (Plex, Jellyfin, Kodi, Windows Media) show up here. Not seeing yours? Add it with +.")
                Discovery.found.forEachIndexed { i, e ->
                    if (i > 0) GroupDivider()
                    val proto = Discovery.protoOf(e.uri)
                    SaveMenu(e, null, onDraft = { draft = it }) { hold ->
                        RowItem(protoIcon(proto), e.name, "${proto?.label ?: Uri.parse(e.uri).scheme?.uppercase()} · ${Uri.parse(e.uri).host ?: ""}",
                            trailing = { Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = t.faint) },
                            onLongClick = hold, onLongClickLabel = "Save this server") {
                            Nav.go(Route.Browse(e.uri, e.name, null))
                        }
                    }
                }
            }
        }

        item { SectionLabel("Stream") }
        item {
            Column(Modifier.fillMaxWidth().card(Radius.lg).padding(Space.l)) {
                Field("Network address", url, { url = it.trim() }, placeholder = "https://…/movie.mkv · rtsp://… · .m3u8", keyboard = KeyboardType.Uri)
                Spacer(Modifier.height(Space.m))
                PrimaryButton("Play stream", icon = Icons.Rounded.PlayArrow, enabled = url.contains("://"), modifier = Modifier.fillMaxWidth()) {
                    playQueue(ctx, listOf(PlayItem(url, Uri.parse(url).lastPathSegment ?: url)), 0)
                }
            }
        }
        }
        if (servers.isNotEmpty()) netVideos(servers, videos, query, tab = true)
    }

    if (adding || editing != null || draft != null) ServerSheet(editing, draft) { adding = false; editing = null; draft = null }
}

/** Rows on the Network tab above "Videos on your servers": header, Saved, On this network, Stream (label and card each). */
private const val HEAD_ITEMS = 7

/**
 * Long press on a computer or folder: "Add to saved servers", or its videos when it already is one. A folder is saved at once with
 * the login it was opened with ([from]); a whole computer, or a login that wasn't to be saved, goes through the form ([onDraft]).
 */
@Composable
private fun SaveMenu(e: NetEntry, from: Server?, onDraft: (Server) -> Unit, row: @Composable (onLongClick: (() -> Unit)?) -> Unit) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    var open by remember { mutableStateOf(false) }
    val can = e.dir && remember(e.uri) { Servers.fromFolder(e.uri, e.name, null) != null }
    Box {
        row(if (can) ({ open = true }) else null)
        DropdownMenu(open, { open = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.md),
            border = androidx.compose.foundation.BorderStroke(1.dp, t.hairline), offset = DpOffset(Space.l, 0.dp)) {
            val saved = Servers.at(e.uri)
            if (saved != null) MenuItem({ T("Show its videos") }, leadingIcon = { Icon(Icons.Rounded.VideoLibrary, null, tint = LocalTokens.current.muted) }, onClick = {
                open = false; Prefs.putNetVideos(true); Nav.go(Route.Browse(saved.rootUri(), saved.name, saved.id)) })
            else MenuItem({ T("Add to saved servers") }, leadingIcon = { Icon(Icons.Rounded.BookmarkAdd, null, tint = LocalTokens.current.muted) }, onClick = {
                open = false
                val typed = Engine.typed?.takeIf { from?.user.isNullOrEmpty() && it.owns(e.uri) }
                val s = Servers.fromFolder(e.uri, e.name, typed ?: from) ?: return@MenuItem
                if (typed != null || s.path.isEmpty()) onDraft(s)
                else {
                    Servers.upsert(s); NetLibrary.open(s, 0); Prefs.putNetVideos(true)
                    Toast.makeText(ctx, "${s.name} saved. Looking for its videos…", Toast.LENGTH_SHORT).show()
                    Nav.serverVideos()
                }
            })
        }
    }
}

@Composable
private fun ServerRow(s: Server, onEdit: () -> Unit, onOpen: () -> Unit) {
    val t = LocalTokens.current
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    Box {
        RowItem(protoIcon(s.proto), s.name,
            listOfNotNull(s.proto.label, s.host + (if (s.path.isNotBlank() && s.proto != Proto.DLNA) "/" + plainName(s.path.trim('/')) else ""), s.user.ifEmpty { "guest" },
                NetLibrary.of(s.id).videos.size.takeIf { it > 0 }?.let { "%,d video%s".format(it, if (it == 1) "" else "s") }).joinToString(" · "),
            trailing = { IconBtn(Icons.Rounded.MoreVert, "Server options", tint = t.muted) { menu = true } },
            onLongClick = { menu = true }, onLongClickLabel = "Server options", onClick = onOpen)
        DropdownMenu(menu, { menu = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.md),
            border = androidx.compose.foundation.BorderStroke(1.dp, t.hairline), modifier = Modifier.align(Alignment.CenterEnd)) {
            MenuItem({ T("Edit") }, leadingIcon = { Icon(Icons.Rounded.Edit, null, tint = LocalTokens.current.muted) }, onClick = { menu = false; onEdit() })
            MenuItem({ T("Remove", color = LocalTokens.current.bad) }, leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = LocalTokens.current.bad) }, onClick = { menu = false; confirm = true })
        }
    }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.xl),
        title = { T("Remove ${s.name}?", Type.title) },
        text = { T("Its saved login and the list of its videos are deleted from this phone. Files on the server are not touched.", Type.small, t.muted) },
        confirmButton = { DialogButton({ Servers.remove(s.id); confirm = false }) { T("Remove", Type.bodyStrong, LocalTokens.current.bad) } },
        dismissButton = { DialogButton({ confirm = false }) { T("Cancel", Type.bodyStrong, LocalTokens.current.muted) } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ServerSheet(existing: Server?, draft: Server? = null, onDone: () -> Unit) {
    val t = LocalTokens.current
    val from = existing ?: draft // a draft fills in the form for a server that isn't saved yet
    val shownPath = remember { plainName(from?.path ?: "") }
    var proto by remember { mutableStateOf(from?.proto?.takeIf { it != Proto.DLNA } ?: Proto.SMB) }
    var name by remember { mutableStateOf(from?.name ?: "") }
    var host by remember { mutableStateOf(from?.host ?: "") }
    var path by remember { mutableStateOf(shownPath) }
    var port by remember { mutableStateOf(from?.port?.takeIf { it > 0 }?.toString() ?: "") }
    var user by remember { mutableStateOf(from?.user ?: "") }
    var pass by remember { mutableStateOf(from?.password ?: "") }
    var domain by remember { mutableStateOf(from?.domain ?: "") }
    var https by remember { mutableStateOf(from?.https ?: true) }
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDone, sheetState = state, containerColor = t.sheet, shape = RoundedCornerShape(topStart = Radius.xl, topEnd = Radius.xl),
        dragHandle = if (com.reel.player.ui.Tv.on) null else ({ BottomSheetDefaults.DragHandle(color = t.faint) })) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.xl).padding(bottom = Space.xxl).imePadding(),
            verticalArrangement = Arrangement.spacedBy(Space.m)) {
            T(if (existing == null) "Add a server" else "Edit server", Type.title)
            Segmented(listOf(Proto.SMB, Proto.NFS, Proto.WEBDAV), proto, { it.label }) { proto = it }
            T(proto.blurb, Type.small, t.muted)
            Field("Address", host, { host = it.trim() }, placeholder = "192.168.1.20 or nas.local", keyboard = KeyboardType.Uri)
            Field(when (proto) { Proto.SMB -> "Share and folder (optional)"; Proto.NFS -> "Export path"; else -> "Path (optional)" }, path, { path = it.trim() },
                placeholder = when (proto) { Proto.SMB -> "Media/Movies"; Proto.NFS -> "/volume1/media"; else -> "/dav/videos" },
                helper = if (proto == Proto.SMB) "The share's name, without the computer's name. Leave empty to see everything it shares." else null)
            if (proto != Proto.NFS) {
                Field("User name", user, { user = it }, placeholder = "Leave empty for guest")
                Field("Password", pass, { pass = it }, password = true, helper = "Saved encrypted with the phone's keystore.")
            }
            if (proto == Proto.SMB) Field("Domain / workgroup (optional)", domain, { domain = it.trim() }, placeholder = "WORKGROUP")
            if (proto == Proto.WEBDAV) Segmented(listOf(true, false), https, { if (it) "https" else "http" }) { https = it }
            Field("Port (optional)", port, { port = it.filter(Char::isDigit) }, keyboard = KeyboardType.Number, placeholder = when (proto) { Proto.SMB -> "445"; Proto.NFS -> "2049"; else -> if (https) "443" else "80" })
            Field("Name on this list", name, { name = it }, placeholder = host.ifEmpty { "My NAS" })
            Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                SecondaryButton("Cancel", Modifier.weight(1f)) { onDone() }
                PrimaryButton("Save", Modifier.weight(1f), enabled = host.isNotBlank() && (proto != Proto.NFS || path.isNotBlank())) {
                    val s = (existing ?: Server(proto = proto, name = "", host = "")).copy(
                        proto = proto, name = name.ifBlank { host.replace('\\', '/').substringAfter("//").trim('/').substringBefore('/') }, host = host, path = if (path == shownPath) from?.path ?: "" else path, port = port.toIntOrNull() ?: 0,
                        user = if (proto == Proto.NFS) "" else user.trim(), domain = domain, https = https,
                        sealedPassword = if (proto == Proto.NFS) "" else SecretBox.seal(pass)).let { n ->
                        n.tidied(Discovery.found.filter { Uri.parse(it.uri).host.equals(n.host, true) }.map { it.name }) }
                    Servers.upsert(s); onDone()
                    if (existing == null) Prefs.putNetVideos(true) // a new server opens on its videos
                    Nav.go(Route.Browse(s.rootUri(), s.name, s.id))
                }
            }
        }
    }
}

@Composable
fun BrowseScreen(uri: String, title: String, serverId: String?) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val server = Servers.byId(serverId) ?: Servers.forUri(uri)
    // a saved server opens on all its videos; its folders are one tap away
    val root = server != null && uri.trimEnd('/').equals(server.rootUri().trimEnd('/'), true)
    if (root && Prefs.netVideos) { ServerVideosScreen(server!!); return }
    var entries by remember(uri) { mutableStateOf<List<NetEntry>?>(null) }
    var error by remember(uri) { mutableStateOf<String?>(null) }
    var attempt by remember { mutableIntStateOf(0) }
    var editLogin by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf<Server?>(null) }
    val webdav = server?.proto == Proto.WEBDAV || (uri.startsWith("http") && server == null)

    LaunchedEffect(uri, attempt) {
        entries = null; error = null
        val r = if (webdav) WebDav.list(uri, server) else NetBrowser.list(ctx, uri, server)
        r.onSuccess { entries = it }.onFailure { error = it.message ?: "Couldn't open this folder." }
    }

    val playable = entries.orEmpty().filter { it.kind == NetEntry.Kind.Video || it.kind == NetEntry.Kind.Audio }
    fun play(e: NetEntry) = playQueue(ctx, playable.map { PlayItem(it.uri, it.name, server?.id) }, playable.indexOf(e).coerceAtLeast(0))

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.l, end = Space.l, bottom = Space.xxxl + 48.dp),
        verticalArrangement = Arrangement.spacedBy(Space.s)) {
        item {
            val u = Uri.parse(uri)
            ScreenHeader(com.reel.player.net.plainName(title), listOfNotNull(u.host, (u.path ?: "").trim('/').takeIf { it.isNotEmpty() }).joinToString("/"), onBack = { Nav.back() }) {
                IconBtn(Icons.Rounded.Refresh, "Reload", tint = t.muted) { attempt++ }
                if (playable.isNotEmpty()) IconBtn(Icons.Rounded.PlayArrow, "Play all", filled = true) { play(playable.first()) }
            }
        }
        if (root) item { ServerViewSwitch() }
        when {
            error != null -> item {
                EmptyState(Icons.Rounded.CloudOff, "Couldn't open this folder", error!!) {
                    Row(horizontalArrangement = Arrangement.spacedBy(Space.m)) {
                        SecondaryButton("Try again", icon = Icons.Rounded.Refresh) { attempt++ }
                        if (server != null) PrimaryButton("Edit login", icon = Icons.Rounded.Key) { editLogin = true }
                    }
                }
            }
            entries == null -> item {
                Column(Modifier.fillMaxWidth().padding(top = Space.xxxl), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = t.accent, strokeWidth = 3.dp)
                    Spacer(Modifier.height(Space.m)); T("Opening…", Type.small, t.muted)
                }
            }
            entries!!.isEmpty() -> item { EmptyState(Icons.Rounded.FolderOff, "Empty folder", "Nothing Reel can play is in here.") }
            else -> items(entries!!.filter { it.kind != NetEntry.Kind.Other && it.kind != NetEntry.Kind.Subtitle }, key = { it.uri }) { e ->
                val w = History.get(e.uri)
                SaveMenu(e, server, onDraft = { draft = it }) { hold ->
                Row(Modifier.fillMaxWidth().card(Radius.md).combinedClickable(onClickLabel = if (e.dir) "Open ${e.name}" else "Play ${e.name}",
                    onLongClick = hold, onLongClickLabel = "Save this folder") {
                    if (e.dir) Nav.go(Route.Browse(e.uri, e.name, server?.id)) else play(e)
                }.padding(Space.m), verticalAlignment = Alignment.CenterVertically) {
                    val icon = when (e.kind) {
                        NetEntry.Kind.Folder -> Icons.Rounded.Folder
                        NetEntry.Kind.Video -> Icons.Rounded.Movie
                        NetEntry.Kind.Audio -> Icons.Rounded.MusicNote
                        else -> Icons.Rounded.Dns
                    }
                    if (e.kind == NetEntry.Kind.Video) Box(Modifier.width(96.dp).aspectRatio(16 / 9f).clip(RoundedCornerShape(Radius.sm))) {
                        Thumb(Uri.parse(e.uri).takeIf { com.reel.player.net.NetThumbs.handles(it) }, icon, Modifier.fillMaxSize(), cycle = false)
                        if (w != null && w.progress > .02f) ProgressLine(w.progress, Modifier.align(Alignment.BottomStart))
                    }
                    else Box(Modifier.size(40.dp).clip(RoundedCornerShape(Radius.sm)).background(if (e.dir) t.accentSoft else t.row), contentAlignment = Alignment.Center) {
                        Icon(icon, null, tint = if (e.dir) t.accentText else t.muted, modifier = Modifier.size(22.dp))
                    }
                    Spacer(Modifier.width(Space.m))
                    Column(Modifier.weight(1f)) {
                        T(e.name, Type.bodyStrong, maxLines = 2)
                        val meta = listOfNotNull(
                            if (!e.dir) MediaKinds.ext(e.name).uppercase().ifEmpty { null } else null,
                            Fmt.size(e.size).ifEmpty { null },
                            w?.takeIf { it.progress > .02f }?.let { if (it.finished) "Watched" else "${Fmt.time(it.position)} of ${Fmt.time(it.length)}" },
                        )
                        if (meta.isNotEmpty()) T(meta.joinToString(" · "), Type.small, t.muted, maxLines = 1)
                    }
                    if (e.dir) Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = t.faint)
                }
                }
            }
        }
    }
    if (editLogin && server != null) ServerSheet(server) { editLogin = false; attempt++ }
    draft?.let { ServerSheet(null, it) { draft = null } }
}
