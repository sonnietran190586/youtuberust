package com.example.core

import java.net.URI

/**
 * Strict URL sanitizer for incoming `ACTION_SEND` / `ACTION_VIEW` intents and pasted links.
 * Rejects CLI flag injection (leading `-`), control characters, whitespace, and non-HTTP(S) schemes.
 */
object UrlSanitizer {
    fun sanitizeHttpUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isEmpty() || trimmed.length > 4096) return null
        // Extract first http(s) URL if shared text includes a caption around the link.
        val candidate = Regex("""https?://[^\s"'<>]+""", RegexOption.IGNORE_CASE)
            .find(trimmed)
            ?.value
            ?: trimmed
        if (candidate.startsWith("-")) return null
        if (candidate.any { it.isWhitespace() || it.code < 0x20 || it.code == 0x7F }) return null
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.takeIf { it.isNotBlank() && !it.startsWith("-") } ?: return null
        if (host.contains(" ")) return null
        return candidate
    }
}
