package com.example.data.local

import android.content.Context
import java.io.File

/** Copies bundled effect files out of the APK, because the Rust core reads plain files. */
class EffectFiles(private val context: Context) {
    fun path(name: String): String {
        val file = File(context.noBackupFilesDir, "effects/$name")
        if (!file.exists()) {
            file.parentFile?.mkdirs()
            // Renamed when complete, so that an interrupted copy is never used.
            val partial = File(file.path + ".part")
            context.assets.open("effects/$name").use { input -> partial.outputStream().use(input::copyTo) }
            partial.renameTo(file)
        }
        return file.path
    }
}
