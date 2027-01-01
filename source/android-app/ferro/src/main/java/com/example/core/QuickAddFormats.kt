package com.example.core

import com.example.data.model.MediaKind

/** The picture and sound a pasted link offers, and what a choice of them means for the download. Playing follows the quality in Settings. */
object QuickAddFormats {
    private const val DIRECT = "[protocol^=http][protocol!=http_dash_segments][protocol!=m3u8_native][protocol!=m3u8]"
    private val SOUND_GRADES = setOf("ultralow", "low", "medium", "high")

    /** One per size, the one with the highest bitrate. */
    fun pictures(formats: List<ParsedYtDlpFormat>): List<ParsedYtDlpFormat> =
        formats.filter { it.hasVideo && isDirect(it) }
            .groupBy { size(it) }
            .map { (_, same) -> same.maxBy { it.tbr ?: 0.0 } }
            .sortedByDescending { size(it) }

    /** Every grade of the original sound, then one of each dubbed track. */
    fun sounds(formats: List<ParsedYtDlpFormat>): List<ParsedYtDlpFormat> {
        val all = formats
            .filter { it.hasAudio && !it.hasVideo && isDirect(it) && !it.formatNote.contains("DRC") }
            .distinctBy { it.formatId }
            .sortedByDescending { it.tbr ?: 0.0 }
        val (original, dubbed) = all.partition { trackName(it).isEmpty() || trackName(it).contains("original") }
        return original + dubbed.distinctBy { trackName(it) }.sortedBy { trackName(it) }
    }

    fun pictureLabel(format: ParsedYtDlpFormat): String {
        val size = size(format).takeIf { it > 0 } ?: return format.formatNote.ifBlank { format.formatId }
        return "${size}p" + (format.fps?.takeIf { it > 31 }?.toInt()?.toString() ?: "")
    }

    fun soundLabel(format: ParsedYtDlpFormat): String {
        val grade = format.tbr?.takeIf { it > 0 }?.let { "${it.toInt()} kbps" }
        val track = trackName(format).removeSuffix(" (default)")
        return listOfNotNull(track.ifEmpty { null }, grade, format.ext.uppercase()).joinToString(" • ")
    }

    /** What yt-dlp is asked for; null leaves the app's usual choice. */
    fun selector(kind: MediaKind, picture: ParsedYtDlpFormat?, sound: ParsedYtDlpFormat?): String? = when {
        kind == MediaKind.AUDIO -> sound?.formatId
        picture == null -> sound?.let { "bestvideo$DIRECT+${it.formatId}/best" }
        picture.hasAudio -> picture.formatId
        sound != null -> "${picture.formatId}+${sound.formatId}"
        else -> "${picture.formatId}+bestaudio$DIRECT/${picture.formatId}+bestaudio/best"
    }

    /** [media] was looked up as a video: its sound alone, or null when picture and sound are one file. */
    fun soundOnly(media: ParsedYtDlpMedia): ParsedYtDlpMedia? = media.dashAudioFormat?.let {
        media.copy(
            streamUrl = it.url,
            ext = it.ext,
            httpHeaders = it.httpHeaders.ifEmpty { media.httpHeaders },
            requestedFormats = emptyList(),
            isDash = false
        )
    }

    /** The short side, so an upright 1080×1920 video is 1080p like a lying one. */
    internal fun size(format: ParsedYtDlpFormat): Int {
        val height = format.height ?: 0
        return format.width?.takeIf { it > 0 }?.let { minOf(it, height) } ?: height
    }

    /** Playlists stall on YouTube and cannot be downloaded. */
    internal fun isDirect(format: ParsedYtDlpFormat): Boolean =
        format.url.isNotBlank() && !format.protocol.contains("m3u8") && format.protocol != "http_dash_segments" &&
            !YtDlpExtractorEngine.isM3u8Url(format.url)

    /** YouTube writes "Vietnamese, medium" for a dubbed track and only "medium" where there is one sound. */
    private fun trackName(format: ParsedYtDlpFormat): String {
        val parts = format.formatNote.split(", ")
        return if (parts.size > 1 && parts.last() in SOUND_GRADES) parts.dropLast(1).joinToString(", ") else ""
    }
}
