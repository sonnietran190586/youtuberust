package com.youtuberust.android

import com.example.core.LibraryItem
import com.example.core.VideoLibrary
import org.json.JSONArray
import org.json.JSONObject

/** The history and saved videos of the Rust store, with the user's lists and own titles laid over them. */
class AppLibrary(private val lists: SavedLists, private val edited: EditedInfo, private val start: () -> Unit) : VideoLibrary {
    override fun watched() = read("updatedAt") { RustBridge.nativeListVideoHistory() }

    override fun saved() = read("savedAt") { RustBridge.nativeListSavedVideos() }

    override fun listNames() = lists.names()

    override fun listOfEach() = lists.ofEach()

    override fun removeWatched(id: String) {
        start()
        RustBridge.nativeRemoveVideoHistory(id)
        forgetEdits()
    }

    override fun clearWatched() {
        start()
        RustBridge.nativeClearVideoHistory()
        forgetEdits()
    }

    override fun save(item: LibraryItem, list: String) {
        start()
        if (!RustBridge.nativeIsVideoSaved(item.id)) RustBridge.nativeSaveVideoBookmark(item.id, toJson(item))
        lists.put(item.id, list)
    }

    override fun unsave(id: String) {
        start()
        lists.put(id, "")
        RustBridge.nativeRemoveVideoBookmark(id)
        forgetEdits()
    }

    override fun edit(url: String, title: String, author: String, thumbnailUrl: String) =
        edited.put(YoutubeRustApp.itemId(url), title, author, thumbnailUrl)

    override fun createList(name: String) { lists.create(name) }

    override fun renameList(from: String, to: String) = lists.rename(from, to)

    override fun deleteList(name: String) = lists.delete(name)

    private fun forgetEdits() = edited.keepOnly((watched() + saved()).map { it.id }.toSet())

    private fun read(timeKey: String, json: () -> String): List<LibraryItem> {
        start()
        return parse(json(), timeKey).map(edited::over)
    }

    companion object {
        fun parse(json: String, timeKey: String): List<LibraryItem> {
            val array = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
            return (0 until array.length()).mapNotNull { i ->
                val o = array.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("videoId").ifBlank { return@mapNotNull null }
                val site = o.optString("site").ifBlank { LibraryItem.YOUTUBE }
                val onYouTube = site == LibraryItem.YOUTUBE
                LibraryItem(
                    id = id,
                    url = o.optString("url").ifBlank { if (onYouTube) "https://m.youtube.com/watch?v=$id" else return@mapNotNull null },
                    title = o.optString("title").ifBlank { id },
                    author = o.optString("author"),
                    thumbnailUrl = o.optString("thumbUrl").takeIf { it.startsWith("https://") }
                        ?: if (onYouTube) "https://i.ytimg.com/vi/$id/hqdefault.jpg" else "",
                    site = site,
                    atMs = o.optLong(timeKey) * 1000,
                    positionMs = (o.optDouble("positionSec", 0.0) * 1000).toLong(),
                    durationMs = (o.optDouble("durationSec", 0.0) * 1000).toLong(),
                    speed = o.optDouble("playbackRate", 1.0).toFloat(),
                    rotate = o.optInt("rotationDeg")
                )
            }
        }

        private fun toJson(item: LibraryItem) = JSONObject()
            .put("title", item.title)
            .put("author", item.author)
            .put("url", item.url)
            .put("thumbUrl", item.thumbnailUrl)
            .put("durationSec", item.durationMs / 1000.0)
            .put("site", if (item.isYouTube) "" else item.site)
            .toString()
    }
}
