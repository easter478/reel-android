package com.reel.player.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.MediaCodecInfo.CodecProfileLevel
import android.media.MediaCodecList
import android.os.Build
import android.view.Display

/**
 * What this device can decode. Hardware = the TV's own video chip (smooth, low power, needed for 4K);
 * software = libVLC's decoders (FFmpeg, dav1d) on the CPU, which play nearly everything but get slow at high
 * resolutions on TV boxes. Used by Settings › Codecs and by the player's "why didn't this play" message.
 */
object Codecs {
    enum class Level { Hardware, Software, None }

    class Video(val name: String, val mime: String, val hw: Boolean, val hw4k: Boolean, val hw10bit: Boolean, val hwMax: String?,
                val software: Boolean, val note: String? = null) {
        val level get() = if (hw) Level.Hardware else if (software) Level.Software else Level.None
    }
    class Row(val name: String, val level: Level, val detail: String)

    private class Def(val name: String, val mime: String, val tenBit: IntArray, val software: Boolean, val note: String? = null)
    private val defs = listOf(
        Def("H.264 (AVC)", "video/avc", intArrayOf(CodecProfileLevel.AVCProfileHigh10), true),
        Def("HEVC (H.265)", "video/hevc", intArrayOf(CodecProfileLevel.HEVCProfileMain10, CodecProfileLevel.HEVCProfileMain10HDR10), true),
        Def("AV1", "video/av01", intArrayOf(2 /* AV1ProfileMain10 */, 0x1000, 0x2000), true),
        Def("VP9", "video/x-vnd.on2.vp9", intArrayOf(CodecProfileLevel.VP9Profile2, CodecProfileLevel.VP9Profile2HDR), true),
        Def("VP8", "video/x-vnd.on2.vp8", intArrayOf(), true),
        Def("MPEG-2", "video/mpeg2", intArrayOf(), true),
        Def("MPEG-4 (DivX/Xvid)", "video/mp4v-es", intArrayOf(), true),
        Def("VC-1 (WMV)", "video/wvc1", intArrayOf(), true),
        Def("Dolby Vision", "video/dolby-vision", intArrayOf(), false, "Without a Dolby Vision decoder Reel plays the HDR10 or SDR base picture; profile 5 files then show wrong colours"),
    )

    private var cache: List<Video>? = null

    fun video(): List<Video> = cache ?: run {
        val infos = runCatching { MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.filter { !it.isEncoder } }.getOrDefault(emptyList())
        defs.map { d ->
            val decs = infos.filter { info -> info.supportedTypes.any { it.equals(d.mime, true) } && isHardware(info) }
            var hw4k = false; var tenBit = false; var maxW = 0; var maxH = 0
            for (info in decs) runCatching {
                val caps = info.getCapabilitiesForType(d.mime)
                caps.videoCapabilities?.let { v ->
                    if (v.isSizeSupported(3840, 2160)) hw4k = true
                    if (v.supportedWidths.upper * v.supportedHeights.upper > maxW * maxH) { maxW = v.supportedWidths.upper; maxH = v.supportedHeights.upper }
                }
                if (caps.profileLevels.any { it.profile in d.tenBit }) tenBit = true
            }
            Video(d.name, d.mime, decs.isNotEmpty(), hw4k, tenBit, if (maxW > 0) "${maxW}×${maxH}" else null, d.software, d.note)
        }.also { cache = it }
    }

    private fun isHardware(info: android.media.MediaCodecInfo): Boolean {
        if (Build.VERSION.SDK_INT >= 29) return info.isHardwareAccelerated && !info.isSoftwareOnly
        val n = info.name.lowercase()
        return !(n.startsWith("omx.google.") || n.startsWith("c2.android.") || n.contains(".sw.") || n.startsWith("omx.ffmpeg"))
    }

