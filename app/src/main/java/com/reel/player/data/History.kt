package com.reel.player.data

import android.content.Context
import androidx.compose.runtime.mutableStateListOf
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class Watched(
    val uri: String,
    val title: String,
    val position: Long,
    val length: Long,
    val lastPlayed: Long,
    val serverId: String? = null,
    val audioOnly: Boolean = false,
) {
    val progress: Float get() = if (length > 0) (position.toFloat() / length).coerceIn(0f, 1f) else 0f
    val finished: Boolean get() = length > 0 && position > length - 15_000
}

/** Recently played items + resume positions (filesDir/history.json, newest first, max 300). */
object History {
    private lateinit var file: File
    val items = mutableStateListOf<Watched>()

    fun init(c: Context) {
        file = File(c.filesDir, "history.json")
        runCatching {
            val a = JSONArray(file.readText())
            for (i in 0 until a.length()) a.getJSONObject(i).let { o ->
                items += Watched(o.getString("uri"), o.optString("title"), o.optLong("pos"), o.optLong("len"),
                    o.optLong("at"), o.optString("server").ifEmpty { null }, o.optBoolean("audio"))
            }
        }
    }

    private fun save() {
        val a = JSONArray()
        items.take(300).forEach { w ->
            a.put(JSONObject().apply {
                put("uri", w.uri); put("title", w.title); put("pos", w.position); put("len", w.length)
                put("at", w.lastPlayed); put("server", w.serverId ?: ""); put("audio", w.audioOnly)
            })
        }
        runCatching { file.writeText(a.toString()) }
    }

    fun get(uri: String) = items.firstOrNull { it.uri == uri }

    /** Where to resume [uri], or 0 when it was finished / barely started. */
    fun resumeAt(uri: String): Long {
        val w = get(uri) ?: return 0
        return if (w.finished || w.position < 5_000) 0 else w.position
    }

    fun record(w: Watched) {
        items.removeAll { it.uri == w.uri }
        items.add(0, w)
        while (items.size > 300) items.removeAt(items.lastIndex)
        save()
    }

    fun remove(uri: String) { items.removeAll { it.uri == uri }; save() }
    fun clear() { items.clear(); save() }

    /** Started but not finished, for the "Continue watching" row. */
    fun continueWatching() = items.filter { !it.finished && it.position >= 5_000 }.take(20)
}
