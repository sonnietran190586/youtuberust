package com.example.core.vault

import android.content.Context
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/** Where a vaulted video came from, so it can go back. */
data class VaultOrigin(
    val location: String,
    val path: String,
    val name: String,
    val title: String,
    val mimeType: String,
    val durationMs: Long,
    val modifiedSec: Long,
    val taskId: Long?,
    val albumIds: List<Long> = emptyList()
)

enum class VaultState {
    /** Copied and verified, but the original may still exist. */
    COPIED,

    /** The original is gone; this is the only copy. */
    HELD,

    /** Copied back out and verified; the vault copy can go. */
    RETURNED
}

data class VaultItem(
    val id: String,
    val file: File,
    val origin: VaultOrigin,
    val sizeBytes: Long,
    val sha256: String,
    val state: VaultState,
    val returnedTo: String? = null
)

/**
 * Files in the app's private folder, each with a small text file describing it. The description sits next to
 * the video, not in the database, so losing the database can never lose track of a video.
 */
class VaultStore(val dir: File) {
    init {
        dir.mkdirs()
    }

    fun items(): List<VaultItem> =
        dir.listFiles { f -> f.name.endsWith(SIDECAR) }.orEmpty().mapNotNull(::read).filter { it.file.exists() }

    fun hasRoomFor(bytes: Long): Boolean = dir.usableSpace > bytes + SPARE_BYTES

    /** Copies a video in and checks the copy. The original is not touched. */
    fun copyIn(origin: VaultOrigin, onProgress: (Long) -> Unit = {}, open: () -> InputStream): VaultItem {
        val id = UUID.randomUUID().toString()
        val part = File(dir, id + PART)
        try {
            val copied = FileOutputStream(part).use { out ->
                open().use { copy(it, out, onProgress) }.also { out.fd.sync() }
            }
            if (digest(part) != copied) throw IOException("The copy does not match the original")
            val extension = File(origin.name).extension.filter { it.isLetterOrDigit() }.take(5).ifEmpty { "mp4" }
            val item = VaultItem(id, File(dir, "$id.$extension"), origin, copied.size, copied.sha256, VaultState.COPIED)
            write(item)
            if (!part.renameTo(item.file)) throw IOException("The copy could not be finished")
            return item
        } catch (e: Throwable) {
            part.delete()
            File(dir, id + SIDECAR).delete()
            throw e
        }
    }

    /** Writes a vaulted video to [out] and checks what was read is still what was stored. */
    fun copyOut(item: VaultItem, out: OutputStream, onProgress: (Long) -> Unit = {}) {
        val copied = item.file.inputStream().use { copy(it, out, onProgress) }
        if (copied != Digest(item.sizeBytes, item.sha256)) throw IOException("The stored video has changed")
    }

    fun matches(item: VaultItem, input: InputStream): Boolean =
        runCatching { input.use { copy(it, null) } == Digest(item.sizeBytes, item.sha256) }.getOrDefault(false)

    fun mark(item: VaultItem, state: VaultState, returnedTo: String? = null): VaultItem =
        item.copy(state = state, returnedTo = returnedTo).also(::write)

    fun remove(item: VaultItem) {
        // The video first: a description without a video is harmless, the reverse is not
        if (item.file.delete() || !item.file.exists()) File(dir, item.id + SIDECAR).delete()
    }

    /**
     * Settles whatever a killed app left half done. [originalMatches] and [returnedMatches] must only say yes
     * after reading the other copy; on any doubt the vault keeps its own.
     * [onReturned] hears of each video that did leave the Vault, before its description is gone.
     */
    fun recover(originalMatches: (VaultItem) -> Boolean, returnedMatches: (VaultItem) -> Boolean, onReturned: (VaultItem) -> Unit = {}) {
        val finishReturn = { item: VaultItem -> onReturned(item); remove(item) }
        val described = dir.listFiles { f -> f.name.endsWith(SIDECAR) }.orEmpty().mapNotNull(::read)
        dir.listFiles { f -> f.name.endsWith(PART) }.orEmpty().forEach { part ->
            val item = described.firstOrNull { it.id == part.name.removeSuffix(PART) }
            // Described means it was already checked, only the rename is missing
            if (item == null || item.file.exists()) part.delete() else part.renameTo(item.file)
        }
        // The video already went back, only its description was left
        described.filter { it.state == VaultState.RETURNED && !it.file.exists() }.forEach(finishReturn)
        described.filter { it.file.exists() }.forEach { item ->
            when (item.state) {
                VaultState.COPIED -> if (originalMatches(item)) remove(item) else mark(item, VaultState.HELD)
                VaultState.RETURNED -> if (returnedMatches(item)) finishReturn(item) else mark(item, VaultState.HELD)
                VaultState.HELD -> Unit
            }
        }
    }

