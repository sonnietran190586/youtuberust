package com.example.core

/**
 * Videos chosen to play one after the other. The player goes on reporting the old video while the next one loads, so an end only
 * counts once the current video itself has been seen playing.
 */
class VideoQueue<T>(private val videos: List<T>, private val keysOf: (T) -> Set<String>) {
    enum class Step { STAY, NEXT, STOP }

    private var index = 0
    private var reached = false
    private var armed = false

    val current: T? get() = videos.getOrNull(index)

    /** The following video that [exists], or null at the end. */
    fun advance(exists: (T) -> Boolean): T? {
        reached = false
        armed = false
        do index++ while (current?.let { !exists(it) } == true)
        return current
    }

    fun onPlayer(isLoaded: Boolean, mediaKey: String, isEnded: Boolean, isFailed: Boolean): Step {
        val video = current ?: return Step.STOP
        return when {
            isLoaded && mediaKey in keysOf(video) -> {
                reached = true
                when {
                    isFailed -> Step.NEXT
                    !isEnded -> { armed = true; Step.STAY }
                    armed -> Step.NEXT
                    else -> Step.STAY
                }
            }
            // Something else was opened
            isLoaded -> if (reached) Step.STOP else Step.STAY
            isFailed -> Step.NEXT
            // The player was closed
            mediaKey.isBlank() && reached -> Step.STOP
            else -> Step.STAY
        }
    }
}
