package com.example.core.vault

import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import com.example.core.DeviceMediaItem
import com.example.core.FerroDownloadService
import com.example.core.FerroPlayerEngine
import com.example.core.AppDestination
import com.example.data.repository.FerroRepository
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

enum class VaultAccess { LOADING, NOT_SET, LOCKED, OPEN }

/** [done] of [total] videos finished; [fraction] is for the one being copied. */
data class VaultProgress(val done: Int, val total: Int, val fraction: Float, val movingIn: Boolean)

sealed interface VaultNotice {
    data class MovedIn(val count: Int, val failed: Int) : VaultNotice
    data class MovedOut(val count: Int, val failed: Int, val toFallback: Int, val inOneFolder: Int) : VaultNotice
    data object NoSpace : VaultNotice
    data object FingerprintsChanged : VaultNotice
}

/** One move into the Vault at a time: from the tap until Android's delete question is answered. */
class MoveInGate {
    private var busy = false
    fun enter(): Boolean = !busy.also { busy = true }
    fun leave() { busy = false }
}

/** The Vault stays open only while it, or one of its own videos, is on screen. */
object VaultLeavePolicy {
    fun mustLock(destination: AppDestination, playingFromVault: Boolean, otherMediaLoaded: Boolean): Boolean = when (destination) {
        AppDestination.LIBRARY -> otherMediaLoaded && playingFromVault // back from the player, which moved on to something else
        AppDestination.PLAYER -> !playingFromVault
        else -> true
    }
}

