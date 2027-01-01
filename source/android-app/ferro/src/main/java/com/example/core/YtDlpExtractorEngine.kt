package com.example.core

import android.content.Context
import android.os.SystemClock
import com.example.data.local.StreamQuality
import com.example.data.model.MediaKind
import com.example.data.model.StreamSource
import com.example.data.model.StreamSourceClassifier
import com.example.data.model.YtDlpChannel
import com.example.data.local.SettingsStore
import kotlinx.coroutines.flow.first
import com.squareup.moshi.Moshi
import com.squareup.moshi.Types
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URLDecoder
import java.util.concurrent.ConcurrentHashMap

data class ParsedYtDlpChapter(
    val title: String,
    val startMs: Long,
    val endMs: Long
)

data class ParsedYtDlpFormat(
    val formatId: String,
    val ext: String,
    val url: String,
    val vcodec: String,
    val acodec: String,
    val hasVideo: Boolean,
    val hasAudio: Boolean,
    val width: Int?,
    val height: Int?,
    val fps: Double?,
    val tbr: Double?,
    val filesize: Long?,
    val formatNote: String,
    val protocol: String,
    val httpHeaders: Map<String, String>
) {
    val displayLabel: String
        get() {
            val quality = when {
                height != null && height > 0 -> "${height}p"
                formatNote.isNotBlank() -> formatNote
                tbr != null && tbr > 0.0 -> "${tbr.toInt()}kbps"
                else -> formatId
            }
            val streamType = when {
                hasVideo && hasAudio -> "Video+Audio"
                hasVideo -> "Video"
                hasAudio -> "Audio"
                else -> "Stream"
            }
            return "$quality • ${ext.uppercase()} ($streamType)"
        }
}

data class ParsedYtDlpMedia(
    val id: String,
    val title: String,
    val author: String,
    val durationMs: Long,
    val thumbnailUrl: String,
    val streamUrl: String,
    val webpageUrl: String,
    val ext: String,
    val httpHeaders: Map<String, String>,
    val formats: List<ParsedYtDlpFormat>,
    val requestedFormats: List<ParsedYtDlpFormat>,
    val isDash: Boolean,
    val chapters: List<ParsedYtDlpChapter>
) {
    val dashVideoFormat: ParsedYtDlpFormat?
        get() = requestedFormats.firstOrNull { it.hasVideo && !it.hasAudio }

    val dashAudioFormat: ParsedYtDlpFormat?
        get() = requestedFormats.firstOrNull { it.hasAudio && !it.hasVideo }
}

data class FfmpegBinaryLocation(
    val executable: File,
    val ldLibraryPath: String?
)

/**
 * Seam for parsing `yt-dlp --dump-json` / NDJSON output:
 * delegates to `rust_core` (`nativeParseYtDlpJson`) when JNI is loaded,
 * with a deterministic pure-Kotlin fallback for JVM unit tests.
 */
object YtDlpJsonCodec {

    private val moshi: Moshi = Moshi.Builder().build()
    private val mapAdapter = moshi.adapter<Map<String, Any?>>(
        Types.newParameterizedType(Map::class.java, String::class.java, Any::class.java)
    )
    private val listAdapter = moshi.adapter<List<Any?>>(
        Types.newParameterizedType(List::class.java, Any::class.java)
    )
    private val stringMapAdapter = moshi.adapter<Map<String, String>>(
        Types.newParameterizedType(Map::class.java, String::class.java, String::class.java)
    )

