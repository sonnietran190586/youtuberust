package com.youtuberust.android

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import android.system.Os
import android.system.OsConstants
import org.json.JSONObject
import java.io.BufferedWriter
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStreamWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.ExecutorService

class ThermalTelemetryLogger(
    private val context: Context,
    private val ioExecutor: ExecutorService,
    private val stateProvider: () -> ActivitySnapshot
) {
    data class ActivitySnapshot(
        val activity: String,
        val isPlaying: Boolean,
        val isForeground: Boolean,
        val isPip: Boolean,
        val videoEffect: String,
        val ambilightEnabled: Boolean,
        val ambilightSaveMode: Boolean
    )

    private data class SnapshotKey(
        val activity: String,
        val isPlaying: Boolean,
        val videoEffect: String,
        val ambilightEnabled: Boolean,
        val ambilightSaveMode: Boolean
    )

    companion object {
        private const val SAMPLE_INTERVAL_MS = 60_000L
        private const val MAX_FILE_BYTES = 4L * 1024L * 1024L
        private const val KEEP_LINES_ON_TRIM = 12_000
        private const val MIN_EVENT_GAP_MS = 2_000L
        private const val APP_VERSION = "1.0.0"

        private val FORCE_EVENTS = setOf(
            "session_start",
            "session_end",
            "charge_connected",
            "charge_disconnected",
            "thermal_status_change"
        )
    }

    private val appContext = context.applicationContext
    private val mainHandler = Handler(Looper.getMainLooper())
    private val fileLock = Any()
    private val stateLock = Any()

    private var started = false
    private var periodicRunning = false
    private var lastEventElapsedMs = 0L
    private var lastKey: SnapshotKey? = null
    private var thermalListener: PowerManager.OnThermalStatusChangedListener? = null

    private val isoFormat = object : ThreadLocal<SimpleDateFormat>() {
        override fun initialValue(): SimpleDateFormat =
            SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US)
    }

    private val logFile: File by lazy {
        val baseDir = appContext.getExternalFilesDir(null) ?: appContext.filesDir
        File(baseDir, "telemetry/thermal_history.jsonl")
    }

    private val periodicRunnable = object : Runnable {
        override fun run() {
            if (!started) {
                periodicRunning = false
                return
            }
            val snap = stateProvider()
            if (isActive(snap)) {
                recordEvent("sample", snap, force = true)
                mainHandler.postDelayed(this, SAMPLE_INTERVAL_MS)
            } else {
                periodicRunning = false
            }
        }
    }

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_POWER_CONNECTED -> recordEvent("charge_connected", force = true)
                Intent.ACTION_POWER_DISCONNECTED -> recordEvent("charge_disconnected", force = true)
            }
        }
    }

    fun start() {
        if (started) return
        started = true

        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(powerReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                @Suppress("UnspecifiedRegisterReceiverFlag")
                appContext.registerReceiver(powerReceiver, filter)
            }
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val pm = appContext.getSystemService(PowerManager::class.java)
            if (pm != null) {
                val listener = PowerManager.OnThermalStatusChangedListener {
                    recordEvent("thermal_status_change", force = true)
                }
                thermalListener = listener
                runCatching { pm.addThermalStatusListener(listener) }
            }
        }

        runCatching {
            ioExecutor.execute { trimIfNeededLocked() }
        }

        val snap = stateProvider()
        synchronized(stateLock) {
            lastKey = toKey(snap)
        }
        recordEvent("session_start", snap, force = true)
        syncPeriodicSampling(snap)
    }

    fun stop() {
        if (!started) return
        started = false
        mainHandler.removeCallbacks(periodicRunnable)
        periodicRunning = false

        runCatching { appContext.unregisterReceiver(powerReceiver) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            thermalListener?.let { listener ->
                val pm = appContext.getSystemService(PowerManager::class.java)
                runCatching { pm?.removeThermalStatusListener(listener) }
            }
            thermalListener = null
        }

        recordEvent("session_end", force = true)
    }

    fun onStateUpdated(event: String = "activity_change") {
        if (!started) return
        val snap = stateProvider()
        syncPeriodicSampling(snap)

        val key = toKey(snap)
        val changed = synchronized(stateLock) {
            if (key != lastKey) {
                lastKey = key
                true
            } else {
                false
            }
        }
        if (changed) {
            recordEvent(event, snap, force = false)
        }
    }

    private fun isActive(snap: ActivitySnapshot): Boolean =
        snap.isForeground || snap.isPlaying || snap.isPip

    private fun toKey(snap: ActivitySnapshot): SnapshotKey =
        SnapshotKey(
            activity = snap.activity,
            isPlaying = snap.isPlaying,
            videoEffect = snap.videoEffect,
            ambilightEnabled = snap.ambilightEnabled,
            ambilightSaveMode = snap.ambilightSaveMode
        )

    private fun syncPeriodicSampling(snap: ActivitySnapshot = stateProvider()) {
        val active = started && isActive(snap)
        mainHandler.post {
            if (active && started) {
                if (!periodicRunning) {
                    periodicRunning = true
                    mainHandler.postDelayed(periodicRunnable, SAMPLE_INTERVAL_MS)
                }
            } else if (periodicRunning) {
                periodicRunning = false
                mainHandler.removeCallbacks(periodicRunnable)
            }
        }
    }

    private fun recordEvent(
        event: String,
        snapshot: ActivitySnapshot = stateProvider(),
        force: Boolean = false
    ) {
        val isForced = force || (event in FORCE_EVENTS)
        val nowElapsed = SystemClock.elapsedRealtime()
        synchronized(stateLock) {
            if (!isForced && (nowElapsed - lastEventElapsedMs) < MIN_EVENT_GAP_MS) {
                return
            }
            lastEventElapsedMs = nowElapsed
        }

        val batteryIntent = runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val rawTemp = batteryIntent?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
            ?: Int.MIN_VALUE
        val tempC = if (rawTemp != Int.MIN_VALUE) Math.round(rawTemp.toDouble()) / 10.0 else -1.0

        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val battPct = if (level >= 0 && scale > 0) (level * 100) / scale else -1

        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = batteryIntent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val chg = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            plugged != 0
        val plug = when {
            (plugged and BatteryManager.BATTERY_PLUGGED_AC) != 0 -> "ac"
            (plugged and BatteryManager.BATTERY_PLUGGED_USB) != 0 -> "usb"
            (plugged and BatteryManager.BATTERY_PLUGGED_WIRELESS) != 0 -> "wireless"
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                (plugged and BatteryManager.BATTERY_PLUGGED_DOCK) != 0 -> "dock"
            else -> "none"
        }
        val voltMv = batteryIntent?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, -1) ?: -1

        val bm = appContext.getSystemService(BatteryManager::class.java)
        val currMa = runCatching {
            val raw = bm?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CURRENT_NOW) ?: Int.MIN_VALUE
            if (raw == Int.MIN_VALUE) 0 else raw / 1000
        }.getOrDefault(0)

        val pm = appContext.getSystemService(PowerManager::class.java)
        val scrOn = pm?.isInteractive ?: true
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching { pm?.currentThermalStatus ?: -1 }.getOrDefault(-1)
        } else {
            -1
        }

        val cpuMs = Process.getElapsedCpuTime()
        val rssMb = readProcessRssMb()
        val al = when {
            !snapshot.ambilightEnabled -> "off"
            snapshot.ambilightSaveMode && !chg -> "save"
            else -> "live"
        }

        val nowMs = System.currentTimeMillis()
        val iso = isoFormat.get()?.format(Date(nowMs)).orEmpty()

        val line = JSONObject().apply {
            put("ts", nowMs)
            put("iso", iso)
            put("ev", event)
            put("tempC", tempC)
            put("thermal", thermal)
            put("battPct", battPct)
            put("chg", chg)
            put("plug", plug)
            put("currMa", currMa)
            put("voltMv", voltMv)
            put("act", snapshot.activity)
            put("play", snapshot.isPlaying)
            put("scrOn", scrOn)
            put("fx", snapshot.videoEffect)
            put("al", al)
            put("cpuMs", cpuMs)
            put("rssMb", rssMb)
            put("ver", APP_VERSION)
        }.toString()

        runCatching {
            ioExecutor.execute {
                appendLineLocked(line)
            }
        }
    }

    private fun readProcessRssMb(): Long = runCatching {
        val text = File("/proc/self/statm").readText().trim()
        val parts = text.split(Regex("\\s+"))
        val residentPages = parts.getOrNull(1)?.toLongOrNull() ?: return -1L
        val pageSize = runCatching { Os.sysconf(OsConstants._SC_PAGESIZE) }
            .getOrDefault(4096L)
            .coerceAtLeast(1024L)
        (residentPages * pageSize) / (1024L * 1024L)
    }.getOrDefault(-1L)

    private fun appendLineLocked(line: String) {
        synchronized(fileLock) {
            runCatching {
                logFile.parentFile?.mkdirs()
                BufferedWriter(OutputStreamWriter(FileOutputStream(logFile, true), Charsets.UTF_8)).use { writer ->
                    writer.write(line)
                    writer.newLine()
                }
            }
        }
    }

    private fun trimIfNeededLocked() {
        synchronized(fileLock) {
            runCatching {
                if (!logFile.exists() || logFile.length() <= MAX_FILE_BYTES) return
                val lines = logFile.readLines(Charsets.UTF_8)
                if (lines.size <= KEEP_LINES_ON_TRIM) return
                val kept = lines.takeLast(KEEP_LINES_ON_TRIM)
                val tmp = File(logFile.parentFile, "${logFile.name}.tmp")
                BufferedWriter(OutputStreamWriter(FileOutputStream(tmp, false), Charsets.UTF_8)).use { writer ->
                    for (l in kept) {
                        writer.write(l)
                        writer.newLine()
                    }
                }
                if (!tmp.renameTo(logFile)) {
                    tmp.copyTo(logFile, overwrite = true)
                    tmp.delete()
                }
            }
        }
    }
}
