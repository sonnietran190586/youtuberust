package com.example.core

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import com.example.data.model.FormatUtils
import com.example.data.model.MediaKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class UrlProbeInfo(
    val url: String,
    val title: String,
    val contentLength: Long,
    val acceptRanges: Boolean,
    val mimeType: String,
    val suggestedKind: MediaKind,
    val isHlsPlaylist: Boolean
)

data class DownloadChunkProgress(
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long
)

class NativeDownloadEngine(
    private val context: Context
) {
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .addNetworkInterceptor { chain ->
            // OkHttp sends the site's cookies along when it follows a redirect to another host
            val request = chain.request()
            val asked = chain.call().request().url
            val sameSite = request.url.host == asked.host && (request.url.isHttps || !asked.isHttps)
            chain.proceed(if (sameSite) request else request.newBuilder().removeHeader("Cookie").build())
        }
        .build()

    fun downloadsDir(): File {
        val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, "ferrodl")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    suspend fun probeUrl(
        url: String,
        headers: Map<String, String> = emptyMap()
    ): Result<UrlProbeInfo> = withContext(Dispatchers.IO) {
        runCatching {
            val trimmed = url.trim()
            if (RustNativeBridge.isRustLoaded) {
                val raw = runCatching {
                    val headersJson = YtDlpJsonCodec.mapToJson(headers)
                    RustNativeBridge.nativeProbeUrlWithHeaders(trimmed, headersJson)
                }.getOrNull()
                if (!raw.isNullOrBlank()) {
                    val obj = YtDlpJsonCodec.parseJsonObject(raw)
                    if (obj != null && obj["error"] == null) {
                        val contentLength = (obj["content_length"] as? Number)?.toLong() ?: -1L
                        val acceptRanges = obj["accept_ranges"] as? Boolean ?: false
                        val mimeType = (obj["content_type"] as? String) ?: "application/octet-stream"
                        val lowerUrl = trimmed.lowercase()
                        val isHls = lowerUrl.contains(".m3u8") || mimeType.contains("mpegurl", ignoreCase = true)
                        val suggestedKind = when {
                            mimeType.startsWith("audio/") || lowerUrl.endsWith(".mp3") || lowerUrl.endsWith(".m4a") ||
                                lowerUrl.endsWith(".wav") || lowerUrl.endsWith(".flac") || lowerUrl.endsWith(".ogg") -> MediaKind.AUDIO
                            else -> MediaKind.VIDEO
                        }
                        return@runCatching UrlProbeInfo(
                            url = trimmed,
                            title = FormatUtils.extractTitleFromUrl(trimmed),
                            contentLength = contentLength,
                            acceptRanges = acceptRanges,
                            mimeType = mimeType,
                            suggestedKind = suggestedKind,
                            isHlsPlaylist = isHls
                        )
                    }
                }
            }

            val headBuilder = Request.Builder()
                .url(trimmed)
                .head()
                .header("User-Agent", "YoutubeRust/0.1 (Android)")
            headers.forEach { (k, v) -> headBuilder.header(k, v) }
            val headReq = headBuilder.build()

            var contentLength = -1L
            var acceptRanges = false
            var mimeType = "application/octet-stream"

            client.newCall(headReq).execute().use { resp ->
                if (resp.isSuccessful) {
                    contentLength = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                    acceptRanges = resp.header("Accept-Ranges")?.equals("bytes", ignoreCase = true) == true
                    mimeType = resp.header("Content-Type")?.substringBefore(";")?.trim()
                        ?: "application/octet-stream"
                } else {
                    // Fallback range probe (bytes=0-0) for servers rejecting HEAD
                    val rangeBuilder = Request.Builder()
                        .url(trimmed)
                        .get()
                        .header("Range", "bytes=0-0")
                        .header("User-Agent", "YoutubeRust/0.1 (Android)")
                    headers.forEach { (k, v) -> rangeBuilder.header(k, v) }
                    client.newCall(rangeBuilder.build()).execute().use { rResp ->
                        val contentRange = rResp.header("Content-Range")
                        contentLength = contentRange?.substringAfterLast("/")?.toLongOrNull()
                            ?: rResp.header("Content-Length")?.toLongOrNull()
                            ?: -1L
                        acceptRanges = rResp.code == 206
                        mimeType = rResp.header("Content-Type")?.substringBefore(";")?.trim()
                            ?: mimeType
                    }
                }
            }

            val lowerUrl = trimmed.lowercase()
            val isHls = lowerUrl.contains(".m3u8") || mimeType.contains("mpegurl", ignoreCase = true)
            val suggestedKind = when {
                mimeType.startsWith("audio/") || lowerUrl.endsWith(".mp3") || lowerUrl.endsWith(".m4a") ||
                    lowerUrl.endsWith(".wav") || lowerUrl.endsWith(".flac") || lowerUrl.endsWith(".ogg") -> MediaKind.AUDIO
                else -> MediaKind.VIDEO
            }

            UrlProbeInfo(
                url = trimmed,
                title = FormatUtils.extractTitleFromUrl(trimmed),
                contentLength = contentLength,
                acceptRanges = acceptRanges,
                mimeType = mimeType,
                suggestedKind = suggestedKind,
                isHlsPlaylist = isHls
            )
        }
    }

    suspend fun downloadFile(
        url: String,
        outputFile: File,
        requestedThreads: Int,
        speedLimitKbps: Int,
        headers: Map<String, String> = emptyMap(),
        resume: Boolean = false,
        jobId: String = "job_${System.currentTimeMillis()}",
        onProgress: suspend (DownloadChunkProgress) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            outputFile.parentFile?.mkdirs()

            if (RustNativeBridge.isRustLoaded) {
                downloadViaRustJni(
                    jobId = jobId,
                    url = url,
                    outputFile = outputFile,
                    requestedThreads = requestedThreads,
                    speedLimitKbps = speedLimitKbps,
                    headers = headers,
                    resume = resume,
                    onProgress = onProgress
                )
                return@runCatching outputFile
            }

            val probe = probeUrl(url, headers).getOrNull()
            val totalBytes = probe?.contentLength ?: -1L
            val supportsRange = probe?.acceptRanges == true && totalBytes > 512 * 1024L
            val threads = if (supportsRange && !resume) requestedThreads.coerceIn(1, 8) else 1

            if (threads > 1 && totalBytes > 0L) {
                downloadSegmented(url, outputFile, totalBytes, threads, speedLimitKbps, headers, onProgress)
            } else {
                downloadSingleStream(
                    url = url,
                    outputFile = outputFile,
                    knownTotalBytes = totalBytes,
                    speedLimitKbps = speedLimitKbps,
                    headers = headers,
                    resume = resume && probe?.acceptRanges == true,
                    onProgress = onProgress
                )
            }
            outputFile
        }
    }

    private suspend fun downloadViaRustJni(
        jobId: String,
        url: String,
        outputFile: File,
        requestedThreads: Int,
        speedLimitKbps: Int,
        headers: Map<String, String>,
        resume: Boolean,
        onProgress: suspend (DownloadChunkProgress) -> Unit
    ) = coroutineScope {
        val headersJson = YtDlpJsonCodec.mapToJson(headers)
        val poller = launch(Dispatchers.IO) {
            while (isActive) {
                delay(250L)
                val snapJson = runCatching { RustNativeBridge.nativeDownloadSnapshot(jobId) }.getOrNull()
                if (!snapJson.isNullOrBlank() && snapJson != "{}") {
                    YtDlpJsonCodec.parseJsonObject(snapJson)?.let { obj ->
                        val dl = (obj["downloaded_bytes"] as? Number)?.toLong() ?: 0L
                        val total = (obj["total_bytes"] as? Number)?.toLong() ?: 0L
                        val speed = (obj["speed_bytes_per_sec"] as? Number)?.toLong() ?: 0L
                        if (dl > 0L || total > 0L) {
                            onProgress(DownloadChunkProgress(dl, total.coerceAtLeast(dl), speed))
                        }
                    }
                }
            }
        }

        val cancelHook = coroutineContext.job.invokeOnCompletion { cause ->
            if (cause is CancellationException) {
                runCatching { RustNativeBridge.nativePauseDownload(jobId) }
            }
        }

        try {
            val resultJson = RustNativeBridge.nativeDownloadSegmented(
                id = jobId,
                url = url,
                outputPath = outputFile.absolutePath,
                threads = requestedThreads.coerceIn(1, 8),
                speedLimitKbps = speedLimitKbps.coerceAtLeast(0).toLong(),
                headersJson = headersJson,
                resume = resume
            )
            val obj = YtDlpJsonCodec.parseJsonObject(resultJson)
                ?: throw IllegalStateException(AppText.t("Phản hồi JSON không hợp lệ từ lõi Rust", "Invalid JSON from the Rust core"))
            val errVal = obj["error"]?.toString()
            if (!errVal.isNullOrBlank()) {
                if (errVal.contains("Paused by user", ignoreCase = true)) {
                    throw CancellationException(errVal)
                }
                throw IllegalStateException(errVal)
            }
            val finalBytes = (obj["downloaded_bytes"] as? Number)?.toLong() ?: outputFile.length()
            val totalBytes = ((obj["total_bytes"] as? Number)?.toLong() ?: finalBytes).coerceAtLeast(finalBytes)
            val speed = (obj["speed_bytes_per_sec"] as? Number)?.toLong() ?: 0L
            onProgress(DownloadChunkProgress(finalBytes, totalBytes, speed))
        } catch (ce: CancellationException) {
            runCatching { RustNativeBridge.nativePauseDownload(jobId) }
            throw ce
        } finally {
            cancelHook.dispose()
            poller.cancel()
        }
    }

    private suspend fun downloadSegmented(
        url: String,
        outputFile: File,
        totalBytes: Long,
        threads: Int,
        speedLimitKbps: Int,
        headers: Map<String, String>,
        onProgress: suspend (DownloadChunkProgress) -> Unit
    ) = coroutineScope {
        RandomAccessFile(outputFile, "rw").use { it.setLength(totalBytes) }

        val downloadedCounter = AtomicLong(0L)
        val startTime = System.currentTimeMillis()
        val chunkSize = totalBytes / threads
        val perThreadLimitBps = if (speedLimitKbps > 0) (speedLimitKbps * 1024L) / threads else 0L

        val reporter = async(Dispatchers.IO) {
            while (isActive) {
                val dl = downloadedCounter.get()
                val elapsedSec = ((System.currentTimeMillis() - startTime).coerceAtLeast(250L)) / 1000.0
                val speed = (dl / elapsedSec).toLong()
                onProgress(DownloadChunkProgress(dl, totalBytes, speed))
                delay(280L)
            }
        }

        try {
            val workers = (0 until threads).map { index ->
                val rangeStart = index * chunkSize
                val rangeEnd = if (index == threads - 1) totalBytes - 1 else (index + 1) * chunkSize - 1
                async(Dispatchers.IO) {
                    val reqBuilder = Request.Builder()
                        .url(url)
                        .header("Range", "bytes=$rangeStart-$rangeEnd")
                        .header("User-Agent", "YoutubeRust/0.1 (Android)")
                    headers.forEach { (k, v) -> reqBuilder.header(k, v) }

                    client.newCall(reqBuilder.build()).execute().use { resp ->
                        if (resp.code != 206) {
                            throw IllegalStateException(AppText.t("HTTP ${resp.code} khi tải phân đoạn #${index + 1} (yêu cầu 206)", "HTTP ${resp.code} on part #${index + 1} (206 expected)"))
                        }
                        val body = resp.body ?: throw IllegalStateException(AppText.t("Phản hồi rỗng từ máy chủ", "Empty response from the server"))
                        val buffer = ByteArray(16 * 1024)
                        var windowStart = System.currentTimeMillis()
                        var windowBytes = 0L

                        RandomAccessFile(outputFile, "rw").use { raf ->
                            raf.seek(rangeStart)
                            body.byteStream().use { input ->
                                while (isActive) {
                                    val read = input.read(buffer)
                                    if (read == -1) break
                                    raf.write(buffer, 0, read)
                                    downloadedCounter.addAndGet(read.toLong())
                                    windowBytes += read
                                    if (perThreadLimitBps > 0L && windowBytes >= perThreadLimitBps) {
                                        val elapsed = System.currentTimeMillis() - windowStart
                                        if (elapsed < 1000L) delay(1000L - elapsed)
                                        windowStart = System.currentTimeMillis()
                                        windowBytes = 0L
                                    }
                                }
                            }
                        }
                    }
                }
            }
            workers.awaitAll()
            val finalBytes = downloadedCounter.get().coerceAtLeast(totalBytes)
            val elapsedSec = ((System.currentTimeMillis() - startTime).coerceAtLeast(250L)) / 1000.0
            onProgress(DownloadChunkProgress(finalBytes, finalBytes, (finalBytes / elapsedSec).toLong()))
        } finally {
            reporter.cancel()
        }
    }

    private suspend fun downloadSingleStream(
        url: String,
        outputFile: File,
        knownTotalBytes: Long,
        speedLimitKbps: Int,
        headers: Map<String, String>,
        resume: Boolean,
        onProgress: suspend (DownloadChunkProgress) -> Unit
    ) = coroutineScope {
        val existingLen = if (resume && outputFile.exists()) outputFile.length() else 0L
        if (resume && knownTotalBytes > 0L && existingLen == knownTotalBytes) {
            onProgress(DownloadChunkProgress(knownTotalBytes, knownTotalBytes, 0L))
            return@coroutineScope
        }
        val useRangeResume = resume && existingLen > 0L && (knownTotalBytes <= 0L || existingLen < knownTotalBytes)

        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "YoutubeRust/0.1 (Android)")
        headers.forEach { (k, v) -> reqBuilder.header(k, v) }
        if (useRangeResume) {
            reqBuilder.header("Range", "bytes=$existingLen-")
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            val resumedOk = useRangeResume && resp.code == 206
            if (!resumedOk && !resp.isSuccessful) {
                throw IllegalStateException(AppText.t("Máy chủ trả về lỗi HTTP ${resp.code}", "The server returned HTTP ${resp.code}"))
            }
            val body = resp.body ?: throw IllegalStateException(AppText.t("Không có dữ liệu tải xuống", "Nothing to download"))
            val totalBytes = if (knownTotalBytes > 0L) {
                knownTotalBytes
            } else if (resumedOk && body.contentLength() > 0L) {
                existingLen + body.contentLength()
            } else {
                body.contentLength()
            }
            val startTime = System.currentTimeMillis()
            val baselineBytes = if (resumedOk) existingLen else 0L
            var downloaded = baselineBytes
            var lastEmit = 0L
            var windowStart = System.currentTimeMillis()
            var windowBytes = 0L
            val limitBps = if (speedLimitKbps > 0) speedLimitKbps * 1024L else 0L
            val buffer = ByteArray(16 * 1024)

            FileOutputStream(outputFile, resumedOk).use { out ->
                body.byteStream().use { input ->
                    while (isActive) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        out.write(buffer, 0, read)
                        downloaded += read
                        windowBytes += read

                        val now = System.currentTimeMillis()
                        if (now - lastEmit >= 260L) {
                            val elapsedSec = ((now - startTime).coerceAtLeast(250L)) / 1000.0
                            val sessionBytes = (downloaded - baselineBytes).coerceAtLeast(0L)
                            onProgress(
                                DownloadChunkProgress(
                                    downloadedBytes = downloaded,
                                    totalBytes = totalBytes.coerceAtLeast(downloaded),
                                    speedBytesPerSec = (sessionBytes / elapsedSec).toLong()
                                )
                            )
                            lastEmit = now
                        }

                        if (limitBps > 0L && windowBytes >= limitBps) {
                            val elapsed = System.currentTimeMillis() - windowStart
                            if (elapsed < 1000L) delay(1000L - elapsed)
                            windowStart = System.currentTimeMillis()
                            windowBytes = 0L
                        }
                    }
                }
            }

            val elapsedSec = ((System.currentTimeMillis() - startTime).coerceAtLeast(250L)) / 1000.0
            val sessionBytes = (downloaded - baselineBytes).coerceAtLeast(0L)
            onProgress(
                DownloadChunkProgress(
                    downloadedBytes = downloaded,
                    totalBytes = totalBytes.coerceAtLeast(downloaded),
                    speedBytesPerSec = (sessionBytes / elapsedSec).toLong()
                )
            )
        }
    }

    /**
     * Moves a finished file to the phone's Download/FerroDL folder, where other apps see it.
     * It stays where it is when Android refuses, and on Android 10 and older, which need an extra permission.
     */
    suspend fun publish(file: File, name: String = file.name): File = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return@withContext file
        val folder = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "YoutubeRust")
        val moved = FinishedFiles.moveInto(folder, file, name)
        if (moved != file) {
            // Wait until Android's media library knows the file, so it can be shared at once
            withTimeoutOrNull(5_000L) {
                suspendCancellableCoroutine { done ->
                    MediaScannerConnection.scanFile(context, arrayOf(moved.absolutePath), null) { _, _ -> if (done.isActive) done.resume(Unit) }
                }
            }
        }
        moved
    }
}
