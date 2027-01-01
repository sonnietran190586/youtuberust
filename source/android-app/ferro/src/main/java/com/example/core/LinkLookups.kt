package com.example.core

import android.content.Context
import android.os.SystemClock
import com.example.data.local.SettingsStore
import com.example.data.local.StreamQuality
import com.example.data.model.MediaKind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What yt-dlp said about one link. The web page, the share sheet and the player use the same answer. */
class LinkLookup internal constructor(
    val url: String,
    val kind: MediaKind,
    val answer: Deferred<Result<List<ParsedYtDlpMedia>>>
) {
    /** 0 while yt-dlp still works on it. */
    @Volatile var answeredAtMs = 0L
        internal set
    @Volatile var quality: StreamQuality? = null
        internal set

    @OptIn(ExperimentalCoroutinesApi::class)
    fun media(): ParsedYtDlpMedia? =
        if (answer.isCompleted && !answer.isCancelled) answer.getCompleted().getOrNull()?.firstOrNull() else null
}

/** Lives as long as the app does, because a lookup starts on the web page and is played by another screen. */
object LinkLookups {
    enum class State { NONE, LOADING, READY, FAILED }

    private val scope by lazy { CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate) }
    private val oneAtATime = Mutex()
    // Written on the main thread only; the web page asks from its own
    @Volatile private var latest: LinkLookup? = null
    @Volatile private var waiting: Job? = null
    @Volatile private var wanted = ""

    /** Not cancelled with the screen that asked: yt-dlp cannot be stopped half way, and Play may be waiting for it. */
    fun start(
        url: String,
        kind: MediaKind,
        quality: suspend () -> StreamQuality,
        extract: suspend () -> Result<List<ParsedYtDlpMedia>>
    ): LinkLookup {
        latest?.takeIf { it.url == url && it.kind == kind && isUsable(it, YtDlpExtractorEngine.streamQuality) }?.let { return it }
        val asked = scope.async { quality() }
        val lookup = LinkLookup(url, kind, scope.async {
            asked.await()
            extract()
        })
        latest = lookup
        scope.launch {
            lookup.quality = asked.await()
            lookup.answer.join()
            lookup.answeredAtMs = SystemClock.elapsedRealtime()
        }
        return lookup
    }

    /** Looks up the video on the web page, unless the owner has already gone on to another one. */
    fun prefetch(context: Context, url: String) {
        if (wanted == url && (waiting?.isActive == true || stateOf(url) != State.NONE)) return
        val app = context.applicationContext
        wanted = url
        waiting?.cancel()
        waiting = scope.launch {
            delay(SETTLE_MS)
            // Not cancelled any more from here: the running yt-dlp would go on anyway
            scope.launch {
                oneAtATime.withLock {
                    if (wanted != url || find(url) != null) return@withLock
                    val store = SettingsStore(app)
                    val extractor = YtDlpExtractorEngine(app)
                    start(url, MediaKind.VIDEO, { store.settingsFlow.first().streamQuality }) {
                        forPlaying(extractor.extractMedia(url, MediaKind.VIDEO, forStreaming = true), MediaKind.VIDEO)
                    }.answer.join()
                }
            }.join()
        }
    }

    fun forget(url: String) {
        if (latest?.url == url) latest = null
    }

    fun retry(context: Context, url: String) {
        if (stateOf(url) == State.FAILED) {
            latest = null
            wanted = ""
        }
        prefetch(context, url)
    }

    /** Links that another yt-dlp found are not played with this one. */
    fun forgetAll() {
        latest = null
        forgetWanted()
    }

    /** No video is open any more: one that still waits for its turn is not looked up. */
    fun forgetWanted() {
        waiting?.cancel()
        wanted = ""
    }

    fun stateOf(url: String): State {
        val lookup = latest?.takeIf { it.url == url }
        return when {
            lookup == null -> if (wanted == url && waiting?.isActive == true) State.LOADING else State.NONE
            lookup.answeredAtMs == 0L -> State.LOADING
            lookup.media() == null -> State.FAILED
            isUsable(lookup, YtDlpExtractorEngine.streamQuality) -> State.READY
            else -> State.NONE
        }
    }

    /** The answer for this link, or null when it must be asked for again. */
    fun find(url: String): LinkLookup? = latest?.takeIf { it.url == url && isUsable(it, YtDlpExtractorEngine.streamQuality) }

    private fun isUsable(lookup: LinkLookup, quality: StreamQuality): Boolean {
        if (lookup.answeredAtMs == 0L) return true
        val media = lookup.media() ?: return false
        if (lookup.quality != quality) return false
        val link = media.dashVideoFormat?.url ?: media.streamUrl
        return isFresh(link, SystemClock.elapsedRealtime() - lookup.answeredAtMs, System.currentTimeMillis())
    }

    /** YouTube writes the end of a link's life into the link. Other sites do not, and the shortest-lived last for some minutes. */
    internal fun isFresh(link: String, ageMs: Long, nowMs: Long): Boolean {
        val expiresSec = EXPIRE.find(link)?.groupValues?.get(1)?.toLongOrNull()
        return if (expiresSec != null) nowMs < expiresSec * 1000L - SPARE_MS else ageMs <= MAX_AGE_MS
    }

    /** False for a link that says nothing about its end. */
    fun hasExpired(link: String, nowMs: Long = System.currentTimeMillis()): Boolean = !isFresh(link, ageMs = 0L, nowMs = nowMs)

    /** With automatic quality, playing starts at the picture that suits it. */
    fun forPlaying(found: Result<List<ParsedYtDlpMedia>>, kind: MediaKind): Result<List<ParsedYtDlpMedia>> {
        if (kind == MediaKind.AUDIO || YtDlpExtractorEngine.streamQuality != StreamQuality.AUTO) return found
        return found.map { list -> list.map { AutoQuality.playing(it, AutoQuality.start(it.formats)) } }
    }

    private val EXPIRE = Regex("[?&/]expire[=/](\\d{9,11})")
    private const val SETTLE_MS = 1_200L
    private const val SPARE_MS = 10 * 60_000L
    private const val MAX_AGE_MS = 10 * 60_000L
}
