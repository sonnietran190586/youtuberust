package com.example.core.music

import android.app.Application
import android.content.ContentValues
import android.content.IntentSender
import android.media.MediaMetadataRetriever
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import com.example.core.RustNativeBridge
import com.example.data.model.FormatUtils
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.util.UUID
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.annotation.RequiresApi

/** What the owner can change. [fileName] is without the extension, which always stays. */
data class SongDetails(val title: String, val artist: String, val album: String, val fileName: String) {
    fun sameTagsAs(other: SongDetails) =
        title.trim() == other.title.trim() && artist.trim() == other.artist.trim() && album.trim() == other.album.trim()
}

enum class SongEditProblem { UNSUPPORTED, NAME_TAKEN, FAILED }

class SongEditException(val problem: SongEditProblem) : IOException(problem.name)

/**
 * Changes tags and names of audio files. The new file is made from a copy and checked before it
 * replaces the old one, so a failure leaves the song as it was.
 */
class SongEditor(
    private val app: Application,
    private val writeTags: (File, SongDetails) -> Boolean = { file, d ->
        RustNativeBridge.isRustLoaded && RustNativeBridge.nativeWriteAudioTags(file.path, d.title, d.artist, d.album)
    }
) {
    private fun isOnDevice(song: Song) = song.key.startsWith("content://")
    private fun fileOf(song: Song) = File(if (isOnDevice(song)) song.filePath else song.key)

    suspend fun read(song: Song): SongDetails = withContext(Dispatchers.IO) {
        val album = runCatching {
            useRetriever { r ->
                if (isOnDevice(song)) r.setDataSource(app, Uri.parse(song.key)) else r.setDataSource(song.key)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
            }
        }.getOrNull().orEmpty()
        SongDetails(song.title, song.artist, album, fileOf(song).nameWithoutExtension)
    }

    /** Android asks the owner before an app may change a file that another app made. Null if it need not. */
    fun permissionRequest(song: Song): IntentSender? =
        if (isOnDevice(song) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            MediaStore.createWriteRequest(app.contentResolver, listOf(Uri.parse(song.key))).intentSender
        } else null

    /** Whether Android would ask at every change, and the owner can switch that off. */
    fun asksEveryTime(song: Song): Boolean =
        isOnDevice(song) && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !(
            MediaStore.canManageMedia(app) &&
                app.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED
            )

    /** Android's own page with the switch for [asksEveryTime]. */
    @RequiresApi(Build.VERSION_CODES.S)
    fun stopAskingPage(): Intent = Intent(Settings.ACTION_REQUEST_MANAGE_MEDIA, Uri.parse("package:${app.packageName}"))

    /** Returns the file's new path. Throws [SongEditException] and leaves the file alone if it cannot be done. */
    suspend fun apply(song: Song, old: SongDetails, new: SongDetails): String = withContext(Dispatchers.IO) {
        val file = fileOf(song)
        val target = if (new.fileName.trim() == old.fileName) file else {
            File(file.parentFile, FormatUtils.sanitizeFileName(new.fileName, file.extension))
        }
        // A different case of the same name is the same file to Android's storage
        if (target != file && target.exists() && !target.path.equals(file.path, ignoreCase = true)) {
            throw SongEditException(SongEditProblem.NAME_TAKEN)
        }
        val folder = File(app.cacheDir, "song-edit/${UUID.randomUUID()}").apply { mkdirs() }
        try {
            val edited = if (new.sameTagsAs(old)) null else editedCopy(song, file, folder, new)
            if (isOnDevice(song)) replaceOnDevice(Uri.parse(song.key), folder, edited, target.name.takeIf { target != file })
            else replaceOwn(file, target, edited)
            scan(listOf(file.path, target.path).distinct())
            target.path
        } catch (e: CancellationException) {
            throw e
        } catch (e: SongEditException) {
            throw e
        } catch (_: Exception) {
            throw SongEditException(SongEditProblem.FAILED)
        } finally {
            folder.deleteRecursively()
        }
    }

    private fun editedCopy(song: Song, file: File, folder: File, details: SongDetails): File {
        val original = File(folder, "before.${file.extension}")
        val source = if (isOnDevice(song)) app.contentResolver.openInputStream(Uri.parse(song.key))!! else file.inputStream()
        source.use { input -> original.outputStream().use(input::copyTo) }
        val edited = original.copyTo(File(folder, "after.${file.extension}"))
        if (!writeTags(edited, details) || !isSameLength(original, edited)) throw SongEditException(SongEditProblem.UNSUPPORTED)
        return edited
    }

    private fun isSameLength(a: File, b: File): Boolean {
        fun length(file: File) = runCatching {
            useRetriever { r ->
                r.setDataSource(file.path)
                r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
            }
        }.getOrNull()
        val before = length(a) ?: return b.length() > 0 // Unreadable already before the change
        return length(b)?.let { abs(it - before) <= 200L } == true
    }

    private fun replaceOwn(file: File, target: File, edited: File?) {
        if (edited == null) {
            if (!file.renameTo(target)) throw IOException("rename")
            return
        }
        val part = File(file.parentFile, ".${UUID.randomUUID()}.part")
        try {
            edited.copyTo(part)
            if (part.length() != edited.length() || !part.renameTo(target)) throw IOException("replace")
            if (target != file && !target.path.equals(file.path, ignoreCase = true)) file.delete()
        } finally {
            part.delete()
        }
    }

    private fun replaceOnDevice(uri: Uri, folder: File, edited: File?, newName: String?) {
        if (edited != null) {
            try {
                overwrite(uri, edited)
            } catch (e: Exception) {
                // Half a song may have been written: put the old one back
                runCatching { overwrite(uri, File(folder, "before.${edited.extension}")) }
                throw e
            }
        }
        if (newName != null) {
            val changed = app.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, newName) }, null, null)
            if (changed != 1) throw IOException("rename")
        }
    }

    private fun overwrite(uri: Uri, from: File) {
        app.contentResolver.openFileDescriptor(uri, "rwt")!!.use { descriptor ->
            FileOutputStream(descriptor.fileDescriptor).use { out ->
                from.inputStream().use { it.copyTo(out) }
                out.flush()
                descriptor.fileDescriptor.sync()
            }
        }
    }

    /** Waits until Android's media list shows the change. */
    private suspend fun scan(paths: List<String>) {
        withTimeoutOrNull(5_000L) {
            suspendCancellableCoroutine { done ->
                var left = paths.size
                MediaScannerConnection.scanFile(app, paths.toTypedArray(), null) { _, _ ->
                    if (synchronized(paths) { --left } == 0 && done.isActive) done.resumeWith(Result.success(Unit))
                }
            }
        }
    }

    private fun <T> useRetriever(block: (MediaMetadataRetriever) -> T): T {
        val retriever = MediaMetadataRetriever()
        return try { block(retriever) } finally { retriever.release() }
    }
}
