package com.example.core

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/**
 * Crashes, freezes and the editor's errors, kept until the owner reports one. It lies in the external folder, where adb
 * can read it from the release app too: `app_log.txt`; beside it what the editor did, step by step, in
 * `editor_steps.txt`, and the end of the engine's own logs in `editor_log.txt`.
 */
object ProblemLog {
    private const val MAX_CHARS = 200_000
    private val writer = Executors.newSingleThreadExecutor { Thread(it, "problem-log").apply { isDaemon = true } }
    @Volatile private var folder: File? = null
    @Volatile private var engineLogs: File? = null

    @Synchronized
    fun init(context: Context) {
        if (folder != null) return
        val app = context.applicationContext
        folder = app.getExternalFilesDir(null) ?: return
        engineLogs = app.filesDir
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            // written at once: the process ends right after
            write("CRASH on ${thread.name}\n${error.stackTraceToString().take(8_000)}")
            before?.uncaughtException(thread, error)
        }
        writer.execute {
            StreamLog.dropOld(File(app.getExternalFilesDir(null), "app_log.txt"))
            val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull()
            write("start ${version?.versionName}, installed ${version?.let { stamp(it.lastUpdateTime) }}, ${Build.MODEL}, Android ${Build.VERSION.RELEASE}")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runCatching { addExits(app) }
        }
        keepEngineLog()
    }

    /** A step of the editor's. Kept apart: there are many, and they would push the crashes out of the other file. */
    fun addEditor(step: String, problem: Boolean) = writer.execute {
        write(if (problem) "!! $step" else step, "editor_steps.txt")
        if (problem) write("editor: $step")
    }

    /** Copies the ends of the engine's latest logs, one a run, to where they can be read. */
    fun keepEngineLog() = writer.execute {
        runCatching {
            val latest = engineLogs?.walkTopDown()?.maxDepth(4)
                ?.filter { it.name.startsWith("concat-") && it.extension == "log" }?.sortedBy { it.lastModified() }?.toList().orEmpty().takeLast(3)
            if (latest.isNotEmpty()) File(folder, "editor_log.txt").writeText(latest.joinToString("\n") { "== ${it.name}\n" + tail(it, MAX_CHARS / 2) })
        }
    }

    /** How the app ended before, as Android saw it: this also knows of native crashes and freezes. */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun addExits(app: Context) {
        val seen = app.getSharedPreferences("problem_log", Context.MODE_PRIVATE)
        val since = seen.getLong("last_exit", 0L)
        val exits = app.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 10)
        for (exit in exits.filter { it.timestamp > since }.sortedBy { it.timestamp }) {
            val name = problemName(exit.reason) ?: continue
            val trace = if (exit.reason != ApplicationExitInfo.REASON_ANR) "" else runCatching {
                exit.traceInputStream?.bufferedReader()?.use { "\n" + it.readText().take(8_000) }
            }.getOrNull().orEmpty()
            write("ENDED ${stamp(exit.timestamp)} $name: ${exit.description.orEmpty()}, ${exit.pss / 1024} MB$trace")
        }
        exits.maxOfOrNull { it.timestamp }?.let { seen.edit().putLong("last_exit", it).apply() }
    }

    /** What an end is called when it was a problem, null when the owner or the system simply closed the app. */
    fun problemName(reason: Int): String? = when (reason) {
        ApplicationExitInfo.REASON_CRASH -> "crash"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "native crash"
        ApplicationExitInfo.REASON_ANR -> "froze (ANR)"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "low memory"
        ApplicationExitInfo.REASON_SIGNALED -> "killed by a signal"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "used too much"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "could not start"
        else -> null
    }

    @Synchronized
    private fun write(line: String, name: String = "app_log.txt") {
        runCatching {
            val file = File(folder ?: return, name)
            if (file.length() > MAX_CHARS) file.writeText(tail(file, MAX_CHARS / 2))
            file.appendText("${stamp(System.currentTimeMillis())} ${StreamLog.redact(line)}\n")
        }
    }

    /** The last [bytes] of a file, without reading the rest of it: the engine's may be 16 MB. */
    fun tail(file: File, bytes: Int): String = file.inputStream().use {
        it.channel.position((file.length() - bytes).coerceAtLeast(0))
        it.readBytes().toString(Charsets.UTF_8)
    }

    private fun stamp(at: Long) = SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date(at))
}
