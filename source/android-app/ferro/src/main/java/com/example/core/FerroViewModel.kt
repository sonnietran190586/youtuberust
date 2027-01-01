package com.example.core

import com.example.core.music.MusicController
import android.app.Application
import android.content.ContentUris
import android.content.ContentValues
import android.media.MediaScannerConnection
import android.net.Uri
import android.util.Log
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.core.vault.VaultAccess
import com.example.core.vault.VaultController
import com.example.core.vault.VaultLeavePolicy
import com.example.core.vault.VaultItem
import com.example.data.local.AppSettings
import com.example.data.local.DownloadTaskEntity
import com.example.data.local.EffectFiles
import com.example.data.local.FerroDatabase
import com.example.data.local.MediaChapterEntity
import com.example.data.local.PlaybackCompletionPolicy
import com.example.data.local.PlaybackHistoryEntity
import com.example.data.local.SettingsStore
import com.example.data.local.StreamBookmarkEntity
import com.example.data.local.VideoAlbumEntity
import com.example.data.local.VideoAlbumMembershipEntity
import com.example.data.local.YtDlpReleaseEntity
import com.example.data.model.AmbilightConfig
import com.example.data.model.CutRangeValidator
import com.example.data.model.DownloadStatus
import com.example.data.model.FormatUtils
import com.example.data.model.MediaKind
import com.example.data.model.YtDlpChannel
import com.example.data.model.YtDlpCommandBuilder
import com.example.data.remote.YtDlpGitHubService
import com.example.data.remote.YtDlpReleaseParser
import com.example.data.repository.FerroRepository
import com.example.ui.theme.ThemeMode
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlinx.coroutines.suspendCancellableCoroutine

enum class AppDestination {
    HOME,
    HISTORY,
    SAVED,
    MUSIC,
    QUEUE,
    PLAYER,
    LIBRARY,
    EDITOR,
    SETTINGS,
    ABOUT,
    BACKGROUND_PLAY
}

data class DeviceMediaItem(
    val id: Long,
    val contentUri: Uri,
    val displayName: String,
    val folderName: String,
    val durationMs: Long,
    val sizeBytes: Long,
    val mimeType: String,
    val mediaKind: MediaKind,
    val filePath: String? = null,
    val dateModifiedSec: Long = 0L,
    val dateAddedSec: Long = 0L,
    /** Set when the file was downloaded by this app and lives in its private download folder. */
    val taskId: Long? = null
) {
    val mediaKey: String get() = contentUri.toString()
    val effectiveDateSec: Long get() = if (dateAddedSec > 0L) dateAddedSec else dateModifiedSec
}

enum class HomeFilter(private val vi: String, private val en: String) {
    ALL("Tất cả", "All"),
    VIDEO("Video", "Video"),
    AUDIO("Âm thanh", "Audio"),
    CLIP("Đã cắt", "Clips");

    val label: String get() = AppText.t(vi, en)
}

enum class QueueTab(private val vi: String, private val en: String) {
    ALL("Tất cả", "All"),
    YOUTUBE("YouTube", "YouTube"),
    FACEBOOK("Facebook", "Facebook"),
    OTHER("Khác", "Other"),
    BROKEN("Liên kết hỏng", "Broken links");

    val label: String get() = AppText.t(vi, en)
}

enum class SortOrder(private val vi: String, private val en: String) {
    NEWEST("Mới nhất", "Newest"),
    SIZE("Dung lượng", "Size"),
    NAME("Tên A–Z", "Name A–Z");

    val label: String get() = AppText.t(vi, en)
}

data class QuickAddSheetState(
    val isVisible: Boolean = false,
    val openedFromShare: Boolean = false,
    val urlInput: String = "",
    val titleInput: String = "",
    val originalProbedTitle: String = "",
    val descriptionInput: String = "",
    val isDescriptionUserEdited: Boolean = false,
    val fileNameInput: String = "",
    val isFileNameUserEdited: Boolean = false,
    val thumbnailUrl: String = "",
    val probedAuthor: String = "",
    val probedDurationMs: Long = 0L,
    val isTitleUserEdited: Boolean = false,
    val mediaKind: MediaKind = MediaKind.VIDEO,
    val threadCount: Int = 4,
    val enableCutRange: Boolean = false,
    val cutStartSec: String = "0",
    val cutEndSec: String = "30",
    val isProbing: Boolean = false,
    val probeSummary: String? = null,
    val probeError: String? = null,
    val availableFormats: List<ParsedYtDlpFormat> = emptyList(),
    val selectedFormatId: String? = null,
    val selectedAudioFormatId: String? = null,
    /** From the YouTube page the link was opened on; it wins over what yt-dlp says. */
    val pageTitle: String = "",
    val pageAuthor: String = "",
    /** The list of saved videos to put it in; null until one is chosen, empty for none. */
    val savedList: String? = null
) {
    /** The link was looked up (or needs no lookup), so Play starts at once. A failed lookup may be tried again by playing. */
    val readyToPlay: Boolean
        get() = urlInput.isNotBlank() && (
            YtDlpExtractorEngine.looksLikeDirectMediaUrl(urlInput.trim()) ||
                (!isProbing && (probeSummary != null || probeError != null))
            )
}

data class LoadingStreamPreview(
    val title: String = "",
    val author: String = "",
    val thumbnailUrl: String = ""
)

data class FerroUiState(
    val destination: AppDestination = AppDestination.HOME,
    val previousDestination: AppDestination = AppDestination.HOME,
    val tasks: List<DownloadTaskEntity> = emptyList(),
    val streamBookmarks: List<StreamBookmarkEntity> = emptyList(),
    val bookmarkedStreams: List<StreamBookmarkEntity> = emptyList(),
    val continueWatching: List<PlaybackHistoryEntity> = emptyList(),
    val releases: List<YtDlpReleaseEntity> = emptyList(),
    val settings: AppSettings = AppSettings(),
    val player: PlayerUiState = PlayerUiState(),
    val currentChapters: List<MediaChapterEntity> = emptyList(),
    val homeFilter: HomeFilter = HomeFilter.ALL,
    val queueTab: QueueTab = QueueTab.ALL,
    val searchQuery: String = "",
    val sortOrder: SortOrder = SortOrder.NEWEST,
    val quickAdd: QuickAddSheetState = QuickAddSheetState(),
    val deviceMedia: List<DeviceMediaItem> = emptyList(),
    val videoAlbums: List<VideoAlbumEntity> = emptyList(),
    val videoAlbumMemberships: List<VideoAlbumMembershipEntity> = emptyList(),
    val isScanningDeviceMedia: Boolean = false,
    val isCheckingYtDlp: Boolean = false,
    val isTrimming: Boolean = false,
    val isLoadingStream: Boolean = false,
    val loadingStreamPreview: LoadingStreamPreview? = null,
    val installedYtDlpVersion: String? = null,
    val autoOpenAbCutter: Boolean = false,
    val autoEnterFullscreenPlayer: Boolean = false,
    val snackbarMessage: String? = null
) {
    /** Equal for two states that differ only in how far playback has come. */
    fun withoutPosition(): FerroUiState = copy(player = player.copy(positionMs = 0L))

    fun withoutPlaybackClock(): FerroUiState =
        copy(player = player.copy(positionMs = 0L, telemetry = PlayerTelemetry()), continueWatching = emptyList())

    val activeReleaseForSelectedChannel: YtDlpReleaseEntity?
        get() = releases.firstOrNull { it.channel == settings.ytDlpChannel.name }

    val hasYtDlpUpdate: Boolean
        get() {
            val rel = activeReleaseForSelectedChannel ?: return false
            val current = installedYtDlpVersion?.takeIf { it.isNotBlank() } ?: settings.trackedYtDlpTag
            return YtDlpReleaseParser.isUpdateAvailable(current, rel.tagName)
        }

    val isCurrentPlayerStreamBookmarked: Boolean
        get() {
            val src = player.sourceUrl.trim()
            val key = player.mediaKey.trim()
            if (src.isBlank() && key.isBlank()) return false
            val srcCanonical = src.takeIf { it.isNotBlank() }?.let { MediaUrlCanonicalizer.canonicalizeUrl(it) }
            return bookmarkedStreams.any { bookmark ->
                val bUrl = bookmark.url.trim()
                if (src.isNotBlank() && bUrl == src) return@any true
                val bCanonical = MediaUrlCanonicalizer.canonicalizeUrl(bUrl)
                (player.isLiveStream && key.isNotBlank() && bCanonical == key) ||
                    (!srcCanonical.isNullOrBlank() && bCanonical == srcCanonical)
            }
        }
}

class FerroViewModel(application: Application) : AndroidViewModel(application) {
    private val db = FerroDatabase.getInstance(application)
    private val repository = FerroRepository(
        taskDao = db.downloadTaskDao(),
        chapterDao = db.mediaChapterDao(),
        releaseDao = db.ytDlpReleaseDao(),
        streamBookmarkDao = db.streamBookmarkDao(),
        playbackHistoryDao = db.playbackHistoryDao(),
        settingsStore = SettingsStore(application),
        ytDlpGitHubService = YtDlpGitHubService(),
        videoAlbumDao = db.videoAlbumDao()
    )
    private val downloadEngine = NativeDownloadEngine(application)
    private val cutterEngine = NativeMediaCutterEngine()
    private val ytDlpExtractor = YtDlpExtractorEngine(application)
    val playerEngine = FerroPlayerEngine(application, viewModelScope, cutterEngine)

    val music = MusicController(
        app = application,
        scope = viewModelScope,
        engine = playerEngine,
        dao = db.musicDao(),
        tasks = repository.allTasks,
        beforeLoad = ::cancelPendingStreamLoad
    )

    val vault = VaultController(application, viewModelScope, playerEngine, repository, onLibraryChanged = ::scanDeviceMedia)

    private val equalizers = MediaEqualizers(
        dao = db.mediaEqualizerDao(),
        general = repository.settings.map { it.equalizer },
        saveGeneral = repository::updateEqualizer,
        isPrivate = vault::owns,
        mediaKeys = playerEngine.state.map { if (it.isLoaded) it.mediaKey else "" },
        scope = viewModelScope
    )
    val equalizer: StateFlow<com.example.data.model.ActiveEqualizer> = equalizers.active

    private val _destination = MutableStateFlow(AppDestination.HOME)
    private val _previousDestination = MutableStateFlow(AppDestination.HOME)
    private val _homeFilter = MutableStateFlow(HomeFilter.ALL)
    private val _queueTab = MutableStateFlow(QueueTab.ALL)
    private val _searchQuery = MutableStateFlow("")
    private val _sortOrder = MutableStateFlow(SortOrder.NEWEST)
    private val _quickAdd = MutableStateFlow(QuickAddSheetState())
    val quickAdd: StateFlow<QuickAddSheetState> = _quickAdd.asStateFlow()
    private val _deviceMedia = MutableStateFlow<List<DeviceMediaItem>>(emptyList())
    private val _isScanningDeviceMedia = MutableStateFlow(false)
    private val _isCheckingYtDlp = MutableStateFlow(false)
    private val _isTrimming = MutableStateFlow(false)
    private val _isLoadingStream = MutableStateFlow(false)
    private val _loadingStreamPreview = MutableStateFlow<LoadingStreamPreview?>(null)
    private val _installedYtDlpVersion = MutableStateFlow<String?>(null)
    private val _autoOpenAbCutter = MutableStateFlow(false)
    private val _autoEnterFullscreenPlayer = MutableStateFlow(false)
    private val _snackbar = MutableStateFlow<String?>(null)
    private var autoProbeJob: Job? = null
    private var probeJob: Job? = null
    private var streamJob: Job? = null
    private var streamRetryJob: Job? = null
    private var streamRetryMediaKey: String = ""
    private var streamRetryMediaKind: MediaKind = MediaKind.VIDEO
    private var streamRetryCount: Int = 0
    private var streamLoadSeq: Long = 0L
    private var activeStreamRequestId: Long = 0L
    private var lastAutoProbedUrl: String = ""

    private var cachedExtractedMedia: ParsedYtDlpMedia? = null
    private var cachedExtractedSourceUrl: String = ""
    private var pendingPersistJob: Job? = null
    private val cleanedLegacyHistoryKeys = mutableSetOf<String>()

    internal var mediaExtractorOverride: (suspend (String, MediaKind, String?) -> Result<List<ParsedYtDlpMedia>>)? = null

    /** This stream lowers its quality by itself when the network falls behind. */
    private val _autoQuality = MutableStateFlow(false)
    val autoQuality: StateFlow<Boolean> = _autoQuality.asStateFlow()

    private fun autoIsDefault() = YtDlpExtractorEngine.streamQuality == com.example.data.local.StreamQuality.AUTO

    private suspend fun extractStreamMedia(
        url: String,
        mediaKind: MediaKind,
        formatSelector: String? = null,
        forStreaming: Boolean = false
    ): Result<List<ParsedYtDlpMedia>> {
        val found = mediaExtractorOverride?.invoke(url, mediaKind, formatSelector)
            ?: ytDlpExtractor.extractMedia(
                url = url,
                mediaKind = mediaKind,
                formatSelector = formatSelector,
                forStreaming = forStreaming
            )
        return if (forStreaming) LinkLookups.forPlaying(found, mediaKind) else found
    }

    private fun lookUpLink(url: String, kind: MediaKind): LinkLookup =
        // A link shared to a closed app gets here before the saved quality is read
        LinkLookups.start(url, kind, { repository.settings.first().streamQuality }) { extractStreamMedia(url, kind, forStreaming = true) }

    /** The answer for the link in the add sheet or on the web page; null when it must be asked for again. */
    private suspend fun lookedUpMedia(url: String, kind: MediaKind): ParsedYtDlpMedia? {
        val lookup = LinkLookups.find(url) ?: return null
        val media = lookup.answer.await().getOrNull()?.firstOrNull() ?: return null
        if (lookup.kind == kind) return media
        return if (kind == MediaKind.AUDIO) QuickAddFormats.soundOnly(media) else null
    }

    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    private val currentChaptersFlow = playerEngine.state
        .map { it.filePath }
        .distinctUntilChanged() // Otherwise the query starts again at every playback tick
        .flatMapLatest { path ->
            if (path.isBlank()) flowOf(emptyList()) else repository.observeChapters(path)
        }

    private val navAndFilterFlow = combine(
        _destination,
        _homeFilter,
        _queueTab,
        _searchQuery,
        _sortOrder
    ) { dest, homeFilter, queueTab, search, sort ->
        NavFilterTuple(dest, homeFilter, queueTab, search, sort)
    }

    private val playerAutoFlagsFlow = combine(
        _autoOpenAbCutter,
        _autoEnterFullscreenPlayer,
        _isLoadingStream,
        _loadingStreamPreview,
        _installedYtDlpVersion
    ) { autoAb, autoFs, loadingStream, loadingPreview, installedVer ->
        PlayerAutoFlagsTuple(autoAb, autoFs, loadingStream, loadingPreview, installedVer)
    }

    private val transientFlow = combine(
        _quickAdd,
        _isCheckingYtDlp,
        _isTrimming,
        playerAutoFlagsFlow
    ) { quickAdd, checking, trimming, autoFlags ->
        TransientTuple(
            quickAdd = quickAdd,
            isCheckingYtDlp = checking,
            isTrimming = trimming,
            isLoadingStream = autoFlags.isLoadingStream,
            loadingStreamPreview = autoFlags.loadingStreamPreview,
            installedYtDlpVersion = autoFlags.installedYtDlpVersion,
            autoOpenAbCutter = autoFlags.autoOpenAbCutter,
            autoEnterFullscreenPlayer = autoFlags.autoEnterFullscreenPlayer
        )
    }

    /** A download that sits in the Vault must not appear in any list. */
    private val visibleTasksFlow = combine(repository.allTasks, vault.hiddenTaskIds, vault.itemsKnown) { tasks, ids, known ->
        if (!known) return@combine emptyList()
        if (ids.isEmpty()) tasks else tasks.filter { it.id !in ids }
    }

    private val coreDataFlow = combine(
        visibleTasksFlow,
        repository.allReleases,
        repository.settings,
        playerEngine.state,
        currentChaptersFlow
    ) { tasks, releases, settings, player, chapters ->
        CoreDataTuple(tasks, releases, settings, player, chapters)
    }

