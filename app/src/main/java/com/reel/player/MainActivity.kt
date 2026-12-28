package com.reel.player

import androidx.compose.foundation.focusGroup
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRestorer

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.PlaylistPlay
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import android.content.pm.PackageManager
import com.reel.player.data.LocalLibrary
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import com.reel.player.player.PlayItem
import com.reel.player.player.PlayQueue
import com.reel.player.player.PlayerActivity
import com.reel.player.data.Playlists
import com.reel.player.screens.BrowseScreen
import com.reel.player.screens.FavouritesScreen
import com.reel.player.screens.FolderScreen
import com.reel.player.screens.FoldersScreen
import com.reel.player.screens.HomeScreen
import com.reel.player.screens.NetworkScreen
import com.reel.player.screens.PlaylistScreen
import com.reel.player.screens.PlaylistGroupScreen
import com.reel.player.screens.PlaylistShowScreen
import com.reel.player.screens.PlaylistsScreen
import com.reel.player.screens.displayName
import com.reel.player.screens.SettingsScreen
import com.reel.player.ui.*
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

sealed interface Route {
    data object Tabs : Route
    data object Folders : Route
    data class Folder(val path: String) : Route
    data class Browse(val uri: String, val title: String, val serverId: String?) : Route
    data class Playlist(val id: String) : Route
    data class PlaylistGroup(val id: String, val kind: Int, val group: Int, val region: Int = -1) : Route
    data class PlaylistShow(val id: String, val group: Int, val show: String) : Route
}

object Nav {
    val stack = mutableStateListOf<Route>(Route.Tabs)
    var tab by mutableIntStateOf(0)
    /** TVs have Favourites, Playlists, Settings; phones Home, Network, Playlists, Settings. */
    val TAB_PLAYLISTS get() = if (com.reel.player.ui.Tv.on) 1 else 2
    var forward by mutableStateOf(true)
    fun go(r: Route) { forward = true; stack.add(r) }
    /** Set when a folder was just saved: the Network tab then moves down to the videos. */
    var toServerVideos by mutableStateOf(false)
    fun serverVideos() { forward = false; while (stack.size > 1) stack.removeAt(stack.lastIndex); tab = 1; toServerVideos = true }
    /** A saved server's address was put right: an open page of it follows. */
    fun moved(from: com.reel.player.data.Server, to: com.reel.player.data.Server) = stack.forEachIndexed { i, r ->
        if (r is Route.Browse && r.serverId == from.id && r.uri == from.rootUri()) stack[i] = r.copy(uri = to.rootUri()) }
    fun back(): Boolean { if (stack.size <= 1) return false; forward = false; stack.removeAt(stack.lastIndex); return true }
}

fun hasMediaPermission(c: Context) = ContextCompat.checkSelfPermission(c, Manifest.permission.READ_MEDIA_VIDEO) == PackageManager.PERMISSION_GRANTED ||
    ContextCompat.checkSelfPermission(c, Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

/** Opens the player on [items], starting at [index]. */
fun playQueue(c: Context, items: List<PlayItem>, index: Int) {
    if (items.isEmpty()) return
    PlayQueue.items = items; PlayQueue.index = index
    c.startActivity(Intent(c, PlayerActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(PlayerActivity.EXTRA_QUEUE, true))
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            ReelTheme {
                val dark = LocalTokens.current.dark
                LaunchedEffect(dark) {
                    val t = android.graphics.Color.TRANSPARENT
                    enableEdgeToEdge(
                        statusBarStyle = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t),
                        navigationBarStyle = if (dark) SystemBarStyle.dark(t) else SystemBarStyle.light(t, t),
                    )
                }
                // "Tell me when there's a new version": once a day, a short note when GitHub has a newer release
                LaunchedEffect(com.reel.player.data.Prefs.updateNotify) {
                    com.reel.player.data.Updater.dailyCheck()?.let { r ->
                        android.widget.Toast.makeText(this@MainActivity, "Reel IPTV ${r.version} is available · Settings › About", android.widget.Toast.LENGTH_LONG).show()
                    }
                }
                Shell()
            }
        }
        importFrom(intent)
    }

    override fun onNewIntent(intent: Intent) { super.onNewIntent(intent); importFrom(intent) }

    /** A playlist preview gone full screen in place: the remote drives the player, as on the player screen. */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        (com.reel.player.player.Preview.full && com.reel.player.player.PlayerKeys.dispatch(event)) || super.dispatchKeyEvent(event)

    /** An M3U file or link handed over by the player's "Open with": save it as a playlist and open it. */
    private fun importFrom(i: Intent?) {
        if (i?.getBooleanExtra(EXTRA_IMPORT, false) != true) return
        val d = i.data ?: return
        i.removeExtra(EXTRA_IMPORT)
        android.widget.Toast.makeText(this, "Adding playlist…", android.widget.Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            val r = if (d.scheme == "http" || d.scheme == "https") Playlists.addUrl(d.toString(), "")
                else Playlists.addFile(d, displayName(this@MainActivity, d).substringBeforeLast('.'))
            r.onSuccess { p ->
                while (Nav.stack.size > 1) Nav.stack.removeAt(Nav.stack.lastIndex)
                Nav.tab = Nav.TAB_PLAYLISTS; Nav.go(Route.Playlist(p.id))
            }.onFailure { android.widget.Toast.makeText(this@MainActivity, it.message ?: "Couldn't add this playlist.", android.widget.Toast.LENGTH_LONG).show() }
        }
    }

    companion object { const val EXTRA_IMPORT = "import_playlist" }

    override fun onResume() {
        super.onResume()
        if (hasMediaPermission(this)) lifecycleScope.launch { LocalLibrary.refresh(this@MainActivity) }
    }
}

