package com.reel.player.data

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** How live channels are laid out on a TV. */
enum class TvLayout(val label: String, val hint: String) {
    Split("Split guide", "Channel list on the left, mini player and TV guide on the right"),
    Grid("Logo grid", "Categories on the left, channel logos in the middle, mini player and guide on the right"),
    Timeline("Guide timeline", "Mini player and details on top, a TV guide grid of channels and times below"),
}
enum class ThemeMode(val label: String) { System("Match system"), Light("Light"), Dark("Dark") }
enum class Decoder(val label: String, val hint: String) {
    Auto("Automatic", "Hardware when the phone can, software otherwise"),
    Hardware("Hardware", "Fastest and coolest; some rare codecs may fail"),
    Software("Software", "Plays everything, uses more battery"),
}
enum class Orientation(val label: String) { Video("Follow the video"), Sensor("Rotate freely"), Landscape("Always landscape"), Portrait("Always portrait") }
enum class SubSize(val label: String, val vlc: Int) { Small("Small", 20), Normal("Normal", 16), Large("Large", 12), Huge("Huge", 9) }
/** How phone videos are shown on Home and in folders. */
enum class LibLayout(val label: String, val hint: String) {
    List("List", "Small picture, more on screen"),
    Grid("Grid", "Two or more columns"),
    Big("Big cards", "One large video per row"),
    Strip("Filmstrip", "Five frames per video, tap one to start there"),
    Spotlight("Spotlight", "Big preview on top, list below"),
    Mosaic("Mosaic", "Photo-wall of mixed sizes, by date"),
    Peek("Slide to peek", "Slide across a picture to look through the video");

    companion object {
        /** The layouts that work with one picture per video, for network servers. */
        val stills = listOf(List, Grid, Big, Spotlight, Mosaic)
    }
}

/** Order of the videos found on network servers. Shares don't report dates or sizes to libVLC. */
enum class NetSort(val label: String) { Name("Name"), Folder("Folder"), Found("Recently found") }
enum class LibSort(val label: String) { Date("Newest"), Name("Name"), Size("Size"), Length("Length") }

/** App settings, kept in SharedPreferences and exposed as Compose state. */
object Prefs {
    private lateinit var sp: SharedPreferences

    var theme by mutableStateOf(ThemeMode.System); private set
    var decoder by mutableStateOf(Decoder.Auto); private set
    var passthrough by mutableStateOf(false); private set
    var resume by mutableStateOf(true); private set
    var autoNext by mutableStateOf(true); private set
    var backgroundPlay by mutableStateOf(false); private set
    var autoPip by mutableStateOf(true); private set
    var gestures by mutableStateOf(true); private set
    var seekStep by mutableIntStateOf(10); private set
    var orientation by mutableStateOf(Orientation.Video); private set
    var subSize by mutableStateOf(SubSize.Normal); private set
    var subBackground by mutableStateOf(false); private set
    var networkCache by mutableIntStateOf(1500); private set
    var librarySort by mutableStateOf(LibSort.Date); private set
    var libraryLayout by mutableStateOf(LibLayout.Grid); private set
    var netSort by mutableStateOf(NetSort.Name); private set
    var netLayout by mutableStateOf(LibLayout.Grid); private set
    /** A saved server opens on all its videos; off = on its folders. */
    var netVideos by mutableStateOf(true); private set
    /** Thumbnails flip through frames from across each video. */
    var thumbCycle by mutableStateOf(true); private set
    /** Grid or list inside a playlist category, per kind (Live TV, Movies, Series). */
    var plGrid by mutableStateOf(setOf("Movie", "Series")); private set
    var plAdult by mutableStateOf(false); private set
    var plPreview by mutableStateOf(true); private set
    var tvLayout by mutableStateOf(TvLayout.Split); private set
    /** Phone remote web page (QR code). On by default on TVs, off on phones until the QR screen is opened. */
    var remoteOn by mutableStateOf(false); private set
    var defaultSpeed by mutableFloatStateOf(1f); private set
    /** Look for a newer release on GitHub once a day and say so. */
    var updateNotify by mutableStateOf(false); private set
    var lastUpdateCheck: Long
        get() = sp.getLong("lastUpdateCheck", 0L)
        set(v) { sp.edit().putLong("lastUpdateCheck", v).apply() }

