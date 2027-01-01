package com.example

import android.Manifest
import android.app.Application
import android.content.Context
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.test.core.app.ApplicationProvider
import com.example.core.DecoupledAmbilightPolicy
import com.example.core.FerroPlayerEngine
import com.example.core.FerroUiState
import com.example.core.NativeMediaCutterEngine
import com.example.core.PlayerTelemetry
import com.example.core.PlayerUiState
import com.example.core.VideoAspectMode
import com.example.ui.i18n.LocalFerroStrings
import com.example.ui.i18n.ferroStringsFor
import com.example.ui.screens.RustPlayerScreen
import com.example.ui.theme.FerroDLTheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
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
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "w411dp-h915dp-xxhdpi")
class VideoEditorChallengerTest {

    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Before
    fun grantNotifications() {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun setupContent(content: @Composable () -> Unit): ActivityController<ComponentActivity> {
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).create()
        controller.get().enableEdgeToEdge()
        controller.get().setContent {
            CompositionLocalProvider(LocalFerroStrings provides ferroStringsFor("vi")) {
                FerroDLTheme {
                    content()
                }
            }
        }
        controller.start().postCreate(null).resume().visible()
        shadowOf(Looper.getMainLooper()).idle()
        return controller
    }

    private fun waitUntilCondition(timeoutMs: Long = 5_000L, condition: () -> Boolean) {
        composeRule.waitUntil(timeoutMs) {
            shadowOf(Looper.getMainLooper()).idle()
            condition()
        }
    }

