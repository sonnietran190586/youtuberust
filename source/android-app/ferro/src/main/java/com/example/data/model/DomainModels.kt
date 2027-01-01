package com.example.data.model

import com.example.core.AppText

enum class DownloadStatus {
    QUEUED,
    DOWNLOADING,
    PAUSED,
    COMPLETED,
    FAILED
}

enum class StreamSource(val label: String) {
    YOUTUBE("YouTube"),
    FACEBOOK("Facebook"),
    OTHER("Khác")
}

object StreamSourceClassifier {
    fun classify(url: String): StreamSource {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
            return StreamSource.OTHER
        }
        val host = trimmed
            .substringAfter("://")
            .substringBefore("/")
            .substringBefore("?")
            .substringBefore("#")
            .substringAfterLast("@") // "https://youtube.com@other.example" goes to other.example
            .substringBefore(":")
            .lowercase()
            .removePrefix("www.")
        return when {
            host == "youtube.com" || host.endsWith(".youtube.com") ||
                host == "youtu.be" || host.endsWith(".youtu.be") ||
                host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com") -> StreamSource.YOUTUBE
            host == "facebook.com" || host.endsWith(".facebook.com") ||
                host == "fb.watch" || host.endsWith(".fb.watch") ||
                host == "fb.com" || host.endsWith(".fb.com") -> StreamSource.FACEBOOK
            else -> StreamSource.OTHER
        }
    }
}

object TitleWordEditor {
    fun splitWords(title: String): List<String> =
        title.trim().split(Regex("\\s+")).filter { it.isNotBlank() }

    fun removeWordAt(title: String, index: Int): String {
        val words = splitWords(title)
        if (index !in words.indices) return words.joinToString(" ")
        return words.filterIndexed { i, _ -> i != index }.joinToString(" ")
    }
}

enum class MediaKind {
    VIDEO,
    AUDIO,
    CLIP
}

enum class YtDlpChannel(
    val displayName: String,
    val githubOwner: String,
    val githubRepo: String
) {
    STABLE("Stable", "yt-dlp", "yt-dlp"),
    NIGHTLY("Nightly", "yt-dlp", "yt-dlp-nightly-builds"),
    MASTER("Master", "yt-dlp", "yt-dlp-master-builds")
}

enum class EngineBackend(val label: String) {
    RUST_JNI("Rust JNI"),
    KOTLIN_NATIVE("Kotlin Native")
}

data class CutRangePlan(
    val startMs: Long,
    val endMs: Long,
    val durationMs: Long,
    val ytDlpSectionArg: String
)

object CutRangeValidator {
    fun validate(startMs: Long, endMs: Long, totalMs: Long): Result<CutRangePlan> {
        val safeStart = startMs.coerceAtLeast(0L)
        val safeEnd = if (totalMs > 0L) endMs.coerceAtMost(totalMs) else endMs
        val clampedStart = if (totalMs > 0L) safeStart.coerceAtMost(totalMs) else safeStart
        if (safeEnd <= clampedStart) {
            return Result.failure(IllegalArgumentException(AppText.t("Điểm kết thúc phải lớn hơn điểm bắt đầu", "The end must be after the start")))
        }
        val duration = safeEnd - clampedStart
        val sectionArg = "*${formatTimestamp(clampedStart)}-${formatTimestamp(safeEnd)}"
        return Result.success(
            CutRangePlan(
                startMs = clampedStart,
                endMs = safeEnd,
                durationMs = duration,
                ytDlpSectionArg = sectionArg
            )
        )
    }

    fun formatTimestamp(ms: Long): String {
        val totalSeconds = (ms.coerceAtLeast(0L)) / 1000L
        val hours = totalSeconds / 3600L
        val minutes = (totalSeconds % 3600L) / 60L
        val seconds = totalSeconds % 60L
        return if (hours > 0L) {
            String.format("%02d:%02d:%02d", hours, minutes, seconds)
        } else {
            String.format("%02d:%02d", minutes, seconds)
        }
    }
}