    fun init(ctx: Context) {
        sp = ctx.getSharedPreferences("prefs", Context.MODE_PRIVATE)
        // TVs start dark; phones follow the system until a theme is picked
        theme = enumOr(sp.getString("theme", null), if (com.reel.player.ui.Tv.on) ThemeMode.Dark else ThemeMode.System)
        decoder = enumOr(sp.getString("decoder", null), Decoder.Auto)
        passthrough = sp.getBoolean("passthrough", false)
        resume = sp.getBoolean("resume", true)
        autoNext = sp.getBoolean("autoNext", true)
        backgroundPlay = sp.getBoolean("backgroundPlay", false)
        autoPip = sp.getBoolean("autoPip", true)
        gestures = sp.getBoolean("gestures", true)
        seekStep = sp.getInt("seekStep", 10)
        orientation = enumOr(sp.getString("orientation", null), Orientation.Video)
        subSize = enumOr(sp.getString("subSize", null), SubSize.Normal)
        subBackground = sp.getBoolean("subBackground", false)
        networkCache = sp.getInt("networkCache", 1500)
        librarySort = enumOr(sp.getString("librarySort", null), LibSort.Date)
        libraryLayout = sp.getString("libraryLayout", null)?.let { n -> LibLayout.entries.firstOrNull { it.name == n } }
            ?: if (sp.getBoolean("libraryGrid", true)) LibLayout.Grid else LibLayout.List
        netSort = enumOr(sp.getString("netSort", null), NetSort.Name)
        netLayout = enumOr(sp.getString("netLayout", null), libraryLayout).takeIf { it in LibLayout.stills } ?: LibLayout.Grid
        netVideos = sp.getBoolean("netVideos", true)
        thumbCycle = sp.getBoolean("thumbCycle", true)
        plGrid = sp.getStringSet("plGrid", null)?.toSet() ?: setOf("Movie", "Series")
        plAdult = sp.getBoolean("plAdult", false)
        updateNotify = sp.getBoolean("updateNotify", false)
        plPreview = sp.getBoolean("plPreview", true)
        tvLayout = enumOr(sp.getString("tvLayout", null), TvLayout.Split)
        remoteOn = sp.getBoolean("remoteOn", com.reel.player.ui.Tv.on)
        defaultSpeed = sp.getFloat("defaultSpeed", 1f)
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String?, def: E): E =
        name?.let { n -> enumValues<E>().firstOrNull { it.name == n } } ?: def

    fun putTheme(v: ThemeMode) { theme = v; sp.edit().putString("theme", v.name).apply(); applyNightMode(com.reel.player.ReelApp.app) }

    /** Android 12+: tell the system the app's own Light/Dark choice so the launch screen matches it (no flash). */
    fun applyNightMode(ctx: android.content.Context) {
        if (android.os.Build.VERSION.SDK_INT < 31) return
        val ui = ctx.getSystemService(android.app.UiModeManager::class.java) ?: return
        ui.setApplicationNightMode(when (theme) {
            ThemeMode.Light -> android.app.UiModeManager.MODE_NIGHT_NO
            ThemeMode.Dark -> android.app.UiModeManager.MODE_NIGHT_YES
            ThemeMode.System -> android.app.UiModeManager.MODE_NIGHT_AUTO
        })
    }
    fun putDecoder(v: Decoder) { decoder = v; sp.edit().putString("decoder", v.name).apply() }
    fun putPassthrough(v: Boolean) { passthrough = v; sp.edit().putBoolean("passthrough", v).apply() }
    fun putResume(v: Boolean) { resume = v; sp.edit().putBoolean("resume", v).apply() }
    fun putAutoNext(v: Boolean) { autoNext = v; sp.edit().putBoolean("autoNext", v).apply() }
    fun putBackgroundPlay(v: Boolean) { backgroundPlay = v; sp.edit().putBoolean("backgroundPlay", v).apply() }
    fun putAutoPip(v: Boolean) { autoPip = v; sp.edit().putBoolean("autoPip", v).apply() }
    fun putGestures(v: Boolean) { gestures = v; sp.edit().putBoolean("gestures", v).apply() }
    fun putSeekStep(v: Int) { seekStep = v; sp.edit().putInt("seekStep", v).apply() }
    fun putOrientation(v: Orientation) { orientation = v; sp.edit().putString("orientation", v.name).apply() }
    fun putSubSize(v: SubSize) { subSize = v; sp.edit().putString("subSize", v.name).apply() }
    fun putSubBackground(v: Boolean) { subBackground = v; sp.edit().putBoolean("subBackground", v).apply() }
    fun putNetworkCache(v: Int) { networkCache = v; sp.edit().putInt("networkCache", v).apply() }
    fun putLibrarySort(v: LibSort) { librarySort = v; sp.edit().putString("librarySort", v.name).apply() }
    fun putLibraryLayout(v: LibLayout) { libraryLayout = v; sp.edit().putString("libraryLayout", v.name).apply() }
    fun putNetSort(v: NetSort) { netSort = v; sp.edit().putString("netSort", v.name).apply() }
    fun putNetLayout(v: LibLayout) { netLayout = v; sp.edit().putString("netLayout", v.name).apply() }
    fun putNetVideos(v: Boolean) { netVideos = v; sp.edit().putBoolean("netVideos", v).apply() }
    fun putThumbCycle(v: Boolean) { thumbCycle = v; sp.edit().putBoolean("thumbCycle", v).apply() }
    fun putTvLayout(v: TvLayout) { tvLayout = v; sp.edit().putString("tvLayout", v.name).apply() }
    fun putPlPreview(v: Boolean) { plPreview = v; sp.edit().putBoolean("plPreview", v).apply() }
    fun putRemoteOn(v: Boolean) { remoteOn = v; sp.edit().putBoolean("remoteOn", v).apply() }
    fun putUpdateNotify(v: Boolean) { updateNotify = v; sp.edit().putBoolean("updateNotify", v).apply() }
    fun putPlAdult(v: Boolean) { plAdult = v; sp.edit().putBoolean("plAdult", v).apply() }
    fun putPlGrid(kind: String, grid: Boolean) { plGrid = if (grid) plGrid + kind else plGrid - kind; sp.edit().putStringSet("plGrid", plGrid).apply() }
    fun putDefaultSpeed(v: Float) { defaultSpeed = v; sp.edit().putFloat("defaultSpeed", v).apply() }
}