    private val albumsFlow = combine(
        repository.allVideoAlbums,
        repository.allVideoAlbumMemberships
    ) { albums, memberships -> albums to memberships }

    private val libraryAndStreamFlow = combine(
        _deviceMedia,
        _isScanningDeviceMedia,
        repository.allStreamBookmarks,
        repository.bookmarkedStreams,
        combine(repository.continueWatching, albumsFlow) { cw, alb -> cw to alb }
    ) { media, scanning, allStreams, savedStreams, cwAndAlb ->
        LibraryStreamTuple(
            deviceMedia = media,
            isScanning = scanning,
            allStreams = allStreams,
            bookmarkedStreams = savedStreams,
            continueWatching = cwAndAlb.first,
            videoAlbums = cwAndAlb.second.first,
            videoAlbumMemberships = cwAndAlb.second.second
        )
    }

    val uiState: StateFlow<FerroUiState> = combine(
        coreDataFlow,
        navAndFilterFlow,
        transientFlow,
        libraryAndStreamFlow,
        _snackbar
    ) { data, nav, trans, libStream, snackbar ->
        FerroUiState(
            destination = nav.destination,
            previousDestination = _previousDestination.value,
            tasks = data.tasks,
            streamBookmarks = libStream.allStreams,
            bookmarkedStreams = libStream.bookmarkedStreams,
            continueWatching = libStream.continueWatching,
            releases = data.releases,
            settings = data.settings,
            player = data.player,
            currentChapters = data.chapters,
            homeFilter = nav.homeFilter,
            queueTab = nav.queueTab,
            searchQuery = nav.searchQuery,
            sortOrder = nav.sortOrder,
            quickAdd = trans.quickAdd,
            deviceMedia = libStream.deviceMedia,
            videoAlbums = libStream.videoAlbums,
            videoAlbumMemberships = libStream.videoAlbumMemberships,
            isScanningDeviceMedia = libStream.isScanning,
            isCheckingYtDlp = trans.isCheckingYtDlp,
            isTrimming = trans.isTrimming,
            isLoadingStream = trans.isLoadingStream,
            loadingStreamPreview = trans.loadingStreamPreview,
            installedYtDlpVersion = trans.installedYtDlpVersion,
            autoOpenAbCutter = trans.autoOpenAbCutter,
            autoEnterFullscreenPlayer = trans.autoEnterFullscreenPlayer,
            snackbarMessage = snackbar
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = FerroUiState()
    )

    init {
        playerEngine.onScreenDark = ::goesOnInTheDark
        playerEngine.onLinkExpired = ::renewExpiredStream
        startPlaybackHistoryRecorder()
        StreamLog.init(application)
        SiteAccounts.init(application)
        startPlayerStepLog()
        startStreamStallLog()
        startAutoQuality()
        startStreamErrorRetryMonitor()
        viewModelScope.launch { followVideoQueue() }
        viewModelScope.launch {
            _destination.collect { destination ->
                val player = playerEngine.state.value
                if (VaultLeavePolicy.mustLock(destination, playingFromVault, player.isLoaded && !vault.owns(player.filePath))) vault.lock()
                if (destination != AppDestination.PLAYER) playingFromVault = false
            }
        }
        playerEngine.onBeforeStateReset = { snapshot ->
            persistPlaybackSnapshotAsync(snapshot)
        }
        viewModelScope.launch {
            repository.settings
                .map { it.ambilight.autoCropBlackBars }
                .distinctUntilChanged()
                .collect { playerEngine.setAutoCropBlackBars(it) }
        }
        viewModelScope.launch {
            repository.settings
                .map { it.videoEffect }
                .distinctUntilChanged()
                .collect { effect ->
                    val path = if (effect == com.example.data.model.VideoEffect.OFF) "" else withContext(Dispatchers.IO) {
                        File(application.filesDir, "fx_${effect.name.lowercase()}.glsl").apply { writeText(effect.shader()) }.path
                    }
                    playerEngine.setVideoShader(path)
                }
        }
        viewModelScope.launch {
            equalizers.active
                .map { it.config }
                .distinctUntilChanged()
                .conflate() // Dragging a slider sends more values than are worth rebuilding filters for.
                .collect { eq ->
                    if (RustNativeBridge.isRustLoaded) {
                        withContext(Dispatchers.IO) {
                            val files = EffectFiles(getApplication())
                            if (!RustNativeBridge.nativeSetAudioEffects(eq.toJson(files::path))) {
                                android.util.Log.w("FerroViewModel", "The audio effect settings were not accepted")
                            }
                        }
                    }
                }
        }
        viewModelScope.launch {
            // Read the real installed yt-dlp binary version instead of relying on stale DataStore defaults.
            _installedYtDlpVersion.value = ytDlpExtractor.installedVersion()
            // Auto-check yt-dlp GitHub release on startup if enabled
            delay(800L)
            if (uiState.value.settings.autoCheckYtDlp) {
                checkYtDlpUpdates(uiState.value.settings.ytDlpChannel, silent = true)
            }
        }
    }

    /**
     * Ports upstream YTDLnis `PreviewStream.kt` auto-retry (`MAX_FETCHES = 2`):
     * when `libmpv` reports an error/403 on a live extracted stream, re-fetch fresh URLs
     * via `yt-dlp` and resume at the previous `positionMs`.
     */
    private fun startStreamStallLog() {
        viewModelScope.launch {
            // Only ticks while an online stream is meant to be moving, so nothing wakes up otherwise
            playerEngine.state
                .map { it.isLoaded && it.isPlaying && !it.eofReached && it.sourceUrl.startsWith("http") }
                .distinctUntilChanged()
                .collectLatest { active ->
                    if (!active) return@collectLatest
                    val tracker = StreamStallTracker()
                    while (true) {
                        val ps = playerEngine.state.value
                        tracker.tick(ps.positionMs, android.os.SystemClock.elapsedRealtime())?.let { note ->
                            val online = getApplication<Application>().getSystemService(android.net.ConnectivityManager::class.java)
                                ?.let { net -> net.getNetworkCapabilities(net.activeNetwork) }
                            val network = when {
                                online == null -> "none"
                                online.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                                online.hasTransport(android.net.NetworkCapabilities.TRANSPORT_CELLULAR) -> "mobile"
                                else -> "other"
                            }
                            val decoder = playerEngine.lastSnapshot?.let { "seeking=${it.seeking}, cache=${it.cacheMs}ms, hwdec=${it.hwdecCurrent}, restarts=${it.stallRecoveries}" }
                            StreamLog.add("$note, network=$network, format=${ps.activeFormatId}, size=${ps.videoWidth}x${ps.videoHeight}, $decoder, page=${ps.sourceUrl}")
                            StreamLog.addPlayerLines()
                        }
                        kotlinx.coroutines.delay(2_000L)
                    }
                }
        }
    }

    /** What the player went through, step by step, for a fault the owner reports later. */
    private fun startPlayerStepLog() {
        viewModelScope.launch {
            combine(playerEngine.state, _isLoadingStream) { ps, loading ->
                val step = when {
                    !ps.isLoaded -> "closed"
                    ps.eofReached -> "ended"
                    ps.isPlaying -> "playing"
                    else -> "paused"
                }
                val waits = (if (ps.isSeeking) ", seeking" else "") + (if (ps.isBuffering) ", buffering" else "") + (if (loading) ", getting link" else "")
                "$step$waits" to ps
            }.distinctUntilChanged { old, new -> old.first == new.first && old.second.mediaKey == new.second.mediaKey }
                .collect { (step, ps) ->
                    StreamLog.add("player $step at ${ps.positionMs / 1000}/${ps.durationMs / 1000}s, format=${ps.activeFormatId}, page=${ps.sourceUrl}")
                }
        }
    }

    private fun startAutoQuality() {
        viewModelScope.launch {
            val judge = NetworkStallJudge()
            var stream = ""
            combine(playerEngine.state, _autoQuality) { ps, auto ->
                val runs = auto && ps.isLoaded && ps.isPlaying && !ps.isSeeking && ps.isLiveStream
                Triple("${ps.filePath}|${ps.activeFormatId}", runs, ps.isBuffering)
            }.distinctUntilChanged().collectLatest { (playing, runs, waits) ->
                val now = android.os.SystemClock.elapsedRealtime()
                if (playing != stream || !runs) judge.reset()
                stream = playing
                if (!runs) return@collectLatest
                if (!waits) return@collectLatest judge.moving(now)
                val patience = judge.waiting(now)
                Log.i("FerroAuto", "waiting for data at ${playerEngine.state.value.positionMs / 1000}s, speed ${playerEngine.state.value.playbackSpeed}, patience ${patience}ms")
                kotlinx.coroutines.delay(patience)
                val ps = playerEngine.state.value
                val lower = AutoQuality.next(ps.availableFormats, ps.activeFormatId) ?: return@collectLatest
                val net = getApplication<Application>().getSystemService(android.net.ConnectivityManager::class.java)
                // Without a network a lower quality would not play either
                if (net?.activeNetwork == null) return@collectLatest
                StreamLog.add("auto quality: ${ps.activeFormatId} -> ${lower.formatId} (${lower.displayLabel}, ${lower.tbr?.toInt()} kbps) after waiting ${patience}ms at ${ps.positionMs / 1000}s")
                Log.i("FerroAuto", "down to ${lower.displayLabel} ${lower.tbr?.toInt()} kbps")
                playFormat(lower)
            }
        }
    }

    private fun startStreamErrorRetryMonitor() {
        viewModelScope.launch {
            var lastHandledErrorKey = ""
            playerEngine.state.collect { ps ->
                if (!ps.isLoaded) return@collect
                if (ps.mediaKey.isNotBlank() && ps.mediaKey != streamRetryMediaKey) {
                    streamRetryMediaKey = ps.mediaKey
                    streamRetryCount = 0
                    lastHandledErrorKey = ""
                }
                if (ps.errorMessage.isNullOrBlank()) {
                    if (ps.isPlaying && ps.positionMs >= 3_000L && streamRetryCount > 0) {
                        streamRetryCount = 0
                        lastHandledErrorKey = ""
                    }
                    return@collect
                }
                val errKey = StreamRetryPolicy.errorKey(
                    loadSeq = streamLoadSeq,
                    mediaKey = ps.mediaKey,
                    errorMessage = ps.errorMessage,
                    filePath = ps.filePath
                )
                if (errKey == lastHandledErrorKey || streamRetryJob?.isActive == true) {
                    return@collect
                }
                if (!StreamRetryPolicy.shouldRetry(
                        isLiveStream = ps.isLiveStream,
                        sourceUrl = ps.sourceUrl,
                        errorMessage = ps.errorMessage,
                        retryCount = streamRetryCount
                    )
                ) {
                    lastHandledErrorKey = errKey
                    _snackbar.value = tr(
                        "Không thể phát luồng: ${ps.errorMessage}",
                        "Stream playback failed: ${ps.errorMessage}"
                    )
                    return@collect
                }

                lastHandledErrorKey = errKey
                StreamLog.add("playback error: ${ps.errorMessage}, format=${ps.activeFormatId}, at ${ps.positionMs / 1000}s")
                StreamLog.addPlayerLines()
                val attempt = ++streamRetryCount
                android.util.Log.w(
                    "FerroPlayer",
                    "stream error retry $attempt/${StreamRetryPolicy.MAX_FETCHES} url=${ps.sourceUrl} pos=${ps.positionMs} err=${ps.errorMessage}"
                )
                _snackbar.value = tr(
                    "Đang làm mới liên kết phát ($attempt/${StreamRetryPolicy.MAX_FETCHES})...",
                    "Refreshing stream URL ($attempt/${StreamRetryPolicy.MAX_FETCHES})..."
                )
                streamRetryJob = viewModelScope.launch { loadWithNewLink(ps, sameQuality = attempt == 1) { ps.positionMs.coerceAtLeast(0L) } }
            }
        }
    }

    private var renewFromMs = 0L

    /** YouTube's links live some hours. A video left open longer needs a new one before it can play or seek. */
    private fun renewExpiredStream(fromMs: Long) {
        renewFromMs = fromMs // moving the bar again while waiting changes only where it starts
        if (streamRetryJob?.isActive == true) return
        val ps = playerEngine.state.value
        val reqId = activeStreamRequestId
        StreamLog.add("link expired: new one for ${fromMs / 1000}s")
        playerEngine.pause()
        _isLoadingStream.value = true
        streamRetryJob = viewModelScope.launch {
            try {
                loadWithNewLink(ps, sameQuality = true) { renewFromMs }
            } finally {
                if (activeStreamRequestId == reqId) _isLoadingStream.value = false
            }
        }
    }

    private suspend fun loadWithNewLink(ps: PlayerUiState, sameQuality: Boolean, fromMs: () -> Long) {
        val retryKind = if (ps.telemetry.hasVideo) MediaKind.VIDEO else streamRetryMediaKind
        val reqId = activeStreamRequestId
        val refetched = extractStreamMedia(
            url = ps.sourceUrl,
            mediaKind = retryKind,
            formatSelector = null,
            forStreaming = true
        )
        if (activeStreamRequestId != reqId) return
        // First the same quality with a new link; if that fails too, the usual choice
        val fresh = refetched.getOrNull()?.firstOrNull()?.let { media ->
            AutoQuality.playing(media, media.formats.firstOrNull { sameQuality && it.formatId == ps.activeFormatId && it.url.isNotBlank() })
        }
        if (fresh == null) {
            val errMsg = refetched.exceptionOrNull()?.message ?: ps.errorMessage.orEmpty()
            _snackbar.value = tr(
                "Làm mới luồng thất bại: $errMsg",
                "Failed to refresh stream: $errMsg"
            )
            return
        }
        val freshVideoUrl = fresh.dashVideoFormat?.url
            ?: fresh.streamUrl.takeIf { it.isNotBlank() }
            ?: fresh.formats.lastOrNull()?.url
            ?: return
        val freshAudioUrl = fresh.dashAudioFormat?.url
        val rawHeaders = fresh.dashVideoFormat?.httpHeaders?.ifEmpty { fresh.httpHeaders }
            ?: fresh.httpHeaders
        val safeHeaders = YtDlpExtractorEngine.sanitizePlaybackHeaders(freshVideoUrl, rawHeaders)
        val selectableFormats = selectableFormatsFor(fresh)
        val resolvedFormatId = fresh.dashVideoFormat?.formatId
            ?: selectableFormats.firstOrNull { it.url == freshVideoUrl }?.formatId
        cachedExtractedMedia = fresh
        cachedExtractedSourceUrl = ps.sourceUrl
        streamLoadSeq++
        val current = playerEngine.state.value
        playerEngine.loadStream(
            streamUrl = freshVideoUrl,
            audioUrl = freshAudioUrl,
            httpHeaders = safeHeaders,
            // Only the link is new: the title may be the user's own, and the site's may count likes
            title = current.title.ifBlank { ps.title }.ifBlank { fresh.title },
            author = current.author.ifBlank { ps.author }.ifBlank { fresh.author },
            description = current.description,
            thumbnailUrl = current.thumbnailUrl.ifBlank { ps.thumbnailUrl }.ifBlank { fresh.thumbnailUrl },
            durationHintMs = fresh.durationMs.takeIf { it > 0L } ?: ps.durationMs,
            isVideo = retryKind != MediaKind.AUDIO,
            sourceUrl = ps.sourceUrl,
            mediaKeyOverride = ps.mediaKey,
            initialPositionMs = fromMs(),
            availableFormats = selectableFormats,
            activeFormatId = resolvedFormatId,
            initialSpeed = current.playbackSpeed,
            initialRotate = current.videoRotate
        )
    }

    private fun startPlaybackHistoryRecorder() {
        viewModelScope.launch {
            var lastKey = ""
            var lastSavedPos = -1L
            var lastSavedTime = 0L
            var wasPlaying = false
            var lastCompleted = false
            var lastSavedSpeed = 1.0f
            var lastSavedRotate = 0

            playerEngine.state.collect { ps ->
                if (!ps.isLoaded || ps.mediaKey.isBlank()) {
                    lastKey = ""
                    lastSavedPos = -1L
                    wasPlaying = false
                    lastCompleted = false
                    lastSavedSpeed = 1.0f
                    lastSavedRotate = 0
                    return@collect
                }
                val now = System.currentTimeMillis()
                val completed = PlaybackCompletionPolicy.isCompleted(ps.positionMs, ps.durationMs)
                val keyChanged = ps.mediaKey != lastKey
                val pausedNow = wasPlaying && !ps.isPlaying
                val seeked = lastSavedPos >= 0L && kotlin.math.abs(ps.positionMs - lastSavedPos) >= 3_000L
                val periodicDue = now - lastSavedTime >= 4_000L
                val completionChanged = completed != lastCompleted
                val speedChanged = kotlin.math.abs(ps.playbackSpeed - lastSavedSpeed) >= 0.01f
                val rotateChanged = ps.videoRotate != lastSavedRotate

                if (keyChanged || pausedNow || seeked || periodicDue || completionChanged || speedChanged || rotateChanged) {
                    lastKey = ps.mediaKey
                    lastSavedPos = ps.positionMs
                    lastSavedTime = now
                    lastCompleted = completed
                    lastSavedSpeed = ps.playbackSpeed
                    lastSavedRotate = ps.videoRotate
                    persistPlaybackSnapshot(ps, now)
                }
                wasPlaying = ps.isPlaying
            }
        }
    }

    private fun persistPlaybackSnapshotAsync(ps: PlayerUiState) {
        if (!ps.isLoaded || ps.mediaKey.isBlank()) return
        val previous = pendingPersistJob
        pendingPersistJob = viewModelScope.launch {
            previous?.join()
            persistPlaybackSnapshot(ps, System.currentTimeMillis())
        }
    }

    private suspend fun persistPlaybackSnapshot(ps: PlayerUiState, nowMillis: Long) {
        if (vault.owns(ps.filePath)) return
        val completed = PlaybackCompletionPolicy.isCompleted(ps.positionMs, ps.durationMs)
        val kind = if (ps.telemetry.hasVideo) MediaKind.VIDEO else MediaKind.AUDIO
        val uriOrUrl = if (ps.isLiveStream) {
            ps.sourceUrl.ifBlank { ps.filePath }
        } else {
            ps.filePath
        }
        if (uriOrUrl.isBlank()) return
        if (ps.isLiveStream && uriOrUrl.startsWith("http")) {
            HqHost.app?.onWatched(
                WatchedItem(uriOrUrl, ps.title, ps.author, ps.thumbnailUrl, ps.positionMs, ps.durationMs, ps.playbackSpeed, ps.videoRotate)
            )
        }
        val existingHist = repository.getPlaybackHistory(ps.mediaKey)
        val keepEdited = existingHist?.isMetadataUserEdited == true
        repository.upsertPlaybackHistory(
            PlaybackHistoryEntity(
                mediaKey = ps.mediaKey,
                title = if (keepEdited) existingHist!!.title else ps.title.ifBlank { uriOrUrl },
                author = if (keepEdited) existingHist!!.author else ps.author,
                thumbnailUrl = if (keepEdited) existingHist!!.thumbnailUrl else ps.thumbnailUrl,
                uriOrUrl = uriOrUrl,
                isStream = ps.isLiveStream,
                mediaKind = kind.name,
                lastPositionMs = ps.positionMs.coerceAtLeast(0L),
                durationMs = ps.durationMs.coerceAtLeast(0L),
                lastPlayedAtMillis = nowMillis,
                isCompleted = completed,
                description = if (keepEdited) existingHist!!.description else ps.description,
                playbackSpeed = ps.playbackSpeed.coerceIn(0.25f, 4.0f),
                videoRotate = ((ps.videoRotate % 360) + 360) % 360,
                isMetadataUserEdited = keepEdited
            )
        )
        if (ps.isLiveStream && ps.sourceUrl.isNotBlank() && cleanedLegacyHistoryKeys.add(ps.mediaKey)) {
            val legacyKeys = MediaUrlCanonicalizer.candidateLookupKeys(ps.sourceUrl)
                .filter { it != ps.mediaKey }
            for (legacyKey in legacyKeys) {
                repository.deletePlaybackHistory(legacyKey)
            }
        }
    }

    /** Settings opens from any page, so Back goes to that page and not to Home. */
    private var settingsOpenedFrom = AppDestination.HOME

    fun navigateTo(destination: AppDestination) {
        val current = _destination.value
        if (destination == AppDestination.SETTINGS && current != AppDestination.ABOUT && current != AppDestination.BACKGROUND_PLAY) {
            settingsOpenedFrom = current
        }
        if (destination == AppDestination.PLAYER && current != AppDestination.PLAYER) {
            _previousDestination.value = current
        } else if (destination != AppDestination.PLAYER) {
            _autoEnterFullscreenPlayer.value = false
        }
        _destination.value = destination
    }

    /** Opens the player that fits what is playing: the record player for music, the video page otherwise. */
    fun openCurrentPlayer() {
        if (music.isActive) {
            music.setPlayerOpen(true)
            navigateTo(AppDestination.MUSIC)
        } else {
            navigateTo(AppDestination.PLAYER)
        }
    }

    fun navigateBackFromPlayer() {
        val snapshot = playerEngine.state.value
        if (snapshot.isLoaded && snapshot.mediaKey.isNotBlank()) {
            persistPlaybackSnapshotAsync(snapshot)
        }
        _autoEnterFullscreenPlayer.value = false
        val target = _previousDestination.value
        // Only the player shows what plays. The web page takes over the position before this is closed
        if (target != AppDestination.PLAYER && target != AppDestination.HOME) playerEngine.closePlayer()
        _destination.value = if (target == AppDestination.PLAYER) AppDestination.HOME else target
    }

    fun closePlayer() {
        cancelPendingStreamLoad()
        val snapshot = playerEngine.state.value
        if (snapshot.isLoaded && snapshot.mediaKey.isNotBlank()) persistPlaybackSnapshotAsync(snapshot)
        playerEngine.closePlayer()
    }

    fun navigateBack() {
        when (_destination.value) {
            AppDestination.PLAYER -> navigateBackFromPlayer()
            AppDestination.ABOUT, AppDestination.BACKGROUND_PLAY -> _destination.value = AppDestination.SETTINGS
            AppDestination.HOME -> Unit
            AppDestination.SETTINGS -> _destination.value = settingsOpenedFrom
            else -> {
                _autoEnterFullscreenPlayer.value = false
                _destination.value = AppDestination.HOME
            }
        }
    }

    fun setHomeFilter(filter: HomeFilter) {
        _homeFilter.value = filter
    }

    fun setQueueTab(tab: QueueTab) {
        _queueTab.value = tab
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setSortOrder(order: SortOrder) {
        _sortOrder.value = order
    }

    fun clearSnackbar() {
        _snackbar.value = null
    }

    fun consumeAutoOpenAbCutter() {
        _autoOpenAbCutter.value = false
    }

    fun consumeAutoEnterFullscreenPlayer() {
        _autoEnterFullscreenPlayer.value = false
    }

    private fun cancelPendingStreamLoad() {
        videoQueue = null
        activeStreamRequestId++
        streamJob?.cancel()
        streamRetryJob?.cancel()
        streamRetryCount = 0
        streamLoadSeq++
        _isLoadingStream.value = false
        _loadingStreamPreview.value = null
        _autoEnterFullscreenPlayer.value = false
    }

    fun openQuickAddSheet(
        prefillUrl: String = "",
        enableCut: Boolean = false,
        openedFromShare: Boolean = false
    ) {
        val defaultThreads = uiState.value.settings.defaultThreads
        autoProbeJob?.cancel()
        probeJob?.cancel()
        lastAutoProbedUrl = ""
        _quickAdd.value = QuickAddSheetState(
            isVisible = true,
            openedFromShare = openedFromShare,
            urlInput = prefillUrl,
            titleInput = "",
            threadCount = defaultThreads,
            enableCutRange = enableCut
        )
        if (isValidProbeUrl(prefillUrl)) {
            lastAutoProbedUrl = prefillUrl.trim()
            probeQuickAddUrl()
        }
    }

    fun dismissQuickAddSheet() {
        autoProbeJob?.cancel()
        probeJob?.cancel()
        _quickAdd.update { it.copy(isVisible = false, isProbing = false, openedFromShare = false) }
    }

    /** The + button: a link already in the clipboard goes straight into the box. */
    fun openQuickAddFromClipboard(clip: String) {
        openQuickAddSheet(prefillUrl = if (isValidProbeUrl(clip)) UrlSanitizer.sanitizeHttpUrl(clip).orEmpty() else "")
    }

    /** False when the text holds no link. */
    fun handleSharedText(sharedText: String): Boolean {
        val sanitized = UrlSanitizer.sanitizeHttpUrl(sharedText) ?: return false
        openQuickAddSheet(prefillUrl = sanitized, openedFromShare = true)
        return true
    }

    private var downloadHandOver: Job? = null

    /** A screen that closes right after Download would otherwise take the download with it. */
    suspend fun awaitDownloadsHandedOver() { downloadHandOver?.join() }

    private fun isValidProbeUrl(raw: String): Boolean {
        val sanitized = UrlSanitizer.sanitizeHttpUrl(raw) ?: return false
        val host = sanitized.substringAfter("://").substringBefore("/").substringBefore("?").trim()
        return host.contains('.') && host.length >= 4
    }

    fun updateQuickAddUrl(url: String, autoProbeImmediately: Boolean = false) {
        val trimmed = url.trim()
        val urlChanged = trimmed != _quickAdd.value.urlInput.trim()
        if (urlChanged) {
            autoProbeJob?.cancel()
            probeJob?.cancel()
            lastAutoProbedUrl = ""
        }
        _quickAdd.update {
            it.copy(
                urlInput = url,
                pageTitle = if (urlChanged) "" else it.pageTitle,
                pageAuthor = if (urlChanged) "" else it.pageAuthor,
                probeSummary = if (urlChanged) null else it.probeSummary,
                isProbing = if (urlChanged) false else it.isProbing,
                probeError = null,
                isTitleUserEdited = if (urlChanged) false else it.isTitleUserEdited
            )
        }
        if (isValidProbeUrl(trimmed) && (autoProbeImmediately || trimmed != lastAutoProbedUrl)) {
            autoProbeJob?.cancel()
            autoProbeJob = viewModelScope.launch {
                if (!autoProbeImmediately) {
                    delay(450L)
                }
                if (_quickAdd.value.urlInput.trim() == trimmed && _quickAdd.value.isVisible) {
                    lastAutoProbedUrl = trimmed
                    probeQuickAddUrl()
                }
            }
        }
    }

    fun updateQuickAddTitle(title: String) = _quickAdd.update {
        it.copy(
            titleInput = title,
            isTitleUserEdited = true,
            fileNameInput = if (!it.isFileNameUserEdited) title else it.fileNameInput
        )
    }

    fun resetQuickAddTitle() = _quickAdd.update {
        if (it.originalProbedTitle.isNotBlank()) {
            it.copy(
                titleInput = it.originalProbedTitle,
                isTitleUserEdited = false,
                fileNameInput = if (!it.isFileNameUserEdited) it.originalProbedTitle else it.fileNameInput
            )
        } else it
    }

    fun updateQuickAddDescription(description: String) = _quickAdd.update {
        it.copy(descriptionInput = description, isDescriptionUserEdited = true)
    }

    fun updateQuickAddFileName(fileName: String) = _quickAdd.update {
        it.copy(fileNameInput = fileName, isFileNameUserEdited = true)
    }

    fun resetQuickAddFileName() = _quickAdd.update {
        it.copy(
            fileNameInput = it.titleInput.ifBlank { it.originalProbedTitle },
            isFileNameUserEdited = false
        )
    }

    fun updateQuickAddMediaKind(kind: MediaKind) = _quickAdd.update { it.copy(mediaKind = kind) }
    fun updateQuickAddSelectedFormat(formatId: String?) = _quickAdd.update { it.copy(selectedFormatId = formatId) }
    fun updateQuickAddSelectedAudioFormat(formatId: String?) = _quickAdd.update { it.copy(selectedAudioFormatId = formatId) }
    fun updateQuickAddThreads(threads: Int) = _quickAdd.update { it.copy(threadCount = threads.coerceIn(1, 8)) }
    fun updateQuickAddEnableCut(enabled: Boolean) = _quickAdd.update { it.copy(enableCutRange = enabled) }
    fun updateQuickAddCutStart(sec: String) = _quickAdd.update { it.copy(cutStartSec = sec) }
    fun updateQuickAddCutEnd(sec: String) = _quickAdd.update { it.copy(cutEndSec = sec) }

    fun probeQuickAddUrl() {
        val url = _quickAdd.value.urlInput.trim()
        if (!isValidProbeUrl(url)) {
            _quickAdd.update {
                it.copy(
                    probeError = tr(
                        "Vui lòng nhập đường dẫn hợp lệ bắt đầu bằng http:// hoặc https://",
                        "Please enter a valid URL starting with http:// or https://"
                    )
                )
            }
            return
        }
        lastAutoProbedUrl = url
        probeJob?.cancel()
        probeJob = viewModelScope.launch {
            _quickAdd.update {
                it.copy(
                    isProbing = true,
                    probeError = null,
                    probeSummary = null,
                    availableFormats = emptyList(),
                    selectedFormatId = null,
                    selectedAudioFormatId = null
                )
            }

            // Use embedded yt-dlp extraction for web pages; direct HTTP probe for direct media files
            if (!YtDlpExtractorEngine.looksLikeDirectMediaUrl(url)) {
                val extracted = lookUpLink(url, _quickAdd.value.mediaKind).answer.await()
                if (_quickAdd.value.urlInput.trim() != url || !_quickAdd.value.isVisible) return@launch
                val firstItem = extracted.getOrNull()?.firstOrNull()
                if (firstItem != null) {
                    val selectable = firstItem.formats
                        .filter { it.url.isNotBlank() && (it.hasVideo || it.hasAudio) }
                        .sortedByDescending { (it.height ?: 0) * 10_000 + (it.tbr?.toInt() ?: 0) }
                    val durText = if (firstItem.durationMs > 0L) {
                        "${CutRangeValidator.formatTimestamp(firstItem.durationMs)} • "
                    } else ""
                    val dashTag = if (firstItem.isDash) "DASH (FFmpeg mux)" else firstItem.ext.uppercase()
                    val resolvedTitle = _quickAdd.value.pageTitle.ifBlank { firstItem.title.trim() }
                    _quickAdd.update {
                        if (it.urlInput.trim() != url || !it.isVisible) return@update it
                        it.copy(
                            isProbing = false,
                            titleInput = if (!it.isTitleUserEdited || it.titleInput.isBlank()) {
                                resolvedTitle
                            } else {
                                it.titleInput
                            },
                            fileNameInput = if (!it.isFileNameUserEdited || it.fileNameInput.isBlank()) {
                                resolvedTitle
                            } else {
                                it.fileNameInput
                            },
                            originalProbedTitle = resolvedTitle,
                            thumbnailUrl = firstItem.thumbnailUrl,
                            probedAuthor = it.pageAuthor.ifBlank { firstItem.author },
                            probedDurationMs = firstItem.durationMs,
                            availableFormats = selectable,
                            probeSummary = tr(
                                "yt-dlp • ${durText}${selectable.size} định dạng • $dashTag",
                                "yt-dlp • ${durText}${selectable.size} formats • $dashTag"
                            )
                        )
                    }
                    return@launch
                }
            }

            downloadEngine.probeUrl(url)
                .onSuccess { info ->
                    if (_quickAdd.value.urlInput.trim() != url || !_quickAdd.value.isVisible) return@onSuccess
                    val rangeText = if (info.acceptRanges) {
                        tr("Hỗ trợ đa luồng Range", "Multi-segment Range supported")
                    } else {
                        tr("Luồng đơn", "Single stream")
                    }
                    val sizeText = if (info.contentLength > 0) {
                        FormatUtils.formatBytes(info.contentLength)
                    } else {
                        tr("Chưa rõ dung lượng", "Unknown size")
                    }
                    val resolvedTitle = _quickAdd.value.pageTitle.ifBlank { info.title.trim() }
                    _quickAdd.update {
                        if (it.urlInput.trim() != url || !it.isVisible) return@update it
                        it.copy(
                            isProbing = false,
                            titleInput = if (!it.isTitleUserEdited || it.titleInput.isBlank()) {
                                resolvedTitle
                            } else {
                                it.titleInput
                            },
                            fileNameInput = if (!it.isFileNameUserEdited || it.fileNameInput.isBlank()) {
                                resolvedTitle
                            } else {
                                it.fileNameInput
                            },
                            originalProbedTitle = resolvedTitle,
                            mediaKind = info.suggestedKind,
                            probeSummary = "$sizeText • ${info.mimeType} • $rangeText"
                        )
                    }
                }
                .onFailure { err ->
                    if (_quickAdd.value.urlInput.trim() != url || !_quickAdd.value.isVisible) return@onFailure
                    _quickAdd.update {
                        if (it.urlInput.trim() != url || !it.isVisible) return@update it
                        it.copy(
                            isProbing = false,
                            probeError = tr(
                                "Không dò được trực tiếp (sẽ tự trích xuất bằng yt-dlp khi tải): ${err.message}",
                                "Direct probe failed (will extract via yt-dlp on download): ${err.message}"
                            )
                        )
                    }
                }
        }
    }

    fun onQuickAddSavedListChange(name: String) = _quickAdd.update { it.copy(savedList = name) }

    fun submitQuickAddDownload() {
        val form = _quickAdd.value
        val url = form.urlInput.trim()
        if (!isValidProbeUrl(url)) {
            _quickAdd.update { it.copy(probeError = tr("Đường dẫn chưa hợp lệ", "Invalid URL")) }
            return
        }

        val cutPlan = if (form.enableCutRange) {
            val startMs = (form.cutStartSec.toLongOrNull() ?: 0L) * 1000L
            val endMs = (form.cutEndSec.toLongOrNull() ?: 30L) * 1000L
            CutRangeValidator.validate(startMs, endMs, 0L).getOrNull()
        } else null

        val selectedFormat = form.availableFormats.firstOrNull { it.formatId == form.selectedFormatId }
        val selectedSound = form.availableFormats.firstOrNull { it.formatId == form.selectedAudioFormatId }
        val effectiveFormatSelector = QuickAddFormats.selector(form.mediaKind, selectedFormat, selectedSound)

        val ytDlpCmd = YtDlpCommandBuilder.buildExtractCommand(
            url = url,
            mediaKind = form.mediaKind,
            threads = form.threadCount,
            cutPlan = cutPlan,
            formatSelector = effectiveFormatSelector
        )
        val ext = if (form.mediaKind == MediaKind.AUDIO) "m4a" else "mp4"
        val host = url.substringAfter("://").substringBefore("/").substringBefore("?").trim()
        val fallbackTitle = if (YtDlpExtractorEngine.looksLikeDirectMediaUrl(url)) {
            FormatUtils.extractTitleFromUrl(url)
        } else {
            if (host.isNotBlank()) AppText.t("Tệp từ $host", "File from $host") else "YoutubeRust Media"
        }
        val title = form.titleInput.trim()
            .ifBlank { form.originalProbedTitle.trim() }
            .ifBlank { fallbackTitle }
            .ifBlank { "YoutubeRust Media" }
        val desc = form.descriptionInput.trim()
        val fileBaseName = form.fileNameInput.trim().ifBlank { title }
        val safeFileName = FormatUtils.sanitizeFileName(
            title = fileBaseName,
            ext = ext,
            suffix = (System.currentTimeMillis() % 10000).toString()
        )
        val outFile = File(downloadEngine.downloadsDir(), safeFileName)
        val author = form.probedAuthor.takeIf { it.isNotBlank() && it != "Unknown" }
            ?: url.substringAfter("://").substringBefore("/").ifBlank { AppText.t("Trực tiếp", "Live") }

        val task = DownloadTaskEntity(
            url = url,
            title = title,
            author = author,
            mediaKind = form.mediaKind.name,
            status = DownloadStatus.QUEUED.name,
            threadCount = form.threadCount,
            durationMs = form.probedDurationMs,
            localPath = outFile.absolutePath,
            mimeType = if (form.mediaKind == MediaKind.AUDIO) "audio/mp4" else "video/mp4",
            thumbnailUrl = form.thumbnailUrl,
            cutStartMs = cutPlan?.startMs,
            cutEndMs = cutPlan?.endMs,
            ytDlpCommand = ytDlpCmd
        )

        // A list holds saved links, so a download put in one is saved too
        if (!form.savedList.isNullOrBlank()) {
            HqHost.app?.onSaved(WatchedItem(url, title, author, form.thumbnailUrl, 0L, form.probedDurationMs, 1f, 0), true, form.savedList)
        }

        viewModelScope.launch {
            val newId = repository.insertTask(task)
            if (form.isTitleUserEdited || desc.isNotBlank()) {
                repository.upsertPlaybackHistory(
                    PlaybackHistoryEntity(
                        mediaKey = outFile.absolutePath,
                        title = title,
                        author = author,
                        thumbnailUrl = form.thumbnailUrl,
                        uriOrUrl = outFile.absolutePath,
                        isStream = false,
                        mediaKind = form.mediaKind.name,
                        lastPositionMs = 0L,
                        durationMs = form.probedDurationMs,
                        lastPlayedAtMillis = System.currentTimeMillis(),
                        isCompleted = true,
                        description = desc,
                        isMetadataUserEdited = true
                    )
                )
            }
            dismissQuickAddSheet()
            startDownloadTask(newId)
            _snackbar.value = tr(
                "Đã thêm \"$title\" vào hàng đợi nền (${form.threadCount} luồng)",
                "Added \"$title\" to download queue (${form.threadCount} threads)"
            )
        }
    }

    /**
     * Extracts live stream URLs via embedded `yt-dlp` (or plays direct media URLs),
     * saves/upserts the entry into `stream_bookmarks` (Trực tuyến tab), and
     * streams immediately inside `RustPlayerScreen` via Rust Core + `libmpv` FFI.
     */
    /**
     * Save the link directly to Saved Streams without downloading.
     */
    fun saveQuickAddUrl() {
        val form = _quickAdd.value
        val url = UrlSanitizer.sanitizeHttpUrl(form.urlInput)
        if (url == null) {
            _quickAdd.update {
                it.copy(
                    probeError = tr(
                        "Đường dẫn chưa hợp lệ để lưu",
                        "Invalid URL to save"
                    )
                )
            }
            return
        }
        val fallbackTitle = form.titleInput.trim()
            .ifBlank { form.originalProbedTitle.trim() }
            .ifBlank { FormatUtils.extractTitleFromUrl(url) }
            .ifBlank { AppText.t("Liên kết đã lưu", "Saved link") }
        val fallbackAuthor = form.probedAuthor.takeIf { it.isNotBlank() && it != "Unknown" }
            ?: url.substringAfter("://").substringBefore("/").ifBlank { "Web" }
        val desc = form.descriptionInput.trim()
        val isUserMetaEdit = form.isTitleUserEdited || form.isDescriptionUserEdited || desc.isNotBlank()
        viewModelScope.launch {
            val id = repository.upsertStreamBookmark(
                url = url,
                title = fallbackTitle,
                author = fallbackAuthor,
                thumbnailUrl = form.thumbnailUrl,
                durationMs = form.probedDurationMs,
                description = desc.ifBlank { null },
                isUserEdit = isUserMetaEdit
            )
            repository.setStreamBookmarkSaved(id, true)
            HqHost.app?.onSaved(WatchedItem(url, fallbackTitle, fallbackAuthor, form.thumbnailUrl, 0L, form.probedDurationMs, 1f, 0), true, form.savedList)
            dismissQuickAddSheet()
            _snackbar.emit(tr("Đã lưu vào mục Đã lưu", "Saved to Saved Links"))
        }
    }

    /** The video on the YouTube page goes on here, as the page shows it. */
    fun playWebVideo(video: WebVideo) {
        _quickAdd.value = QuickAddSheetState(
            urlInput = video.url,
            titleInput = video.title,
            originalProbedTitle = video.title,
            descriptionInput = "",
            thumbnailUrl = video.thumbnailUrl,
            probedAuthor = video.author,
            probedDurationMs = video.durationMs,
            pageTitle = video.title,
            pageAuthor = video.author
        )
        runCatching { com.example.data.model.VideoEffect.valueOf(video.effect) }.onSuccess(::setVideoEffect)
        val ambilight = uiState.value.settings.ambilight
        val asOnThePage = ambilight.copy(
            alEnabled = video.ambilight ?: ambilight.alEnabled,
            autoCropBlackBars = video.cropBlackBars ?: ambilight.autoCropBlackBars
        )
        if (asOnThePage != ambilight) updateAmbilightConfig(asOnThePage)
        streamQuickAddUrl(video)
        // Back leads to the page it came from, whatever was open here before
        _previousDestination.value = AppDestination.HOME
    }

    val library = LibraryController(viewModelScope)

    /** From the history or the saved videos, where Back leads again. */
    fun playFromLibrary(item: LibraryItem) {
        val cameFrom = _destination.value
        HqHost.app?.pauseWebVideo()
        viewModelScope.launch {
            val position = withContext(Dispatchers.IO) { HqHost.app?.lastPositionMs(item.url) } ?: 0L
            playWebVideo(WebVideo(item.url, item.title, item.author, "", item.thumbnailUrl, position, item.durationMs, item.speed, item.rotate))
            _previousDestination.value = cameFrom
        }
    }

    fun editLibraryItem(item: LibraryItem, title: String, author: String, thumbnailUrl: String) {
        val newTitle = title.trim().ifBlank { item.title }
        val newAuthor = author.trim()
        val cover = thumbnailUrl.trim().ifBlank { item.thumbnailUrl }
        library.change { it.edit(item.url, newTitle, newAuthor, cover) }
        viewModelScope.launch {
            repository.upsertStreamBookmark(
                url = item.url, title = newTitle, author = newAuthor, thumbnailUrl = cover, durationMs = item.durationMs, isUserEdit = true
            )
        }
    }

    private var lastStream: Pair<QuickAddSheetState, WebVideo?>? = null

    /** The same video once more, with a new link. */
    fun retryStream() {
        val (form, web) = lastStream ?: return
        LinkLookups.forget(form.urlInput.trim())
        _quickAdd.value = form
        val cameFrom = _previousDestination.value
        streamQuickAddUrl(web?.copy(positionMs = playerEngine.state.value.positionMs.takeIf { it > 0L } ?: web.positionMs))
        _previousDestination.value = cameFrom
    }

    /** What the share sheet held when Play was pressed there. */
    fun playSharedSheet(form: QuickAddSheetState) {
        _quickAdd.value = form
        streamQuickAddUrl()
    }

    fun openDownloadForWebVideo(video: WebVideo) {
        openQuickAddSheet(prefillUrl = video.url)
        _quickAdd.update {
            it.copy(
                titleInput = video.title,
                originalProbedTitle = video.title,
                fileNameInput = video.title,
                thumbnailUrl = video.thumbnailUrl,
                probedAuthor = video.author,
                probedDurationMs = video.durationMs,
                pageTitle = video.title,
                pageAuthor = video.author
            )
        }
    }

    fun streamQuickAddUrl(web: WebVideo? = null) {
        val form = _quickAdd.value
        val url = form.urlInput.trim()
        if (!isValidProbeUrl(url)) {
            _quickAdd.update {
                it.copy(
                    probeError = tr(
                        "Đường dẫn chưa hợp lệ để phát trực tiếp",
                        "Invalid URL for live streaming"
                    )
                )
            }
            return
        }
        lastStream = form.copy(isVisible = false) to web
        val userEditedTitle = form.titleInput.trim().takeIf { form.isTitleUserEdited && it.isNotBlank() }
        val userDesc = form.descriptionInput.trim()
        val userEditedQuickAdd = form.isTitleUserEdited || form.isDescriptionUserEdited || userDesc.isNotBlank()
        val fallbackTitle = form.titleInput.trim()
            .ifBlank { form.originalProbedTitle.trim() }
            .ifBlank { FormatUtils.extractTitleFromUrl(url) }
            .ifBlank { AppText.t("Luồng trực tuyến", "Online stream") }
        val fallbackAuthor = form.probedAuthor.takeIf { it.isNotBlank() && it != "Unknown" }
            ?: url.substringAfter("://").substringBefore("/").ifBlank { "Live Stream" }
        val initialThumb = form.thumbnailUrl
        val initialDuration = form.probedDurationMs
        val shouldAutoFullscreen = QuickAddFullscreenPolicy.shouldAutoEnterFullscreenOnStream(
            openedFromShare = form.openedFromShare,
            mediaKind = form.mediaKind
        )

        val requestId = ++activeStreamRequestId
        streamJob?.cancel()
        streamRetryJob?.cancel()
        streamRetryCount = 0
        streamLoadSeq++
        streamRetryMediaKind = form.mediaKind
        _autoEnterFullscreenPlayer.value = shouldAutoFullscreen
        _isLoadingStream.value = true
        _loadingStreamPreview.value = LoadingStreamPreview(
            title = fallbackTitle,
            author = fallbackAuthor,
            thumbnailUrl = initialThumb
        )
        playerEngine.closeForNext(fallbackTitle, fallbackAuthor, initialThumb)
        dismissQuickAddSheet()
        navigateTo(AppDestination.PLAYER)

        streamJob = viewModelScope.launch {
            try {
                if (YtDlpExtractorEngine.looksLikeDirectMediaUrl(url)) {
                    val canonicalKey = MediaUrlCanonicalizer.resolveCanonicalMediaKey(url, null)
                    val canonicalPlayableUrl = MediaUrlCanonicalizer.resolveCanonicalPlayableUrl(url, null)
                    val savedDirect = resolveSavedPlaybackState(url, extraCandidateKeys = listOf(canonicalKey))
                    repository.upsertStreamBookmark(
                        url = canonicalPlayableUrl,
                        title = fallbackTitle,
                        author = fallbackAuthor,
                        thumbnailUrl = initialThumb,
                        durationMs = initialDuration,
                        isBroken = false,
                        lastError = null,
                        canonicalKey = canonicalKey,
                        alternateUrls = listOf(url),
                        description = if (userEditedQuickAdd) userDesc else null,
                        isUserEdit = userEditedQuickAdd
                    )
                    if (userEditedQuickAdd) {
                        repository.upsertPlaybackHistory(
                            PlaybackHistoryEntity(
                                mediaKey = canonicalKey,
                                title = fallbackTitle,
                                author = savedDirect?.author?.ifBlank { fallbackAuthor } ?: fallbackAuthor,
                                thumbnailUrl = initialThumb.ifBlank { savedDirect?.thumbnailUrl.orEmpty() },
                                uriOrUrl = canonicalPlayableUrl,
                                isStream = true,
                                mediaKind = form.mediaKind.name,
                                lastPositionMs = savedDirect?.lastPositionMs ?: 0L,
                                durationMs = initialDuration.takeIf { it > 0L } ?: (savedDirect?.durationMs ?: 0L),
                                lastPlayedAtMillis = System.currentTimeMillis(),
                                isCompleted = savedDirect?.isCompleted ?: false,
                                description = userDesc,
                                playbackSpeed = savedDirect?.playbackSpeed ?: 1.0f,
                                videoRotate = savedDirect?.videoRotate ?: 0,
                                isMetadataUserEdited = true
                            )
                        )
                    }
                    val resumePos = resolveResumePositionMs(rawUrl = url)
                    ensureActive()
                    if (activeStreamRequestId != requestId) return@launch
                    playerEngine.loadStream(
                        streamUrl = url,
                        audioUrl = null,
                        httpHeaders = emptyMap(),
                        title = fallbackTitle,
                        author = fallbackAuthor,
                        thumbnailUrl = initialThumb,
                        durationHintMs = initialDuration,
                        isVideo = form.mediaKind != MediaKind.AUDIO,
                        sourceUrl = canonicalPlayableUrl,
                        mediaKeyOverride = canonicalKey,
                        initialPositionMs = resumePos,
                        initialSpeed = savedDirect?.playbackSpeed,
                        initialRotate = savedDirect?.videoRotate ?: 0
                    )
                    return@launch
                }

                val extracted = lookedUpMedia(url, form.mediaKind)
                    ?.let { Result.success(listOf(it)) }
                    ?: extractStreamMedia(
                        url = url,
                        mediaKind = form.mediaKind,
                        forStreaming = true
                    )
                ensureActive()
                if (activeStreamRequestId != requestId) return@launch
                val items = extracted.getOrNull()
                if (items != null && items.isNotEmpty()) {
                    val f = items.first()
                    val host = runCatching { java.net.URI(f.streamUrl).host }.getOrNull().orEmpty()
                    android.util.Log.d(
                        "FerroPlayer",
                        "extractStreamMedia ok count=${items.size} title=${f.title.take(40)} host=$host isDash=${f.isDash} formats=${f.formats.size}"
                    )
                } else {
                    android.util.Log.d(
                        "FerroPlayer",
                        "extractStreamMedia failed err=${extracted.exceptionOrNull()?.message}"
                    )
                }
                val first = items?.firstOrNull()
                if (first == null) {
                    val errMsg = extracted.exceptionOrNull()?.message ?: AppText.t("Không trích xuất được luồng từ yt-dlp", "yt-dlp could not extract a stream")
                    val canonicalKey = MediaUrlCanonicalizer.resolveCanonicalMediaKey(url, null)
                    val canonicalPlayableUrl = MediaUrlCanonicalizer.resolveCanonicalPlayableUrl(url, null)
                    repository.upsertStreamBookmark(
                        url = canonicalPlayableUrl,
                        title = fallbackTitle,
                        author = fallbackAuthor,
                        thumbnailUrl = initialThumb,
                        durationMs = initialDuration,
                        isBroken = true,
                        lastError = errMsg,
                        canonicalKey = canonicalKey,
                        alternateUrls = listOf(url),
                        description = userDesc.takeIf { userEditedQuickAdd },
                        isUserEdit = userEditedQuickAdd
                    )
                    val savedState = resolveSavedPlaybackState(url, extraCandidateKeys = listOf(canonicalKey))
                    val resumePos = resolveResumePositionMs(rawUrl = url)
                    ensureActive()
                    if (activeStreamRequestId != requestId) return@launch
                    // Fall back to direct URL attempt in libmpv (supports HLS/DASH/RTSP directly)
                    playerEngine.loadStream(
                        streamUrl = url,
                        audioUrl = null,
                        httpHeaders = emptyMap(),
                        title = fallbackTitle,
                        author = fallbackAuthor,
                        description = userDesc,
                        thumbnailUrl = initialThumb,
                        durationHintMs = initialDuration,
                        isVideo = form.mediaKind != MediaKind.AUDIO,
                        sourceUrl = canonicalPlayableUrl,
                        mediaKeyOverride = canonicalKey,
                        initialPositionMs = resumePos,
                        initialSpeed = web?.speed ?: savedState?.playbackSpeed,
                        initialRotate = web?.rotate ?: savedState?.videoRotate ?: 0
                    )
                    return@launch
                }

                val canonicalKey = MediaUrlCanonicalizer.resolveCanonicalMediaKey(url, first)
                val canonicalPlayableUrl = MediaUrlCanonicalizer.resolveCanonicalPlayableUrl(url, first)
                val existingBookmark = repository.getStreamBookmarkByUrl(canonicalPlayableUrl, canonicalKey = canonicalKey)
                    ?: repository.getStreamBookmarkByUrl(url, canonicalKey = canonicalKey)
                val savedState = resolveSavedPlaybackState(url, extracted = first, extraCandidateKeys = listOf(canonicalKey))
                val keepUserMeta = userEditedQuickAdd ||
                    existingBookmark?.isMetadataUserEdited == true ||
                    savedState?.isMetadataUserEdited == true
                val resolvedTitle = when {
                    userEditedTitle != null -> userEditedTitle
                    existingBookmark?.isMetadataUserEdited == true -> existingBookmark.title
                    savedState?.isMetadataUserEdited == true -> savedState.title
                    !web?.title.isNullOrBlank() -> web!!.title
                    else -> first.title.ifBlank { fallbackTitle }
                }
                val resolvedAuthor = when {
                    existingBookmark?.isMetadataUserEdited == true -> existingBookmark.author
                    savedState?.isMetadataUserEdited == true -> savedState.author
                    !web?.author.isNullOrBlank() -> web!!.author
                    else -> first.author.ifBlank { fallbackAuthor }
                }
                val resolvedThumb = when {
                    existingBookmark?.isMetadataUserEdited == true -> existingBookmark.thumbnailUrl
                    savedState?.isMetadataUserEdited == true -> savedState.thumbnailUrl
                    else -> first.thumbnailUrl.ifBlank { initialThumb }
                }
                val resolvedDesc = when {
                    form.isDescriptionUserEdited || userDesc.isNotBlank() -> userDesc
                    existingBookmark?.isMetadataUserEdited == true -> existingBookmark.description
                    savedState?.isMetadataUserEdited == true -> savedState.description
                    !web?.description.isNullOrBlank() -> web!!.description
                    else -> existingBookmark?.description.orEmpty()
                }
                val resolvedDuration = first.durationMs.takeIf { it > 0L } ?: initialDuration

                repository.upsertStreamBookmark(
                    url = canonicalPlayableUrl,
                    title = resolvedTitle,
                    author = resolvedAuthor,
                    thumbnailUrl = resolvedThumb,
                    durationMs = resolvedDuration,
                    isBroken = false,
                    lastError = null,
                    canonicalKey = canonicalKey,
                    alternateUrls = listOf(url, first.webpageUrl),
                    description = if (keepUserMeta) resolvedDesc else null,
                    isUserEdit = userEditedQuickAdd
                )
                if (userEditedQuickAdd) {
                    repository.upsertPlaybackHistory(
                        PlaybackHistoryEntity(
                            mediaKey = canonicalKey,
                            title = resolvedTitle,
                            author = resolvedAuthor,
                            thumbnailUrl = resolvedThumb,
                            uriOrUrl = canonicalPlayableUrl,
                            isStream = true,
                            mediaKind = form.mediaKind.name,
                            lastPositionMs = savedState?.lastPositionMs ?: 0L,
                            durationMs = resolvedDuration,
                            lastPlayedAtMillis = System.currentTimeMillis(),
                            isCompleted = savedState?.isCompleted ?: false,
                            description = resolvedDesc,
                            playbackSpeed = savedState?.playbackSpeed ?: 1.0f,
                            videoRotate = savedState?.videoRotate ?: 0,
                            isMetadataUserEdited = true
                        )
                    )
                }
                val resumePos = web?.positionMs ?: HqHost.app?.lastPositionMs(url) ?: resolveResumePositionMs(rawUrl = url, extracted = first)
                ensureActive()
                if (activeStreamRequestId != requestId) return@launch

                val videoUrl = first.dashVideoFormat?.url
                    ?: first.streamUrl.takeIf { it.isNotBlank() }
                    ?: first.formats.lastOrNull()?.url
                    ?: url
                val audioUrl = first.dashAudioFormat?.url
                val rawHeaders = first.dashVideoFormat?.httpHeaders?.ifEmpty { first.httpHeaders }
                    ?: first.httpHeaders
                val headers = YtDlpExtractorEngine.sanitizePlaybackHeaders(videoUrl, rawHeaders)
                val selectableFormats = selectableFormatsFor(first)
                val resolvedFormatId = first.dashVideoFormat?.formatId
                    ?: selectableFormats.firstOrNull { it.url == videoUrl }?.formatId
                cachedExtractedMedia = first
                cachedExtractedSourceUrl = canonicalPlayableUrl
                _autoQuality.value = autoIsDefault() && form.mediaKind != MediaKind.AUDIO

                playerEngine.loadStream(
                    streamUrl = videoUrl,
                    audioUrl = audioUrl,
                    httpHeaders = headers,
                    title = resolvedTitle,
                    author = resolvedAuthor,
                    thumbnailUrl = resolvedThumb,
                    durationHintMs = resolvedDuration,
                    isVideo = form.mediaKind != MediaKind.AUDIO,
                    sourceUrl = canonicalPlayableUrl,
                    mediaKeyOverride = canonicalKey,
                    initialPositionMs = resumePos,
                    availableFormats = selectableFormats,
                    activeFormatId = resolvedFormatId,
                    description = resolvedDesc,
                    initialSpeed = web?.speed ?: savedState?.playbackSpeed,
                    initialRotate = web?.rotate ?: savedState?.videoRotate ?: 0
                )
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } catch (err: Throwable) {
                if (activeStreamRequestId == requestId) {
                    _snackbar.value = tr(
                        "Không thể phát luồng: ${err.message}",
                        "Unable to play stream: ${err.message}"
                    )
                }
            } finally {
                if (activeStreamRequestId == requestId) {
                    _isLoadingStream.value = false
                    _loadingStreamPreview.value = null
                    if (!playerEngine.state.value.isLoaded) {
                        _autoEnterFullscreenPlayer.value = false
                    }
                }
            }
        }
    }

    fun playStreamBookmark(bookmark: StreamBookmarkEntity, initialPositionMs: Long = 0L) {
        cancelPendingStreamLoad()
        val url = bookmark.url.trim()
        val requestId = ++activeStreamRequestId
        _isLoadingStream.value = true
        _loadingStreamPreview.value = LoadingStreamPreview(
            title = bookmark.title,
            author = bookmark.author,
            thumbnailUrl = bookmark.thumbnailUrl
        )
        if (playerEngine.state.value.isLoaded) {
            persistPlaybackSnapshotAsync(playerEngine.state.value)
        }
        playerEngine.closeForNext(bookmark.title, bookmark.author, bookmark.thumbnailUrl)
        navigateTo(AppDestination.PLAYER)

        streamJob = viewModelScope.launch {
            try {
                if (YtDlpExtractorEngine.looksLikeDirectMediaUrl(url)) {
                    val canonicalKey = MediaUrlCanonicalizer.resolveCanonicalMediaKey(url, null)
                    val canonicalPlayableUrl = MediaUrlCanonicalizer.resolveCanonicalPlayableUrl(url, null)
                    if (bookmark.id > 0L) {
                        repository.updateStreamBookmarkBroken(bookmark.id, false, null)
                    } else {
                        repository.upsertStreamBookmark(
                            url = canonicalPlayableUrl,
                            title = bookmark.title,
                            author = bookmark.author,
                            thumbnailUrl = bookmark.thumbnailUrl,
                            durationMs = bookmark.durationMs,
                            isBroken = false,
                            lastError = null,
                            canonicalKey = canonicalKey,
                            alternateUrls = listOf(url)
                        )
                    }
                    val savedState = resolveSavedPlaybackState(url, extraCandidateKeys = listOf(canonicalKey))
                    val resumePos = resolveResumePositionMs(
                        rawUrl = url,
                        explicitInitialPositionMs = initialPositionMs
                    )
                    ensureActive()
                    if (activeStreamRequestId != requestId) return@launch
                    playerEngine.loadStream(
                        streamUrl = url,
                        audioUrl = null,
                        httpHeaders = emptyMap(),
                        title = bookmark.title,
                        author = bookmark.author,
                        thumbnailUrl = bookmark.thumbnailUrl,
                        durationHintMs = bookmark.durationMs,
                        isVideo = true,
                        sourceUrl = canonicalPlayableUrl,
                        mediaKeyOverride = canonicalKey,
                        initialPositionMs = resumePos,
                        initialSpeed = savedState?.playbackSpeed,
                        initialRotate = savedState?.videoRotate ?: 0
                    )
                    return@launch
                }

                val extracted = extractStreamMedia(url, MediaKind.VIDEO, forStreaming = true)
                ensureActive()
                if (activeStreamRequestId != requestId) return@launch
                val first = extracted.getOrNull()?.firstOrNull()
                if (first == null) {
                    val errMsg = extracted.exceptionOrNull()?.message
                        ?: tr("Không thể trích xuất luồng yt-dlp", "Failed to extract stream with yt-dlp")
                    if (bookmark.id > 0L) {
                        repository.updateStreamBookmarkBroken(bookmark.id, true, errMsg)
                    } else {
                        val canonicalKey = MediaUrlCanonicalizer.resolveCanonicalMediaKey(url, null)
                        val canonicalPlayableUrl = MediaUrlCanonicalizer.resolveCanonicalPlayableUrl(url, null)
                        repository.upsertStreamBookmark(
                            url = canonicalPlayableUrl,
                            title = bookmark.title,
                            author = bookmark.author,
                            thumbnailUrl = bookmark.thumbnailUrl,
                            durationMs = bookmark.durationMs,
                            isBroken = true,
                            lastError = errMsg,
                            canonicalKey = canonicalKey,
                            alternateUrls = listOf(url)
                        )
                    }
                    _snackbar.value = tr("Liên kết hỏng: $errMsg", "Broken link: $errMsg")
                    return@launch
                }

                val canonicalKey = MediaUrlCanonicalizer.resolveCanonicalMediaKey(url, first)
                val canonicalPlayableUrl = MediaUrlCanonicalizer.resolveCanonicalPlayableUrl(url, first)
                val existingBookmark = bookmark.id.takeIf { it > 0L }?.let { repository.getStreamBookmarkByUrl(url, canonicalKey) }
                    ?: repository.getStreamBookmarkByUrl(canonicalPlayableUrl, canonicalKey)
                val savedState = resolveSavedPlaybackState(url, extracted = first, extraCandidateKeys = listOf(canonicalKey))
                val keepUserMeta = bookmark.isMetadataUserEdited || existingBookmark?.isMetadataUserEdited == true || savedState?.isMetadataUserEdited == true
                val resolvedTitle = when {
                    bookmark.isMetadataUserEdited -> bookmark.title
                    existingBookmark?.isMetadataUserEdited == true -> existingBookmark.title
                    savedState?.isMetadataUserEdited == true -> savedState.title
                    else -> first.title.ifBlank { bookmark.title }
                }
                val resolvedAuthor = when {
                    bookmark.isMetadataUserEdited -> bookmark.author
                    existingBookmark?.isMetadataUserEdited == true -> existingBookmark.author
                    savedState?.isMetadataUserEdited == true -> savedState.author
                    else -> first.author.ifBlank { bookmark.author }
                }
                val resolvedThumb = when {
                    bookmark.isMetadataUserEdited -> bookmark.thumbnailUrl
                    existingBookmark?.isMetadataUserEdited == true -> existingBookmark.thumbnailUrl
                    savedState?.isMetadataUserEdited == true -> savedState.thumbnailUrl
                    else -> first.thumbnailUrl.ifBlank { bookmark.thumbnailUrl }
                }
                val resolvedDesc = when {
                    bookmark.isMetadataUserEdited -> bookmark.description
                    existingBookmark?.isMetadataUserEdited == true -> existingBookmark.description
                    savedState?.isMetadataUserEdited == true -> savedState.description
                    else -> bookmark.description
                }
                val resolvedDuration = first.durationMs.takeIf { it > 0L } ?: bookmark.durationMs

                repository.upsertStreamBookmark(
                    url = canonicalPlayableUrl,
                    title = resolvedTitle,
                    author = resolvedAuthor,
                    thumbnailUrl = resolvedThumb,
                    durationMs = resolvedDuration,
                    isBroken = false,
                    lastError = null,
                    canonicalKey = canonicalKey,
                    alternateUrls = listOf(url, first.webpageUrl),
                    existingIdHint = bookmark.id.takeIf { it > 0L },
                    description = if (keepUserMeta) resolvedDesc else null
                )
                val resumePos = resolveResumePositionMs(
                    rawUrl = url,
                    extracted = first,
                    explicitInitialPositionMs = initialPositionMs
                )
                ensureActive()
                if (activeStreamRequestId != requestId) return@launch

                val videoUrl = first.dashVideoFormat?.url
                    ?: first.streamUrl.takeIf { it.isNotBlank() }
                    ?: first.formats.lastOrNull()?.url
                    ?: url
                val audioUrl = first.dashAudioFormat?.url
                val rawHeaders = first.dashVideoFormat?.httpHeaders?.ifEmpty { first.httpHeaders }
                    ?: first.httpHeaders
                val headers = YtDlpExtractorEngine.sanitizePlaybackHeaders(videoUrl, rawHeaders)
                val selectableFormats = selectableFormatsFor(first)
                val resolvedFormatId = first.dashVideoFormat?.formatId
                    ?: selectableFormats.firstOrNull { it.url == videoUrl }?.formatId
                cachedExtractedMedia = first
                cachedExtractedSourceUrl = canonicalPlayableUrl
                streamRetryMediaKind = MediaKind.VIDEO
                _autoQuality.value = autoIsDefault()

                playerEngine.loadStream(
                    streamUrl = videoUrl,
                    audioUrl = audioUrl,
                    httpHeaders = headers,
                    title = resolvedTitle,
                    author = resolvedAuthor,
                    thumbnailUrl = resolvedThumb,
                    durationHintMs = resolvedDuration,
                    isVideo = true,
                    sourceUrl = canonicalPlayableUrl,
                    mediaKeyOverride = canonicalKey,
                    initialPositionMs = resumePos,
                    availableFormats = selectableFormats,
                    activeFormatId = resolvedFormatId,
                    description = resolvedDesc,
                    initialSpeed = savedState?.playbackSpeed,
                    initialRotate = savedState?.videoRotate ?: 0
                )
            } catch (ce: kotlinx.coroutines.CancellationException) {
                throw ce
            } finally {
                if (activeStreamRequestId == requestId) {
                    _isLoadingStream.value = false
                    _loadingStreamPreview.value = null
                }
            }
        }
    }

    fun toggleCurrentStreamBookmark() {
        val ps = playerEngine.state.value
        val src = ps.sourceUrl.trim()
        if (!ps.isLoaded || src.isBlank()) {
            _snackbar.value = if (isEnglish()) {
                "Only online streams with a link can be bookmarked"
            } else {
                "Chỉ hỗ trợ lưu các luồng trực tuyến có liên kết"
            }
            return
        }
        val saves = !uiState.value.isCurrentPlayerStreamBookmarked
        HqHost.app?.onSaved(WatchedItem(src, ps.title, ps.author, ps.thumbnailUrl, ps.positionMs, ps.durationMs, ps.playbackSpeed, ps.videoRotate), saves)
        viewModelScope.launch {
            repository.toggleStreamBookmarkSaved(
                url = src,
                title = ps.title,
                author = ps.author,
                thumbnailUrl = ps.thumbnailUrl,
                durationMs = ps.durationMs,
                canonicalKey = ps.mediaKey.takeIf { ps.isLiveStream && it.isNotBlank() }
            )
        }
    }

    fun unbookmarkStream(bookmark: StreamBookmarkEntity) {
        viewModelScope.launch {
            repository.setStreamBookmarkSaved(bookmark.id, false)
            _snackbar.value = if (isEnglish()) {
                "Removed \"${bookmark.title}\" from Saved"
            } else {
                "Đã bỏ lưu \"${bookmark.title}\""
            }
        }
    }

    fun toggleStreamBookmarkSaved(bookmark: StreamBookmarkEntity) {
        viewModelScope.launch {
            val next = !bookmark.isBookmarked
            repository.setStreamBookmarkSaved(bookmark.id, next)
            _snackbar.value = if (next) {
                if (isEnglish()) "Saved \"${bookmark.title}\" to Saved" else "Đã lưu \"${bookmark.title}\" vào mục Đã lưu"
            } else {
                if (isEnglish()) "Removed \"${bookmark.title}\" from Saved" else "Đã bỏ lưu \"${bookmark.title}\""
            }
        }
    }

    fun resumePlaybackHistory(entry: PlaybackHistoryEntity) {
        cancelPendingStreamLoad()
        viewModelScope.launch {
            val resumePos = entry.lastPositionMs.coerceAtLeast(0L)
            if (entry.isStream) {
                val existing = repository.getStreamBookmarkByUrl(entry.uriOrUrl, canonicalKey = entry.mediaKey)
                val bookmark = existing ?: StreamBookmarkEntity(
                    url = entry.uriOrUrl,
                    title = entry.title,
                    author = entry.author,
                    thumbnailUrl = entry.thumbnailUrl,
                    durationMs = entry.durationMs,
                    description = entry.description,
                    isMetadataUserEdited = entry.isMetadataUserEdited
                )
                playStreamBookmark(bookmark, initialPositionMs = resumePos)
                return@launch
            }
            if (entry.uriOrUrl.startsWith("content://")) {
                navigateTo(AppDestination.PLAYER)
                playerEngine.loadUri(
                    uri = Uri.parse(entry.uriOrUrl),
                    title = entry.title,
                    author = entry.author,
                    durationHintMs = entry.durationMs,
                    isVideo = entry.parsedKind == MediaKind.VIDEO,
                    initialPositionMs = resumePos,
                    description = entry.description,
                    initialSpeed = entry.playbackSpeed,
                    initialRotate = entry.videoRotate
                )
                return@launch
            }
            val file = File(entry.uriOrUrl)
            if (!file.exists()) {
                repository.deletePlaybackHistory(entry.mediaKey)
                _snackbar.value = if (isEnglish()) {
                    "File no longer exists on device"
                } else {
                    "Tệp không còn tồn tại trên máy"
                }
                return@launch
            }
            navigateTo(AppDestination.PLAYER)
            playerEngine.loadFile(
                file = file,
                title = entry.title,
                author = entry.author,
                thumbnailUrl = entry.thumbnailUrl,
                initialPositionMs = resumePos,
                description = entry.description,
                initialSpeed = entry.playbackSpeed,
                initialRotate = entry.videoRotate
            )
        }
    }

    fun removePlaybackHistory(mediaKey: String) {
        viewModelScope.launch {
            val existing = repository.getPlaybackHistory(mediaKey)
            if (existing != null) {
                deleteContinueWatchingItem(existing)
            } else {
                repository.deletePlaybackHistory(mediaKey)
            }
        }
    }

    fun updateActivePlayerMetadata(
        newTitle: String,
        newAuthor: String,
        newThumbnailUrl: String,
        newDescription: String = playerEngine.state.value.description
    ) {
        val ps = playerEngine.state.value
        val title = newTitle.trim().ifBlank { ps.title }
        val author = newAuthor.trim().ifBlank { ps.author }
        val thumb = newThumbnailUrl.trim().ifBlank { ps.thumbnailUrl }
        val desc = newDescription.trim()
        playerEngine.updateMetadata(title, author, thumb, desc)
        if (vault.owns(ps.filePath)) return // Nothing about a Vault video is written outside the Vault
        if (ps.isLiveStream && ps.sourceUrl.isNotBlank()) library.change { it.edit(ps.sourceUrl, title, author, thumb) }
        viewModelScope.launch {
            if (ps.isLiveStream && ps.sourceUrl.isNotBlank()) {
                repository.upsertStreamBookmark(
                    url = ps.sourceUrl,
                    title = title,
                    author = author,
                    thumbnailUrl = thumb,
                    durationMs = ps.durationMs,
                    description = desc,
                    isUserEdit = true
                )
            }
            if (ps.mediaKey.isNotBlank()) {
                repository.upsertPlaybackHistory(
                    PlaybackHistoryEntity(
                        mediaKey = ps.mediaKey,
                        title = title,
                        author = author,
                        thumbnailUrl = thumb,
                        uriOrUrl = ps.sourceUrl.ifBlank { ps.filePath },
                        isStream = ps.isLiveStream,
                        mediaKind = if (ps.telemetry.hasVideo) MediaKind.VIDEO.name else MediaKind.AUDIO.name,
                        lastPositionMs = ps.positionMs,
                        durationMs = ps.durationMs,
                        description = desc,
                        playbackSpeed = ps.playbackSpeed.coerceIn(0.25f, 4.0f),
                        videoRotate = ((ps.videoRotate % 360) + 360) % 360,
                        isMetadataUserEdited = true
                    )
                )
            }
        }
    }

    fun updateStreamBookmarkMetadata(
        bookmark: StreamBookmarkEntity,
        newTitle: String,
        newAuthor: String,
        newThumbnailUrl: String,
        newDescription: String = bookmark.description
    ) {
        viewModelScope.launch {
            repository.upsertStreamBookmark(
                url = bookmark.url,
                title = newTitle.trim().ifBlank { bookmark.title },
                author = newAuthor.trim().ifBlank { bookmark.author },
                thumbnailUrl = newThumbnailUrl.trim().ifBlank { bookmark.thumbnailUrl },
                durationMs = bookmark.durationMs,
                existingIdHint = bookmark.id,
                description = newDescription.trim(),
                isUserEdit = true
            )
        }
    }

    private suspend fun publishExportedFileToMediaStore(
        app: Application,
        file: File,
        mimeType: String,
        audioOnly: Boolean
    ): Uri? = withContext(Dispatchers.IO) {
        runCatching {
            if (!file.exists() || file.length() <= 0L) return@runCatching null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val collection = if (audioOnly) {
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                } else {
                    MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                }
                val relPath = if (audioOnly) {
                    Environment.DIRECTORY_MUSIC + "/YoutubeRust"
                } else {
                    Environment.DIRECTORY_MOVIES + "/YoutubeRust"
                }
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relPath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val resolver = app.contentResolver
                val uri = resolver.insert(collection, values) ?: return@runCatching null
                val outStream = resolver.openOutputStream(uri)
                if (outStream == null) {
                    runCatching { resolver.delete(uri, null, null) }
                    return@runCatching null
                }
                outStream.use { out ->
                    file.inputStream().use { input -> input.copyTo(out) }
                }
                values.clear()
                values.put(MediaStore.MediaColumns.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } else {
                MediaScannerConnection.scanFile(app, arrayOf(file.absolutePath), arrayOf(mimeType), null)
                null
            }
        }.getOrNull()
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    private suspend fun evictStreamThumbnails(thumbnailUrls: Collection<String>) = withContext(Dispatchers.IO) {
        val clean = thumbnailUrls.map { it.trim() }.filter { it.isNotBlank() }.distinct()
        if (clean.isEmpty()) return@withContext
        val app = getApplication<Application>()
        val loader = runCatching { coil.Coil.imageLoader(app) }.getOrNull()
        val cacheRoot = runCatching { app.cacheDir.canonicalPath }.getOrNull()
        for (url in clean) {
            runCatching { loader?.memoryCache?.remove(coil.memory.MemoryCache.Key(url)) }
            runCatching { loader?.diskCache?.remove(url) }
            if (cacheRoot != null && !url.startsWith("http://") && !url.startsWith("https://")) {
                runCatching {
                    val f = File(url.removePrefix("file://"))
                    if (f.exists() && f.canonicalPath.startsWith(cacheRoot)) {
                        f.delete()
                    }
                }
            }
        }
    }

    private fun clearDeletedStreamRuntimeState(deletedKeys: Collection<String>) {
        val expanded = buildSet {
            deletedKeys.forEach { raw ->
                val t = raw.trim()
                if (t.isNotBlank()) {
                    add(t)
                    addAll(MediaUrlCanonicalizer.candidateLookupKeys(t))
                }
            }
        }
        if (expanded.isEmpty()) return
        if (cachedExtractedSourceUrl.isNotBlank() && expanded.contains(cachedExtractedSourceUrl.trim())) {
            cachedExtractedMedia = null
            cachedExtractedSourceUrl = ""
        }
        val ps = playerEngine.state.value
        if (ps.isLoaded && ps.isLiveStream &&
            (expanded.contains(ps.mediaKey.trim()) || expanded.contains(ps.sourceUrl.trim()))
        ) {
            playerEngine.closePlayer()
        }
    }

    fun deleteStreamBookmark(bookmark: StreamBookmarkEntity) {
        viewModelScope.launch {
            val thumbs = repository.purgeStreamMetadata(listOf(bookmark.url), bookmarkId = bookmark.id) +
                listOfNotNull(bookmark.thumbnailUrl.takeIf { it.isNotBlank() })
            evictStreamThumbnails(thumbs)
            clearDeletedStreamRuntimeState(listOf(bookmark.url))
            _snackbar.value = tr(
                "Đã xóa \"${bookmark.title}\" khỏi Trực tuyến",
                "Removed \"${bookmark.title}\" from Stream"
            )
        }
    }

    fun deleteContinueWatchingItem(entry: PlaybackHistoryEntity) {
        viewModelScope.launch {
            val thumbs = repository.deletePlaybackHistoryAndMatchingStream(entry)
            if (thumbs.isNotEmpty() || entry.isStream) {
                evictStreamThumbnails(thumbs + listOfNotNull(entry.thumbnailUrl.takeIf { it.isNotBlank() }))
                clearDeletedStreamRuntimeState(listOf(entry.mediaKey, entry.uriOrUrl))
            }
        }
    }

    fun startDownloadTask(taskId: Long) {
        downloadHandOver = viewModelScope.launch {
            val task = repository.getTask(taskId) ?: return@launch
            val isResume = task.parsedStatus == DownloadStatus.PAUSED || task.parsedStatus == DownloadStatus.FAILED
            repository.updateTaskProgress(
                id = taskId,
                status = DownloadStatus.QUEUED.name,
                downloaded = if (isResume) task.downloadedBytes else 0L,
                total = task.totalBytes,
                speed = 0L,
                error = null
            )
            FerroDownloadService.enqueueDownload(getApplication(), taskId, resume = isResume)
        }
    }

    fun pauseDownloadTask(taskId: Long) {
        FerroDownloadService.pauseDownload(getApplication(), taskId)
        viewModelScope.launch {
            val task = repository.getTask(taskId) ?: return@launch
            repository.updateTaskProgress(
                id = taskId,
                status = DownloadStatus.PAUSED.name,
                downloaded = task.downloadedBytes,
                total = task.totalBytes,
                speed = 0L,
                error = null
            )
        }
    }

    fun deleteTask(task: DownloadTaskEntity) {
        FerroDownloadService.pauseDownload(getApplication(), task.id)
        viewModelScope.launch {
            withContext(Dispatchers.IO) {
                if (task.localPath.isNotBlank()) {
                    runCatching { File(task.localPath).delete() }
                    _deviceMedia.update { media -> media.filter { it.filePath != task.localPath } }
                    runCatching { File("${task.localPath}.ferro.resume.json").delete() }
                }
                val dashTmp = File(downloadEngine.downloadsDir(), ".dash_tmp")
                if (dashTmp.exists()) {
                    dashTmp.listFiles()?.filter { it.name.startsWith("task_${task.id}_") }?.forEach {
                        runCatching { it.delete() }
                    }
                }
            }
            repository.deleteTask(task.id)
            _snackbar.value = tr("Đã xóa \"${task.title}\"", "Deleted \"${task.title}\"")
        }
    }

    fun openTaskById(taskId: Long) {
        viewModelScope.launch {
            val task = repository.getTask(taskId) ?: return@launch
            openTaskInPlayer(task)
        }
    }

    fun openTaskInPlayer(task: DownloadTaskEntity) = openTaskInPlayer(task, showPlayer = true)

    private fun openTaskInPlayer(task: DownloadTaskEntity, showPlayer: Boolean) {
        cancelPendingStreamLoad()
        if (task.localPath.isBlank() || !File(task.localPath).exists()) {
            _snackbar.value = if (isEnglish()) {
                "File has not finished downloading or is missing"
            } else {
                "Tệp chưa tải xong hoặc không còn trên máy"
            }
            return
        }
        viewModelScope.launch {
            val httpSource = task.url.takeIf {
                it.startsWith("http://", ignoreCase = true) || it.startsWith("https://", ignoreCase = true)
            }.orEmpty()
            val savedState = resolveSavedPlaybackState(httpSource, extraCandidateKeys = listOf(task.localPath))
            val resumePos = resolveResumePositionMs(
                rawUrl = httpSource,
                extraCandidateKeys = listOf(task.localPath)
            )
            if (showPlayer) navigateTo(AppDestination.PLAYER)
            playerEngine.loadFile(
                file = File(task.localPath),
                title = if (savedState?.isMetadataUserEdited == true) savedState.title else task.title,
                author = if (savedState?.isMetadataUserEdited == true) savedState.author else task.author,
                thumbnailUrl = if (savedState?.isMetadataUserEdited == true) savedState.thumbnailUrl else task.thumbnailUrl,
                sourceUrl = httpSource,
                initialPositionMs = resumePos,
                description = if (savedState?.isMetadataUserEdited == true) savedState.description else "",
                initialSpeed = savedState?.playbackSpeed,
                initialRotate = savedState?.videoRotate ?: 0
            )
        }
    }

    private suspend fun resolveSavedPlaybackState(
        rawUrl: String,
        extracted: ParsedYtDlpMedia? = null,
        extraCandidateKeys: List<String> = emptyList()
    ): PlaybackHistoryEntity? {
        pendingPersistJob?.join()
        val activeSnapshot = playerEngine.state.value
        if (activeSnapshot.isLoaded && activeSnapshot.mediaKey.isNotBlank()) {
            persistPlaybackSnapshot(activeSnapshot, System.currentTimeMillis())
        }
        val candidates = buildList {
            extraCandidateKeys.forEach { if (it.isNotBlank()) add(it.trim()) }
            if (rawUrl.isNotBlank()) {
                addAll(MediaUrlCanonicalizer.candidateLookupKeys(rawUrl, extracted))
            }
        }.distinct()
        for (key in candidates) {
            repository.getPlaybackHistory(key)?.let { return it }
        }
        return null
    }

    private suspend fun resolveResumePositionMs(
        rawUrl: String,
        extracted: ParsedYtDlpMedia? = null,
        explicitInitialPositionMs: Long = 0L,
        extraCandidateKeys: List<String> = emptyList()
    ): Long {
        if (explicitInitialPositionMs > 0L) return explicitInitialPositionMs
        pendingPersistJob?.join()
        val activeSnapshot = playerEngine.state.value
        if (activeSnapshot.isLoaded && activeSnapshot.mediaKey.isNotBlank()) {
            persistPlaybackSnapshot(activeSnapshot, System.currentTimeMillis())
        }
        val candidates = buildList {
            extraCandidateKeys.forEach { if (it.isNotBlank()) add(it.trim()) }
            if (rawUrl.isNotBlank()) {
                addAll(MediaUrlCanonicalizer.candidateLookupKeys(rawUrl, extracted))
            }
        }.distinct()
        for (key in candidates) {
            val existing = repository.getPlaybackHistory(key) ?: continue
            if (existing.isCompleted) return 0L
            if (existing.lastPositionMs > 0L) return existing.lastPositionMs
        }
        return 0L
    }

    /**
     * Scans on-device video and audio files via Android MediaStore for the Device Library tab.
     */
    fun scanDeviceMedia() {
        viewModelScope.launch {
            _isScanningDeviceMedia.value = true
            val app = getApplication<Application>()
            val scanned = withContext(Dispatchers.IO) {
                val results = mutableListOf<DeviceMediaItem>()
                results += queryMediaStoreCollection(
                    app = app,
                    collectionUri = MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                    kind = MediaKind.VIDEO
                )
                results += queryMediaStoreCollection(
                    app = app,
                    collectionUri = MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    kind = MediaKind.AUDIO
                )
                results.sortedByDescending { it.effectiveDateSec }
            }
            _deviceMedia.value = scanned
            _isScanningDeviceMedia.value = false
        }
    }

    fun createVideoAlbum(rawName: String, assignMediaKey: String? = null) {
        val clean = rawName.trim().removePrefix("#").trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            val id = repository.createVideoAlbum(clean)
            if (id > 0L && !assignMediaKey.isNullOrBlank()) {
                repository.setVideoAlbumMembership(id, assignMediaKey, true)
            }
            _snackbar.value = tr("Đã tạo album #$clean", "Created album #$clean")
        }
    }

    fun deleteVideoAlbum(albumId: Long) {
        viewModelScope.launch {
            repository.deleteVideoAlbum(albumId)
            _snackbar.value = tr("Đã xóa album", "Deleted album")
        }
    }

    fun toggleVideoAlbumMembership(albumId: Long, mediaKey: String, assign: Boolean) {
        viewModelScope.launch {
            repository.setVideoAlbumMembership(albumId, mediaKey, assign)
        }
    }

    fun openDownloadForStream(
        url: String,
        title: String = "",
        thumbnailUrl: String = "",
        durationMs: Long = 0L
    ) {
        val cleanUrl = url.trim()
        if (cleanUrl.isBlank()) return
        openQuickAddSheet(prefillUrl = cleanUrl, enableCut = false)
        val state = uiState.value
        val isTitleTheUsers = title.isNotBlank() &&
            (state.streamBookmarks.any { it.isMetadataUserEdited && it.title == title } ||
                state.continueWatching.any { it.isMetadataUserEdited && it.title == title })
        _quickAdd.update {
            it.copy(
                titleInput = title.ifBlank { it.titleInput },
                isTitleUserEdited = isTitleTheUsers,
                originalProbedTitle = title.ifBlank { it.originalProbedTitle },
                thumbnailUrl = thumbnailUrl.ifBlank { it.thumbnailUrl },
                probedDurationMs = if (durationMs > 0L) durationMs else it.probedDurationMs
            )
        }
        probeQuickAddUrl()
    }

    fun openDownloadForCurrentPlayerStream() {
        val p = playerEngine.state.value
        val url = p.sourceUrl.trim().takeIf { it.startsWith("http", ignoreCase = true) } ?: return
        openDownloadForStream(
            url = url,
            title = p.title,
            thumbnailUrl = p.thumbnailUrl,
            durationMs = p.durationMs
        )
    }

    private fun queryMediaStoreCollection(
        app: Application,
        collectionUri: Uri,
        kind: MediaKind
    ): List<DeviceMediaItem> {
        val items = mutableListOf<DeviceMediaItem>()
        val projection = buildList {
            add(MediaStore.MediaColumns._ID)
            add(MediaStore.MediaColumns.DISPLAY_NAME)
            add(MediaStore.MediaColumns.DURATION)
            add(MediaStore.MediaColumns.SIZE)
            add(MediaStore.MediaColumns.MIME_TYPE)
            add(MediaStore.MediaColumns.DATE_MODIFIED)
            add(MediaStore.MediaColumns.DATE_ADDED)
            add(MediaStore.MediaColumns.DATA)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
            }
        }.toTypedArray()

        runCatching {
            app.contentResolver.query(
                collectionUri,
                projection,
                "${MediaStore.MediaColumns.SIZE} > 0",
                null,
                "${MediaStore.MediaColumns.DATE_MODIFIED} DESC"
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.MediaColumns.DISPLAY_NAME)
                val durCol = cursor.getColumnIndex(MediaStore.MediaColumns.DURATION)
                val sizeCol = cursor.getColumnIndex(MediaStore.MediaColumns.SIZE)
                val mimeCol = cursor.getColumnIndex(MediaStore.MediaColumns.MIME_TYPE)
                val dateCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED)
                val dateAddedCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATE_ADDED)
                val dataCol = cursor.getColumnIndex(MediaStore.MediaColumns.DATA)
                val bucketCol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    cursor.getColumnIndex(MediaStore.MediaColumns.BUCKET_DISPLAY_NAME)
                } else -1

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val displayName = cursor.getString(nameCol) ?: "media_$id"
                    val durationMs = if (durCol >= 0) cursor.getLong(durCol).coerceAtLeast(0L) else 0L
                    val sizeBytes = if (sizeCol >= 0) cursor.getLong(sizeCol).coerceAtLeast(0L) else 0L
                    val mimeType = if (mimeCol >= 0) {
                        cursor.getString(mimeCol) ?: if (kind == MediaKind.VIDEO) "video/mp4" else "audio/mpeg"
                    } else {
                        if (kind == MediaKind.VIDEO) "video/mp4" else "audio/mpeg"
                    }
                    val dateMod = if (dateCol >= 0) cursor.getLong(dateCol) else 0L
                    val dateAdded = if (dateAddedCol >= 0) cursor.getLong(dateAddedCol) else 0L
                    val rawPath = if (dataCol >= 0) cursor.getString(dataCol) else null
                    val bucket = if (bucketCol >= 0) cursor.getString(bucketCol) else null
                    val folder = bucket?.takeIf { it.isNotBlank() }
                        ?: rawPath?.let { File(it).parentFile?.name }
                        ?: if (kind == MediaKind.VIDEO) AppText.t("Video trên máy", "Videos on this phone") else AppText.t("Âm thanh trên máy", "Audio on this phone")

