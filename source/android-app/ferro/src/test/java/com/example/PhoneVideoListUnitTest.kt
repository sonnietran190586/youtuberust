package com.example

import android.net.Uri
import com.example.core.DeviceMediaItem
import com.example.core.LibraryDownloads
import com.example.data.local.DownloadTaskEntity
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PhoneVideoListUnitTest {
    private fun item(id: Long, added: Long, kind: MediaKind = MediaKind.VIDEO, path: String? = "/v/$id.mp4") = DeviceMediaItem(
        id = id, contentUri = Uri.parse("content://media/$id"), displayName = "$id.mp4", folderName = "v", durationMs = 1, sizeBytes = 1,
        mimeType = "", mediaKind = kind, filePath = path, dateAddedSec = added
    )

    @Test
    fun videosComeNewestFirstWithoutMusicOrDoubles() {
        val task = DownloadTaskEntity(
            id = 9, url = "u", title = "T", localPath = "/v/2.mp4", status = DownloadStatus.COMPLETED.name,
            mediaKind = MediaKind.VIDEO.name, createdAtMillis = 250_000
        )
        val videos = LibraryDownloads.allVideos(listOf(item(1, 100), item(2, 200), item(3, 300), item(4, 400, MediaKind.AUDIO)), listOf(task))
        assertEquals(listOf("/v/3.mp4", "/v/2.mp4", "/v/1.mp4"), videos.map { it.filePath })
        assertEquals(9L, videos[1].taskId)
    }

    @Test
    fun theListStartsAtThePlayingVideoAndKeepsTheRest() {
        val videos = listOf(item(4, 4), item(3, 3), item(2, 2, path = null), item(1, 1))
        fun ids(key: String) = LibraryDownloads.startingAt(key, videos).map { it.id }
        assertEquals(listOf(3L, 2L, 1L, 4L), ids("/v/3.mp4"))
        assertEquals(listOf(2L, 1L, 4L, 3L), ids("content://media/2"))
        assertEquals(listOf(4L, 3L, 2L, 1L), ids("/elsewhere.mp4"))
        assertTrue(LibraryDownloads.startingAt("", emptyList()).isEmpty())
    }
}