    private data class Digest(val size: Long, val sha256: String)

    private fun digest(file: File) = file.inputStream().use { copy(it, null) }

    private fun copy(input: InputStream, out: OutputStream?, onProgress: (Long) -> Unit = {}): Digest {
        val sha = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 18)
        var total = 0L
        while (true) {
            val read = input.read(buffer)
            if (read < 0) break
            out?.write(buffer, 0, read)
            sha.update(buffer, 0, read)
            total += read
            onProgress(total)
        }
        return Digest(total, sha.digest().joinToString("") { "%02x".format(it) })
    }

    private fun write(item: VaultItem) {
        val o = item.origin
        val json = JSONObject()
            .put("file", item.file.name).put("size", item.sizeBytes).put("sha256", item.sha256)
            .put("state", item.state.name).put("returnedTo", item.returnedTo ?: "")
            .put("location", o.location).put("path", o.path).put("name", o.name).put("title", o.title)
            .put("mime", o.mimeType).put("durationMs", o.durationMs).put("modifiedSec", o.modifiedSec)
            .put("taskId", o.taskId ?: 0L).put("albums", JSONArray(o.albumIds))
        val temp = File(dir, item.id + ".tmp")
        FileOutputStream(temp).use { it.write(json.toString().toByteArray()); it.fd.sync() }
        Files.move(temp.toPath(), File(dir, item.id + SIDECAR).toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }

    private fun read(sidecar: File): VaultItem? = runCatching {
        val j = JSONObject(sidecar.readText())
        val albums = j.getJSONArray("albums")
        VaultItem(
            id = sidecar.name.removeSuffix(SIDECAR),
            file = File(dir, j.getString("file")),
            origin = VaultOrigin(
                j.getString("location"), j.getString("path"), j.getString("name"), j.getString("title"),
                j.getString("mime"), j.getLong("durationMs"), j.getLong("modifiedSec"),
                j.getLong("taskId").takeIf { it > 0L }, (0 until albums.length()).map(albums::getLong)
            ),
            sizeBytes = j.getLong("size"),
            sha256 = j.getString("sha256"),
            state = VaultState.valueOf(j.getString("state")),
            returnedTo = j.getString("returnedTo").ifEmpty { null }
        )
    }.getOrNull()

    private companion object {
        const val SIDECAR = ".json"
        const val PART = ".part"
        const val SPARE_BYTES = 100L * 1024 * 1024
    }
}

/**
 * Which downloads are in the Vault. A cloud backup carries the download list but not the Vault, so without this
 * the titles would show again after a restore. Only numbers are kept, and they are backed up with the list.
 */
class HiddenTasks(context: Context, private val key: String = "tasks") {
    private val prefs = context.getSharedPreferences("vault_hidden", Context.MODE_PRIVATE)
    private val _ids = MutableStateFlow(prefs.getStringSet(key, null).orEmpty().mapNotNull(String::toLongOrNull).toSet())
    val ids = _ids.asStateFlow()

    fun add(taskIds: Collection<Long>) = save(_ids.value + taskIds)
    fun remove(taskIds: Collection<Long>) = save(_ids.value - taskIds.toSet())

    @Synchronized
    private fun save(next: Set<Long>) {
        if (next == _ids.value) return
        prefs.edit().putStringSet(key, next.map(Long::toString).toSet()).commit()
        _ids.value = next
    }
}

object VaultPaths {
    const val FALLBACK = "Movies/YoutubeRust/"
    /** Where videos go that leave the Vault all at once. */
    const val TAKEN_OUT_NAME = "Ferro Vault"
    const val TAKEN_OUT = "Movies/$TAKEN_OUT_NAME/"

    fun dir(context: Context) = File(context.filesDir, "vault")
    fun isInVault(context: Context, path: String) = path.startsWith(dir(context).absolutePath + File.separator)

    /** "/storage/emulated/0/DCIM/Camera/a.mp4" -> "DCIM/Camera/". Null outside the main storage. */
    fun relativeFolder(path: String): String? {
        val inside = path.substringAfter("/storage/emulated/0/", "")
        return inside.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.plus("/")
    }
}
