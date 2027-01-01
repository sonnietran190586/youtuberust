package com.example.core

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import androidx.core.content.ContextCompat

/**
 * Tracks whether the device is currently plugged in / charging via sticky `ACTION_BATTERY_CHANGED`.
 * Used by [com.example.data.model.PowerMode.AUTO] and to keep an unseen picture while charging.
 */
class ChargingStateMonitor(
    context: Context,
    private val onChargingChanged: (Boolean) -> Unit
) {
    private val appContext = context.applicationContext
    private var registered = false

    @Volatile
    var isCharging: Boolean = readStickyChargingState()
        private set

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            val next = isChargingFromIntent(intent)
            if (next != isCharging) {
                isCharging = next
                onChargingChanged(next)
            }
        }
    }

    fun start() {
        if (registered) return
        isCharging = readStickyChargingState()
        runCatching {
            ContextCompat.registerReceiver(
                appContext,
                receiver,
                IntentFilter(Intent.ACTION_BATTERY_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            registered = true
        }
    }

    fun stop() {
        if (!registered) return
        runCatching { appContext.unregisterReceiver(receiver) }
        registered = false
    }

    private fun readStickyChargingState(): Boolean {
        val intent = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()
        return isChargingFromIntent(intent)
    }

    companion object {
        /** Only the plug counts: a full battery still says "full" for a while after it is pulled out. */
        fun isChargingFromIntent(intent: Intent?): Boolean =
            intent != null && intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    }
}
