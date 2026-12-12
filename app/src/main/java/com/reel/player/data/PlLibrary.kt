package com.reel.player.data

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Favourites and resume spots for playlist items. Kept per playlist, keyed by kind + title (titles survive a
 * playlist update; links with logins in them may not). The file is sealed with Reel's data key, so what you
 * watch and star stays private, the same as the playlists themselves.
 */
object PlLibrary {
    /** Where a movie or episode was left. [len] 0 = unknown length. */
    data class Spot(val pos: Long, val len: Long, val at: Long, val kind: Int) {
        val fraction get() = if (len > 0) (pos.toFloat() / len).coerceIn(0f, 1f) else 0f
        val finished get() = len > 0 && pos >= len * 0.95f
        /** Worth resuming: past the first minute and not at the credits. */
        val partial get() = pos > 60_000 && !finished
    }

    /** Bumped on every change so lists recompose. */
    var version by mutableIntStateOf(0); private set

    private val favs = HashMap<String, LinkedHashSet<String>>() // playlist → "kind|title"
    private val spots = HashMap<String, LinkedHashMap<String, Spot>>() // playlist → title → spot
    private lateinit var file: File
    private val main = Handler(Looper.getMainLooper())
    private const val MAX_SPOTS = 600

    private fun favKey(kind: Int, title: String) = "$kind|$title"

    fun init(c: Context) {
        file = File(c.filesDir, "pllibrary.bin")
        if (!file.exists()) return
        runCatching {
            val o = JSONObject(String(SecretBox.openBytes(file.readBytes()) ?: return))
            o.optJSONObject("favs")?.let { f -> f.keys().forEach { pl -> val a = f.getJSONArray(pl); favs[pl] = LinkedHashSet<String>().apply { for (i in 0 until a.length()) add(a.getString(i)) } } }
            o.optJSONObject("spots")?.let { s -> s.keys().forEach { pl ->
                val m = LinkedHashMap<String, Spot>(); val a = s.getJSONArray(pl)
                for (i in 0 until a.length()) { val e = a.getJSONObject(i); m[e.getString("t")] = Spot(e.getLong("p"), e.optLong("l"), e.optLong("a"), e.optInt("k")) }
                spots[pl] = m
            } }
        }
    }

    fun isFav(pl: String, kind: Int, title: String) = favs[pl]?.contains(favKey(kind, title)) == true
    fun favCount(pl: String, kind: Int) = favs[pl]?.count { it.startsWith("$kind|") } ?: 0

    /** Returns true when it's now a favourite. */
    fun toggleFav(pl: String, kind: Int, title: String): Boolean {
        val set = favs.getOrPut(pl) { LinkedHashSet() }
        val k = favKey(kind, title)
        val on = if (set.remove(k)) false else { set.add(k); true }
        changed(); return on
    }

    fun spot(pl: String, title: String): Spot? = spots[pl]?.get(title)

    /** Titles started but not finished, most recent first. */
    fun inProgress(pl: String, kind: Int): List<String> =
        spots[pl]?.entries?.filter { it.value.kind == kind && it.value.partial }?.sortedByDescending { it.value.at }?.map { it.key }.orEmpty()

    fun record(pl: String, title: String, kind: Int, pos: Long, len: Long) {
        if (pos <= 0 && len <= 0) return
        val m = spots.getOrPut(pl) { LinkedHashMap() }
        m.remove(title); m[title] = Spot(pos, len, System.currentTimeMillis(), kind)
        while (m.size > MAX_SPOTS) m.remove(m.keys.first())
        changed()
    }

    fun forget(pl: String, title: String) { if (spots[pl]?.remove(title) != null) changed() }
    fun forgetPlaylist(pl: String) { favs.remove(pl); spots.remove(pl); changed() }

    private val writer = Runnable {
        val o = JSONObject()
            .put("favs", JSONObject().apply { favs.forEach { (pl, s) -> put(pl, JSONArray(s.toList())) } })
            .put("spots", JSONObject().apply { spots.forEach { (pl, m) ->
                put(pl, JSONArray().apply { m.forEach { (t, s) -> put(JSONObject().put("t", t).put("p", s.pos).put("l", s.len).put("a", s.at).put("k", s.kind)) } })
            } })
        val bytes = SecretBox.sealBytes(o.toString().toByteArray())
        Thread { runCatching { val tmp = File(file.path + ".tmp"); tmp.writeBytes(bytes); tmp.renameTo(file) } }.start()
    }

    private fun changed() {
        version++
        // the player saves every few seconds: write at most once every 2 s
        main.removeCallbacks(writer); main.postDelayed(writer, 2000)
    }
}
