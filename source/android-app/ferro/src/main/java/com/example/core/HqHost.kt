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

/** Everything the web side of the app and this module know about each other. */
object HqHost {
    /** Set by the app before any screen of this module opens. */
    interface App {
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
        /** The page as it was left, with one sheet of the app's own menu open on it: "history", "home" for the settings. */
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
