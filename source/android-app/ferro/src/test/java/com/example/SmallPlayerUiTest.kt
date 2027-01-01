package com.example

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.example.core.FerroViewModel
import com.example.core.PlayerUiState
import com.example.core.music.Song
import com.example.ui.components.FloatingMiniPlayer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SmallPlayerUiTest {
    @get:Rule val compose = createComposeRule()

    @Test
    fun `the picture and title open the player, and next only skips`() {
        val done = mutableListOf<String>()
        compose.setContent {
            FloatingMiniPlayer(
                PlayerUiState(isLoaded = true, title = "Song"), visible = true,
                onOpenPlayer = { done += "open" }, onTogglePlayPause = {}, onClose = {}, onSkipNext = { done += "next" }
            )
        }
        compose.onNodeWithTag("mini_player_next").assertIsDisplayed().performClick()
        compose.onNodeWithTag("mini_player_open").performClick()
        assertEquals(listOf("next", "open"), done)
    }

    @Test
    fun `playing from a list does not open the player`() {
        val music = FerroViewModel(ApplicationProvider.getApplicationContext<Application>()).music
        val song = Song(key = "/none/a.mp3", title = "A", artist = "", durationMs = 1_000L, mimeType = "audio/mpeg")
        music.play(listOf(song), song)
        assertTrue(music.isActive)
        assertFalse(music.playback.value.isPlayerOpen)
        music.setPlayerOpen(true)
        assertTrue(music.playback.value.isPlayerOpen)
        music.release()
    }
}
