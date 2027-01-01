package com.example.core

/**
 * The "Auto" quality: a stream opens in its largest size at the lowest bitrate. Each time the network
 * falls behind it goes one rung down: the next size at its highest bitrate, then that size's lower ones.
 */
object AutoQuality {
    /** The owner's phone plays 1440p at a clean 60 fps and 4K at about 40; 4K stays a choice by hand. */
    private const val LARGEST_START = 1440

    fun start(formats: List<ParsedYtDlpFormat>): ParsedYtDlpFormat? {
        val rungs = rungs(formats)
        val size = (rungs.firstOrNull { QuickAddFormats.size(it) <= LARGEST_START } ?: rungs.lastOrNull())?.let(QuickAddFormats::size)
        val top = rungs.filter { QuickAddFormats.size(it) == size }
        return top.filter { rate(it) > 0 }.minByOrNull(::rate) ?: top.firstOrNull()
    }

    /** The rung under [currentId]; null at the bottom. A smaller size can need more data, so heavier ones are passed over. */
    fun next(formats: List<ParsedYtDlpFormat>, currentId: String?): ParsedYtDlpFormat? {
        val current = formats.firstOrNull { it.formatId == currentId } ?: return null
        val size = QuickAddFormats.size(current)
        return rungs(formats).firstOrNull {
            if (rate(it) > 0 && rate(current) > 0) QuickAddFormats.size(it) <= size && rate(it) < rate(current)
            else QuickAddFormats.size(it) < size
        }
    }

    /** [media] playing [format], with the sound yt-dlp chose. */
    fun playing(media: ParsedYtDlpMedia, format: ParsedYtDlpFormat?): ParsedYtDlpMedia {
        if (format == null) return media
        if (format.hasAudio) {
            return media.copy(
                streamUrl = format.url,
                ext = format.ext,
                httpHeaders = format.httpHeaders.ifEmpty { media.httpHeaders },
                requestedFormats = emptyList(),
                isDash = false
            )
        }
        val sound = media.dashAudioFormat ?: QuickAddFormats.sounds(media.formats).firstOrNull() ?: return media
        return media.copy(requestedFormats = listOf(format, sound), isDash = true)
    }

    private fun rate(format: ParsedYtDlpFormat): Double = format.tbr ?: 0.0

    /** Largest first, then the highest bitrate. */
    private fun rungs(formats: List<ParsedYtDlpFormat>): List<ParsedYtDlpFormat> {
        val pictures = formats.filter { it.hasVideo && it.url.isNotBlank() }
        return pictures.filter(QuickAddFormats::isDirect).ifEmpty { pictures }
            .sortedWith(compareByDescending<ParsedYtDlpFormat> { QuickAddFormats.size(it) }.thenByDescending(::rate))
    }
}

/** Tells a network that falls behind from the filling up that follows every start and seek. */
class NetworkStallJudge {
    private var movingSince: Long? = null
    private var lastWaitAt: Long? = null
    private var fresh = true

    /** Started, sought, paused: what was seen before no longer counts. */
    fun reset() {
        movingSince = null
        lastWaitAt = null
        fresh = true
    }

    fun moving(nowMs: Long) {
        if (movingSince == null) movingSince = nowMs
    }

    /** Playback now waits for data. Returns how long it may, before the quality goes down. */
    fun waiting(nowMs: Long): Long {
        val played = movingSince?.let { nowMs - it } ?: 0L
        val again = lastWaitAt?.let { nowMs - it <= REPEAT_WITHIN_MS } == true
        val filling = fresh && played < SETTLED_AFTER_MS
        movingSince = null
        // Filling up after a start or a seek says nothing about the network
        if (!filling) lastWaitAt = nowMs
        fresh = false
        return when {
            filling -> FILLING_MS
            again -> 0L
            else -> ONE_WAIT_MS
        }
    }

    private companion object {
        const val SETTLED_AFTER_MS = 5_000L
        const val REPEAT_WITHIN_MS = 60_000L
        const val FILLING_MS = 8_000L
        const val ONE_WAIT_MS = 2_500L
    }
}
