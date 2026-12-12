package com.reel.player.player

import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import com.reel.player.data.Orientation
import com.reel.player.data.Prefs
import com.reel.player.screens.displayName
import com.reel.player.ui.ReelTheme
import kotlinx.coroutines.launch
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File

class PlayerActivity : ComponentActivity() {
    companion object {
        const val EXTRA_QUEUE = "queue"
        const val EXTRA_RESUME = "resume"
        private const val ACTION_PIP = "com.reel.player.PIP_TOGGLE"
    }

    var inPip by mutableStateOf(false); private set
    private var layout: VLCVideoLayout? = null
    /** Rotation the user picked with the rotate button (overrides the setting until the player closes). */
    private var manualOrientation: Int? = null

    private val pickSubtitle = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri ?: return@registerForActivityResult
        lifecycleScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            runCatching {
                val dir = File(cacheDir, "subs").apply { mkdirs() }
                val f = File(dir, displayName(this@PlayerActivity, uri).replace('/', '_'))
                contentResolver.openInputStream(uri)?.use { i -> f.outputStream().use { i.copyTo(it) } }
                PlayerController.addSubtitle("file://" + f.absolutePath)
            }
        }
    }

    private val pipReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) { PlayerController.toggle() }
    }

    /** Opened from the notification while a playlist preview plays full screen in place: just go back there. */
    private var bounced = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Preview.full) {
            if (intent.getBooleanExtra(EXTRA_RESUME, false)) {
                bounced = true
                startActivity(Intent(this, com.reel.player.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                finish(); return
            }
            Preview.stop() // something else to play: the in-place full screen gives way
        }
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.attributes = window.attributes.apply { layoutInDisplayCutoutMode = (if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS else WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES) }
        immersive()
        handle(intent, fresh = savedInstanceState == null)
        applyOrientation()
        ContextCompat.registerReceiver(this, pipReceiver, IntentFilter(ACTION_PIP), ContextCompat.RECEIVER_NOT_EXPORTED)

        setContent {
            ReelTheme {
                PlayerScreen(
                    pip = inPip,
                    onLayout = { l -> layout = l; PlayerController.attach(l) },
                    onClose = { finish() },
                    onPip = if (com.reel.player.ui.Tv.hasPip(this)) ({ enterPip() }) else null,
                    onRotate = { rotate() },
                    onLoadSubtitle = { pickSubtitle.launch(arrayOf("*/*")) },
                )
            }
        }

        lifecycleScope.launch {
            snapshotFlow { Triple(PlayerController.videoW, PlayerController.videoH, PlayerController.playing) }.collect {
                applyOrientation(); updatePipParams()
                if (PlayerController.playing) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
        lifecycleScope.launch { snapshotFlow { PlayerController.ended }.collect { if (it && !inPip) finish() } }
    }

    /** TV remote and media keys go to the player first (nothing on screen has focus while the controls are hidden). */
    override fun dispatchKeyEvent(event: android.view.KeyEvent): Boolean =
        (!bounced && PlayerKeys.dispatch(event)) || super.dispatchKeyEvent(event)

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handle(intent, fresh = true)
    }

    private fun handle(i: Intent, fresh: Boolean) {
        if (!fresh && PlayerController.isActive) return
        when {
            i.getBooleanExtra(EXTRA_QUEUE, false) -> PlayerController.start(this, PlayQueue.items, PlayQueue.index)
            i.getBooleanExtra(EXTRA_RESUME, false) && PlayerController.isActive -> {}
            i.data != null -> {
                val d = i.data!!
                val name = if (d.scheme == "content") displayName(this, d) else (d.lastPathSegment ?: d.toString())
                if (isPlaylist(i, d, name)) {
                    // An M3U list (not a single HLS stream): save it in Playlists instead of playing it blind.
                    startActivity(Intent(this, com.reel.player.MainActivity::class.java).setData(d)
                        .putExtra(com.reel.player.MainActivity.EXTRA_IMPORT, true)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION))
                    if (!PlayerController.isActive) finish()
                    return
                }
                PlayerController.start(this, listOf(PlayItem(d.toString(), name)), 0)
            }
            !PlayerController.isActive -> finish()
        }
        manualOrientation = null
    }

    /** .m3u files and links, and local .m3u8 files. Web .m3u8 links are HLS streams and play directly. */
    private fun isPlaylist(i: Intent, d: android.net.Uri, name: String): Boolean {
        val mime = (i.type ?: runCatching { contentResolver.getType(d) }.getOrNull() ?: "").lowercase()
        val ext = sequenceOf(name, d.lastPathSegment ?: "", d.path ?: "").map { it.substringAfterLast('.', "").lowercase() }.firstOrNull { it == "m3u" || it == "m3u8" }
        val web = d.scheme == "http" || d.scheme == "https"
        return when {
            ext == "m3u" -> true
            ext == "m3u8" -> !web
            mime == "audio/x-mpegurl" || mime == "audio/mpegurl" -> !web || ext == null && d.query?.contains("m3u") == true
            else -> false
        }
    }

    private fun immersive() {
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) { super.onWindowFocusChanged(hasFocus); if (hasFocus) immersive() }

    private fun applyOrientation() {
        val want = manualOrientation ?: when (Prefs.orientation) {
            Orientation.Sensor -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
            Orientation.Landscape -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
            Orientation.Portrait -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
            Orientation.Video -> {
                val w = PlayerController.videoW; val h = PlayerController.videoH
                when {
                    !PlayerController.hasVideo -> ActivityInfo.SCREEN_ORIENTATION_FULL_USER
                    w <= 0 || h <= 0 -> requestedOrientation
                    w >= h -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
                    else -> ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                }
            }
        }
        if (requestedOrientation != want) requestedOrientation = want
    }

    private fun rotate() {
        val landscape = resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        manualOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT else ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        applyOrientation()
    }

    /* ---------- picture-in-picture ---------- */

    private fun pipParams(): PictureInPictureParams {
        val w = PlayerController.videoW.coerceAtLeast(1); val h = PlayerController.videoH.coerceAtLeast(1)
        val r = (w.toFloat() / h).coerceIn(1f / 2.39f, 2.39f)
        val ratio = if (PlayerController.videoW > 0) Rational((r * 1000).toInt(), 1000) else Rational(16, 9)
        val playing = PlayerController.playing
        val action = RemoteAction(
            Icon.createWithResource(this, if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play),
            if (playing) "Pause" else "Play", if (playing) "Pause" else "Play",
            PendingIntent.getBroadcast(this, 1, Intent(ACTION_PIP).setPackage(packageName), PendingIntent.FLAG_IMMUTABLE),
        )
        return PictureInPictureParams.Builder().setAspectRatio(ratio).setActions(listOf(action)).apply {
            if (Build.VERSION.SDK_INT >= 31) {
                setAutoEnterEnabled(Prefs.autoPip && playing && PlayerController.hasVideo)
                setSeamlessResizeEnabled(true)
            }
        }.build()
    }

    private fun updatePipParams() { runCatching { setPictureInPictureParams(pipParams()) } }

    fun enterPip() {
        if (!PlayerController.hasVideo) return
        runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (Build.VERSION.SDK_INT < 31 && Prefs.autoPip && PlayerController.playing && PlayerController.hasVideo) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPip = isInPictureInPictureMode
        if (!isInPictureInPictureMode && PlayerController.ended) finish()
    }

    /* ---------- lifecycle: background play ---------- */

    override fun onStart() {
        super.onStart()
        if (bounced) return
        // an older player screen brought back while a preview plays full screen in place: that one wins
        if (Preview.full) { bounced = true; startActivity(Intent(this, com.reel.player.MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)); finish(); return }
        PlaybackService.stop(this)
        layout?.let { if (PlayerController.isActive) PlayerController.attach(it) }
    }

    override fun onStop() {
        super.onStop()
        if (bounced) return
        if (isChangingConfigurations) return
        if (Prefs.backgroundPlay && PlayerController.playing && !isFinishing) {
            PlayerController.detach()
            PlaybackService.start(this)
        } else {
            PlayerController.pause()
            PlayerController.saveProgress()
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        if (bounced) return
        runCatching { unregisterReceiver(pipReceiver) }
        if (isChangingConfigurations) return
        if (!PlaybackService.running) PlayerController.release()
    }
}
