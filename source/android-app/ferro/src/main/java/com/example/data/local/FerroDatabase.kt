package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        DownloadTaskEntity::class,
        MediaChapterEntity::class,
        YtDlpReleaseEntity::class,
        StreamBookmarkEntity::class,
        PlaybackHistoryEntity::class,
        VideoAlbumEntity::class,
        VideoAlbumMembershipEntity::class,
        PlaylistEntity::class,
        PlaylistSongEntity::class,
        FavouriteSongEntity::class,
        SongCoverEntity::class,
        MediaEqualizerEntity::class
    ],
    version = 8,
    exportSchema = false
)
abstract class FerroDatabase : RoomDatabase() {
    abstract fun downloadTaskDao(): DownloadTaskDao
    abstract fun mediaChapterDao(): MediaChapterDao
    abstract fun ytDlpReleaseDao(): YtDlpReleaseDao
    abstract fun streamBookmarkDao(): StreamBookmarkDao
    abstract fun playbackHistoryDao(): PlaybackHistoryDao
    abstract fun videoAlbumDao(): VideoAlbumDao
    abstract fun musicDao(): MusicDao
    abstract fun mediaEqualizerDao(): MediaEqualizerDao

    companion object {
        @Volatile
        private var instance: FerroDatabase? = null

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `stream_bookmarks` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `url` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `author` TEXT NOT NULL,
                        `thumbnailUrl` TEXT NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `source` TEXT NOT NULL,
                        `isBroken` INTEGER NOT NULL,
                        `lastError` TEXT,
                        `createdAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `stream_bookmarks` ADD COLUMN `isBookmarked` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `playback_history` (
                        `mediaKey` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `author` TEXT NOT NULL,
                        `thumbnailUrl` TEXT NOT NULL,
                        `uriOrUrl` TEXT NOT NULL,
                        `isStream` INTEGER NOT NULL,
                        `mediaKind` TEXT NOT NULL,
                        `lastPositionMs` INTEGER NOT NULL,
                        `durationMs` INTEGER NOT NULL,
                        `lastPlayedAtMillis` INTEGER NOT NULL,
                        `isCompleted` INTEGER NOT NULL,
                        PRIMARY KEY(`mediaKey`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `video_albums` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `createdAtMillis` INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `video_album_memberships` (
                        `albumId` INTEGER NOT NULL,
                        `mediaKey` TEXT NOT NULL,
                        `addedAtMillis` INTEGER NOT NULL,
                        PRIMARY KEY(`albumId`, `mediaKey`)
                    )
                    """.trimIndent()
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `stream_bookmarks` ADD COLUMN `description` TEXT NOT NULL DEFAULT ''"
                )
                db.execSQL(
                    "ALTER TABLE `playback_history` ADD COLUMN `description` TEXT NOT NULL DEFAULT ''"
                )
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "ALTER TABLE `stream_bookmarks` ADD COLUMN `isMetadataUserEdited` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE `playback_history` ADD COLUMN `playbackSpeed` REAL NOT NULL DEFAULT 1.0"
                )
                db.execSQL(
                    "ALTER TABLE `playback_history` ADD COLUMN `videoRotate` INTEGER NOT NULL DEFAULT 0"
                )
                db.execSQL(
                    "ALTER TABLE `playback_history` ADD COLUMN `isMetadataUserEdited` INTEGER NOT NULL DEFAULT 0"
                )
            }
        }

        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlists` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `createdAtMillis` INTEGER NOT NULL)"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `playlist_songs` (`playlistId` INTEGER NOT NULL, `songKey` TEXT NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`playlistId`, `songKey`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `favourite_songs` (`songKey` TEXT NOT NULL, `addedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`songKey`))"
                )
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `song_covers` (`songKey` TEXT NOT NULL, `source` TEXT NOT NULL, `path` TEXT NOT NULL, PRIMARY KEY(`songKey`))"
                )
            }
        }

        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `media_equalizers` (`mediaKey` TEXT NOT NULL, `enabled` INTEGER NOT NULL, `gains` TEXT NOT NULL, `effects` TEXT NOT NULL, PRIMARY KEY(`mediaKey`))"
                )
            }
        }

        fun getInstance(context: Context): FerroDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    FerroDatabase::class.java,
                    "ferrodl_offline.db"
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8)
                    .fallbackToDestructiveMigration(false)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
