package com.reel.player.data

import android.content.Context
import android.net.Uri
import androidx.compose.runtime.mutableStateListOf
import com.reel.player.net.plainName
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class Proto(val label: String, val blurb: String) {
    SMB("SMB", "Windows shares and most NAS boxes"),
    NFS("NFS", "Linux / Unix exports"),
    WEBDAV("WebDAV", "WebDAV folders over http or https"),
    DLNA("DLNA", "Media servers found on your network"),
}

data class Server(
    val id: String = UUID.randomUUID().toString(),
    val proto: Proto,
    val name: String,
    val host: String,
    /** SMB: share[/folder]; NFS: export path; WebDAV: path; DLNA: full upnp:// uri. */
    val path: String = "",
    val user: String = "",
    val domain: String = "",
    val port: Int = 0,
    val https: Boolean = true,
    val sealedPassword: String = "",
) {
    val password: String get() = SecretBox.open(sealedPassword)

    fun rootUri(): String = when (proto) {
        Proto.SMB -> "smb://${hostPort()}/${path.trim('/')}".trimEnd('/') + "/"
        Proto.NFS -> "nfs://${hostPort()}/${path.trim('/')}".trimEnd('/') + "/"
        Proto.WEBDAV -> "${if (https) "https" else "http"}://${hostPort()}/${path.trim('/')}".trimEnd('/') + "/"
        Proto.DLNA -> path
    }

    private fun hostPort() = if (port > 0) "$host:$port" else host

    /**
     * What people type for a Windows share, put in its place: \\nas\Films or smb://nas/Films in the address box, back slashes, or the
     * computer's name in front of the share. [names]: what this address is called on the network.
     */
    fun tidied(names: List<String>): Server {
        if (proto != Proto.SMB) return this
        val typed = host.replace('\\', '/').replaceFirst(Regex("^smb:", RegexOption.IGNORE_CASE), "").trim('/')
        val h = typed.substringBefore('/')
        val parts = (typed.substringAfter('/', "") + "/" + path.replace('\\', '/')).split('/').filter { it.isNotBlank() }
        val named = parts.size > 1 && (names + h).any { it.equals(parts[0], true) }
        return copy(host = h, path = (if (named) parts.drop(1) else parts).joinToString("/"))
    }

    /** Does a browsed/played uri belong to this server (so its login applies)? */
    fun owns(uri: String): Boolean = runCatching {
        val u = Uri.parse(uri)
        val scheme = u.scheme ?: return false
        val want = when (proto) { Proto.SMB -> "smb"; Proto.NFS -> "nfs"; Proto.WEBDAV -> if (https) "https" else "http"; Proto.DLNA -> "upnp" }
        scheme == want && u.host.equals(host, ignoreCase = true)
    }.getOrDefault(false)

    fun toJson() = JSONObject().apply {
        put("id", id); put("proto", proto.name); put("name", name); put("host", host); put("path", path)
        put("user", user); put("domain", domain); put("port", port); put("https", https); put("pw", sealedPassword)
    }

    companion object {
        fun fromJson(o: JSONObject) = Server(
            id = o.getString("id"), proto = Proto.valueOf(o.getString("proto")), name = o.optString("name"),
            host = o.optString("host"), path = o.optString("path"), user = o.optString("user"),
            domain = o.optString("domain"), port = o.optInt("port"), https = o.optBoolean("https", true),
            sealedPassword = o.optString("pw"),
        )
    }
}

/** Saved network servers. Logins are sealed with [SecretBox]. */
object Servers {
    private lateinit var ctx: Context
    val list = mutableStateListOf<Server>()

    fun init(c: Context) {
        ctx = c
        val raw = c.getSharedPreferences("servers", Context.MODE_PRIVATE).getString("list", "[]") ?: "[]"
        runCatching { val a = JSONArray(raw); for (i in 0 until a.length()) list += Server.fromJson(a.getJSONObject(i)) }
    }

    private fun save() {
        val a = JSONArray(); list.forEach { a.put(it.toJson()) }
        ctx.getSharedPreferences("servers", Context.MODE_PRIVATE).edit().putString("list", a.toString()).apply()
    }

    fun upsert(s: Server) {
        val i = list.indexOfFirst { it.id == s.id }
        list.getOrNull(i)?.let { o -> if (o.rootUri() != s.rootUri() || o.user != s.user || o.domain != s.domain || o.password != s.password) NetLibrary.changed(s.id) }
        if (i >= 0) list[i] = s else list += s
        save()
    }

    fun remove(id: String) { NetLibrary.forget(id); list.removeAll { it.id == id }; save() }
    fun byId(id: String?) = list.firstOrNull { it.id == id }
    /** The saved server whose address is exactly this folder. */
    fun at(uri: String): Server? { val k = key(uri); return list.firstOrNull { key(it.rootUri()) == k } }
    private fun key(uri: String) = plainName(uri).trimEnd('/').lowercase()

    /**
     * A folder found while browsing, as a server of its own: same computer and login ([from]), its path as it came (still
     * %-encoded, so names with spaces or symbols keep working). Null for media servers (DLNA), which have no folders to save.
     */
    fun fromFolder(uri: String, name: String, from: Server?): Server? {
        val u = Uri.parse(uri); val host = u.host ?: return null
        val proto = when (u.scheme) { "smb" -> Proto.SMB; "nfs" -> Proto.NFS; "http", "https" -> Proto.WEBDAV; else -> return null }
        val title = plainName(name).ifBlank { host }
        return Server(proto = proto, name = if (list.none { it.name.equals(title, true) }) title else "$title (${from?.name ?: host})",
            host = host, path = u.encodedPath.orEmpty().trim('/'), port = u.port.coerceAtLeast(0), https = u.scheme != "http",
            user = from?.user.orEmpty(), domain = from?.domain.orEmpty(), sealedPassword = from?.sealedPassword.orEmpty())
    }
    /** The saved server a link belongs to: the closest address when one computer is saved more than once. */
    fun forUri(uri: String) = list.filter { it.owns(uri) }.let { l -> l.filter { uri.startsWith(it.rootUri(), true) }.maxByOrNull { it.rootUri().length } ?: l.firstOrNull() }
}
