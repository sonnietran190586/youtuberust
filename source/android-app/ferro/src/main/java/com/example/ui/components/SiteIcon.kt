package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.core.LibraryItem
import java.net.URI

/** Free services that know the logo of any site. They are asked by the site's address only, never by the video's. */
object SiteIcons {
    private val NAMED = mapOf(
        LibraryItem.YOUTUBE to "youtube.com", "Facebook" to "facebook.com", "Instagram" to "instagram.com",
        "Threads" to "threads.com", "TikTok" to "tiktok.com"
    )

    fun hostOf(item: LibraryItem): String = NAMED[item.site]
        ?: runCatching { URI(item.url).host }.getOrNull()?.lowercase()?.removePrefix("www.")?.removePrefix("m.")
        ?: item.site

    fun sources(host: String) = listOf(
        "https://www.google.com/s2/favicons?domain=$host&sz=64",
        "https://icons.duckduckgo.com/ip3/$host.ico"
    )
}

/** The logo of the site a video is from; its first letter where no service knows one. */
@Composable
fun SiteIcon(item: LibraryItem, modifier: Modifier = Modifier) {
    val host = SiteIcons.hostOf(item)
    val sources = remember(host) { SiteIcons.sources(host) }
    var at by remember(host) { mutableIntStateOf(0) }
    if (at < sources.size) {
        AsyncImage(sources[at], item.site, modifier.clip(RoundedCornerShape(5.dp)), onError = { at++ })
    } else {
        Box(modifier.clip(CircleShape).background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
            Text(item.site.take(1).uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurface)
        }
    }
}
