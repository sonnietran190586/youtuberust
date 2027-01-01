package com.example

import android.media.AudioManager
import com.example.core.AppDestination
import com.example.core.AmbilightShaderMath
import com.example.core.AudioFocusAction
import com.example.core.AudioFocusStateMachine
import com.example.core.BlackBarDetector
import com.example.core.DownloadQueueCoordinator
import com.example.core.DecoupledAmbilightPolicy
import com.example.core.FerroUiState
import com.example.core.FfmpegPlanBuilder
import com.example.core.HoldSpeedSwipeCalculator
import com.example.core.HomeFilter
import com.example.core.MediaUrlCanonicalizer
import com.example.core.MpvPendingSeekResolver
import com.example.core.MpvSnapshotParser
import com.example.core.ParsedMpvSnapshot
import com.example.core.ParsedYtDlpMedia
import com.example.core.QueueTab
import com.example.core.QuickAddFullscreenPolicy
import com.example.core.QuickAddSheetState
import com.example.core.ScreenPowerDecision
import com.example.core.SoftScreenSleepPolicy
import com.example.core.VideoAspectMode
import com.example.core.YtDlpExtractorEngine
import com.example.core.YtDlpJsonCodec
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.HomeFeedItem
import com.example.data.local.HomeFeedSorter
import com.example.data.local.HomeTaskSorter
import com.example.data.local.PlaybackCompletionPolicy
import com.example.data.local.PlaybackHistoryEntity
import com.example.data.local.StreamBookmarkEntity
import com.example.data.model.AmbilightConfig
import com.example.data.model.CutRangeValidator
import com.example.data.model.DownloadStatus
import com.example.data.model.EngineBackend
import com.example.data.model.FormatUtils
import com.example.data.model.MediaKind
import com.example.data.model.StreamSource
import com.example.data.model.StreamSourceClassifier
import com.example.data.model.TitleWordEditor
import com.example.data.model.YtDlpChannel
import com.example.data.model.YtDlpCommandBuilder
import com.example.data.remote.GitHubAssetDto
import com.example.data.remote.GitHubReleaseDto
import com.example.data.remote.YtDlpReleaseParser
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.ferroStringsFor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

/**
 * Seam-level behavior unit tests following Matt Pocock TDD discipline:
 * tests public contracts without implementation coupling.
 */
class FerroSeamUnitTest {

    @Test
    fun `CutRangeValidator builds valid yt-dlp section argument and clamps bounds`() {
        val result = CutRangeValidator.validate(startMs = 15_000L, endMs = 135_000L, totalMs = 90_000L)
        assertTrue(result.isSuccess)
        val plan = result.getOrThrow()
        assertEquals(15_000L, plan.startMs)
        assertEquals(90_000L, plan.endMs)
        assertEquals(75_000L, plan.durationMs)
        assertEquals("*00:15-01:30", plan.ytDlpSectionArg)
    }

    @Test
    fun `CutRangeValidator rejects inverted or empty ranges`() {
        val result = CutRangeValidator.validate(startMs = 45_000L, endMs = 30_000L, totalMs = 120_000L)
        assertTrue(result.isFailure)
    }

    @Test
    fun `YtDlpCommandBuilder clamps threads and includes download sections when provided`() {
        val cut = CutRangeValidator.validate(5_000L, 25_000L, 60_000L).getOrThrow()
        val cmd = YtDlpCommandBuilder.buildExtractCommand(
            url = "https://example.com/watch?v=abc",
            mediaKind = MediaKind.AUDIO,
            threads = 16,
            cutPlan = cut
        )
        assertTrue(cmd.contains("-f bestaudio/best"))
        assertTrue(cmd.contains("-N 8"))
        assertTrue(cmd.contains("--download-sections *00:05-00:25"))
        assertTrue(cmd.endsWith("https://example.com/watch?v=abc"))
    }

    @Test
    fun `YtDlpReleaseParser maps GitHub DTO and detects newer tag`() {
        val dto = GitHubReleaseDto(
            tagName = "2026.12.10",
            name = "yt-dlp 2026.12.10",
            publishedAt = "2026-12-10T18:22:00Z",
            body = "### Core\n- Fix extractor signatures\n- Improve HLS speed",
            htmlUrl = "https://github.com/yt-dlp/yt-dlp/releases/tag/2026.12.10",
            assets = listOf(GitHubAssetDto(name = "yt-dlp", size = 3_200_000L))
        )
        val entity = YtDlpReleaseParser.toEntity(YtDlpChannel.STABLE, dto, nowMillis = 1234L)
        assertEquals("2026.12.10", entity.tagName)
        assertEquals("2026-12-10", entity.publishedAt)
        assertEquals(1, entity.assetCount)
        assertTrue(YtDlpReleaseParser.isUpdateAvailable("2025.01.15", entity.tagName))
        assertFalse(YtDlpReleaseParser.isUpdateAvailable("2026.12.10", entity.tagName))
    }

    @Test
    fun `FormatUtils formats byte sizes, speeds, and URL titles cleanly`() {
        assertEquals("1.5 MB", FormatUtils.formatBytes(1_572_864L))
        assertEquals("2.0 MB/s", FormatUtils.formatSpeed(2 * 1024 * 1024L))
        assertEquals("sample clip.mp4", FormatUtils.extractTitleFromUrl("https://cdn.example.com/media/sample_clip.mp4?token=1"))
    }

    @Test
    fun `AppDestination exposes separate LIBRARY and SETTINGS destinations`() {
        val destinations = AppDestination.entries
        assertTrue(destinations.contains(AppDestination.LIBRARY))
        assertTrue(destinations.contains(AppDestination.SETTINGS))
        val initial = FerroUiState()
        assertEquals(AppDestination.HOME, initial.destination)
        assertTrue(initial.deviceMedia.isEmpty())
    }

    @Test
    fun `YtDlpJsonCodec parses DASH requested_formats, http_headers, and NDJSON playlists`() {
        val dashJson = """
            {
              "id": "yt99",
              "title": "Cinema Demo",
              "channel": "FerroStudio",
              "duration": 180.0,
              "ext": "mp4",
              "http_headers": {"User-Agent": "YoutubeRust", "Referer": "https://youtube.com/"},
              "requested_formats": [
                {
                  "format_id": "137",
                  "ext": "mp4",
                  "url": "https://cdn.example.com/v1080.mp4",
                  "vcodec": "avc1",
                  "acodec": "none",
                  "height": 1080,
                  "filesize": 40000000
                },
                {
                  "format_id": "140",
                  "ext": "m4a",
                  "url": "https://cdn.example.com/a128.m4a",
                  "vcodec": "none",
                  "acodec": "mp4a",
                  "filesize_approx": 3000000
                }
              ],
              "formats": [
                {
                  "format_id": "18",
                  "ext": "mp4",
                  "url": "https://cdn.example.com/muxed360.mp4",
                  "vcodec": "avc1",
                  "acodec": "mp4a",
                  "height": 360
                }
              ]
            }
        """.trimIndent()

        val parsed = YtDlpJsonCodec.parseRawOutput(dashJson).getOrThrow()
        assertEquals(1, parsed.size)
        val item = parsed.first()
        assertTrue(item.isDash)
        assertNotNull(item.dashVideoFormat)
        assertNotNull(item.dashAudioFormat)
        assertEquals(1080, item.dashVideoFormat?.height)
        assertEquals("https://youtube.com/", item.dashAudioFormat?.httpHeaders?.get("Referer"))
        assertEquals(1, item.formats.size)

        val ndjson = """
            WARNING: fallback client
            {"id": "p1", "title": "Song 1", "url": "https://cdn.example.com/1.m4a", "ext": "m4a"}
            {"id": "p2", "title": "Song 2", "url": "https://cdn.example.com/2.m4a", "ext": "m4a"}
        """.trimIndent()
        val playlist = YtDlpJsonCodec.parseRawOutput(ndjson).getOrThrow()
        assertEquals(2, playlist.size)
        assertEquals("p2", playlist[1].id)

        assertTrue(YtDlpJsonCodec.parseRawOutput("   ").isFailure)
    }

