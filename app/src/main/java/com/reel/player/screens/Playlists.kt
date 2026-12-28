package com.reel.player.screens

import androidx.compose.foundation.interaction.MutableInteractionSource
import android.net.Uri
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Login
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.reel.player.Nav
import com.reel.player.Route
import com.reel.player.data.*
import com.reel.player.playQueue
import com.reel.player.player.PlayItem
import com.reel.player.tabBarClearance
import com.reel.player.ui.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.Job

/** The three ways to add a playlist, in the order of the switch at the top of the sheet. */
enum class AddMode(val label: String) { Link("Link"), Login("IPTV login"), File("File") }

fun M3uEntry.toPlay() = PlayItem(url, title, opts = opts, keepHistory = false)

@Composable
fun PlaylistsScreen() {
    val t = LocalTokens.current
    var adding by remember { mutableStateOf<AddMode?>(null) }
    var phone by remember { mutableStateOf(false) }

    // Lists saved before 1.2.1 have no breakdown yet: read them one by one in the background to fill it in.
    val missing = Playlists.list.filter { it.stats == null }.map { it.id }
    LaunchedEffect(missing) { missing.forEach { id -> Playlists.byId(id)?.let { Playlists.data(it) } } }

    LazyVerticalGrid(GridCells.Adaptive(160.dp), Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.l, end = Space.l, bottom = tabBarClearance()),
        horizontalArrangement = Arrangement.spacedBy(Space.m), verticalArrangement = Arrangement.spacedBy(Space.m)) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            ScreenHeader("Playlists", "IPTV logins, M3U links and files") {
                IconBtn(Icons.Rounded.PhonelinkRing, "Add from your phone") { phone = true }
                IconBtn(Icons.Rounded.Add, "Add a playlist", filled = true) { adding = AddMode.Link }
            }
        }
        if (Playlists.list.isEmpty()) item(span = { GridItemSpan(maxLineSpan) }) {
            Column(Modifier.fillMaxWidth().card(Radius.lg).padding(Space.l)) {
                T("No playlists yet", Type.heading)
                Spacer(Modifier.height(Space.xs))
                T("Sign in with the server, user name and password from your IPTV provider, or add an M3U link or an .m3u file. Reel keeps a copy, so it opens straight away next time. Logins and links are saved encrypted.",
                    Type.small, t.muted)
                Spacer(Modifier.height(Space.m))
                Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    PrimaryButton("IPTV login", Modifier.fillMaxWidth(), icon = Icons.Rounded.Key) { adding = AddMode.Login }
                    SecondaryButton("Add a link", Modifier.fillMaxWidth(), icon = Icons.Rounded.Link) { adding = AddMode.Link }
                    SecondaryButton("Choose a file", Modifier.fillMaxWidth(), icon = Icons.Rounded.FileOpen) { adding = AddMode.File }
                    // easiest on a TV: type the link or pick the file on a phone
                    SecondaryButton("Add from your phone", Modifier.fillMaxWidth(), icon = Icons.Rounded.PhonelinkRing) { phone = true }
                }
            }
        } else {
            item(span = { GridItemSpan(maxLineSpan) }) { SectionLabel("Saved · ${Playlists.list.size}") }
            items(Playlists.list, key = { it.id }) { p -> PlaylistCard(p) { Nav.go(Route.Playlist(p.id)) } }
        }
    }
    adding?.let { AddPlaylistSheet(it) { adding = null } }
    if (phone) com.reel.player.remote.PhoneRemoteDialog { phone = false }
}

