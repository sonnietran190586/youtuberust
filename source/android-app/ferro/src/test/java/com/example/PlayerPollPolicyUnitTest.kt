package com.example

import com.example.core.FerroUiState
import com.example.core.PlayerPollPolicy
import com.example.core.PlayerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class PlayerPollPolicyUnitTest {
    private fun wait(playing: Boolean = true, shown: Boolean = false, at: Long = 60_000L, of: Long = 180_000L, seek: Boolean = false) =
        PlayerPollPolicy.intervalMs(seek, playing, shown, at, of)

    @Test
    fun `mpv is asked often only when somebody can tell`() {
        assertEquals(1_000L, wait())
        assertEquals(200L, wait(shown = true))
        assertEquals(1_000L, wait(shown = true, playing = false))
        assertEquals(150L, wait(playing = false, seek = true))
    }

    @Test
    fun `the start and the end of a song are never seen late`() {
        assertEquals(200L, wait(at = 0L))
        assertEquals(200L, wait(at = 178_500L))
        assertEquals(1_000L, wait(at = 60_000L, of = 0L)) // a live stream has no end to wait for
    }

    @Test
    fun `a playback tick alone does not count as a change of the screen`() {
        val old = FerroUiState(player = PlayerUiState(positionMs = 1_000L, isPlaying = true))
        assertEquals(old.withoutPosition(), old.copy(player = old.player.copy(positionMs = 1_200L)).withoutPosition())
        assertNotEquals(old.withoutPosition(), old.copy(player = old.player.copy(isPlaying = false)).withoutPosition())
    }
}
