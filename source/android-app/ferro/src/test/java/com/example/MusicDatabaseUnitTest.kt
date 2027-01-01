package com.example

import android.app.Application
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.FerroDatabase
import com.example.data.local.PlaylistEntity
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class MusicDatabaseUnitTest {
    private val app: Application = ApplicationProvider.getApplicationContext()

    private fun tables(db: SupportSQLiteDatabase): Map<String, String> =
        db.query("SELECT name, sql FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT LIKE 'room_%' AND name != 'android_metadata'").use { c ->
            buildMap { while (c.moveToNext()) put(c.getString(0), c.getString(1)) }
        }

    /** Builds a real version 6 file with data, then opens it with the current app. */
    @Test fun `updating from version 6 keeps existing rows and adds the newer tables`() = runBlocking {
        val fresh = Room.inMemoryDatabaseBuilder(app, FerroDatabase::class.java).build()
        val schema = tables(fresh.openHelper.writableDatabase)
        fresh.close()
        val added = setOf("playlists", "playlist_songs", "favourite_songs", "song_covers", "media_equalizers")

        val name = "migration-test.db"
        val v6 = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(app).name(name).callback(object : SupportSQLiteOpenHelper.Callback(6) {
                override fun onCreate(db: SupportSQLiteDatabase) = schema.filterKeys { it !in added }.values.forEach(db::execSQL)
                override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
            }).build()
        )
        v6.writableDatabase.execSQL("INSERT INTO video_albums (name, createdAtMillis) VALUES ('Kỷ niệm', 1)")
        v6.close()

        // No destructive fallback here: a wrong migration fails the test instead of wiping the rows
        val db = Room.databaseBuilder(app, FerroDatabase::class.java, name).addMigrations(FerroDatabase.MIGRATION_6_7, FerroDatabase.MIGRATION_7_8).build()
        assertEquals(listOf("Kỷ niệm"), db.videoAlbumDao().observeAllAlbums().first().map { it.name })
        assertEquals(schema.keys, tables(db.openHelper.writableDatabase).keys)
        db.close()
    }

    @Test fun `playlist keeps order, ignores a repeated song and can be reordered`() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(app, FerroDatabase::class.java).build()
        val dao = db.musicDao()
        val id = dao.insertPlaylist(PlaylistEntity(name = "Đi làm"))
        listOf("a", "b", "c", "a").forEach { dao.appendToPlaylist(id, it) }
        assertEquals(listOf("a", "b", "c"), dao.observePlaylistSongs().first().map { it.songKey })
        dao.reorderPlaylist(id, listOf("c", "a", "b"))
        dao.appendToPlaylist(id, "d")
        assertEquals(listOf("c", "a", "b", "d"), dao.observePlaylistSongs().first().map { it.songKey })
        dao.deletePlaylist(id)
        assertEquals(0, dao.observePlaylistSongs().first().size)
        db.close()
    }
}