@Composable
private fun PlaylistCard(p: SavedPlaylist, onOpen: () -> Unit) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var checking by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val reading = Playlists.readingId == p.id
    var backingUp by remember { mutableStateOf(false) }
    val saving = Playlists.backup?.takeIf { it.first == p.id }?.second
    fun told(r: Result<String>) = r.onSuccess { Toast.makeText(ctx, "Saved $it", Toast.LENGTH_LONG).show() }
        .onFailure { Toast.makeText(ctx, "The backup didn't work: ${it.message ?: "couldn't write the file."}", Toast.LENGTH_LONG).show() }
    val pickPlace = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/x-mpegurl")) { u -> if (u != null) Playlists.startBackup(p, u) { told(it) } }
    // Android 9 (older Fire TV) asks before an app may write to Downloads
    val mayWrite = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) Playlists.startBackup(p, null) { told(it) } else Toast.makeText(ctx, "Reel needs that permission to write to Downloads.", Toast.LENGTH_LONG).show()
    }
    fun toDownloads() { if (android.os.Build.VERSION.SDK_INT >= 29) Playlists.startBackup(p, null) { told(it) } else mayWrite.launch(android.Manifest.permission.WRITE_EXTERNAL_STORAGE) }
    val spotSrc = remember { MutableInteractionSource() }
    Spot(spotSrc) {
    val t = LocalTokens.current
    Box(Modifier.fillMaxWidth().aspectRatio(1f).card(Radius.lg).clickable(interactionSource = spotSrc, indication = spot(), onClickLabel = "Open ${p.name}", role = androidx.compose.ui.semantics.Role.Button, onClick = onOpen)) {
        Column(Modifier.fillMaxSize().padding(Space.m)) {
            Row(verticalAlignment = Alignment.Top) {
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(Radius.md))
                    .background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(t.accent, t.accent.copy(alpha = .55f)))),
                    contentAlignment = Alignment.Center) {
                    Icon(if (p.isUrl) Icons.Rounded.LiveTv else Icons.AutoMirrored.Rounded.PlaylistPlay, null, tint = t.onAccent, modifier = Modifier.size(22.dp))
                }
                Spacer(Modifier.weight(1f))
                if (busy || reading || saving != null) Box(Modifier.size(44.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = t.accent)
                } else IconBtn(Icons.Rounded.MoreVert, "Options for ${p.name}", tint = t.muted) { menu = true }
            }
            Spacer(Modifier.weight(1f))
            T(p.name, Type.bodyStrong, maxLines = 1)
            T(if (saving != null) saving else if (busy || reading) Playlists.progress ?: "Updating…" else "${Fmt.compact(p.count)} items · ${Fmt.ago(p.updated).lowercase()}", Type.small, t.muted, maxLines = 1)
            Spacer(Modifier.height(Space.xs))
            val st = p.stats
            if (st == null) T(if (reading) "Counting what's inside…" else "Open once to see what's inside", Type.caption, t.muted, maxLines = 2)
            else {
                val cells = listOfNotNull(
                    Triple(Icons.Rounded.LiveTv, st.live, "TV channels"), Triple(Icons.Rounded.Movie, st.movies, "movies"),
                    Triple(Icons.Rounded.VideoLibrary, st.shows, "TV shows"),
                    if (Prefs.plAdult && st.adult > 0) Triple(Icons.Rounded.Explicit, st.adult, "adult items") else null,
                ).filter { it.second > 0 }
                cells.forEach { (icon, n, what) ->
                    Row(Modifier.padding(top = 3.dp).semantics(mergeDescendants = true) { contentDescription = "${"%,d".format(n)} $what" },
                        verticalAlignment = Alignment.CenterVertically) {
                        Icon(icon, null, tint = t.accentText, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(Space.s))
                        T(Fmt.compact(n), Type.caption, t.text, maxLines = 1)
                        T(" $what", Type.caption, t.muted, maxLines = 1)
                    }
                }
            }
        }
        DropdownMenu(menu, { menu = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.md),
            border = androidx.compose.foundation.BorderStroke(1.dp, t.hairline), modifier = Modifier.align(Alignment.TopEnd)) {
            if (p.isUrl) MenuItem({ T("Update from the link") }, leadingIcon = { Icon(Icons.Rounded.Refresh, null, tint = LocalTokens.current.muted) }, onClick = {
                menu = false; busy = true
                scope.launch {
                    Playlists.refresh(p).onFailure { Toast.makeText(ctx, it.message ?: "Couldn't update the playlist.", Toast.LENGTH_LONG).show() }
                    busy = false
                }
            })
            MenuItem({ T("Back up M3U file") }, leadingIcon = { Icon(Icons.Rounded.SaveAlt, null, tint = LocalTokens.current.muted) }, onClick = { menu = false; backingUp = true })
            MenuItem({ T("Check validity") }, leadingIcon = { Icon(Icons.Rounded.FactCheck, null, tint = LocalTokens.current.muted) }, onClick = { menu = false; checking = true })
            MenuItem({ T("Rename") }, leadingIcon = { Icon(Icons.Rounded.Edit, null, tint = LocalTokens.current.muted) }, onClick = { menu = false; renaming = true })
            MenuItem({ T("Remove", color = LocalTokens.current.bad) }, leadingIcon = { Icon(Icons.Rounded.Delete, null, tint = LocalTokens.current.bad) }, onClick = { menu = false; confirm = true })
        }
    }
    }
    if (backingUp) AlertDialog(
        onDismissRequest = { backingUp = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.xl),
        icon = { Icon(Icons.Rounded.SaveAlt, null, tint = t.accentText) },
        title = { T("Back up ${p.name}?", Type.title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                T(listOfNotNull("${"%,d".format(p.count)} items", Fmt.size(Playlists.backupSize(p)).ifEmpty { null }?.let { "about $it" }).joinToString(", ") +
                    (if (Tv.on) ". It's saved in Downloads, in the Reel folder." else ". You choose where the .m3u file goes."), Type.small, t.text)
                T("IPTV links usually have your login in them, so keep the file private. To bring it back, add it with + › File.", Type.small, t.muted)
            }
        },
        confirmButton = { DialogButton({
            backingUp = false
            if (Tv.on) toDownloads() else runCatching { pickPlace.launch(Playlists.backupName(p)) }.onFailure { toDownloads() }
        }) { T(if (Tv.on) "Save" else "Choose place", Type.bodyStrong, LocalTokens.current.accentText) } },
        dismissButton = { DialogButton({ backingUp = false }) { T("Cancel", Type.bodyStrong, LocalTokens.current.muted) } },
    )
    if (checking) ValidityDialog(listOf(p)) { checking = false }
    if (confirm) AlertDialog(
        onDismissRequest = { confirm = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.xl),
        title = { T("Remove ${p.name}?", Type.title) },
        text = { T("Reel's copy and the saved link are deleted from this phone. The original file or link is not touched.", Type.small, t.muted) },
        confirmButton = { DialogButton({ Playlists.remove(p.id); confirm = false }) { T("Remove", Type.bodyStrong, LocalTokens.current.bad) } },
        dismissButton = { DialogButton({ confirm = false }) { T("Cancel", Type.bodyStrong, LocalTokens.current.muted) } },
    )
    if (renaming) {
        var name by remember { mutableStateOf(p.name) }
        AlertDialog(
            onDismissRequest = { renaming = false }, containerColor = t.sheet, shape = RoundedCornerShape(Radius.xl),
            title = { T("Rename playlist", Type.title) },
            text = { Field("Name", name, { name = it }) },
            confirmButton = { DialogButton({ Playlists.rename(p.id, name.trim()); renaming = false }) { T("Save", Type.bodyStrong, LocalTokens.current.accentText) } },
            dismissButton = { DialogButton({ renaming = false }) { T("Cancel", Type.bodyStrong, LocalTokens.current.muted) } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AddPlaylistSheet(start: AddMode, onDone: () -> Unit) {
    val t = LocalTokens.current
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var mode by remember { mutableStateOf(start) }
    var url by remember { mutableStateOf("") }
    var server by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var pass by remember { mutableStateOf("") }
    var checking by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }

    fun finish(r: Result<SavedPlaylist>) {
        busy = false; job = null; checking = false
        r.onSuccess { onDone(); Nav.go(Route.Playlist(it.id)); Playlists.note?.let { n -> Toast.makeText(ctx, n, Toast.LENGTH_LONG).show() } }.onFailure { error = it.message ?: "Couldn't add this playlist." }
    }
    fun stop() { job?.cancel(); job = null; busy = false; checking = false }
    fun close() { stop(); onDone() }
    val loginReady = server.isNotBlank() && user.isNotBlank() && pass.isNotBlank()
    fun signIn() {
        if (busy || !loginReady) return
        busy = true; checking = true; error = null
        job = scope.launch {
            val link = IptvLogin.signIn(server, user, pass)
            checking = false
            finish(link.fold({ Playlists.addUrl(it, name.trim()) }, { Result.failure(it) }))
        }
    }
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true; error = null
        val n = name.ifBlank { displayName(ctx, uri).substringBeforeLast('.') }
        job = scope.launch { finish(Playlists.addFile(uri, n)) }
    }

    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet({ close() }, sheetState = state, containerColor = t.sheet, shape = RoundedCornerShape(topStart = Radius.xl, topEnd = Radius.xl),
        dragHandle = if (com.reel.player.ui.Tv.on) null else ({ BottomSheetDefaults.DragHandle(color = t.faint) })) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = Space.xl).padding(bottom = Space.xxl).imePadding(),
            verticalArrangement = Arrangement.spacedBy(Space.m)) {
            T("Add a playlist", Type.title)
            Segmented(AddMode.entries, mode, { it.label }) { if (!busy) { mode = it; error = null } }
            if (mode == AddMode.Login) {
                Field("Server", server, { v ->
                    error = null
                    // a whole IPTV link pasted here: take the login out of it
                    val c = Xtream.creds(v.trim())
                    if (c != null) { server = c.base; user = c.user; pass = c.pass } else server = v.trim()
                }, placeholder = "http://example.com:8080", keyboard = KeyboardType.Uri, ime = ImeAction.Next)
                Field("User name", user, { user = it; error = null }, ime = ImeAction.Next)
                Field("Password", pass, { pass = it; error = null }, password = true, ime = ImeAction.Done, onDone = { signIn() },
                    helper = "Your IPTV provider gives you these three. They're saved encrypted on this device.")
            } else if (mode == AddMode.Link) {
                Field("Playlist link", url, { url = it.trim(); error = null }, placeholder = "http://…/playlist.m3u", keyboard = KeyboardType.Uri,
                    helper = "M3U and M3U8 links, including IPTV lists (get.php?…type=m3u_plus). Saved encrypted on this device.")
            } else {
                T("Pick an .m3u or .m3u8 file. Reel keeps its own copy, so the playlist stays even if the file is moved.", Type.small, t.muted)
            }
            Field("Name (optional)", name, { name = it }, placeholder = when (mode) { AddMode.Link -> "Taken from the link"; AddMode.Login -> "Taken from the server"; AddMode.File -> "Taken from the file name" })
            error?.let { T(it, Type.small, t.bad) }
            if (busy) {
                // a running clock, so a provider that takes a minute or two to send a huge list doesn't look stuck
                var secs by remember { mutableIntStateOf(0) }
                LaunchedEffect(Unit) { while (true) { delay(1000); secs++ } }
                Column(verticalArrangement = Arrangement.spacedBy(Space.s)) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().clip(RoundedCornerShape(Radius.pill)), color = t.accent, trackColor = t.row)
                    Row {
                        T(if (checking) "Checking the login…" else Playlists.progress ?: "Starting…", Type.small, t.text, Modifier.weight(1f), maxLines = 1)
                        T("%d:%02d".format(secs / 60, secs % 60), Type.small, t.muted)
                    }
                    if (secs >= 15) T("Some providers need a minute or two to send a big list. Keep Reel open until it's done.", Type.small, t.muted)
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Space.m), verticalAlignment = Alignment.CenterVertically) {
                SecondaryButton(if (busy) "Stop" else "Cancel", Modifier.weight(1f)) { if (busy) stop() else close() }
                if (busy) Box(Modifier.weight(1f).height(48.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.5.dp, color = t.accent)
                } else if (mode == AddMode.Login) PrimaryButton("Sign in", Modifier.weight(1f), icon = Icons.AutoMirrored.Rounded.Login, enabled = loginReady) { signIn() }
                else if (mode == AddMode.Link) PrimaryButton("Add", Modifier.weight(1f), icon = Icons.Rounded.Download, enabled = url.contains("://")) {
                    busy = true; error = null
                    job = scope.launch { finish(Playlists.addUrl(url, name.trim())) }
                } else PrimaryButton("Choose file", Modifier.weight(1f), icon = Icons.Rounded.FileOpen) { pick.launch(arrayOf("*/*")) }
            }
        }
    }
}

