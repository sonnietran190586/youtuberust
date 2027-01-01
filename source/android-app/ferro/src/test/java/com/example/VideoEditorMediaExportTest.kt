package com.example

import com.example.core.FfmpegPlanBuilder
import com.example.core.NativeMediaCutterEngine
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class VideoEditorMediaExportTest {

    @Test
    fun `FfmpegPlanBuilder buildEditorTrimArgs handles video rotation, audio copy vs AAC, and invalid inputs`() {
        val videoArgs = FfmpegPlanBuilder.buildEditorTrimArgs(
            inputPath = "/tmp/in.mp4",
            outputPath = "/tmp/out_rot.mp4",
            startMs = 2_000L,
            endMs = 10_500L,
            totalMs = 30_000L,
            audioOnly = false,
            rotationDeg = 90
        ).getOrThrow()

        assertTrue(videoArgs.contains("-ss"))
        assertEquals("00:00:02.000", videoArgs[videoArgs.indexOf("-ss") + 1])
        assertEquals("00:00:08.500", videoArgs[videoArgs.indexOf("-t") + 1])
        assertTrue(videoArgs.contains("-c"))
        assertEquals("copy", videoArgs[videoArgs.indexOf("-c") + 1])
        assertTrue(videoArgs.contains("-avoid_negative_ts"))
        assertEquals("make_zero", videoArgs[videoArgs.indexOf("-avoid_negative_ts") + 1])
        assertTrue(videoArgs.contains("-metadata:s:v:0"))
        assertEquals("rotate=90", videoArgs[videoArgs.indexOf("-metadata:s:v:0") + 1])
        assertTrue(videoArgs.contains("-movflags"))
        assertTrue(videoArgs.contains("+faststart"))
        assertEquals("/tmp/out_rot.mp4", videoArgs.last())

        // Arbitrary/negative rotation normalizes cleanly to {0, 90, 180, 270}
        val negRotArgs = FfmpegPlanBuilder.buildEditorTrimArgs(
            inputPath = "/tmp/in.mkv",
            outputPath = "/tmp/out.mkv",
            startMs = 0L,
            endMs = 5_000L,
            totalMs = 10_000L,
            audioOnly = false,
            rotationDeg = -90
        ).getOrThrow()
        assertEquals("rotate=270", negRotArgs[negRotArgs.indexOf("-metadata:s:v:0") + 1])
        assertFalse(negRotArgs.contains("-movflags"))

        // Audio-only copy
        val audioCopyArgs = FfmpegPlanBuilder.buildEditorTrimArgs(
            inputPath = "/tmp/in.mp4",
            outputPath = "/tmp/out.m4a",
            startMs = 1_000L,
            endMs = 4_000L,
            totalMs = 10_000L,
            audioOnly = true,
            rotationDeg = 90,
            transcodeAudioToAac = false
        ).getOrThrow()
        assertTrue(audioCopyArgs.contains("-vn"))
        assertEquals("copy", audioCopyArgs[audioCopyArgs.indexOf("-c:a") + 1])
        assertFalse(audioCopyArgs.contains("-metadata:s:v:0"))
        assertTrue(audioCopyArgs.contains("+faststart"))

        // Audio-only AAC transcode
        val audioAacArgs = FfmpegPlanBuilder.buildEditorTrimArgs(
            inputPath = "/tmp/in.webm",
            outputPath = "/tmp/out.m4a",
            startMs = 1_000L,
            endMs = 4_000L,
            totalMs = 10_000L,
            audioOnly = true,
            transcodeAudioToAac = true
        ).getOrThrow()
        assertTrue(audioAacArgs.contains("-vn"))
        assertEquals("aac", audioAacArgs[audioAacArgs.indexOf("-c:a") + 1])
        assertEquals("192k", audioAacArgs[audioAacArgs.indexOf("-b:a") + 1])
        assertTrue(audioAacArgs.contains("+faststart"))

        // Invalid inputs
        assertTrue(
            FfmpegPlanBuilder.buildEditorTrimArgs(
                inputPath = "",
                outputPath = "/tmp/out.mp4",
                startMs = 0L,
                endMs = 5_000L,
                totalMs = 10_000L,
                audioOnly = false
            ).isFailure
        )
        assertTrue(
            FfmpegPlanBuilder.buildEditorTrimArgs(
                inputPath = "/tmp/in.mp4",
                outputPath = "/tmp/out.mp4",
                startMs = 8_000L,
                endMs = 4_000L,
                totalMs = 10_000L,
                audioOnly = false
            ).isFailure
        )
    }

    @Test
    fun `FfmpegPlanBuilder buildConcatArgs builds valid video and audio concat plans`() {
        val videoConcat = FfmpegPlanBuilder.buildConcatArgs(
            concatListPath = "/tmp/concat.txt",
            outputPath = "/tmp/merged.mp4",
            audioOnly = false,
            rotationDeg = 450
        ).getOrThrow()
        assertTrue(videoConcat.contains("-f"))
        assertEquals("concat", videoConcat[videoConcat.indexOf("-f") + 1])
        assertEquals("0", videoConcat[videoConcat.indexOf("-safe") + 1])
        assertEquals("/tmp/concat.txt", videoConcat[videoConcat.indexOf("-i") + 1])
        assertEquals("copy", videoConcat[videoConcat.indexOf("-c") + 1])
        assertEquals("rotate=90", videoConcat[videoConcat.indexOf("-metadata:s:v:0") + 1])
        assertTrue(videoConcat.contains("+faststart"))
        assertEquals("/tmp/merged.mp4", videoConcat.last())

        val audioConcat = FfmpegPlanBuilder.buildConcatArgs(
            concatListPath = "/tmp/concat.txt",
            outputPath = "/tmp/merged.m4a",
            audioOnly = true,
            rotationDeg = 180
        ).getOrThrow()
        assertTrue(audioConcat.contains("-vn"))
        assertEquals("copy", audioConcat[audioConcat.indexOf("-c:a") + 1])
        assertFalse(audioConcat.contains("-metadata:s:v:0"))
        assertTrue(audioConcat.contains("+faststart"))

        assertTrue(
            FfmpegPlanBuilder.buildConcatArgs(
                concatListPath = "  ",
                outputPath = "/tmp/merged.mp4",
                audioOnly = false
            ).isFailure
        )
    }

    @Test
    fun `FfmpegPlanBuilder normalizeRotationDeg snaps arbitrary degrees to canonical 90-deg steps`() {
        assertEquals(0, FfmpegPlanBuilder.normalizeRotationDeg(0))
        assertEquals(0, FfmpegPlanBuilder.normalizeRotationDeg(360))
        assertEquals(90, FfmpegPlanBuilder.normalizeRotationDeg(90))
        assertEquals(90, FfmpegPlanBuilder.normalizeRotationDeg(450))
        assertEquals(180, FfmpegPlanBuilder.normalizeRotationDeg(180))
        assertEquals(270, FfmpegPlanBuilder.normalizeRotationDeg(-90))
        assertEquals(270, FfmpegPlanBuilder.normalizeRotationDeg(270))
    }

    @Test
    fun `NativeMediaCutterEngine exportSegment and mergeSegments export single and multi-segment WAV accurately`() = runTest {
        val tempDir = Files.createTempDirectory("ferro_editor_export_test").toFile()
        try {
            val engine = NativeMediaCutterEngine()
            val src = File(tempDir, "demo.wav")
            engine.generateDemoAudioWav(src, durationSec = 6)

            // Single segment via exportSegment (1.5s -> 3.0s = 1.5s)
            val singleOut = File(tempDir, "single.wav")
            val singleRes = engine.exportSegment(
                sourceFile = src,
                outputFile = singleOut,
                startMs = 1_500L,
                endMs = 3_000L,
                totalMs = 6_000L,
                audioOnly = true,
                rotationDeg = 0,
                ffmpegLocation = null
            )
            assertTrue(singleRes.isSuccess)
            assertEquals(44L + (44_100L * 3L / 2L) * 2L, singleOut.length())

            // Single-range fast path in mergeSegments
            val fastOut = File(tempDir, "fast_single.wav")
            val fastRes = engine.mergeSegments(
                sourceFile = src,
                outputFile = fastOut,
                ranges = listOf(1_500L to 3_000L),
                totalMs = 6_000L,
                audioOnly = true,
                rotationDeg = 0,
                tempDir = tempDir,
                ffmpegLocation = null
            )
            assertTrue(fastRes.isSuccess)
            assertEquals(singleOut.length(), fastOut.length())

            // Multi-segment merge: [0.5s..1.5s] (1s) + [3.5s..5.0s] (1.5s) = 2.5s total
            val mergedOut = File(tempDir, "merged.wav")
            val mergeRes = engine.mergeSegments(
                sourceFile = src,
                outputFile = mergedOut,
                ranges = listOf(500L to 1_500L, 3_500L to 5_000L),
                totalMs = 6_000L,
                audioOnly = true,
                rotationDeg = 0,
                tempDir = tempDir,
                ffmpegLocation = null
            )
            assertTrue(mergeRes.isSuccess)
            val expectedBytes = 44L + (44_100L * 5L / 2L) * 2L
            assertEquals(expectedBytes, mergedOut.length())

            // Verify valid RIFF/WAVE header in merged output
            val hdr = mergedOut.inputStream().use { it.readNBytes(44) }
            val bb = ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals("RIFF", String(hdr, 0, 4))
            assertEquals("WAVE", String(hdr, 8, 4))
            assertEquals((expectedBytes - 8L).toInt(), bb.getInt(4))
            assertEquals((expectedBytes - 44L).toInt(), bb.getInt(40))

            // Empty ranges and missing source fail cleanly
            assertTrue(
                engine.mergeSegments(
                    sourceFile = src,
                    outputFile = File(tempDir, "empty.wav"),
                    ranges = emptyList(),
                    totalMs = 6_000L,
                    audioOnly = true,
                    rotationDeg = 0,
                    tempDir = tempDir,
                    ffmpegLocation = null
                ).isFailure
            )
            assertTrue(
                engine.exportSegment(
                    sourceFile = File(tempDir, "missing.mp4"),
                    outputFile = File(tempDir, "missing_out.mp4"),
                    startMs = 0L,
                    endMs = 1_000L,
                    totalMs = 5_000L,
                    audioOnly = false,
                    rotationDeg = 0,
                    ffmpegLocation = null
                ).isFailure
            )
        } finally {
            tempDir.deleteRecursively()
        }
    }

}
