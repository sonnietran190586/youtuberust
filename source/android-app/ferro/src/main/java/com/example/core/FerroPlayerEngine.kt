package com.example.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.PixelFormat
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.ImageReader
import android.media.MediaPlayer
import android.media.PlaybackParams
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.os.ParcelFileDescriptor
import android.view.Surface
import android.view.SurfaceHolder
import com.example.data.model.EngineBackend
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.sqrt

enum class VideoAspectMode(val label: String, val nativeCode: String) {
    FIT("Vừa khung", "FIT"),
    FILL("Lấp đầy", "FILL"),
    ZOOM("Phóng to", "ZOOM"),
    FORCE_16_9("16:9", "FORCE_16_9");

    fun next(): VideoAspectMode {
        val all = entries
        return all[(all.indexOf(this) + 1) % all.size]
    }
}

sealed interface AudioFocusAction {
    data object None : AudioFocusAction
    data class Pause(val transient: Boolean) : AudioFocusAction
    data class Duck(val volumeFraction: Float) : AudioFocusAction
    data class Restore(val shouldResume: Boolean) : AudioFocusAction
}

/**
 * Pure, deterministic state machine for Android Audio Focus transitions
 * (pause on permanent/transient loss, duck to 25% on transient-can-duck, restore & resume on regain).
 */
class AudioFocusStateMachine {
    var resumeOnFocusGain: Boolean = false
        private set
    var isDucked: Boolean = false
        private set

    fun onFocusChange(focusChange: Int, isCurrentlyPlaying: Boolean): AudioFocusAction {
        return when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                isDucked = false
                AudioFocusAction.Pause(transient = false)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnFocusGain = isCurrentlyPlaying
                isDucked = false
                AudioFocusAction.Pause(transient = true)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                isDucked = true
                AudioFocusAction.Duck(0.25f)
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                val shouldResume = resumeOnFocusGain
                resumeOnFocusGain = false
                isDucked = false
                AudioFocusAction.Restore(shouldResume = shouldResume)
            }
            else -> AudioFocusAction.None
        }
    }

    fun reset() {
        resumeOnFocusGain = false
        isDucked = false
    }
}

data class ParsedMpvSnapshot(
    val isLoaded: Boolean,
    val isPlaying: Boolean,
    val eofReached: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    val videoWidth: Int,
    val videoHeight: Int,
    val sampleRateHz: Int,
    val channels: Int,
    val videoCodec: String,
    val audioCodec: String,
    val hwdecCurrent: String,
    val hasVideo: Boolean,
    val sessionEpoch: Long = 0L,
    val surfaceEpoch: Long = 0L,
    val stallRecoveries: Int = 0,
    val seeking: Boolean = false,
    val buffering: Boolean = false,
    val cacheMs: Long = 0L,
    val voCurrent: String = "",
    val videoRotate: Int = 0,
    val lastError: String? = null
)

object MpvSnapshotParser {
    fun parse(rawJson: String): ParsedMpvSnapshot? {
        val map = YtDlpJsonCodec.parseJsonObject(rawJson) ?: return null
        if (map.isEmpty()) return null
        return ParsedMpvSnapshot(
            isLoaded = map["is_loaded"] as? Boolean ?: false,
            isPlaying = map["is_playing"] as? Boolean ?: false,
            eofReached = map["eof_reached"] as? Boolean ?: false,
            positionMs = (map["position_ms"] as? Number)?.toLong() ?: 0L,
            durationMs = (map["duration_ms"] as? Number)?.toLong() ?: 0L,
            videoWidth = (map["video_width"] as? Number)?.toInt() ?: 0,
            videoHeight = (map["video_height"] as? Number)?.toInt() ?: 0,
            sampleRateHz = (map["sample_rate_hz"] as? Number)?.toInt()?.takeIf { it > 0 } ?: 48000,
            channels = (map["channels"] as? Number)?.toInt()?.takeIf { it > 0 } ?: 2,
            videoCodec = (map["video_codec"] as? String).orEmpty(),
            audioCodec = (map["audio_codec"] as? String).orEmpty(),
            hwdecCurrent = (map["hwdec_current"] as? String).orEmpty(),
            hasVideo = map["has_video"] as? Boolean ?: false,
            sessionEpoch = (map["session_epoch"] as? Number)?.toLong() ?: 0L,
            surfaceEpoch = (map["surface_epoch"] as? Number)?.toLong() ?: 0L,
            stallRecoveries = (map["stall_recoveries"] as? Number)?.toInt() ?: 0,
            seeking = map["seeking"] as? Boolean ?: false,
            buffering = map["buffering"] as? Boolean ?: false,
            cacheMs = (map["cache_ms"] as? Number)?.toLong() ?: 0L,
            voCurrent = (map["vo_current"] as? String).orEmpty(),
            videoRotate = (map["video_rotate"] as? Number)?.toInt() ?: 0,
            lastError = (map["last_error"] as? String)?.takeIf { it.isNotBlank() }
        )
    }
}

data class PendingSeekResolution(
    val seekTargetMs: Long?,
    val nextPendingSeekMs: Long,
    val effectivePositionMs: Long
)

/** How long to wait before asking mpv again. The end of a song is only seen by asking, so it is asked often there. */
object PlayerPollPolicy {
    fun intervalMs(seekPending: Boolean, isPlaying: Boolean, positionShown: Boolean, positionMs: Long, durationMs: Long): Long = when {
        seekPending -> 150L
        !isPlaying -> 1_000L
        positionShown || positionMs < 2_000L || durationMs - positionMs in 0L..2_000L -> 200L
        else -> 1_000L
    }
}

object MpvPendingSeekResolver {
    fun resolve(
        pendingSeekMs: Long,
        snap: ParsedMpvSnapshot,
        effectiveDurationMs: Long
    ): PendingSeekResolution {
        if (pendingSeekMs > 0L) {
            val dur = snap.durationMs.takeIf { it > 0L } ?: effectiveDurationMs
            return if (snap.isLoaded && dur > 0L) {
                val target = pendingSeekMs.coerceIn(0L, dur)
                val reached = snap.positionMs >= (target - 3_000L)
                PendingSeekResolution(
                    seekTargetMs = if (reached) null else target,
                    nextPendingSeekMs = if (reached) 0L else pendingSeekMs,
                    effectivePositionMs = if (reached) snap.positionMs else target
                )
            } else {
                PendingSeekResolution(
                    seekTargetMs = null,
                    nextPendingSeekMs = pendingSeekMs,
                    effectivePositionMs = pendingSeekMs
                )
            }
        }
        val pos = if (snap.eofReached && effectiveDurationMs > 0L) {
            effectiveDurationMs
        } else {
            snap.positionMs
        }
        return PendingSeekResolution(
            seekTargetMs = null,
            nextPendingSeekMs = 0L,
            effectivePositionMs = pos
        )
    }
}

/**
 * Pure retry policy matching upstream YTDLnis `PreviewStream.kt` (`MAX_FETCHES = 2`).
 */
object StreamRetryPolicy {
    const val MAX_FETCHES: Int = 2

    fun errorKey(
        loadSeq: Long,
        mediaKey: String,
        errorMessage: String,
        filePath: String
    ): String = "$loadSeq|$mediaKey|$errorMessage|$filePath"

    fun shouldRetry(
        isLiveStream: Boolean,
        sourceUrl: String,
        errorMessage: String?,
        retryCount: Int
    ): Boolean {
        if (!isLiveStream) return false
        if (errorMessage.isNullOrBlank()) return false
        if (retryCount >= MAX_FETCHES) return false
        val clean = sourceUrl.trim()
        if (!clean.startsWith("http://", ignoreCase = true) &&
            !clean.startsWith("https://", ignoreCase = true)
        ) {
            return false
        }
        return !YtDlpExtractorEngine.looksLikeDirectMediaUrl(clean)
    }
}

data class PlayerTelemetry(
    val engineBackend: EngineBackend = EngineBackend.KOTLIN_NATIVE,
    val decoderEngineLabel: String = "Kotlin Native PCM",
    val codecLabel: String = "AAC",
    val hwdecLabel: String = "",
    val sampleRateHz: Int = 44100,
    val channels: Int = 2,
    val bitrateKbps: Int = 192,
    val bufferLatencyMs: Int = 18,
    val hasVideo: Boolean = false,
    val videoResolution: String = ""
)