    /** HDR formats the screen (or the TV behind the HDMI box) accepts. */
    fun hdr(ctx: Context): List<Row> {
        @Suppress("DEPRECATION")
        val disp = (ctx.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager).getDisplay(Display.DEFAULT_DISPLAY)
        @Suppress("DEPRECATION")
        val types = runCatching { disp?.hdrCapabilities?.supportedHdrTypes?.toSet() }.getOrNull() ?: emptySet()
        fun r(name: String, t: Int) = Row(name, if (t in types) Level.Hardware else Level.None, if (t in types) "The screen accepts it" else "The screen doesn't report it")
        val mode = disp?.mode
        return listOfNotNull(
            mode?.let { Row("Screen", Level.Hardware, "${it.physicalWidth}×${it.physicalHeight} at ${"%.0f".format(it.refreshRate)} Hz") },
            r("HDR10", Display.HdrCapabilities.HDR_TYPE_HDR10),
            r("HLG", Display.HdrCapabilities.HDR_TYPE_HLG),
            if (Build.VERSION.SDK_INT >= 29) r("HDR10+", Display.HdrCapabilities.HDR_TYPE_HDR10_PLUS) else null,
            r("Dolby Vision", Display.HdrCapabilities.HDR_TYPE_DOLBY_VISION),
        )
    }

    /** Audio: libVLC decodes all of these itself; "passthrough" = the soundbar or receiver can take it untouched over HDMI. */
    fun audio(ctx: Context): List<Row> {
        val enc = hdmiEncodings(ctx)
        fun row(name: String, vararg e: Int) = Row(name, Level.Software,
            "Plays (Reel decodes it)" + when {
                e.isEmpty() -> ""
                e.any { it in enc } -> " · passthrough to your soundbar or receiver: yes"
                enc.isEmpty() -> " · passthrough: the HDMI device didn't report its formats"
                else -> " · passthrough: not supported by the HDMI device"
            })
        return listOf(
            row("AAC"), row("MP3"), row("FLAC / ALAC / PCM"), row("Opus / Vorbis"),
            row("Dolby Digital (AC-3)", AudioFormat.ENCODING_AC3),
            row("Dolby Digital+ (E-AC-3)", AudioFormat.ENCODING_E_AC3),
            row("Dolby Atmos (in DD+)", if (Build.VERSION.SDK_INT >= 28) AudioFormat.ENCODING_E_AC3_JOC else -1),
            row("Dolby TrueHD", if (Build.VERSION.SDK_INT >= 25) AudioFormat.ENCODING_DOLBY_TRUEHD else -1),
            row("DTS", AudioFormat.ENCODING_DTS),
            row("DTS-HD", AudioFormat.ENCODING_DTS_HD),
        )
    }

    private fun hdmiEncodings(ctx: Context): Set<Int> {
        val out = HashSet<Int>()
        runCatching {
            val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
                it.type == AudioDeviceInfo.TYPE_HDMI || it.type == AudioDeviceInfo.TYPE_HDMI_ARC || (Build.VERSION.SDK_INT >= 31 && it.type == AudioDeviceInfo.TYPE_HDMI_EARC)
            }.forEach { d -> out += d.encodings.toList() }
        }
        runCatching {
            ctx.registerReceiver(null, IntentFilter(AudioManager.ACTION_HDMI_AUDIO_PLUG))?.getIntArrayExtra(AudioManager.EXTRA_ENCODINGS)?.let { out += it.toList() }
        }
        return out
    }

    /**
     * Can this device decode a video stream of [codec] (a name from the player, e.g. "HEVC") at [w]×[h], [tenBit]?
     * Returns the level and a sentence for the "couldn't play" message, or null when the codec isn't known here.
     */
    fun verdict(codec: String, w: Int, h: Int, tenBit: Boolean): Pair<Level, String>? {
        val key = codec.lowercase()
        val v = video().firstOrNull { val n = it.name.lowercase(); n.startsWith(key) || n.contains("($key)") || (key == "mpeg-4" && n.startsWith("mpeg-4")) } ?: return null
        val big = w * h > 1920 * 1088
        val what = "${codec}${if (tenBit) " 10-bit" else ""}${if (w > 0) " ${w}×${h}" else ""}"
        return when {
            v.hw && (!big || v.hw4k) && (!tenBit || v.hw10bit) -> Level.Hardware to "This TV decodes $what in hardware, so the format isn't the problem."
            v.software && v.hw -> Level.Software to "This TV's video chip can't decode $what${if (big && !v.hw4k) " (it stops at ${v.hwMax ?: "HD"})" else if (tenBit) " (no 10-bit support)" else ""}, so Reel has to use the processor, which is too slow for it."
            v.software -> Level.Software to "This TV has no hardware decoder for ${codec}, so Reel decodes $what on the processor${if (big) ", which is usually too slow for 4K" else ""}."
            else -> Level.None to "This TV can't decode $what."
        }
    }
}
