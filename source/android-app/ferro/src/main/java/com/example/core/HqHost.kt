package com.example.core

import com.example.data.model.StreamSourceClassifier
import com.example.data.model.StreamSource
import android.content.Context
import android.content.Intent
import com.example.HqActivity
import kotlinx.coroutines.flow.MutableStateFlow

/** A video as the YouTube page shows it, on its way to the player. */
data class WebVideo(
    val url: String,
    val title: String = "",
    val author: String = "",
    val description: String = "",
    val thumbnailUrl: String = "",
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1f,
    val rotate: Int = 0,
    /** A [com.example.data.model.VideoEffect] by name; empty leaves the player's own. */
    val effect: String = "",
    val ambilight: Boolean? = null,
    val cropBlackBars: Boolean? = null
)

/** Where the player left a video, for the page it came from. */
data class PlayerReturn(val url: String, val positionMs: Long, val speed: Float, val rotate: Int, val effect: String, val ambilight: Boolean, val cropBlackBars: Boolean, val resume: Boolean)

/** One item for the app's own history and saved list. */
data class WatchedItem(
    val url: String,
    val title: String,
    val author: String,
    val thumbnailUrl: String,
    val positionMs: Long,
    val durationMs: Long,
    val speed: Float,
    val rotate: Int
)

/** A video of the app's history or saved list. */
data class LibraryItem(
    val id: String,
    val url: String,
    val title: String,
    val author: String = "",
    val thumbnailUrl: String = "",
    /** "Facebook", or the site's address when it has no name here. */
    val site: String = YOUTUBE,
    /** When it was last watched, or saved. */
    val atMs: Long = 0L,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1f,
    val rotate: Int = 0
) {
    val isYouTube get() = site == YOUTUBE

    companion object { const val YOUTUBE = "YouTube" }
}

/** The app's history, saved videos and the user's lists of them. Everything here may touch the disk. */
interface VideoLibrary {
    fun watched(): List<LibraryItem>
    fun saved(): List<LibraryItem>
    fun listNames(): List<String>
    /** The list each saved video is in, by the video's id. */
    fun listOfEach(): Map<String, String>
    fun removeWatched(id: String)
    fun clearWatched()
    /** Saves it when it is not yet, and puts it in [list]: a new one, or none when empty. */
    fun save(item: LibraryItem, list: String)
    fun unsave(id: String)
    /** What the user calls a video outlasts what its page says. */
    fun edit(url: String, title: String, author: String, thumbnailUrl: String)
    fun createList(name: String)
    fun renameList(from: String, to: String): String
    fun deleteList(name: String)
}

/** Everything the web side of the app and this module know about each other. */
object HqHost {
    /** Set by the app before any screen of this module opens. */
    interface App {
        val library: VideoLibrary
        /** Before something plays here that the web page did not send. */
        fun pauseWebVideo()
        fun youTubeCookies(): Map<String, String>
        fun onWatched(item: WatchedItem)
        /** [list] is one of the user's own lists or a new one, empty for none; null leaves it as it is. */
        fun onSaved(item: WatchedItem, saved: Boolean, list: String? = null)
        fun savedLists(): List<String>
        fun savedListOf(url: String): String
        /** Where the app's own history left this link, whichever player it was. */
        fun lastPositionMs(url: String): Long?
        /** The page as it was left, or the watch page of [url]. False when [url] is not a video this app has a page for. */
        fun openWebPage(context: Context, url: String? = null): Boolean
        /** The page as it was left, with one sheet of the app's own menu open on it: "home" for the settings. */
        fun openWebSheet(context: Context, sheet: String)
    }

    @Volatile var app: App? = null

    /** The language chosen in the app's own settings; this module has none of its own. */
    val english = MutableStateFlow(false)

    /** Handed over in memory: a page's description may be too long for an intent. */
    @Volatile internal var video: WebVideo? = null
    @Volatile internal var sheet: QuickAddSheetState? = null

    internal var screen: HqActivity? = null

    /** Two players at once spoil each other's picture and sound. */
    fun webPageInFront() { screen?.onWebPageInFront() }

    @Volatile private var returned: PlayerReturn? = null

    internal fun leave(back: PlayerReturn) { returned = back }

    fun takeReturn(): PlayerReturn? = returned.also { returned = null }

    fun play(context: Context, video: WebVideo) {
        this.video = video
        returned = null
        open(context, HqActivity.ACTION_PLAY, video.url)
    }

    /** [page] is "history" or "saved". */
    fun openLibrary(context: Context, page: String) = open(context, HqActivity.ACTION_LIBRARY, page)

    /** Counts the changes to the history and the saved videos, for a page that shows them. */
    val libraryChanges = MutableStateFlow(0)

    /** With [video], the sheet to download it opens over the page. */
    fun openDownloads(context: Context, video: WebVideo?) {
        this.video = video
        open(context, HqActivity.ACTION_DOWNLOADS, video?.url)
    }

    fun isYouTube(url: String) = StreamSourceClassifier.classify(url) == StreamSource.YOUTUBE

    fun openSettings(context: Context) = open(context, HqActivity.ACTION_SETTINGS, null)

    internal fun playFromSheet(context: Context, form: QuickAddSheetState) {
        sheet = form
        open(context, HqActivity.ACTION_PLAY_SHEET, form.urlInput)
    }

    private fun open(context: Context, action: String, url: String?) {
        context.startActivity(
            Intent(context, HqActivity::class.java).setAction(action).putExtra(HqActivity.EXTRA_URL, url).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }
}