    fun parseRawOutput(rawJson: String): Result<List<ParsedYtDlpMedia>> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("Empty yt-dlp output"))
        }

        if (RustNativeBridge.isRustLoaded) {
            val rustOut = runCatching { RustNativeBridge.nativeParseYtDlpJson(trimmed) }.getOrNull()
            if (!rustOut.isNullOrBlank()) {
                val decoded = decodeRustParsedArray(rustOut)
                if (decoded.isSuccess) return decoded
            }
        }

        return parseRawOutputKotlin(trimmed)
    }

    @Suppress("UNCHECKED_CAST")
    internal fun decodeRustParsedArray(rustJson: String): Result<List<ParsedYtDlpMedia>> = runCatching {
        val trimmed = rustJson.trim()
        if (trimmed.startsWith("{")) {
            val obj = mapAdapter.fromJson(trimmed)
            val err = obj?.get("error")?.toString()
            if (!err.isNullOrBlank()) {
                throw IllegalStateException(err)
            }
        }
        val array = listAdapter.fromJson(trimmed) ?: emptyList()
        array.mapNotNull { elem ->
            val obj = elem as? Map<String, Any?> ?: return@mapNotNull null
            ParsedYtDlpMedia(
                id = obj.str("id", "unknown"),
                title = obj.str("title", "Untitled Media"),
                author = obj.str("author", "Unknown"),
                durationMs = obj.longVal("duration_ms", 0L),
                thumbnailUrl = obj.str("thumbnail_url", ""),
                streamUrl = obj.str("stream_url", ""),
                webpageUrl = obj.str("webpage_url", ""),
                ext = obj.str("ext", "mp4"),
                httpHeaders = anyToStringMap(obj["http_headers"]),
                formats = decodeFormatList(obj["formats"] as? List<*>),
                requestedFormats = decodeFormatList(obj["requested_formats"] as? List<*>),
                isDash = obj["is_dash"] as? Boolean ?: false,
                chapters = decodeChapterList(obj["chapters"] as? List<*>)
            )
        }
    }

    internal fun parseRawOutputKotlin(rawJson: String): Result<List<ParsedYtDlpMedia>> = runCatching {
        val results = mutableListOf<ParsedYtDlpMedia>()
        val singleObj = runCatching { mapAdapter.fromJson(rawJson) }.getOrNull()
        if (singleObj != null) {
            collectRawEntry(singleObj, results)
        } else {
            rawJson.lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("{") }
                .forEach { line ->
                    runCatching { mapAdapter.fromJson(line) }.getOrNull()?.let { obj ->
                        collectRawEntry(obj, results)
                    }
                }
        }
        if (results.isEmpty()) {
            throw IllegalArgumentException("Failed to parse yt-dlp JSON or NDJSON payload")
        }
        results
    }

    @Suppress("UNCHECKED_CAST")
    private fun collectRawEntry(node: Map<String, Any?>, out: MutableList<ParsedYtDlpMedia>) {
        val entries = node["entries"] as? List<*>
        if (entries != null) {
            for (child in entries) {
                (child as? Map<String, Any?>)?.let { collectRawEntry(it, out) }
            }
            return
        }

        val itemHeaders = anyToStringMap(node["http_headers"])
        val requested = decodeRawFormatList(node["requested_formats"] as? List<*>, itemHeaders)
        val formats = decodeRawFormatList(node["formats"] as? List<*>, itemHeaders)
        val hasSepVideo = requested.any { it.hasVideo && !it.hasAudio }
        val hasSepAudio = requested.any { it.hasAudio && !it.hasVideo }
        val isDash = requested.size >= 2 && hasSepVideo && hasSepAudio

        val streamUrl = node.str("url", "").takeIf { it.isNotBlank() }
            ?: requested.firstOrNull()?.url
            ?: formats.lastOrNull()?.url
            ?: ""

        val effectiveHeaders = itemHeaders.ifEmpty {
            requested.firstOrNull()?.httpHeaders
                ?: formats.lastOrNull()?.httpHeaders
                ?: emptyMap()
        }

        val chaptersRaw = node["chapters"] as? List<*>
        val chapters = chaptersRaw?.mapNotNull { elem ->
            val c = elem as? Map<String, Any?> ?: return@mapNotNull null
            ParsedYtDlpChapter(
                title = c.str("title", "Chapter"),
                startMs = ((c.doubleVal("start_time") ?: 0.0).coerceAtLeast(0.0) * 1000.0).toLong(),
                endMs = ((c.doubleVal("end_time") ?: 0.0).coerceAtLeast(0.0) * 1000.0).toLong()
            )
        } ?: emptyList()

        out += ParsedYtDlpMedia(
            id = node.str("id", "unknown"),
            title = node.str("title", "Untitled Media"),
            author = node.str("uploader", "").ifBlank { node.str("channel", "Unknown") },
            durationMs = ((node.doubleVal("duration") ?: 0.0).coerceAtLeast(0.0) * 1000.0).toLong(),
            thumbnailUrl = node.str("thumbnail", ""),
            streamUrl = streamUrl,
            webpageUrl = node.str("webpage_url", ""),
            ext = node.str("ext", "mp4"),
            httpHeaders = effectiveHeaders,
            formats = formats,
            requestedFormats = requested,
            isDash = isDash,
            chapters = chapters
        )
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeFormatList(arr: List<*>?): List<ParsedYtDlpFormat> {
        if (arr == null) return emptyList()
        return arr.mapNotNull { elem ->
            val obj = elem as? Map<String, Any?> ?: return@mapNotNull null
            ParsedYtDlpFormat(
                formatId = obj.str("format_id", "default"),
                ext = obj.str("ext", "mp4"),
                url = obj.str("url", ""),
                vcodec = obj.str("vcodec", "none"),
                acodec = obj.str("acodec", "none"),
                hasVideo = obj["has_video"] as? Boolean ?: false,
                hasAudio = obj["has_audio"] as? Boolean ?: false,
                width = obj.intVal("width"),
                height = obj.intVal("height"),
                fps = obj.doubleVal("fps"),
                tbr = obj.doubleVal("tbr"),
                filesize = obj.longOrNull("filesize"),
                formatNote = obj.str("format_note", ""),
                protocol = obj.str("protocol", "https"),
                httpHeaders = anyToStringMap(obj["http_headers"])
            )
        }
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeRawFormatList(
        arr: List<*>?,
        fallbackHeaders: Map<String, String>
    ): List<ParsedYtDlpFormat> {
        if (arr == null) return emptyList()
        val list = mutableListOf<ParsedYtDlpFormat>()
        for (elem in arr) {
            val obj = elem as? Map<String, Any?> ?: continue
            val url = obj.str("url", "")
            if (url.isBlank()) continue
            val vcodec = obj.str("vcodec", "none")
            val acodec = obj.str("acodec", "none")
            val hasVideo = vcodec.isNotBlank() && !vcodec.equals("none", ignoreCase = true)
            val hasAudio = acodec.isNotBlank() && !acodec.equals("none", ignoreCase = true)
            val headers = anyToStringMap(obj["http_headers"]).ifEmpty { fallbackHeaders }
            val filesize = obj.longOrNull("filesize") ?: obj.longOrNull("filesize_approx")
            list += ParsedYtDlpFormat(
                formatId = obj.str("format_id", "default"),
                ext = obj.str("ext", "mp4"),
                url = url,
                vcodec = vcodec,
                acodec = acodec,
                hasVideo = hasVideo,
                hasAudio = hasAudio,
                width = obj.intVal("width"),
                height = obj.intVal("height"),
                fps = obj.doubleVal("fps"),
                tbr = obj.doubleVal("tbr"),
                filesize = filesize,
                formatNote = obj.str("format_note", ""),
                protocol = obj.str("protocol", "https"),
                httpHeaders = headers
            )
        }
        return list
    }

    @Suppress("UNCHECKED_CAST")
    private fun decodeChapterList(arr: List<*>?): List<ParsedYtDlpChapter> {
        if (arr == null) return emptyList()
        return arr.mapNotNull { elem ->
            val obj = elem as? Map<String, Any?> ?: return@mapNotNull null
            ParsedYtDlpChapter(
                title = obj.str("title", "Chapter"),
                startMs = obj.longVal("start_ms", 0L),
                endMs = obj.longVal("end_ms", 0L)
            )
        }
    }

    fun mapToJson(headers: Map<String, String>): String {
        if (headers.isEmpty()) return "{}"
        return stringMapAdapter.toJson(headers)
    }

    fun parseJsonObject(raw: String): Map<String, Any?>? = runCatching {
        mapAdapter.fromJson(raw)
    }.getOrNull()

    fun parseStringList(raw: String): List<String>? = runCatching {
        val list = listAdapter.fromJson(raw) ?: return@runCatching null
        list.map { it?.toString().orEmpty() }
    }.getOrNull()

    private fun anyToStringMap(raw: Any?): Map<String, String> {
        val m = raw as? Map<*, *> ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for ((k, v) in m) {
            if (k != null && v != null) {
                out[k.toString()] = v.toString()
            }
        }
        return out
    }

    private fun Map<String, Any?>.str(key: String, default: String): String =
        (this[key] as? String) ?: default

    private fun Map<String, Any?>.doubleVal(key: String): Double? =
        (this[key] as? Number)?.toDouble()

    private fun Map<String, Any?>.intVal(key: String): Int? =
        (this[key] as? Number)?.toInt()

    private fun Map<String, Any?>.longOrNull(key: String): Long? =
        (this[key] as? Number)?.toLong()

    private fun Map<String, Any?>.longVal(key: String, default: Long): Long =
        (this[key] as? Number)?.toLong() ?: default
}

/**
 * Embedded `youtubedl-android` (`library` + `ffmpeg`) extractor seam.
 * Keeps `yt-dlp` strictly as the extractor layer tracked via GitHub Releases,
 * while handing JSON parsing to `rust_core` and downloading to Tokio.
 */
class YtDlpExtractorEngine(private val context: Context) {

    private val appContext = context.applicationContext

    suspend fun ensureInitialized(): Result<Unit> = withContext(Dispatchers.IO) {
        initMutex.withLock {
            if (isInitialized) return@withLock Result.success(Unit)
            runCatching {
                YoutubeDL.getInstance().init(appContext)
                runCatching { FFmpeg.getInstance().init(appContext) }
                isInitialized = true
            }
        }
    }

    suspend fun extractMedia(
        url: String,
        mediaKind: MediaKind = MediaKind.VIDEO,
        formatSelector: String? = null,
        forStreaming: Boolean = false
    ): Result<List<ParsedYtDlpMedia>> = withContext(Dispatchers.IO) {
        ensureInitialized().onFailure { return@withContext Result.failure(it) }
        ensureFresh()
        val cleanUrl = url.trim()
        // yt-dlp would read it as one of its options
        if (cleanUrl.startsWith("-")) return@withContext Result.failure(IllegalArgumentException(AppText.t("Liên kết không hợp lệ", "Invalid link")))
        val isYouTube = StreamSourceClassifier.classify(cleanUrl) == StreamSource.YOUTUBE
        val explicitFmt = formatSelector?.trim()?.takeIf { it.isNotEmpty() }
        val quickJsFile = appContext.applicationInfo.nativeLibraryDir
            ?.let { File(it, "libqjs.so") }
            ?.takeIf { it.exists() }
        val quickJsArgs = if (quickJsFile != null) {
            listOf("--js-runtimes" to "quickjs:${quickJsFile.absolutePath}")
        } else {
            emptyList()
        }

        // Build attempt sequence matching upstream YTDLnis (`YTDLPUtil.kt`):
        // - Always use yt-dlp's default YouTube client selection (no hardcoded player_client override).
        // - Streaming: prefer `-S res:720,+proto:m3u8` then muxed `-f b -S res:720,proto:https`.
        // - Download: prefer non-m3u8 HTTP video+audio so Tokio never saves HLS playlists as .mp4.
        // - Fast default pass first (no QuickJS), with QuickJS fallback only when needed.
        val attempts = buildExtractionAttempts(
            isYouTube = isYouTube,
            mediaKind = mediaKind,
            explicitFormatSelector = explicitFmt,
            forStreaming = forStreaming
        )

        // Visiting as nobody is tried first: a site may limit an account that is used more than needed
        val account = SiteAccount.forLink(cleanUrl)?.also { SiteAccounts.init(appContext) }
        val signedIn = account != null && SiteAccounts.isSignedIn(account)
        // YouTube is looked up at every video opened: one that needs the owner must not turn the next ones into theirs
        val asOwner = signedIn && account != SiteAccount.YOUTUBE && refusesVisitors(account!!)
        var result = extractAs(account.takeIf { asOwner }, cleanUrl, isYouTube, forStreaming, attempts, quickJsArgs)
        if (signedIn && !asOwner && SiteCookies.asksForSignIn(result.exceptionOrNull()?.message)) {
            StreamLog.add("${account!!.label} asks for a sign-in, trying again with the account")
            result = extractAs(account, cleanUrl, isYouTube, forStreaming, attempts, quickJsArgs)
            if (result.isSuccess) visitorsRefusedAt[account] = SystemClock.elapsedRealtime()
        }
        val error = result.exceptionOrNull()
        if (account == null || !SiteCookies.asksForSignIn(error?.message)) return@withContext result
        Result.failure(
            IllegalStateException(
                if (signedIn) AppText.t(
                    "${account.label} vẫn từ chối dù đã đăng nhập. Thử lại sau, hoặc đăng nhập lại trong Cài đặt, mục Tài khoản",
                    "${account.label} still refuses although you are signed in. Try later, or sign in again under Accounts in Settings"
                ) else AppText.t(
                    "${account.label} yêu cầu đăng nhập để xem video này. Vào Cài đặt, mục Tài khoản để đăng nhập",
                    "${account.label} asks you to sign in to watch this. Sign in under Accounts in Settings"
                ),
                error
            )
        )
    }

    private fun refusesVisitors(account: SiteAccount): Boolean =
        visitorsRefusedAt[account]?.let { SystemClock.elapsedRealtime() - it < VISITOR_RETRY_MS } == true

    /** With [account], yt-dlp reads the page as the signed-in owner. */
    private fun extractAs(
        account: SiteAccount?,
        cleanUrl: String,
        isYouTube: Boolean,
        forStreaming: Boolean,
        attempts: List<ExtractAttempt>,
        quickJsArgs: List<Pair<String, String>>
    ): Result<List<ParsedYtDlpMedia>> {
        if (account == null) return extractWith(emptyList(), cleanUrl, isYouTube, forStreaming, attempts, quickJsArgs)
        return SiteAccounts.withCookies(account) { file ->
            extractWith(listOf("--cookies" to file.absolutePath), cleanUrl, isYouTube, forStreaming, attempts, quickJsArgs)
        } ?: extractWith(emptyList(), cleanUrl, isYouTube, forStreaming, attempts, quickJsArgs)
    }

    private fun extractWith(
        accountArgs: List<Pair<String, String>>,
        cleanUrl: String,
        isYouTube: Boolean,
        forStreaming: Boolean,
        attempts: List<ExtractAttempt>,
        quickJsArgs: List<Pair<String, String>>
    ): Result<List<ParsedYtDlpMedia>> {
        val siteArgs = accountArgs +
            if (SiteAccount.forLink(cleanUrl) == SiteAccount.THREADS) listOf("--plugin-dirs" to ThreadsPlugin.dir(appContext)) else emptyList()
        var lastError: Throwable? = null
        // A signed-in YouTube page needs the JavaScript runtime, so the tries without it would only be wasted requests
        val fastAttempts = if (accountArgs.isNotEmpty() && isYouTube && quickJsArgs.isNotEmpty()) emptyList() else attempts
        for (attempt in fastAttempts) {
            val res = executeExtractRequest(
                url = cleanUrl,
                formatSelector = attempt.formatSelector,
                sortSpec = attempt.sortSpec,
                extraArgs = siteArgs
            )
            val usable = res.getOrNull()?.takeIf { hasUsableHttpStream(it, forStreaming) }
            // YouTube hands out links it then refuses when yt-dlp ran without a JavaScript runtime
            if (usable != null && isYouTube && quickJsArgs.isNotEmpty() && isRefused(usable.first())) {
                StreamLog.add("link refused (403) without QuickJS, format=${usable.first().dashVideoFormat?.formatId}, retrying with it")
                break
            }
            if (usable != null) return Result.success(usable)
            if (res.isFailure) {
                lastError = res.exceptionOrNull()
                // Another format gets the same answer
                if (SiteCookies.asksForSignIn(lastError?.message)) break
            } else if (lastError == null) {
                lastError = IllegalStateException("yt-dlp did not return a usable HTTP stream format")
            }
        }

        if (quickJsArgs.isNotEmpty()) {
            for (attempt in attempts) {
                val res = executeExtractRequest(
                    url = cleanUrl,
                    formatSelector = attempt.formatSelector,
                    sortSpec = attempt.sortSpec,
                    extraArgs = siteArgs + quickJsArgs
                )
                val usable = res.getOrNull()?.takeIf { hasUsableHttpStream(it, forStreaming) }
                if (usable != null) return Result.success(usable)
                if (res.isFailure) {
                    lastError = res.exceptionOrNull()
                    if (SiteCookies.asksForSignIn(lastError?.message)) break
                }
            }
        }

        return Result.failure(lastError ?: IllegalStateException("yt-dlp extraction failed for $cleanUrl"))
    }

    /** Asks as the player does and reads nothing. Only a clear refusal counts; a slow or failed network does not. */
    private fun isRefused(media: ParsedYtDlpMedia): Boolean {
        val link = media.dashVideoFormat?.url ?: media.streamUrl
        return runCatching {
            val connection = java.net.URL(link).openConnection() as java.net.HttpURLConnection
            try {
                connection.connectTimeout = 4_000
                connection.readTimeout = 4_000
                connection.setRequestProperty("User-Agent", "libmpv") // what the player sends to YouTube
                // The whole of it, as the player asks: YouTube may grant two bytes of a link and refuse the rest
                connection.setRequestProperty("Range", "bytes=0-")
                connection.responseCode == 403
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(false)
    }

    private fun executeExtractRequest(
        url: String,
        formatSelector: String?,
        sortSpec: String?,
        extraArgs: List<Pair<String, String>>
    ): Result<List<ParsedYtDlpMedia>> = runCatching {
        val request = YoutubeDLRequest(url)
        request.addOption("--dump-json")
        request.addOption("--no-playlist")
        if (!formatSelector.isNullOrBlank()) {
            request.addOption("-f", formatSelector)
        }
        if (!sortSpec.isNullOrBlank()) {
            request.addOption("-S", sortSpec)
        }
        for ((opt, value) in extraArgs) {
            request.addOption(opt, value)
        }
        val response = YoutubeDL.getInstance().execute(request)
        val parsed = YtDlpJsonCodec.parseRawOutput(response.out)
        if (parsed.isFailure) {
            val stderrSnippet = response.err.trim().replace(Regex("\\s+"), " ").take(400)
            val baseErr = parsed.exceptionOrNull()?.message ?: "Empty yt-dlp output"
            throw IllegalStateException(
                if (stderrSnippet.isNotBlank()) "$baseErr ($stderrSnippet)" else baseErr
            )
        }
        parsed.getOrThrow()
    }.onFailure { err ->
        // YoutubeDL.execute() throws on non-zero exit codes, so log here to capture all failures.
        val msg = err.message.orEmpty().trim().replace(Regex("\\s+"), " ").take(400)
        StreamLog.add("extract failed fmt=$formatSelector err=$msg")
        runCatching {
            android.util.Log.w(
                "FerroYtDlp",
                "extract failed fmt=$formatSelector sort=$sortSpec err=$msg"
            )
        }
    }

    suspend fun updateBinary(channel: YtDlpChannel): Result<String> = withContext(Dispatchers.IO) {
        ensureInitialized().onFailure { return@withContext Result.failure(it) }
        runCatching {
            val updateChannel = when (channel) {
                YtDlpChannel.STABLE -> YoutubeDL.UpdateChannel._STABLE
                YtDlpChannel.NIGHTLY -> YoutubeDL.UpdateChannel._NIGHTLY
                YtDlpChannel.MASTER -> YoutubeDL.UpdateChannel._MASTER
            }
            val status = YoutubeDL.getInstance().updateYoutubeDL(appContext, updateChannel)
            val version = runCatching { YoutubeDL.getInstance().version(appContext) }.getOrNull().orEmpty()
            when (status) {
                YoutubeDL.UpdateStatus.DONE -> AppText.t("Đã cập nhật yt-dlp (${channel.displayName}) lên $version", "yt-dlp (${channel.displayName}) updated to $version")
                YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> AppText.t("yt-dlp (${channel.displayName}) đã ở bản mới nhất ($version)", "yt-dlp (${channel.displayName}) is already up to date ($version)")
                null -> throw IllegalStateException(AppText.t("Không thể xác nhận trạng thái cập nhật yt-dlp", "Could not confirm the yt-dlp update"))
            }
        }
    }

    /**
     * The yt-dlp inside the app is as old as its library, and YouTube refuses the links it finds. The first lookup
     * after a start waits for the newest one of the chosen channel, once in [UPDATE_EVERY_MS]; without a network the
     * one at hand has to do.
     */
    private suspend fun ensureFresh() = freshLock.withLock {
        if (checkedFresh) return@withLock
        val prefs = appContext.getSharedPreferences("yt_dlp_update", Context.MODE_PRIVATE)
        if (System.currentTimeMillis() - prefs.getLong("updated_at", 0L) in 0..UPDATE_EVERY_MS) {
            checkedFresh = true
            return@withLock
        }
        fetchNewest(SettingsStore(appContext).settingsFlow.first().ytDlpChannel)
    }

    suspend fun updateNow(channel: YtDlpChannel): Result<String> = freshLock.withLock { fetchNewest(channel) }

    private suspend fun fetchNewest(channel: YtDlpChannel): Result<String> = updateBinary(channel)
        .onSuccess {
            checkedFresh = true
            YtDlpUpdates.outdated()
            appContext.getSharedPreferences("yt_dlp_update", Context.MODE_PRIVATE).edit().putLong("updated_at", System.currentTimeMillis()).apply()
        }
        .onFailure { StreamLog.add("yt-dlp update failed: ${it.message}") }

    suspend fun installedVersion(): String? = withContext(Dispatchers.IO) {
        ensureInitialized().getOrNull() ?: return@withContext null
        runCatching { YoutubeDL.getInstance().version(appContext) }.getOrNull()
    }

    /**
     * Resolves the embedded FFmpeg binary extracted by `youtubedl-android:ffmpeg`.
     * Note: `youtubedl-android:ffmpeg:0.18.1` packages the executable as `nativeLibraryDir/libffmpeg.so`
     * while unzipping its shared library dependencies (`libavcodec.so.*`, `libavformat.so`, etc.)
     * into `noBackupFilesDir/youtubedl-android/packages/ffmpeg/usr/lib`. Both directories must be
     * included in `LD_LIBRARY_PATH`.
     */
    suspend fun resolveFfmpegBinary(): FfmpegBinaryLocation? = withContext(Dispatchers.IO) {
        ensureInitialized()
        val packagesDir = File(appContext.noBackupFilesDir, "youtubedl-android/packages")
        val ffmpegUsrDir = File(packagesDir, "ffmpeg/usr")
        val extractedBin = File(ffmpegUsrDir, "bin/ffmpeg")
        val extractedLibDir = File(ffmpegUsrDir, "lib")
        val pythonLibDir = File(packagesDir, "python/usr/lib")
        val nativeLibDir = appContext.applicationInfo.nativeLibraryDir?.let { File(it) }
        val ldPath = buildFfmpegLdLibraryPath(extractedLibDir, pythonLibDir, nativeLibDir)

        if (extractedBin.exists() && extractedBin.canExecute()) {
            return@withContext FfmpegBinaryLocation(
                executable = extractedBin,
                ldLibraryPath = ldPath
            )
        }
        val nativeFfmpeg = nativeLibDir?.let { File(it, "libffmpeg.so") }
        if (nativeFfmpeg != null && nativeFfmpeg.exists() && nativeFfmpeg.canExecute()) {
            return@withContext FfmpegBinaryLocation(
                executable = nativeFfmpeg,
                ldLibraryPath = ldPath
            )
        }
        null
    }

    companion object {
        private val initMutex = Mutex()

        /** When a site last refused a visitor but served the owner: until then the visitor's try is skipped. */
        private val visitorsRefusedAt = ConcurrentHashMap<SiteAccount, Long>()
        private const val VISITOR_RETRY_MS = 30 * 60_000L
        @Volatile
        private var isInitialized: Boolean = false

        fun buildFfmpegLdLibraryPath(vararg candidateDirs: File?): String? {
            val joined = candidateDirs
                .filterNotNull()
                .filter { it.exists() && it.isDirectory }
                .map { it.absolutePath }
                .distinct()
                .joinToString(File.pathSeparator)
            return joined.ifBlank { null }
        }

        fun looksLikeDirectMediaUrl(url: String): Boolean {
            val path = url.substringBefore("?").substringBefore("#").lowercase()
            return listOf(".mp4", ".m4a", ".mp3", ".wav", ".flac", ".ogg", ".opus", ".webm", ".mkv", ".aac")
                .any { path.endsWith(it) }
        }

        fun isM3u8Url(url: String): Boolean {
            val lower = url.trim().lowercase()
            val path = lower.substringBefore("?").substringBefore("#")
            return path.endsWith(".m3u8") ||
                lower.contains(".m3u8?") ||
                lower.contains("/manifest/hls_") ||
                lower.contains("/hls_playlist/") ||
                lower.contains("mime=application%2fx-mpegurl") ||
                lower.contains("mime=application/x-mpegurl") ||
                lower.contains("format=m3u8")
        }

        private val HOP_BY_HOP_HEADERS = setOf(
            "host",
            "connection",
            "accept-encoding",
            "range",
            "content-length",
            "transfer-encoding",
            "keep-alive",
            "upgrade",
            "te",
            "trailers",
            "proxy-connection"
        )

        /**
         * Matches upstream YTDLnis `PreviewStream.kt`:
         * - For YouTube / `googlevideo.com` URLs, do NOT blindly forward `yt-dlp` `http_headers`
         *   to `libmpv` (avoids 403/signature mismatches caused by mismatched client headers).
         * - For non-YouTube hosts (Facebook, TikTok, etc.), keep Referer/Cookie/User-Agent while
         *   stripping hop-by-hop transport headers.
         */
        fun sanitizePlaybackHeaders(streamUrl: String, headers: Map<String, String>): Map<String, String> {
            val host = runCatching {
                java.net.URI(streamUrl.trim()).host?.lowercase().orEmpty()
            }.getOrDefault("")
            if (host.endsWith("googlevideo.com") ||
                host == "youtube.com" ||
                host.endsWith(".youtube.com") ||
                host == "youtu.be" ||
                host.endsWith(".youtu.be")
            ) {
                return emptyMap()
            }
            if (headers.isEmpty()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for ((k, v) in headers) {
                val ck = k.trim()
                val cv = v.trim()
                if (ck.isEmpty() || cv.isEmpty()) continue
                if (ck.lowercase() in HOP_BY_HOP_HEADERS) continue
                out[ck] = cv
            }
            return out
        }

        private val freshLock = Mutex()
        private var checkedFresh = false
        private const val UPDATE_EVERY_MS = 2 * 24 * 3600 * 1000L

        /** The user's default, kept current by SettingsStore. */
        @Volatile var streamQuality: StreamQuality = StreamQuality.HIGHEST

        internal data class ExtractAttempt(
            val formatSelector: String?,
            val sortSpec: String?
        )

        internal fun buildExtractionAttempts(
            isYouTube: Boolean,
            mediaKind: MediaKind,
            explicitFormatSelector: String?,
            forStreaming: Boolean,
            quality: StreamQuality = streamQuality
        ): List<ExtractAttempt> {
            if (!explicitFormatSelector.isNullOrBlank()) {
                return listOf(ExtractAttempt(formatSelector = explicitFormatSelector, sortSpec = null))
            }
            if (forStreaming) {
                return when {
                    mediaKind == MediaKind.AUDIO -> listOf(
                        ExtractAttempt(
                            formatSelector = "bestaudio[protocol^=http][protocol!=http_dash_segments][protocol!=m3u8_native][protocol!=m3u8]/bestaudio/best",
                            sortSpec = "proto:https"
                        ),
                        ExtractAttempt(formatSelector = "bestaudio/best", sortSpec = null)
                    )
                    isYouTube -> listOf(
                        // Prefer direct HTTPS DASH (videoplayback + audio-files) over m3u8 HLS playlists
                        // because libmpv on Android renders dual-DASH HTTPS cleanly with MediaCodec while
                        // YouTube HLS VP9 manifests stall under FFmpeg/vp9_mediacodec.
                        ExtractAttempt(
                            formatSelector = "bestvideo[protocol^=http][protocol!=http_dash_segments][protocol!=m3u8_native][protocol!=m3u8]+bestaudio[protocol^=http][protocol!=http_dash_segments][protocol!=m3u8_native][protocol!=m3u8]/best[protocol^=http][protocol!=http_dash_segments][protocol!=m3u8_native][protocol!=m3u8]/best",
                            sortSpec = "${quality.sort},proto:https"
                        ),
                        ExtractAttempt(formatSelector = "b", sortSpec = "${quality.sort},proto:https")
                    )
                    else -> listOf(
                        ExtractAttempt(formatSelector = null, sortSpec = quality.sort),
                        ExtractAttempt(formatSelector = "bestvideo+bestaudio/best", sortSpec = null)
                    )
                }
            }
            return when {
                mediaKind == MediaKind.AUDIO -> listOf(
                    ExtractAttempt(
                        formatSelector = "bestaudio[protocol^=http][protocol!=http_dash_segments][protocol!=m3u8_native][protocol!=m3u8]/bestaudio/best",
                        sortSpec = null
                    )
                )
                isYouTube -> listOf(
                    ExtractAttempt(
                        formatSelector = "bestvideo[protocol^=http][protocol!=http_dash_segments][protocol!=m3u8_native][protocol!=m3u8]+bestaudio[protocol^=http][protocol!=http_dash_segments][protocol!=m3u8_native][protocol!=m3u8]/best[protocol^=http][protocol!=http_dash_segments][protocol!=m3u8_native][protocol!=m3u8]/best",
                        sortSpec = null
                    )
                )
                else -> listOf(
                    ExtractAttempt(formatSelector = "bestvideo+bestaudio/best", sortSpec = null)
                )
            }
        }

        internal fun hasUsableHttpStream(items: List<ParsedYtDlpMedia>, forStreaming: Boolean): Boolean {
            if (items.isEmpty()) return false
            val first = items.first()
            val candidateUrl = first.dashVideoFormat?.url
                ?: first.streamUrl.takeIf { it.isNotBlank() }
                ?: first.formats.lastOrNull()?.url
                ?: ""
            if (!candidateUrl.startsWith("http://", ignoreCase = true) &&
                !candidateUrl.startsWith("https://", ignoreCase = true)
            ) {
                return false
            }
            if (!forStreaming) {
                if (isM3u8Url(candidateUrl)) return false
                val audioUrl = first.dashAudioFormat?.url
                if (!audioUrl.isNullOrBlank() && isM3u8Url(audioUrl)) return false
            }
            return true
        }
    }
}

/**
 * Pure Kotlin URL canonicalizer and canonical media key resolver for stream deduplication
 * and cross-share-URL playback resume (Facebook share/reel/watch/fb.watch, YouTube, etc.).
 */
object MediaUrlCanonicalizer {

    private val TRACKING_QUERY_PARAMS = setOf(
        "mibextid",
        "rdid",
        "share_url",
        "sfnsn",
        "fbclid",
        "_rdr",
        "app",
        "locale",
        "si",
        "pp",
        "__cft__",
        "__tn__"
    )

    private val FACEBOOK_NUMERIC_ID_REGEX = Regex("^\\d+$")
    private val YOUTUBE_PATH_ID_REGEX = Regex("^[A-Za-z0-9_-]+$")
    private val YOUTUBE_STRICT_ID_REGEX = Regex("^[A-Za-z0-9_-]{11}$")

    private data class ParsedHttpUrl(
        val scheme: String,
        val normalizedHost: String,
        val portSuffix: String,
        val userInfoPrefix: String,
        val rawPath: String,
        val queryPairs: List<String>
    )

    private fun parseHttpUrl(url: String): ParsedHttpUrl? {
        val trimmed = url.trim()
        if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            return null
        }
        val scheme = trimmed.substringBefore("://").lowercase()
        val afterScheme = trimmed.substringAfter("://")
        val beforeFragment = afterScheme.substringBefore("#")
        val authorityAndPath = beforeFragment.substringBefore("?")
        val rawQuery = beforeFragment.substringAfter("?", missingDelimiterValue = "")

        val authority = authorityAndPath.substringBefore("/")
        if (authority.isBlank()) return null
        val rawPath = if ('/' in authorityAndPath) "/" + authorityAndPath.substringAfter("/") else ""

        val hasUserInfo = '@' in authority
        val userInfoPrefix = if (hasUserInfo) authority.substringBeforeLast("@") + "@" else ""
        val hostPort = if (hasUserInfo) authority.substringAfterLast("@") else authority

        val rawHost: String
        val rawPort: String
        if (hostPort.startsWith("[")) {
            val closeIdx = hostPort.indexOf(']')
            if (closeIdx >= 0) {
                rawHost = hostPort.substring(0, closeIdx + 1)
                val afterBracket = hostPort.substring(closeIdx + 1)
                rawPort = if (afterBracket.startsWith(":")) afterBracket.substring(1) else ""
            } else {
                rawHost = hostPort
                rawPort = ""
            }
        } else {
            rawHost = hostPort.substringBefore(":")
            rawPort = if (':' in hostPort) hostPort.substringAfter(":") else ""
        }
        if (rawHost.isBlank()) return null

        val lowerHost = rawHost.lowercase()
        val normalizedHost = normalizeHost(lowerHost)
        val isDefaultPort = (scheme == "http" && rawPort == "80") || (scheme == "https" && rawPort == "443")
        val portSuffix = if (rawPort.isNotBlank() && !isDefaultPort) ":$rawPort" else ""

        val filteredQuery = if (rawQuery.isBlank()) {
            emptyList()
        } else {
            rawQuery.split('&').filter { pair ->
                pair.isNotBlank() && !isTrackingParam(pair.substringBefore('='))
            }
        }

        return ParsedHttpUrl(
            scheme = scheme,
            normalizedHost = normalizedHost,
            portSuffix = portSuffix,
            userInfoPrefix = userInfoPrefix,
            rawPath = rawPath,
            queryPairs = filteredQuery
        )
    }

    private fun normalizeHost(lowerHost: String): String {
        return when (lowerHost) {
            "facebook.com",
            "www.facebook.com",
            "m.facebook.com",
            "web.facebook.com",
            "mbasic.facebook.com",
            "touch.facebook.com" -> "www.facebook.com"
            "www.fb.watch",
            "m.fb.watch" -> "fb.watch"
            "www.fb.com",
            "m.fb.com" -> "fb.com"
            "youtube.com",
            "www.youtube.com",
            "m.youtube.com" -> "www.youtube.com"
            "www.youtu.be" -> "youtu.be"
            "youtube-nocookie.com" -> "www.youtube-nocookie.com"
            else -> lowerHost
        }
    }

    private fun isTrackingParam(rawKey: String): Boolean {
        val rawLower = rawKey.trim().lowercase()
        val decodedLower = runCatching { URLDecoder.decode(rawKey, "UTF-8") }
            .getOrDefault(rawKey)
            .trim()
            .lowercase()
        return rawLower in TRACKING_QUERY_PARAMS ||
            decodedLower in TRACKING_QUERY_PARAMS ||
            decodedLower.startsWith("utm_") ||
            decodedLower.startsWith("__cft__[") ||
            decodedLower.startsWith("__tn__[") ||
            rawLower.startsWith("utm_") ||
            rawLower.startsWith("__cft__[") ||
            rawLower.startsWith("__cft__%5b") ||
            rawLower.startsWith("__tn__[") ||
            rawLower.startsWith("__tn__%5b")
    }

    private fun isFacebookCanonicalHost(host: String): Boolean {
        return host == "www.facebook.com" ||
            host.endsWith(".facebook.com") ||
            host == "fb.com" ||
            host.endsWith(".fb.com")
    }

    private fun isYouTubeHost(host: String): Boolean {
        return host == "www.youtube.com" ||
            host == "youtu.be" ||
            host == "music.youtube.com" ||
            host == "www.youtube-nocookie.com" ||
            host.endsWith(".youtube.com") ||
            host.endsWith(".youtu.be")
    }

    private fun queryParamValue(queryPairs: List<String>, targetKey: String): String? {
        for (pair in queryPairs) {
            val eqIdx = pair.indexOf('=')
            if (eqIdx <= 0) continue
            val key = pair.substring(0, eqIdx).trim()
            if (key.equals(targetKey, ignoreCase = true)) {
                val value = pair.substring(eqIdx + 1).trim()
                if (value.isNotEmpty()) return value
            }
        }
        return null
    }

    fun normalizePlayableUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return ""
        val parsed = parseHttpUrl(trimmed) ?: return trimmed
        val isKnownMediaHost = isFacebookCanonicalHost(parsed.normalizedHost) ||
            parsed.normalizedHost == "fb.watch" ||
            isYouTubeHost(parsed.normalizedHost)
        val normalizedScheme = if (isKnownMediaHost && parsed.portSuffix.isEmpty()) {
            "https"
        } else {
            parsed.scheme
        }
        val normalizedPath = if (isKnownMediaHost && parsed.rawPath.length > 1) {
            parsed.rawPath.trimEnd('/')
        } else {
            parsed.rawPath
        }
        val querySuffix = if (parsed.queryPairs.isNotEmpty()) {
            "?" + parsed.queryPairs.joinToString("&")
        } else {
            ""
        }
        return "$normalizedScheme://${parsed.userInfoPrefix}${parsed.normalizedHost}${parsed.portSuffix}$normalizedPath$querySuffix"
    }

    fun extractDirectCanonicalKey(url: String): String? {
        val parsed = parseHttpUrl(url) ?: return null
        val host = parsed.normalizedHost
        val segments = parsed.rawPath.split('/').filter { it.isNotBlank() }

        if (isFacebookCanonicalHost(host)) {
            val firstSeg = segments.firstOrNull()?.lowercase().orEmpty()
            if (firstSeg == "watch" || firstSeg == "video.php") {
                val v = queryParamValue(parsed.queryPairs, "v")
                if (v != null && FACEBOOK_NUMERIC_ID_REGEX.matches(v)) {
                    return "facebook:$v"
                }
                if (firstSeg == "watch") {
                    val pathId = segments.getOrNull(1)
                    if (pathId != null && FACEBOOK_NUMERIC_ID_REGEX.matches(pathId)) {
                        return "facebook:$pathId"
                    }
                }
            }
            val reelIdx = segments.indexOfFirst {
                it.equals("reel", ignoreCase = true) || it.equals("reels", ignoreCase = true)
            }
            if (reelIdx >= 0) {
                val id = segments.getOrNull(reelIdx + 1)
                if (id != null && FACEBOOK_NUMERIC_ID_REGEX.matches(id)) {
                    return "facebook:$id"
                }
            }
            val videosIdx = segments.indexOfFirst { it.equals("videos", ignoreCase = true) }
            if (videosIdx >= 0) {
                val id = segments.drop(videosIdx + 1)
                    .lastOrNull { FACEBOOK_NUMERIC_ID_REGEX.matches(it) }
                if (id != null) {
                    return "facebook:$id"
                }
            }
            return null
        }

        if (isYouTubeHost(host)) {
            if (host == "youtu.be" || host.endsWith(".youtu.be")) {
                val id = segments.firstOrNull()
                if (id != null && YOUTUBE_PATH_ID_REGEX.matches(id)) {
                    return "youtube:$id"
                }
                return null
            }
            val firstSeg = segments.firstOrNull()?.lowercase().orEmpty()
            if (firstSeg in setOf("shorts", "live", "embed", "v")) {
                val id = segments.getOrNull(1)
                if (id != null && YOUTUBE_PATH_ID_REGEX.matches(id)) {
                    return "youtube:$id"
                }
            }
            if (firstSeg == "watch" || segments.isEmpty()) {
                val v = queryParamValue(parsed.queryPairs, "v")
                if (v != null && YOUTUBE_PATH_ID_REGEX.matches(v)) {
                    return "youtube:$v"
                }
            }
            return null
        }

        return null
    }

    fun canonicalizeUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isBlank()) return ""
        extractDirectCanonicalKey(trimmed)?.let { return it }
        return normalizePlayableUrl(trimmed)
    }

    fun resolveCanonicalMediaKey(rawUrl: String, extracted: ParsedYtDlpMedia? = null): String {
        val cleanRaw = rawUrl.trim()
        if (extracted != null) {
            val webpage = extracted.webpageUrl.trim()
            if (webpage.isNotBlank()) {
                extractDirectCanonicalKey(webpage)?.let { return it }
            }
            val webpageSource = if (webpage.isNotBlank()) StreamSourceClassifier.classify(webpage) else StreamSource.OTHER
            val source = if (webpageSource != StreamSource.OTHER) {
                webpageSource
            } else {
                StreamSourceClassifier.classify(cleanRaw)
            }
            val extractedId = extracted.id.trim()
            if (extractedId.isNotBlank() && !extractedId.equals("unknown", ignoreCase = true)) {
                when (source) {
                    StreamSource.FACEBOOK -> {
                        if (FACEBOOK_NUMERIC_ID_REGEX.matches(extractedId)) {
                            return "facebook:$extractedId"
                        }
                    }
                    StreamSource.YOUTUBE -> {
                        if (YOUTUBE_STRICT_ID_REGEX.matches(extractedId)) {
                            return "youtube:$extractedId"
                        }
                    }
                    StreamSource.OTHER -> Unit
                }
            }
            if (webpage.startsWith("http://", ignoreCase = true) ||
                webpage.startsWith("https://", ignoreCase = true)
            ) {
                return canonicalizeUrl(webpage)
            }
        }
        return canonicalizeUrl(cleanRaw)
    }

    fun resolveCanonicalPlayableUrl(rawUrl: String, extracted: ParsedYtDlpMedia? = null): String {
        val webpage = extracted?.webpageUrl?.trim().orEmpty()
        if (webpage.startsWith("http://", ignoreCase = true) ||
            webpage.startsWith("https://", ignoreCase = true)
        ) {
            return normalizePlayableUrl(webpage)
        }
        return normalizePlayableUrl(rawUrl)
    }

    fun candidateLookupKeys(rawUrl: String, extracted: ParsedYtDlpMedia? = null): List<String> {
        val cleanRaw = rawUrl.trim()
        val webpage = extracted?.webpageUrl?.trim().orEmpty()
        return buildList {
            resolveCanonicalMediaKey(cleanRaw, extracted).takeIf { it.isNotBlank() }?.let { add(it) }
            canonicalizeUrl(cleanRaw).takeIf { it.isNotBlank() }?.let { add(it) }
            if (webpage.isNotBlank()) {
                canonicalizeUrl(webpage).takeIf { it.isNotBlank() }?.let { add(it) }
            }
            normalizePlayableUrl(cleanRaw).takeIf { it.isNotBlank() }?.let { add(it) }
            if (webpage.isNotBlank()) {
                normalizePlayableUrl(webpage).takeIf { it.isNotBlank() }?.let { add(it) }
                add(webpage)
            }
            if (cleanRaw.isNotBlank()) {
                add(cleanRaw)
            }
        }.distinct()
    }
}
