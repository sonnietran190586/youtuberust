package com.example.core

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Stream problems kept in `files/stream_log.txt`, because logcat has rolled over by the time
 * someone reports a freeze. Links are cut to their host: the rest of a stream link is a key.
 */
object StreamLog {
    private const val MAX_BYTES = 200_000
    private const val DAY_MS = 24 * 3_600_000L
    private const val KEEP_MS = 30 * DAY_MS
    private val STAMP = Regex("""^\d\d-\d\d \d\d:\d\d:\d\d""")
    private val LINK = Regex("""(https?://[^/\s"'?]+)[^\s"']*""")
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "stream-log").apply { isDaemon = true } }
    @Volatile private var file: File? = null
    @Volatile private var sheetFile: File? = null

    fun init(context: Context) {
        // In the external folder, where adb can read them from the release app too. They hold no names, and of a link only its site.
        val folder = context.getExternalFilesDir(null)
        file = File(folder ?: context.filesDir, "stream_log.txt")
        sheetFile = folder?.let { File(it, "sheet_log.txt") }
        writer.execute { listOfNotNull(file, sheetFile).forEach(::dropOld) }
    }

    fun redact(text: String): String = LINK.replace(text) { it.groupValues[1] + "/…" }

    fun add(line: String) = append(file, line)

    /** Every log is kept for 30 days. Lines are in order, so the old ones are all at the start. */
    internal fun dropOld(log: File, nowMs: Long = System.currentTimeMillis()) {
        runCatching {
            if (!log.exists()) return
            val lines = log.readLines()
            val firstKept = lines.indexOfFirst { line -> timeOf(line, nowMs)?.let { nowMs - it <= KEEP_MS } == true }
            when {
                firstKept > 0 -> log.writeText(lines.drop(firstKept).joinToString("\n", postfix = "\n"))
                firstKept < 0 && lines.isNotEmpty() -> log.delete()
            }
        }
    }

    /** The stamp holds no year: a date still to come this year was last year's. */
    private fun timeOf(line: String, nowMs: Long): Long? {
        if (!STAMP.containsMatchIn(line)) return null
        val now = Calendar.getInstance().apply { timeInMillis = nowMs }
        val at = Calendar.getInstance()
        at.time = runCatching { SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).parse("${now.get(Calendar.YEAR)}-${line.take(14)}") }.getOrNull() ?: return null
        if (at.timeInMillis > nowMs + DAY_MS) at.add(Calendar.YEAR, -1)
        return at.timeInMillis
    }

    /** Swipes on a bottom sheet, see [com.example.ui.components.SheetSwipeLog]. */
    fun addSheet(line: String) = append(sheetFile, line)

    private fun append(target: File?, line: String) {
        if (target == null) return
        val at = System.currentTimeMillis()
        writer.execute {
            runCatching {
                if (target.length() > MAX_BYTES) target.writeText(target.readText().takeLast(MAX_BYTES / 2))
                target.appendText(SimpleDateFormat("MM-dd HH:mm:ss ", Locale.US).format(Date(at)) + redact(line) + "\n")
            }
        }
    }

    /** mpv and ffmpeg only report to logcat; an app may read its own lines. */
    fun addPlayerLines() {
        if (file == null) return
        writer.execute {
            val lines = runCatching {
                ProcessBuilder("logcat", "-d", "-t", "2000", "-s", "FerroMpv:W")
                    .start().inputStream.bufferedReader().readLines().filterNot { it.startsWith("---") }
                    .distinctBy { it.substringAfter("FerroMpv:") } // a broken stream repeats one line hundreds of times
            }.getOrDefault(emptyList())
            if (lines.isNotEmpty()) add("player log:\n" + lines.takeLast(30).joinToString("\n"))
        }
    }
}

/** Says when a stream that should be moving has sat on one position, and when it moves again. */
class StreamStallTracker(private val stallAfterMs: Long = 8_000L) {
    private var position = -1L
    private var since = 0L
    private var reported = false

    fun tick(positionMs: Long, nowMs: Long): String? {
        if (positionMs != position) {
            val back = if (reported) "stream moving again after ${(nowMs - since) / 1000}s" else null
            position = positionMs
            since = nowMs
            reported = false
            return back
        }
        if (reported || nowMs - since < stallAfterMs) return null
        reported = true
        return "stream stalled at ${positionMs / 1000}s"
    }
}
