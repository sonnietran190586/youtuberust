package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppDestination
import com.example.core.FerroUiState
import com.example.core.FerroViewModel
import com.example.core.MediaUrlCanonicalizer
import com.example.core.NativeMediaCutterEngine
import com.example.core.ParsedYtDlpMedia
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.FerroDatabase
import com.example.data.local.PlaybackCompletionPolicy
import com.example.data.local.PlaybackHistoryEntity
import com.example.data.local.SettingsStore
import com.example.data.local.StreamBookmarkEntity
import com.example.data.model.DownloadStatus
import com.example.data.model.MediaKind
import com.example.data.model.StreamSource
import com.example.data.remote.YtDlpGitHubService
import com.example.data.repository.FerroRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.robolectric.Shadows.shadowOf
import android.os.Looper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun `NativeMediaCutterEngine generates and losslessly trims 16-bit PCM WAV`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val engine = NativeMediaCutterEngine()
        val src = File(context.cacheDir, "test_full.wav")
        val trimmed = File(context.cacheDir, "test_cut.wav")

        engine.generateDemoAudioWav(src, durationSec = 4)
        assertTrue(src.exists() && src.length() > 44)

        val trimResult = engine.trimMedia(src, trimmed, startMs = 1_000L, endMs = 3_000L)
        assertTrue(trimResult.isSuccess)
        assertTrue(trimmed.exists())
        // 2 seconds of 44100 Hz 16-bit mono PCM + 44 byte header = 176,444 bytes
        assertEquals(44L + 2L * 44_100L * 2L, trimmed.length())

        src.delete()
        trimmed.delete()
    }

    @Test
    fun `FerroDatabase v2 persists StreamBookmarkEntity and updates broken state`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, FerroDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.streamBookmarkDao()
            val id = dao.insertBookmark(
                StreamBookmarkEntity(
                    url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
                    title = "Never Gonna Give You Up",
                    author = "Rick Astley",
                    thumbnailUrl = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg",
                    durationMs = 212_000L,
                    source = StreamSource.YOUTUBE.name
                )
            )
            assertTrue(id > 0L)
            val fetched = dao.getByUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ")
            assertNotNull(fetched)
            assertFalse(fetched!!.isBroken)
            assertEquals(StreamSource.YOUTUBE, fetched.parsedSource)

            dao.updateBrokenState(id, isBroken = true, lastError = "yt-dlp 403 Forbidden")
            val all = dao.observeAllBookmarks().first()
            assertEquals(1, all.size)
            assertTrue(all.first().isBroken)
            assertEquals("yt-dlp 403 Forbidden", all.first().lastError)
        } finally {
            db.close()
        }
    }

    @Test
    fun `FerroDatabase v3 PlaybackHistoryDao orders by lastPlayedAtMillis DESC and excludes completed items`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, FerroDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.playbackHistoryDao()
            val older = PlaybackHistoryEntity(
                mediaKey = "file:///storage/older.mp4",
                title = "Older Video",
                author = "Local",
                uriOrUrl = "/storage/older.mp4",
                isStream = false,
                mediaKind = MediaKind.VIDEO.name,
                lastPositionMs = 30_000L,
                durationMs = 120_000L,
                lastPlayedAtMillis = 1_000L,
                isCompleted = PlaybackCompletionPolicy.isCompleted(30_000L, 120_000L)
            )
            val newest = PlaybackHistoryEntity(
                mediaKey = "https://www.youtube.com/watch?v=newest123",
                title = "Newest Stream",
                author = "FerroChannel",
                uriOrUrl = "https://www.youtube.com/watch?v=newest123",
                isStream = true,
                mediaKind = MediaKind.VIDEO.name,
                lastPositionMs = 72_000L,
                durationMs = 168_000L,
                lastPlayedAtMillis = 5_000L,
                isCompleted = PlaybackCompletionPolicy.isCompleted(72_000L, 168_000L)
            )
            val finished = PlaybackHistoryEntity(
                mediaKey = "file:///storage/finished.mp3",
                title = "Finished Audio",
                author = "Local",
                uriOrUrl = "/storage/finished.mp3",
                isStream = false,
                mediaKind = MediaKind.AUDIO.name,
                lastPositionMs = 96_000L,
                durationMs = 100_000L,
                lastPlayedAtMillis = 9_000L,
                isCompleted = PlaybackCompletionPolicy.isCompleted(96_000L, 100_000L)
            )

            dao.upsert(older)
            dao.upsert(newest)
            dao.upsert(finished)

            val continueList = dao.observeContinueWatching().first()
            assertEquals(2, continueList.size)
            assertEquals("https://www.youtube.com/watch?v=newest123", continueList[0].mediaKey)
            assertEquals("file:///storage/older.mp4", continueList[1].mediaKey)
            assertEquals(72_000L, continueList[0].lastPositionMs)

            // Mark newest as completed (>= 95%) -> disappears from Continue Watching
            dao.upsert(
                newest.copy(
                    lastPositionMs = 162_000L,
                    lastPlayedAtMillis = 10_000L,
                    isCompleted = PlaybackCompletionPolicy.isCompleted(162_000L, 168_000L)
                )
            )
            val afterFinish = dao.observeContinueWatching().first()
            assertEquals(1, afterFinish.size)
            assertEquals("file:///storage/older.mp4", afterFinish.first().mediaKey)
        } finally {
            db.close()
        }
    }

    @Test
    fun `FerroDatabase v3 StreamBookmarkDao toggles isBookmarked and filters observeBookmarked`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, FerroDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val dao = db.streamBookmarkDao()
            val id1 = dao.insertBookmark(
                StreamBookmarkEntity(
                    url = "https://www.youtube.com/watch?v=alpha",
                    title = "Alpha Stream",
                    source = StreamSource.YOUTUBE.name,
                    createdAtMillis = 1_000L,
                    isBookmarked = false
                )
            )
            val id2 = dao.insertBookmark(
                StreamBookmarkEntity(
                    url = "https://www.facebook.com/watch/?v=beta",
                    title = "Beta Stream",
                    source = StreamSource.FACEBOOK.name,
                    createdAtMillis = 2_000L,
                    isBookmarked = true
                )
            )

            val initialSaved = dao.observeBookmarked().first()
            assertEquals(1, initialSaved.size)
            assertEquals(id2, initialSaved.first().id)

            // Bookmark id1 -> both now appear in observeBookmarked ordered by createdAtMillis DESC
            dao.setBookmarked(id1, true)
            val afterSave = dao.observeBookmarked().first()
            assertEquals(listOf(id2, id1), afterSave.map { it.id })

            // Unbookmark id2 -> removed from Saved but kept in Stream Watchlist
            dao.setBookmarked(id2, false)
            val afterUnsave = dao.observeBookmarked().first()
            assertEquals(listOf(id1), afterUnsave.map { it.id })
            assertEquals(2, dao.observeAllBookmarks().first().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `MIGRATION_2_3 upgrades v2 DB to v3`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "mig23.db"

        // 1. Create an actual v2 SQLite database file matching FerroDatabase v2 schema
        val rawDb = context.openOrCreateDatabase(dbName, Context.MODE_PRIVATE, null)
        try {
            rawDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `download_tasks` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `url` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `author` TEXT NOT NULL,
                    `mediaKind` TEXT NOT NULL,
                    `status` TEXT NOT NULL,
                    `downloadedBytes` INTEGER NOT NULL,
                    `totalBytes` INTEGER NOT NULL,
                    `speedBytesPerSec` INTEGER NOT NULL,
                    `threadCount` INTEGER NOT NULL,
                    `durationMs` INTEGER NOT NULL,
                    `localPath` TEXT NOT NULL,
                    `mimeType` TEXT NOT NULL,
                    `thumbnailUrl` TEXT NOT NULL,
                    `cutStartMs` INTEGER,
                    `cutEndMs` INTEGER,
                    `scheduledAtMillis` INTEGER,
                    `ytDlpCommand` TEXT NOT NULL,
                    `errorMessage` TEXT,
                    `createdAtMillis` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `media_chapters` (
                    `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                    `mediaPath` TEXT NOT NULL,
                    `title` TEXT NOT NULL,
                    `startMs` INTEGER NOT NULL,
                    `endMs` INTEGER NOT NULL
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                CREATE TABLE IF NOT EXISTS `ytdlp_releases` (
                    `channel` TEXT NOT NULL,
                    `tagName` TEXT NOT NULL,
                    `releaseName` TEXT NOT NULL,
                    `publishedAt` TEXT NOT NULL,
                    `notesPreview` TEXT NOT NULL,
                    `htmlUrl` TEXT NOT NULL,
                    `assetCount` INTEGER NOT NULL,
                    `checkedAtMillis` INTEGER NOT NULL,
                    PRIMARY KEY(`channel`)
                )
                """.trimIndent()
            )
            rawDb.execSQL(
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
            rawDb.execSQL(
                """
                INSERT INTO `stream_bookmarks`
                (`url`, `title`, `author`, `thumbnailUrl`, `durationMs`, `source`, `isBroken`, `lastError`, `createdAtMillis`)
                VALUES ('https://www.youtube.com/watch?v=v2row', 'Legacy V2 Stream', 'Sonnie', '', 180000, 'YOUTUBE', 0, NULL, 123456)
                """.trimIndent()
            )
            rawDb.version = 2
        } finally {
            rawDb.close()
        }

        // 2. Open via Room v5 with MIGRATION_2_3 + MIGRATION_3_4 + MIGRATION_4_5 (NO fallbackToDestructiveMigration!)
        val migratedDb = Room.databaseBuilder(context, FerroDatabase::class.java, dbName)
            .addMigrations(
                FerroDatabase.MIGRATION_1_2,
                FerroDatabase.MIGRATION_2_3,
                FerroDatabase.MIGRATION_3_4,
                FerroDatabase.MIGRATION_4_5,
                FerroDatabase.MIGRATION_5_6,
                FerroDatabase.MIGRATION_6_7,
                FerroDatabase.MIGRATION_7_8
            )
            .allowMainThreadQueries()
            .build()
        try {
            val streamDao = migratedDb.streamBookmarkDao()
            val allStreams = streamDao.observeAllBookmarks().first()
            assertEquals(1, allStreams.size)
            val legacy = allStreams.first()
            assertEquals("Legacy V2 Stream", legacy.title)
            assertFalse(legacy.isBookmarked)
            assertTrue(streamDao.observeBookmarked().first().isEmpty())

            // Toggle isBookmarked on the migrated row
            streamDao.setBookmarked(legacy.id, true)
            assertEquals(1, streamDao.observeBookmarked().first().size)

            // Verify newly created playback_history table works
            val historyDao = migratedDb.playbackHistoryDao()
            historyDao.upsert(
                PlaybackHistoryEntity(
                    mediaKey = legacy.url,
                    title = legacy.title,
                    author = legacy.author,
                    uriOrUrl = legacy.url,
                    isStream = true,
                    mediaKind = MediaKind.VIDEO.name,
                    lastPositionMs = 42_000L,
                    durationMs = 180_000L,
                    lastPlayedAtMillis = 999_000L,
                    isCompleted = false
                )
            )
            val cw = historyDao.observeContinueWatching().first()
            assertEquals(1, cw.size)
            assertEquals(42_000L, cw.first().lastPositionMs)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
        }
    }

    private fun awaitUiState(
        vm: FerroViewModel,
        timeoutMs: Long = 5_000L,
        predicate: (FerroUiState) -> Boolean
    ): FerroUiState {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate(vm.uiState.value) && System.currentTimeMillis() < deadline) {
            shadowOf(Looper.getMainLooper()).idle()
            Thread.sleep(15)
        }
        val current = vm.uiState.value
        assertTrue("Timed out waiting for expected FerroUiState; actual=$current", predicate(current))
        return current
    }

    @Test
    fun `FerroViewModel tracks openedFromShare and sets autoEnterFullscreenPlayer for shared video stream`() {
        val app = ApplicationProvider.getApplicationContext<android.app.Application>()
        val store = ViewModelStore()
        val vm = ViewModelProvider(
            store,
            ViewModelProvider.AndroidViewModelFactory.getInstance(app)
        )[FerroViewModel::class.java]
        val collectorScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        collectorScope.launch { vm.uiState.collect {} }
        try {
            // 1. Normal QuickAdd open -> openedFromShare = false -> stream does not auto-fullscreen
            vm.openQuickAddSheet(prefillUrl = "https://www.youtube.com/watch?v=normal123")
            val normalQuickAdd = awaitUiState(vm) { it.quickAdd.isVisible }
            assertFalse(normalQuickAdd.quickAdd.openedFromShare)
            vm.streamQuickAddUrl()
            val afterNormalStream = awaitUiState(vm) { it.destination == AppDestination.PLAYER && !it.quickAdd.isVisible }
            assertFalse(afterNormalStream.autoEnterFullscreenPlayer)

            // 2. Dismiss resets openedFromShare
            vm.handleSharedText("Check https://www.youtube.com/watch?v=dismissed1")
            awaitUiState(vm) { it.quickAdd.isVisible && it.quickAdd.openedFromShare }
            vm.dismissQuickAddSheet()
            val afterDismiss = awaitUiState(vm) { !it.quickAdd.isVisible }
            assertFalse(afterDismiss.quickAdd.openedFromShare)

            // 3. Shared link via handleSharedText -> AUDIO stays inline
            vm.handleSharedText("Watch this: https://www.youtube.com/watch?v=audioOnly1")
            val sharedAudioQuickAdd = awaitUiState(vm) { it.quickAdd.isVisible && it.quickAdd.openedFromShare }
            assertEquals("https://www.youtube.com/watch?v=audioOnly1", sharedAudioQuickAdd.quickAdd.urlInput)
            vm.updateQuickAddMediaKind(MediaKind.AUDIO)
            vm.streamQuickAddUrl()
            val afterAudioStream = awaitUiState(vm) { it.destination == AppDestination.PLAYER && !it.quickAdd.isVisible }
            assertFalse(afterAudioStream.autoEnterFullscreenPlayer)

            // 4. Shared link via handleSharedText -> VIDEO -> sets autoEnterFullscreenPlayer = true alongside PLAYER nav
            vm.handleSharedText("Check this video https://www.youtube.com/watch?v=videoShare99")
            val sharedVideoQuickAdd = awaitUiState(vm) { it.quickAdd.isVisible && it.quickAdd.openedFromShare }
            assertEquals(MediaKind.VIDEO, sharedVideoQuickAdd.quickAdd.mediaKind)
            vm.streamQuickAddUrl()
            val afterVideoStream = awaitUiState(vm) {
                it.destination == AppDestination.PLAYER &&
                    !it.quickAdd.isVisible &&
                    it.autoEnterFullscreenPlayer
            }
            assertTrue(afterVideoStream.autoEnterFullscreenPlayer)
            assertFalse(afterVideoStream.quickAdd.openedFromShare)

            // 5. Consuming clears autoEnterFullscreenPlayer
            vm.consumeAutoEnterFullscreenPlayer()
            awaitUiState(vm) { !it.autoEnterFullscreenPlayer }

            // 6. Calling another playback action cancels pending stream loading & autoFullscreen
            vm.handleSharedText("https://www.youtube.com/watch?v=cancelMe99")
            awaitUiState(vm) { it.quickAdd.isVisible && it.quickAdd.openedFromShare }
            vm.streamQuickAddUrl()
            awaitUiState(vm) { it.destination == AppDestination.PLAYER && it.autoEnterFullscreenPlayer }
            vm.createPlayableAudioSample()
            val afterOtherPlay = awaitUiState(vm) { !it.autoEnterFullscreenPlayer && !it.isLoadingStream }
            assertFalse(afterOtherPlay.autoEnterFullscreenPlayer)
            assertFalse(afterOtherPlay.isLoadingStream)
        } finally {
            collectorScope.cancel()
            store.clear()
        }
    }

    @Test
    fun `ShareActivity ACTION_SEND intent and onNewIntent open QuickAddSheet with openedFromShare true`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val context = ApplicationProvider.getApplicationContext<Context>()
        val shareIntent = Intent(context, ShareActivity::class.java).apply {
            action = Intent.ACTION_SEND
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, "Share video https://www.youtube.com/watch?v=shareIntent42")
        }
        val controller = org.robolectric.Robolectric.buildActivity(ShareActivity::class.java, shareIntent).setup()
        var vmRef: FerroViewModel? = null
        try {
            val activity = controller.get()
            val vm = ViewModelProvider(activity)[FerroViewModel::class.java]
            vmRef = vm
            val loaded = awaitUiState(vm) { it.quickAdd.isVisible }
            assertTrue("Expected openedFromShare=true from ACTION_SEND", loaded.quickAdd.openedFromShare)
            assertEquals("https://www.youtube.com/watch?v=shareIntent42", loaded.quickAdd.urlInput)

            // Second ACTION_SEND delivered via onNewIntent with charset parameter
            val secondIntent = Intent(context, ShareActivity::class.java).apply {
                action = Intent.ACTION_SEND
                type = "text/plain; charset=utf-8"
                putExtra(Intent.EXTRA_TEXT, "Second share https://www.youtube.com/watch?v=secondShare77")
            }
            controller.newIntent(secondIntent)
            val reopened = awaitUiState(vm) { it.quickAdd.urlInput.contains("secondShare77") }
            assertTrue("Expected openedFromShare=true from onNewIntent ACTION_SEND", reopened.quickAdd.openedFromShare)
            assertEquals("https://www.youtube.com/watch?v=secondShare77", reopened.quickAdd.urlInput)
        } finally {
            vmRef?.dismissQuickAddSheet()
            runCatching {
                val act = controller.get()
                ViewModelProvider(act)[FerroViewModel::class.java].playerEngine.closePlayer()
            }
            shadowOf(Looper.getMainLooper()).idle()
            controller.pause().stop().destroy()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    @Test
    fun `FerroRepository deduplicates canonical Facebook stream bookmarks and resolves playback history across share URLs`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, FerroDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = FerroRepository(
                taskDao = db.downloadTaskDao(),
                chapterDao = db.mediaChapterDao(),
                releaseDao = db.ytDlpReleaseDao(),
                streamBookmarkDao = db.streamBookmarkDao(),
                playbackHistoryDao = db.playbackHistoryDao(),
                settingsStore = SettingsStore(context),
                ytDlpGitHubService = YtDlpGitHubService()
            )

            val shareUrl = "https://www.facebook.com/share/v/abc/?mibextid=wwXIfr"
            val reelUrl = "https://m.facebook.com/reel/1234567890/?rdid=xyz"
            val extracted = ParsedYtDlpMedia(
                id = "1234567890",
                title = "Canonical FB Video",
                author = "Creator",
                durationMs = 150_000L,
                thumbnailUrl = "",
                streamUrl = "https://cdn.fb.example/video.mp4",
                webpageUrl = "https://www.facebook.com/watch/?v=1234567890",
                ext = "mp4",
                httpHeaders = emptyMap(),
                formats = emptyList(),
                requestedFormats = emptyList(),
                isDash = false,
                chapters = emptyList()
            )
            val canonicalKey = MediaUrlCanonicalizer.resolveCanonicalMediaKey(shareUrl, extracted)
            val canonicalPlayable = MediaUrlCanonicalizer.resolveCanonicalPlayableUrl(shareUrl, extracted)

            val firstId = repo.upsertStreamBookmark(
                url = canonicalPlayable,
                title = "Canonical FB Video",
                author = "Creator",
                thumbnailUrl = "",
                durationMs = 150_000L,
                canonicalKey = canonicalKey,
                alternateUrls = listOf(shareUrl, extracted.webpageUrl)
            )
            repo.setStreamBookmarkSaved(firstId, true)

            // Upserting the same video via a different mobile reel URL with tracking params updates existing row instead of duplicating
            val secondId = repo.upsertStreamBookmark(
                url = MediaUrlCanonicalizer.resolveCanonicalPlayableUrl(reelUrl, null),
                title = "Canonical FB Video",
                author = "Creator",
                thumbnailUrl = "",
                durationMs = 150_000L,
                canonicalKey = MediaUrlCanonicalizer.resolveCanonicalMediaKey(reelUrl, null),
                alternateUrls = listOf(reelUrl)
            )
            assertEquals(firstId, secondId)
            val allBookmarks = repo.allStreamBookmarks.first()
            assertEquals(1, allBookmarks.size)
            assertTrue(allBookmarks.first().isBookmarked)

            // Save playback progress under canonical key and look it up using candidate keys from reelUrl
            repo.upsertPlaybackHistory(
                PlaybackHistoryEntity(
                    mediaKey = canonicalKey,
                    title = "Canonical FB Video",
                    author = "Creator",
                    uriOrUrl = canonicalPlayable,
                    isStream = true,
                    mediaKind = MediaKind.VIDEO.name,
                    lastPositionMs = 63_000L,
                    durationMs = 150_000L,
                    lastPlayedAtMillis = 123_456L,
                    isCompleted = false
                )
            )
            val candidates = MediaUrlCanonicalizer.candidateLookupKeys(reelUrl, null)
            var foundPos = 0L
            for (k in candidates) {
                val h = repo.getPlaybackHistory(k)
                if (h != null && !h.isCompleted && h.lastPositionMs > 0L) {
                    foundPos = h.lastPositionMs
                    break
                }
            }
            assertEquals(63_000L, foundPos)
        } finally {
            db.close()
        }
    }

    @Test
    fun `FerroViewModel plays a pasted link from the lookup made when it was pasted`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val store = ViewModelStore()
        val vm = ViewModelProvider(
            store,
            ViewModelProvider.AndroidViewModelFactory.getInstance(app)
        )[FerroViewModel::class.java]
        val collectorScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        collectorScope.launch { vm.uiState.collect {} }
        val lookups = mutableListOf<MediaKind>()
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        fun media(id: String): ParsedYtDlpMedia {
            val streamUrl = "http://127.0.0.1:1/reuse_$id.mp4"
            ShadowMediaPlayer.addMediaInfo(
                DataSource.toDataSource(app, Uri.parse(streamUrl), emptyMap()),
                ShadowMediaPlayer.MediaInfo(120_000, 10)
            )
            return ParsedYtDlpMedia(
                id = id, title = "Reuse $id", author = "A", durationMs = 120_000L, thumbnailUrl = "",
                streamUrl = streamUrl, webpageUrl = "https://www.facebook.com/watch/?v=$id", ext = "mp4",
                httpHeaders = emptyMap(), formats = emptyList(), requestedFormats = emptyList(),
                isDash = false, chapters = emptyList()
            )
        }
        try {
            vm.mediaExtractorOverride = { raw, kind, _ ->
                lookups += kind
                if (raw.contains("444")) gate.await()
                Result.success(listOf(media(raw.substringAfter("v="))))
            }

            // The details are shown, then Play
            vm.handleSharedText("https://www.facebook.com/watch/?v=1112223331")
            awaitUiState(vm) { it.quickAdd.isVisible && it.quickAdd.originalProbedTitle.isNotBlank() }
            vm.streamQuickAddUrl()
            awaitUiState(vm) { it.player.isLoaded && it.player.mediaKey == "facebook:1112223331" }
            assertEquals(1, lookups.size)

            // Play while the lookup still runs: it is waited for, not started again
            lookups.clear()
            vm.handleSharedText("https://www.facebook.com/watch/?v=3334445551")
            awaitUiState(vm) { it.quickAdd.isProbing }
            vm.streamQuickAddUrl()
            shadowOf(Looper.getMainLooper()).idle()
            gate.complete(Unit)
            awaitUiState(vm) { it.player.isLoaded && it.player.mediaKey == "facebook:3334445551" }
            assertEquals(1, lookups.size)

            // A file holding picture and sound together: sound only needs its own lookup
            lookups.clear()
            vm.handleSharedText("https://www.facebook.com/watch/?v=1112223332")
            awaitUiState(vm) { it.quickAdd.isVisible && it.quickAdd.originalProbedTitle.isNotBlank() }
            vm.updateQuickAddMediaKind(MediaKind.AUDIO)
            vm.streamQuickAddUrl()
            awaitUiState(vm) { it.player.isLoaded && it.player.mediaKey == "facebook:1112223332" }
            assertEquals(listOf(MediaKind.VIDEO, MediaKind.AUDIO), lookups)
        } finally {
            vm.mediaExtractorOverride = null
            collectorScope.cancel()
            store.clear()
        }
    }

    @Test
    fun `FerroViewModel resumes playback across different Facebook share URLs in streamQuickAddUrl, playStreamBookmark, and openTaskInPlayer`() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val streamMediaUrl = "http://127.0.0.1:1/fb_stream_9988776655.mp4"
        val localDownloadedFile = File(app.cacheDir, "fb_offline_9988776655.wav")
        kotlinx.coroutines.runBlocking {
            NativeMediaCutterEngine().generateDemoAudioWav(localDownloadedFile, durationSec = 120)
        }

        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(app, Uri.parse(streamMediaUrl), emptyMap()),
            ShadowMediaPlayer.MediaInfo(120_000, 10)
        )
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(localDownloadedFile.absolutePath),
            ShadowMediaPlayer.MediaInfo(120_000, 10)
        )

        val store = ViewModelStore()
        val vm = ViewModelProvider(
            store,
            ViewModelProvider.AndroidViewModelFactory.getInstance(app)
        )[FerroViewModel::class.java]
        val collectorScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        collectorScope.launch { vm.uiState.collect {} }

        try {
            val shareUrl = "https://www.facebook.com/share/v/abc9988/?mibextid=wwXIfr"
            val reelUrl = "https://m.facebook.com/reel/9988776655/?rdid=xyz"
            val watchUrl = "https://web.facebook.com/watch/?v=9988776655&__cft__[0]=AZX"

            vm.mediaExtractorOverride = { raw, _, _ ->
                Result.success(
                    listOf(
                        ParsedYtDlpMedia(
                            id = "9988776655",
                            title = "Shared FB Video",
                            author = "FB Creator",
                            durationMs = 120_000L,
                            thumbnailUrl = "",
                            streamUrl = streamMediaUrl,
                            webpageUrl = if (raw.contains("reel")) {
                                "https://www.facebook.com/reel/9988776655/"
                            } else {
                                "https://www.facebook.com/watch/?v=9988776655"
                            },
                            ext = "mp4",
                            httpHeaders = emptyMap(),
                            formats = emptyList(),
                            requestedFormats = emptyList(),
                            isDash = false,
                            chapters = emptyList()
                        )
                    )
                )
            }

            // 1. First share via QuickAdd -> loads with canonical mediaKey "facebook:9988776655"
            vm.handleSharedText("Check this $shareUrl")
            awaitUiState(vm) { it.quickAdd.isVisible && !it.quickAdd.isProbing }
            vm.streamQuickAddUrl()
            val firstLoaded = awaitUiState(vm) {
                it.player.isLoaded && it.player.mediaKey == "facebook:9988776655"
            }
            assertEquals("facebook:9988776655", firstLoaded.player.mediaKey)
            assertEquals(1, firstLoaded.streamBookmarks.count {
                MediaUrlCanonicalizer.canonicalizeUrl(it.url) == "facebook:9988776655"
            })

            // Seek to 47,500ms and close player -> persists playback_history under "facebook:9988776655"
            vm.playerEngine.seekTo(47_500L)
            vm.playerEngine.closePlayer()
            awaitUiState(vm) {
                !it.player.isLoaded && it.continueWatching.any { h ->
                    h.mediaKey == "facebook:9988776655" && h.lastPositionMs == 47_500L
                }
            }

            // 2. Reshare the same video via mobile reel URL -> must resume at 47,500ms without duplicating bookmark
            vm.handleSharedText("Watch again $reelUrl")
            awaitUiState(vm) { it.quickAdd.isVisible && !it.quickAdd.isProbing }
            vm.streamQuickAddUrl()
            val secondLoaded = awaitUiState(vm) {
                it.player.isLoaded && it.player.mediaKey == "facebook:9988776655"
            }
            assertEquals(47_500L, secondLoaded.player.positionMs)
            assertEquals(
                1,
                secondLoaded.streamBookmarks.count {
                    MediaUrlCanonicalizer.canonicalizeUrl(it.url) == "facebook:9988776655"
                }
            )

            // 3. playStreamBookmark on that canonical bookmark also resumes at 47,500ms
            val savedBookmark = secondLoaded.streamBookmarks.first {
                MediaUrlCanonicalizer.canonicalizeUrl(it.url) == "facebook:9988776655"
            }
            vm.playerEngine.closePlayer()
            awaitUiState(vm) { !it.player.isLoaded }
            vm.playStreamBookmark(savedBookmark)
            val bookmarkLoaded = awaitUiState(vm) {
                it.player.isLoaded && it.player.mediaKey == "facebook:9988776655"
            }
            assertEquals(47_500L, bookmarkLoaded.player.positionMs)

            // 4. openTaskInPlayer on a downloaded task with the Facebook watch URL also resumes at 47,500ms
            vm.playerEngine.closePlayer()
            awaitUiState(vm) { !it.player.isLoaded }
            vm.openTaskInPlayer(
                DownloadTaskEntity(
                    id = 777L,
                    url = watchUrl,
                    title = "Shared FB Video",
                    author = "FB Creator",
                    mediaKind = MediaKind.VIDEO.name,
                    status = DownloadStatus.COMPLETED.name,
                    localPath = localDownloadedFile.absolutePath
                )
            )
            val taskLoaded = awaitUiState(vm) {
                it.player.isLoaded && it.player.filePath == localDownloadedFile.absolutePath
            }
            assertEquals(47_500L, taskLoaded.player.positionMs)
        } finally {
            vm.mediaExtractorOverride = null
            collectorScope.cancel()
            store.clear()
            localDownloadedFile.delete()
        }
    }

    @Test
    fun `FerroDatabase v4 VideoAlbumDao creates hashtag albums, tags videos, and cascades on delete`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val db = Room.inMemoryDatabaseBuilder(context, FerroDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val repo = FerroRepository(
                taskDao = db.downloadTaskDao(),
                chapterDao = db.mediaChapterDao(),
                releaseDao = db.ytDlpReleaseDao(),
                streamBookmarkDao = db.streamBookmarkDao(),
                playbackHistoryDao = db.playbackHistoryDao(),
                settingsStore = SettingsStore(context),
                ytDlpGitHubService = YtDlpGitHubService(),
                videoAlbumDao = db.videoAlbumDao()
            )
            val id1 = repo.createVideoAlbum("#Anime")
            val dupId = repo.createVideoAlbum("anime")
            assertTrue(id1 > 0L)
            assertEquals(id1, dupId)

            val mediaKey = "content://media/external/video/media/42"
            repo.setVideoAlbumMembership(id1, mediaKey, true)
            assertEquals(1, repo.allVideoAlbums.first().size)
            assertEquals("Anime", repo.allVideoAlbums.first().first().name)
            assertEquals(1, repo.allVideoAlbumMemberships.first().size)
            assertEquals(mediaKey, repo.allVideoAlbumMemberships.first().first().mediaKey)

            repo.deleteVideoAlbum(id1)
            assertTrue(repo.allVideoAlbums.first().isEmpty())
            assertTrue(repo.allVideoAlbumMemberships.first().isEmpty())
        } finally {
            db.close()
        }
    }
}
