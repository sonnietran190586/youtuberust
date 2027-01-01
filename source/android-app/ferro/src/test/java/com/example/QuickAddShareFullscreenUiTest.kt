package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Looper
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppDestination
import com.example.core.FerroViewModel
import com.example.core.HqHost
import com.example.core.ParsedYtDlpFormat
import com.example.data.model.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowMediaPlayer
import org.robolectric.shadows.util.DataSource

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp-xxhdpi")
class QuickAddShareFullscreenUiTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Before
    fun grantNotificationPermission() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun waitUntilCondition(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        composeRule.waitUntil(timeoutMs) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    }

    private fun teardownMainActivity(controller: ActivityController<HqActivity>) {
        runCatching {
            val act = controller.get()
            ViewModelProvider(act)[FerroViewModel::class.java].playerEngine.closePlayer()
        }
        shadowOf(Looper.getMainLooper()).idle()
        controller.pause().stop().destroy()
        shadowOf(Looper.getMainLooper()).idle()
    }

    @Test
    fun `Shared link through QuickAdd Stream Live video enters Fullscreen PLAYER`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val videoUrl = "http://127.0.0.1:1/shared_video_42.mp4"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(context, Uri.parse(videoUrl), emptyMap()),
            ShadowMediaPlayer.MediaInfo(60_000, 10)
        )

        val controller = Robolectric.buildActivity(HqActivity::class.java).setup().also { ViewModelProvider(it.get())[FerroViewModel::class.java].handleSharedText(videoUrl) }
        try {
            val activity = controller.get()
            val vm = ViewModelProvider(activity)[FerroViewModel::class.java]

            waitUntilCondition {
                vm.uiState.value.quickAdd.isVisible &&
                    !vm.uiState.value.quickAdd.isProbing &&
                    composeRule.onAllNodesWithTag("quick_add_stream_button")
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("quick_add_stream_button").assertIsDisplayed()
            composeRule.onNodeWithTag("quick_add_stream_button").performClick()

            waitUntilCondition {
                vm.uiState.value.destination == AppDestination.PLAYER &&
                    vm.uiState.value.player.isLoaded &&
                    composeRule.onAllNodesWithTag("rust_player_fullscreen_stage")
                        .fetchSemanticsNodes().isNotEmpty()
            }

            assertEquals(AppDestination.PLAYER, vm.uiState.value.destination)
            assertTrue(vm.uiState.value.player.telemetry.hasVideo)
            assertFalse(vm.uiState.value.quickAdd.openedFromShare)
            composeRule.onNodeWithTag("rust_player_fullscreen_stage").assertIsDisplayed()

            // There is no page behind the player: leaving it leaves the screen
            composeRule.onNodeWithTag("fs_exit_button").performClick()
            waitUntilCondition { controller.get().isFinishing }
        } finally {
            teardownMainActivity(controller)
        }
    }

    @Test
    fun `Shared link with AUDIO selected opens the same fullscreen PLAYER`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val audioUrl = "http://127.0.0.1:1/shared_audio_42.mp4"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(context, Uri.parse(audioUrl), emptyMap()),
            ShadowMediaPlayer.MediaInfo(45_000, 10)
        )

        val controller = Robolectric.buildActivity(HqActivity::class.java).setup().also { ViewModelProvider(it.get())[FerroViewModel::class.java].handleSharedText(audioUrl) }
        try {
            val activity = controller.get()
            val vm = ViewModelProvider(activity)[FerroViewModel::class.java]

            waitUntilCondition {
                vm.uiState.value.quickAdd.isVisible &&
                    !vm.uiState.value.quickAdd.isProbing &&
                    composeRule.onAllNodesWithTag("quick_add_stream_button")
                        .fetchSemanticsNodes().isNotEmpty()
            }
            vm.updateQuickAddMediaKind(MediaKind.AUDIO)
            composeRule.onNodeWithTag("quick_add_stream_button").assertIsDisplayed()
            composeRule.onNodeWithTag("quick_add_stream_button").performClick()

            waitUntilCondition {
                vm.uiState.value.destination == AppDestination.PLAYER &&
                    vm.uiState.value.player.isLoaded
            }
            assertFalse(vm.uiState.value.player.telemetry.hasVideo)
            composeRule.onNodeWithTag("rust_player_fullscreen_stage").assertIsDisplayed()
        } finally {
            teardownMainActivity(controller)
        }
    }

    @Test
    fun `Non-shared QuickAdd Stream Live video opens fullscreen PLAYER`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val videoUrl = "http://127.0.0.1:1/manual_video_42.mp4"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(context, Uri.parse(videoUrl), emptyMap()),
            ShadowMediaPlayer.MediaInfo(50_000, 10)
        )

        val controller = Robolectric.buildActivity(HqActivity::class.java).setup()
        try {
            val activity = controller.get()
            val vm = ViewModelProvider(activity)[FerroViewModel::class.java]
            vm.openQuickAddSheet(prefillUrl = videoUrl, openedFromShare = false)

            waitUntilCondition {
                vm.uiState.value.quickAdd.isVisible &&
                    !vm.uiState.value.quickAdd.isProbing &&
                    composeRule.onAllNodesWithTag("quick_add_stream_button")
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("quick_add_stream_button").assertIsDisplayed()
            composeRule.onNodeWithTag("quick_add_stream_button").performClick()

            waitUntilCondition {
                vm.uiState.value.destination == AppDestination.PLAYER &&
                    vm.uiState.value.player.isLoaded
            }
            composeRule.onNodeWithTag("rust_player_fullscreen_stage").assertIsDisplayed()
        } finally {
            teardownMainActivity(controller)
        }
    }

    @Test
    fun `onNewIntent ACTION_SEND while already in fullscreen transitions cleanly to new fullscreen video`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val firstUrl = "http://127.0.0.1:1/first_shared_1.mp4"
        val secondUrl = "http://127.0.0.1:1/second_shared_2.mp4"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(context, Uri.parse(firstUrl), emptyMap()),
            ShadowMediaPlayer.MediaInfo(60_000, 10)
        )
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(context, Uri.parse(secondUrl), emptyMap()),
            ShadowMediaPlayer.MediaInfo(90_000, 10)
        )

        val controller = Robolectric.buildActivity(HqActivity::class.java).setup().also { ViewModelProvider(it.get())[FerroViewModel::class.java].handleSharedText(firstUrl) }
        try {
            val activity = controller.get()
            val vm = ViewModelProvider(activity)[FerroViewModel::class.java]
            waitUntilCondition {
                vm.uiState.value.quickAdd.isVisible &&
                    !vm.uiState.value.quickAdd.isProbing &&
                    composeRule.onAllNodesWithTag("quick_add_stream_button")
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("quick_add_stream_button").assertIsDisplayed()
            composeRule.onNodeWithTag("quick_add_stream_button").performClick()
            waitUntilCondition {
                vm.uiState.value.player.isLoaded &&
                    vm.uiState.value.player.sourceUrl == firstUrl &&
                    composeRule.onAllNodesWithTag("rust_player_fullscreen_stage")
                        .fetchSemanticsNodes().isNotEmpty()
            }

            vm.playerEngine.pause()
            vm.handleSharedText("Watch next: $secondUrl")
            waitUntilCondition {
                vm.uiState.value.quickAdd.isVisible &&
                    !vm.uiState.value.quickAdd.isProbing &&
                    composeRule.onAllNodesWithTag("quick_add_stream_button")
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("quick_add_stream_button").assertIsDisplayed()
            composeRule.onNodeWithTag("quick_add_stream_button").performClick()

            waitUntilCondition {
                vm.uiState.value.player.isLoaded &&
                    vm.uiState.value.player.sourceUrl == secondUrl &&
                    composeRule.onAllNodesWithTag("rust_player_fullscreen_stage")
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("rust_player_fullscreen_stage").assertIsDisplayed()
        } finally {
            teardownMainActivity(controller)
        }
    }

    @Test
    fun `Dismissing shared QuickAdd resets openedFromShare for the next manual QuickAdd`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val firstUrl = "http://127.0.0.1:1/dismissed_share_1.mp4"
        val manualUrl = "http://127.0.0.1:1/manual_after_dismiss_2.mp4"
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(context, Uri.parse(manualUrl), emptyMap()),
            ShadowMediaPlayer.MediaInfo(60_000, 10)
        )

        val controller = Robolectric.buildActivity(HqActivity::class.java).setup().also { ViewModelProvider(it.get())[FerroViewModel::class.java].handleSharedText(firstUrl) }
        try {
            val activity = controller.get()
            val vm = ViewModelProvider(activity)[FerroViewModel::class.java]
            waitUntilCondition {
                vm.uiState.value.quickAdd.isVisible && vm.uiState.value.quickAdd.openedFromShare
            }
            vm.dismissQuickAddSheet()
            waitUntilCondition { !vm.uiState.value.quickAdd.isVisible }

            vm.openQuickAddSheet(prefillUrl = manualUrl, openedFromShare = false)
            waitUntilCondition {
                vm.uiState.value.quickAdd.isVisible &&
                    !vm.uiState.value.quickAdd.isProbing &&
                    composeRule.onAllNodesWithTag("quick_add_stream_button")
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("quick_add_stream_button").assertIsDisplayed()
            composeRule.onNodeWithTag("quick_add_stream_button").performClick()

            waitUntilCondition {
                vm.uiState.value.destination == AppDestination.PLAYER &&
                    vm.uiState.value.player.isLoaded
            }
            composeRule.onNodeWithTag("rust_player_fullscreen_stage").assertIsDisplayed()
        } finally {
            teardownMainActivity(controller)
        }
    }

    @Test
    fun `Failed shared stream load says so on the fullscreen stage`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val brokenUrl = "http://127.0.0.1:1/broken_shared_99.mp4"

        val controller = Robolectric.buildActivity(HqActivity::class.java).setup().also { ViewModelProvider(it.get())[FerroViewModel::class.java].handleSharedText(brokenUrl) }
        try {
            val activity = controller.get()
            val vm = ViewModelProvider(activity)[FerroViewModel::class.java]

            waitUntilCondition {
                vm.uiState.value.quickAdd.isVisible &&
                    !vm.uiState.value.quickAdd.isProbing &&
                    composeRule.onAllNodesWithTag("quick_add_stream_button")
                        .fetchSemanticsNodes().isNotEmpty()
            }
            composeRule.onNodeWithTag("quick_add_stream_button").performClick()

            waitUntilCondition {
                vm.uiState.value.destination == AppDestination.PLAYER &&
                    !vm.uiState.value.isLoadingStream &&
                    !vm.uiState.value.player.errorMessage.isNullOrBlank() &&
                    composeRule.onAllNodesWithTag("player_failed")
                        .fetchSemanticsNodes().isNotEmpty()
            }
            assertFalse(vm.uiState.value.player.isLoaded)
            composeRule.onNodeWithTag("rust_player_fullscreen_stage").assertIsDisplayed()
        } finally {
            teardownMainActivity(controller)
        }
    }

    @Test
    fun `Playback speed survives reopening the same link and switching quality`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val videoUrl = "http://127.0.0.1:1/speed_video_1.mp4"
        val otherQualityUrl = "http://127.0.0.1:1/speed_video_1_720.mp4"
        listOf(videoUrl, otherQualityUrl).forEach { url ->
            ShadowMediaPlayer.addMediaInfo(
                DataSource.toDataSource(context, Uri.parse(url), emptyMap()),
                ShadowMediaPlayer.MediaInfo(60_000, 10)
            )
        }
        val controller = Robolectric.buildActivity(HqActivity::class.java).setup()
        try {
            val vm = ViewModelProvider(controller.get())[FerroViewModel::class.java]
            fun openLink() {
                vm.openQuickAddSheet(prefillUrl = videoUrl, openedFromShare = false)
                waitUntilCondition { vm.uiState.value.quickAdd.isVisible && !vm.uiState.value.quickAdd.isProbing }
                vm.streamQuickAddUrl()
                waitUntilCondition { !vm.uiState.value.isLoadingStream && vm.playerEngine.state.value.isLoaded }
            }

            openLink()
            vm.playerEngine.setPlaybackSpeed(1.5f)
            vm.navigateBackFromPlayer()
            openLink()
            assertEquals(1.5f, vm.playerEngine.state.value.playbackSpeed, 0.001f)

            vm.playerEngine.setPlaybackSpeed(1.75f)
            vm.switchPlayerQuality(
                ParsedYtDlpFormat(
                    formatId = "720", ext = "mp4", url = otherQualityUrl, vcodec = "h264", acodec = "aac",
                    hasVideo = true, hasAudio = true, width = 1280, height = 720, fps = null, tbr = null,
                    filesize = null, formatNote = "", protocol = "https", httpHeaders = emptyMap()
                )
            )
            waitUntilCondition { vm.playerEngine.state.value.activeFormatId == "720" }
            assertEquals(1.75f, vm.playerEngine.state.value.playbackSpeed, 0.001f)
        } finally {
            teardownMainActivity(controller)
        }
    }

    @Test
    fun `Back on the web page the small window closes and the downloads page stays`() {
        val controller = Robolectric.buildActivity(HqActivity::class.java).setup()
        try {
            val activity = controller.get()
            ViewModelProvider(activity)[FerroViewModel::class.java].navigateTo(AppDestination.LIBRARY)
            HqHost.webPageInFront()
            assertFalse(activity.isFinishing)

            activity.onPictureInPictureModeChanged(true, activity.resources.configuration)
            HqHost.webPageInFront()
            assertTrue(activity.isFinishing)
        } finally {
            teardownMainActivity(controller)
        }
    }

    @Test
    fun `Back on the web page a player still loading does not start behind it`() {
        val controller = Robolectric.buildActivity(HqActivity::class.java).setup()
        try {
            val activity = controller.get()
            ViewModelProvider(activity)[FerroViewModel::class.java].navigateTo(AppDestination.PLAYER)
            shadowOf(Looper.getMainLooper()).idle()
            HqHost.webPageInFront()
            assertTrue(activity.isFinishing)
        } finally {
            teardownMainActivity(controller)
        }
    }

    @Test
    fun `The sheet saves the link to the chosen list`() {
        val chosen = mutableListOf<String?>()
        val before = HqHost.app
        HqHost.app = object : HqHost.App {
            override fun youTubeCookies() = emptyMap<String, String>()
            override fun onWatched(item: com.example.core.WatchedItem) = Unit
            override fun onSaved(item: com.example.core.WatchedItem, saved: Boolean, list: String?) { chosen += list }
            override fun savedLists() = listOf("Chụp ảnh")
            override fun savedListOf(url: String) = ""
            override fun lastPositionMs(url: String): Long? = null
            override fun openWebPage(context: Context, url: String?) = false
            override fun openWebSheet(context: Context, sheet: String) = Unit
        }
        val controller = Robolectric.buildActivity(HqActivity::class.java).setup()
        try {
            val vm = ViewModelProvider(controller.get())[FerroViewModel::class.java]
            vm.openQuickAddSheet(prefillUrl = "http://127.0.0.1:1/a.mp4", openedFromShare = false)
            waitUntilCondition { composeRule.onAllNodesWithTag("quick_add_lists").fetchSemanticsNodes().isNotEmpty() }
            composeRule.onNodeWithText("Chụp ảnh").performScrollTo().performClick()
            composeRule.onNodeWithTag("quick_add_save_button").performScrollTo().performClick()
            waitUntilCondition { chosen.isNotEmpty() }
            assertEquals(listOf<String?>("Chụp ảnh"), chosen.toList())
        } finally {
            HqHost.app = before
            teardownMainActivity(controller)
        }
    }

    @Test
    fun `An open sheet follows the app's language`() {
        val controller = Robolectric.buildActivity(HqActivity::class.java).setup()
        try {
            val vm = ViewModelProvider(controller.get())[FerroViewModel::class.java]
            vm.openQuickAddSheet(prefillUrl = "http://127.0.0.1:1/a.mp4", openedFromShare = false)
            waitUntilCondition { composeRule.onAllNodesWithText("Danh sách").fetchSemanticsNodes().isNotEmpty() }
            HqHost.english.value = true
            waitUntilCondition { composeRule.onAllNodesWithText("List").fetchSemanticsNodes().isNotEmpty() }
            assertEquals(0, composeRule.onAllNodesWithText("Danh sách").fetchSemanticsNodes().size)
        } finally {
            HqHost.english.value = false
            teardownMainActivity(controller)
        }
    }
}
