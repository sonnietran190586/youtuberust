package com.example.core.music

import java.text.Normalizer
import kotlin.random.Random

/** One song. [key] equals the player's `mediaKey` once it is loaded. */
data class Song(
    val key: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val mimeType: String = "audio/*",
    val taskId: Long? = null,
    val thumbnailUrl: String = "",
    val sourceUrl: String = "",
    val addedSec: Long = 0L,
    val filePath: String = ""
)

enum class RepeatMode { OFF, ALL, ONE }

/** The songs being played, in play order. Songs are kept once each. */
data class MusicQueue(
    val source: List<Song>,
    val order: List<Song>,
    val index: Int,
    val shuffle: Boolean,
    val repeat: RepeatMode
) {
    val current: Song get() = order[index]

    /** Null means the list has ended. [auto] is true when the song finished by itself. */
    fun next(auto: Boolean): MusicQueue? = when {
        auto && repeat == RepeatMode.ONE -> this
        index < order.lastIndex -> copy(index = index + 1)
        repeat != RepeatMode.OFF -> copy(index = 0)
        else -> null
    }

    fun previous(): MusicQueue = when {
        index > 0 -> copy(index = index - 1)
        repeat != RepeatMode.OFF -> copy(index = order.lastIndex)
        else -> this
    }

    /** Turning shuffle on or off never changes the song that is playing. */
    fun withShuffle(on: Boolean, random: Random): MusicQueue =
        if (on) copy(order = listOf(current) + (source - current).shuffled(random), index = 0, shuffle = true)
        else copy(order = source, index = source.indexOf(current), shuffle = false)

    /** After a song was edited: same places, new details. */
    fun withSong(oldKey: String, new: Song): MusicQueue {
        fun List<Song>.replaced() = map { if (it.key == oldKey) new else it }
        return copy(source = source.replaced(), order = order.replaced())
    }

    companion object {
        fun of(songs: List<Song>, start: Song, shuffle: Boolean, repeat: RepeatMode, random: Random): MusicQueue {
            val source = songs.distinctBy { it.key }.let { if (start in it) it else listOf(start) + it }
            return MusicQueue(source, source, source.indexOf(start), false, repeat)
                .let { if (shuffle) it.withShuffle(true, random) else it }
        }
    }
}

/** Voice recordings and chat voice messages are often marked as music by other apps. */
object SongFilter {
    private val spokenFolders = listOf(
        "/recordings/", "/recorder/", "/voice recorder/", "/sound recorder/", "/call recordings/", "/callrecord",
        "/whatsapp voice notes/", "/voice messages/", "/voicemail"
    )
    private val alertFolders = listOf("/notifications/", "/ringtones/", "/alarms/")

    /** A file from a recorder's folder, or a WAV, which is what recorders write and music seldom is. */
    fun isRecording(path: String) = isIn(path, spokenFolders) || path.endsWith(".wav", ignoreCase = true)

    fun isMusic(path: String) = !isRecording(path) && !isIn(path, alertFolders)

    private fun isIn(path: String, folders: List<String>): Boolean {
        val lower = "/" + path.lowercase().trimStart('/')
        return folders.any { it in lower }
    }
}

/** An online cover is only attached when both the title and an artist agree. */
object CoverMatchPolicy {
    private val brackets = Regex("[(\\[{][^)\\]}]*[)\\]}]")
    private val artistBreaks = Regex("\\s*(?:,|&|;|/| x | feat\\.? | ft\\.? | and )\\s*", RegexOption.IGNORE_CASE)

    private fun plain(text: String): String =
        Normalizer.normalize(text.lowercase().replace('đ', 'd'), Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .let { Normalizer.normalize(it, Normalizer.Form.NFC) }
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()

    private fun titleOf(text: String) = plain(text.replace(brackets, " ")).ifEmpty { plain(text) }

    private fun artistsOf(text: String) = text.split(artistBreaks).map(::plain).filter { it.isNotEmpty() }.toSet()

    fun matches(title: String, artist: String, foundTitle: String, foundArtist: String): Boolean {
        val wanted = titleOf(title)
        return wanted.isNotEmpty() && wanted == titleOf(foundTitle) &&
            artistsOf(artist).any { it in artistsOf(foundArtist) }
    }

    fun canSearch(song: Song): Boolean = song.title.isNotBlank() && artistsOf(song.artist).isNotEmpty()
}

/** The letter on a cover that has no picture of its own: the title's first letter or digit, a Latin one without its marks. */
object CoverLetter {
    fun of(title: String): String {
        val normal = Normalizer.normalize(title, Normalizer.Form.NFC)
        var i = 0
        while (i < normal.length) {
            val cp = normal.codePointAt(i)
            if (Character.isLetterOrDigit(cp)) {
                val letter = String(Character.toChars(cp)).uppercase()
                return when {
                    letter == "Đ" -> "D"
                    Character.UnicodeScript.of(cp) == Character.UnicodeScript.LATIN -> Normalizer.normalize(letter, Normalizer.Form.NFD).take(1)
                    else -> letter
                }
            }
            i += Character.charCount(cp)
        }
        return "♪"
    }
}
