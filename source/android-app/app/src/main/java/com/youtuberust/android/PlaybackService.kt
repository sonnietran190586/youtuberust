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
import android.graphics.Canvas
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.appcompat.content.res.AppCompatResources
import androidx.core.app.NotificationCompat
import androidx.media.app.NotificationCompat.MediaStyle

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
            durMs: Long = 0L
        ) {
            val intent = Intent(context, PlaybackService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_PLAYING, playing)
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_AUTHOR, author)
                putExtra(EXTRA_POS_MS, posMs)
                putExtra(EXTRA_DUR_MS, durMs)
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

    override fun onCreate() {
        super.onCreate()
        createChannel()

        launcherBitmap = runCatching {
            val d = AppCompatResources.getDrawable(this, R.mipmap.ic_launcher) ?: return@runCatching null
            val size = 192
            val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            d.setBounds(0, 0, size, size)
            d.draw(canvas)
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
        launcherBitmap?.let { bmp ->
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

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setLargeIcon(launcherBitmap)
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

    override fun onDestroy() {
        if (wakeLock?.isHeld == true) {
            wakeLock?.release()
        }
        mediaSession.release()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
