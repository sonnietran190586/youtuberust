package com.example.core

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import com.example.data.model.CutRangeValidator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Orchestrates FFmpeg argument lists through `rust_core` JNI (`cutter.rs`),
 * with an identical pure-Kotlin fallback when running JVM unit tests.
 */
object FfmpegPlanBuilder {
    fun buildDashMuxArgs(videoPath: String, audioPath: String, outputPath: String): Result<List<String>> {
        if (RustNativeBridge.isRustLoaded) {
            val raw = runCatching {
                RustNativeBridge.nativeBuildDashMuxArgs(videoPath, audioPath, outputPath)
            }.getOrNull()
            if (!raw.isNullOrBlank()) {
                return decodeStringArray(raw)
            }
        }
        if (videoPath.isBlank() || audioPath.isBlank() || outputPath.isBlank()) {
            return Result.failure(IllegalArgumentException("Video, audio, and output paths must not be empty"))
        }
        val lowerOut = outputPath.lowercase()
        val isMp4Family = lowerOut.endsWith(".mp4") || lowerOut.endsWith(".m4v") ||
            lowerOut.endsWith(".mov") || lowerOut.endsWith(".m4a")
        val args = mutableListOf(
            "-y", "-i", videoPath, "-i", audioPath,
            "-c", "copy", "-map", "0:v:0", "-map", "1:a:0"
        )
        if (isMp4Family) {
            args += listOf("-movflags", "+faststart")
        }
        args += outputPath
        return Result.success(args)
    }

    fun buildCutArgs(
        inputPath: String,
        outputPath: String,
        startMs: Long,
        endMs: Long,
        totalMs: Long = 0L
    ): Result<List<String>> {
        if (RustNativeBridge.isRustLoaded) {
            val raw = runCatching {
                RustNativeBridge.nativeBuildCutArgs(inputPath, outputPath, startMs, endMs, totalMs)
            }.getOrNull()
            if (!raw.isNullOrBlank()) {
                return decodeStringArray(raw)
            }
        }
        if (inputPath.isBlank() || outputPath.isBlank()) {
            return Result.failure(IllegalArgumentException("Input and output paths must not be empty"))
        }
        val plan = CutRangeValidator.validate(startMs, endMs, totalMs).getOrElse {
            return Result.failure(it)
        }
        return Result.success(
            listOf(
                "-y",
                "-ss", formatHmsMillis(plan.startMs),
                "-i", inputPath,
                "-t", formatHmsMillis(plan.durationMs),
                "-c", "copy",
                "-avoid_negative_ts", "make_zero",
                outputPath
            )
        )
    }

    fun normalizeRotationDeg(degrees: Int): Int {
        val m = ((degrees % 360) + 360) % 360
        return when {
            m < 45 || m >= 315 -> 0
            m < 135 -> 90
            m < 225 -> 180
            else -> 270
        }
    }

    fun buildEditorTrimArgs(
        inputPath: String,
        outputPath: String,
        startMs: Long,
        endMs: Long,
        totalMs: Long = 0L,
        audioOnly: Boolean = false,
        rotationDeg: Int = 0,
        transcodeAudioToAac: Boolean = false,
        transcodeVideoToH264: Boolean = false
    ): Result<List<String>> {
        if (inputPath.isBlank() || outputPath.isBlank()) {
            return Result.failure(IllegalArgumentException("Input and output paths must not be empty"))
        }
        val plan = CutRangeValidator.validate(startMs, endMs, totalMs).getOrElse {
            return Result.failure(it)
        }
        val normRot = normalizeRotationDeg(rotationDeg)
        val lowerOut = outputPath.lowercase()
        val isMp4VideoFamily = lowerOut.endsWith(".mp4") || lowerOut.endsWith(".mov") || lowerOut.endsWith(".m4v")
        val isMp4AudioFamily = lowerOut.endsWith(".m4a") || lowerOut.endsWith(".mp4")

        val args = mutableListOf(
            "-y",
            "-ss", formatHmsMillis(plan.startMs)
        )
        if (!audioOnly && transcodeVideoToH264) {
            args += "-noautorotate"
        }
        args += listOf(
            "-i", inputPath,
            "-t", formatHmsMillis(plan.durationMs)
        )
        if (audioOnly) {
            args += "-vn"
            if (transcodeAudioToAac) {
                args += listOf("-c:a", "aac", "-b:a", "192k")
            } else {
                args += listOf("-c:a", "copy")
            }
            if (isMp4AudioFamily) {
                args += listOf("-movflags", "+faststart")
            }
        } else {
            if (transcodeVideoToH264) {
                args += listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-c:a", "aac", "-b:a", "192k")
            } else {
                args += listOf("-c", "copy")
            }
            args += listOf(
                "-avoid_negative_ts", "make_zero",
                "-metadata:s:v:0", "rotate=$normRot"
            )
            if (isMp4VideoFamily) {
                args += listOf("-movflags", "+faststart")
            }
        }
        args += outputPath
        return Result.success(args)
    }

