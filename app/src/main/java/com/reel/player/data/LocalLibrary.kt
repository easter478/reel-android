package com.reel.player.data

import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.provider.MediaStore
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class LocalItem(
    val uri: Uri,
    val name: String,
    val path: String?,
    val duration: Long,
    val size: Long,
    val added: Long,
    val width: Int,
    val height: Int,
    val folder: String,
    val folderPath: String,
    val audio: Boolean,
    val artist: String? = null,
    /** Set for videos on a saved network server. */
    val serverId: String? = null,
) {
    val title: String get() = name.substringBeforeLast('.')
    /** What the player opens: a file path when we have one (lets libVLC find sidecar subtitles), else the content uri. */
    val playUri: String get() = path?.let { "file://" + Uri.encode(it, "/") } ?: uri.toString()
}

data class LocalFolder(val path: String, val name: String, val items: List<LocalItem>) {
    val videos get() = items.count { !it.audio }
    val tracks get() = items.count { it.audio }
}

/** Videos on the phone, read from MediaStore. Reel is a video player: music on the phone isn't listed. */
object LocalLibrary {
    var videos by mutableStateOf<List<LocalItem>>(emptyList()); private set
    var music by mutableStateOf<List<LocalItem>>(emptyList()); private set
    var loaded by mutableStateOf(false); private set

    val folders: List<LocalFolder>
        get() = (videos + music).groupBy { it.folderPath }
            .map { (p, list) -> LocalFolder(p, list.first().folder, list.sortedBy { it.name.lowercase() }) }
            .sortedBy { it.name.lowercase() }

    suspend fun refresh(ctx: Context) = withContext(Dispatchers.IO) {
        val v = query(ctx, MediaStore.Video.Media.EXTERNAL_CONTENT_URI, audio = false)
        val a = emptyList<LocalItem>()
        withContext(Dispatchers.Main) { videos = v; music = a; loaded = true }
    }

    private fun query(ctx: Context, base: Uri, audio: Boolean): List<LocalItem> {
        val cols = mutableListOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.WIDTH,
            MediaStore.MediaColumns.HEIGHT, MediaStore.MediaColumns.BUCKET_DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.DATA,
        )
        if (audio) cols += MediaStore.Audio.AudioColumns.ARTIST
        val out = ArrayList<LocalItem>()
        runCatching {
            ctx.contentResolver.query(base, cols.toTypedArray(), null, null, "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
                val iId = c.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val iName = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val iDur = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DURATION)
                val iSize = c.getColumnIndexOrThrow(MediaStore.MediaColumns.SIZE)
                val iAdded = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATE_ADDED)
                val iW = c.getColumnIndexOrThrow(MediaStore.MediaColumns.WIDTH)
                val iH = c.getColumnIndexOrThrow(MediaStore.MediaColumns.HEIGHT)
                val iBucket = c.getColumnIndexOrThrow(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                val iRel = c.getColumnIndexOrThrow(MediaStore.MediaColumns.RELATIVE_PATH)
                val iData = c.getColumnIndexOrThrow(MediaStore.MediaColumns.DATA)
                val iArtist = if (audio) c.getColumnIndex(MediaStore.Audio.AudioColumns.ARTIST) else -1
                while (c.moveToNext()) {
                    val id = c.getLong(iId)
                    val name = c.getString(iName) ?: continue
                    val rel = c.getString(iRel) ?: ""
                    out += LocalItem(
                        uri = ContentUris.withAppendedId(base, id), name = name, path = c.getString(iData),
                        duration = c.getLong(iDur), size = c.getLong(iSize), added = c.getLong(iAdded) * 1000,
                        width = c.getInt(iW), height = c.getInt(iH),
                        folder = c.getString(iBucket) ?: rel.trimEnd('/').substringAfterLast('/').ifEmpty { "Phone" },
                        folderPath = rel, audio = audio,
                        artist = if (iArtist >= 0) c.getString(iArtist)?.takeIf { it != "<unknown>" } else null,
                    )
                }
            }
        }
        return out
    }

    fun sorted(list: List<LocalItem>, sort: LibSort) = when (sort) {
        LibSort.Date -> list.sortedByDescending { it.added }
        LibSort.Name -> list.sortedBy { it.name.lowercase() }
        LibSort.Size -> list.sortedByDescending { it.size }
        LibSort.Length -> list.sortedByDescending { it.duration }
    }
}