                    items += DeviceMediaItem(
                        id = id,
                        contentUri = ContentUris.withAppendedId(collectionUri, id),
                        displayName = displayName,
                        folderName = folder,
                        durationMs = durationMs,
                        sizeBytes = sizeBytes,
                        mimeType = mimeType,
                        mediaKind = kind,
                        filePath = rawPath,
                        dateModifiedSec = dateMod,
                        dateAddedSec = dateAdded
                    )
                }
            }
        }
        return items
    }

    private var videoQueue: VideoQueue<DeviceMediaItem>? = null

    /** Plays the videos one after the other until something else is opened or the player is closed. */
    fun playAllVideos(videos: List<DeviceMediaItem>) {
        val queue = VideoQueue(videos) { setOfNotNull(it.filePath, it.contentUri.toString()) }
        playQueued(queue, queue.current ?: return, showPlayer = true)
    }

    private fun playQueued(queue: VideoQueue<DeviceMediaItem>, video: DeviceMediaItem, showPlayer: Boolean) {
        val task = video.taskId?.let { id -> uiState.value.tasks.firstOrNull { it.id == id } }
        if (task != null) openTaskInPlayer(task, showPlayer) else playDeviceMedia(video, showPlayer)
        videoQueue = queue // last, because opening a video ends the queue before it
    }

    private suspend fun followVideoQueue(): Unit = playerEngine.state.collect { player ->
        val queue = videoQueue ?: return@collect
        when (queue.onPlayer(player.isLoaded, player.mediaKey, player.eofReached, player.errorMessage != null && !player.isPlaying)) {
            VideoQueue.Step.STAY -> Unit
            VideoQueue.Step.STOP -> videoQueue = null
            VideoQueue.Step.NEXT -> {
                val next = queue.advance { it.taskId == null || File(it.filePath.orEmpty()).exists() }
                // The owner may be on another page by now, so it does not come to the front again
                if (next != null) playQueued(queue, next, showPlayer = false) else videoQueue = null
            }
        }
    }

    fun playDeviceMedia(item: DeviceMediaItem) = playDeviceMedia(item, showPlayer = true)

    private fun playDeviceMedia(item: DeviceMediaItem, showPlayer: Boolean) {
        cancelPendingStreamLoad()
        viewModelScope.launch {
            val cleanTitle = item.displayName.substringBeforeLast('.').ifBlank { item.displayName }
            val readableFile = item.filePath?.let { File(it) }?.takeIf { it.exists() && it.canRead() }
            val candidateKey = readableFile?.absolutePath ?: item.contentUri.toString()
            val savedState = resolveSavedPlaybackState("", extraCandidateKeys = listOf(candidateKey))
            val resumePos = if (savedState != null && !savedState.isCompleted && savedState.lastPositionMs > 0L) {
                savedState.lastPositionMs
            } else 0L
            val effTitle = if (savedState?.isMetadataUserEdited == true) savedState.title else cleanTitle
            val effAuthor = if (savedState?.isMetadataUserEdited == true) savedState.author else item.folderName
            val effDesc = if (savedState?.isMetadataUserEdited == true) savedState.description else ""
            if (showPlayer) navigateTo(AppDestination.PLAYER)
            if (readableFile != null) {
                playerEngine.loadFile(
                    file = readableFile,
                    title = effTitle,
                    author = effAuthor,
                    initialPositionMs = resumePos,
                    description = effDesc,
                    initialSpeed = savedState?.playbackSpeed,
                    initialRotate = savedState?.videoRotate ?: 0
                )
            } else {
                playerEngine.loadUri(
                    uri = item.contentUri,
                    title = effTitle,
                    author = effAuthor,
                    durationHintMs = item.durationMs,
                    isVideo = item.mediaKind == MediaKind.VIDEO,
                    initialPositionMs = resumePos,
                    description = effDesc,
                    initialSpeed = savedState?.playbackSpeed,
                    initialRotate = savedState?.videoRotate ?: 0
                )
            }
        }
    }

    private var playingFromVault = false

    fun playVaultVideo(item: VaultItem) {
        cancelPendingStreamLoad()
        playingFromVault = true
        viewModelScope.launch {
            navigateTo(AppDestination.PLAYER)
            playerEngine.loadFile(file = item.file, title = item.origin.title, author = "Vault")
            // The Vault may have locked while the file was opening
            if (vault.access.value != VaultAccess.OPEN) playerEngine.closePlayer()
        }
    }

    /** The phone's screen went off: a video goes on as sound, a Vault video stops. */
    private fun goesOnInTheDark(): Boolean {
        val player = playerEngine.state.value
        val settings = uiState.value.settings
        val goesOn = settings.backgroundPlay && !vault.owns(player.filePath)
        playerEngine.backgroundSaveMode = settings.backgroundSaveMode
        return goesOn
    }

    /** Called when the app leaves the screen: a Vault video stops and the Vault needs its passcode again. */
    fun lockVault() {
        if (!vault.hasPasscode.value) return
        val showingVault = _destination.value == AppDestination.PLAYER && vault.owns(playerEngine.state.value.filePath)
        vault.lock()
        if (showingVault) _destination.value = AppDestination.LIBRARY
    }

    /**
     * Zero-permission SAF import: opens any local audio/video file picked by the user via
     * Android's Storage Access Framework and registers it into offline Library + Rust Player.
     */
    fun importLocalUriAndPlay(uri: Uri, openAbCutter: Boolean = false) {
        cancelPendingStreamLoad()
        viewModelScope.launch {
            val app = getApplication<Application>()
            val imported = withContext(Dispatchers.IO) {
                runCatching {
                    val displayName = queryDisplayName(app, uri)?.let { File(it).name }?.takeIf { it.isNotBlank() && it != ".." } ?: "local_media_${System.currentTimeMillis()}.mp3"
                    val mime = app.contentResolver.getType(uri) ?: "audio/mpeg"
                    val targetFile = File(downloadEngine.downloadsDir(), "import_${System.currentTimeMillis() % 10000}_$displayName")
                    app.contentResolver.openInputStream(uri)?.use { input ->
                        FileOutputStream(targetFile).use { output -> input.copyTo(output) }
                    } ?: throw IllegalStateException(AppText.t("Không thể đọc tệp đã chọn", "Cannot read the selected file"))
                    Triple(targetFile, displayName, mime)
                }
            }

            imported.onSuccess { (file, name, mime) ->
                val meta = cutterEngine.inspectFile(file)
                val kind = if (meta.hasVideo || mime.startsWith("video/")) MediaKind.VIDEO else MediaKind.AUDIO
                val entity = DownloadTaskEntity(
                    url = uri.toString(),
                    title = name.substringBeforeLast('.'),
                    author = AppText.t("Tệp trên máy (SAF)", "Local file (SAF)"),
                    mediaKind = kind.name,
                    status = DownloadStatus.COMPLETED.name,
                    downloadedBytes = file.length(),
                    totalBytes = file.length(),
                    durationMs = meta.durationMs,
                    localPath = file.absolutePath,
                    mimeType = mime
                )
                repository.insertTask(entity)
                if (openAbCutter) {
                    _autoOpenAbCutter.value = true
                }
                navigateTo(AppDestination.PLAYER)
                playerEngine.loadFile(file, entity.title, entity.author)
                _snackbar.value = if (openAbCutter) {
                    tr(
                        "Đã mở \"${entity.title}\" sẵn sàng cắt A–B",
                        "Opened \"${entity.title}\" ready for A–B cutting"
                    )
                } else {
                    tr(
                        "Đã mở \"${entity.title}\" trong Trình phát lõi Rust",
                        "Opened \"${entity.title}\" in Rust Core Player"
                    )
                }
            }.onFailure { err ->
                _snackbar.value = tr("Không thể mở tệp: ${err.message}", "Unable to open file: ${err.message}")
            }
        }
    }

    /**
     * Generates a genuine playable 16-bit PCM WAV file on-device when requested by the user
     * so they can immediately evaluate PCM playback, waveform scrubber, A-B looping, and cutting.
     */
    fun createPlayableAudioSample() {
        cancelPendingStreamLoad()
        viewModelScope.launch {
            val sampleFile = File(downloadEngine.downloadsDir(), "ferrodl_pcm_demo_${System.currentTimeMillis() % 10000}.wav")
            cutterEngine.generateDemoAudioWav(sampleFile, durationSec = 24)
            val meta = cutterEngine.inspectFile(sampleFile)
            val entity = DownloadTaskEntity(
                url = "local://pcm-synth",
                title = "Bản thử PCM 16-bit (Ambient Chord)",
                author = "YoutubeRust Synth • 44.1kHz WAV",
                mediaKind = MediaKind.AUDIO.name,
                status = DownloadStatus.COMPLETED.name,
                downloadedBytes = sampleFile.length(),
                totalBytes = sampleFile.length(),
                durationMs = meta.durationMs,
                localPath = sampleFile.absolutePath,
                mimeType = "audio/wav"
            )
            repository.insertTask(entity)
            repository.addChapter(sampleFile.absolutePath, "Đoạn mở đầu (Am)", 0L, 6_000L)
            repository.addChapter(sampleFile.absolutePath, "Chuyển hợp âm (F)", 6_000L, 12_000L)
            repository.addChapter(sampleFile.absolutePath, "Cao trào (G → Em)", 12_000L, 24_000L)
            navigateTo(AppDestination.PLAYER)
            playerEngine.loadFile(sampleFile, entity.title, entity.author)
            _snackbar.value = tr(
                "Đã tạo tệp WAV 16-bit thật để thử Trình phát & Cắt A–B",
                "Created 16-bit WAV sample for Player & A–B Cutting"
            )
        }
    }

    fun cutAndSaveCurrentSelection() {
        val ps = playerEngine.state.value
        if (!ps.isLoaded || ps.filePath.isBlank()) {
            _snackbar.value = tr("Hãy mở một tệp media trước khi cắt", "Open a media file before cutting")
            return
        }
        val startMs = ps.loopStartMs ?: 0L
        val endMs = ps.loopEndMs ?: ps.durationMs
        val validation = CutRangeValidator.validate(startMs, endMs, ps.durationMs)
        validation.onFailure {
            _snackbar.value = it.message ?: tr("Khoảng cắt A–B chưa hợp lệ", "Invalid A–B cut range")
            return
        }
        val plan = validation.getOrThrow()

        viewModelScope.launch {
            _isTrimming.value = true
            val isContentUri = ps.filePath.startsWith("content://")
            var tempCopy: File? = null
            try {
                val srcFile = if (isContentUri) {
                    val app = getApplication<Application>()
                    val uri = Uri.parse(ps.filePath)
                    val mime = app.contentResolver.getType(uri).orEmpty()
                    val inferredExt = when {
                        mime.contains("wav", ignoreCase = true) -> "wav"
                        mime.startsWith("audio/") -> "m4a"
                        else -> "mp4"
                    }
                    val tmp = File(app.cacheDir, "ferrodl_cut_src_${System.currentTimeMillis()}.$inferredExt")
                    withContext(Dispatchers.IO) {
                        app.contentResolver.openInputStream(uri)?.use { input ->
                            FileOutputStream(tmp).use { output -> input.copyTo(output) }
                        } ?: throw IllegalStateException(AppText.t("Không thể đọc nguồn media từ thiết bị", "Cannot read the media on this phone"))
                    }
                    tempCopy = tmp
                    tmp
                } else {
                    File(ps.filePath)
                }
                val ext = srcFile.extension.ifBlank { if (ps.telemetry.hasVideo) "mp4" else "m4a" }
                val outFile = File(
                    downloadEngine.downloadsDir(),
                    "clip_${System.currentTimeMillis() % 100000}.$ext"
                )
                val ffmpegLoc = ytDlpExtractor.resolveFfmpegBinary()
                cutterEngine.trimMedia(
                    sourceFile = srcFile,
                    outputFile = outFile,
                    startMs = plan.startMs,
                    endMs = plan.endMs,
                    totalMs = ps.durationMs,
                    ffmpegLocation = ffmpegLoc
                )
                    .onSuccess { cut ->
                        val trimmed = downloadEngine.publish(cut)
                        val meta = cutterEngine.inspectFile(trimmed)
                        val clipTitle = "${ps.title} (${CutRangeValidator.formatTimestamp(plan.startMs)}–${CutRangeValidator.formatTimestamp(plan.endMs)})"
                        val clipEntity = DownloadTaskEntity(
                            url = "cut://${srcFile.name}",
                            title = clipTitle,
                            author = AppText.t("Đoạn cắt không nén lại", "Lossless clip"),
                            mediaKind = MediaKind.CLIP.name,
                            status = DownloadStatus.COMPLETED.name,
                            downloadedBytes = trimmed.length(),
                            totalBytes = trimmed.length(),
                            durationMs = meta.durationMs.coerceAtLeast(plan.durationMs),
                            localPath = trimmed.absolutePath,
                            mimeType = if (ext.equals("wav", true)) "audio/wav" else "video/mp4",
                            cutStartMs = plan.startMs,
                            cutEndMs = plan.endMs
                        )
                        repository.insertTask(clipEntity)
                        _snackbar.value = tr(
                            "Đã cắt & lưu đoạn ${CutRangeValidator.formatTimestamp(plan.durationMs)} vào Thư viện",
                            "Cut & saved ${CutRangeValidator.formatTimestamp(plan.durationMs)} clip to Library"
                        )
                    }
                    .onFailure { err ->
                        _snackbar.value = tr("Lỗi cắt đoạn: ${err.message}", "Cut error: ${err.message}")
                    }
            } catch (err: Throwable) {
                _snackbar.value = tr("Lỗi cắt đoạn: ${err.message}", "Cut error: ${err.message}")
            } finally {
                tempCopy?.let { runCatching { it.delete() } }
                _isTrimming.value = false
            }
        }
    }

    fun addChapterAtCurrentPosition(customTitle: String = "") {
        val ps = playerEngine.state.value
        if (!ps.isLoaded || ps.filePath.isBlank()) return
        viewModelScope.launch {
            val start = ps.positionMs
            val end = (start + 15_000L).coerceAtMost(ps.durationMs)
            val label = customTitle.ifBlank {
                tr(
                    "Chương ${CutRangeValidator.formatTimestamp(start)}",
                    "Chapter ${CutRangeValidator.formatTimestamp(start)}"
                )
            }
            repository.addChapter(ps.filePath, label, start, end)
            _snackbar.value = tr("Đã đánh dấu \"$label\"", "Marked \"$label\"")
        }
    }

    fun checkYtDlpUpdates(channel: YtDlpChannel = uiState.value.settings.ytDlpChannel, silent: Boolean = false) {
        viewModelScope.launch {
            _isCheckingYtDlp.value = true
            repository.checkYtDlpRelease(channel)
                .onSuccess { rel ->
                    if (!silent) {
                        val currentVer = _installedYtDlpVersion.value?.takeIf { it.isNotBlank() }
                            ?: uiState.value.settings.trackedYtDlpTag
                        val hasNew = YtDlpReleaseParser.isUpdateAvailable(currentVer, rel.tagName)
                        _snackbar.value = if (hasNew) {
                            tr(
                                "Có bản yt-dlp mới (${channel.displayName}): ${rel.tagName}",
                                "New yt-dlp release (${channel.displayName}): ${rel.tagName}"
                            )
                        } else {
                            tr(
                                "yt-dlp (${channel.displayName}) đã ở bản mới nhất: ${rel.tagName}",
                                "yt-dlp (${channel.displayName}) is up to date: ${rel.tagName}"
                            )
                        }
                    }
                }
                .onFailure { err ->
                    if (!silent) {
                        _snackbar.value = tr(
                            "Không kết nối được GitHub yt-dlp: ${err.message}",
                            "Failed to reach GitHub yt-dlp: ${err.message}"
                        )
                    }
                }
            _isCheckingYtDlp.value = false
        }
    }

    fun syncTrackedYtDlpTag(tag: String, channel: YtDlpChannel = uiState.value.settings.ytDlpChannel) {
        viewModelScope.launch {
            _isCheckingYtDlp.value = true
            val updateRes = ytDlpExtractor.updateNow(channel)
            updateRes
                .onSuccess { msg ->
                    val installed = ytDlpExtractor.installedVersion()
                    _installedYtDlpVersion.value = installed
                    val syncedTag = installed?.takeIf { it.isNotBlank() } ?: tag
                    repository.markYtDlpVersionSynced(syncedTag)
                    _snackbar.value = msg
                }
                .onFailure { err ->
                    _snackbar.value = tr(
                        "Cập nhật yt-dlp thất bại: ${err.message}",
                        "yt-dlp update failed: ${err.message}"
                    )
                }
            _isCheckingYtDlp.value = false
        }
    }

    fun setDefaultThreads(threads: Int) = viewModelScope.launch { repository.setDefaultThreads(threads) }
    fun setMaxConcurrent(count: Int) = viewModelScope.launch {
        repository.setMaxConcurrent(count)
        FerroDownloadService.updateMaxConcurrent(getApplication(), count)
    }
    fun setSpeedLimit(kbps: Int) = viewModelScope.launch { repository.setSpeedLimit(kbps) }
    fun setYtDlpChannel(channel: YtDlpChannel) {
        viewModelScope.launch {
            repository.setYtDlpChannel(channel)
            syncTrackedYtDlpTag("", channel)
        }
    }
    fun setAutoCheckYtDlp(enabled: Boolean) = viewModelScope.launch { repository.setAutoCheckYtDlp(enabled) }
    fun setPowerMode(mode: com.example.data.model.PowerMode) = viewModelScope.launch { repository.setPowerMode(mode) }
    fun setThemeMode(mode: ThemeMode) = viewModelScope.launch { repository.setThemeMode(mode) }
    fun setDynamicColor(enabled: Boolean) = viewModelScope.launch { repository.setDynamicColor(enabled) }
    fun updateAmbilightConfig(config: AmbilightConfig) = viewModelScope.launch { repository.updateAmbilight(config) }
    fun updateEqualizer(config: com.example.data.model.EqualizerConfig) = viewModelScope.launch { equalizers.change(config) }
    fun forgetOwnEqualizer() = viewModelScope.launch { equalizers.forgetOwn() }
    fun useEqualizerForAll() = viewModelScope.launch { equalizers.useForAll() }
    fun updateGestureSettings(config: com.example.data.local.GestureSettings) = viewModelScope.launch { repository.updateGestures(config) }
    fun setVideoEffect(effect: com.example.data.model.VideoEffect) = viewModelScope.launch { repository.setVideoEffect(effect) }
    fun setBackgroundPlay(on: Boolean) = viewModelScope.launch { repository.setBackgroundPlay(on) }

    fun setBackgroundSaveMode(on: Boolean) = viewModelScope.launch { repository.setBackgroundSaveMode(on) }

    fun setStreamQuality(quality: com.example.data.local.StreamQuality) = viewModelScope.launch { repository.setStreamQuality(quality) }
    fun setStillWatchingReminderEnabled(enabled: Boolean) = viewModelScope.launch { repository.setStillWatchingReminderEnabled(enabled) }
    fun resetAmbilightConfig() = viewModelScope.launch { repository.updateAmbilight(AmbilightConfig()) }

    fun switchPlayerQuality(format: ParsedYtDlpFormat) {
        _autoQuality.value = false
        playFormat(format)
    }

    fun useAutoQuality() {
        _autoQuality.value = true
        AutoQuality.start(playerEngine.state.value.availableFormats)?.let(::playFormat)
    }

    private fun playFormat(format: ParsedYtDlpFormat) {
        val ps = playerEngine.state.value
        if (!ps.isLoaded || format.url.isBlank()) return
        val cached = cachedExtractedMedia?.takeIf { cachedExtractedSourceUrl == ps.sourceUrl }
        val audioUrl = when {
            format.hasVideo && !format.hasAudio -> {
                cached?.dashAudioFormat?.url
                    ?: cached?.formats
                        ?.filter { it.hasAudio && !it.hasVideo && it.url.isNotBlank() }
                        ?.maxByOrNull { it.tbr ?: 0.0 }
                        ?.url
                    ?: ps.audioStreamUrl
            }
            else -> null
        }
        val rawHeaders = format.httpHeaders.ifEmpty { cached?.httpHeaders.orEmpty() }
        val headers = YtDlpExtractorEngine.sanitizePlaybackHeaders(format.url, rawHeaders)
        val resumePos = ps.positionMs.coerceAtLeast(0L)
        val formats = ps.availableFormats.ifEmpty {
            cached?.let { selectableFormatsFor(it) } ?: listOf(format)
        }
        _snackbar.value = if (isEnglish()) {
            "Switching quality to ${format.displayLabel}..."
        } else {
            "Đang chuyển sang ${format.displayLabel}..."
        }
        viewModelScope.launch {
            streamRetryJob?.cancel()
            streamRetryCount = 0
            streamLoadSeq++
            streamRetryMediaKind = if (format.hasVideo || ps.telemetry.hasVideo) MediaKind.VIDEO else MediaKind.AUDIO
            playerEngine.loadStream(
                streamUrl = format.url,
                audioUrl = audioUrl,
                httpHeaders = headers,
                title = ps.title,
                author = ps.author,
                description = ps.description,
                thumbnailUrl = ps.thumbnailUrl,
                durationHintMs = ps.durationMs,
                isVideo = format.hasVideo || ps.telemetry.hasVideo,
                sourceUrl = ps.sourceUrl.ifBlank { ps.mediaKey },
                mediaKeyOverride = ps.mediaKey.takeIf { it.isNotBlank() },
                initialPositionMs = resumePos,
                availableFormats = formats,
                activeFormatId = format.formatId,
                initialSpeed = ps.playbackSpeed,
                initialRotate = ps.videoRotate
            )
        }
    }

    private fun selectableFormatsFor(media: ParsedYtDlpMedia): List<ParsedYtDlpFormat> {
        val raw = (media.formats + media.requestedFormats)
            .filter { it.url.isNotBlank() && it.hasVideo }
            .distinctBy { it.formatId }
        val sorted = raw.sortedWith(
            compareByDescending<ParsedYtDlpFormat> { it.height ?: 0 }
                // Playlists (HLS, DASH segments) stall on YouTube and cannot be downloaded directly
                .thenByDescending { it.protocol == "https" || it.protocol == "http" }
                .thenByDescending { it.hasAudio }
                .thenByDescending { it.fps ?: 0.0 }
                .thenByDescending { it.tbr ?: 0.0 }
        )
        return sorted.ifEmpty {
            media.formats.filter { it.url.isNotBlank() && (it.hasVideo || it.hasAudio) }
        }
    }

    private fun isEnglish(): Boolean = uiState.value.settings.appLanguage == "en"

    private fun tr(vi: String, en: String): String = if (isEnglish()) en else vi

    private fun queryDisplayName(app: Application, uri: Uri): String? {
        return app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getString(0) else null
        }
    }

    override fun onCleared() {
        super.onCleared()
        autoProbeJob?.cancel()
        probeJob?.cancel()
        streamJob?.cancel()
        streamRetryJob?.cancel()
        music.release()
        playerEngine.shutdown()
    }
}