object YtDlpCommandBuilder {
    fun buildExtractCommand(
        url: String,
        mediaKind: MediaKind,
        threads: Int,
        cutPlan: CutRangePlan? = null,
        formatSelector: String? = null
    ): String {
        val safeThreads = threads.coerceIn(1, 8)
        val parts = mutableListOf("yt-dlp", "--dump-json")
        val customFmt = formatSelector?.trim()?.takeIf { it.isNotEmpty() }
        if (customFmt != null) {
            parts += listOf("-f", customFmt)
        } else if (mediaKind == MediaKind.AUDIO) {
            parts += listOf("-f", "bestaudio/best")
        }
        parts += listOf("-N", safeThreads.toString())
        if (cutPlan != null) {
            parts += listOf("--download-sections", cutPlan.ytDlpSectionArg)
        }
        parts += url.trim()
        return parts.joinToString(" ")
    }
}

object FormatUtils {
    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val kb = 1024.0
        val mb = kb * 1024.0
        val gb = mb * 1024.0
        return when {
            bytes >= gb -> String.format("%.2f GB", bytes / gb)
            bytes >= mb -> String.format("%.1f MB", bytes / mb)
            bytes >= kb -> String.format("%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 KB/s"
        val mb = 1024.0 * 1024.0
        val kb = 1024.0
        return when {
            bytesPerSec >= mb -> String.format("%.1f MB/s", bytesPerSec / mb)
            else -> String.format("%.0f KB/s", bytesPerSec / kb)
        }
    }

    fun extractTitleFromUrl(url: String): String {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) && !trimmed.startsWith("https://", ignoreCase = true)) {
            return ""
        }
        val withoutScheme = trimmed.substringAfter("://")
        val host = withoutScheme.substringBefore("/").substringBefore("?").substringBefore("#").trim()
        if (host.isBlank() || !host.contains('.')) {
            return ""
        }
        val clean = trimmed.substringBefore("?").substringBefore("#").trimEnd('/')
        val pathPart = clean.substringAfter("://").substringAfter("/", missingDelimiterValue = "")
        val segment = pathPart.substringAfterLast('/')
        val cleanHost = host.lowercase().removePrefix("www.")
        val shortlinkHosts = setOf("youtu.be", "fb.watch")
        val ignoredSegments = setOf("watch", "shorts", "reel", "reels", "video", "videos", "embed", "live", "share")
        return if (
            cleanHost !in shortlinkHosts &&
            segment.isNotBlank() &&
            segment.length <= 80 &&
            segment.lowercase() !in ignoredSegments &&
            !segment.contains("://")
        ) {
            segment.replace('_', ' ').replace('-', ' ')
        } else {
            AppText.t("Tệp từ $host", "File from $host")
        }
    }

    fun isGenericFallbackTitle(title: String): Boolean {
        val t = title.trim()
        return t.isBlank() ||
            t.equals("http", ignoreCase = true) ||
            t.equals("https", ignoreCase = true) ||
            t.equals("Media", ignoreCase = true) ||
            t.equals("YoutubeRust Media", ignoreCase = true) ||
            t.equals("Luồng trực tuyến", ignoreCase = true) ||
            t.equals("Online stream", ignoreCase = true) ||
            t.startsWith("Tệp từ ") ||
            t.startsWith("File from ")
    }

    fun sanitizeFileName(title: String, ext: String, suffix: String = ""): String {
        val cleanExt = ext.trim().trimStart('.').ifBlank { "mp4" }
        val base = title
            .trim()
            .replace(Regex("[\\\\/:*?\"<>|\\r\\n\\t]+"), "_")
            .replace(Regex("\\s+"), " ")
            .replace(Regex("_+"), "_")
            .trim(' ', '.', '_')
            .take(72)
            .ifBlank { "ferrodl_media" }
        val cleanSuffix = suffix.trim()
        return if (cleanSuffix.isNotEmpty()) {
            "${base}_${cleanSuffix}.$cleanExt"
        } else {
            "$base.$cleanExt"
        }
    }
}
