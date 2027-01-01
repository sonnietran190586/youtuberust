package com.example.core.music

import com.example.core.YtDlpJsonCodec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** Looks a cover up in the public iTunes catalogue. Only called after the owner agreed to it. */
class OnlineCoverSearch(private val client: OkHttpClient = defaultClient) {

    /** Null when nothing matches. Throws [IOException] when the network fails, so it can be retried later. */
    suspend fun findArtworkUrl(song: Song): String? = withContext(Dispatchers.IO) {
        val url = "https://itunes.apple.com/search".toHttpUrl().newBuilder()
            .addQueryParameter("media", "music")
            .addQueryParameter("entity", "song")
            .addQueryParameter("limit", "15")
            .addQueryParameter("term", "${song.title} ${song.artist}")
            .build()
        parse(get(url.toString()).decodeToString(), song)
    }

    suspend fun download(url: String, target: File) = withContext(Dispatchers.IO) {
        val part = File(target.path + ".part")
        part.writeBytes(get(url))
        if (!part.renameTo(target)) throw IOException("rename failed")
    }

    private fun get(url: String): ByteArray =
        client.newCall(Request.Builder().url(url).build()).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val source = response.body?.source() ?: throw IOException("empty")
            if (source.request(MAX_BYTES + 1)) throw IOException("too large")
            source.readByteArray()
        }

    companion object {
        private const val MAX_BYTES = 10L * 1024 * 1024

        private val defaultClient by lazy {
            OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build()
        }

        fun parse(json: String, song: Song): String? {
            val results = YtDlpJsonCodec.parseJsonObject(json)?.get("results") as? List<*> ?: return null
            return results.filterIsInstance<Map<*, *>>().firstOrNull {
                CoverMatchPolicy.matches(song.title, song.artist, it["trackName"] as? String ?: "", it["artistName"] as? String ?: "")
            }?.let { it["artworkUrl100"] as? String }?.replace("100x100bb", "600x600bb")
        }
    }
}
