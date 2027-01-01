package com.example

import com.example.core.BlackBarScanPolicy
import com.example.core.BlackBarState
import com.example.core.PipAspectPolicy
import com.example.core.PlayerTelemetry
import com.example.core.PlayerUiState
import com.example.core.SoftScreenSleepPolicy
import com.example.core.VideoAspectMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerWindowPolicyUnitTest {
    private val playing = PlayerUiState(
        mediaKey = "vid", isLoaded = true, isPlaying = true, positionMs = 1_000L,
        videoWidth = 1920, videoHeight = 1080, telemetry = PlayerTelemetry(hasVideo = true)
    )
    private val letterbox = BlackBarState(hPct = 12.5f, vPct = 0f, fillActive = true, locked = true)

    @Test
    fun `Bars are scanned whenever a video plays and the option is on`() {
        assertTrue(BlackBarScanPolicy.shouldScan(autoCrop = true, player = playing))
        assertFalse(BlackBarScanPolicy.shouldScan(autoCrop = false, player = playing))
        assertFalse(BlackBarScanPolicy.shouldScan(true, playing.copy(isPlaying = false)))
        assertFalse(BlackBarScanPolicy.shouldScan(true, playing.copy(videoWidth = 0)))
        assertFalse(BlackBarScanPolicy.shouldScan(true, playing.copy(aspectMode = VideoAspectMode.ZOOM)))
    }

    @Test
    fun `A surface still changing size is not sampled`() {
        assertTrue(BlackBarScanPolicy.surfaceMatchesVideo(1080, 608, playing))
        assertFalse(BlackBarScanPolicy.surfaceMatchesVideo(1080, 2400, playing))
        val rotated = playing.copy(videoRotate = 90)
        assertTrue(BlackBarScanPolicy.surfaceMatchesVideo(608, 1080, rotated))
        assertFalse(BlackBarScanPolicy.surfaceMatchesVideo(1080, 608, rotated))
    }

    @Test
    fun `Bars found on a rotated video map back to video space`() {
        val onScreen = BlackBarState(hPct = 0f, vPct = 12.5f, fillActive = true)
        assertEquals(12.5f, BlackBarScanPolicy.mapAxes(onScreen, 90).hPct, 0f)
        assertEquals(12.5f, BlackBarScanPolicy.mapAxes(onScreen, 0).vPct, 0f)
    }

    @Test
    fun `PiP keeps the screen on only while playing and never dims`() {
        fun pip(isPlaying: Boolean, force: Boolean = false) = SoftScreenSleepPolicy.evaluate(
            isResumed = false, isLoaded = true, isPlaying = isPlaying, eofReached = false,
            forceSleepNow = force, isInPip = true
        )
        assertTrue(pip(isPlaying = true).keepScreenOn)
        assertFalse(pip(isPlaying = false).keepScreenOn)
        assertFalse(pip(isPlaying = true, force = true).keepScreenOn)
        assertFalse(pip(isPlaying = false).dimForSoftSleep)
    }

    @Test
    fun `PiP window takes the shape of the picture without its bars`() {
        fun ratio(rotation: Int = 0, mode: VideoAspectMode = VideoAspectMode.FIT, crop: Boolean = true) =
            PipAspectPolicy.ratio(1920, 1080, rotation, mode, crop, letterbox)
        assertEquals(PipAspectPolicy.MAX_RATIO, ratio(), 0.001f)
        assertEquals(16f / 9f, ratio(crop = false), 0.001f)
        assertEquals(PipAspectPolicy.MIN_RATIO, ratio(rotation = 90), 0.001f)
        val pillarbox = BlackBarState(hPct = 0f, vPct = 25f, fillActive = true)
        assertEquals(960f / 1080f, PipAspectPolicy.ratio(1920, 1080, 0, VideoAspectMode.FIT, true, pillarbox), 0.001f)
    }
}
