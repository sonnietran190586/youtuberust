package com.example

import com.example.core.FinishedFiles
import com.example.core.LibraryDownloads
import com.example.core.StreamPagePolicy
import com.example.data.local.DownloadTaskEntity
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LibraryDownloadsUnitTest {
    private fun task(id: Long, status: DownloadStatus, kind: MediaKind = MediaKind.VIDEO, path: String = "/d/$id.mp4") =
        DownloadTaskEntity(id = id, url = "u$id", title = "8.4K views $id", mediaKind = kind.name, status = status.name, localPath = path, createdAtMillis = id * 1000L)

    @Test
    fun `Library adds finished video downloads and leaves out audio and unfinished ones`() {
        val items = LibraryDownloads.completedVideos(
            listOf(
                task(1, DownloadStatus.COMPLETED),
                task(2, DownloadStatus.COMPLETED, MediaKind.CLIP),
                task(3, DownloadStatus.COMPLETED, MediaKind.AUDIO),
                task(4, DownloadStatus.DOWNLOADING),
                task(5, DownloadStatus.COMPLETED, path = "")
            )
        )
        assertEquals(listOf(1L, 2L), items.map { it.taskId })
        assertEquals("8.4K views 1", items.first().displayName)
    }

    @Test
    fun `Popups drop finished downloads and show running ones first`() {
        val popups = LibraryDownloads.popups(
            listOf(
                task(1, DownloadStatus.PAUSED),
                task(2, DownloadStatus.QUEUED),
                task(3, DownloadStatus.COMPLETED),
                task(4, DownloadStatus.FAILED),
                task(5, DownloadStatus.DOWNLOADING)
            )
        )
        assertEquals(listOf(5L, 4L, 2L, 1L), popups.map { it.id })
    }

    @Test
    fun `The Stream page shows videos on their way and never repeats them`() {
        val shown = LibraryDownloads.onStreamPage(
            listOf(
                task(1, DownloadStatus.QUEUED),
                task(2, DownloadStatus.COMPLETED),
                task(3, DownloadStatus.DOWNLOADING, MediaKind.AUDIO),
                task(4, DownloadStatus.DOWNLOADING, MediaKind.CLIP)
            )
        )
        assertEquals(listOf(4L, 1L), shown.map { it.id })
        val keys = StreamPagePolicy.linkKeys(listOf("https://youtu.be/dQw4w9WgXcQ?si=abc"))
        assertEquals(true, StreamPagePolicy.isAmong(keys, "https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals(false, StreamPagePolicy.isAmong(keys, "https://www.youtube.com/watch?v=aaaaaaaaaaa"))
    }

    @Test
    fun `A download in the public folder is listed once`() {
        val done = task(1, DownloadStatus.COMPLETED, path = "/s/Download/YoutubeRust/a.mp4")
        val device = LibraryDownloads.completedVideos(listOf(done, task(2, DownloadStatus.COMPLETED, path = "/s/DCIM/b.mp4"))).map { it.copy(taskId = null) }
        assertEquals(listOf("/s/DCIM/b.mp4"), LibraryDownloads.withoutDownloads(device, listOf(done)).map { it.filePath })
    }

    @Test
    fun `A finished file moves without replacing one of the same name`() {
        val root = java.nio.file.Files.createTempDirectory("ferro").toFile()
        val folder = java.io.File(root, "Download/YoutubeRust").apply { mkdirs() }
        java.io.File(folder, "a.mp4").writeText("old")
        val moved = FinishedFiles.moveInto(folder, java.io.File(root, "a.mp4").apply { writeText("new") })
        assertEquals(listOf("a (1).mp4", "new", "old"), listOf(moved.name, moved.readText(), java.io.File(folder, "a.mp4").readText()))
        assertEquals(false, java.io.File(root, "a.mp4").exists())
        assertEquals(moved, FinishedFiles.moveInto(folder, moved))
        root.deleteRecursively()
        assertEquals(
            listOf("Phim hay.mp4", "Phim 2026.mkv", "x.mp4"),
            listOf("Phim hay_2622.mp4", "Phim 2026_41.mkv", "x.mp4_2807.mp4").map { FinishedFiles.publicName(java.io.File(it)) }
        )
    }
}