private data class NavFilterTuple(
    val destination: AppDestination,
    val homeFilter: HomeFilter,
    val queueTab: QueueTab,
    val searchQuery: String,
    val sortOrder: SortOrder
)

private data class PlayerAutoFlagsTuple(
    val autoOpenAbCutter: Boolean,
    val autoEnterFullscreenPlayer: Boolean,
    val isLoadingStream: Boolean,
    val loadingStreamPreview: LoadingStreamPreview?,
    val installedYtDlpVersion: String?
)

private data class TransientTuple(
    val quickAdd: QuickAddSheetState,
    val isCheckingYtDlp: Boolean,
    val isTrimming: Boolean,
    val isLoadingStream: Boolean,
    val loadingStreamPreview: LoadingStreamPreview?,
    val installedYtDlpVersion: String?,
    val autoOpenAbCutter: Boolean,
    val autoEnterFullscreenPlayer: Boolean
)

private data class CoreDataTuple(
    val tasks: List<DownloadTaskEntity>,
    val releases: List<YtDlpReleaseEntity>,
    val settings: AppSettings,
    val player: PlayerUiState,
    val chapters: List<MediaChapterEntity>
)

private data class LibraryStreamTuple(
    val deviceMedia: List<DeviceMediaItem>,
    val isScanning: Boolean,
    val allStreams: List<StreamBookmarkEntity>,
    val bookmarkedStreams: List<StreamBookmarkEntity>,
    val continueWatching: List<PlaybackHistoryEntity>,
    val videoAlbums: List<VideoAlbumEntity>,
    val videoAlbumMemberships: List<VideoAlbumMembershipEntity>
)
