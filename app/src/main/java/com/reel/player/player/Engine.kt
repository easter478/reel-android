package com.reel.player.player

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.reel.player.BuildConfig
import com.reel.player.data.Prefs
import com.reel.player.data.Proto
import com.reel.player.data.Server
import com.reel.player.data.Servers
import org.videolan.libvlc.Dialog
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.interfaces.IMedia

/** A prompt from libVLC (share login, certificate question, error) shown by whichever screen is in front. */
sealed interface VlcPrompt {
    data class Login(val dialog: Dialog.LoginDialog, val title: String, val text: String, val defaultUser: String) : VlcPrompt
    data class Question(val dialog: Dialog.QuestionDialog, val title: String, val text: String, val a1: String?, val a2: String?, val cancel: String?) : VlcPrompt
    data class Error(val title: String, val text: String) : VlcPrompt
}

/**
 * One shared libVLC instance. libVLC bundles FFmpeg, dav1d, libsmb2, libnfs, libupnp and friends, so it decodes
 * practically every codec (HEVC, AV1, VP9, VC-1, MPEG-2, ProRes, TrueHD/Atmos, DTS-HD MA, FLAC, ALAC, DSD…) and
 * opens smb:// nfs:// upnp:// http(s):// rtsp:// directly.
 */
object Engine {
    private var vlc: LibVLC? = null
    private var signature = ""

    var prompt by mutableStateOf<VlcPrompt?>(null)
    /** Set while browsing a host, so a login typed into a prompt can be saved as a server. */
    var loginContext: Pair<Proto, String>? = null
    /** The last login typed without "Save this login". Only in memory, to fill in the form when one of its folders is saved. */
    var typed: Server? = null

    private fun optionsSignature() = "${Prefs.networkCache}|${Prefs.subSize}|${Prefs.subBackground}"

    @Synchronized
    fun get(ctx: Context): LibVLC {
        val sig = optionsSignature()
        vlc?.let { if (sig == signature || PlayerController.isActive) return it; it.release(); vlc = null }
        val opts = arrayListOf(
            "--audio-time-stretch",
            "--network-caching=${Prefs.networkCache}",
            "--http-reconnect",
            "--freetype-rel-fontsize=${Prefs.subSize.vlc}",
            "--freetype-color=16777215",
            "--freetype-outline-thickness=4",
            "--freetype-background-opacity=${if (Prefs.subBackground) 128 else 0}",
            "--freetype-background-color=0",
            "--subsdec-encoding=",
            "--sub-autodetect-fuzzy=3",
            if (BuildConfig.DEBUG) "-vv" else "-q",
        )
        val created = LibVLC(ctx.applicationContext, opts)
        // IPTV servers often only let known players in (an unknown name gets "401 Unauthorized"): present as VLC,
        // the same as the playlist and TV guide downloads. Kodi-style "|User-Agent=" in a playlist still wins per item.
        created.setUserAgent("VLC media player", "VLC/3.0.21 LibVLC/3.0.21")
        Dialog.setCallbacks(created, callbacks)
        vlc = created; signature = sig
        return created
    }

    /** Adds share logins (if a saved server owns the uri) to a media before it is browsed or played. */
    fun applyLogin(media: IMedia, uri: String, server: Server? = Servers.forUri(uri)) {
        val s = server ?: return
        if (s.proto == Proto.SMB && s.user.isNotEmpty()) {
            media.addOption(":smb-user=${s.user}")
            media.addOption(":smb-pwd=${s.password}")
            if (s.domain.isNotEmpty()) media.addOption(":smb-domain=${s.domain}")
        }
    }

    private val callbacks = object : Dialog.Callbacks {
        // The preview box shows its own short message, so VLC's pop-up stays for the full player.
        override fun onDisplay(d: Dialog.ErrorMessage) {
            val title = d.title ?: ""; val text = d.text ?: ""
            com.reel.player.data.AppLog.w("libVLC", "$title: $text") // links are cut to the server by AppLog
            // "Your input can't be opened": the player shows its own message saying why (server refusal, codec...).
            // VLC's text would also print the whole link, logins included, on screen.
            if (Preview.active || title.contains("input", true) || text.contains("MRL", true)) return
            prompt = VlcPrompt.Error(title.ifEmpty { "Couldn't open" }, com.reel.player.data.AppLog.clean(text))
        }
        override fun onDisplay(d: Dialog.LoginDialog) {
            // A saved login for the host we're browsing answers silently.
            val ctx = loginContext
            val saved = ctx?.let { (p, h) -> Servers.list.firstOrNull { it.proto == p && it.host.equals(h, true) && it.user.isNotEmpty() } }
            if (saved != null && d.context == null) { d.context = "tried"; d.postLogin(saved.user, saved.password, false); return }
            prompt = VlcPrompt.Login(d, d.title ?: "Sign in", d.text ?: "", d.defaultUsername ?: "")
        }
        override fun onDisplay(d: Dialog.QuestionDialog) {
            prompt = VlcPrompt.Question(d, d.title ?: "", d.text ?: "", d.action1Text, d.action2Text, d.cancelText)
        }
        override fun onDisplay(d: Dialog.ProgressDialog) {}
        override fun onCanceled(d: Dialog) {
            val p = prompt
            if ((p is VlcPrompt.Login && p.dialog == d) || (p is VlcPrompt.Question && p.dialog == d)) prompt = null
        }
        override fun onProgressUpdate(d: Dialog.ProgressDialog) {}
    }
}
