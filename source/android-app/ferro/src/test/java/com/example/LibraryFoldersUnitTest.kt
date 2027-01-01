package com.example

import android.net.Uri
import com.example.core.DeviceMediaItem
import com.example.core.LibraryFolders
import com.example.data.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LibraryFoldersUnitTest {
    private fun video(id: Long, folder: String, path: String?, added: Long) = DeviceMediaItem(
        id, Uri.parse("content://v/$id"), "v$id.mp4", folder, 1000L, 1L, "video/mp4", MediaKind.VIDEO, path, dateAddedSec = added
    )

    @Test fun `folders with the same name stay apart and the newest comes first`() {
        val folders = LibraryFolders.group(
            listOf(
                video(1, "Video", "/s/A/Video/1.mp4", 10), video(2, "Camera", "/s/DCIM/Camera/2.mp4", 30),
                video(3, "Video", "/s/B/Video/3.mp4", 20), video(4, "Video", "/s/A/Video/4.mp4", 15), video(5, "Khác", null, 5)
            )
        )
        assertEquals(listOf("Camera", "Video", "Video", "Khác"), folders.map { it.name })
        assertEquals(listOf("/s/DCIM/Camera", "/s/B/Video", "/s/A/Video", "Khác").map { it.replace('/', java.io.File.separatorChar) }, folders.map { it.key })
        assertEquals(listOf(4L, 1L), folders[2].videos.map { it.id })
    }

    @Test fun `videos that left the Vault together are offered first, as one folder`() {
        val folders = LibraryFolders.groupForVault(
            listOf(
                video(1, "Camera", "/storage/emulated/0/DCIM/Camera/1.mp4", 9),
                video(2, "Ferro Vault", "/storage/emulated/0/Movies/Ferro Vault/2.mp4", 1),
                video(3, "ferrodl", "/storage/emulated/0/Android/data/x/3.mp4", 8).copy(taskId = 3),
                video(4, "ferrodl", "/storage/emulated/0/Android/data/x/4.mp4", 7).copy(taskId = 4)
            ),
            takenOutTasks = setOf(3L)
        )
        assertEquals(LibraryFolders.VAULT_KEY, folders.first().key)
        assertEquals(setOf(2L, 3L), folders.first().videos.map { it.id }.toSet())
        assertEquals(listOf(listOf(1L), listOf(4L)), folders.drop(1).map { f -> f.videos.map { it.id } })
    }
}