    fun buildConcatArgs(
        concatListPath: String,
        outputPath: String,
        audioOnly: Boolean = false,
        rotationDeg: Int = 0,
        transcodeAudioToAac: Boolean = false,
        transcodeVideoToH264: Boolean = false
    ): Result<List<String>> {
        if (concatListPath.isBlank() || outputPath.isBlank()) {
            return Result.failure(IllegalArgumentException("Concat list and output paths must not be empty"))
        }
        val normRot = normalizeRotationDeg(rotationDeg)
        val lowerOut = outputPath.lowercase()
        val isMp4Family = lowerOut.endsWith(".mp4") || lowerOut.endsWith(".m4a") ||
            lowerOut.endsWith(".mov") || lowerOut.endsWith(".m4v")

        val args = mutableListOf(
            "-y",
            "-f", "concat",
            "-safe", "0"
        )
        if (!audioOnly && transcodeVideoToH264) {
            args += "-noautorotate"
        }
        args += listOf(
            "-i", concatListPath
        )
        if (audioOnly) {
            args += "-vn"
            if (transcodeAudioToAac) {
                args += listOf("-c:a", "aac", "-b:a", "192k")
            } else {
                args += listOf("-c:a", "copy")
            }
        } else {
            if (transcodeVideoToH264) {
                args += listOf("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-c:a", "aac", "-b:a", "192k")
            } else {
                args += listOf("-c", "copy")
            }
            args += listOf("-metadata:s:v:0", "rotate=$normRot")
        }
        if (isMp4Family) {
            args += listOf("-movflags", "+faststart")
        }
        args += outputPath
        return Result.success(args)
    }

    private fun decodeStringArray(raw: String): Result<List<String>> = runCatching {
        val trimmed = raw.trim()
        if (trimmed.startsWith("{")) {
            val obj = YtDlpJsonCodec.parseJsonObject(trimmed)
            val err = obj?.get("error")?.toString()
            if (!err.isNullOrBlank()) {
                throw IllegalArgumentException(err)
            }
        }
        YtDlpJsonCodec.parseStringList(trimmed)
            ?: throw IllegalArgumentException("Invalid FFmpeg argument array")
    }

    private fun formatHmsMillis(ms: Long): String {
        val safe = ms.coerceAtLeast(0L)
        val totalSecs = safe / 1000L
        val millis = safe % 1000L
        val hours = totalSecs / 3600L
        val mins = (totalSecs % 3600L) / 60L
        val secs = totalSecs % 60L
        return String.format("%02d:%02d:%02d.%03d", hours, mins, secs, millis)
    }
}

data class MediaFileMetadata(
    val durationMs: Long,
    val bitrateKbps: Int,
    val sampleRateHz: Int,
    val channelCount: Int,
    val codecLabel: String,
    val hasVideo: Boolean,
    val videoWidth: Int,
    val videoHeight: Int
)

class NativeMediaCutterEngine {

    suspend fun inspectFile(file: File): MediaFileMetadata = withContext(Dispatchers.IO) {
        var durationMs = 0L
        var bitrateKbps = 128
        var sampleRateHz = 44100
        var channels = 2
        var codecLabel = "PCM/AAC"
        var hasVideo = false
        var width = 0
        var height = 0

        val retriever = MediaMetadataRetriever()
        runCatching {
            retriever.setDataSource(file.absolutePath)
            durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
            bitrateKbps = ((retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_BITRATE)?.toIntOrNull() ?: 128000) / 1000).coerceAtLeast(32)
            hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes"
            width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
            height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        }
        runCatching { retriever.release() }

        val extractor = MediaExtractor()
        runCatching {
            extractor.setDataSource(file.absolutePath)
            for (i in 0 until extractor.trackCount) {
                val fmt = extractor.getTrackFormat(i)
                val mime = fmt.getString(MediaFormat.KEY_MIME) ?: continue
                if (mime.startsWith("audio/")) {
                    sampleRateHz = if (fmt.containsKey(MediaFormat.KEY_SAMPLE_RATE)) fmt.getInteger(MediaFormat.KEY_SAMPLE_RATE) else sampleRateHz
                    channels = if (fmt.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) fmt.getInteger(MediaFormat.KEY_CHANNEL_COUNT) else channels
                    codecLabel = mime.substringAfter("/").uppercase()
                    if (durationMs == 0L && fmt.containsKey(MediaFormat.KEY_DURATION)) {
                        durationMs = fmt.getLong(MediaFormat.KEY_DURATION) / 1000L
                    }
                    break
                }
            }
        }
        runCatching { extractor.release() }

