package com.reel.player.data

/** File types Reel shows when browsing folders and shares. libVLC (FFmpeg) decodes all of these. */
object MediaKinds {
    val video = setOf(
        "mkv", "mk3d", "mp4", "m4v", "mov", "qt", "avi", "wmv", "asf", "flv", "f4v", "webm", "ts", "m2ts", "mts", "m2t",
        "tp", "trp", "vob", "mpg", "mpeg", "mpe", "m1v", "m2v", "mp2v", "3gp", "3g2", "ogv", "ogm", "divx", "xvid", "rm",
        "rmvb", "dv", "mxf", "nut", "evo", "wtv", "dvr-ms", "y4m", "h264", "h265", "264", "265", "hevc", "av1", "ivf",
        "iso", "img", "bik", "amv", "m3u8", "mpd", "vro", "gxf", "nsv", "ifo",
    )
    val audio = setOf(
        "flac", "alac", "wav", "wave", "aiff", "aif", "aifc", "ape", "wv", "tta", "tak", "dsf", "dff", "mka", "mp3", "aac",
        "m4a", "m4b", "ogg", "oga", "opus", "wma", "ac3", "eac3", "ec3", "dts", "dtshd", "thd", "truehd", "mlp", "mpc",
        "amr", "au", "caf", "mid", "midi", "mod", "s3m", "xm", "it", "spx", "w64", "rf64", "shn", "ra",
    )
    val subtitle = setOf("srt", "ass", "ssa", "sub", "idx", "vtt", "smi", "sami", "sup", "txt", "usf", "ttml", "dfxp", "lrc", "mpl", "jss")
    val playlist = setOf("m3u", "pls", "xspf", "cue")

    fun ext(name: String) = name.substringAfterLast('.', "").lowercase()
    fun isVideo(name: String) = ext(name) in video
    fun isAudio(name: String) = ext(name) in audio
    fun isPlayable(name: String) = ext(name).let { it in video || it in audio || it in playlist }
    fun isSubtitle(name: String) = ext(name) in subtitle
}

object Fmt {
    fun time(ms: Long): String {
        if (ms < 0) return "--:--"
        val s = ms / 1000; val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, sec) else "%d:%02d".format(m, sec)
    }

    fun size(b: Long): String = when {
        b <= 0 -> ""
        b < 1024 * 1024 -> "%.0f KB".format(b / 1024.0)
        b < 1024L * 1024 * 1024 -> "%.0f MB".format(b / 1048576.0)
        else -> "%.2f GB".format(b / 1073741824.0)
    }

    fun res(w: Int, h: Int): String = when {
        w <= 0 || h <= 0 -> ""
        h > w -> res(h, w) // a vertical 1080 x 1920 clip is 1080p too
        w >= 7000 || h >= 4000 -> "8K"
        w >= 3800 || h >= 2100 -> "4K"
        w >= 2500 || h >= 1400 -> "1440p"
        w >= 1900 || h >= 1000 -> "1080p"
        w >= 1200 || h >= 700 -> "720p"
        else -> "${h}p"
    }

    /** 950 → "950", 23200 → "23.2K", 851632 → "852K", 1001292 → "1.0M" */
    fun compact(n: Int): String = when {
        n < 1000 -> n.toString()
        n < 100_000 -> String.format(java.util.Locale.US, "%.1fK", n / 1000.0).replace(".0K", "K")
        n < 1_000_000 -> "${(n + 500) / 1000}K"
        else -> String.format(java.util.Locale.US, "%.1fM", n / 1_000_000.0)
    }

    fun ago(t: Long): String {
        if (t <= 0) return ""
        val d = (System.currentTimeMillis() - t) / 1000
        return when {
            d < 60 -> "Just now"
            d < 3600 -> "${d / 60} min ago"
            d < 86400 -> "${d / 3600} h ago"
            d < 86400 * 7 -> "${d / 86400} d ago"
            else -> java.text.SimpleDateFormat("d MMM", java.util.Locale.getDefault()).format(java.util.Date(t))
        }
    }

    fun channels(n: Int) = when (n) { 0 -> ""; 1 -> "Mono"; 2 -> "Stereo"; 6 -> "5.1"; 7 -> "6.1"; 8 -> "7.1"; else -> "$n ch" }
}
