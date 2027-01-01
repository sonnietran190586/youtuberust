package com.example.core

import com.example.data.local.DownloadTaskEntity
import com.example.data.local.PlaybackHistoryEntity
import com.example.data.local.StreamBookmarkEntity
import com.example.data.model.MediaKind
import com.example.data.model.StreamSource
import com.example.data.model.StreamSourceClassifier

/** What the Stream page lists. Files on the device belong to the Library, never to "unfinished" here. */
object StreamPagePolicy {
    const val TAG_ALL = "ALL"
    const val TAG_SAVED = "SAVED"
    private const val ENDING_MS = 3_000L

    fun isUnfinishedStream(entry: PlaybackHistoryEntity): Boolean =
        entry.isStream &&
            entry.parsedKind != MediaKind.AUDIO &&
            !entry.isCompleted &&
            (entry.durationMs <= 0L || entry.lastPositionMs < (entry.durationMs - ENDING_MS).coerceAtLeast(1L))

    fun sourceOf(entry: PlaybackHistoryEntity): StreamSource = StreamSourceClassifier.classify(entry.uriOrUrl)

    fun sourceOf(task: DownloadTaskEntity): StreamSource = StreamSourceClassifier.classify(task.url)

    /** One video may be shared under several links. */
    fun linkKeys(urls: List<String>): Set<String> = urls.mapTo(HashSet()) { MediaUrlCanonicalizer.canonicalizeUrl(it) }

    fun isAmong(keys: Set<String>, url: String): Boolean = keys.isNotEmpty() && MediaUrlCanonicalizer.canonicalizeUrl(url) in keys

    fun isSameStream(stream: StreamBookmarkEntity, entry: PlaybackHistoryEntity): Boolean =
        stream.url == entry.mediaKey ||
            stream.url == entry.uriOrUrl ||
            (entry.title.isNotBlank() && stream.title == entry.title)
}
