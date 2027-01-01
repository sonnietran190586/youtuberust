package com.example.core

import android.app.Notification
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat

/**
 * Keeps the app alive for whatever it plays, however that is shown, and carries the media notification.
 * Without a foreground service Android refuses audio focus in the background, so the next song would
 * never start with the screen off. Only [FerroMediaNotificationManager] starts and stops it.
 */
class MediaPlaybackService : Service() {
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (FerroMediaNotificationManager.isPlaying) {
                sendBroadcast(Intent(FerroMediaNotificationManager.ACTION_PLAY_PAUSE).setPackage(packageName))
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(
            this, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val notification = FerroMediaNotificationManager.lastNotification
            ?: Notification.Builder(this, FerroMediaNotificationManager.CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_media_play)
                .setContentTitle("YoutubeRust")
                .build()
        ServiceCompat.startForeground(
            this,
            FerroMediaNotificationManager.NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK else 0
        )
        running = this
        if (!wanted) stop()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (running === this) running = null
        unregisterReceiver(unplugged)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        @Volatile private var running: MediaPlaybackService? = null
        @Volatile private var wanted = false

        /** Called each time something plays; only the first call starts the service. */
        fun start(context: Context) {
            wanted = true
            if (running != null) return
            runCatching { ContextCompat.startForegroundService(context, Intent(context, MediaPlaybackService::class.java)) }
        }

        /** A service that has not reached startForeground yet must stop itself, or Android kills the app. */
        fun stop() {
            wanted = false
            running?.stopSelf()
            running = null
        }
    }
}