class VaultController(
    private val app: Application,
    private val scope: CoroutineScope,
    private val engine: FerroPlayerEngine,
    private val repository: FerroRepository,
    private val onLibraryChanged: () -> Unit
) {
    private val store = VaultStore(VaultPaths.dir(app))
    private val lock = VaultLock(app)
    private val hidden = HiddenTasks(app)
    /** The downloads that no list may show, also when the Vault itself did not come back with a restored backup. */
    val hiddenTaskIds: StateFlow<Set<Long>> = hidden.ids
    private val takenOut = HiddenTasks(app, "taken_out")
    /** The downloads that last left the Vault with all the others. */
    val takenOutTaskIds: StateFlow<Set<Long>> = takenOut.ids
    private val working = Mutex()

    private val _access = MutableStateFlow(VaultAccess.LOADING)
    val access = _access.asStateFlow()
    /** False while the Vault is used without a passcode. */
    private val _hasPasscode = MutableStateFlow(false)
    val hasPasscode = _hasPasscode.asStateFlow()
    private val _items = MutableStateFlow<List<VaultItem>>(emptyList())
    val items = _items.asStateFlow()
    /** False until [items] is known; nothing may be listed before that, or a hidden download would show. */
    private val _itemsKnown = MutableStateFlow(false)
    val itemsKnown = _itemsKnown.asStateFlow()
    private val _progress = MutableStateFlow<VaultProgress?>(null)
    val progress = _progress.asStateFlow()
    private val _notice = MutableStateFlow<VaultNotice?>(null)
    val notice = _notice.asStateFlow()

    /** Shown once after a passcode is set. */
    private val _recoveryCode = MutableStateFlow<String?>(null)
    val recoveryCode = _recoveryCode.asStateFlow()

    /** Android's own question before the originals are deleted; the page shows it and calls [onOriginalsAnswered]. */
    private val _deleteRequest = MutableStateFlow<PendingIntent?>(null)
    val deleteRequest = _deleteRequest.asStateFlow()
    private var awaitingDelete: List<VaultItem> = emptyList()
    private val moveInGate = MoveInGate()
    /** Counts the locks, so a passcode check that ends after one does not open the Vault again. */
    private var locks = 0

    init {
        scope.launch {
            working.withLock {
                withContext(Dispatchers.IO) {
                    _items.value = runCatching { listed() }.getOrDefault(emptyList())
                    _itemsKnown.value = true
                    runCatching { store.recover(::originalMatches, ::returnedMatches) { hidden.remove(listOfNotNull(it.origin.taskId)) } }
                    _items.value = listed()
                }
            }
            _hasPasscode.value = lock.isSet
            _access.value = when {
                lock.isSet -> VaultAccess.LOCKED
                lock.isRemoved -> VaultAccess.OPEN
                else -> VaultAccess.NOT_SET
            }
        }
    }

    fun owns(path: String): Boolean = VaultPaths.isInVault(app, path)
    fun waitMs(): Long = lock.waitMs()
    val canUseBiometrics: Boolean get() = lock.useBiometrics && VaultBiometrics.isAvailable(app) && VaultBiometrics.isTrusted()
    val biometricsEnabled: Boolean get() = lock.useBiometrics
    fun consumeNotice() { _notice.value = null }
    fun consumeRecoveryCode() { _recoveryCode.value = null }

    /**
     * For a new Vault, or one that is open. A passcode that is already there must be given in [current], or the
     * recovery code. Runs in the controller's scope: closing the page halfway must not lose the recovery code.
     */
    suspend fun setPasscode(passcode: String, current: String): Boolean = scope.async {
        if (_access.value != VaultAccess.NOT_SET && _access.value != VaultAccess.OPEN) return@async false
        val before = locks
        if (!confirms(current)) return@async false
        val recovery = withContext(Dispatchers.Default) { lock.set(passcode) }
        _hasPasscode.value = true
        if (before == locks) {
            _recoveryCode.value = recovery
            _access.value = VaultAccess.OPEN
        } else {
            _access.value = VaultAccess.LOCKED
        }
        true
    }.await()

    /** Only from an open Vault. The videos stay where they are; the Vault just stops asking. */
    suspend fun removePasscode(current: String): Boolean {
        val before = locks
        if (_access.value != VaultAccess.OPEN || !confirms(current) || before != locks) return false
        lock.remove()
        _hasPasscode.value = false
        return true
    }

    /** True when there is no passcode yet, or [secret] is the passcode or the recovery code. Wrong ones count as tries. */
    private suspend fun confirms(secret: String): Boolean = !lock.isSet || withContext(Dispatchers.Default) {
        if (PasscodeRules.isPasscode(secret)) lock.tryPasscode(secret) else lock.tryRecovery(secret)
    }

    suspend fun unlock(passcode: String): Boolean {
        val before = locks
        return opened(withContext(Dispatchers.Default) { lock.tryPasscode(passcode) }, before)
    }

    suspend fun unlockWithRecovery(code: String): Boolean {
        val before = locks
        return opened(withContext(Dispatchers.Default) { lock.tryRecovery(code) }, before)
    }

    fun unlockedByBiometrics() { opened(true, locks) }

    private fun opened(ok: Boolean, locksBefore: Int): Boolean {
        if (ok && lock.useBiometrics && !VaultBiometrics.isTrusted()) {
            // Someone may have added their own fingerprint: only the owner may trust the new set, by turning it on again
            lock.useBiometrics = false
            _notice.value = VaultNotice.FingerprintsChanged
        }
        if (ok && locksBefore == locks) _access.value = VaultAccess.OPEN
        return ok
    }

    /** Only from an open Vault. */
    suspend fun trustFingerprints(current: String): Boolean {
        val before = locks
        if (_access.value != VaultAccess.OPEN || !confirms(current) || before != locks) return false
        lock.useBiometrics = VaultBiometrics.enroll()
        return true
    }

    fun turnOffFingerprints() { lock.useBiometrics = false }

    /** Called when the app or the Vault leaves the screen. */
    fun lock() {
        locks++
        if (!lock.isSet) return
        if (engine.state.value.isLoaded && owns(engine.state.value.filePath)) engine.closePlayer()
        _recoveryCode.value = null
        if (_access.value == VaultAccess.OPEN) _access.value = VaultAccess.LOCKED
    }

    // --- Moving in ---

    fun moveIn(videos: List<DeviceMediaItem>) {
        if (videos.isEmpty() || _access.value == VaultAccess.NOT_SET || _access.value == VaultAccess.LOADING) return
        // A second run would drop the first run's copy, then ask to delete an original that is already gone
        if (!moveInGate.enter()) return
        _progress.value = VaultProgress(0, videos.size, 0f, movingIn = true)
        scope.launch {
            try {
            working.withLock {
                if (!store.hasRoomFor(videos.sumOf { it.sizeBytes })) {
                    _notice.value = VaultNotice.NoSpace
                    return@withLock
                }
                val memberships = repository.allVideoAlbumMemberships.first()
                val copied = videos.mapIndexedNotNull { index, video ->
                    val origin = VaultOrigin(
                        location = video.contentUri.toString(),
                        path = video.filePath.orEmpty(),
                        name = if (video.taskId != null) File(video.filePath.orEmpty()).name else video.displayName,
                        title = if (video.taskId != null) video.displayName else video.displayName.substringBeforeLast('.'),
                        mimeType = video.mimeType, durationMs = video.durationMs, modifiedSec = video.dateModifiedSec,
                        taskId = video.taskId,
                        albumIds = memberships.filter { it.mediaKey == video.mediaKey }.map { it.albumId }
                    )
                    copying(index, videos.size, video.sizeBytes, movingIn = true) { report ->
                        store.copyIn(origin, report) { openOriginal(origin) ?: throw IOException("Unreadable") }
                    }
                }
                _progress.value = null
                // A player that has the original open could go on showing it after the Vault locks
                val playing = engine.state.value
                if (playing.isLoaded && copied.any { playing.filePath == it.origin.path || playing.filePath == it.origin.location }) engine.closePlayer()
                val (own, shared) = copied.partition { it.origin.taskId != null }
                val removed = withContext(Dispatchers.IO) { own.onEach { File(it.origin.path).delete() } }
                settleIn(removed, videos.size - shared.size)
                if (shared.isEmpty()) return@withLock
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val (there, gone) = withContext(Dispatchers.IO) { shared.partition { originalExists(it.origin) } }
                    if (gone.isNotEmpty()) settleIn(gone, gone.size)
                    if (there.isEmpty()) return@withLock
                    runCatching { MediaStore.createDeleteRequest(app.contentResolver, there.map { Uri.parse(it.origin.location) }) }
                        .onSuccess { awaitingDelete = there; _deleteRequest.value = it }
                        .onFailure { android.util.Log.w("FerroVault", "Delete request refused", it); settleIn(there, there.size) }
                } else {
                    withContext(Dispatchers.IO) {
                        shared.forEach { runCatching { app.contentResolver.delete(Uri.parse(it.origin.location), null, null) } }
                    }
                    settleIn(shared, shared.size)
                }
            }
            } finally {
                _progress.value = null
                if (awaitingDelete.isEmpty()) moveInGate.leave() // else onOriginalsAnswered does
            }
        }
    }

    fun deleteRequestShown() { _deleteRequest.value = null }

    fun onOriginalsAnswered() {
        scope.launch {
            working.withLock {
                val waiting = awaitingDelete
                if (waiting.isEmpty()) return@launch
                awaitingDelete = emptyList()
                try { settleIn(waiting, waiting.size) } finally { moveInGate.leave() }
            }
            onLibraryChanged()
        }
    }

    /** Keeps the videos whose original is really gone and drops the copy of those that are still in place. */
    private suspend fun settleIn(copied: List<VaultItem>, asked: Int) {
        val held = withContext(Dispatchers.IO) {
            copied.filter { item ->
                if (originalMatches(item)) { store.remove(item); false } else {
                    runCatching { store.mark(item, VaultState.HELD) }
                    deleteGalleryCopy(item)
                    true
                }
            }
        }
        takenOut.remove(held.mapNotNull { it.origin.taskId })
        // What the editor before CapCraft remembered of its videos, by their paths
        app.deleteSharedPreferences("ferrodl_editor_undo_v1")
        val notifications = app.getSystemService(NotificationManager::class.java)
        held.forEach { item ->
            item.origin.taskId?.let { notifications.cancel(FerroDownloadService.completeNotificationId(it)) }
            listOf(item.origin.location, item.origin.path).forEach { key ->
                if (key.isNotEmpty()) repository.deletePlaybackHistory(key)
            }
            item.origin.albumIds.forEach { repository.setVideoAlbumMembership(it, item.origin.location, false) }
        }
        _items.value = withContext(Dispatchers.IO) { listed() }
        if (asked > 0) _notice.value = VaultNotice.MovedIn(held.size, asked - held.size)
    }

    /** An exported clip also has a copy that this app put in Movies/FerroDL, where Photos would go on showing it. */
    private fun deleteGalleryCopy(item: VaultItem) {
        if (item.origin.taskId == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return
        runCatching {
            val videos = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
            val copies = app.contentResolver.query(
                videos, arrayOf(MediaStore.MediaColumns._ID),
                "${MediaStore.MediaColumns.SIZE} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} = ? AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ?",
                arrayOf(item.sizeBytes.toString(), "${Environment.DIRECTORY_MOVIES}/YoutubeRust/", app.packageName), null
            )?.use { rows -> buildList { while (rows.moveToNext()) add(Uri.withAppendedPath(videos, rows.getString(0))) } }.orEmpty()
            copies.filter { copy -> app.contentResolver.openInputStream(copy)?.let { store.matches(item, it) } == true }
                .forEach { app.contentResolver.delete(it, null, null) }
        }.onFailure { android.util.Log.w("FerroVault", "The gallery copy stays", it) }
    }

    // --- Moving out ---

    /** Everything at once goes into one folder, so that it can go back in one step; single videos go back to where they were. */
    fun moveOut(chosen: List<VaultItem>) {
        if (chosen.isEmpty() || _access.value != VaultAccess.OPEN) return
        scope.launch {
            working.withLock {
                if (!store.hasRoomFor(chosen.maxOf { it.sizeBytes })) {
                    _notice.value = VaultNotice.NoSpace
                    return@withLock
                }
                if (owns(engine.state.value.filePath)) engine.closePlayer()
                val together = chosen.size > 1 && chosen.size == _items.value.size
                var fallback = 0
                val out = chosen.mapIndexedNotNull { index, item ->
                    copying(index, chosen.size, item.sizeBytes, movingIn = false) { report ->
                        val (location, isFallback) = putBack(item, together, report)
                        val returned = store.mark(item, VaultState.RETURNED, location)
                        if (!returnedMatches(returned)) {
                            store.mark(item, VaultState.HELD)
                            throw IOException("The returned video does not match")
                        }
                        // Before its description goes: if the app is stopped now, the video must not stay hidden outside the Vault
                        val task = listOfNotNull(item.origin.taskId)
                        hidden.remove(task)
                        if (together) takenOut.add(task)
                        store.remove(returned)
                        if (isFallback) fallback++
                        returned
                    }
                }
                _progress.value = null
                val albums = repository.allVideoAlbums.first().map { it.id }.toSet()
                out.forEach { item ->
                    item.origin.albumIds.filter { it in albums }.forEach { repository.setVideoAlbumMembership(it, item.returnedTo!!, true) }
                }
                _items.value = withContext(Dispatchers.IO) { listed() }
                _notice.value = VaultNotice.MovedOut(out.size, chosen.size - out.size, fallback, if (together) out.count { it.origin.taskId == null } else 0)
            }
            onLibraryChanged()
        }
    }

    /** Returns where the video went, and whether its old folder refused it. */
    private fun putBack(item: VaultItem, together: Boolean, report: (Long) -> Unit): Pair<String, Boolean> {
        val origin = item.origin
        if (origin.taskId != null) {
            val target = File(origin.path).apply { parentFile?.mkdirs() }
            target.outputStream().use { store.copyOut(item, it, report); it.fd.sync() }
            return origin.location to false
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val movies = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "YoutubeRust/${File(origin.name).name}")
            val old = File(origin.path)
            val target = when {
                together -> freeName(File(Environment.getExternalStorageDirectory(), VaultPaths.TAKEN_OUT), File(origin.name).name)
                old.parentFile?.canWrite() == true && !old.exists() -> old
                else -> movies.apply { parentFile?.mkdirs() }
            }
            target.outputStream().use { store.copyOut(item, it, report) }
            return Uri.fromFile(target).toString() to (!together && target != old)
        }
        val old = if (together) VaultPaths.TAKEN_OUT else VaultPaths.relativeFolder(origin.path)
        val video = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val any = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        // Android lets apps add videos to Download only through the general collection
        val places = listOfNotNull(old?.let { video to it }, old?.let { any to it }, video to VaultPaths.FALLBACK)
        var failure: Throwable? = null
        for ((collection, folder) in places) {
            val uri = runCatching {
                app.contentResolver.insert(
                    collection,
                    ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, origin.name)
                        put(MediaStore.MediaColumns.MIME_TYPE, origin.mimeType)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, folder)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                )
            }.onFailure { failure = it }.getOrNull() ?: continue
            try {
                app.contentResolver.openFileDescriptor(uri, "w")!!.use { pfd ->
                    java.io.FileOutputStream(pfd.fileDescriptor).use { store.copyOut(item, it, report); it.fd.sync() }
                }
                app.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                val id = uri.lastPathSegment!!
                return Uri.withAppendedPath(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, id).toString() to (folder != old)
            } catch (e: Throwable) {
                runCatching { app.contentResolver.delete(uri, null, null) }
                throw e
            }
        }
        throw IOException("No folder accepted the video", failure)
    }

    private fun freeName(folder: File, name: String): File {
        folder.mkdirs()
        val dot = name.lastIndexOf('.').takeIf { it > 0 } ?: name.length
        return generateSequence(0) { it + 1 }
            .map { n -> File(folder, if (n == 0) name else "${name.substring(0, dot)} ($n)${name.substring(dot)}") }
            .first { !it.exists() }
    }

    // --- Shared ---

    private suspend fun <T : Any> copying(index: Int, total: Int, size: Long, movingIn: Boolean, work: (report: (Long) -> Unit) -> T): T? =
        withContext(Dispatchers.IO) {
            var shown = -1
            _progress.value = VaultProgress(index, total, 0f, movingIn)
            runCatching {
                work { bytes ->
                    val percent = if (size > 0L) (bytes * 100 / size).toInt().coerceAtMost(100) else 0
                    if (percent != shown) {
                        shown = percent
                        _progress.value = VaultProgress(index, total, percent / 100f, movingIn)
                    }
                }
            }.onFailure { android.util.Log.w("FerroVault", "Move failed", it) }.getOrNull()
        }

    private fun listed() = store.items().filter { it.state != VaultState.COPIED }.sortedBy { it.origin.title.lowercase() }
        .also { items -> hidden.add(items.mapNotNull { it.origin.taskId }) }

    private fun openOriginal(origin: VaultOrigin) =
        if (origin.taskId != null) FileInputStream(origin.path) else app.contentResolver.openInputStream(Uri.parse(origin.location))

    private fun originalExists(origin: VaultOrigin): Boolean =
        runCatching { openOriginal(origin)?.close() ?: error("gone") }.isSuccess

    private fun originalMatches(item: VaultItem): Boolean =
        runCatching { openOriginal(item.origin) }.getOrNull()?.let { store.matches(item, it) } ?: false

    private fun returnedMatches(item: VaultItem): Boolean = runCatching {
        if (item.origin.taskId != null) FileInputStream(item.origin.path) else app.contentResolver.openInputStream(Uri.parse(item.returnedTo!!))
    }.getOrNull()?.let { store.matches(item, it) } ?: false
}
