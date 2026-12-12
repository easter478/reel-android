package com.reel.player.data

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.reel.player.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Updates straight from the public GitHub releases of the app: reads the newest release, downloads its APK and hands
 * it to Android's own installer, which asks the user to confirm. Playlists, favourites and settings stay, because the
 * new APK is signed with the same key. Only public data is read; no token.
 */
object Updater {
    private const val GITHUB_LATEST = "https://api.github.com/repos/easter478/reel-android/releases/latest"
    /** Debug builds only: files/update-url.txt points the check at a test server. */
    private val LATEST: String get() =
        if (BuildConfig.DEBUG) runCatching { File(com.reel.player.ReelApp.app.filesDir, "update-url.txt").readText().trim() }.getOrNull()?.ifEmpty { null } ?: GITHUB_LATEST
        else GITHUB_LATEST
    private const val ACTION = "com.reel.player.INSTALL_STATUS"

    class Release(val version: String, val notes: String, val apkUrl: String, val apkName: String, val size: Long)

    sealed interface State {
        data object Idle : State
        data object Checking : State
        data object UpToDate : State
        data class Available(val r: Release) : State
        data class Downloading(val r: Release, val pct: Int) : State
        data object Installing : State
        data class NeedsPermission(val r: Release) : State
        data class Failed(val msg: String) : State
    }

    var state by mutableStateOf<State>(State.Idle); private set

