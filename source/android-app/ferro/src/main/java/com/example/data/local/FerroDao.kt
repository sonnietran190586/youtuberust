package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadTaskDao {
    @Query("SELECT * FROM download_tasks ORDER BY createdAtMillis DESC")
    fun observeAllTasks(): Flow<List<DownloadTaskEntity>>

    @Query("SELECT * FROM download_tasks WHERE id = :id LIMIT 1")
    suspend fun getTaskById(id: Long): DownloadTaskEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTask(task: DownloadTaskEntity): Long

    @Update
    suspend fun updateTask(task: DownloadTaskEntity)

    @Query("UPDATE download_tasks SET status = :status, downloadedBytes = :downloaded, totalBytes = :total, speedBytesPerSec = :speed, errorMessage = :error WHERE id = :id")
    suspend fun updateProgress(
        id: Long,
        status: String,
        downloaded: Long,
        total: Long,
        speed: Long,
        error: String?
    )

    @Query("DELETE FROM download_tasks WHERE id = :id")
    suspend fun deleteTaskById(id: Long)
}

@Dao
interface MediaChapterDao {
    @Query("SELECT * FROM media_chapters WHERE mediaPath = :mediaPath ORDER BY startMs ASC")
    fun observeChapters(mediaPath: String): Flow<List<MediaChapterEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertChapter(chapter: MediaChapterEntity): Long

    @Query("DELETE FROM media_chapters WHERE id = :id")
    suspend fun deleteChapterById(id: Long)

    @Query("DELETE FROM media_chapters WHERE mediaPath = :mediaPath")
    suspend fun deleteByMediaPath(mediaPath: String)
}

@Dao
interface YtDlpReleaseDao {
    @Query("SELECT * FROM ytdlp_releases ORDER BY checkedAtMillis DESC")
    fun observeAllReleases(): Flow<List<YtDlpReleaseEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertRelease(release: YtDlpReleaseEntity)
}

@Dao
interface StreamBookmarkDao {
    @Query("SELECT * FROM stream_bookmarks ORDER BY createdAtMillis DESC")
    fun observeAllBookmarks(): Flow<List<StreamBookmarkEntity>>

    @Query("SELECT * FROM stream_bookmarks ORDER BY createdAtMillis DESC")
    suspend fun getAllBookmarks(): List<StreamBookmarkEntity>

    @Query("SELECT * FROM stream_bookmarks WHERE id = :id LIMIT 1")
    suspend fun getById(id: Long): StreamBookmarkEntity?

    @Query("SELECT * FROM stream_bookmarks WHERE isBookmarked = 1 ORDER BY createdAtMillis DESC")
    fun observeBookmarked(): Flow<List<StreamBookmarkEntity>>

    @Query("SELECT * FROM stream_bookmarks WHERE url = :url LIMIT 1")
    suspend fun getByUrl(url: String): StreamBookmarkEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertBookmark(bookmark: StreamBookmarkEntity): Long

    @Update
    suspend fun updateBookmark(bookmark: StreamBookmarkEntity)

    @Query("UPDATE stream_bookmarks SET isBroken = :isBroken, lastError = :lastError WHERE id = :id")
    suspend fun updateBrokenState(id: Long, isBroken: Boolean, lastError: String?)

    @Query("UPDATE stream_bookmarks SET isBookmarked = :isBookmarked WHERE id = :id")
    suspend fun setBookmarked(id: Long, isBookmarked: Boolean)

    @Query("DELETE FROM stream_bookmarks WHERE id = :id")
    suspend fun deleteById(id: Long)
}

@Dao
interface PlaybackHistoryDao {
    @Query("SELECT * FROM playback_history WHERE isCompleted = 0 ORDER BY lastPlayedAtMillis DESC")
    fun observeContinueWatching(): Flow<List<PlaybackHistoryEntity>>

    @Query("SELECT * FROM playback_history WHERE mediaKey = :mediaKey LIMIT 1")
    suspend fun getByKey(mediaKey: String): PlaybackHistoryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entry: PlaybackHistoryEntity)

    @Query("DELETE FROM playback_history WHERE mediaKey = :mediaKey")
    suspend fun deleteByKey(mediaKey: String)
}

@Dao
interface VideoAlbumDao {
    @Query("SELECT * FROM video_albums ORDER BY createdAtMillis DESC")
    fun observeAllAlbums(): Flow<List<VideoAlbumEntity>>

    @Query("SELECT * FROM video_album_memberships ORDER BY addedAtMillis DESC")
    fun observeAllMemberships(): Flow<List<VideoAlbumMembershipEntity>>

    @Query("SELECT * FROM video_albums WHERE LOWER(name) = LOWER(:name) LIMIT 1")
    suspend fun getAlbumByNameIgnoreCase(name: String): VideoAlbumEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAlbum(album: VideoAlbumEntity): Long

    @Query("DELETE FROM video_albums WHERE id = :albumId")
    suspend fun deleteAlbumById(albumId: Long)

    @Query("DELETE FROM video_album_memberships WHERE albumId = :albumId")
    suspend fun deleteMembershipsForAlbum(albumId: Long)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMembership(membership: VideoAlbumMembershipEntity)

    @Query("DELETE FROM video_album_memberships WHERE albumId = :albumId AND mediaKey = :mediaKey")
    suspend fun deleteMembership(albumId: Long, mediaKey: String)

    @Query("DELETE FROM video_album_memberships WHERE mediaKey = :mediaKey")
    suspend fun deleteMembershipsForMediaKey(mediaKey: String)
}