        MediaFileMetadata(
            durationMs = durationMs,
            bitrateKbps = bitrateKbps,
            sampleRateHz = sampleRateHz,
            channelCount = channels,
            codecLabel = codecLabel,
            hasVideo = hasVideo,
            videoWidth = width,
            videoHeight = height
        )
    }

    /**
     * Performs lossless A-B trimming:
     * - Prefers Rust-planned embedded `youtubedl-android:ffmpeg` when available (MP4/MKV/WEBM/FLAC/MP3/OPUS).
     * - Falls back to WAV PCM slicer or Android `MediaExtractor` + `MediaMuxer`.
     */
    suspend fun trimMedia(
        sourceFile: File,
        outputFile: File,
        startMs: Long,
        endMs: Long,
        totalMs: Long = 0L,
        ffmpegLocation: FfmpegBinaryLocation? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (!sourceFile.exists()) throw IllegalStateException(AppText.t("Không tìm thấy tệp gốc để cắt", "Source file to cut not found"))
            if (endMs <= startMs) throw IllegalArgumentException(AppText.t("Khoảng cắt A–B không hợp lệ", "Invalid A–B range"))
            outputFile.parentFile?.mkdirs()

            if (ffmpegLocation != null && !sourceFile.extension.equals("wav", ignoreCase = true)) {
                val args = FfmpegPlanBuilder.buildCutArgs(
                    inputPath = sourceFile.absolutePath,
                    outputPath = outputFile.absolutePath,
                    startMs = startMs,
                    endMs = endMs,
                    totalMs = totalMs
                ).getOrThrow()
                val ffmpegOk = runCatching { executeFfmpeg(ffmpegLocation, args, outputFile) }.isSuccess
                if (ffmpegOk) return@runCatching outputFile
            }

            if (sourceFile.extension.equals("wav", ignoreCase = true)) {
                trimWavLossless(sourceFile, outputFile, startMs, endMs)
            } else {
                trimViaMediaMuxer(sourceFile, outputFile, startMs, endMs)
            }
            outputFile
        }
    }

    /**
     * Muxes separate DASH video and audio streams into a single MP4/MKV container.
     * Uses Rust-planned FFmpeg args executed on embedded `youtubedl-android:ffmpeg`,
     * with an Android `MediaMuxer` fallback for MP4/M4A pairs.
     */
    suspend fun muxDashStreams(
        videoFile: File,
        audioFile: File,
        outputFile: File,
        ffmpegLocation: FfmpegBinaryLocation? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (!videoFile.exists() || !audioFile.exists()) {
                throw IllegalStateException(AppText.t("Thiếu tệp video hoặc âm thanh để ghép DASH", "Video or audio file missing for the DASH merge"))
            }
            outputFile.parentFile?.mkdirs()

            if (ffmpegLocation != null) {
                val args = FfmpegPlanBuilder.buildDashMuxArgs(
                    videoPath = videoFile.absolutePath,
                    audioPath = audioFile.absolutePath,
                    outputPath = outputFile.absolutePath
                ).getOrThrow()
                executeFfmpeg(ffmpegLocation, args, outputFile)
                return@runCatching outputFile
            }

            muxViaMediaMuxer(videoFile, audioFile, outputFile)
            outputFile
        }
    }

    /**
     * Exports a single edited segment with optional audio-only extraction and container rotation metadata.
     */
    suspend fun exportSegment(
        sourceFile: File,
        outputFile: File,
        startMs: Long,
        endMs: Long,
        totalMs: Long = 0L,
        audioOnly: Boolean = false,
        rotationDeg: Int = 0,
        ffmpegLocation: FfmpegBinaryLocation? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            if (!sourceFile.exists()) throw IllegalStateException(AppText.t("Không tìm thấy tệp gốc để xuất", "Source file to export not found"))
            if (endMs <= startMs) throw IllegalArgumentException(AppText.t("Khoảng xuất không hợp lệ", "Invalid export range"))
            outputFile.parentFile?.mkdirs()

            val isWavSource = sourceFile.extension.equals("wav", ignoreCase = true)
            val isWavTarget = outputFile.extension.equals("wav", ignoreCase = true)

            if (ffmpegLocation != null && !(isWavSource && isWavTarget)) {
                val primaryArgs = FfmpegPlanBuilder.buildEditorTrimArgs(
                    inputPath = sourceFile.absolutePath,
                    outputPath = outputFile.absolutePath,
                    startMs = startMs,
                    endMs = endMs,
                    totalMs = totalMs,
                    audioOnly = audioOnly,
                    rotationDeg = rotationDeg,
                    transcodeAudioToAac = false,
                    transcodeVideoToH264 = false
                ).getOrThrow()

                val primaryOk = runCatching { executeFfmpeg(ffmpegLocation, primaryArgs, outputFile) }.isSuccess
                if (primaryOk) return@runCatching outputFile

                if (audioOnly) {
                    runCatching { outputFile.delete() }
                    val aacArgs = FfmpegPlanBuilder.buildEditorTrimArgs(
                        inputPath = sourceFile.absolutePath,
                        outputPath = outputFile.absolutePath,
                        startMs = startMs,
                        endMs = endMs,
                        totalMs = totalMs,
                        audioOnly = true,
                        rotationDeg = rotationDeg,
                        transcodeAudioToAac = true,
                        transcodeVideoToH264 = false
                    ).getOrThrow()
                    val aacOk = runCatching { executeFfmpeg(ffmpegLocation, aacArgs, outputFile) }.isSuccess
                    if (aacOk) return@runCatching outputFile
                } else {
                    runCatching { outputFile.delete() }
                    val h264Args = FfmpegPlanBuilder.buildEditorTrimArgs(
                        inputPath = sourceFile.absolutePath,
                        outputPath = outputFile.absolutePath,
                        startMs = startMs,
                        endMs = endMs,
                        totalMs = totalMs,
                        audioOnly = false,
                        rotationDeg = rotationDeg,
                        transcodeAudioToAac = false,
                        transcodeVideoToH264 = true
                    ).getOrThrow()
                    val h264Ok = runCatching { executeFfmpeg(ffmpegLocation, h264Args, outputFile) }.isSuccess
                    if (h264Ok) return@runCatching outputFile
                }
            }

            if (isWavSource) {
                trimWavLossless(sourceFile, outputFile, startMs, endMs)
            } else {
                trimViaMediaMuxer(
                    sourceFile = sourceFile,
                    outputFile = outputFile,
                    startMs = startMs,
                    endMs = endMs,
                    audioOnly = audioOnly,
                    rotationDeg = rotationDeg
                )
            }
            outputFile
        }
    }

    /**
     * Merges one or more kept segment ranges `(startMs, endMs)` into a single output file.
     * Uses a 1-segment fast path delegating directly to [exportSegment].
     */
    suspend fun mergeSegments(
        sourceFile: File,
        outputFile: File,
        ranges: List<Pair<Long, Long>>,
        totalMs: Long = 0L,
        audioOnly: Boolean = false,
        rotationDeg: Int = 0,
        tempDir: File = outputFile.parentFile ?: sourceFile.parentFile ?: File("."),
        ffmpegLocation: FfmpegBinaryLocation? = null
    ): Result<File> = withContext(Dispatchers.IO) {
        if (ranges.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException(AppText.t("Danh sách đoạn xuất không được rỗng", "No clips to export")))
        }
        if (ranges.any { (s, e) -> e <= s }) {
            return@withContext Result.failure(IllegalArgumentException(AppText.t("Tồn tại đoạn có khoảng thời gian không hợp lệ", "A clip has an invalid time range")))
        }
        if (ranges.size == 1) {
            val (s, e) = ranges.first()
            return@withContext exportSegment(
                sourceFile = sourceFile,
                outputFile = outputFile,
                startMs = s,
                endMs = e,
                totalMs = totalMs,
                audioOnly = audioOnly,
                rotationDeg = rotationDeg,
                ffmpegLocation = ffmpegLocation
            )
        }

        runCatching {
            if (!sourceFile.exists()) throw IllegalStateException(AppText.t("Không tìm thấy tệp gốc để ghép", "Source file to merge not found"))
            outputFile.parentFile?.mkdirs()

            val isWavSource = sourceFile.extension.equals("wav", ignoreCase = true)
            val isWavTarget = outputFile.extension.equals("wav", ignoreCase = true)
            if (isWavSource && (ffmpegLocation == null || isWavTarget)) {
                mergeWavLossless(sourceFile, outputFile, ranges)
                return@runCatching outputFile
            }

            if (ffmpegLocation != null) {
                val scratch = File(tempDir, "ferro_merge_${System.nanoTime()}").apply { mkdirs() }
                try {
                    val segExt = if (audioOnly) "m4a" else "mp4"
                    val segFiles = ArrayList<File>(ranges.size)
                    for ((index, pair) in ranges.withIndex()) {
                        val (s, e) = pair
                        val segFile = File(scratch, "seg_%03d.%s".format(index, segExt))
                        exportSegment(
                            sourceFile = sourceFile,
                            outputFile = segFile,
                            startMs = s,
                            endMs = e,
                            totalMs = totalMs,
                            audioOnly = audioOnly,
                            rotationDeg = rotationDeg,
                            ffmpegLocation = ffmpegLocation
                        ).getOrThrow()
                        segFiles += segFile
                    }

                    val concatList = File(scratch, "concat_list.txt")
                    concatList.writeText(
                        segFiles.joinToString("\n") { f ->
                            val escaped = f.absolutePath.replace("'", "'\\''")
                            "file '$escaped'"
                        }
                    )

                    val copyArgs = FfmpegPlanBuilder.buildConcatArgs(
                        concatListPath = concatList.absolutePath,
                        outputPath = outputFile.absolutePath,
                        audioOnly = audioOnly,
                        rotationDeg = rotationDeg
                    ).getOrThrow()
                    val copyOk = runCatching { executeFfmpeg(ffmpegLocation, copyArgs, outputFile) }.isSuccess
                    if (copyOk) return@runCatching outputFile

                    runCatching { outputFile.delete() }
                    val transcodeArgs = FfmpegPlanBuilder.buildConcatArgs(
                        concatListPath = concatList.absolutePath,
                        outputPath = outputFile.absolutePath,
                        audioOnly = audioOnly,
                        rotationDeg = rotationDeg,
                        transcodeAudioToAac = audioOnly,
                        transcodeVideoToH264 = !audioOnly
                    ).getOrThrow()
                    val transcodeOk = runCatching { executeFfmpeg(ffmpegLocation, transcodeArgs, outputFile) }.isSuccess
                    if (transcodeOk) return@runCatching outputFile
                } finally {
                    runCatching { scratch.deleteRecursively() }
                }
            }

            if (isWavSource) {
                mergeWavLossless(sourceFile, outputFile, ranges)
            } else {
                mergeViaMediaMuxer(
                    sourceFile = sourceFile,
                    outputFile = outputFile,
                    ranges = ranges,
                    audioOnly = audioOnly,
                    rotationDeg = rotationDeg
                )
            }
            outputFile
        }
    }

    /**
     * Joins stretches of [source] into [out] without encoding anything again, or throws. Each starts at the key frame at
     * or before its start; the sound alone starts where asked.
     */
    suspend fun copyCuts(
        source: File,
        stretches: List<Pair<Long, Long>>,
        soundOnly: Boolean,
        out: File,
        ffmpeg: FfmpegBinaryLocation
    ): Unit = withContext(Dispatchers.IO) {
        val tracks = if (soundOnly) listOf("-map", "0:a:0") else listOf("-map", "0:v:0", "-map", "0:a:0?")
        // mp4 by name: under .m4a ffmpeg takes no Opus
        val ending = listOf("-c", "copy", "-avoid_negative_ts", "make_zero", "-movflags", "+faststart", "-f", "mp4")
        fun cut(stretch: Pair<Long, Long>, to: File) {
            // ffmpeg looks 130 ms before the time it is given, which from a key frame leads to the one before it
            val from = if (soundOnly) stretch.first else stretch.first + 150
            val length = (stretch.second - from).coerceAtLeast(1)
            executeFfmpeg(
                ffmpeg,
                listOf("-y", "-ss", seconds(from), "-i", source.absolutePath, "-t", seconds(length)) + tracks +
                    (if (soundOnly) listOf("-copypriorss", "0") else emptyList()) + ending + to.absolutePath,
                to
            )
        }
        if (stretches.size == 1) return@withContext cut(stretches.single(), out)
        val scratch = File(out.parentFile, "parts_${System.nanoTime()}").apply { mkdirs() }
        try {
            val parts = stretches.mapIndexed { i, stretch -> File(scratch, "$i.mp4").also { cut(stretch, it) } }
            val list = File(scratch, "list.txt").apply { writeText(parts.joinToString("\n") { "file '${it.absolutePath}'" }) }
            executeFfmpeg(
                ffmpeg,
                listOf("-y", "-f", "concat", "-safe", "0", "-i", list.absolutePath) + tracks + ending + out.absolutePath,
                out
            )
        } finally {
            scratch.deleteRecursively()
        }
    }

    /** Runs ffmpeg with [arguments], which make [out], or throws; leaves nothing of it when it fails or the caller is cancelled. */
    suspend fun encodeSound(arguments: List<String>, out: File, ffmpeg: FfmpegBinaryLocation, onSeconds: (Float) -> Unit = {}): Unit = withContext(Dispatchers.IO) {
        val running = java.util.concurrent.atomic.AtomicReference<Process?>()
        val watch = launch {
            try {
                awaitCancellation()
            } finally {
                running.get()?.destroy()
            }
        }
        try {
            val told = { line: String -> line.substringAfter("out_time_us=", "").toLongOrNull()?.let { onSeconds(it / 1e6f) }; Unit }
            executeFfmpeg(ffmpeg, listOf("-progress", "pipe:1", "-nostats") + arguments, out, told) {
                running.set(it)
                // cancelled before there was a process to stop
                if (!watch.isActive) it.destroy()
            }
        } catch (e: Throwable) {
            out.delete()
            throw e
        } finally {
            watch.cancel()
        }
    }

    private fun seconds(ms: Long): String = "%d.%03d".format(java.util.Locale.ROOT, ms / 1000, ms % 1000)

    private fun executeFfmpeg(
        ffmpegLocation: FfmpegBinaryLocation,
        args: List<String>,
        expectedOutput: File,
        onLine: (String) -> Unit = {},
        onStart: (Process) -> Unit = {}
    ) {
        val cmd = ArrayList<String>(args.size + 1).apply {
            add(ffmpegLocation.executable.absolutePath)
            addAll(args)
        }
        val pb = ProcessBuilder(cmd).redirectErrorStream(true)
        if (!ffmpegLocation.ldLibraryPath.isNullOrBlank()) {
            val env = pb.environment()
            val existing = env["LD_LIBRARY_PATH"]
            env["LD_LIBRARY_PATH"] = if (existing.isNullOrBlank()) {
                ffmpegLocation.ldLibraryPath
            } else {
                "${ffmpegLocation.ldLibraryPath}:$existing"
            }
        }
        val proc = pb.start()
        onStart(proc)
        val outputLog = proc.inputStream.bufferedReader().useLines { lines -> lines.onEach(onLine).fold("") { tail, line -> "$tail\n$line".takeLast(240) } }
        val exitCode = proc.waitFor()
        if (exitCode != 0 || !expectedOutput.exists() || expectedOutput.length() <= 0L) {
            throw IllegalStateException(AppText.t("FFmpeg kết thúc với mã $exitCode: $outputLog", "FFmpeg ended with code $exitCode: $outputLog"))
        }
    }

    private fun muxViaMediaMuxer(videoFile: File, audioFile: File, outputFile: File) {
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            val videoTrackIdx = (0 until videoExtractor.trackCount).firstOrNull {
                videoExtractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            } ?: throw IllegalStateException(AppText.t("Không tìm thấy track video trong luồng DASH", "No video track in the DASH stream"))
            val audioTrackIdx = (0 until audioExtractor.trackCount).firstOrNull {
                audioExtractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            } ?: throw IllegalStateException(AppText.t("Không tìm thấy track âm thanh trong luồng DASH", "No audio track in the DASH stream"))

            videoExtractor.selectTrack(videoTrackIdx)
            audioExtractor.selectTrack(audioTrackIdx)

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val dstVideoTrack = muxer.addTrack(videoExtractor.getTrackFormat(videoTrackIdx))
            val dstAudioTrack = muxer.addTrack(audioExtractor.getTrackFormat(audioTrackIdx))
            muxer.start()

            val buffer = ByteBuffer.allocate(512 * 1024)
            val info = MediaCodec.BufferInfo()
            copyExtractorTrack(videoExtractor, muxer, dstVideoTrack, buffer, info)
            copyExtractorTrack(audioExtractor, muxer, dstAudioTrack, buffer, info)
            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }

    private fun copyExtractorTrack(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        dstTrack: Int,
        buffer: ByteBuffer,
        info: MediaCodec.BufferInfo
    ) {
        while (true) {
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) break
            info.offset = 0
            info.size = size
            info.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
            info.flags = extractor.sampleFlags
            muxer.writeSampleData(dstTrack, buffer, info)
            extractor.advance()
        }
    }

    private fun trimWavLossless(sourceFile: File, outputFile: File, startMs: Long, endMs: Long) {
        val allBytes = FileInputStream(sourceFile).use { it.readBytes() }
        if (allBytes.size < 44) throw IllegalStateException(AppText.t("Tệp WAV không hợp lệ", "Invalid WAV file"))

        val parsed = java.io.ByteArrayInputStream(allBytes).use { parseWavHeader(it) }
        val channels: Int
        val sampleRate: Int
        val bitsPerSample: Int
        val audioFormat: Int
        val dataOffset: Int
        val dataLen: Int
        if (parsed != null && parsed.dataOffset in 44L..allBytes.size.toLong()) {
            audioFormat = parsed.audioFormat
            channels = parsed.channelCount
            sampleRate = parsed.sampleRateHz
            bitsPerSample = parsed.bitsPerSample
            dataOffset = parsed.dataOffset.toInt()
            dataLen = parsed.dataBytes.coerceAtMost((allBytes.size - dataOffset).toLong()).toInt()
        } else {
            val header = ByteBuffer.wrap(allBytes, 0, 44).order(ByteOrder.LITTLE_ENDIAN)
            audioFormat = header.getShort(20).toInt().coerceAtLeast(1)
            channels = header.getShort(22).toInt().coerceAtLeast(1)
            sampleRate = header.getInt(24).coerceAtLeast(8000)
            bitsPerSample = header.getShort(34).toInt().coerceAtLeast(8)
            dataOffset = 44
            dataLen = allBytes.size - 44
        }
        val blockAlign = (channels * (bitsPerSample / 8)).coerceAtLeast(1)
        val byteRate = sampleRate * blockAlign

        val startByte = ((((startMs.coerceAtLeast(0L) * byteRate) / 1000L).toInt()) / blockAlign) * blockAlign
        val endByte = ((((endMs.coerceAtLeast(0L) * byteRate) / 1000L).toInt()) / blockAlign) * blockAlign
        val safeStart = startByte.coerceIn(0, dataLen)
        val safeEnd = endByte.coerceIn(safeStart, dataLen)
        val sliceLen = (safeEnd - safeStart).coerceAtLeast(blockAlign).coerceAtMost(dataLen - safeStart)

        val outHeader = buildCanonicalWavHeader(audioFormat, channels, sampleRate, bitsPerSample, sliceLen)
        FileOutputStream(outputFile).use { fos ->
            fos.write(outHeader)
            fos.write(allBytes, dataOffset + safeStart, sliceLen)
        }
    }

    private fun mergeWavLossless(
        sourceFile: File,
        outputFile: File,
        ranges: List<Pair<Long, Long>>
    ) {
        val allBytes = FileInputStream(sourceFile).use { it.readBytes() }
        if (allBytes.size < 44) throw IllegalStateException(AppText.t("Tệp WAV không hợp lệ", "Invalid WAV file"))

        val parsed = java.io.ByteArrayInputStream(allBytes).use { parseWavHeader(it) }
        val channels: Int
        val sampleRate: Int
        val bitsPerSample: Int
        val audioFormat: Int
        val dataOffset: Int
        val dataLen: Int
        if (parsed != null && parsed.dataOffset in 44L..allBytes.size.toLong()) {
            audioFormat = parsed.audioFormat
            channels = parsed.channelCount
            sampleRate = parsed.sampleRateHz
            bitsPerSample = parsed.bitsPerSample
            dataOffset = parsed.dataOffset.toInt()
            dataLen = parsed.dataBytes.coerceAtMost((allBytes.size - dataOffset).toLong()).toInt()
        } else {
            val header = ByteBuffer.wrap(allBytes, 0, 44).order(ByteOrder.LITTLE_ENDIAN)
            audioFormat = header.getShort(20).toInt().coerceAtLeast(1)
            channels = header.getShort(22).toInt().coerceAtLeast(1)
            sampleRate = header.getInt(24).coerceAtLeast(8000)
            bitsPerSample = header.getShort(34).toInt().coerceAtLeast(8)
            dataOffset = 44
            dataLen = allBytes.size - 44
        }
        val blockAlign = (channels * (bitsPerSample / 8)).coerceAtLeast(1)
        val byteRate = sampleRate.toLong() * blockAlign.toLong()

        val slices = ArrayList<Pair<Int, Int>>(ranges.size)
        var totalSliceLen = 0
        for ((startMs, endMs) in ranges) {
            val startByte = ((((startMs.coerceAtLeast(0L) * byteRate) / 1000L) / blockAlign) * blockAlign).toInt()
            val endByte = ((((endMs.coerceAtLeast(0L) * byteRate) / 1000L) / blockAlign) * blockAlign).toInt()
            val safeStart = startByte.coerceIn(0, dataLen)
            val safeEnd = endByte.coerceIn(safeStart, dataLen)
            val sliceLen = (safeEnd - safeStart).coerceAtLeast(blockAlign).coerceAtMost(dataLen - safeStart)
            slices += safeStart to sliceLen
            totalSliceLen += sliceLen
        }

        val outHeader = buildCanonicalWavHeader(audioFormat, channels, sampleRate, bitsPerSample, totalSliceLen)
        FileOutputStream(outputFile).use { fos ->
            fos.write(outHeader)
            for ((safeStart, sliceLen) in slices) {
                fos.write(allBytes, dataOffset + safeStart, sliceLen)
            }
        }
    }

    private fun buildCanonicalWavHeader(
        audioFormat: Int,
        channels: Int,
        sampleRate: Int,
        bitsPerSample: Int,
        dataSize: Int
    ): ByteArray {
        val blockAlign = (channels * (bitsPerSample / 8)).coerceAtLeast(1)
        val byteRate = sampleRate * blockAlign
        return ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(36 + dataSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16)
            putShort(audioFormat.toShort())
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign.toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()
    }

    private fun trimViaMediaMuxer(
        sourceFile: File,
        outputFile: File,
        startMs: Long,
        endMs: Long,
        audioOnly: Boolean = false,
        rotationDeg: Int = 0
    ) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            val trackCount = extractor.trackCount
            if (trackCount <= 0) throw IllegalStateException(AppText.t("Không tìm thấy track media để cắt", "No media track to cut"))

            val normRot = FfmpegPlanBuilder.normalizeRotationDeg(rotationDeg)
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val trackIndexMap = mutableMapOf<Int, Int>()
            var videoSrcTrackIdx: Int? = null
            var maxBufferSize = 256 * 1024

            for (i in 0 until trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                val isAudio = mime.startsWith("audio/")
                val isVideo = mime.startsWith("video/")
                if ((audioOnly && isAudio) || (!audioOnly && (isAudio || isVideo))) {
                    if (isVideo) {
                        videoSrcTrackIdx = i
                        format.setInteger(MediaFormat.KEY_ROTATION, normRot)
                    }
                    extractor.selectTrack(i)
                    val dstTrack = muxer.addTrack(format)
                    trackIndexMap[i] = dstTrack
                    if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        maxBufferSize = maxOf(maxBufferSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                    }
                }
            }

            if (trackIndexMap.isEmpty()) {
                throw IllegalStateException(AppText.t("Định dạng không tương thích bộ cắt không nén lại", "This format cannot be cut without re-encoding"))
            }
            if (!audioOnly && videoSrcTrackIdx != null) {
                muxer.setOrientationHint(normRot)
            }

            val startUs = startMs.coerceAtLeast(0L) * 1000L
            val endUs = endMs.coerceAtLeast(0L) * 1000L
            muxer.start()
            extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

            val buffer = ByteBuffer.allocate(maxBufferSize)
            val bufferInfo = MediaCodec.BufferInfo()
            var anchorSyncUs: Long? = null

            while (true) {
                val sampleSize = extractor.readSampleData(buffer, 0)
                if (sampleSize < 0) break
                val sampleTimeUs = extractor.sampleTime
                if (sampleTimeUs > endUs + 200_000L) break

                val srcTrack = extractor.sampleTrackIndex
                val dstTrack = trackIndexMap[srcTrack]
                val flags = extractor.sampleFlags

                if (dstTrack != null) {
                    if (anchorSyncUs == null) {
                        if (videoSrcTrackIdx != null) {
                            if (srcTrack == videoSrcTrackIdx && (flags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                                anchorSyncUs = sampleTimeUs
                            } else {
                                extractor.advance()
                                continue
                            }
                        } else if (sampleTimeUs >= startUs) {
                            anchorSyncUs = sampleTimeUs
                        } else {
                            extractor.advance()
                            continue
                        }
                    }

                    val baseUs = anchorSyncUs!!
                    if (sampleTimeUs in baseUs..endUs) {
                        bufferInfo.offset = 0
                        bufferInfo.size = sampleSize
                        bufferInfo.presentationTimeUs = (sampleTimeUs - baseUs).coerceAtLeast(0L)
                        bufferInfo.flags = flags
                        muxer.writeSampleData(dstTrack, buffer, bufferInfo)
                    }
                }
                extractor.advance()
            }
            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun mergeViaMediaMuxer(
        sourceFile: File,
        outputFile: File,
        ranges: List<Pair<Long, Long>>,
        audioOnly: Boolean,
        rotationDeg: Int
    ) {
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        try {
            extractor.setDataSource(sourceFile.absolutePath)
            val trackCount = extractor.trackCount
            if (trackCount <= 0) throw IllegalStateException(AppText.t("Không tìm thấy track media để ghép", "No media track to merge"))

            val normRot = FfmpegPlanBuilder.normalizeRotationDeg(rotationDeg)
            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val trackIndexMap = mutableMapOf<Int, Int>()
            var videoSrcTrackIdx: Int? = null
            var maxBufferSize = 256 * 1024

            for (i in 0 until trackCount) {
                val format = extractor.getTrackFormat(i)
                val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
                val isAudio = mime.startsWith("audio/")
                val isVideo = mime.startsWith("video/")
                if ((audioOnly && isAudio) || (!audioOnly && (isAudio || isVideo))) {
                    if (isVideo) {
                        videoSrcTrackIdx = i
                        format.setInteger(MediaFormat.KEY_ROTATION, normRot)
                    }
                    extractor.selectTrack(i)
                    val dstTrack = muxer.addTrack(format)
                    trackIndexMap[i] = dstTrack
                    if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) {
                        maxBufferSize = maxOf(maxBufferSize, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE))
                    }
                }
            }

            if (trackIndexMap.isEmpty()) {
                throw IllegalStateException(AppText.t("Định dạng không tương thích bộ ghép không nén lại", "This format cannot be merged without re-encoding"))
            }
            if (!audioOnly && videoSrcTrackIdx != null) {
                muxer.setOrientationHint(normRot)
            }

            muxer.start()
            val buffer = ByteBuffer.allocate(maxBufferSize)
            val bufferInfo = MediaCodec.BufferInfo()
            var cumulativeOffsetUs = 0L

            for ((startMs, endMs) in ranges) {
                val startUs = startMs.coerceAtLeast(0L) * 1000L
                val endUs = endMs.coerceAtLeast(0L) * 1000L
                extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)

                var anchorSyncUs: Long? = null
                var maxSegPtsUs = cumulativeOffsetUs
                var wroteSegmentSamples = false

                while (true) {
                    val sampleSize = extractor.readSampleData(buffer, 0)
                    if (sampleSize < 0) break
                    val sampleTimeUs = extractor.sampleTime
                    if (sampleTimeUs > endUs + 200_000L) break

                    val srcTrack = extractor.sampleTrackIndex
                    val dstTrack = trackIndexMap[srcTrack]
                    val flags = extractor.sampleFlags

                    if (dstTrack != null) {
                        if (anchorSyncUs == null) {
                            if (videoSrcTrackIdx != null) {
                                if (srcTrack == videoSrcTrackIdx && (flags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
                                    anchorSyncUs = sampleTimeUs
                                } else {
                                    extractor.advance()
                                    continue
                                }
                            } else if (sampleTimeUs >= startUs) {
                                anchorSyncUs = sampleTimeUs
                            } else {
                                extractor.advance()
                                continue
                            }
                        }

                        val baseUs = anchorSyncUs!!
                        if (sampleTimeUs in baseUs..endUs) {
                            val pts = cumulativeOffsetUs + (sampleTimeUs - baseUs).coerceAtLeast(0L)
                            bufferInfo.offset = 0
                            bufferInfo.size = sampleSize
                            bufferInfo.presentationTimeUs = pts
                            bufferInfo.flags = flags
                            muxer.writeSampleData(dstTrack, buffer, bufferInfo)
                            if (pts > maxSegPtsUs) {
                                maxSegPtsUs = pts
                            }
                            wroteSegmentSamples = true
                        }
                    }
                    extractor.advance()
                }

                if (wroteSegmentSamples) {
                    cumulativeOffsetUs = maxSegPtsUs + 1_000L
                }
            }
            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    /**
     * Synthesizes a genuine playable 16-bit PCM WAV ambient chord file on-device when requested
     * by the user on an empty emulator so they can immediately test real PCM playback, waveform,
     * speed change, A-B looping, and lossless WAV cutting.
     */
    suspend fun generateDemoAudioWav(outputFile: File, durationSec: Int = 24): File = withContext(Dispatchers.IO) {
        val sampleRate = 44100
        val channels = 1
        val bitsPerSample = 16
        val totalSamples = sampleRate * durationSec
        val dataSize = totalSamples * channels * (bitsPerSample / 8)
        outputFile.parentFile?.mkdirs()

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataSize)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1) // PCM
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(sampleRate * channels * (bitsPerSample / 8))
            putShort((channels * (bitsPerSample / 8)).toShort())
            putShort(bitsPerSample.toShort())
            put("data".toByteArray())
            putInt(dataSize)
        }.array()

        val pcmBuffer = ByteBuffer.allocate(dataSize).order(ByteOrder.LITTLE_ENDIAN)
        val chords = arrayOf(
            doubleArrayOf(220.0, 261.63, 329.63), // Am
            doubleArrayOf(174.61, 220.0, 261.63), // F
            doubleArrayOf(196.0, 246.94, 293.66), // G
            doubleArrayOf(164.81, 246.94, 329.63) // Em
        )

        for (i in 0 until totalSamples) {
            val t = i.toDouble() / sampleRate
            val section = ((t / 6.0).toInt()) % chords.size
            val freqs = chords[section]
            val pulse = 0.55 + 0.45 * kotlin.math.sin(2.0 * Math.PI * 1.5 * t)
            var sum = 0.0
            for (f in freqs) {
                sum += kotlin.math.sin(2.0 * Math.PI * f * t)
            }
            val sampleVal = ((sum / freqs.size) * pulse * 0.65 * Short.MAX_VALUE).toInt()
                .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            pcmBuffer.putShort(sampleVal.toShort())
        }

        FileOutputStream(outputFile).use { fos ->
            fos.write(header)
            fos.write(pcmBuffer.array())
        }
        outputFile
    }
}
