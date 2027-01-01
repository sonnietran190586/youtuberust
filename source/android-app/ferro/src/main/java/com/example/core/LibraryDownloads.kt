package com.example.core

import android.net.Uri
import com.example.data.local.DownloadTaskEntity
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaKind
import java.io.File

/** Finished downloads come from the task list, which knows their title and link; Android's media library may list the same files. */
object LibraryDownloads {
    const val MAX_POPUPS = 3

    fun completedVideos(tasks: List<DownloadTaskEntity>): List<DeviceMediaItem> =
        tasks
            .filter { it.parsedStatus == DownloadStatus.COMPLETED && it.parsedKind != MediaKind.AUDIO && it.localPath.isNotBlank() }
            .map { task ->
                DeviceMediaItem(
                    id = -task.id,
                    contentUri = Uri.fromFile(File(task.localPath)),
                    displayName = task.title,
                    folderName = "YoutubeRust",
                    durationMs = task.durationMs,
                    sizeBytes = task.totalBytes,
                    mimeType = task.mimeType,
                    mediaKind = MediaKind.VIDEO,
                    filePath = task.localPath,
                    dateAddedSec = task.createdAtMillis / 1000L,
                    taskId = task.id
                )
            }

    /** Device files without those that are already listed as a download. */
    fun withoutDownloads(device: List<DeviceMediaItem>, tasks: List<DownloadTaskEntity>): List<DeviceMediaItem> {
        val paths = tasks.mapNotNullTo(HashSet()) { task -> task.localPath.takeIf { it.isNotBlank() && task.parsedStatus == DownloadStatus.COMPLETED } }
        return device.filter { it.filePath !in paths }
    }

    /** Every video on the phone, newest first. */
    fun allVideos(device: List<DeviceMediaItem>, tasks: List<DownloadTaskEntity>): List<DeviceMediaItem> =
        (withoutDownloads(device, tasks).filter { it.mediaKind == MediaKind.VIDEO } + completedVideos(tasks))
            .sortedByDescending { it.effectiveDateSec }

    /** What to watch next: the playing video, the ones after it, then those before it. */
    fun startingAt(playingKey: String, videos: List<DeviceMediaItem>): List<DeviceMediaItem> {
        val at = videos.indexOfFirst { isPlaying(it, playingKey) }
        return if (at < 0) videos else videos.drop(at) + videos.take(at)
    }

    /** The player knows a file by its path, or by its address when the path cannot be read. */
    fun isPlaying(video: DeviceMediaItem, playingKey: String): Boolean =
        playingKey.isNotBlank() && (video.mediaKey == playingKey || video.filePath == playingKey)

    /** Videos still on their way, shown first on the Stream page until the Library has them. */
    fun onStreamPage(tasks: List<DownloadTaskEntity>): List<DownloadTaskEntity> = popups(tasks).filter { it.parsedKind != MediaKind.AUDIO }

    /** Unfinished downloads for the popups: running first, then failed, waiting and paused. */
    fun popups(tasks: List<DownloadTaskEntity>): List<DownloadTaskEntity> =
        tasks
            .filter { it.parsedStatus != DownloadStatus.COMPLETED }
            .sortedWith(
                compareBy<DownloadTaskEntity> {
                    when (it.parsedStatus) {
                        DownloadStatus.DOWNLOADING -> 0
                        DownloadStatus.FAILED -> 1
                        DownloadStatus.QUEUED -> 2
                        else -> 3
                    }
                }.thenBy { it.createdAtMillis }
            )
}
