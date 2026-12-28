package com.reel.player.net

import android.net.Uri
import android.util.Xml
import com.reel.player.data.MediaKinds
import com.reel.player.data.Server
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import java.util.concurrent.TimeUnit

/** WebDAV folder listing (PROPFIND, Depth 1) with Basic login. */
object WebDav {
    private val http by lazy { OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build() }

    private const val BODY = """<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:displayname/><d:resourcetype/><d:getcontentlength/></d:prop></d:propfind>"""

    suspend fun list(url: String, server: Server?): Result<List<NetEntry>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(url)
                .method("PROPFIND", BODY.toRequestBody(null))
                .header("Depth", "1").header("Content-Type", "application/xml; charset=utf-8")
                .apply { if (server != null && server.user.isNotEmpty()) header("Authorization", Credentials.basic(server.user, server.password)) }
                .build()
            http.newCall(req).execute().use { r ->
                if (r.code == 401) error("The server wants a user name and password.")
                if (!r.isSuccessful) error("The server answered ${r.code} ${r.message}.")
                val base = Uri.parse(url)
                val self = (base.path ?: "/").trimEnd('/') // Uri.path is already decoded
                NetBrowser.sortEntries(parse(r.body.string()).mapNotNull { (href, isDir, len) ->
                    val abs = if (href.startsWith("http")) Uri.parse(href) else base.buildUpon().encodedPath(href).build()
                    val path = (abs.path ?: "").trimEnd('/')
                    if (path == self || path.isEmpty()) return@mapNotNull null
                    val name = path.substringAfterLast('/')
                    if (name.startsWith(".")) return@mapNotNull null
                    val kind = when {
                        isDir -> NetEntry.Kind.Folder
                        MediaKinds.isVideo(name) -> NetEntry.Kind.Video
                        MediaKinds.isAudio(name) -> NetEntry.Kind.Audio
                        MediaKinds.isSubtitle(name) -> NetEntry.Kind.Subtitle
                        else -> NetEntry.Kind.Other
                    }
                    NetEntry(name, abs.toString().let { if (isDir && !it.endsWith("/")) "$it/" else it }, isDir, len, kind)
                })
            }
        }
    }

    private fun parse(xml: String): List<Triple<String, Boolean, Long>> {
        val out = ArrayList<Triple<String, Boolean, Long>>()
        val p = Xml.newPullParser().apply { setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, true); setInput(xml.reader()) }
        var href = ""; var dir = false; var len = 0L; var tag = ""
        while (p.next() != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> {
                    tag = p.name
                    when (p.name) { "response" -> { href = ""; dir = false; len = 0 }; "collection" -> dir = true }
                }
                XmlPullParser.TEXT -> when (tag) {
                    "href" -> href += p.text.trim()
                    "getcontentlength" -> len = p.text.trim().toLongOrNull() ?: 0
                }
                XmlPullParser.END_TAG -> { if (p.name == "response" && href.isNotEmpty()) out += Triple(href, dir, len); tag = "" }
            }
        }
        return out
    }

    /** URL libVLC can play: the login goes into the URL's user-info (only ever kept in memory). */
    fun playUrl(url: String, server: Server?): String {
        if (server == null || server.user.isEmpty()) return url
        val u = Uri.parse(url)
        val info = Uri.encode(server.user) + ":" + Uri.encode(server.password)
        return u.buildUpon().encodedAuthority(info + "@" + u.encodedAuthority).build().toString()
    }
}