data class PlayerUiState(
    val mediaKey: String = "",
    val sourceUrl: String = "",
    val filePath: String = "",
    val title: String = "",
    val author: String = "",
    val description: String = "",
    val thumbnailUrl: String = "",
    val isLoaded: Boolean = false,
    val isPlaying: Boolean = false,
    val eofReached: Boolean = false,
    val isSeeking: Boolean = false,
    /** Standing still until the network brings more. */
    val isBuffering: Boolean = false,
    val isLiveStream: Boolean = false,
    val isDucked: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val videoWidth: Int = 0,
    val videoHeight: Int = 0,
    val videoRotate: Int = 0,
    val playbackSpeed: Float = 1.0f,
    val aspectMode: VideoAspectMode = VideoAspectMode.FIT,
    val loopStartMs: Long? = null,
    val loopEndMs: Long? = null,
    val isAbLoopEnabled: Boolean = false,
    val audioStreamUrl: String? = null,
    val availableFormats: List<ParsedYtDlpFormat> = emptyList(),
    val activeFormatId: String? = null,
    val waveformBars: List<Float> = emptyList(),
    val telemetry: PlayerTelemetry = PlayerTelemetry(),
    val errorMessage: String? = null
)

/**
 * Unified Rust-architecture Media Player Engine (ADR-0002):
 * 1. Rust Core + `libmpv` FFI (`nativeMpv*`): hardware `MediaCodec` + multi-codec local video
 *    (MKV, HEVC, AV1, VP9, FLAC/Opus/AC3), `content://` descriptors, and live `yt-dlp` streams
 *    with custom HTTP headers & dual DASH video+audio sync.
 * 2. Rust Symphonia JNI (`nativePlayer*`): pure-Rust 16-bit PCM pull into `AudioTrack(MODE_STREAM)`
 *    and waveform bar extraction for local audio files.
 * 3. Android hardware `MediaPlayer` fallback when native `.so` binaries are absent (e.g. JVM tests).
 */
class FerroPlayerEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val cutterEngine: NativeMediaCutterEngine
) {
    private val _state = MutableStateFlow(PlayerUiState())
    val state: StateFlow<PlayerUiState> = _state.asStateFlow()

    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val focusStateMachine = AudioFocusStateMachine()
    private var audioFocusRequest: AudioFocusRequest? = null
    private var hasAudioFocus: Boolean = false

    private val focusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        scope.launch(Dispatchers.Main) {
            val action = focusStateMachine.onFocusChange(focusChange, _state.value.isPlaying)
            applyAudioFocusAction(action)
        }
    }

    private val surfaceLock = Any()
    private var mediaPlayer: MediaPlayer? = null
    @Volatile
    private var attachedHolder: SurfaceHolder? = null
    private var positionJob: Job? = null
    private var waveformJob: Job? = null

    private val blackBarScanner = BlackBarScanner(scope, _state) { attachedHolder }

    /** Detected black bars per media key, in unrotated video space. */
    val blackBars: StateFlow<Map<String, BlackBarState>> = blackBarScanner.bars

    fun setAutoCropBlackBars(enabled: Boolean) = blackBarScanner.setEnabled(enabled)

    @Volatile
    private var mpvHandle: Long = -1L
    @Volatile
    private var pendingMpvHandle: Long = -1L
    @Volatile
    private var pendingSeekMs: Long = 0L
    @Volatile
    private var pendingInitialSpeed: Float? = null
    @Volatile
    private var pendingInitialRotate: Int = 0
    @Volatile
    private var positionShown: Boolean = false
    @Volatile
    private var appVisible: Boolean = true
    private var pendingSeekRetries: Int = 0
    private var lastPendingSeekSentAtMs: Long = 0L
    private var userRotationOverrideDeg: Int? = null

    /** True while a screen with the position on it is open. */
    fun setPositionShown(shown: Boolean) {
        positionShown = shown
    }

    fun setAppVisible(visible: Boolean) {
        appVisible = visible
    }

    /** A tiny surface nobody sees, for a video whose screen is off. */
    private val unseenSurface: Surface by lazy {
        val thread = HandlerThread("FerroUnseenVideo").apply { start() }
        unseenReader.apply {
            // The pictures are only thrown away; one in another format is given back by the reader, which then throws
            setOnImageAvailableListener({ runCatching { it.acquireLatestImage()?.close() } }, Handler(thread.looper))
        }.surface
    }
    private val unseenReader by lazy { ImageReader.newInstance(UNSEEN_PX, UNSEEN_PX, PixelFormat.RGBX_8888, 3) }

    private var unseenJob: Job? = null
    var backgroundSaveMode = true

    /** Asked when the phone's screen goes dark over a video: whether it goes on as sound. */
    var onScreenDark: () -> Boolean = { false }

    /** Asked to load the stream again, from this position, when its link is past its end: seeking in it only waits. */
    var onLinkExpired: (Long) -> Unit = {}
    private var streamLink = ""
    private var screenOnReceiver: BroadcastReceiver? = null

    /**
     * Goes on as sound with the picture still loaded, unseen, so it is back at once. On battery
     * only the sound goes on after [UNSEEN_LIMIT_MS] ([backgroundSaveMode]), until the screen lights up:
     * the picture is then loaded again while the phone is being unlocked.
     */
    private fun loadUnseen(handle: Long): Boolean {
        stopUnseen()
        val ok = runCatching { RustNativeBridge.nativeMpvAttachSurface(handle, unseenSurface) }.getOrDefault(false)
        runCatching { RustNativeBridge.nativeMpvSetSurfaceSize(handle, UNSEEN_PX, UNSEEN_PX) }
        unseenJob = scope.launch {
            do delay(UNSEEN_LIMIT_MS) while (!backgroundSaveMode || ChargingStateMonitor(context) {}.isCharging)
            synchronized(surfaceLock) {
                if (attachedHolder != null || mpvHandle <= 0L) return@launch
                runCatching { RustNativeBridge.nativeMpvAttachSurface(mpvHandle, null) }
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(context: Context, intent: Intent) = synchronized(surfaceLock) {
                        if (attachedHolder == null && mpvHandle > 0L && backgroundAudio && _state.value.isPlaying) {
                            loadUnseen(mpvHandle)
                        }
                    }
                }
                context.registerReceiver(receiver, IntentFilter(Intent.ACTION_SCREEN_ON))
                screenOnReceiver = receiver
            }
        }
        return ok
    }

    private fun stopUnseen() {
        unseenJob?.cancel()
        screenOnReceiver?.let { context.unregisterReceiver(it) }
        screenOnReceiver = null
    }

    private var backgroundAudio = false

    /** The owner asked for sound alone, so losing the screen does not pause, lit or not. Ends when the video has a screen again. */
    @Volatile private var soundOnly = false

    /** The same playback goes on without its picture once the small window is closed. */
    fun goSoundOnly() {
        soundOnly = true
        play()
    }

    /**
     * While on, a video that loses its screen goes on as sound. The editor pauses instead, as it always did.
     */
    private fun setBackgroundAudio(on: Boolean) = synchronized(surfaceLock) {
        backgroundAudio = on && !videoShaderPaused
        listOf(mpvHandle, pendingMpvHandle).filter { it > 0L }.forEach {
            runCatching { RustNativeBridge.nativeMpvSetBackgroundAudio(it, backgroundAudio) }
        }
    }

    @Volatile private var videoShaderPath = ""
    @Volatile private var videoShaderPaused = false

    /** Path of the picture effect's shader; empty for none. */
    fun setVideoShader(path: String) {
        videoShaderPath = path
        applyVideoShader(mpvHandle)
    }

    /** The editor exports the original picture, so it must also show it. */
    fun pauseVideoShader(paused: Boolean) {
        videoShaderPaused = paused
        applyVideoShader(mpvHandle)
    }

    @Volatile private var inSmallWindow = false
    private var smallWindowJob: Job? = null

    /** The picture effect cannot be seen in the small window, and takes nearly half of the GPU's work there. */
    fun setInSmallWindow(on: Boolean) {
        inSmallWindow = on
        smallWindowJob?.cancel()
        smallWindowJob = scope.launch {
            delay(WINDOW_SETTLES_MS)
            applyVideoShader(mpvHandle)
        }
    }

    @Volatile private var savesPower = false

    /** The picture effect rests while power is saved. */
    fun setSavesPower(on: Boolean) {
        savesPower = on
        applyVideoShader(mpvHandle)
    }

    private fun applyVideoShader(handle: Long) {
        if (handle <= 0L) return
        val path = if (videoShaderPaused || inSmallWindow || savesPower) "" else videoShaderPath
        scope.launch(Dispatchers.IO) { runCatching { RustNativeBridge.nativeMpvSetVideoShader(handle, path) } }
    }

    fun rotateVideoClockwise() {
        val current = userRotationOverrideDeg ?: _state.value.videoRotate
        val next = ((current + 90) % 360 + 360) % 360
        setVideoRotation(next)
    }

    fun setVideoRotation(degrees: Int) {
        val norm = ((degrees % 360) + 360) % 360
        userRotationOverrideDeg = norm
        pendingInitialRotate = 0
        _state.update { it.copy(videoRotate = norm) }
        val handle = mpvHandle
        if (handle > 0L) {
            scope.launch(Dispatchers.IO) {
                val ok = runCatching {
                    RustNativeBridge.nativeMpvSetVideoRotate(handle, norm)
                }.getOrDefault(false)
                android.util.Log.d("FerroPlayer", "setVideoRotation deg=$norm handle=$handle ok=$ok")
            }
        }
    }

    fun updateMetadata(
        title: String,
        author: String,
        thumbnailUrl: String,
        description: String = _state.value.description
    ) {
        _state.update { cur ->
            cur.copy(
                title = title.ifBlank { cur.title },
                author = author.ifBlank { cur.author },
                description = description,
                thumbnailUrl = thumbnailUrl
            )
        }
    }
    private var activeParcelFd: ParcelFileDescriptor? = null
    private val loadGeneration = java.util.concurrent.atomic.AtomicLong(0L)
    var onBeforeStateReset: ((PlayerUiState) -> Unit)? = null

    private var rustHandle: Long = -1L
    private var rustAudioTrack: AudioTrack? = null
    private var rustPullJob: Job? = null
    private val rustBytesConsumed = java.util.concurrent.atomic.AtomicLong(0L)

    var musicSession: MusicSession? = null
    private val activeMusic: MusicSession? get() = musicSession?.takeIf { it.isActive }

    fun refreshNotification() = mediaNotificationManager.refresh()

    private val mediaNotificationManager = FerroMediaNotificationManager(
        context = context,
        scope = scope,
        playerState = _state,
        onPlay = { play() },
        onPause = { pause() },
        onTogglePlayPause = { togglePlayPause() },
        onRewind = { activeMusic?.skipPrevious() ?: skipBy(-10_000L) },
        onForward = { activeMusic?.skipNext() ?: skipBy(10_000L) },
        onSeekTo = { seekTo(it) },
        onClose = { closePlayer() },
        musicSession = { musicSession }
    ).also { it.start() }

    suspend fun loadFile(
        file: File,
        title: String,
        author: String,
        thumbnailUrl: String = "",
        sourceUrl: String = "",
        initialPositionMs: Long = 0L,
        description: String = "",
        initialSpeed: Float? = null,
        initialRotate: Int = 0
    ) {
        val preservedSpeed = (initialSpeed ?: 1.0f).coerceIn(0.25f, 4.0f)
        releaseInternal()
        if (!file.exists()) {
            _state.update { it.copy(isLoaded = false, errorMessage = AppText.t("Tệp không tồn tại trên thiết bị", "The file is not on this phone")) }
            return
        }

        val myGen = loadGeneration.get()
        val metadata = cutterEngine.inspectFile(file)
        // Another file was chosen while this one was read
        if (loadGeneration.get() != myGen) return
        // Only files without a picture show their waveform. It takes a full decode, so it comes later.
        if (!metadata.hasVideo) loadWaveformInBackground(file)
        val extLower = file.extension.lowercase()
        val isMultiCodecVideo = metadata.hasVideo || extLower in MULTI_CODEC_VIDEO_EXTS
        val safeInitialPos = initialPositionMs.coerceAtLeast(0L)

        // 1. Prefer Rust Core + libmpv FFI for all video & multi-codec files
        if (RustNativeBridge.isMpvLoaded && (isMultiCodecVideo || extLower in MULTI_CODEC_AUDIO_EXTS)) {
            val loaded = openWithRustMpv(
                mediaKey = file.absolutePath,
                sourceUrl = sourceUrl,
                mediaUrl = file.absolutePath,
                audioUrl = null,
                headers = emptyMap(),
                title = title,
                author = author,
                description = description,
                thumbnailUrl = thumbnailUrl,
                durationHintMs = metadata.durationMs,
                videoWidthHint = metadata.videoWidth,
                videoHeightHint = metadata.videoHeight,
                isVideoHint = isMultiCodecVideo,
                isLiveStream = false,
                waveform = emptyList(),
                displayPath = file.absolutePath,
                initialPositionMs = safeInitialPos,
                initialSpeed = preservedSpeed,
                expectedGen = myGen,
                initialRotate = initialRotate
            )
            if (loaded || loadGeneration.get() != myGen) return
        }

        // 2. Pure-Rust Symphonia PCM pull for local audio files
        val useRustAudio = RustNativeBridge.isRustLoaded && !isMultiCodecVideo
        if (useRustAudio) {
            val handle = RustNativeBridge.nativePlayerOpen(file.absolutePath)
            if (handle > 0L) {
                rustHandle = handle
                rustBytesConsumed.set(0L)
                val clampedInit = if (metadata.durationMs > 0L) {
                    safeInitialPos.coerceIn(0L, metadata.durationMs)
                } else {
                    safeInitialPos
                }
                _state.value = PlayerUiState(
                    mediaKey = file.absolutePath,
                    sourceUrl = sourceUrl,
                    filePath = file.absolutePath,
                    title = title,
                    author = author,
                    description = description,
                    thumbnailUrl = thumbnailUrl,
                    isLoaded = true,
                    isPlaying = false,
                    eofReached = false,
                    positionMs = clampedInit,
                    durationMs = metadata.durationMs,
                    playbackSpeed = preservedSpeed,
                    aspectMode = _state.value.aspectMode,
                    telemetry = PlayerTelemetry(
                        engineBackend = EngineBackend.RUST_JNI,
                        decoderEngineLabel = "Rust Symphonia JNI",
                        codecLabel = metadata.codecLabel,
                        sampleRateHz = metadata.sampleRateHz,
                        channels = metadata.channelCount,
                        bitrateKbps = metadata.bitrateKbps,
                        bufferLatencyMs = 11,
                        hasVideo = false
                    )
                )
                if (clampedInit > 0L) {
                    seekTo(clampedInit)
                }
                play()
                return
            }
        }

        // 3. Fallback: Native Android MediaPlayer
        openWithMediaPlayer(
            mediaKey = file.absolutePath,
            sourceUrl = sourceUrl,
            title = title,
            author = author,
            thumbnailUrl = thumbnailUrl,
            displayPath = file.absolutePath,
            durationHintMs = metadata.durationMs,
            videoWidthHint = metadata.videoWidth,
            videoHeightHint = metadata.videoHeight,
            isVideo = isMultiCodecVideo,
            isLiveStream = false,
            waveform = emptyList(),
            codecHint = metadata.codecLabel,
            sampleRateHint = metadata.sampleRateHz,
            channelsHint = metadata.channelCount,
            bitrateHint = metadata.bitrateKbps,
            videoResHint = if (metadata.hasVideo && metadata.videoWidth > 0) {
                "${metadata.videoWidth}×${metadata.videoHeight}"
            } else "",
            initialPositionMs = safeInitialPos,
            initialSpeed = preservedSpeed,
            initialRotate = initialRotate,
            expectedGen = myGen
        ) { mp ->
            mp.setDataSource(file.absolutePath)
        }
    }

    /**
     * Plays a MediaStore `content://` URI directly without copying large video files to app storage.
     * Uses Rust + `libmpv` FFI via `fd://<fd>` when available, falling back to Android `MediaPlayer`.
     */
    suspend fun loadUri(
        uri: Uri,
        title: String,
        author: String,
        durationHintMs: Long = 0L,
        isVideo: Boolean = true,
        initialPositionMs: Long = 0L,
        description: String = "",
        initialSpeed: Float? = null,
        initialRotate: Int = 0
    ) {
        val preservedSpeed = (initialSpeed ?: 1.0f).coerceIn(0.25f, 4.0f)
        releaseInternal()
        val defaultWave = List(64) { idx -> 0.25f + 0.5f * ((idx % 7) / 6f) }
        val safeInitialPos = initialPositionMs.coerceAtLeast(0L)

        val myGen = loadGeneration.get()
        if (RustNativeBridge.isMpvLoaded) {
            val pfd = withContext(Dispatchers.IO) {
                runCatching { context.contentResolver.openFileDescriptor(uri, "r") }.getOrNull()
            }
            if (pfd != null) {
                if (loadGeneration.get() != myGen) {
                    runCatching { pfd.close() }
                    return
                }
                activeParcelFd = pfd
                val loaded = openWithRustMpv(
                    mediaKey = uri.toString(),
                    sourceUrl = "",
                    mediaUrl = "fd://${pfd.fd}",
                    audioUrl = null,
                    headers = emptyMap(),
                    title = title,
                    author = author,
                    description = description,
                    durationHintMs = durationHintMs,
                    isVideoHint = isVideo,
                    isLiveStream = false,
                    waveform = defaultWave,
                    displayPath = uri.toString(),
                    initialPositionMs = safeInitialPos,
                    initialSpeed = preservedSpeed,
                    expectedGen = myGen,
                    initialRotate = initialRotate
                )
                if (loaded) return
                runCatching { pfd.close() }
                if (activeParcelFd === pfd) activeParcelFd = null
            }
        }

        openWithMediaPlayer(
            mediaKey = uri.toString(),
            sourceUrl = "",
            title = title,
            author = author,
            displayPath = uri.toString(),
            durationHintMs = durationHintMs,
            isVideo = isVideo,
            isLiveStream = false,
            waveform = defaultWave,
            codecHint = if (isVideo) "HW Video" else "Audio",
            initialPositionMs = safeInitialPos,
            initialSpeed = preservedSpeed,
            initialRotate = initialRotate,
            expectedGen = myGen
        ) { mp ->
            mp.setDataSource(context, uri)
        }
    }

    /**
     * Streams a live `yt-dlp` extracted URL (including separate DASH video + audio URLs and custom
     * HTTP headers) directly through Rust Core + `libmpv` FFI with `MediaCodec` hardware decoding.
     * Speed and rotation have no default: a caller that forgot them reset the video to 1.0x, and the
     * history recorder then saved that over the user's choice.
     */
    private fun isNetworkUrl(url: String) = url.substringBefore("://", "").lowercase() in setOf("http", "https", "rtmp", "rtmps", "rtsp")

    suspend fun loadStream(
        streamUrl: String,
        audioUrl: String? = null,
        httpHeaders: Map<String, String> = emptyMap(),
        title: String,
        author: String,
        thumbnailUrl: String = "",
        durationHintMs: Long = 0L,
        isVideo: Boolean = true,
        sourceUrl: String = streamUrl,
        mediaKeyOverride: String? = null,
        initialPositionMs: Long = 0L,
        availableFormats: List<ParsedYtDlpFormat> = emptyList(),
        activeFormatId: String? = null,
        description: String = "",
        initialSpeed: Float?,
        initialRotate: Int
    ) {
        val preservedSpeed = (initialSpeed ?: 1.0f).coerceIn(0.25f, 4.0f)
        val cleanUrl = streamUrl.trim()
        val cleanSourceUrl = sourceUrl.trim().ifBlank { cleanUrl }
        val resolvedMediaKey = mediaKeyOverride?.trim()?.takeIf { it.isNotBlank() } ?: cleanSourceUrl
        val sameMedia = _state.value.mediaKey == resolvedMediaKey
        val prevWidth = if (sameMedia) _state.value.videoWidth else 0
        val prevHeight = if (sameMedia) _state.value.videoHeight else 0
        releaseInternal()
        streamLink = cleanUrl
        // The page names these addresses; one like file:// or fd:// would open something on the phone
        if (!isNetworkUrl(cleanUrl) || (!audioUrl.isNullOrBlank() && !isNetworkUrl(audioUrl.trim()))) {
            _state.update { it.copy(isLoaded = false, errorMessage = AppText.t("URL phát trực tiếp không hợp lệ", "Invalid stream URL")) }
            return
        }
        val myGen = loadGeneration.get()
        val streamWave = List(64) { idx -> 0.22f + 0.58f * ((idx * 3 % 11) / 10f) }
        val safeInitialPos = initialPositionMs.coerceAtLeast(0L)

        if (RustNativeBridge.isMpvLoaded) {
            val loaded = openWithRustMpv(
                mediaKey = resolvedMediaKey,
                sourceUrl = cleanSourceUrl,
                mediaUrl = cleanUrl,
                audioUrl = audioUrl?.takeIf { it.isNotBlank() },
                headers = httpHeaders,
                title = title,
                author = author,
                description = description,
                thumbnailUrl = thumbnailUrl,
                durationHintMs = durationHintMs,
                videoWidthHint = prevWidth,
                videoHeightHint = prevHeight,
                isVideoHint = isVideo,
                isLiveStream = true,
                waveform = streamWave,
                displayPath = cleanUrl,
                initialPositionMs = safeInitialPos,
                initialSpeed = preservedSpeed,
                availableFormats = availableFormats,
                activeFormatId = activeFormatId,
                expectedGen = myGen,
                initialRotate = initialRotate
            )
            if (loaded) return
        }

        // Fallback to MediaPlayer with HTTP headers when libmpv is not available
        openWithMediaPlayer(
            mediaKey = resolvedMediaKey,
            sourceUrl = cleanSourceUrl,
            title = title,
            author = author,
            thumbnailUrl = thumbnailUrl,
            displayPath = cleanUrl,
            durationHintMs = durationHintMs,
            videoWidthHint = prevWidth,
            videoHeightHint = prevHeight,
            isVideo = isVideo,
            isLiveStream = true,
            waveform = streamWave,
            codecHint = if (isVideo) "Stream HW" else "Stream Audio",
            initialPositionMs = safeInitialPos,
            initialSpeed = preservedSpeed,
            availableFormats = availableFormats,
            activeFormatId = activeFormatId,
            description = description,
            initialRotate = initialRotate,
            expectedGen = myGen
        ) { mp ->
            mp.setDataSource(context, Uri.parse(cleanUrl), httpHeaders)
        }
    }

    private suspend fun openWithRustMpv(
        mediaKey: String,
        sourceUrl: String,
        mediaUrl: String,
        audioUrl: String?,
        headers: Map<String, String>,
        title: String,
        author: String,
        thumbnailUrl: String = "",
        durationHintMs: Long,
        videoWidthHint: Int = 0,
        videoHeightHint: Int = 0,
        isVideoHint: Boolean,
        isLiveStream: Boolean,
        waveform: List<Float>,
        displayPath: String,
        initialPositionMs: Long = 0L,
        initialSpeed: Float = 1.0f,
        availableFormats: List<ParsedYtDlpFormat> = emptyList(),
        activeFormatId: String? = null,
        expectedGen: Long = loadGeneration.get(),
        description: String = "",
        initialRotate: Int = 0
    ): Boolean = withContext(Dispatchers.IO) {
        TrustedCertificates.prepare(context)
        val handle = runCatching { RustNativeBridge.nativeMpvCreate() }.getOrDefault(-1L)
        if (handle <= 0L) return@withContext false

        if (loadGeneration.get() != expectedGen) {
            runCatching { RustNativeBridge.nativeMpvDestroy(handle) }
            return@withContext false
        }

        val hadSurfaceAtAttach: Boolean
        synchronized(surfaceLock) {
            pendingMpvHandle = handle
            runCatching { RustNativeBridge.nativeMpvSetBackgroundAudio(handle, backgroundAudio) }
            val surface = attachedHolder?.surface?.takeIf { it.isValid }
            hadSurfaceAtAttach = surface != null
            if (surface != null) {
                runCatching { RustNativeBridge.nativeMpvAttachSurface(handle, surface) }
            }
        }

        val headersJson = YtDlpJsonCodec.mapToJson(headers)
        val loadRes = runCatching {
            RustNativeBridge.nativeMpvLoadMedia(handle, mediaUrl, audioUrl, headersJson, title)
        }.getOrDefault("")
        android.util.Log.d(
            "FerroPlayer",
            "openWithRustMpv handle=$handle url=${mediaUrl.take(80)} audio=${audioUrl?.take(60)} hdrKeys=${headers.keys.joinToString(",")} hasSurface=$hadSurfaceAtAttach res=${loadRes.take(120)}"
        )
        val parsed = YtDlpJsonCodec.parseJsonObject(loadRes)
        if (parsed == null || parsed["error"] != null || loadGeneration.get() != expectedGen) {
            synchronized(surfaceLock) {
                if (pendingMpvHandle == handle) pendingMpvHandle = -1L
            }
            runCatching { RustNativeBridge.nativeMpvDestroy(handle) }
            return@withContext false
        }

        synchronized(surfaceLock) {
            mpvHandle = handle
            if (pendingMpvHandle == handle) pendingMpvHandle = -1L
            // If `surfaceDestroyed` fired while `nativeMpvLoadMedia` ran on IO, ensure detached.
            if (attachedHolder == null && hadSurfaceAtAttach) {
                runCatching { RustNativeBridge.nativeMpvAttachSurface(handle, null) }
            }
        }
        pendingSeekMs = initialPositionMs.coerceAtLeast(0L)
        pendingSeekRetries = 0
        lastPendingSeekSentAtMs = 0L
        val safeRotate = ((initialRotate % 360) + 360) % 360
        userRotationOverrideDeg = safeRotate.takeIf { it != 0 }
        val currentAspect = _state.value.aspectMode
        val safeSpeed = initialSpeed.coerceIn(0.25f, 4.0f)
        pendingInitialSpeed = safeSpeed
        pendingInitialRotate = safeRotate
        runCatching { RustNativeBridge.nativeMpvSetAspectMode(handle, currentAspect.nativeCode) }
        runCatching { RustNativeBridge.nativeMpvSetSpeed(handle, safeSpeed.toDouble()) }
        if (safeRotate != 0) {
            runCatching { RustNativeBridge.nativeMpvSetVideoRotate(handle, safeRotate) }
        }
        applyVideoShader(handle)

        val label = if (audioUrl != null) "Rust + libmpv FFI (DASH Sync)" else "Rust + libmpv FFI"
        withContext(Dispatchers.Main) {
            if (loadGeneration.get() != expectedGen) {
                if (mpvHandle == handle) mpvHandle = -1L
                runCatching { RustNativeBridge.nativeMpvDestroy(handle) }
                return@withContext false
            }
            _state.value = PlayerUiState(
                mediaKey = mediaKey,
                sourceUrl = sourceUrl,
                filePath = displayPath,
                title = title,
                author = author,
                description = description,
                thumbnailUrl = thumbnailUrl,
                isLoaded = true,
                isPlaying = true,
                eofReached = false,
                isLiveStream = isLiveStream,
                positionMs = initialPositionMs.coerceAtLeast(0L),
                durationMs = durationHintMs,
                videoWidth = videoWidthHint,
                videoHeight = videoHeightHint,
                videoRotate = safeRotate,
                playbackSpeed = safeSpeed,
                aspectMode = currentAspect,
                audioStreamUrl = audioUrl,
                availableFormats = availableFormats,
                activeFormatId = activeFormatId,
                waveformBars = waveform,
                telemetry = PlayerTelemetry(
                    engineBackend = EngineBackend.RUST_JNI,
                    decoderEngineLabel = label,
                    codecLabel = if (isVideoHint) "libmpv MediaCodec" else "libmpv Audio",
                    hwdecLabel = "mediacodec",
                    sampleRateHz = 48000,
                    channels = 2,
                    bitrateKbps = 0,
                    bufferLatencyMs = 12,
                    hasVideo = isVideoHint
                )
            )
            val granted = requestAudioFocus()
            if (!granted) {
                runCatching { RustNativeBridge.nativeMpvPause(handle) }
                _state.update { it.copy(isPlaying = false) }
            } else if (!isVideoHint) {
                // The Rust core loads paused until a video surface is attached; sound has none to wait for
                runCatching { RustNativeBridge.nativeMpvPlay(handle) }
            }
            startPositionTicker()
            true
        }
    }

    private suspend fun openWithMediaPlayer(
        mediaKey: String,
        sourceUrl: String,
        title: String,
        author: String,
        thumbnailUrl: String = "",
        displayPath: String,
        durationHintMs: Long,
        videoWidthHint: Int = 0,
        videoHeightHint: Int = 0,
        isVideo: Boolean,
        isLiveStream: Boolean,
        waveform: List<Float>,
        codecHint: String,
        sampleRateHint: Int = 44100,
        channelsHint: Int = 2,
        bitrateHint: Int = 0,
        videoResHint: String = "",
        initialPositionMs: Long = 0L,
        initialSpeed: Float = 1.0f,
        availableFormats: List<ParsedYtDlpFormat> = emptyList(),
        activeFormatId: String? = null,
        description: String = "",
        initialRotate: Int = 0,
        expectedGen: Long,
        configureSource: (MediaPlayer) -> Unit
    ) {
        withContext(Dispatchers.Main) {
            if (loadGeneration.get() != expectedGen) return@withContext
            runCatching {
                val safeSpeed = initialSpeed.coerceIn(0.25f, 4.0f)
                val safeRotate = ((initialRotate % 360) + 360) % 360
                userRotationOverrideDeg = safeRotate.takeIf { it != 0 }
                val mp = MediaPlayer().apply {
                    setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    configureSource(this)
                    attachedHolder?.let { holder ->
                        if (isVideo) setDisplay(holder)
                    }
                    prepare()
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && safeSpeed != 1.0f) {
                        runCatching { playbackParams = PlaybackParams().setSpeed(safeSpeed) }
                    }
                    setOnVideoSizeChangedListener { _, w, h ->
                        if (w > 0 && h > 0) {
                            _state.update { s ->
                                s.copy(
                                    videoWidth = w,
                                    videoHeight = h,
                                    telemetry = s.telemetry.copy(videoResolution = "${w}×${h}")
                                )
                            }
                        }
                    }
                    setOnCompletionListener {
                        _state.update { s ->
                            s.copy(
                                isPlaying = false,
                                eofReached = true,
                                positionMs = s.durationMs
                            )
                        }
                    }
                }
                mediaPlayer = mp
                val realDuration = mp.duration.toLong().coerceAtLeast(durationHintMs)
                val clampedInit = if (realDuration > 0L) {
                    initialPositionMs.coerceIn(0L, realDuration)
                } else {
                    initialPositionMs.coerceAtLeast(0L)
                }
                if (clampedInit > 0L) {
                    runCatching { mp.seekTo(clampedInit.toInt()) }
                }
                val resolvedW = mp.videoWidth.takeIf { it > 0 } ?: videoWidthHint
                val resolvedH = mp.videoHeight.takeIf { it > 0 } ?: videoHeightHint
                val resText = when {
                    videoResHint.isNotBlank() -> videoResHint
                    isVideo && resolvedW > 0 -> "${resolvedW}×${resolvedH}"
                    else -> ""
                }
                _state.value = PlayerUiState(
                    mediaKey = mediaKey,
                    sourceUrl = sourceUrl,
                    filePath = displayPath,
                    title = title,
                    author = author,
                    description = description,
                    thumbnailUrl = thumbnailUrl,
                    isLoaded = true,
                    isPlaying = false,
                    eofReached = false,
                    isLiveStream = isLiveStream,
                    positionMs = clampedInit,
                    durationMs = realDuration,
                    videoWidth = resolvedW,
                    videoHeight = resolvedH,
                    videoRotate = safeRotate,
                    playbackSpeed = safeSpeed,
                    aspectMode = _state.value.aspectMode,
                    availableFormats = availableFormats,
                    activeFormatId = activeFormatId,
                    waveformBars = waveform,
                    telemetry = PlayerTelemetry(
                        engineBackend = EngineBackend.KOTLIN_NATIVE,
                        decoderEngineLabel = "Kotlin Native MediaPlayer",
                        codecLabel = codecHint,
                        sampleRateHz = sampleRateHint,
                        channels = channelsHint,
                        bitrateKbps = bitrateHint,
                        bufferLatencyMs = 18,
                        hasVideo = isVideo,
                        videoResolution = resText
                    )
                )
                play()
            }.onFailure { err ->
                _state.update {
                    it.copy(
                        isLoaded = false,
                        errorMessage = AppText.t("Không thể mở trình phát: ${err.message}", "Cannot open the player: ${err.message}")
                    )
                }
            }
        }
    }

    fun attachVideoSurface(holder: SurfaceHolder?) {
        synchronized(surfaceLock) {
            attachedHolder = holder
            stopUnseen()
            if (holder != null) {
                soundOnly = false
                setBackgroundAudio(false)
            }
            val activeHandle = if (mpvHandle > 0L) mpvHandle else pendingMpvHandle
            if (activeHandle > 0L) {
                val surface = holder?.surface?.takeIf { it.isValid }
                val ok = runCatching { RustNativeBridge.nativeMpvAttachSurface(activeHandle, surface) }.getOrDefault(false)
                android.util.Log.d("FerroPlayer", "attachVideoSurface handle=$activeHandle valid=${surface != null} ok=$ok")
                return
            }
        }
        runCatching {
            if (_state.value.telemetry.hasVideo) {
                mediaPlayer?.setDisplay(holder)
            }
        }
    }

    /**
     * Synchronously detaches the active SurfaceHolder (`vo=null`, `wid=0`, bumps `surface_epoch`)
     * before Android releases the `ANativeWindow`, including any in-flight `pendingMpvHandle`.
     * Prevents an old SurfaceView's `surfaceDestroyed` from detaching a newly created
     * fullscreen SurfaceView's holder during transitions.
     */
    fun detachVideoSurface(holder: SurfaceHolder) {
        synchronized(surfaceLock) {
            if (attachedHolder !== holder) return
            attachedHolder = null
            // Only a dark screen or the headphones button makes it sound alone. Leaving the app or closing the small window pauses, as ever
            if (soundOnly) setBackgroundAudio(true)
            else if (!context.getSystemService(PowerManager::class.java).isInteractive) setBackgroundAudio(onScreenDark())
            val activeHandle = if (mpvHandle > 0L) mpvHandle else pendingMpvHandle
            if (activeHandle > 0L) {
                val unseen = backgroundAudio && _state.value.isPlaying && !soundOnly
                val ok = if (unseen) loadUnseen(activeHandle)
                else runCatching { RustNativeBridge.nativeMpvAttachSurface(activeHandle, null) }.getOrDefault(false)
                android.util.Log.d("FerroPlayer", "detachVideoSurface handle=$activeHandle unseen=$unseen ok=$ok")
                return
            }
        }
        runCatching {
            if (_state.value.telemetry.hasVideo) {
                mediaPlayer?.setDisplay(null)
            }
        }
    }

    fun updateVideoSurfaceSize(width: Int, height: Int) {
        if (mpvHandle > 0L && width > 0 && height > 0) {
            runCatching { RustNativeBridge.nativeMpvSetSurfaceSize(mpvHandle, width, height) }
        }
    }

    fun play() {
        if (!requestAudioFocus()) return
        if (linkHasExpired()) return onLinkExpired(if (_state.value.eofReached) 0L else _state.value.positionMs)
        if (mpvHandle > 0L) {
            runCatching { RustNativeBridge.nativeMpvPlay(mpvHandle) }
            _state.update { it.copy(isPlaying = true, eofReached = false, errorMessage = null) }
            startPositionTicker()
            return
        }
        if (rustHandle > 0L) {
            _state.update { it.copy(eofReached = false) }
            startRustPcmPullLoop()
            return
        }
        val mp = mediaPlayer ?: return
        runCatching {
            if (!mp.isPlaying) {
                mp.start()
                _state.update { it.copy(isPlaying = true, eofReached = false, errorMessage = null) }
                startPositionTicker()
            }
        }
    }

    fun pause() {
        if (mpvHandle > 0L) {
            runCatching { RustNativeBridge.nativeMpvPause(mpvHandle) }
            _state.update { it.copy(isPlaying = false) }
            return
        }
        if (rustHandle > 0L) {
            rustPullJob?.cancel()
            runCatching { rustAudioTrack?.pause() }
            _state.update { it.copy(isPlaying = false) }
            return
        }
        val mp = mediaPlayer ?: return
        runCatching {
            if (mp.isPlaying) {
                mp.pause()
            }
            _state.update { it.copy(isPlaying = false) }
        }
    }

    private fun linkHasExpired() = _state.value.isLiveStream && LinkLookups.hasExpired(streamLink)

    fun togglePlayPause() {
        if (_state.value.isPlaying) pause() else play()
    }

    /** The player's own view, for the stream log. */
    @Volatile var lastSnapshot: ParsedMpvSnapshot? = null
        private set

    fun seekTo(targetMs: Long) {
        pendingSeekMs = 0L
        pendingSeekRetries = 0
        lastPendingSeekSentAtMs = 0L
        val duration = _state.value.durationMs
        val clamped = if (duration > 0L) {
            targetMs.coerceIn(0L, duration)
        } else {
            targetMs.coerceAtLeast(0L)
        }
        StreamLog.add("seek to ${clamped / 1000}s, link expired=${linkHasExpired()}")
        if (linkHasExpired()) return onLinkExpired(clamped)
        if (mpvHandle > 0L) {
            runCatching { RustNativeBridge.nativeMpvSeek(mpvHandle, clamped) }
            _state.update { it.copy(positionMs = clamped, eofReached = false) }
            return
        }
        if (rustHandle > 0L) {
            RustNativeBridge.nativePlayerSeek(rustHandle, clamped)
            val telemetry = _state.value.telemetry
            val bytesPerSec = (telemetry.sampleRateHz.toLong() * telemetry.channels.toLong() * 2L).coerceAtLeast(1L)
            rustBytesConsumed.set((clamped * bytesPerSec) / 1000L)
            _state.update { it.copy(positionMs = clamped, eofReached = false) }
            return
        }
        runCatching {
            mediaPlayer?.seekTo(clamped.toInt())
            _state.update { it.copy(positionMs = clamped, eofReached = false) }
        }
    }

    fun skipBy(deltaMs: Long) {
        seekTo(_state.value.positionMs + deltaMs)
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = speed.coerceIn(0.25f, 4.0f)
        if (mpvHandle > 0L) {
            pendingInitialSpeed = clamped
            runCatching { RustNativeBridge.nativeMpvSetSpeed(mpvHandle, clamped.toDouble()) }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            runCatching {
                mediaPlayer?.let { mp ->
                    val wasPlaying = mp.isPlaying
                    mp.playbackParams = PlaybackParams().setSpeed(clamped)
                    if (!wasPlaying) mp.pause()
                }
            }
        }
        _state.update { it.copy(playbackSpeed = clamped) }
    }

    fun setAspectMode(mode: VideoAspectMode) {
        if (mpvHandle > 0L) {
            runCatching { RustNativeBridge.nativeMpvSetAspectMode(mpvHandle, mode.nativeCode) }
        }
        _state.update { it.copy(aspectMode = mode) }
    }

    fun cycleAspectMode(): VideoAspectMode {
        val next = _state.value.aspectMode.next()
        setAspectMode(next)
        return next
    }

    fun setLoopPointA(ms: Long = _state.value.positionMs) {
        val currentEnd = _state.value.loopEndMs
        val newEnd = if (currentEnd != null && currentEnd > ms) currentEnd else _state.value.durationMs
        _state.update {
            it.copy(loopStartMs = ms, loopEndMs = newEnd, isAbLoopEnabled = true)
        }
        syncMpvAbLoop()
    }

    fun setLoopPointB(ms: Long = _state.value.positionMs) {
        val start = _state.value.loopStartMs ?: 0L
        if (ms > start) {
            _state.update {
                it.copy(loopStartMs = start, loopEndMs = ms, isAbLoopEnabled = true)
            }
            syncMpvAbLoop()
        }
    }

    fun setCutRange(startMs: Long, endMs: Long) {
        if (endMs > startMs) {
            _state.update { it.copy(loopStartMs = startMs, loopEndMs = endMs) }
            syncMpvAbLoop()
        }
    }

    fun setAbLoopEnabled(enabled: Boolean) {
        _state.update { it.copy(isAbLoopEnabled = enabled) }
        syncMpvAbLoop()
    }

    private fun syncMpvAbLoop() {
        if (mpvHandle <= 0L) return
        val s = _state.value
        val start = s.loopStartMs ?: -1L
        val end = s.loopEndMs ?: -1L
        val valid = s.isAbLoopEnabled && start >= 0L && end > start
        runCatching { RustNativeBridge.nativeMpvSetAbLoop(mpvHandle, start, end, valid) }
    }

    fun closePlayer() {
        musicSession?.onPlayerClosed()
        releaseInternal()
        _state.value = PlayerUiState()
        mediaNotificationManager.cancelNotification()
    }

    /** Closes what plays because another stream is being looked up: the controls stay and already name the new one. */
    fun closeForNext(title: String, author: String, thumbnailUrl: String) {
        musicSession?.onPlayerClosed()
        releaseInternal()
        _state.value = PlayerUiState()
        mediaNotificationManager.announce(title, author, thumbnailUrl)
    }

    fun shutdown() {
        releaseInternal()
        mediaNotificationManager.shutdown()
    }

    private fun setVolumeFraction(fraction: Float) {
        val clamped = fraction.coerceIn(0f, 1f)
        if (mpvHandle > 0L) {
            runCatching { RustNativeBridge.nativeMpvSetVolume(mpvHandle, (clamped * 100.0)) }
        }
        runCatching { mediaPlayer?.setVolume(clamped, clamped) }
        runCatching { rustAudioTrack?.setVolume(clamped) }
        _state.update { it.copy(isDucked = clamped < 0.99f) }
    }

    private fun applyAudioFocusAction(action: AudioFocusAction) {
        when (action) {
            AudioFocusAction.None -> Unit
            is AudioFocusAction.Pause -> {
                if (!action.transient) {
                    abandonAudioFocus()
                }
                pause()
            }
            is AudioFocusAction.Duck -> setVolumeFraction(action.volumeFraction)
            is AudioFocusAction.Restore -> {
                setVolumeFraction(1.0f)
                if (action.shouldResume) {
                    play()
                }
            }
        }
    }

    private fun requestAudioFocus(): Boolean {
        val am = audioManager ?: return true
        if (hasAudioFocus) return true
        val granted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                        .build()
                )
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(focusChangeListener, Handler(Looper.getMainLooper()))
                .build()
            audioFocusRequest = req
            runCatching { am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED }
                .getOrDefault(true)
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                am.requestAudioFocus(
                    focusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN
                ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }.getOrDefault(true)
        }
        hasAudioFocus = granted
        return granted
    }

    private fun abandonAudioFocus() {
        val am = audioManager ?: return
        if (!hasAudioFocus) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { req -> runCatching { am.abandonAudioFocusRequest(req) } }
            audioFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus(focusChangeListener) }
        }
        hasAudioFocus = false
        focusStateMachine.reset()
    }

    private fun startPositionTicker() {
        positionJob?.cancel()
        positionJob = scope.launch(Dispatchers.Main) {
            var lastLogKey = ""
            while (isActive) {
                val currentHandle = mpvHandle
                if (currentHandle > 0L) {
                    val raw = withContext(Dispatchers.IO) {
                        runCatching { RustNativeBridge.nativeMpvSnapshot(currentHandle) }.getOrNull()
                    }
                    if (!isActive || mpvHandle != currentHandle) continue
                    val snap = raw?.let { MpvSnapshotParser.parse(it) }
                    if (snap != null) {
                        lastSnapshot = snap
                        val logKey = "${snap.isLoaded}|${snap.isPlaying}|${snap.videoWidth}x${snap.videoHeight}|${snap.voCurrent}|${snap.hwdecCurrent}|${snap.stallRecoveries}|${snap.lastError}"
                        if (logKey != lastLogKey) {
                            lastLogKey = logKey
                            android.util.Log.d(
                                "FerroPlayer",
                                "snap loaded=${snap.isLoaded} playing=${snap.isPlaying} pos=${snap.positionMs}/${snap.durationMs} ${snap.videoWidth}x${snap.videoHeight} vo=${snap.voCurrent} hwdec=${snap.hwdecCurrent} stalls=${snap.stallRecoveries} seeking=${snap.seeking} cache=${snap.cacheMs} err=${snap.lastError}"
                            )
                        }
                        val effectiveDuration = snap.durationMs.takeIf { it > 0L } ?: _state.value.durationMs
                        val targetSpeed = pendingInitialSpeed
                        if (snap.isLoaded && targetSpeed != null) {
                            pendingInitialSpeed = null
                            runCatching { RustNativeBridge.nativeMpvSetSpeed(currentHandle, targetSpeed.toDouble()) }
                        }
                        if (snap.isLoaded && pendingInitialRotate != 0) {
                            val rot = pendingInitialRotate
                            pendingInitialRotate = 0
                            runCatching { RustNativeBridge.nativeMpvSetVideoRotate(currentHandle, rot) }
                        }
                        val seekRes = MpvPendingSeekResolver.resolve(
                            pendingSeekMs = pendingSeekMs,
                            snap = snap,
                            effectiveDurationMs = effectiveDuration
                        )
                        if (seekRes.nextPendingSeekMs == 0L) {
                            pendingSeekMs = 0L
                            pendingSeekRetries = 0
                            lastPendingSeekSentAtMs = 0L
                        } else if (seekRes.seekTargetMs != null) {
                            val nowMs = android.os.SystemClock.elapsedRealtime()
                            if (pendingSeekRetries == 0 || (nowMs - lastPendingSeekSentAtMs >= 1_200L && pendingSeekRetries < 10)) {
                                pendingSeekRetries++
                                lastPendingSeekSentAtMs = nowMs
                                pendingSeekMs = seekRes.nextPendingSeekMs
                                runCatching { RustNativeBridge.nativeMpvSeek(currentHandle, seekRes.seekTargetMs) }
                            } else if (pendingSeekRetries >= 10 && nowMs - lastPendingSeekSentAtMs >= 1_500L) {
                                pendingSeekMs = 0L
                                pendingSeekRetries = 0
                                lastPendingSeekSentAtMs = 0L
                            }
                        }
                        val res = if (snap.videoWidth > 0 && snap.videoHeight > 0) {
                            "${snap.videoWidth}×${snap.videoHeight}"
                        } else _state.value.telemetry.videoResolution
                        val codecText = buildList {
                            if (snap.videoCodec.isNotBlank()) add(snap.videoCodec.uppercase())
                            if (snap.audioCodec.isNotBlank()) add(snap.audioCodec.uppercase())
                        }.joinToString(" + ").ifBlank { _state.value.telemetry.codecLabel }

                        val effectivePos = seekRes.effectivePositionMs

                        _state.update { cur ->
                            cur.copy(
                                isPlaying = snap.isPlaying && !snap.eofReached,
                                eofReached = snap.eofReached,
                                positionMs = effectivePos,
                                durationMs = effectiveDuration,
                                videoWidth = snap.videoWidth.takeIf { it > 0 } ?: cur.videoWidth,
                                videoHeight = snap.videoHeight.takeIf { it > 0 } ?: cur.videoHeight,
                                videoRotate = userRotationOverrideDeg ?: snap.videoRotate,
                                errorMessage = snap.lastError,
                                isSeeking = snap.seeking,
                                isBuffering = snap.buffering,
                                telemetry = cur.telemetry.copy(
                                    codecLabel = codecText,
                                    hwdecLabel = snap.hwdecCurrent.ifBlank { cur.telemetry.hwdecLabel },
                                    sampleRateHz = snap.sampleRateHz,
                                    channels = snap.channels,
                                    hasVideo = snap.hasVideo || cur.telemetry.hasVideo,
                                    videoResolution = res
                                )
                            )
                        }
                    }
                } else {
                    val mp = mediaPlayer
                    if (mp != null && _state.value.isPlaying) {
                        val pos = runCatching { mp.currentPosition.toLong() }.getOrDefault(_state.value.positionMs)
                        val cur = _state.value
                        if (cur.isAbLoopEnabled && cur.loopStartMs != null && cur.loopEndMs != null &&
                            cur.loopEndMs > cur.loopStartMs && pos >= cur.loopEndMs
                        ) {
                            seekTo(cur.loopStartMs)
                        } else {
                            _state.update { it.copy(positionMs = pos) }
                        }
                    }
                }
                val now = _state.value
                delay(PlayerPollPolicy.intervalMs(pendingSeekMs > 0L, now.isPlaying, positionShown && appVisible, now.positionMs, now.durationMs))
            }
        }
    }

    private fun startRustPcmPullLoop() {
        val handle = rustHandle
        if (handle <= 0L) return
        val telemetry = _state.value.telemetry
        if (telemetry.sampleRateHz !in 4_000..192_000) { // AudioTrack throws on what a broken file may claim
            _state.update { it.copy(isPlaying = false, errorMessage = AppText.t("Tệp âm thanh bị hỏng", "The audio file is damaged")) }
            return
        }
        val channelMask = if (telemetry.channels <= 1) AudioFormat.CHANNEL_OUT_MONO else AudioFormat.CHANNEL_OUT_STEREO
        val minBuf = AudioTrack.getMinBufferSize(telemetry.sampleRateHz, channelMask, AudioFormat.ENCODING_PCM_16BIT)
            .coerceAtLeast(4096)

        if (rustAudioTrack == null) {
            rustAudioTrack = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(telemetry.sampleRateHz)
                        .setChannelMask(channelMask)
                        .build()
                )
                .setBufferSizeInBytes(minBuf)
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()
        }

        rustAudioTrack?.play()
        _state.update { it.copy(isPlaying = true) }

        rustPullJob?.cancel()
        rustPullJob = scope.launch(Dispatchers.IO) {
            val buffer = ByteArray(4096)
            val bytesPerSec = (telemetry.sampleRateHz.toLong() * telemetry.channels.toLong() * 2L).coerceAtLeast(1L)
            while (isActive && _state.value.isPlaying) {
                val read = RustNativeBridge.nativePlayerReadPcm(handle, buffer)
                if (read <= 0) {
                    _state.update { cur ->
                        cur.copy(
                            isPlaying = false,
                            eofReached = true,
                            positionMs = if (cur.durationMs > 0L) cur.durationMs else cur.positionMs
                        )
                    }
                    break
                }
                rustAudioTrack?.write(buffer, 0, read)
                val consumed = rustBytesConsumed.addAndGet(read.toLong())
                val cur = _state.value
                val nextPos = ((consumed * 1000L) / bytesPerSec).coerceAtMost(cur.durationMs.coerceAtLeast(0L))
                if (cur.isAbLoopEnabled && cur.loopStartMs != null && cur.loopEndMs != null &&
                    cur.loopEndMs > cur.loopStartMs && nextPos >= cur.loopEndMs
                ) {
                    seekTo(cur.loopStartMs)
                } else {
                    _state.update { it.copy(positionMs = nextPos) }
                }
            }
        }
    }

    private fun loadWaveformInBackground(file: File) {
        waveformJob = scope.launch {
            val bars = extractWaveformBars(file, 64)
            // Opening replaces the whole state, so the bars have to wait for it.
            _state.first { it.isLoaded && it.mediaKey == file.absolutePath }
            _state.update { if (it.mediaKey == file.absolutePath) it.copy(waveformBars = bars) else it }
        }
    }

    private suspend fun extractWaveformBars(file: File, barCount: Int): List<Float> = withContext(Dispatchers.IO) {
        if (RustNativeBridge.isRustLoaded) {
            val raw = runCatching { RustNativeBridge.nativeExtractWaveform(file.absolutePath, barCount) }.getOrNull()
            val parsed = raw?.let { YtDlpJsonCodec.parseStringList(it) }
                ?.mapNotNull { it.toFloatOrNull()?.coerceIn(0.1f, 1f) }
            if (!parsed.isNullOrEmpty()) return@withContext parsed
        }
        if (file.extension.equals("wav", ignoreCase = true) && file.length() > 44) {
            return@withContext runCatching {
                val bytes = FileInputStream(file).use { it.readBytes() }
                val pcmLen = bytes.size - 44
                val sampleCount = pcmLen / 2
                val step = (sampleCount / barCount).coerceAtLeast(1)
                val bb = ByteBuffer.wrap(bytes, 44, pcmLen).order(ByteOrder.LITTLE_ENDIAN)
                val raw = FloatArray(barCount)
                var maxRms = 0.01f
                for (b in 0 until barCount) {
                    val startSample = b * step
                    val endSample = ((b + 1) * step).coerceAtMost(sampleCount)
                    var sumSq = 0.0
                    var count = 0
                    val stride = ((endSample - startSample) / 256).coerceAtLeast(1)
                    var s = startSample
                    while (s < endSample) {
                        val v = bb.getShort(s * 2) / 32768.0
                        sumSq += v * v
                        count++
                        s += stride
                    }
                    val rms = if (count > 0) sqrt(sumSq / count).toFloat() else 0.1f
                    raw[b] = rms
                    if (rms > maxRms) maxRms = rms
                }
                raw.map { (it / maxRms).coerceIn(0.12f, 1f) }
            }.getOrElse { sampleByteEnvelope(file, barCount) }
        }
        sampleByteEnvelope(file, barCount)
    }

    private fun sampleByteEnvelope(file: File, barCount: Int): List<Float> {
        return runCatching {
            val length = file.length().coerceAtLeast(1L)
            val step = (length / barCount).coerceAtLeast(1L)
            val peaks = mutableListOf<Float>()
            FileInputStream(file).use { fis ->
                val chunk = ByteArray(256)
                for (i in 0 until barCount) {
                    val read = fis.read(chunk)
                    if (read <= 0) {
                        peaks += 0.25f
                    } else {
                        var sum = 0
                        for (j in 0 until read) sum += abs(chunk[j].toInt())
                        val norm = (sum.toFloat() / (read * 128f)).coerceIn(0.14f, 0.96f)
                        peaks += norm
                    }
                    if (step > 256) {
                        fis.skip((step - 256).coerceAtMost(length))
                    }
                }
            }
            peaks
        }.getOrElse { List(barCount) { idx -> 0.25f + 0.5f * ((idx % 7) / 6f) } }
    }

    fun releaseInternal() {
        val currentSnapshot = _state.value
        if (currentSnapshot.isLoaded && currentSnapshot.mediaKey.isNotBlank()) {
            onBeforeStateReset?.invoke(currentSnapshot)
        }
        pendingSeekMs = 0L
        pendingSeekRetries = 0
        lastPendingSeekSentAtMs = 0L
        pendingInitialSpeed = null
        pendingInitialRotate = 0
        userRotationOverrideDeg = null
        loadGeneration.incrementAndGet()
        waveformJob?.cancel()
        positionJob?.cancel()
        rustPullJob?.cancel()
        abandonAudioFocus()

        if (mpvHandle > 0L) {
            val handle = mpvHandle
            mpvHandle = -1L
            runCatching { RustNativeBridge.nativeMpvDestroy(handle) }
        }
        activeParcelFd?.let { pfd -> runCatching { pfd.close() } }
        activeParcelFd = null

        if (rustHandle > 0L) {
            RustNativeBridge.nativePlayerClose(rustHandle)
            rustHandle = -1L
        }
        runCatching { rustAudioTrack?.stop() }
        runCatching { rustAudioTrack?.release() }
        rustAudioTrack = null

        runCatching { mediaPlayer?.stop() }
        runCatching { mediaPlayer?.release() }
        mediaPlayer = null
    }

    companion object {
        private const val UNSEEN_PX = 16
        private const val UNSEEN_LIMIT_MS = 60_000L

        /** The picture effect changes once the small window has come or gone, not while it moves. */
        private const val WINDOW_SETTLES_MS = 800L
        private val MULTI_CODEC_VIDEO_EXTS = setOf(
            "mp4", "mkv", "webm", "mov", "avi", "ts", "m2ts", "flv", "3gp", "m4v", "hevc", "av1"
        )
        private val MULTI_CODEC_AUDIO_EXTS = setOf(
            "opus", "ac3", "eac3", "dts", "ogg", "mka"
        )
    }
}
