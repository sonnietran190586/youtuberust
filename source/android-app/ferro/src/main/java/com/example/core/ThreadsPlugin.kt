package com.example.core

import android.content.Context
import java.io.File

/** yt-dlp itself cannot read Threads. This public plug-in, bundled unchanged, teaches it to. */
object ThreadsPlugin {
    // github.com/linyuqing222/yt-dlp-threads at this commit; the name changes with it, so an update is unpacked again
    private const val VERSION = "c6f9374"
    private const val FILE = "threads/yt_dlp_plugins/extractor/threads.py"

    @Synchronized
    fun dir(context: Context): String {
        val dir = File(context.noBackupFilesDir, "ytdlp-plugins-$VERSION")
        val file = File(dir, FILE)
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            val partial = File(file.path + ".part")
            context.assets.open("ytdlp-plugins/$FILE").use { input -> partial.outputStream().use(input::copyTo) }
            partial.renameTo(file)
        }
        return dir.path
    }
}
