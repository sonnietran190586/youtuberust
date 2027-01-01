package com.example.core

import com.example.core.vault.VaultPaths
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Icon
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.PowerManager
import androidx.core.content.ContextCompat
import coil.Coil
import coil.request.ImageRequest
import coil.request.SuccessResult
import com.example.HqActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A play queue that takes over the notification's previous and next buttons while it is active. */
interface MusicSession {
    val isActive: Boolean
    val artwork: Bitmap?
    fun skipPrevious()
    fun skipNext()
    fun onPlayerClosed()
}

/**
 * YTDLnis-style system Media Playback Notification & Lockscreen Controller backed by
 * Android's native `MediaSession` + `Notification.MediaStyle` (API 26+, zero extra deps).
 * Displays artwork/thumbnail, title, codec/author, and Lùi / Phát-Tạm dừng / Kế tiếp / Đóng
 * controls wired directly to [FerroPlayerEngine].
 *
 * One rule for a stream, a video and a song: what plays has the notification, however it is shown, until the player is closed.
 */
class FerroMediaNotificationManager(
    private val context: Context,
    private val scope: CoroutineScope,
    private val playerState: StateFlow<PlayerUiState>,
    private val onPlay: () -> Unit,
    private val onPause: () -> Unit,
    private val onTogglePlayPause: () -> Unit,
    private val onRewind: () -> Unit,
    private val onForward: () -> Unit,
    private val onSeekTo: (Long) -> Unit,
    private val onClose: () -> Unit,
    private val musicSession: () -> MusicSession? = { null }
) {
    private val appContext = context.applicationContext
    private val notificationManager =
        appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
    private var mediaSession: MediaSession? = null
    private var observeJob: Job? = null
    private var serviceJob: Job? = null
    private var announceJob: Job? = null
    private val wakeLock = (appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager)
        ?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "YoutubeRust:playback")?.apply { setReferenceCounted(false) }
    private var artworkJob: Job? = null
    private var receiverRegistered = false

    private var cachedArtworkUrl: String = ""
    private var cachedArtwork: Bitmap? = null
    private var lastRenderKey: String = ""
    private val activeMusic: MusicSession? get() = musicSession()?.takeIf { it.isActive }

    private val controlReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                ACTION_REWIND -> onRewind()
                ACTION_PLAY_PAUSE -> onTogglePlayPause()
                ACTION_FORWARD -> onForward()
                ACTION_CLOSE -> onClose()
            }
        }
    }

    fun start() {
        if (observeJob != null) return
        ensureChannel()
        initMediaSession()
        registerReceiver()

        serviceJob = scope.launch(Dispatchers.Main) { keepAlive() }
        observeJob = scope.launch(Dispatchers.Main) {
            playerState.collect { state ->
                isPlaying = state.isLoaded && state.isPlaying
                if (state.isLoaded && isPrivate(state)) {
                    cancelNotification()
                    return@collect
                }
                // Between two songs or films the player is briefly empty; the controls stay, see [keepAlive]
                if (!state.isLoaded) return@collect
                val renderKey = listOf(
                    state.isPlaying,
                    state.title,
                    state.author,
                    state.thumbnailUrl,
                    state.telemetry.codecLabel,
                    state.durationMs / 1000L,
                    activeMusic != null
                ).joinToString("|")

                updatePlaybackStateOnly(state)

                if (renderKey != lastRenderKey) {
                    lastRenderKey = renderKey
                    if (state.thumbnailUrl.startsWith("http") && state.thumbnailUrl != cachedArtworkUrl) {
                        fetchArtworkAndRefresh(state)
                    } else if (!state.thumbnailUrl.startsWith("http")) {
                        artworkJob?.cancel()
                    }
                    postNotification(state)
                }
            }
        }
    }

    /** The service and the awake phone follow what plays, and outlast a short gap in it. */
    private suspend fun keepAlive() = playerState
        .map { Triple(it.isLoaded, it.isPlaying, it.isLoaded && isPrivate(it)) }
        .distinctUntilChanged()
        .collectLatest { (loaded, playing, private) ->
            if (private) {
                // It may come right after a film that held the phone awake
                holdAwake(false)
                return@collectLatest
            }
            if (loaded && playing) {
                holdAwake(true)
                if (lastNotification == null) refresh()
                MediaPlaybackService.start(appContext)
                return@collectLatest
            }
            // The next song or film, or a stream that is opened again after an error
            delay(GAP_MS)
            holdAwake(false)
            if (!loaded && activeMusic == null) cancelNotification()
        }

    private fun holdAwake(on: Boolean) {
        val lock = wakeLock ?: return
        runCatching { if (on && !lock.isHeld) lock.acquire(6 * 60 * 60 * 1000L) else if (!on && lock.isHeld) lock.release() }
    }

    /** A Vault video must not show its name outside the Vault. */
    private fun isPrivate(state: PlayerUiState) = VaultPaths.isInVault(appContext, state.filePath)

    /** Redraws after something outside the player state changed, such as the song's cover. */
    fun refresh() {
        val state = playerState.value
        if (state.isLoaded && !isPrivate(state)) postNotification(state)
    }

    /** Names the stream that is being looked up, so the controls stay between two films. */
    fun announce(title: String, author: String, thumbnailUrl: String) {
        val next = PlayerUiState(title = title, author = author, thumbnailUrl = thumbnailUrl)
        lastRenderKey = ""
        updatePlaybackStateOnly(next)
        postNotification(next)
        announceJob?.cancel()
        announceJob = scope.launch(Dispatchers.Main) {
            delay(GAP_MS)
            // It never came
            if (!playerState.value.isLoaded && activeMusic == null) cancelNotification()
        }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                AppText.t("Trình phát media YoutubeRust", "YoutubeRust media player"),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = AppText.t("Điều khiển phát nhạc/video nền & màn hình khóa", "Background and lock screen playback controls")
                setShowBadge(false)
            }
            runCatching { notificationManager?.createNotificationChannel(channel) }
        }
    }

    private fun initMediaSession() {
        if (mediaSession != null) return
        runCatching {
            mediaSession = MediaSession(appContext, "FerroDLMediaSession").apply {
                setCallback(object : MediaSession.Callback() {
                    override fun onPlay() = this@FerroMediaNotificationManager.onPlay()
                    override fun onPause() = this@FerroMediaNotificationManager.onPause()
                    override fun onSkipToPrevious() = this@FerroMediaNotificationManager.onRewind()
                    override fun onSkipToNext() = this@FerroMediaNotificationManager.onForward()
                    override fun onRewind() = this@FerroMediaNotificationManager.onRewind()
                    override fun onFastForward() = this@FerroMediaNotificationManager.onForward()
                    override fun onSeekTo(pos: Long) = this@FerroMediaNotificationManager.onSeekTo(pos)
                    override fun onStop() = this@FerroMediaNotificationManager.onClose()
                })
                isActive = false
            }
        }
    }

    private fun registerReceiver() {
        if (receiverRegistered) return
        val filter = IntentFilter().apply {
            addAction(ACTION_REWIND)
            addAction(ACTION_PLAY_PAUSE)
            addAction(ACTION_FORWARD)
            addAction(ACTION_CLOSE)
        }
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                controlReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
    }

    private fun fetchArtworkAndRefresh(state: PlayerUiState) {
        val url = state.thumbnailUrl
        artworkJob?.cancel()
        artworkJob = scope.launch(Dispatchers.IO) {
            val bmp = runCatching {
                val loader = Coil.imageLoader(appContext)
                val req = ImageRequest.Builder(appContext)
                    .data(url)
                    .allowHardware(false)
                    .size(256)
                    .build()
                val res = loader.execute(req)
                if (res is SuccessResult) (res.drawable as? BitmapDrawable)?.bitmap else null
            }.getOrNull()
            if (bmp != null) {
                withContext(Dispatchers.Main) {
                    cachedArtworkUrl = url
                    cachedArtwork = bmp
                    val latest = playerState.value
                    if (latest.isLoaded && latest.thumbnailUrl == url) {
                        postNotification(latest)
                    }
                }
            }
        }
    }

    private fun updatePlaybackStateOnly(state: PlayerUiState) {
        val session = mediaSession ?: return
        runCatching {
            if (!session.isActive) session.isActive = true
            val pbState = if (state.isPlaying) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED
            val actions = PlaybackState.ACTION_PLAY or
                PlaybackState.ACTION_PAUSE or
                PlaybackState.ACTION_PLAY_PAUSE or
                PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                PlaybackState.ACTION_SKIP_TO_NEXT or
                PlaybackState.ACTION_SEEK_TO or
                PlaybackState.ACTION_STOP
            session.setPlaybackState(
                PlaybackState.Builder()
                    .setActions(actions)
                    .setState(pbState, state.positionMs.coerceAtLeast(0L), state.playbackSpeed)
                    .build()
            )
        }
    }

    private fun postNotification(state: PlayerUiState) {
        val nm = notificationManager ?: return
        val session = mediaSession
        val title = state.title.ifBlank { AppText.t("Đang phát media", "Now playing") }
        val subtitle = buildString {
            if (state.author.isNotBlank()) append(state.author)
            if (activeMusic == null && state.telemetry.codecLabel.isNotBlank()) {
                if (isNotEmpty()) append(" • ")
                append(state.telemetry.codecLabel)
            }
        }.ifBlank { "YoutubeRust Rust Player" }

        val music = activeMusic
        val artwork = if (music != null) music.artwork else cachedArtwork.takeIf { state.thumbnailUrl == cachedArtworkUrl }

        runCatching {
            session?.setMetadata(
                MediaMetadata.Builder()
                    .putString(MediaMetadata.METADATA_KEY_TITLE, title)
                    .putString(MediaMetadata.METADATA_KEY_ARTIST, subtitle)
                    .putLong(MediaMetadata.METADATA_KEY_DURATION, state.durationMs.coerceAtLeast(0L))
                    .apply {
                        if (artwork != null) putBitmap(MediaMetadata.METADATA_KEY_ART, artwork)
                    }
                    .build()
            )
        }

        val openPlayerIntent = HqActivity.fromNotification(appContext).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(EXTRA_OPEN_PLAYER, true)
        }
        val contentPi = PendingIntent.getActivity(
            appContext,
            5100,
            openPlayerIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        fun action(icon: Int, label: String, onClick: PendingIntent) =
            Notification.Action.Builder(Icon.createWithResource(appContext, icon), label, onClick).build()

        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            Notification.Builder(appContext, CHANNEL_ID)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(appContext)
        }

        val notification = builder
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setContentIntent(contentPi)
            .setDeleteIntent(broadcastPendingIntent(ACTION_CLOSE, 5105))
            .setOngoing(state.isPlaying)
            .setOnlyAlertOnce(true)
            // A coloured one of a running service goes at the very top, though it is silent
            .setColorized(true)
            .setColor(0xFF1B1B1F.toInt())
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .apply {
                if (artwork != null) setLargeIcon(artwork)
            }
            // Neither MediaStyle nor a custom view: Vivo hides both from the list, and its own media card,
            // meant to take their place, is told of a session once and ignores it if sound is already playing
            .addAction(
                if (music != null) action(android.R.drawable.ic_media_previous, AppText.t("Bài trước", "Previous"), broadcastPendingIntent(ACTION_REWIND, 5101))
                else action(android.R.drawable.ic_media_rew, AppText.t("Lùi", "Rewind"), broadcastPendingIntent(ACTION_REWIND, 5101))
            )
            .addAction(
                if (state.isPlaying) action(android.R.drawable.ic_media_pause, AppText.t("Tạm dừng", "Pause"), playPausePendingIntent(appContext))
                else action(android.R.drawable.ic_media_play, AppText.t("Phát", "Play"), playPausePendingIntent(appContext))
            )
            .addAction(
                if (music != null) action(android.R.drawable.ic_media_next, AppText.t("Bài sau", "Next"), broadcastPendingIntent(ACTION_FORWARD, 5103))
                else action(android.R.drawable.ic_media_ff, AppText.t("Kế tiếp", "Forward"), broadcastPendingIntent(ACTION_FORWARD, 5103))
            )
            .build()

        lastNotification = notification
        runCatching { nm.notify(NOTIFICATION_ID, notification) }
    }

    private fun broadcastPendingIntent(action: String, requestCode: Int): PendingIntent =
        broadcastPendingIntent(appContext, action, requestCode)

    fun cancelNotification() {
        lastRenderKey = ""
        lastNotification = null
        holdAwake(false)
        MediaPlaybackService.stop()
        runCatching { notificationManager?.cancel(NOTIFICATION_ID) }
        runCatching {
            mediaSession?.setPlaybackState(PlaybackState.Builder().setState(PlaybackState.STATE_NONE, 0L, 1f).build())
            mediaSession?.isActive = false
        }
    }

    fun shutdown() {
        observeJob?.cancel()
        observeJob = null
        serviceJob?.cancel()
        serviceJob = null
        announceJob?.cancel()
        artworkJob?.cancel()
        artworkJob = null
        cancelNotification()
        if (receiverRegistered) {
            runCatching { appContext.unregisterReceiver(controlReceiver) }
            receiverRegistered = false
        }
        runCatching { mediaSession?.release() }
        mediaSession = null
    }

    companion object {
        const val CHANNEL_ID = "ferrodl_media_playback"
        const val NOTIFICATION_ID = 4150
        private const val GAP_MS = 30_000L
        const val EXTRA_OPEN_PLAYER = "extra_open_player"

        const val ACTION_REWIND = "com.ferrodl.media.ACTION_REWIND"
        const val ACTION_PLAY_PAUSE = "com.ferrodl.media.ACTION_PLAY_PAUSE"
        const val ACTION_FORWARD = "com.ferrodl.media.ACTION_FORWARD"
        const val ACTION_CLOSE = "com.ferrodl.media.ACTION_CLOSE"
        /** For the activity: the small window goes, its video plays on as sound. */
        const val ACTION_SOUND_ONLY = "com.ferrodl.media.ACTION_SOUND_ONLY"

        /** Shown by [MediaPlaybackService] when it goes to the foreground. */
        @Volatile var lastNotification: Notification? = null
            private set
        @Volatile var isPlaying: Boolean = false
            private set

        /** Also used by the PiP window's play/pause button. */
        fun playPausePendingIntent(context: Context): PendingIntent =
            broadcastPendingIntent(context, ACTION_PLAY_PAUSE, 5102)

        fun soundOnlyPendingIntent(context: Context): PendingIntent =
            broadcastPendingIntent(context, ACTION_SOUND_ONLY, 5106)

        private fun broadcastPendingIntent(context: Context, action: String, requestCode: Int): PendingIntent =
            PendingIntent.getBroadcast(
                context,
                requestCode,
                Intent(action).setPackage(context.packageName),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
    }
}
