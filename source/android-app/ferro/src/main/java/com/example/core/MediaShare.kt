package com.example.core

import android.content.ClipData
import android.content.ComponentName
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.example.HqActivity
import java.io.File

sealed interface ShareTarget {
    /** The page the stream came from, never the short-lived extracted address. */
    data class Link(val url: String) : ShareTarget

    /** A path or `content://` address of a file on this device. */
    data class LocalFile(val location: String) : ShareTarget
}

object SharePolicy {
    /** A downloaded file also remembers its source link, so the stream flag decides, not the link. */
    fun targetFor(isStream: Boolean, sourceUrl: String, filePath: String): ShareTarget? = when {
        isStream -> sourceUrl.trim().takeIf { it.startsWith("http", ignoreCase = true) }?.let(ShareTarget::Link)
        filePath.isNotBlank() -> ShareTarget.LocalFile(filePath)
        else -> null
    }
}

object MediaShare {
    /** Opens Android's share sheet. Returns false when the item cannot be shared. */
    fun share(context: Context, target: ShareTarget?, title: String, fallbackMime: String = "video/*"): Boolean {
        val send = when (target) {
            null -> return false
            is ShareTarget.Link -> Intent(Intent.ACTION_SEND)
                .setType("text/plain")
                .putExtra(Intent.EXTRA_TEXT, target.url)
                .putExtra(Intent.EXTRA_SUBJECT, title)
            is ShareTarget.LocalFile -> {
                val uri = runCatching { uriFor(context, target.location) }.getOrNull() ?: return false
                Intent(Intent.ACTION_SEND)
                    .setType(context.contentResolver.getType(uri) ?: fallbackMime)
                    .putExtra(Intent.EXTRA_STREAM, uri)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    .apply { clipData = ClipData.newRawUri(title, uri) }
            }
        }
        val chooser = Intent.createChooser(send, null).putExtra(
            Intent.EXTRA_EXCLUDE_COMPONENTS,
            arrayOf(ComponentName(context, HqActivity::class.java))
        )
        return runCatching { context.startActivity(chooser) }.isSuccess
    }

    fun uriFor(context: Context, location: String): Uri? {
        if (location.startsWith("content://")) return Uri.parse(location)
        val file = File(location.removePrefix("file://"))
        if (!file.exists()) return null
        // Our own files go through the provider; files in shared storage are known to Android's media library
        return runCatching { FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file) }.getOrNull()
            ?: mediaStoreUri(context, file)
    }

    @Suppress("DEPRECATION")
    private fun mediaStoreUri(context: Context, file: File): Uri? {
        val files = MediaStore.Files.getContentUri("external")
        return context.contentResolver.query(
            files, arrayOf(MediaStore.MediaColumns._ID), "${MediaStore.MediaColumns.DATA} = ?", arrayOf(file.absolutePath), null
        )?.use { if (it.moveToFirst()) ContentUris.withAppendedId(files, it.getLong(0)) else null }
    }
}