/** A playlist item as the player needs it: playlist, kind and TV guide key go along for resume, up next and the guide. */
internal fun PlaylistData.play(i: Int, playlist: String, startMs: Long = -1, lengthHint: Long = 0): PlayItem {
    val e = entry(i); val k = kindId(i)
    return PlayItem(e.url, e.title, opts = e.opts, keepHistory = false, playlist = playlist, kind = k,
        epg = if (k == PlKind.Live.ordinal) Epg.key(this, i) else "", logo = e.logo, startMs = startMs, lengthHint = lengthHint)
}

/**
 * The play queue for a playlist view: items are built only when the player asks for them. [startAt] = (queue
 * position, ms) continues one item from where the preview was.
 */
internal class PlaylistQueue(private val d: PlaylistData, private val idx: IntArray, private val playlist: String,
    private val startAt: Triple<Int, Long, Long>? = null) : AbstractList<PlayItem>() {
    override val size get() = idx.size
    override fun get(index: Int) = if (startAt?.first == index) d.play(idx[index], playlist, startAt.second, startAt.third) else d.play(idx[index], playlist)
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun EntryRow(e: M3uEntry, selected: Boolean = false, sub: String? = null, progress: Float = -1f, fav: Boolean = false,
    onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    val t = LocalTokens.current
    val audio = MediaKinds.isAudio(e.url.substringBefore('?'))
    Row(Modifier.fillMaxWidth().card(Radius.md)
        .then(if (selected) Modifier.background(t.accentSoft, RoundedCornerShape(Radius.md)).border(1.5.dp, t.accent, RoundedCornerShape(Radius.md)) else Modifier)
        .combinedClickable(onClickLabel = if (selected) "Play ${e.title} full screen" else "Play ${e.title}", onClick = onClick,
            onLongClickLabel = if (onLongClick == null) null else if (fav) "Remove from Favourites" else "Add to Favourites", onLongClick = onLongClick)
        .padding(Space.m),
        verticalAlignment = Alignment.CenterVertically) {
        var logoOk by remember(e.logo) { mutableStateOf(false) }
        Box(Modifier.size(48.dp).clip(RoundedCornerShape(Radius.sm)).background(t.row), contentAlignment = Alignment.Center) {
            if (!logoOk) Icon(if (audio) Icons.Rounded.MusicNote else if (e.duration > 0) Icons.Rounded.Movie else Icons.Rounded.LiveTv, null,
                tint = t.muted, modifier = Modifier.size(22.dp))
            if (e.logo.isNotEmpty()) AsyncImage(e.logo, null, contentScale = ContentScale.Fit, onSuccess = { logoOk = true },
                modifier = Modifier.fillMaxSize().padding(Space.xs))
        }
        Spacer(Modifier.width(Space.m))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (fav) { Icon(Icons.Rounded.Star, "Favourite", tint = t.accentText, modifier = Modifier.size(16.dp)); Spacer(Modifier.width(Space.xs)) }
                T(e.title, Type.bodyStrong, maxLines = 2)
            }
            val meta = sub ?: listOfNotNull(e.group.ifEmpty { null }, e.duration.takeIf { it > 0 }?.let { Fmt.time(it) },
                Uri.parse(e.url).scheme?.uppercase()?.takeIf { it != "HTTP" && it != "HTTPS" }).joinToString(" · ")
            if (meta.isNotEmpty()) T(meta, Type.small, t.muted, maxLines = 1)
            if (progress >= 0f) { Spacer(Modifier.height(Space.xs)); ProgressLine(progress) }
        }
        if (selected) Icon(Icons.Rounded.Fullscreen, null, tint = t.accentText) else Icon(Icons.Rounded.PlayArrow, null, tint = t.muted)
    }
}

/** Thin watched-so-far bar under a movie or episode. */
@Composable
internal fun ProgressLine(f: Float, modifier: Modifier = Modifier) {
    val t = LocalTokens.current
    Box(modifier.fillMaxWidth().height(3.dp).clip(RoundedCornerShape(Radius.sm)).background(t.hairline)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(f.coerceIn(0.02f, 1f)).background(t.accent))
    }
}
