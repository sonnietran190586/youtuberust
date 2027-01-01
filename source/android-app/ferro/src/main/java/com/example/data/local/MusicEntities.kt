package com.example.data.local

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "playlists")
data class PlaylistEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val name: String,
    val createdAtMillis: Long = System.currentTimeMillis()
)

@Entity(tableName = "playlist_songs", primaryKeys = ["playlistId", "songKey"])
data class PlaylistSongEntity(val playlistId: Long, val songKey: String, val position: Int)

@Entity(tableName = "favourite_songs")
data class FavouriteSongEntity(@PrimaryKey val songKey: String, val addedAtMillis: Long = System.currentTimeMillis())

/** [source] is a `CoverSource` name; [path] is a picture in the app's own folder, or empty. */
@Entity(tableName = "song_covers")
data class SongCoverEntity(@PrimaryKey val songKey: String, val source: String, val path: String = "")

@Dao
interface MusicDao {
    @Query("SELECT * FROM playlists ORDER BY createdAtMillis DESC")
    fun observePlaylists(): Flow<List<PlaylistEntity>>

    @Query("SELECT * FROM playlist_songs ORDER BY playlistId, position")
    fun observePlaylistSongs(): Flow<List<PlaylistSongEntity>>

    @Query("SELECT * FROM favourite_songs ORDER BY addedAtMillis DESC")
    fun observeFavourites(): Flow<List<FavouriteSongEntity>>

    @Query("SELECT * FROM song_covers")
    fun observeCovers(): Flow<List<SongCoverEntity>>

    @Insert
    suspend fun insertPlaylist(playlist: PlaylistEntity): Long

    @Query("UPDATE playlists SET name = :name WHERE id = :id")
    suspend fun renamePlaylist(id: Long, name: String)

    @Query("DELETE FROM playlists WHERE id = :id")
    suspend fun deletePlaylistRow(id: Long)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :id")
    suspend fun clearPlaylist(id: Long)

    @Query("DELETE FROM playlist_songs WHERE playlistId = :id AND songKey = :songKey")
    suspend fun removeFromPlaylist(id: Long, songKey: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPlaylistSongs(rows: List<PlaylistSongEntity>)

    /** A song that is already in the list keeps its place. */
    @Query(
        "INSERT OR IGNORE INTO playlist_songs (playlistId, songKey, position) " +
            "SELECT :id, :songKey, COALESCE(MAX(position) + 1, 0) FROM playlist_songs WHERE playlistId = :id"
    )
    suspend fun appendToPlaylist(id: Long, songKey: String)

    @Transaction
    suspend fun deletePlaylist(id: Long) {
        clearPlaylist(id)
        deletePlaylistRow(id)
    }

    @Transaction
    suspend fun reorderPlaylist(id: Long, songKeys: List<String>) {
        clearPlaylist(id)
        insertPlaylistSongs(songKeys.mapIndexed { i, key -> PlaylistSongEntity(id, key, i) })
    }

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun addFavourite(row: FavouriteSongEntity)

    @Query("DELETE FROM favourite_songs WHERE songKey = :songKey")
    suspend fun removeFavourite(songKey: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun setCover(row: SongCoverEntity)

    @Query("DELETE FROM song_covers WHERE songKey = :songKey")
    suspend fun clearCover(songKey: String)

    @Query("UPDATE download_tasks SET title = :title, author = :artist, localPath = :path WHERE id = :taskId")
    suspend fun updateDownload(taskId: Long, title: String, artist: String, path: String)

    @Query("UPDATE OR REPLACE favourite_songs SET songKey = :new WHERE songKey = :old")
    suspend fun moveFavourite(old: String, new: String)

    @Query("UPDATE OR REPLACE playlist_songs SET songKey = :new WHERE songKey = :old")
    suspend fun movePlaylistSong(old: String, new: String)

    @Query("UPDATE OR REPLACE song_covers SET songKey = :new WHERE songKey = :old")
    suspend fun moveCover(old: String, new: String)

    @Query("UPDATE OR REPLACE media_equalizers SET mediaKey = :new WHERE mediaKey = :old")
    suspend fun moveEqualizer(old: String, new: String)

    @Query("UPDATE OR REPLACE playback_history SET mediaKey = :new, uriOrUrl = :new WHERE mediaKey = :old")
    suspend fun moveHistory(old: String, new: String)

    @Query("UPDATE media_chapters SET mediaPath = :new WHERE mediaPath = :old")
    suspend fun moveChapters(old: String, new: String)

    /** A download is known by its path, so everything saved about it moves along when it is renamed. */
    @Transaction
    suspend fun downloadEdited(taskId: Long, title: String, artist: String, oldPath: String, newPath: String) {
        updateDownload(taskId, title, artist, newPath)
        if (oldPath == newPath) return
        moveFavourite(oldPath, newPath)
        movePlaylistSong(oldPath, newPath)
        moveCover(oldPath, newPath)
        moveEqualizer(oldPath, newPath)
        moveHistory(oldPath, newPath)
        moveChapters(oldPath, newPath)
    }
}