private data class TabDef(val label: String, val icon: ImageVector, val iconOn: ImageVector)
private val phoneTabs = listOf(
    TabDef("Home", Icons.Rounded.Home, Icons.Rounded.Home),
    TabDef("Network", Icons.Rounded.Lan, Icons.Rounded.Lan),
    TabDef("Playlists", Icons.AutoMirrored.Rounded.PlaylistPlay, Icons.AutoMirrored.Rounded.PlaylistPlay),
    TabDef("Settings", Icons.Rounded.Tune, Icons.Rounded.Tune),
)
/** On a TV Reel IPTV is only about IPTV: no phone videos, no network shares. */
private val tvTabs = listOf(
    TabDef("Favourites", Icons.Rounded.Star, Icons.Rounded.Star),
    TabDef("Playlists", Icons.AutoMirrored.Rounded.PlaylistPlay, Icons.AutoMirrored.Rounded.PlaylistPlay),
    TabDef("Settings", Icons.Rounded.Tune, Icons.Rounded.Tune),
)
private val tabs get() = if (com.reel.player.ui.Tv.on) tvTabs else phoneTabs

@Composable
private fun Shell() {
    val haze = rememberHazeState()
    val route = Nav.stack.last()
    val contentFocus = remember { FocusRequester() }
    BackHandler(enabled = Nav.stack.size > 1 || Nav.tab != 0) { if (!Nav.back()) Nav.tab = 0 }
    CompositionLocalProvider(LocalHaze provides haze) {
        Box(Modifier.fillMaxSize()) {
            Wash(Modifier.hazeSource(haze, zIndex = 0f))
            // TV remote: the screens are one focus group that remembers its last selected item, so Up from the
            // floating tab bar goes back to it (the content runs behind the bar, so plain direction search misses it)
            Box(Modifier.fillMaxSize().hazeSource(haze, zIndex = 1f).focusRequester(contentFocus).focusRestorer().focusGroup()) {
                AnimatedContent(route, transitionSpec = {
                    val dir = if (Nav.forward) 1 else -1
                    (slideInHorizontally(tween(Motion.screen)) { it / 6 * dir } + fadeIn(tween(Motion.screen))) togetherWith
                        (slideOutHorizontally(tween(Motion.screen)) { -it / 6 * dir } + fadeOut(tween(Motion.fade)))
                }, label = "route") { r ->
                    when (r) {
                        Route.Tabs -> AnimatedContent(Nav.tab, transitionSpec = { fadeIn(tween(Motion.fade)) togetherWith fadeOut(tween(Motion.fade)) }, label = "tab") { tab ->
                            if (com.reel.player.ui.Tv.on) when (tab) { 0 -> FavouritesScreen(); 1 -> PlaylistsScreen(); else -> SettingsScreen() }
                            else when (tab) { 0 -> HomeScreen(); 1 -> NetworkScreen(); 2 -> PlaylistsScreen(); else -> SettingsScreen() }
                        }
                        Route.Folders -> FoldersScreen()
                        is Route.Folder -> FolderScreen(r.path)
                        is Route.Browse -> BrowseScreen(r.uri, r.title, r.serverId)
                        is Route.Playlist -> PlaylistScreen(r.id)
                        is Route.PlaylistGroup -> PlaylistGroupScreen(r.id, r.kind, r.group, r.region)
                        is Route.PlaylistShow -> PlaylistShowScreen(r.id, r.group, r.show)
                    }
                }
            }
            if (route == Route.Tabs) TabBar(Modifier.align(Alignment.BottomCenter), contentFocus)
            PromptHost()
        }
    }
}

@Composable
private fun TabBar(modifier: Modifier, contentFocus: FocusRequester) {
    val t = LocalTokens.current
    val tabFocus = remember { List(tabs.size) { FocusRequester() } }
    Row(
        modifier.navigationBarsPadding().padding(horizontal = Space.m, vertical = Space.m).widthIn(max = 520.dp).fillMaxWidth()
            // TV: a solid dark dock (frosting looks grainy on TV boxes), pill tabs inside it
            .then(if (Tv.on) Modifier.height(72.dp).dock() else Modifier.height(64.dp).chrome(Radius.xl).padding(horizontal = Space.s))
            // TV remote: coming down into the bar lands on the tab you're on, not whichever sits nearest
            .focusProperties { onEnter = { tabFocus[Nav.tab].requestFocus() } }.focusGroup(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEachIndexed { i, d ->
            val on = Nav.tab == i
            val src = remember { MutableInteractionSource() }
            Spot(src) {
                val st = LocalTokens.current
                Column(
                    Modifier.weight(1f).fillMaxHeight().then(if (Tv.on) Modifier.clip(RoundedCornerShape(Radius.pill)) else Modifier)
                        .focusRequester(tabFocus[i]).focusProperties { up = contentFocus }
                        .clickable(interactionSource = src, indication = spot(radius = Radius.pill), role = Role.Tab, onClickLabel = d.label) { Nav.tab = i },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    Icon(if (on) d.iconOn else d.icon, null, tint = if (on) st.accentText else st.muted, modifier = Modifier.size(24.dp))
                    T(d.label, Type.caption, if (on) st.accentText else st.muted, maxLines = 1)
                }
            }
        }
    }
}

/** Space to leave under scrolling content so the floating tab bar never covers the last row. */
@Composable
fun tabBarClearance() = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 100.dp
