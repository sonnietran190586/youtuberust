package com.youtuberust.android

import android.content.Context
import com.example.core.LibraryItem
import org.json.JSONObject

/** What the user calls a video. Kept apart from the history: watching it again writes the page's own title there. */
class EditedInfo(context: Context) {
    private val prefs = context.getSharedPreferences("edited_info", Context.MODE_PRIVATE)

    fun put(id: String, title: String, author: String, thumbnailUrl: String) =
        prefs.edit().putString(id, JSONObject().put("title", title).put("author", author).put("thumb", thumbnailUrl).toString()).apply()

    fun over(item: LibraryItem): LibraryItem {
        val edited = prefs.getString(item.id, null)?.let { runCatching { JSONObject(it) }.getOrNull() } ?: return item
        return item.copy(
            title = edited.optString("title").ifBlank { item.title },
            author = edited.optString("author"),
            thumbnailUrl = edited.optString("thumb").ifBlank { item.thumbnailUrl }
        )
    }

    /** Forgets every video that is neither in the history nor saved any more. */
    fun keepOnly(ids: Set<String>) {
        val edit = prefs.edit()
        prefs.all.keys.filter { it !in ids }.forEach(edit::remove)
        edit.apply()
    }
}
