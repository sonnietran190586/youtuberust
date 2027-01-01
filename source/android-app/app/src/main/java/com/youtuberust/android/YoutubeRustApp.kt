package com.youtuberust.android

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.net.Uri
import android.webkit.CookieManager
import com.example.core.HqHost
import com.example.core.ProblemLog
import com.example.core.StreamLog
import com.example.core.SiteCookies
import com.example.core.WatchedItem
import kotlinx.coroutines.flow.update
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.Executors

/** Joins the player module to this app's own history, saved list and YouTube session, also when a shared link starts the app. */
class YoutubeRustApp : Application() {
    val savedLists by lazy { SavedLists(this) }
    private val storeExecutor = Executors.newSingleThreadExecutor()

    override fun onCreate() {
        super.onCreate()
        syncLanguage()
        StreamLog.init(this)
        ProblemLog.init(this)
        HqHost.app = object : HqHost.App {
            override val library = AppLibrary(savedLists, EditedInfo(this@YoutubeRustApp)) { startStore() }

            override fun pauseWebVideo() = MainActivity.pauseForHqPlayer()

            override fun youTubeCookies(): Map<String, String> =
                runCatching { SiteCookies.parse(CookieManager.getInstance().getCookie("https://www.youtube.com/")) }.getOrDefault(emptyMap())

            override fun onWatched(item: WatchedItem) = store {
                RustBridge.nativeSaveVideoState(itemId(item.url), item.toJson())
                // Swiped away, the app gets no last word: what is only in memory would be lost
                RustBridge.nativeFlushVideoState()
            }

            override fun onSaved(item: WatchedItem, saved: Boolean, list: String?) = store {
                val id = itemId(item.url)
                if (saved) RustBridge.nativeSaveVideoBookmark(id, item.toJson()) else RustBridge.nativeRemoveVideoBookmark(id)
                if (!saved) savedLists.put(id, "") else if (list != null) savedLists.put(id, list)
            }

            override fun savedLists(): List<String> = savedLists.names()

            override fun savedListOf(url: String): String = savedLists.listOf(itemId(url))

            override fun lastPositionMs(url: String): Long? = runCatching {
                startStore()
                val state = JSONObject(RustBridge.nativeLoadVideoState(itemId(url)))
                val position = state.optDouble("positionSec", 0.0)
                val duration = state.optDouble("durationSec", 0.0)
                if (duration > 0 && position > duration - NEAR_END_SEC) 0L else (position * 1000).toLong()
            }.getOrNull()

            override fun openWebPage(context: Context, url: String?): Boolean {
                val intent = Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                if (url != null) {
                    val id = youTubeId(url) ?: return false
                    intent.setAction(Intent.ACTION_VIEW).setData(Uri.parse("https://m.youtube.com/watch?v=$id"))
                        .putExtra(MainActivity.EXTRA_KEEP_OPEN_PAGE, true)
                }
                context.startActivity(intent)
                return true
            }

            override fun openWebSheet(context: Context, sheet: String) {
                context.startActivity(
                    Intent(context, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        .putExtra(MainActivity.EXTRA_SHEET, sheet)
                )
            }
        }
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        syncLanguage()
    }

    /** Also after the phone's language or the app's setting changed. */
    fun syncLanguage() {
        HqHost.english.value = !AppLang.isVi(this)
    }

    private fun startStore() = RustBridge.nativeInit(File(filesDir, "filters").apply { mkdirs() }.absolutePath)

    private fun store(write: () -> Unit) {
        storeExecutor.execute {
            runCatching {
                startStore()
                write()
                HqHost.libraryChanges.update { it + 1 }
            }
        }
    }

    private fun WatchedItem.toJson(): String {
        val id = youTubeId(url)
        return JSONObject()
            .put("positionSec", positionMs / 1000.0)
            .put("rotationDeg", rotate)
            .put("playbackRate", speed.toDouble())
            .put("durationSec", durationMs / 1000.0)
            .put("paused", false)
            .put("title", title)
            .put("author", author)
            .put("url", if (id != null) "https://m.youtube.com/watch?v=$id" else url)
            .put("thumbUrl", thumbnailUrl.ifBlank { id?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }.orEmpty() })
            .put("site", if (id != null) "" else siteLabel(url))
            .toString()
    }

    companion object {
        private const val NEAR_END_SEC = 3.0
        private val YOUTUBE_ID = Regex("[A-Za-z0-9_-]{11}")

        /** YouTube keeps the id the web page uses, so both players share one entry. The store takes no key as long as a link. */
        fun itemId(url: String): String = youTubeId(url) ?: ("web-" + MessageDigest.getInstance("SHA-256")
            .digest(url.toByteArray()).take(16).joinToString("") { "%02x".format(it) })

        fun youTubeId(url: String): String? {
            val uri = runCatching { Uri.parse(url) }.getOrNull() ?: return null
            val host = uri.host?.lowercase() ?: return null
            val id = when {
                host == "youtu.be" -> uri.pathSegments.firstOrNull()
                host != "youtube.com" && !host.endsWith(".youtube.com") -> null
                uri.path == "/watch" -> uri.getQueryParameter("v")
                uri.pathSegments.firstOrNull() in setOf("shorts", "live", "embed") -> uri.pathSegments.getOrNull(1)
                else -> null
            }
            return id?.takeIf(YOUTUBE_ID::matches)
        }

        private fun siteLabel(url: String): String {
            val host = Uri.parse(url).host.orEmpty().lowercase().removePrefix("www.").removePrefix("m.")
            return when {
                host == "fb.watch" || host.endsWith("facebook.com") -> "Facebook"
                host.endsWith("instagram.com") -> "Instagram"
                host.endsWith("threads.com") || host.endsWith("threads.net") -> "Threads"
                host.endsWith("tiktok.com") -> "TikTok"
                else -> host
            }
        }
    }
}
