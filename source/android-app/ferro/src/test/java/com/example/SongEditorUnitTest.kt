package com.example

import android.app.Application
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.music.MusicQueue
import com.example.core.music.RepeatMode
import com.example.core.music.Song
import com.example.core.music.SongDetails
import com.example.core.music.SongEditException
import com.example.core.music.SongEditProblem
import com.example.core.music.SongEditor
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.FavouriteSongEntity
import com.example.data.local.FerroDatabase
import com.example.data.local.MediaEqualizerEntity
import com.example.data.local.PlaylistEntity
import com.example.data.model.EqualizerConfig
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class SongEditorUnitTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val folder = File(app.filesDir, "songs").apply { deleteRecursively(); mkdirs() }
    private val file = File(folder, "old.mp3").apply { writeText("sound") }
    private val song = Song(key = file.path, title = "A", artist = "B", durationMs = 1, taskId = 1)
    private val old = SongDetails("A", "B", "", "old")
    private val editor = SongEditor(app) { f, d -> f.appendText("|${d.title}"); true }

    private fun expectProblem(problem: SongEditProblem, block: suspend () -> Unit) {
        try {
            runBlocking { block() }
            fail("expected $problem")
        } catch (e: SongEditException) {
            assertEquals(problem, e.problem)
        }
        assertEquals("sound", file.readText())
        assertTrue("no leftovers", folder.list()!!.none { it.endsWith(".part") })
    }

    @Test fun `tags and name change together and nothing is left behind`() = runBlocking {
        val path = editor.apply(song, old, old.copy(title = "Mới", fileName = "tên: mới?"))
        assertEquals("sound|Mới", File(path).readText())
        assertEquals("mp3", File(path).extension)
        assertFalse(file.exists())
        assertEquals(1, folder.list()!!.size)
    }

    @Test fun `renaming alone leaves the contents`() = runBlocking {
        assertEquals("sound", File(editor.apply(song, old, old.copy(fileName = "khác"))).readText())
    }

    @Test fun `a taken name or an unsupported file leaves the song as it was`() {
        File(folder, "taken.mp3").writeText("other")
        expectProblem(SongEditProblem.NAME_TAKEN) { editor.apply(song, old, old.copy(fileName = "taken")) }
        assertEquals("other", File(folder, "taken.mp3").readText())
        expectProblem(SongEditProblem.UNSUPPORTED) { SongEditor(app) { _, _ -> false }.apply(song, old, old.copy(title = "x")) }
    }

    @Test fun `everything saved about a download follows its new path`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(app, FerroDatabase::class.java).build()
        val music = db.musicDao()
        val task = db.downloadTaskDao().insertTask(DownloadTaskEntity(url = "u", title = "A", localPath = "/old.mp3"))
        music.addFavourite(FavouriteSongEntity("/old.mp3"))
        val list = music.insertPlaylist(PlaylistEntity(name = "P"))
        music.appendToPlaylist(list, "/old.mp3")
        db.mediaEqualizerDao().save(MediaEqualizerEntity("/old.mp3", EqualizerConfig(true)))

        music.downloadEdited(task, "Mới", "Ca sĩ", "/old.mp3", "/new.mp3")

        assertEquals("/new.mp3" to "Mới", db.downloadTaskDao().getTaskById(task)!!.let { it.localPath to it.title })
        assertEquals(listOf("/new.mp3"), music.observeFavourites().first().map { it.songKey })
        assertEquals(listOf("/new.mp3"), music.observePlaylistSongs().first().map { it.songKey })
        assertTrue(db.mediaEqualizerDao().observe("/new.mp3").first()!!.config.enabled)
        assertNull(db.mediaEqualizerDao().observe("/old.mp3").first())
        db.close()
    }

    @Test fun `the queue keeps its place when a song is edited`() {
        val songs = listOf("a", "b", "c").map { Song(it, it, "", 1) }
        val queue = MusicQueue(songs, songs, 1, false, RepeatMode.OFF).withSong("b", Song("b2", "mới", "", 1))
        assertEquals("b2", queue.current.key)
        assertEquals(listOf("a", "b2", "c"), queue.source.map { it.key })
    }
}
