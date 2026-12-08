package com.youtuberust.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import kotlin.math.min
import kotlin.math.roundToInt

class PlaybackService : Service() {

    companion object {
        const val CHANNEL_ID = "youtuberust_media_v2"
        const val NOTIFICATION_ID = 1001
        const val ACTION_UPDATE = "com.youtuberust.android.ACTION_UPDATE"
        const val ACTION_PLAY = "com.youtuberust.android.ACTION_PLAY"
        const val ACTION_PAUSE = "com.youtuberust.android.ACTION_PAUSE"
        const val ACTION_STOP = "com.youtuberust.android.ACTION_STOP"
        const val EXTRA_PLAYING = "playing"
        const val EXTRA_TITLE = "title"
        const val EXTRA_AUTHOR = "author"
        const val EXTRA_POS_MS = "pos_ms"
        const val EXTRA_DUR_MS = "dur_ms"
        const val EXTRA_VIDEO_ID = "video_id"
        const val EXTRA_THUMB_URL = "thumb_url"

        @Volatile
        var onSetPlayingCallback: ((Boolean) -> Unit)? = null

        @Volatile
        var onSeekToCallback: ((Long) -> Unit)? = null

        @Volatile
        var onStoppedCallback: (() -> Unit)? = null

        fun updateState(
            context: Context,
            playing: Boolean,
            title: String,
            author: String,
            posMs: Long = 0L,
            durMs: Long = 0L,
            videoId: String = "",
            thumbUrl: String = ""
        ) {
            val intent = Intent(context, PlaybackService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_PLAYING, playing)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_AUTHOR, author)
                putExtra(EXTRA_POS_MS, posMs)
                putExtra(EXTRA_DUR_MS, durMs)
                putExtra(EXTRA_VIDEO_ID, videoId)
                putExtra(EXTRA_THUMB_URL, thumbUrl)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }
    }

    private lateinit var mediaSession: MediaSessionCompat
    private var wakeLock: PowerManager.WakeLock? = null
    private var launcherBitmap: Bitmap? = null
    private var contentPendingIntent: PendingIntent? = null
    private var currentTitle = "YoutubeRust"
    private var currentAuthor = "YouTube"
    private var isPlaying = false
    private var positionMs = 0L
    private var durationMs = 0L
    private var currentVideoId = ""
    private var currentThumbUrl = ""
    @Volatile
    private var currentArtworkKey = ""
    private var cachedArtworkKey = ""
    private var cachedArtworkBitmap: Bitmap? = null
    private var currentArtworkBitmap: Bitmap? = null
    private val artworkExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var isServiceDestroyed = false

    override fun onCreate() {
        super.onCreate()
        createChannel()

        launcherBitmap = runCatching {
            val bg = AppCompatResources.getDrawable(this, R.drawable.ic_launcher_background)
            val fg = AppCompatResources.getDrawable(this, R.drawable.ic_launcher_foreground)
            if (bg == null && fg == null) return@runCatching null
            val size = 192
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            bg?.apply {
                setBounds(0, 0, size, size)
                draw(canvas)
            }
            // Match Android adaptive-icon 108dp -> 72dp crop (1.5x scale, -48px inset)
            val inset = -size / 4
            fg?.apply {
                setBounds(inset, inset, size - inset, size - inset)
                draw(canvas)
            }
            bmp
        }.getOrNull()

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        contentPendingIntent = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSessionCompat(this, "YoutubeRustSession").apply {
            contentPendingIntent?.let { setSessionActivity(it) }
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    isPlaying = true
                    refreshSessionAndNotification()
                    onSetPlayingCallback?.invoke(true)
                }

                override fun onPause() {
                    isPlaying = false
                    refreshSessionAndNotification()
                    onSetPlayingCallback?.invoke(false)
                }

                override fun onStop() {
                    stopPlaybackAndService()
                }

                override fun onSeekTo(pos: Long) {
                    positionMs = pos.coerceAtLeast(0L)
                    refreshSessionAndNotification()
                    onSeekToCallback?.invoke(positionMs)
                }
            })
            isActive = true
        }

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "YoutubeRust::MediaWakeLock").apply {
            setReferenceCounted(false)
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_PLAY -> {
                isPlaying = true
                onSetPlayingCallback?.invoke(true)
            }
            ACTION_PAUSE -> {
                isPlaying = false
                onSetPlayingCallback?.invoke(false)
            }
            ACTION_STOP -> {
                stopPlaybackAndService()
                return START_NOT_STICKY
            }
            ACTION_UPDATE -> {
                isPlaying = intent.getBooleanExtra(EXTRA_PLAYING, false)
                currentTitle = intent.getStringExtra(EXTRA_TITLE)?.takeIf { it.isNotBlank() } ?: "YoutubeRust"
                currentAuthor = intent.getStringExtra(EXTRA_AUTHOR)?.takeIf { it.isNotBlank() } ?: "YouTube"
                positionMs = intent.getLongExtra(EXTRA_POS_MS, positionMs).coerceAtLeast(0L)
                durationMs = intent.getLongExtra(EXTRA_DUR_MS, durationMs).coerceAtLeast(0L)
                currentVideoId = intent.getStringExtra(EXTRA_VIDEO_ID)?.trim().orEmpty()
                currentThumbUrl = intent.getStringExtra(EXTRA_THUMB_URL)?.trim().orEmpty()
                requestArtworkIfNeeded()
            }
        }

        syncWakeLock()
        updateMediaSession()
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        return START_NOT_STICKY
    }

    private fun refreshSessionAndNotification() {
        syncWakeLock()
        updateMediaSession()
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun syncWakeLock() {
        if (isPlaying) {
            if (wakeLock?.isHeld == false) {
                wakeLock?.acquire(4 * 60 * 60 * 1000L)
            }
        } else {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
    }

    private fun stopPlaybackAndService() {
        isPlaying = false
        onSetPlayingCallback?.invoke(false)
        onStoppedCallback?.invoke()
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        mediaSession.isActive = false
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun updateMediaSession() {
        val state = PlaybackStateCompat.Builder()
            .setActions(
                PlaybackStateCompat.ACTION_PLAY or
                    PlaybackStateCompat.ACTION_PAUSE or
                    PlaybackStateCompat.ACTION_PLAY_PAUSE or
                    PlaybackStateCompat.ACTION_STOP or
                    PlaybackStateCompat.ACTION_SEEK_TO
            )
            .setState(
                if (isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED,
                positionMs.coerceAtLeast(0L),
                if (isPlaying) 1.0f else 0.0f
            )
            .build()
        mediaSession.setPlaybackState(state)

        val metaBuilder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, currentTitle)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, currentAuthor)
            .putLong(
                MediaMetadataCompat.METADATA_KEY_DURATION,
                if (durationMs > 0L) durationMs else -1L
            )
        val artwork = currentArtworkBitmap ?: launcherBitmap
        artwork?.let { bmp ->
            metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, bmp)
            metaBuilder.putBitmap(MediaMetadataCompat.METADATA_KEY_DISPLAY_ICON, bmp)
        }
        mediaSession.setMetadata(metaBuilder.build())
    }

    private fun buildNotification(): Notification {
        val toggleAction = if (isPlaying) ACTION_PAUSE else ACTION_PLAY
        val toggleReqCode = if (isPlaying) 202 else 201
        val toggleIntent = Intent(this, PlaybackService::class.java).apply {
            action = toggleAction
        }
        val togglePi = PendingIntent.getService(
            this,
            toggleReqCode,
            toggleIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, PlaybackService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPi = PendingIntent.getService(
            this,
            203,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val actionIcon = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play
        val actionLabel = if (isPlaying) {
            AppLang.t(this, "Tạm dừng", "Pause")
        } else {
            AppLang.t(this, "Phát", "Play")
        }
        val closeLabel = AppLang.t(this, "Đóng", "Close")

        val artwork = currentArtworkBitmap ?: launcherBitmap
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setColor(0xFFF25C22.toInt())
            .setLargeIcon(artwork)
            .setContentTitle(currentTitle)
            .setContentText(currentAuthor)
            .setContentIntent(contentPendingIntent)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setOngoing(isPlaying)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(actionIcon, actionLabel, togglePi)
            .addAction(R.drawable.ic_close, closeLabel, stopPi)
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1)
            )
            .build()
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java)
            val channel = NotificationChannel(
                CHANNEL_ID,
                AppLang.t(this, "Phát video nền", "Background playback"),
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = AppLang.t(
                    this@PlaybackService,
                    "Điều khiển phát video và âm thanh nền cho YoutubeRust",
                    "Controls background video and audio playback for YoutubeRust"
                )
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun requestArtworkIfNeeded() {
        val artworkKey = currentVideoId.ifBlank { currentThumbUrl }
        if (artworkKey.isBlank()) {
            currentArtworkKey = ""
            currentArtworkBitmap = null
            return
        }
        if (artworkKey == cachedArtworkKey && cachedArtworkBitmap != null) {
            currentArtworkKey = artworkKey
            currentArtworkBitmap = cachedArtworkBitmap
            return
        }
        if (artworkKey == currentArtworkKey) {
            return
        }
        currentArtworkKey = artworkKey
        currentArtworkBitmap = null
        val vid = currentVideoId
        val thumb = currentThumbUrl
        artworkExecutor.execute {
            val bmp = fetchVideoThumbnailBitmap(vid, thumb)
            if (isServiceDestroyed) {
                bmp?.recycle()
                return@execute
            }
            if (bmp == null) {
                mainHandler.post {
                    if (!isServiceDestroyed && artworkKey == currentArtworkKey) {
                        currentArtworkKey = ""
                    }
                }
                return@execute
            }
            mainHandler.post {
                if (isServiceDestroyed) {
                    bmp.recycle()
                    return@post
                }
                if (artworkKey == currentArtworkKey) {
                    val prev = cachedArtworkBitmap
                    cachedArtworkKey = artworkKey
                    cachedArtworkBitmap = bmp
                    currentArtworkBitmap = bmp
                    refreshSessionAndNotification()
                    if (prev != null && prev !== bmp && prev !== launcherBitmap) {
                        prev.recycle()
                    }
                } else {
                    bmp.recycle()
                }
            }
        }
    }

    private fun isTrustedThumbUrl(urlStr: String): Boolean {
        if (!urlStr.startsWith("https://")) return false
        val host = runCatching { Uri.parse(urlStr).host?.lowercase() }.getOrNull() ?: return false
        return host == "i.ytimg.com" ||
            host == "i9.ytimg.com" ||
            host.endsWith(".ytimg.com") ||
            host == "yt3.ggpht.com" ||
            host == "yt3.googleusercontent.com"
    }

    private fun fetchVideoThumbnailBitmap(videoId: String, thumbUrl: String): Bitmap? {
        val candidates = ArrayList<Pair<String, Boolean>>()
        val validVid = Regex("^[A-Za-z0-9_-]{6,20}$").matches(videoId)
        if (validVid) {
            candidates.add("https://i.ytimg.com/vi/$videoId/maxresdefault.jpg" to false)
            candidates.add("https://i.ytimg.com/vi/$videoId/mqdefault.jpg" to false)
            candidates.add("https://i.ytimg.com/vi/$videoId/hqdefault.jpg" to true)
        }
        if (isTrustedThumbUrl(thumbUrl)) {
            candidates.add(thumbUrl to false)
        }
        for ((urlStr, cropHqBars) in candidates) {
            val bmp = downloadThumbBitmap(urlStr, cropHqBars)
            if (bmp != null) return bmp
        }
        return null
    }

    private fun downloadThumbBitmap(urlStr: String, cropHqBars: Boolean): Bitmap? {
        if (!isTrustedThumbUrl(urlStr)) return null
        val maxBytes = 2 * 1024 * 1024
        return runCatching {
            val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
                connectTimeout = 5000
                readTimeout = 5000
                instanceFollowRedirects = true
            }
            val bytes = try {
                if (conn.responseCode !in 200..299) return null
                if (conn.contentLengthLong > maxBytes) return null
                conn.inputStream.use { input ->
                    val buffer = ByteArray(8192)
                    val out = ByteArrayOutputStream()
                    var total = 0
                    while (true) {
                        val read = input.read(buffer)
                        if (read == -1) break
                        total += read
                        if (total > maxBytes) return null
                        out.write(buffer, 0, read)
                    }
                    out.toByteArray()
                }
            } finally {
                conn.disconnect()
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
            if (decoded.width <= 120 || decoded.height <= 90) {
                decoded.recycle()
                return null
            }
            val cropped = if (cropHqBars && decoded.width == 480 && decoded.height == 360) {
                Bitmap.createBitmap(decoded, 0, 45, 480, 270).also {
                    if (it !== decoded) decoded.recycle()
                }
            } else {
                decoded
            }
            val side = min(cropped.width, cropped.height).coerceAtLeast(1)
            val left = (cropped.width - side) / 2
            val top = (cropped.height - side) / 2
            val square = if (cropped.width != cropped.height) {
                Bitmap.createBitmap(cropped, left, top, side, side).also {
                    if (it !== cropped) cropped.recycle()
                }
            } else {
                cropped
            }
            val maxDim = 360
            if (square.width > maxDim) {
                Bitmap.createScaledBitmap(square, maxDim, maxDim, true).also {
                    if (it !== square) square.recycle()
                }
            } else {
                square
            }
        }.onFailure {
            android.util.Log.w("PlaybackService", "Thumbnail fetch failed ($urlStr): ${it.message}")
        }.getOrNull()
    }

    override fun onDestroy() {
        isServiceDestroyed = true
        artworkExecutor.shutdownNow()
        mainHandler.removeCallbacksAndMessages(null)
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        mediaSession.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
