package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaKind
import com.example.data.model.StreamSource

@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val url: String,
    val title: String,
    val author: String = "Trực tiếp",
    val mediaKind: String = MediaKind.VIDEO.name,
    val status: String = DownloadStatus.QUEUED.name,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = 0L,
    val speedBytesPerSec: Long = 0L,
    val threadCount: Int = 4,
    val durationMs: Long = 0L,
    val localPath: String = "",
    val mimeType: String = "video/mp4",
    val thumbnailUrl: String = "",
    val cutStartMs: Long? = null,
    val cutEndMs: Long? = null,
    val scheduledAtMillis: Long? = null,
    val ytDlpCommand: String = "",
    val errorMessage: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
) {
    val parsedStatus: DownloadStatus
        get() = runCatching { DownloadStatus.valueOf(status) }.getOrDefault(DownloadStatus.QUEUED)

    val parsedKind: MediaKind
        get() = runCatching { MediaKind.valueOf(mediaKind) }.getOrDefault(MediaKind.VIDEO)

    val progressFraction: Float
        get() = when {
            parsedStatus == DownloadStatus.COMPLETED -> 1f
            totalBytes > 0L -> (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            else -> 0f
        }
}

@Entity(tableName = "media_chapters")
data class MediaChapterEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val mediaPath: String,
    val title: String,
    val startMs: Long,
    val endMs: Long
)

@Entity(tableName = "ytdlp_releases")
data class YtDlpReleaseEntity(
    @PrimaryKey val channel: String,
    val tagName: String,
    val releaseName: String,
    val publishedAt: String,
    val notesPreview: String,
    val htmlUrl: String,
    val assetCount: Int,
    val checkedAtMillis: Long = System.currentTimeMillis()
)

@Entity(tableName = "stream_bookmarks")
data class StreamBookmarkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val url: String,
    val title: String,
    val author: String = "Trực tuyến",
    val thumbnailUrl: String = "",
    val durationMs: Long = 0L,
    val source: String = StreamSource.OTHER.name,
    val isBroken: Boolean = false,
    val lastError: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val isBookmarked: Boolean = false,
    val description: String = "",
    val isMetadataUserEdited: Boolean = false
) {
    val parsedSource: StreamSource
        get() = runCatching { StreamSource.valueOf(source) }.getOrDefault(StreamSource.OTHER)
}

@Entity(tableName = "playback_history")
data class PlaybackHistoryEntity(
    @PrimaryKey val mediaKey: String,
    val title: String,
    val author: String = "",
    val thumbnailUrl: String = "",
    val uriOrUrl: String,
    val isStream: Boolean = false,
    val mediaKind: String = MediaKind.VIDEO.name,
    val lastPositionMs: Long = 0L,
    val durationMs: Long = 0L,
    val lastPlayedAtMillis: Long = System.currentTimeMillis(),
    val isCompleted: Boolean = false,
    val description: String = "",
    val playbackSpeed: Float = 1.0f,
    val videoRotate: Int = 0,
    val isMetadataUserEdited: Boolean = false
) {
    val parsedKind: MediaKind
        get() = runCatching { MediaKind.valueOf(mediaKind) }.getOrDefault(MediaKind.VIDEO)

    val progressFraction: Float
        get() = if (durationMs > 0L) {
            (lastPositionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
        } else 0f
}

/**
 * App-only hashtag-style album for organizing on-device Library videos (Room v4).
 */
@Entity(tableName = "video_albums")
data class VideoAlbumEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val createdAtMillis: Long = System.currentTimeMillis()
)

@Entity(
    tableName = "video_album_memberships",
    primaryKeys = ["albumId", "mediaKey"]
)
data class VideoAlbumMembershipEntity(
    val albumId: Long,
    val mediaKey: String,
    val addedAtMillis: Long = System.currentTimeMillis()
)

object PlaybackCompletionPolicy {
    const val MIN_COMPLETABLE_DURATION_MS: Long = 5_000L
    const val COMPLETION_THRESHOLD_RATIO: Double = 0.95

    fun isCompleted(lastPositionMs: Long, durationMs: Long): Boolean {
        return durationMs > MIN_COMPLETABLE_DURATION_MS &&
            lastPositionMs >= (durationMs * COMPLETION_THRESHOLD_RATIO).toLong()
    }
}

object HomeTaskSorter {
    fun sortActiveFirst(tasks: List<DownloadTaskEntity>): List<DownloadTaskEntity> {
        return tasks.sortedWith(
            compareBy<DownloadTaskEntity> { task ->
                when (task.parsedStatus) {
                    DownloadStatus.DOWNLOADING -> 0
                    DownloadStatus.QUEUED -> 1
                    else -> 2
                }
            }.thenByDescending { it.createdAtMillis }
        )
    }
}

sealed interface HomeFeedItem {
    val stableKey: String
    val createdAtMillis: Long

    data class TaskItem(val task: DownloadTaskEntity) : HomeFeedItem {
        override val stableKey: String get() = "task_${task.id}"
        override val createdAtMillis: Long get() = task.createdAtMillis
    }

    data class StreamItem(val stream: StreamBookmarkEntity) : HomeFeedItem {
        override val stableKey: String get() = "stream_${stream.id}"
        override val createdAtMillis: Long get() = stream.createdAtMillis
    }
}

object HomeFeedSorter {
    /**
     * Merges downloaded tasks and streamed videos (even when `isBookmarked == false`) for HomeScreen:
     * 1. Active DOWNLOADING tasks pinned first
     * 2. Active QUEUED tasks pinned next
     * 3. Completed/paused/failed tasks and streamed videos sorted together by most recent timestamp
     */
    fun mergeAndSort(
        tasks: List<DownloadTaskEntity>,
        streams: List<StreamBookmarkEntity>,
        includeStreams: Boolean
    ): List<HomeFeedItem> {
        val items = buildList {
            tasks.forEach { add(HomeFeedItem.TaskItem(it)) }
            if (includeStreams) {
                streams.forEach { add(HomeFeedItem.StreamItem(it)) }
            }
        }
        return items.sortedWith(
            compareBy<HomeFeedItem> { item ->
                when (item) {
                    is HomeFeedItem.TaskItem -> when (item.task.parsedStatus) {
                        DownloadStatus.DOWNLOADING -> 0
                        DownloadStatus.QUEUED -> 1
                        else -> 2
                    }
                    is HomeFeedItem.StreamItem -> 2
                }
            }.thenByDescending { it.createdAtMillis }
        )
    }
}
