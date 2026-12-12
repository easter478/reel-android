package com.reel.player.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.background
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.reel.player.Nav
import com.reel.player.Route
import com.reel.player.data.LocalLibrary
import com.reel.player.data.Prefs
import com.reel.player.playQueue
import com.reel.player.ui.*

@Composable
fun FoldersScreen() {
    val t = LocalTokens.current
    val folders = remember(LocalLibrary.videos, LocalLibrary.music) { LocalLibrary.folders }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(start = Space.l, end = Space.l, bottom = Space.xxxl + 48.dp),
        verticalArrangement = Arrangement.spacedBy(Space.s)) {
        item { ScreenHeader("Folders", "${folders.size} on this phone", onBack = { Nav.back() }) }
        if (folders.isEmpty()) item {
            EmptyState(Icons.Rounded.FolderOff, "No folders with media", "Folders appear here once the phone has videos, and Reel may read them (Home tab).")
        }
        items(folders, key = { it.path }) { f ->
            Row(Modifier.fillMaxWidth().card(Radius.md).clickable(onClickLabel = "Open ${f.name}") { Nav.go(Route.Folder(f.path)) }.padding(Space.m),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(44.dp).clip(RoundedCornerShape(Radius.sm)).background(t.accentSoft), contentAlignment = Alignment.Center) {
                    Icon(Icons.Rounded.Folder, null, tint = t.accentText)
                }
                Spacer(Modifier.width(Space.m))
                Column(Modifier.weight(1f)) {
                    T(f.name, Type.bodyStrong, maxLines = 1)
                    T(listOfNotNull(f.videos.takeIf { it > 0 }?.let { "$it video${if (it == 1) "" else "s"}" },
                        f.tracks.takeIf { it > 0 }?.let { "$it track${if (it == 1) "" else "s"}" }).joinToString(" · ") + "  ·  " + f.path.trimEnd('/'),
                        Type.small, t.muted, maxLines = 1)
                }
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = t.faint)
            }
        }
    }
}

@Composable
fun FolderScreen(path: String) {
    val ctx = LocalContext.current
    val folder = remember(path, LocalLibrary.videos, LocalLibrary.music) { LocalLibrary.folders.firstOrNull { it.path == path } }
    val items = folder?.items?.let { LocalLibrary.sorted(it, Prefs.librarySort) } ?: emptyList()
    val hasVideo = items.any { !it.audio }
    LibraryGrid(items, if (hasVideo) Prefs.libraryLayout else com.reel.player.data.LibLayout.List, Space.xxxl + 48.dp) {
        item(span = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }) {
            ScreenHeader(folder?.name ?: "Folder", path.trimEnd('/'), onBack = { Nav.back() }) {
                if (hasVideo) LayoutButton()
                if (items.isNotEmpty()) IconBtn(Icons.Rounded.PlayArrow, "Play all", filled = true) { playQueue(ctx, items.map { it.toPlay() }, 0) }
            }
        }
    }
}