    private fun waitForTag(tag: String) {
        waitUntilCondition {
            composeRule.onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun makePlayerState(
        mediaKey: String = "challenger_clip_1",
        filePath: String = "/storage/emulated/0/Movies/challenger.mp4",
        sourceUrl: String = "",
        title: String = "challenger.mp4",
        isLoaded: Boolean = true,
        isPlaying: Boolean = false,
        isLiveStream: Boolean = false,
        hasVideo: Boolean = true,
        positionMs: Long = 30_000L,
        durationMs: Long = 60_000L,
        videoWidth: Int = 1920,
        videoHeight: Int = 1080,
        videoRotate: Int = 0
    ): PlayerUiState = PlayerUiState(
        mediaKey = mediaKey,
        sourceUrl = sourceUrl,
        filePath = filePath,
        title = title,
        isLoaded = isLoaded,
        isPlaying = isPlaying,
        isLiveStream = isLiveStream,
        positionMs = positionMs,
        durationMs = durationMs,
        videoWidth = videoWidth,
        videoHeight = videoHeight,
        videoRotate = videoRotate,
        telemetry = PlayerTelemetry(
            hasVideo = hasVideo,
            videoResolution = if (hasVideo) "${videoWidth}×${videoHeight}" else ""
        )
    )

    // =========================================================================
    // 1. Timeline & Coordinate Math Stress + Same-Day Persistence
    // =========================================================================

    // =========================================================================
    // 2. Rotation & Screen-Fit Geometry Stress Matrix
    // =========================================================================

    @Test
    fun `computeSurfaceBoxSize never overflows or distorts across extreme aspect ratios, 0x0, and large negative angles`() {
        val containers = listOf(0 to 0, 1080 to 0, 0 to 1920, 1 to 1, 1080 to 2400, 2400 to 1080)
        val videos = listOf(0 to 0, 1920 to 0, 0 to 1080, 2520 to 1080, 1080 to 2520, 1080 to 1080, 3200 to 100)
        val angles = listOf(-720, -450, -270, -90, -45, 0, 44, 45, 90, 135, 180, 270, 450, 720, Int.MIN_VALUE, Int.MAX_VALUE)

        // Reference oracle parity for ferrodl_kernel::video_geom::normalize_rotation_deg
        fun kernelNormalizeOracle(raw: Int): Int {
            val rem = raw.toLong() % 360L
            val m = if (rem < 0L) rem + 360L else rem
            return when {
                m < 45L || m >= 315L -> 0
                m < 135L -> 90
                m < 225L -> 180
                else -> 270
            }
        }

        for (deg in angles) {
            assertEquals(kernelNormalizeOracle(deg), DecoupledAmbilightPolicy.normalizeRotationDeg(deg))
        }

        for ((cw, ch) in containers) {
            for ((vw, vh) in videos) {
                for (mode in VideoAspectMode.entries) {
                    for (deg in angles) {
                        for (fs in listOf(false, true)) {
                            val (outW, outH) = DecoupledAmbilightPolicy.computeSurfaceBoxSize(
                                containerW = cw,
                                containerH = ch,
                                videoW = vw,
                                videoH = vh,
                                aspectMode = mode,
                                ambilightEnabled = !fs,
                                newUiPlayer = !fs,
                                isFullscreen = fs,
                                rotationDeg = deg
                            )
                            if (cw <= 0 || ch <= 0) {
                                assertEquals(0 to 0, outW to outH)
                            } else {
                                assertTrue("outW=$outW > cw=$cw", outW in 1..cw)
                                assertTrue("outH=$outH > ch=$ch", outH in 1..ch)
                                if (vw > 0 && vh > 0 && cw >= 100 && ch >= 100 &&
                                    (mode == VideoAspectMode.FIT || mode == VideoAspectMode.FORCE_16_9)
                                ) {
                                    val norm = kernelNormalizeOracle(deg)
                                    val sideways = norm == 90 || norm == 270
                                    val expectedAspect = if (mode == VideoAspectMode.FORCE_16_9) {
                                        if (sideways) 9f / 16f else 16f / 9f
                                    } else {
                                        if (sideways) vh.toFloat() / vw.toFloat() else vw.toFloat() / vh.toFloat()
                                    }
                                    val actualAspect = outW.toFloat() / outH.toFloat()
                                    // Unless clamped to >=1px on extreme 32:1 ratio, aspect matches within 2%
                                    if (outW > 2 && outH > 2) {
                                        assertTrue(
                                            "Aspect mismatch mode=$mode deg=$deg vw=$vw vh=$vh out=${outW}x$outH exp=$expectedAspect act=$actualAspect",
                                            abs(actualAspect - expectedAspect) / expectedAspect < 0.03f
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // =========================================================================
    // 3. Export, Filename Sanitization, WAV Merge Integrity & Malformed WAV Probe
    // =========================================================================

    @Test
    fun `WAV multi-segment merge preserves exact sample byte count and RIFF header across 3 segments`() = runTest {
        val tempDir = Files.createTempDirectory("ferro_wav_challenger").toFile()
        try {
            val engine = NativeMediaCutterEngine()
            val src = File(tempDir, "src_8s.wav")
            engine.generateDemoAudioWav(src, durationSec = 8)

            val ranges = listOf(250L to 750L, 2_000L to 3_250L, 5_000L to 6_500L) // 500 + 1250 + 1500 = 3250ms
            val out = File(tempDir, "merged_3seg.wav")
            val res = engine.mergeSegments(
                sourceFile = src,
                outputFile = out,
                ranges = ranges,
                totalMs = 8_000L,
                audioOnly = true,
                rotationDeg = 0,
                tempDir = tempDir,
                ffmpegLocation = null
            )
            assertTrue(res.isSuccess)

            // 44100 Hz * 1ch * 2bytes * 3.25s = 286,650 bytes PCM + 44 header
            val expectedPcmBytes = (44_100L * 2L * 3_250L) / 1000L
            assertEquals(44L + expectedPcmBytes, out.length())

            val hdr = out.inputStream().use { it.readNBytes(44) }
            val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals("RIFF", String(hdr, 0, 4))
            assertEquals("WAVE", String(hdr, 8, 4))
            assertEquals((36L + expectedPcmBytes).toInt(), bb.getInt(4))
            assertEquals(expectedPcmBytes.toInt(), bb.getInt(40))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    // =========================================================================
    // 4. UI & Gating Edge Cases + Stale Closure & Hold-Repeat Probes
    // =========================================================================

    @Test
    fun `FerroPlayerEngine resets userRotationOverrideDeg across closePlayer and loadFile and honors initialRotate in MediaPlayer fallback`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val engine = FerroPlayerEngine(ctx, scope, NativeMediaCutterEngine())
        val videoA = File(ctx.cacheDir, "challenger_rot_a.mp4").apply { writeBytes(ByteArray(2048)) }
        val videoB = File(ctx.cacheDir, "challenger_rot_b.mp4").apply { writeBytes(ByteArray(2048)) }
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(videoA.absolutePath),
            ShadowMediaPlayer.MediaInfo(30_000, 10)
        )
        ShadowMediaPlayer.addMediaInfo(
            DataSource.toDataSource(videoB.absolutePath),
            ShadowMediaPlayer.MediaInfo(45_000, 10)
        )
        try {
            scope.launch {
                engine.loadFile(videoA, title = "Video A", author = "Device")
            }
            waitUntilCondition { engine.state.value.isLoaded && engine.state.value.filePath == videoA.absolutePath }
            assertEquals(0, engine.state.value.videoRotate)

            engine.rotateVideoClockwise()
            assertEquals(90, engine.state.value.videoRotate)

            engine.closePlayer()
            assertFalse(engine.state.value.isLoaded)
            assertEquals(0, engine.state.value.videoRotate)

            // Loading a fresh video with initialRotate=0 must start at 0° and first rotate must step to 90° (not 180°)
            scope.launch {
                engine.loadFile(videoB, title = "Video B", author = "Device", initialRotate = 0)
            }
            waitUntilCondition { engine.state.value.isLoaded && engine.state.value.filePath == videoB.absolutePath }
            assertEquals(0, engine.state.value.videoRotate)
            engine.rotateVideoClockwise()
            assertEquals(
                "Stale userRotationOverrideDeg leaked across closePlayer/loadFile",
                90,
                engine.state.value.videoRotate
            )

            // Loading a video with persisted initialRotate=270 must preserve 270° in MediaPlayer fallback too
            engine.closePlayer()
            scope.launch {
                engine.loadFile(videoB, title = "Video B", author = "Device", initialRotate = 270)
            }
            waitUntilCondition { engine.state.value.isLoaded && engine.state.value.filePath == videoB.absolutePath }
            assertEquals(270, engine.state.value.videoRotate)
        } finally {
            engine.shutdown()
            scope.cancel()
            videoA.delete()
            videoB.delete()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

}
