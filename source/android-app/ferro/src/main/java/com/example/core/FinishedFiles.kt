package com.example.core

import java.io.File
import java.io.IOException

/** Moves a finished file into another folder without ever losing it or replacing one that is already there. */
object FinishedFiles {
    /** The name without the digits that keep unfinished downloads apart, and without a doubled extension. */
    fun publicName(file: File): String {
        val base = file.nameWithoutExtension.replace(Regex("_\\d{1,4}$"), "")
        return "${base.removeSuffix(".${file.extension}").ifBlank { base }}.${file.extension}"
    }

    fun moveInto(folder: File, file: File, name: String = file.name): File {
        if (file.parentFile == folder) return file
        folder.mkdirs()
        val target = generateSequence(0) { it + 1 }
            .map { n -> File(folder, if (n == 0) name else "${name.substringBeforeLast('.')} ($n).${file.extension}") }
            .first { !it.exists() }
        if (file.renameTo(target)) return target
        val part = File(folder, ".${target.name}.part")
        return try {
            file.copyTo(part, overwrite = true)
            if (part.length() != file.length() || !part.renameTo(target)) throw IOException("Incomplete copy")
            file.delete()
            target
        } catch (_: IOException) {
            part.delete()
            file
        }
    }
}