    private val http by lazy { OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).followRedirects(true).build() }

    /** "1.7.10" > "1.7.9"; anything after the numbers ("-beta") is ignored. */
    fun newer(a: String, b: String): Boolean {
        fun parts(v: String) = v.trimStart('v', 'V').split('.', '-', '+').map { p -> p.takeWhile { it.isDigit() }.toIntOrNull() ?: 0 }
        val x = parts(a); val y = parts(b)
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = x.getOrElse(i) { 0 } - y.getOrElse(i) { 0 }
            if (d != 0) return d > 0
        }
        return false
    }

    private suspend fun latest(): Release = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(LATEST).header("Accept", "application/vnd.github+json").header("User-Agent", "Reel-IPTV").build()
        http.newCall(req).execute().use { r ->
            if (r.code == 404) error("No releases on GitHub yet.")
            if (!r.isSuccessful) error("GitHub answered ${r.code}. Try again later.")
            val j = JSONObject(r.body.string())
            val assets = j.optJSONArray("assets")
            var url = ""; var name = ""; var size = 0L
            if (assets != null) for (i in 0 until assets.length()) {
                val a = assets.getJSONObject(i)
                if (a.optString("name").endsWith(".apk", true)) { url = a.optString("browser_download_url"); name = a.optString("name"); size = a.optLong("size"); break }
            }
            if (url.isEmpty()) error("The newest release has no APK.")
            Release(j.optString("tag_name").trimStart('v', 'V'), j.optString("body").take(1200), url, name, size)
        }
    }

    /** Asks GitHub for the newest release. [quiet] = the daily background check: no error states shown. */
    suspend fun check(quiet: Boolean = false): Release? {
        if (state is State.Downloading || state is State.Installing) return null
        if (!quiet) state = State.Checking
        Prefs.lastUpdateCheck = System.currentTimeMillis()
        return try {
            val r = latest()
            if (newer(r.version, BuildConfig.VERSION_NAME)) { state = State.Available(r); AppLog.i("Updates", "Version ${r.version} is available (you have ${BuildConfig.VERSION_NAME})"); r }
            else { if (!quiet) state = State.UpToDate; AppLog.i("Updates", "Checked GitHub: ${BuildConfig.VERSION_NAME} is the newest"); null }
        } catch (e: Exception) {
            AppLog.w("Updates", "Couldn't check GitHub: ${e.message ?: e.javaClass.simpleName}")
            if (!quiet) state = State.Failed(e.message ?: "Couldn't reach GitHub. Check the internet connection.")
            null
        }
    }

    /** Once a day, when "Tell me when there's a new version" is on. */
    suspend fun dailyCheck(): Release? {
        if (!Prefs.updateNotify) return null
        if (System.currentTimeMillis() - Prefs.lastUpdateCheck < 24 * 3600_000L) return (state as? State.Available)?.r
        return check(quiet = true)
    }

    fun canInstall(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || ctx.packageManager.canRequestPackageInstalls()

    /** Opens Android's "Install unknown apps" page for this app (on Fire TV it lives in Developer options). */
    fun openInstallPermission(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        for (i in listOf(
            Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${ctx.packageName}")),
            Intent(Settings.ACTION_SECURITY_SETTINGS),
            Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS),
        )) {
            if (runCatching { ctx.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess) return true
        }
        return false
    }

    /** Downloads [r]'s APK and starts Android's installer. */
    suspend fun install(ctx: Context, r: Release) {
        val app = ctx.applicationContext
        if (!canInstall(app)) { state = State.NeedsPermission(r); openInstallPermission(ctx); return }
        state = State.Downloading(r, 0)
        val file = try {
            download(app, r)
        } catch (e: Exception) {
            state = State.Failed("The download stopped: ${e.message ?: "network error"}. Try again."); AppLog.e("Updates", "Download of ${r.version} stopped: ${e.message}"); return
        }
        AppLog.i("Updates", "Downloaded ${r.version}; handing it to Android's installer")
        state = State.Installing
        try {
            withContext(Dispatchers.IO) { commit(app, file) }
        } catch (e: Exception) {
            state = State.Failed("Android refused the update: ${e.message ?: "unknown error"}")
        }
    }

    private suspend fun download(ctx: Context, r: Release): File = withContext(Dispatchers.IO) {
        val dir = File(ctx.cacheDir, "updates").apply { mkdirs(); listFiles()?.forEach { it.delete() } }
        val out = File(dir, "update.apk")
        val req = Request.Builder().url(r.apkUrl).header("User-Agent", "Reel-IPTV").build()
        http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("GitHub answered ${resp.code}")
            val body = resp.body
            val total = body.contentLength().takeIf { it > 0 } ?: r.size
            var done = 0L; var last = -1
            body.byteStream().use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf); if (n < 0) break
                        o.write(buf, 0, n); done += n
                        val pct = if (total > 0) (done * 100 / total).toInt().coerceIn(0, 100) else 0
                        if (pct != last) { last = pct; state = State.Downloading(r, pct) }
                    }
                }
            }
        }
        out
    }

    private fun commit(ctx: Context, apk: File) {
        val pi = ctx.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(ctx.packageName)
            if (Build.VERSION.SDK_INT >= 31) setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
        }
        val id = pi.createSession(params)
        pi.openSession(id).use { s ->
            s.openWrite("reel.apk", 0, apk.length()).use { o -> apk.inputStream().use { it.copyTo(o) }; s.fsync(o) }
            listen(ctx)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
            val sender = PendingIntent.getBroadcast(ctx, id, Intent(ACTION).setPackage(ctx.packageName), flags)
            s.commit(sender.intentSender)
        }
    }

    private var listening = false
    private fun listen(ctx: Context) {
        if (listening) return
        listening = true
        val rx = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                        @Suppress("DEPRECATION")
                        val confirm = (if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java) else i.getParcelableExtra(Intent.EXTRA_INTENT))
                        confirm?.let { runCatching { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
                    }
                    PackageInstaller.STATUS_SUCCESS -> state = State.Idle
                    PackageInstaller.STATUS_FAILURE_ABORTED -> { state = State.Failed("The update was cancelled."); AppLog.w("Updates", "The update was cancelled") }
                    else -> { state = State.Failed("Android couldn't install the update: " + (i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown error"))
                        AppLog.e("Updates", "Android refused the update: ${i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown error"}") }
                }
            }
        }
        val f = IntentFilter(ACTION)
        if (Build.VERSION.SDK_INT >= 33) ctx.registerReceiver(rx, f, Context.RECEIVER_NOT_EXPORTED)
        else @Suppress("UnspecifiedRegisterReceiverFlag") ctx.registerReceiver(rx, f)
    }

    /** After returning from the permission page. */
    fun retryAfterPermission(ctx: Context): Release? {
        val r = (state as? State.NeedsPermission)?.r ?: return null
        return if (canInstall(ctx)) r else null
    }
}