    @Test
    fun `FfmpegPlanBuilder produces valid DASH mux and A-B cut arguments`() {
        val mp4Args = FfmpegPlanBuilder.buildDashMuxArgs("/tmp/v.mp4", "/tmp/a.m4a", "/tmp/out.mp4").getOrThrow()
        assertTrue(mp4Args.contains("-movflags"))
        assertTrue(mp4Args.contains("+faststart"))
        assertEquals("/tmp/out.mp4", mp4Args.last())

        val mkvArgs = FfmpegPlanBuilder.buildDashMuxArgs("/tmp/v.webm", "/tmp/a.opus", "/tmp/out.mkv").getOrThrow()
        assertFalse(mkvArgs.contains("-movflags"))
        assertEquals("/tmp/out.mkv", mkvArgs.last())

        val cutArgs = FfmpegPlanBuilder.buildCutArgs("/tmp/in.mkv", "/tmp/clip.mkv", 12_500L, 45_750L, 120_000L).getOrThrow()
        assertEquals("-ss", cutArgs[1])
        assertEquals("00:00:12.500", cutArgs[2])
        assertEquals("-t", cutArgs[5])
        assertEquals("00:00:33.250", cutArgs[6])

        assertTrue(FfmpegPlanBuilder.buildDashMuxArgs("", "/tmp/a.m4a", "/tmp/out.mp4").isFailure)
        assertTrue(FfmpegPlanBuilder.buildCutArgs("/tmp/in.mp4", "/tmp/out.mp4", 30_000L, 10_000L, 60_000L).isFailure)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `DownloadQueueCoordinator enforces maxConcurrent and promotes queued tasks`() = runTest {
        val gates = mapOf(
            1L to CompletableDeferred<Unit>(),
            2L to CompletableDeferred<Unit>(),
            3L to CompletableDeferred<Unit>()
        )
        val runningNow = AtomicInteger(0)
        val peakRunning = AtomicInteger(0)
        val completed = mutableListOf<Long>()
        var idleCalled = false

        val coordinator = DownloadQueueCoordinator(
            scope = this,
            initialMaxConcurrent = 2,
            onExecute = { id, _ ->
                val cur = runningNow.incrementAndGet()
                peakRunning.accumulateAndGet(cur, ::maxOf)
                try {
                    gates.getValue(id).await()
                    completed += id
                } finally {
                    runningNow.decrementAndGet()
                }
            },
            onIdle = { idleCalled = true }
        )

        coordinator.enqueue(1L)
        coordinator.enqueue(2L)
        coordinator.enqueue(3L)
        advanceUntilIdle()

        assertEquals(2, coordinator.activeCount())
        assertEquals(1, coordinator.pendingCount())
        assertEquals(2, peakRunning.get())
        assertFalse(idleCalled)

        gates.getValue(1L).complete(Unit)
        advanceUntilIdle()

        assertEquals(2, coordinator.activeCount())
        assertEquals(0, coordinator.pendingCount())
        assertEquals(2, peakRunning.get())

        gates.getValue(2L).complete(Unit)
        gates.getValue(3L).complete(Unit)
        advanceUntilIdle()

        assertEquals(0, coordinator.activeCount())
        assertEquals(listOf(1L, 2L, 3L), completed)
        assertTrue(idleCalled)
    }

    @Test
    fun `YtDlpExtractorEngine classifies direct media URLs vs webpage URLs`() {
        assertTrue(YtDlpExtractorEngine.looksLikeDirectMediaUrl("https://cdn.example.com/clip.mp4?token=1"))
        assertTrue(YtDlpExtractorEngine.looksLikeDirectMediaUrl("https://cdn.example.com/song.FLAC"))
        assertFalse(YtDlpExtractorEngine.looksLikeDirectMediaUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(YtDlpExtractorEngine.looksLikeDirectMediaUrl("https://vimeo.com/123456789"))
    }

    @Test
    fun `YtDlpCommandBuilder applies custom formatSelector when provided`() {
        val cmd = YtDlpCommandBuilder.buildExtractCommand(
            url = "https://www.youtube.com/watch?v=abc",
            mediaKind = MediaKind.VIDEO,
            threads = 4,
            formatSelector = "137+140"
        )
        assertTrue(cmd.contains("-f 137+140"))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `DownloadQueueCoordinator does not leak activeJobs on immediate synchronous completion`() =
        runTest(UnconfinedTestDispatcher()) {
            val completed = mutableListOf<Long>()
            var idleCount = 0

            val coordinator = DownloadQueueCoordinator(
                scope = this,
                initialMaxConcurrent = 2,
                onExecute = { id, _ -> completed += id },
                onIdle = { idleCount++ }
            )

            coordinator.enqueue(10L)
            coordinator.enqueue(11L)
            coordinator.enqueue(12L)

            assertEquals(listOf(10L, 11L, 12L), completed)
            assertEquals(0, coordinator.activeCount())
            assertEquals(0, coordinator.pendingCount())
            assertTrue(idleCount >= 1)
        }

    @Test
    fun `YtDlpExtractorEngine builds LD_LIBRARY_PATH combining extracted ffmpeg libs and nativeLibDir`() {
        val root = Files.createTempDirectory("ferro_ffmpeg_ld_test").toFile()
        try {
            val ffmpegLib = File(root, "packages/ffmpeg/usr/lib").apply { mkdirs() }
            val nativeLib = File(root, "nativeLib").apply { mkdirs() }
            val missingDir = File(root, "does_not_exist")

            val ldPath = YtDlpExtractorEngine.buildFfmpegLdLibraryPath(
                ffmpegLib,
                missingDir,
                nativeLib,
                ffmpegLib
            )
            assertNotNull(ldPath)
            val parts = ldPath!!.split(File.pathSeparator)
            assertEquals(listOf(ffmpegLib.absolutePath, nativeLib.absolutePath), parts)
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `AudioFocusStateMachine pauses, ducks, and restores playback accurately`() {
        val sm = AudioFocusStateMachine()

        // Transient loss while playing pauses and marks resume
        val transientLoss = sm.onFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, isCurrentlyPlaying = true)
        assertEquals(AudioFocusAction.Pause(transient = true), transientLoss)
        assertTrue(sm.resumeOnFocusGain)

        // Focus regain restores volume and resumes
        val regainAfterTransient = sm.onFocusChange(AudioManager.AUDIOFOCUS_GAIN, isCurrentlyPlaying = false)
        assertEquals(AudioFocusAction.Restore(shouldResume = true), regainAfterTransient)
        assertFalse(sm.resumeOnFocusGain)

        // Transient duck lowers volume to 25% without pausing
        val duck = sm.onFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK, isCurrentlyPlaying = true)
        assertEquals(AudioFocusAction.Duck(0.25f), duck)
        assertTrue(sm.isDucked)

        // Regain after duck restores volume without forcing resume
        val regainAfterDuck = sm.onFocusChange(AudioManager.AUDIOFOCUS_GAIN, isCurrentlyPlaying = true)
        assertEquals(AudioFocusAction.Restore(shouldResume = false), regainAfterDuck)
        assertFalse(sm.isDucked)

        // Permanent loss pauses and does NOT auto-resume on regain
        val permanentLoss = sm.onFocusChange(AudioManager.AUDIOFOCUS_LOSS, isCurrentlyPlaying = true)
        assertEquals(AudioFocusAction.Pause(transient = false), permanentLoss)
        val regainAfterPermanent = sm.onFocusChange(AudioManager.AUDIOFOCUS_GAIN, isCurrentlyPlaying = false)
        assertEquals(AudioFocusAction.Restore(shouldResume = false), regainAfterPermanent)
    }

    @Test
    fun `VideoAspectMode cycles through FIT, FILL, ZOOM, FORCE_16_9 and wraps`() {
        var mode = VideoAspectMode.FIT
        assertEquals("FIT", mode.nativeCode)
        mode = mode.next()
        assertEquals(VideoAspectMode.FILL, mode)
        mode = mode.next()
        assertEquals(VideoAspectMode.ZOOM, mode)
        mode = mode.next()
        assertEquals(VideoAspectMode.FORCE_16_9, mode)
        mode = mode.next()
        assertEquals(VideoAspectMode.FIT, mode)
    }

    @Test
    fun `MpvSnapshotParser decodes Rust libmpv snapshot JSON and rejects malformed input`() {
        val json = """
            {
              "is_initialized": true,
              "is_loaded": true,
              "is_playing": true,
              "eof_reached": false,
              "position_ms": 12500,
              "duration_ms": 95000,
              "video_width": 1920,
              "video_height": 1080,
              "sample_rate_hz": 48000,
              "channels": 2,
              "video_codec": "av1",
              "audio_codec": "opus",
              "hwdec_current": "mediacodec-copy",
              "vo_current": "mediacodec_embed",
              "video_rotate": 90,
              "session_epoch": 3,
              "surface_epoch": 5,
              "stall_recoveries": 1,
              "has_video": true
            }
        """.trimIndent()
        val parsed = MpvSnapshotParser.parse(json)
        assertNotNull(parsed)
        assertTrue(parsed!!.isLoaded)
        assertTrue(parsed.isPlaying)
        assertTrue(parsed.hasVideo)
        assertEquals(12_500L, parsed.positionMs)
        assertEquals(95_000L, parsed.durationMs)
        assertEquals(1920, parsed.videoWidth)
        assertEquals(1080, parsed.videoHeight)
        assertEquals("av1", parsed.videoCodec)
        assertEquals("opus", parsed.audioCodec)
        assertEquals("mediacodec-copy", parsed.hwdecCurrent)
        assertEquals("mediacodec_embed", parsed.voCurrent)
        assertEquals(90, parsed.videoRotate)
        assertEquals(3L, parsed.sessionEpoch)
        assertEquals(5L, parsed.surfaceEpoch)
        assertEquals(1, parsed.stallRecoveries)

        assertEquals(null, MpvSnapshotParser.parse("{}"))
        assertEquals(null, MpvSnapshotParser.parse("not-json"))
    }

    @Test
    fun `TitleWordEditor splits, removes words safely, and handles edge cases`() {
        val original = "  Rust   Core  Demo  2026  "
        assertEquals(listOf("Rust", "Core", "Demo", "2026"), TitleWordEditor.splitWords(original))
        assertEquals("Rust Demo 2026", TitleWordEditor.removeWordAt(original, 1))
        assertEquals("Rust Core Demo 2026", TitleWordEditor.removeWordAt(original, -1))
        assertEquals("Rust Core Demo 2026", TitleWordEditor.removeWordAt(original, 99))
        assertEquals("", TitleWordEditor.removeWordAt("Solo", 0))
        assertEquals(emptyList<String>(), TitleWordEditor.splitWords("   "))
    }

    @Test
    fun `StreamSourceClassifier classifies YouTube, Facebook, and Other URLs accurately`() {
        assertEquals(StreamSource.YOUTUBE, StreamSourceClassifier.classify("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertEquals(StreamSource.YOUTUBE, StreamSourceClassifier.classify("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals(StreamSource.YOUTUBE, StreamSourceClassifier.classify("https://music.youtube.com/watch?v=abc"))
        assertEquals(StreamSource.FACEBOOK, StreamSourceClassifier.classify("https://www.facebook.com/watch/?v=123456"))
        assertEquals(StreamSource.FACEBOOK, StreamSourceClassifier.classify("https://fb.watch/abc123/"))
        assertEquals(StreamSource.FACEBOOK, StreamSourceClassifier.classify("https://m.facebook.com/reel/999"))
        assertEquals(StreamSource.OTHER, StreamSourceClassifier.classify("https://vimeo.com/123456"))
        assertEquals(StreamSource.OTHER, StreamSourceClassifier.classify("not-a-url"))
    }

    @Test
    fun `HomeTaskSorter pins DOWNLOADING then QUEUED ahead of completed and paused tasks`() {
        val completedNew = DownloadTaskEntity(
            id = 1, url = "https://a.com/1.mp4", title = "Completed New",
            status = DownloadStatus.COMPLETED.name, createdAtMillis = 5000L
        )
        val pausedMid = DownloadTaskEntity(
            id = 2, url = "https://a.com/2.mp4", title = "Paused",
            status = DownloadStatus.PAUSED.name, createdAtMillis = 4000L
        )
        val queuedOld = DownloadTaskEntity(
            id = 3, url = "https://a.com/3.mp4", title = "Queued Old",
            status = DownloadStatus.QUEUED.name, createdAtMillis = 1000L
        )
        val downloadingOldest = DownloadTaskEntity(
            id = 4, url = "https://a.com/4.mp4", title = "Downloading",
            status = DownloadStatus.DOWNLOADING.name, createdAtMillis = 500L
        )

        val sorted = HomeTaskSorter.sortActiveFirst(listOf(completedNew, pausedMid, queuedOld, downloadingOldest))
        assertEquals(listOf(4L, 3L, 1L, 2L), sorted.map { it.id })
    }

    @Test
    fun `YtDlpReleaseParser strips raw Markdown and HTML badges from release notes`() {
        val rawBody = """
            [![Release](https://img.shields.io/github/v/release/yt-dlp/yt-dlp)](https://github.com/yt-dlp/yt-dlp/releases)
            ![Downloads](https://img.shields.io/github/downloads/yt-dlp/yt-dlp/total.svg)
            <img src="https://example.com/badge.png" />
            ### Core Changes
            - Fix [YouTube](https://youtube.com) signature cipher
            - Improve DASH muxing
        """.trimIndent()

        val cleaned = YtDlpReleaseParser.stripMarkdownBadges(rawBody)
        assertFalse(cleaned.contains("img.shields.io"))
        assertFalse(cleaned.contains("[!["))
        assertFalse(cleaned.contains("<img"))
        assertTrue(cleaned.contains("Core Changes"))
        assertTrue(cleaned.contains("Fix YouTube signature cipher"))
    }

    @Test
    fun `FormatUtils rejects partial http URLs and sanitizes resolved filenames safely`() {
        assertEquals("", FormatUtils.extractTitleFromUrl("http"))
        assertEquals("", FormatUtils.extractTitleFromUrl("https://"))
        assertEquals("", FormatUtils.extractTitleFromUrl("https://localhost"))
        assertEquals("Tệp từ www.youtube.com", FormatUtils.extractTitleFromUrl("https://www.youtube.com/watch?v=abc"))
        assertEquals("Tệp từ youtu.be", FormatUtils.extractTitleFromUrl("https://youtu.be/dQw4w9WgXcQ"))
        assertEquals("Tệp từ fb.watch", FormatUtils.extractTitleFromUrl("https://fb.watch/abc123/"))
        assertTrue(FormatUtils.isGenericFallbackTitle("http"))
        assertTrue(FormatUtils.isGenericFallbackTitle("YoutubeRust Media"))
        assertTrue(FormatUtils.isGenericFallbackTitle("Luồng trực tuyến"))
        assertTrue(FormatUtils.isGenericFallbackTitle("Tệp từ www.youtube.com"))
        assertTrue(FormatUtils.isGenericFallbackTitle("Tệp từ youtu.be"))
        assertTrue(FormatUtils.isGenericFallbackTitle("File from youtu.be"))
        assertTrue(FormatUtils.isGenericFallbackTitle("Online stream"))
        assertFalse(FormatUtils.isGenericFallbackTitle("Sonnie Tran - Live Session"))

        val sanitized = FormatUtils.sanitizeFileName("My: Video / Part*1? <HD>", "mp4", "4114")
        assertFalse(sanitized.contains(':'))
        assertFalse(sanitized.contains('/'))
        assertFalse(sanitized.contains('*'))
        assertFalse(sanitized.contains('?'))
        assertTrue(sanitized.endsWith("_4114.mp4"))
        assertEquals("ferrodl_media.m4a", FormatUtils.sanitizeFileName("   ///   ", "m4a"))
    }

    @Test
    fun `Phase 3 navigation, HomeFilter, and Stream QueueTab enums match contract`() {
        assertTrue(AppDestination.entries.contains(AppDestination.ABOUT))
        assertEquals(
            listOf(HomeFilter.ALL, HomeFilter.VIDEO, HomeFilter.AUDIO, HomeFilter.CLIP),
            HomeFilter.entries
        )
        assertEquals(
            listOf(QueueTab.ALL, QueueTab.YOUTUBE, QueueTab.FACEBOOK, QueueTab.OTHER, QueueTab.BROKEN),
            QueueTab.entries
        )
    }

    @Test
    fun `Phase 4 PlaybackCompletionPolicy enforces 95 percent threshold and 5s minimum duration`() {
        // Duration <= 5000ms never marks as completed
        assertFalse(PlaybackCompletionPolicy.isCompleted(lastPositionMs = 5_000L, durationMs = 5_000L))
        assertFalse(PlaybackCompletionPolicy.isCompleted(lastPositionMs = 4_900L, durationMs = 4_900L))
        assertFalse(PlaybackCompletionPolicy.isCompleted(lastPositionMs = 1_000L, durationMs = 0L))

        // Below 95% stays in Continue Watching
        assertFalse(PlaybackCompletionPolicy.isCompleted(lastPositionMs = 94_999L, durationMs = 100_000L))
        assertFalse(PlaybackCompletionPolicy.isCompleted(lastPositionMs = 0L, durationMs = 100_000L))

        // At or above 95% marks completed
        assertTrue(PlaybackCompletionPolicy.isCompleted(lastPositionMs = 95_000L, durationMs = 100_000L))
        assertTrue(PlaybackCompletionPolicy.isCompleted(lastPositionMs = 100_000L, durationMs = 100_000L))

        // Progress fraction clamping
        val history = PlaybackHistoryEntity(
            mediaKey = "k1",
            title = "Demo",
            uriOrUrl = "https://example.com/v.mp4",
            lastPositionMs = 72_000L,
            durationMs = 168_000L
        )
        assertEquals(72_000f / 168_000f, history.progressFraction, 0.001f)
    }

    @Test
    fun `Phase 4 FerroStrings provides complete clean Vietnamese and English localization`() {
        assertTrue(AppDestination.entries.contains(AppDestination.SAVED))
        assertEquals(AppLanguage.VI, AppLanguage.fromCode("vi"))
        assertEquals(AppLanguage.EN, AppLanguage.fromCode("en"))
        assertEquals(AppLanguage.VI, AppLanguage.fromCode("unknown"))

        val vi = ferroStringsFor("vi")
        assertEquals("Stream", vi.navHome)
        assertEquals("Mở tệp", vi.navOpenFile)
        assertEquals("Đã lưu", vi.navSaved)
        assertEquals("Cài đặt", vi.navSettings)
        assertEquals("Trực tuyến", vi.quickStream)
        assertEquals("Video", vi.quickLibrary)
        assertEquals("Chỉnh Audio", vi.quickEditAudio)
        assertEquals("Chỉnh Video", vi.quickEditVideo)
        assertEquals("Đang xem", vi.playerContinueWatchingTitle)
        assertEquals("Lưu", vi.playerBookmarkSave)
        assertEquals("Đã lưu", vi.playerBookmarkSaved)
        assertEquals("Giới thiệu", vi.aboutTitle)

        val en = ferroStringsFor("en")
        assertEquals("Stream", en.navHome)
        assertEquals("Open File", en.navOpenFile)
        assertEquals("Saved", en.navSaved)
        assertEquals("Settings", en.navSettings)
        assertEquals("Stream", en.quickStream)
        assertEquals("Video", en.quickLibrary)
        assertEquals("Edit Audio", en.quickEditAudio)
        assertEquals("Edit Video", en.quickEditVideo)
        assertEquals("Watching", en.playerContinueWatchingTitle)
        assertEquals("Save", en.playerBookmarkSave)
        assertEquals("Saved", en.playerBookmarkSaved)
        assertEquals("About Me", en.aboutTitle)
    }

    @Test
    fun `MpvPendingSeekResolver preserves resume position during buffering and dispatches once ready`() {
        val bufferingSnap = ParsedMpvSnapshot(
            isLoaded = false,
            isPlaying = true,
            eofReached = false,
            positionMs = 0L,
            durationMs = 0L,
            videoWidth = 0,
            videoHeight = 0,
            sampleRateHz = 48000,
            channels = 2,
            videoCodec = "",
            audioCodec = "",
            hwdecCurrent = "",
            hasVideo = true
        )
        // While buffering, pendingSeekMs must NOT be clobbered to 0L
        val resBuffering = MpvPendingSeekResolver.resolve(
            pendingSeekMs = 72_000L,
            snap = bufferingSnap,
            effectiveDurationMs = 168_000L
        )
        assertEquals(null, resBuffering.seekTargetMs)
        assertEquals(72_000L, resBuffering.nextPendingSeekMs)
        assertEquals(72_000L, resBuffering.effectivePositionMs)

        // Once loaded with durationMs > 0, dispatch clamped seek and keep effectivePositionMs = target
        val readySnap = bufferingSnap.copy(isLoaded = true, durationMs = 168_000L, positionMs = 0L)
        val resReady = MpvPendingSeekResolver.resolve(
            pendingSeekMs = 72_000L,
            snap = readySnap,
            effectiveDurationMs = 168_000L
        )
        assertEquals(72_000L, resReady.seekTargetMs)
        assertEquals(72_000L, resReady.nextPendingSeekMs)
        assertEquals(72_000L, resReady.effectivePositionMs)

        // Once mpv actually reaches near target, pendingSeekMs clears to 0L
        val reachedSnap = readySnap.copy(positionMs = 71_500L)
        val resReached = MpvPendingSeekResolver.resolve(
            pendingSeekMs = 72_000L,
            snap = reachedSnap,
            effectiveDurationMs = 168_000L
        )
        assertEquals(null, resReached.seekTargetMs)
        assertEquals(0L, resReached.nextPendingSeekMs)
        assertEquals(71_500L, resReached.effectivePositionMs)

        // Clamping when pendingSeekMs exceeds duration
        val resClamped = MpvPendingSeekResolver.resolve(
            pendingSeekMs = 250_000L,
            snap = readySnap,
            effectiveDurationMs = 168_000L
        )
        assertEquals(168_000L, resClamped.seekTargetMs)
        assertEquals(168_000L, resClamped.effectivePositionMs)

        // Normal playback without pending seek
        val playingSnap = readySnap.copy(positionMs = 85_000L)
        val resPlaying = MpvPendingSeekResolver.resolve(
            pendingSeekMs = 0L,
            snap = playingSnap,
            effectiveDurationMs = 168_000L
        )
        assertEquals(null, resPlaying.seekTargetMs)
        assertEquals(85_000L, resPlaying.effectivePositionMs)

        // EOF snaps position to full duration so completion policy triggers
        val eofSnap = readySnap.copy(isPlaying = false, eofReached = true, positionMs = 167_500L)
        val resEof = MpvPendingSeekResolver.resolve(
            pendingSeekMs = 0L,
            snap = eofSnap,
            effectiveDurationMs = 168_000L
        )
        assertEquals(168_000L, resEof.effectivePositionMs)
    }

    @Test
    fun `Phase 5 HomeFeedSorter merges unbookmarked streams with tasks and pins active downloads`() {
        val downloading = DownloadTaskEntity(
            id = 1L, url = "https://a.com/1.mp4", title = "Downloading",
            status = DownloadStatus.DOWNLOADING.name, createdAtMillis = 100L
        )
        val completedOlder = DownloadTaskEntity(
            id = 2L, url = "https://a.com/2.mp4", title = "Completed Older",
            status = DownloadStatus.COMPLETED.name, createdAtMillis = 1000L
        )
        val unbookmarkedStreamNewest = StreamBookmarkEntity(
            id = 10L, url = "https://youtube.com/watch?v=new", title = "Unbookmarked Stream",
            createdAtMillis = 5000L, isBookmarked = false
        )
        val bookmarkedStreamMid = StreamBookmarkEntity(
            id = 11L, url = "https://youtube.com/watch?v=mid", title = "Bookmarked Stream",
            createdAtMillis = 3000L, isBookmarked = true
        )

        val merged = HomeFeedSorter.mergeAndSort(
            tasks = listOf(completedOlder, downloading),
            streams = listOf(unbookmarkedStreamNewest, bookmarkedStreamMid),
            includeStreams = true
        )
        assertEquals(
            listOf("task_1", "stream_10", "stream_11", "task_2"),
            merged.map { it.stableKey }
        )
        assertTrue(merged.any { it is HomeFeedItem.StreamItem && !it.stream.isBookmarked })

        val tasksOnly = HomeFeedSorter.mergeAndSort(
            tasks = listOf(completedOlder, downloading),
            streams = listOf(unbookmarkedStreamNewest),
            includeStreams = false
        )
        assertEquals(listOf("task_1", "task_2"), tasksOnly.map { it.stableKey })
    }

    @Test
    fun `The screen is held on only while a video plays`() {
        fun power(playing: Boolean, ended: Boolean = false, sleepNow: Boolean = false, resumed: Boolean = true) = SoftScreenSleepPolicy.evaluate(
            isResumed = resumed, isLoaded = true, isPlaying = playing, eofReached = ended, forceSleepNow = sleepNow
        )
        assertEquals(ScreenPowerDecision(keepScreenOn = true, dimForSoftSleep = false), power(playing = true))
        val phoneDecides = ScreenPowerDecision(keepScreenOn = false, dimForSoftSleep = false)
        assertEquals(phoneDecides, power(playing = false))
        assertEquals(phoneDecides, power(playing = false, ended = true))
        assertEquals(phoneDecides, power(playing = true, ended = true))
        assertEquals(phoneDecides, power(playing = true, resumed = false))
        assertEquals(ScreenPowerDecision(keepScreenOn = false, dimForSoftSleep = true), power(playing = true, sleepNow = true))
    }

    @Test
    fun `Phase 5 HoldSpeedSwipeCalculator steps 0_2x around 2_0x and picker snaps 0_05x`() {
        assertEquals(2.00f, HoldSpeedSwipeCalculator.computeHoldSpeed(0), 0.001f)
        assertEquals(2.20f, HoldSpeedSwipeCalculator.computeHoldSpeed(1), 0.001f)
        assertEquals(2.40f, HoldSpeedSwipeCalculator.computeHoldSpeed(2), 0.001f)
        assertEquals(1.60f, HoldSpeedSwipeCalculator.computeHoldSpeed(-2), 0.001f)
        assertEquals(4.00f, HoldSpeedSwipeCalculator.computeHoldSpeed(20), 0.001f)
        assertEquals(0.25f, HoldSpeedSwipeCalculator.computeHoldSpeed(-20), 0.001f)

        assertEquals(1.25f, HoldSpeedSwipeCalculator.snapPickerSpeed(1.23f), 0.001f)
        assertEquals(1.30f, HoldSpeedSwipeCalculator.snapPickerSpeed(1.28f), 0.001f)
        assertEquals(0.25f, HoldSpeedSwipeCalculator.snapPickerSpeed(0.10f), 0.001f)
        assertEquals(4.00f, HoldSpeedSwipeCalculator.snapPickerSpeed(5.00f), 0.001f)
    }

    @Test
    fun `Phase 5 AmbilightConfig preserves explicit zero values and clamps runtime bounds`() {
        val zeroed = AmbilightConfig(
            alEnabled = false,
            alSaveMode = false,
            autoCropBlackBars = false,
            newUiPlayer = false,
            videoShadowSize = 0,
            videoShadowOpacity = 0,
            alBlur = 0,
            alSpread = 0,
            alSpreadFadeStart = -50,
            alFrameFading = 0,
            alFlickerReduction = 0,
            alFrameBlendingSmoothness = 0,
            alBrightness = 0,
            alContrast = 0,
            alVibrance = 0,
            alSaturation = 0,
            alFpsLimit = 60,
            alEnergySaver = true,
            alDebanding = 0
        ).clamped()

        assertEquals(0, zeroed.alBlur)
        assertEquals(0, zeroed.alSpread)
        assertEquals(-50, zeroed.alSpreadFadeStart)
        assertEquals(0, zeroed.alFrameFading)
        assertEquals(0, zeroed.alFlickerReduction)
        assertEquals(0, zeroed.alFrameBlendingSmoothness)
        assertEquals(0, zeroed.alBrightness)
        assertEquals(0, zeroed.alContrast)
        assertEquals(0, zeroed.alVibrance)
        assertEquals(0, zeroed.alSaturation)
        assertEquals(0, zeroed.alDebanding)
        assertEquals(0, zeroed.videoShadowSize)
        assertEquals(0, zeroed.videoShadowOpacity)
        assertEquals(0.05f, zeroed.effectiveSpreadPct(), 0.0001f)
        assertEquals(20, zeroed.effectiveRuntimeFps())
        assertEquals(30, zeroed.copy(alEnergySaver = false).effectiveRuntimeFps())
    }

    @Test
    fun `Phase 5 BlackBarDetector detects letterbox bars, skips dark scenes, and hard-locks at 10 ticks`() {
        val dim = BlackBarDetector.BAR_DIM
        fun makeFrame(topBarRows: Int, bottomBarRows: Int, centerRgb: Triple<Int, Int, Int>): ByteArray {
            val buf = ByteArray(dim * dim * 4)
            for (y in 0 until dim) {
                val isBar = y < topBarRows || y >= (dim - bottomBarRows)
                for (x in 0 until dim) {
                    val o = (y * dim + x) * 4
                    if (isBar) {
                        buf[o] = 2
                        buf[o + 1] = 2
                        buf[o + 2] = 2
                    } else {
                        buf[o] = centerRgb.first.toByte()
                        buf[o + 1] = centerRgb.second.toByte()
                        buf[o + 2] = centerRgb.third.toByte()
                    }
                    buf[o + 3] = 255.toByte()
                }
            }
            return buf
        }

        val detector = BlackBarDetector()
        val letterboxFrame = makeFrame(topBarRows = 32, bottomBarRows = 32, centerRgb = Triple(180, 120, 90))
        val darkSceneFrame = makeFrame(topBarRows = 0, bottomBarRows = 0, centerRgb = Triple(10, 10, 10))

        // Tick 1: dark scene must be skipped without corrupting histogram
        detector.processRgbaFrame("vid_1", darkSceneFrame, autoCropBlackBars = true)
        assertEquals(0 to 0, detector.sampleCounts)
        assertFalse(detector.isLocked)

        // Ticks 2..10: letterbox frames (~12.5% top & bottom bars)
        for (tick in 2..9) {
            detector.processRgbaFrame("vid_1", letterboxFrame, autoCropBlackBars = true)
            assertFalse(detector.isLocked)
        }
        assertTrue(detector.state.fillActive)
        assertEquals(12.5f, detector.state.hPct, 0.5f)
        assertEquals(0f, detector.state.vPct, 0.01f)

        // Tick 10 locks detector permanently for vid_1
        detector.processRgbaFrame("vid_1", letterboxFrame, autoCropBlackBars = true)
        assertTrue(detector.isLocked)
        assertTrue(detector.state.fillActive)
        assertEquals(12.5f, detector.state.hPct, 0.5f)

        // Subsequent dark or asymmetric frames after lock do not mutate locked state
        val changedAfterLock = detector.processRgbaFrame("vid_1", darkSceneFrame, autoCropBlackBars = true)
        assertFalse(changedAfterLock)
        assertEquals(12.5f, detector.state.hPct, 0.5f)

        // Asymmetric bars (> 4% mismatch) are rejected cleanly
        val asymFrame = makeFrame(topBarRows = 12, bottomBarRows = 64, centerRgb = Triple(180, 120, 90))
        val detectorAsym = BlackBarDetector()
        for (i in 1..10) {
            detectorAsym.processRgbaFrame("vid_asym", asymFrame, autoCropBlackBars = true)
        }
        assertFalse(detectorAsym.state.fillActive)
        assertEquals(0f, detectorAsym.state.hPct, 0.01f)
    }

    @Test
    fun `Ticket 15 DecoupledAmbilightPolicy throttles sampling and computes SurfaceView box sizes`() {
        val cfg = AmbilightConfig(alEnabled = true, alSaveMode = true, alFpsLimit = 30, alEnergySaver = false)
        // Save Mode on battery -> null (static thumbnail fallback, zero PixelCopy load)
        assertEquals(
            null,
            DecoupledAmbilightPolicy.effectiveSampleIntervalMs(cfg, savesPower = true, isPlaying = true)
        )
        // Save Mode while charging -> capped strictly to <=10 Hz (>=100ms)
        assertEquals(
            100L,
            DecoupledAmbilightPolicy.effectiveSampleIntervalMs(cfg, savesPower = false, isPlaying = true)
        )
        // Paused or disabled -> null
        assertEquals(
            null,
            DecoupledAmbilightPolicy.effectiveSampleIntervalMs(cfg, savesPower = false, isPlaying = false)
        )
        assertEquals(
            null,
            DecoupledAmbilightPolicy.effectiveSampleIntervalMs(
                cfg.copy(alEnabled = false),
                savesPower = false,
                isPlaying = true
            )
        )

        // FIT inline with Ambilight applies subtle 4% margin and preserves 16:9
        val (fitW, fitH) = DecoupledAmbilightPolicy.computeSurfaceBoxSize(
            containerW = 1080,
            containerH = 2400,
            videoW = 1920,
            videoH = 1080,
            aspectMode = VideoAspectMode.FIT,
            ambilightEnabled = true,
            newUiPlayer = true,
            isFullscreen = false
        )
        assertTrue(fitW < 1080 && fitW > 1000)
        assertEquals(16f / 9f, fitW.toFloat() / fitH.toFloat(), 0.02f)

        // FILL & ZOOM fill the full container so libmpv handles panscan/zoom directly
        assertEquals(
            1080 to 2400,
            DecoupledAmbilightPolicy.computeSurfaceBoxSize(
                1080, 2400, 1920, 1080, VideoAspectMode.FILL, true, true, true
            )
        )
        assertEquals(
            1080 to 2400,
            DecoupledAmbilightPolicy.computeSurfaceBoxSize(
                1080, 2400, 1920, 1080, VideoAspectMode.ZOOM, true, true, true
            )
        )
        // FORCE_16_9 in fullscreen applies 1.5% horizontal inset per side (0.97 * 1080 = 1048) with exact 16:9 ratio
        val (f16w, f16h) = DecoupledAmbilightPolicy.computeSurfaceBoxSize(
            1080, 2400, 1080, 1920, VideoAspectMode.FORCE_16_9, false, false, true
        )
        assertEquals(1048, f16w)
        assertEquals(589, f16h)

        // 90° metadata-rotated 1920x1080 video in portrait 1080x2400 sizes as 9:16 portrait with 1.5% horizontal inset (1048x1862)
        val (rotW, rotH) = DecoupledAmbilightPolicy.computeSurfaceBoxSize(
            containerW = 1080,
            containerH = 2400,
            videoW = 1920,
            videoH = 1080,
            aspectMode = VideoAspectMode.FIT,
            ambilightEnabled = false,
            newUiPlayer = false,
            isFullscreen = true,
            rotationDeg = 90
        )
        assertEquals(1048, rotW)
        assertEquals(1862, rotH)
    }

    @Test
    fun `Phase 5 BlackBarDetector detects pillarbox vertical bars and rejects 4-sided borders`() {
        val dim = BlackBarDetector.BAR_DIM
        fun makePillarFrame(leftCols: Int, rightCols: Int, topRows: Int = 0, bottomRows: Int = 0): ByteArray {
            val buf = ByteArray(dim * dim * 4)
            for (y in 0 until dim) {
                for (x in 0 until dim) {
                    val isBar = x < leftCols || x >= (dim - rightCols) || y < topRows || y >= (dim - bottomRows)
                    val o = (y * dim + x) * 4
                    if (isBar) {
                        buf[o] = 3; buf[o + 1] = 3; buf[o + 2] = 3
                    } else {
                        buf[o] = 160.toByte(); buf[o + 1] = 180.toByte(); buf[o + 2] = 140.toByte()
                    }
                    buf[o + 3] = 255.toByte()
                }
            }
            return buf
        }

        val pillarDetector = BlackBarDetector()
        val pillar = makePillarFrame(leftCols = 32, rightCols = 32)
        for (i in 1..10) {
            pillarDetector.processRgbaFrame("vid_pillar", pillar, autoCropBlackBars = true)
        }
        assertTrue(pillarDetector.isLocked)
        assertTrue(pillarDetector.state.fillActive)
        assertEquals(0f, pillarDetector.state.hPct, 0.01f)
        assertEquals(12.5f, pillarDetector.state.vPct, 0.5f)

        // 4-sided black border guard ignores frames boxed on all 4 sides
        val fourSidedDetector = BlackBarDetector()
        val fourSided = makePillarFrame(leftCols = 32, rightCols = 32, topRows = 32, bottomRows = 32)
        for (i in 1..10) {
            fourSidedDetector.processRgbaFrame("vid_4", fourSided, autoCropBlackBars = true)
        }
        assertFalse(fourSidedDetector.state.fillActive)
        assertEquals(0f, fourSidedDetector.state.hPct, 0.01f)
        assertEquals(0f, fourSidedDetector.state.vPct, 0.01f)
    }

    @Test
    fun `QuickAddFullscreenPolicy enters fullscreen immediately on PLAYER for shared video streams`() {
        val defaultSheet = QuickAddSheetState()
        assertFalse(defaultSheet.openedFromShare)
        val defaultUi = FerroUiState()
        assertFalse(defaultUi.autoEnterFullscreenPlayer)
        assertFalse(defaultUi.isLoadingStream)

        assertTrue(
            QuickAddFullscreenPolicy.shouldAutoEnterFullscreenOnStream(
                openedFromShare = true,
                mediaKind = MediaKind.VIDEO
            )
        )
        assertTrue(
            QuickAddFullscreenPolicy.shouldAutoEnterFullscreenOnStream(
                openedFromShare = true,
                mediaKind = MediaKind.CLIP
            )
        )
        assertFalse(
            QuickAddFullscreenPolicy.shouldAutoEnterFullscreenOnStream(
                openedFromShare = true,
                mediaKind = MediaKind.AUDIO
            )
        )
        assertFalse(
            QuickAddFullscreenPolicy.shouldAutoEnterFullscreenOnStream(
                openedFromShare = false,
                mediaKind = MediaKind.VIDEO
            )
        )

        // Not requested -> no-op
        val idle = QuickAddFullscreenPolicy.evaluateAutoFullscreen(
            autoEnterRequested = false,
            isOnPlayerDestination = true,
            isLoaded = true,
            hasVideo = true
        )
        assertFalse(idle.enterFullscreen)
        assertFalse(idle.exitFullscreen)
        assertFalse(idle.consumeRequest)

        // Waiting for stream to load while on PLAYER -> enter fullscreen immediately & keep request pending
        val loading = QuickAddFullscreenPolicy.evaluateAutoFullscreen(
            autoEnterRequested = true,
            isOnPlayerDestination = true,
            isLoaded = false,
            hasVideo = false
        )
        assertTrue(loading.enterFullscreen)
        assertFalse(loading.exitFullscreen)
        assertFalse(loading.consumeRequest)

        // Video loaded on PLAYER -> stay fullscreen & consume
        val loadedVideo = QuickAddFullscreenPolicy.evaluateAutoFullscreen(
            autoEnterRequested = true,
            isOnPlayerDestination = true,
            isLoaded = true,
            hasVideo = true
        )
        assertTrue(loadedVideo.enterFullscreen)
        assertFalse(loadedVideo.exitFullscreen)
        assertTrue(loadedVideo.consumeRequest)

        // Audio loaded on PLAYER -> exit fullscreen & consume
        val loadedAudio = QuickAddFullscreenPolicy.evaluateAutoFullscreen(
            autoEnterRequested = true,
            isOnPlayerDestination = true,
            isLoaded = true,
            hasVideo = false
        )
        assertFalse(loadedAudio.enterFullscreen)
        assertTrue(loadedAudio.exitFullscreen)
        assertTrue(loadedAudio.consumeRequest)

        // Navigated away from PLAYER -> consume stale request without entering fullscreen
        val navigatedAway = QuickAddFullscreenPolicy.evaluateAutoFullscreen(
            autoEnterRequested = true,
            isOnPlayerDestination = false,
            isLoaded = true,
            hasVideo = true
        )
        assertFalse(navigatedAway.enterFullscreen)
        assertFalse(navigatedAway.exitFullscreen)
        assertTrue(navigatedAway.consumeRequest)
    }

    @Test
    fun `MediaUrlCanonicalizer unifies Facebook share URLs and matches saved PlaybackHistoryEntity resume position`() {
        val shareUrl = "https://www.facebook.com/share/v/abc/?mibextid=wwXIfr"
        val reelUrl = "https://m.facebook.com/reel/1234567890/?rdid=xyz"
        val watchUrl = "https://web.facebook.com/watch/?v=1234567890&__cft__[0]=AZX&__tn__=k"
        val pageVideoUrl = "https://mbasic.facebook.com/SomePage/videos/sample-slug/1234567890/?fbclid=IwAR123&sfnsn=mo&_rdr"

        val extractedShare = ParsedYtDlpMedia(
            id = "1234567890",
            title = "FB Clip",
            author = "FB Page",
            durationMs = 120_000L,
            thumbnailUrl = "",
            streamUrl = "https://video.fbcdn.net/stream.mp4",
            webpageUrl = "https://www.facebook.com/watch/?v=1234567890",
            ext = "mp4",
            httpHeaders = emptyMap(),
            formats = emptyList(),
            requestedFormats = emptyList(),
            isDash = false,
            chapters = emptyList()
        )
        val extractedShareNoWebpage = extractedShare.copy(webpageUrl = "")

        val keyFromShare = MediaUrlCanonicalizer.resolveCanonicalMediaKey(shareUrl, extractedShare)
        val keyFromShareIdOnly = MediaUrlCanonicalizer.resolveCanonicalMediaKey(shareUrl, extractedShareNoWebpage)
        val keyFromReel = MediaUrlCanonicalizer.resolveCanonicalMediaKey(reelUrl, null)
        val keyFromWatch = MediaUrlCanonicalizer.canonicalizeUrl(watchUrl)
        val keyFromPageVideo = MediaUrlCanonicalizer.canonicalizeUrl(pageVideoUrl)

        assertEquals("facebook:1234567890", keyFromShare)
        assertEquals("facebook:1234567890", keyFromShareIdOnly)
        assertEquals("facebook:1234567890", keyFromReel)
        assertEquals("facebook:1234567890", keyFromWatch)
        assertEquals("facebook:1234567890", keyFromPageVideo)

        // Simulate saved PlaybackHistoryEntity from the first share URL
        val historyStore = mapOf(
            keyFromShare to PlaybackHistoryEntity(
                mediaKey = keyFromShare,
                title = "FB Clip",
                author = "FB Page",
                uriOrUrl = MediaUrlCanonicalizer.resolveCanonicalPlayableUrl(shareUrl, extractedShare),
                isStream = true,
                mediaKind = MediaKind.VIDEO.name,
                lastPositionMs = 47_500L,
                durationMs = 120_000L,
                lastPlayedAtMillis = 10_000L,
                isCompleted = false
            )
        )

        // Resharing the same video via m.facebook.com/reel/...?rdid=xyz resolves candidate keys that match history
        val candidatesForReel = MediaUrlCanonicalizer.candidateLookupKeys(reelUrl, null)
        val matchedHistory = candidatesForReel.firstNotNullOfOrNull { historyStore[it] }
        assertNotNull(matchedHistory)
        assertFalse(matchedHistory!!.isCompleted)
        assertEquals(47_500L, matchedHistory.lastPositionMs)
    }

    @Test
    fun `MediaUrlCanonicalizer normalizes fb_watch, YouTube variants, and strips tracking params on generic URLs`() {
        val fbWatch = "https://fb.watch/xYz123/?mibextid=wwXIfr&locale=vi_VN"
        assertEquals("https://fb.watch/xYz123", MediaUrlCanonicalizer.canonicalizeUrl(fbWatch))
        assertEquals("https://fb.watch/xYz123", MediaUrlCanonicalizer.canonicalizeUrl("http://m.fb.watch/xYz123/"))
        assertEquals("facebook:1234567890", MediaUrlCanonicalizer.canonicalizeUrl("https://www.facebook.com/watch/1234567890/?mibextid=abc"))
        assertEquals("facebook:1234567890", MediaUrlCanonicalizer.canonicalizeUrl("https://www.facebook.com/watch/live/?v=1234567890&__cft__%5B0%5D=AZX"))
        assertEquals("facebook:1234567890", MediaUrlCanonicalizer.canonicalizeUrl("http://m.fb.com/reel/1234567890/"))

        val ytWatch = "https://www.youtube.com/watch?v=dQw4w9WgXcQ&si=track1&pp=ygUI"
        val ytShortLink = "https://youtu.be/dQw4w9WgXcQ?si=track2"
        val ytShorts = "https://m.youtube.com/shorts/dQw4w9WgXcQ?feature=share&utm_source=yt"
        val ytLive = "https://youtube.com/live/dQw4w9WgXcQ?app=desktop"

        assertEquals("youtube:dQw4w9WgXcQ", MediaUrlCanonicalizer.canonicalizeUrl(ytWatch))
        assertEquals("youtube:dQw4w9WgXcQ", MediaUrlCanonicalizer.canonicalizeUrl(ytShortLink))
        assertEquals("youtube:dQw4w9WgXcQ", MediaUrlCanonicalizer.canonicalizeUrl(ytShorts))
        assertEquals("youtube:dQw4w9WgXcQ", MediaUrlCanonicalizer.canonicalizeUrl(ytLive))

        val genericWithTracking = "https://cdn.example.com/media/video.mp4?fbclid=IwAR1&utm_medium=social&token=keep_me&rdid=abc&share_url=foo"
        assertEquals(
            "https://cdn.example.com/media/video.mp4?token=keep_me",
            MediaUrlCanonicalizer.canonicalizeUrl(genericWithTracking)
        )

        // Generic 'unknown' extracted id falls back to canonicalized URL
        val genericExtracted = ParsedYtDlpMedia(
            id = "unknown",
            title = "Share",
            author = "FB",
            durationMs = 0L,
            thumbnailUrl = "",
            streamUrl = "",
            webpageUrl = "",
            ext = "mp4",
            httpHeaders = emptyMap(),
            formats = emptyList(),
            requestedFormats = emptyList(),
            isDash = false,
            chapters = emptyList()
        )
        assertEquals(
            "https://www.facebook.com/share/r/opaqueToken",
            MediaUrlCanonicalizer.resolveCanonicalMediaKey(
                "https://m.facebook.com/share/r/opaqueToken/?mibextid=123&rdid=456",
                genericExtracted
            )
        )
    }

    @Test
    fun `AmbilightShaderMath matches YoutubeRustAndroid ambilight js uniforms`() {
        val rect = AmbilightShaderMath.computeVideoRectNorm(
            containerW = 1080,
            containerH = 2400,
            surfaceW = 1080,
            surfaceH = 608
        )
        assertEquals(0f, rect.x0, 0.001f)
        assertEquals(1f, rect.x1, 0.001f)
        assertEquals((2400 - 608) / 2f / 2400f, rect.y0, 0.001f)
        assertEquals(1f - rect.y0, rect.y1, 0.001f)

        val (cw, ch) = AmbilightShaderMath.computeCanvasSize(1080, 2400)
        assertEquals(238, cw)
        assertEquals(528, ch)
        val (minW, minH) = AmbilightShaderMath.computeCanvasSize(200, 200)
        assertEquals(96, minW)
        assertEquals(96, minH)

        val defaultCfg = AmbilightConfig()
        assertEquals(1f - 80f / 110f, AmbilightShaderMath.computeFadeAlpha(defaultCfg), 0.001f)
        assertEquals(
            1f - 35f / 110f,
            AmbilightShaderMath.computeFadeAlpha(defaultCfg.copy(alFrameBlending = false)),
            0.001f
        )

        val radii = AmbilightShaderMath.computeBlurRadii(30)
        assertEquals(3, radii.size)
        assertEquals(0.78f * 0.9f, radii[0], 0.002f)
        assertEquals(0.78f * 2.1f, radii[1], 0.002f)
        assertEquals(0.78f * 3.8f, radii[2], 0.002f)
        assertEquals(0, AmbilightShaderMath.computeBlurRadii(0).size)

        val spread = AmbilightShaderMath.computeSpreadUv(defaultCfg, cw, ch, rect)
        assertTrue(spread.spreadUvy in 0.04f..0.85f)
        assertTrue(spread.spreadUvx in 0.04f..0.85f)
    }

    @Test
    fun `YtDlpExtractorEngine builds upstream YTDLnis streaming and download attempts`() {
        val ytStream = YtDlpExtractorEngine.buildExtractionAttempts(
            isYouTube = true,
            mediaKind = MediaKind.VIDEO,
            explicitFormatSelector = null,
            forStreaming = true,
            quality = com.example.data.local.StreamQuality.AUTO
        )
        assertEquals(2, ytStream.size)
        assertTrue(ytStream[0].formatSelector!!.contains("protocol!=m3u8_native"))
        assertTrue(ytStream[0].formatSelector!!.contains("protocol!=http_dash_segments"))
        assertEquals("res,proto:https", ytStream[0].sortSpec)
        assertEquals("b", ytStream[1].formatSelector)
        assertEquals("res,proto:https", ytStream[1].sortSpec)
        val highest = YtDlpExtractorEngine.buildExtractionAttempts(
            isYouTube = true,
            mediaKind = MediaKind.VIDEO,
            explicitFormatSelector = null,
            forStreaming = true // the best quality is what nobody has to choose
        )
        assertEquals("res,fps,lang,quality,vbr,acodec,br,proto:https", highest[0].sortSpec)

        val ytDownload = YtDlpExtractorEngine.buildExtractionAttempts(
            isYouTube = true,
            mediaKind = MediaKind.VIDEO,
            explicitFormatSelector = null,
            forStreaming = false
        )
        assertEquals(1, ytDownload.size)
        assertTrue(ytDownload[0].formatSelector!!.contains("protocol!=m3u8_native"))
        assertTrue(ytDownload[0].formatSelector!!.contains("protocol!=http_dash_segments"))

        val ytAudioDownload = YtDlpExtractorEngine.buildExtractionAttempts(
            isYouTube = true,
            mediaKind = MediaKind.AUDIO,
            explicitFormatSelector = null,
            forStreaming = false
        )
        assertEquals(1, ytAudioDownload.size)
        assertTrue(ytAudioDownload[0].formatSelector!!.contains("protocol!=m3u8_native"))
        assertTrue(ytAudioDownload[0].formatSelector!!.contains("protocol!=http_dash_segments"))

        val explicit = YtDlpExtractorEngine.buildExtractionAttempts(
            isYouTube = true,
            mediaKind = MediaKind.VIDEO,
            explicitFormatSelector = "137+140",
            forStreaming = false
        )
        assertEquals(1, explicit.size)
        assertEquals("137+140", explicit[0].formatSelector)
    }

    @Test
    fun `YtDlpExtractorEngine sanitizes playback headers and detects m3u8 URLs`() {
        val rawHeaders = mapOf(
            "User-Agent" to "Mozilla/5.0",
            "Referer" to "https://www.youtube.com/",
            "Cookie" to "a=1",
            "Accept-Encoding" to "gzip, deflate",
            "Host" to "rr4.googlevideo.com",
            "Connection" to "keep-alive"
        )
        assertTrue(
            YtDlpExtractorEngine.sanitizePlaybackHeaders(
                "https://rr4---sn-abc.googlevideo.com/videoplayback?id=1",
                rawHeaders
            ).isEmpty()
        )
        val fbHeaders = YtDlpExtractorEngine.sanitizePlaybackHeaders(
            "https://video.fsgn5-1.fna.fbcdn.net/v/t42/clip.mp4",
            rawHeaders
        )
        assertEquals("Mozilla/5.0", fbHeaders["User-Agent"])
        assertEquals("https://www.youtube.com/", fbHeaders["Referer"])
        assertEquals("a=1", fbHeaders["Cookie"])
        assertFalse(fbHeaders.containsKey("Accept-Encoding"))
        assertFalse(fbHeaders.containsKey("Host"))
        assertFalse(fbHeaders.containsKey("Connection"))

        assertTrue(YtDlpExtractorEngine.isM3u8Url("https://manifest.googlevideo.com/api/manifest/hls_variant/foo/index.m3u8"))
        assertTrue(YtDlpExtractorEngine.isM3u8Url("https://example.com/stream?format=m3u8&a=1"))
        assertFalse(YtDlpExtractorEngine.isM3u8Url("https://rr2.googlevideo.com/videoplayback?mime=video%2Fmp4"))
    }

    @Test
    fun `StreamRetryPolicy enforces MAX_FETCHES 2 and skips direct or non-live sources`() {
        assertTrue(
            com.example.core.StreamRetryPolicy.shouldRetry(
                isLiveStream = true,
                sourceUrl = "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
                errorMessage = "mpv load failed (-13): loading failed",
                retryCount = 0
            )
        )
        assertTrue(
            com.example.core.StreamRetryPolicy.shouldRetry(
                isLiveStream = true,
                sourceUrl = "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
                errorMessage = "403 Forbidden",
                retryCount = 1
            )
        )
        assertFalse(
            com.example.core.StreamRetryPolicy.shouldRetry(
                isLiveStream = true,
                sourceUrl = "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
                errorMessage = "403 Forbidden",
                retryCount = 2
            )
        )
        assertFalse(
            com.example.core.StreamRetryPolicy.shouldRetry(
                isLiveStream = true,
                sourceUrl = "https://cdn.example.com/video.mp4",
                errorMessage = "403 Forbidden",
                retryCount = 0
            )
        )
        assertFalse(
            com.example.core.StreamRetryPolicy.shouldRetry(
                isLiveStream = false,
                sourceUrl = "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
                errorMessage = "error",
                retryCount = 0
            )
        )
        assertFalse(
            com.example.core.StreamRetryPolicy.shouldRetry(
                isLiveStream = true,
                sourceUrl = "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
                errorMessage = null,
                retryCount = 0
            )
        )
        val k1 = com.example.core.StreamRetryPolicy.errorKey(
            loadSeq = 1L,
            mediaKey = "yt:aqz-KE-bpKQ",
            errorMessage = "mpv load failed (-13): loading failed",
            filePath = "https://rr1.googlevideo.com/videoplayback"
        )
        val k2 = com.example.core.StreamRetryPolicy.errorKey(
            loadSeq = 2L,
            mediaKey = "yt:aqz-KE-bpKQ",
            errorMessage = "mpv load failed (-13): loading failed",
            filePath = "https://rr1.googlevideo.com/videoplayback"
        )
        assertTrue(k1 != k2)
    }

    @Test
    fun `YtDlpCommandBuilder omits hardcoded video format selector and no-warnings`() {
        val cmd = YtDlpCommandBuilder.buildExtractCommand(
            url = "https://www.youtube.com/watch?v=aqz-KE-bpKQ",
            mediaKind = MediaKind.VIDEO,
            threads = 4
        )
        assertFalse(cmd.contains("-f "))
        assertFalse(cmd.contains("--no-warnings"))
        assertTrue(cmd.contains("-N 4"))
    }
}
