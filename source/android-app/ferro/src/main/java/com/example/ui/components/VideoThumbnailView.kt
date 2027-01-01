package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.core.DeviceMediaItem
import com.example.data.model.CutRangeValidator
import com.example.ui.theme.FerroRadius
import com.example.ui.theme.FerroSpace
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal object VideoThumbnailCache {
    private val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
    private val cacheSizeKb = (maxMemoryKb / 16).coerceIn(4 * 1024, 24 * 1024)
    private val bitmapCache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val missingCache = LruCache<String, Boolean>(512)

    fun get(key: String): Bitmap? = bitmapCache.get(key)?.takeUnless { it.isRecycled }

    fun put(key: String, bitmap: Bitmap) {
        if (!bitmap.isRecycled) {
            missingCache.remove(key)
            bitmapCache.put(key, bitmap)
        }
    }

    fun isMissing(key: String): Boolean = missingCache.get(key) == true

    fun markMissing(key: String) {
        missingCache.put(key, true)
    }

    fun clearMissing() {
        missingCache.evictAll()
    }
}

private suspend fun loadVideoThumbnail(
    context: Context,
    item: DeviceMediaItem
): Bitmap? {
    val cacheKey = item.mediaKey
    VideoThumbnailCache.get(cacheKey)?.let { return it }
    if (VideoThumbnailCache.isMissing(cacheKey)) return null

    return withContext(Dispatchers.IO) {
        val loaded = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                context.contentResolver.loadThumbnail(
                    item.contentUri,
                    Size(240, 160),
                    null
                )
            }.getOrNull()
        } else {
            null
        } ?: runCatching {
            @Suppress("DEPRECATION")
            MediaStore.Video.Thumbnails.getThumbnail(
                context.contentResolver,
                item.id,
                MediaStore.Video.Thumbnails.MINI_KIND,
                null
            )
        }.getOrNull() ?: runCatching {
            val retriever = MediaMetadataRetriever()
            try {
                retriever.setDataSource(context, item.contentUri)
                val frameTimeUs = if (item.durationMs > 2_000L) 1_000_000L else 0L
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                    retriever.getScaledFrameAtTime(
                        frameTimeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC,
                        240,
                        160
                    )
                } else {
                    retriever.getFrameAtTime(
                        frameTimeUs,
                        MediaMetadataRetriever.OPTION_CLOSEST_SYNC
                    )
                }
            } finally {
                runCatching { retriever.release() }
            }
        }.getOrNull()

        if (loaded != null && !loaded.isRecycled) {
            VideoThumbnailCache.put(cacheKey, loaded)
            loaded
        } else {
            VideoThumbnailCache.markMissing(cacheKey)
            null
        }
    }
}

@Composable
internal fun rememberVideoThumbnail(item: DeviceMediaItem): Bitmap? {
    val context = LocalContext.current
    var bitmap by remember(item.mediaKey) { mutableStateOf(VideoThumbnailCache.get(item.mediaKey)) }
    LaunchedEffect(item.mediaKey) {
        if (bitmap == null) bitmap = loadVideoThumbnail(context, item)
    }
    return bitmap
}

@Composable
internal fun VideoThumbnailView(
    item: DeviceMediaItem,
    modifier: Modifier = Modifier
) {
    val bitmap = rememberVideoThumbnail(item)

    val shape = RoundedCornerShape(12.dp)
    Box(
        modifier = modifier
            .size(width = 86.dp, height = 56.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)),
        contentAlignment = Alignment.Center
    ) {
        val currentBitmap = bitmap
        if (currentBitmap != null && !currentBitmap.isRecycled) {
            if (currentBitmap.height > currentBitmap.width) {
                Image(
                    bitmap = currentBitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(18.dp)
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.25f))
                )
                Image(
                    bitmap = currentBitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxHeight()
                        .align(Alignment.Center)
                )
            } else {
                Image(
                    bitmap = currentBitmap.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            if (item.durationMs > 0L) {
                Surface(
                    shape = FerroRadius.SmShape,
                    color = Color.Black.copy(alpha = 0.70f),
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(FerroSpace.Xs)
                ) {
                    Text(
                        text = CutRangeValidator.formatTimestamp(item.durationMs),
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = FerroSpace.Xs, vertical = 2.dp)
                    )
                }
            }
        } else {
            Icon(
                imageVector = Icons.Rounded.Videocam,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f),
                modifier = Modifier.size(22.dp)
            )
        }
    }
}
