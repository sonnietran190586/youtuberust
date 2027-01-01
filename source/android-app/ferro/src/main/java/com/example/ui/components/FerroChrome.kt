package com.example.ui.components

import com.example.ui.i18n.LocalPageStrings
import com.example.data.model.FormatUtils
import com.example.data.model.DownloadStatus
import com.example.data.local.DownloadTaskEntity
import com.example.core.LibraryDownloads
import androidx.compose.runtime.key
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.animation.animateContentSize
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.LiveTv
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.VideoLibrary
import androidx.compose.material.icons.outlined.LiveTv
import androidx.compose.material.icons.outlined.MusicNote
import androidx.compose.material.icons.outlined.MovieCreation
import androidx.compose.material.icons.outlined.VideoLibrary
import androidx.compose.material.icons.outlined.Videocam
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import dev.chrisbanes.haze.HazeState
import coil.compose.AsyncImage
import com.example.core.AppDestination
import com.example.core.PlayerUiState
import com.example.data.model.MediaKind
import com.example.ui.i18n.LocalFerroStrings
import com.example.ui.theme.CrimsonPrimary
import com.example.ui.theme.FerroGlass
import com.example.ui.theme.FerroRadius
import com.example.ui.theme.FerroSpace
import com.example.ui.theme.themed
import com.example.ui.theme.ObsidianCanvas
import com.example.ui.theme.BrownCanvas

/**
 * Cinema Obsidian docked bottom navigation bar with signature centered elevated Crimson `+` FAB:
 * Slot 1: Stream | Slot 2: Video | Center '+' FAB | Slot 3: Music | Slot 4: Studio
 *
 * With a [childBar] it shows the open page's own tabs instead, and a button back to these.
 */
@Composable
fun FerroBottomBarWithCenterFab(
    currentDestination: AppDestination,
    onNavigate: (AppDestination) -> Unit,
    onOpenLocalFile: () -> Unit,
    onQuickAddClick: () -> Unit,
    childBar: ChildBar? = null,
    onCloseChildBar: () -> Unit = {},
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier
) {
    val pageStrings = LocalPageStrings.current
    val strings = LocalFerroStrings.current
    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(topStart = FerroRadius.Md, topEnd = FerroRadius.Md))
                .ferroGlass(hazeState),
            shape = RoundedCornerShape(topStart = FerroRadius.Md, topEnd = FerroRadius.Md),
            color = Color.Transparent,
            tonalElevation = 0.dp,
            border = FerroGlass.hairline()
        ) {
            val across = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .height(76.dp)
                .padding(horizontal = FerroSpace.Sm, vertical = 6.dp)
            // The page's tabs stay until they have faded out: gone at once, the bar would shrink to nothing and grow up from below
            val lastChildBar = remember { arrayOfNulls<ChildBar>(1) }
            if (childBar != null) lastChildBar[0] = childBar
            AnimatedContent(childBar != null, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) using null }, label = "bottom_bar") { inside ->
            if (inside) (childBar ?: lastChildBar[0])?.let { ChildBarRow(it, onCloseChildBar, across) } else Row(
                modifier = across,
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceAround
            ) {
                BottomNavSlot(
                    label = strings.navHome,
                    selected = currentDestination.isStreamPage,
                    selectedIcon = Icons.Filled.LiveTv,
                    unselectedIcon = Icons.Outlined.LiveTv,
                    testTag = "nav_home",
                    onClick = { onNavigate(AppDestination.HOME) },
                    modifier = Modifier.weight(1f)
                )
                BottomNavSlot(
                    label = pageStrings.navVideo,
                    selected = currentDestination == AppDestination.LIBRARY,
                    selectedIcon = Icons.Filled.VideoLibrary,
                    unselectedIcon = Icons.Outlined.VideoLibrary,
                    testTag = "nav_library",
                    onClick = { onNavigate(AppDestination.LIBRARY) },
                    modifier = Modifier.weight(1f)
                )

                // Inline centered Crimson '+' button flush inside the bottom bar (equal weight(1f) slot)
                Box(
                    modifier = Modifier.weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .size(44.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                            .clickable(onClick = onQuickAddClick)
                            .testTag("center_quick_add_fab"),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Add,
                            contentDescription = strings.fabAddContentDesc,
                            tint = MaterialTheme.colorScheme.onPrimary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }

                BottomNavSlot(
                    label = pageStrings.navMusic,
                    selected = currentDestination == AppDestination.MUSIC,
                    selectedIcon = FerroIcons.Record,
                    unselectedIcon = FerroIcons.Record,
                    testTag = "nav_music",
                    onClick = { onNavigate(AppDestination.MUSIC) },
                    modifier = Modifier.weight(1f)
                )
                BottomNavSlot(
                    label = pageStrings.navEditor,
                    selected = currentDestination == AppDestination.EDITOR,
                    selectedIcon = Icons.Filled.MovieCreation,
                    unselectedIcon = Icons.Outlined.MovieCreation,
                    testTag = "nav_editor",
                    onClick = { onNavigate(AppDestination.EDITOR) },
                    modifier = Modifier.weight(1f)
                )
            }
            }
        }
    }
}

/** The saved-links list belongs to the Stream page. */
private val AppDestination.isStreamPage get() = this == AppDestination.HOME || this == AppDestination.SAVED

@Composable
private fun BottomNavSlot(
    label: String,
    selected: Boolean,
    selectedIcon: ImageVector,
    unselectedIcon: ImageVector,
    testTag: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val contentColor = if (selected) {
        MaterialTheme.colorScheme.onSurface
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
    }

    Column(
        modifier = modifier
            .height(52.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = if (selected) selectedIcon else unselectedIcon,
            contentDescription = label,
            tint = contentColor,
            modifier = Modifier.size(22.dp)
        )
        Spacer(modifier = Modifier.height(FerroSpace.Xs))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = contentColor,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
fun FerroNavigationRail(
    currentDestination: AppDestination,
    onNavigate: (AppDestination) -> Unit,
    onOpenLocalFile: () -> Unit,
    onQuickAddClick: () -> Unit
) {
    val pageStrings = LocalPageStrings.current
    val strings = LocalFerroStrings.current
    NavigationRail(
        containerColor = MaterialTheme.colorScheme.surface,
        header = {
            FloatingActionButton(
                onClick = onQuickAddClick,
                shape = CircleShape,
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
        modifier = Modifier
            .padding(vertical = 12.dp)
            .testTag("rail_quick_add_fab")
            ) {
                Icon(Icons.Filled.Add, contentDescription = strings.railAddContentDesc)
            }
        }
    ) {
        NavigationRailItem(
            selected = currentDestination.isStreamPage,
            onClick = { onNavigate(AppDestination.HOME) },
            icon = { Icon(if (currentDestination.isStreamPage) Icons.Filled.LiveTv else Icons.Outlined.LiveTv, contentDescription = strings.navHome) },
            label = { Text(strings.navHome) }
        )
        NavigationRailItem(
            selected = currentDestination == AppDestination.LIBRARY,
            onClick = { onNavigate(AppDestination.LIBRARY) },
            icon = {
                Icon(
                    if (currentDestination == AppDestination.LIBRARY) Icons.Filled.VideoLibrary else Icons.Outlined.VideoLibrary,
                    contentDescription = pageStrings.navVideo
                )
            },
            label = { Text(pageStrings.navVideo) }
        )
        NavigationRailItem(
            selected = currentDestination == AppDestination.MUSIC,
            onClick = { onNavigate(AppDestination.MUSIC) },
            icon = { Icon(FerroIcons.Record, contentDescription = pageStrings.navMusic) },
            label = { Text(pageStrings.navMusic) }
        )
        NavigationRailItem(
            selected = currentDestination == AppDestination.EDITOR,
            onClick = { onNavigate(AppDestination.EDITOR) },
            icon = {
                val isEditor = currentDestination == AppDestination.EDITOR
                Icon(if (isEditor) Icons.Filled.MovieCreation else Icons.Outlined.MovieCreation, contentDescription = pageStrings.navEditor)
            },
            label = { Text(pageStrings.navEditor) }
        )
    }
}

/**
 * Floating docked Mini Player matching Reference Image 2 right above the bottom dock.
 */
@Composable
fun FloatingMiniPlayer(
    playerState: PlayerUiState,
    visible: Boolean,
    onOpenPlayer: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onClose: () -> Unit,
    hazeState: HazeState? = null,
    artwork: Bitmap? = null,
    /** For what has a next one, a song; without it there is no such button. */
    onSkipNext: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    // Files on the phone have no artwork link, so show a frame of the video itself
    val localKey = playerState.filePath.takeIf {
        playerState.telemetry.hasVideo && !playerState.thumbnailUrl.startsWith("http") && it.isNotBlank() && !it.startsWith("http", ignoreCase = true)
    }
    val localFrame = rememberLocalVideoFrame(localKey)
    val strings = LocalFerroStrings.current
    AnimatedVisibility(
        visible = visible && playerState.isLoaded,
        enter = slideInVertically(initialOffsetY = { it }),
        exit = slideOutVertically(targetOffsetY = { it }),
        modifier = modifier
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = FerroSpace.Md, vertical = FerroSpace.Sm)
                .shadow(12.dp, FerroRadius.LgShape)
                .clip(FerroRadius.LgShape)
                .ferroGlass(hazeState)
                .testTag("floating_mini_player"),
            shape = FerroRadius.LgShape,
            color = Color.Transparent,
            tonalElevation = 0.dp,
            border = FerroGlass.hairline()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = FerroSpace.Md, vertical = FerroSpace.Sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Only the picture and the title open the player, so that a tap beside a button does not
                Row(
                    Modifier.weight(1f).clickable(onClick = onOpenPlayer).testTag("mini_player_open"),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .size(width = if (artwork != null) 48.dp else 62.dp, height = if (artwork != null) 48.dp else 42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                Brush.linearGradient(
                                    listOf(MaterialTheme.colorScheme.primary.copy(alpha = 0.85f), themed(BrownCanvas, ObsidianCanvas))
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        if (artwork != null) {
                            Image(artwork.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else if (localFrame != null) {
                            Image(localFrame.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else if (playerState.thumbnailUrl.startsWith("http")) {
                            AsyncImage(
                                model = playerState.thumbnailUrl,
                                contentDescription = null,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Icon(
                                imageVector = if (playerState.telemetry.hasVideo) Icons.Outlined.Videocam else Icons.Filled.GraphicEq,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                    }
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(FerroSpace.Xs)
                    ) {
                        Text(
                            text = playerState.title.ifBlank { strings.miniPlayerDefaultTitle },
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = playerState.author.takeIf { it.isNotBlank() && it != "Unknown" }
                                ?: if (playerState.isPlaying) strings.playAction else strings.pauseAction,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = onTogglePlayPause,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = if (playerState.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        contentDescription = if (playerState.isPlaying) strings.pauseAction else strings.playAction,
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (onSkipNext != null) IconButton(onSkipNext, Modifier.size(48.dp).testTag("mini_player_next")) {
                    Icon(Icons.Filled.SkipNext, LocalPageStrings.current.nextSong, tint = MaterialTheme.colorScheme.onSurface)
                }
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.size(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.Close,
                        contentDescription = strings.closeMiniPlayerDesc,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

/** Glass popups for running downloads, stacked just above the bottom bar on the Library page. */
@Composable
fun DownloadPopups(
    tasks: List<DownloadTaskEntity>,
    onPause: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onCancel: (DownloadTaskEntity) -> Unit,
    hazeState: HazeState? = null,
    modifier: Modifier = Modifier
) {
    val strings = LocalFerroStrings.current
    Column(
        modifier = modifier
            .fillMaxWidth()
            .animateContentSize()
            .padding(start = FerroSpace.Md, end = FerroSpace.Md, bottom = FerroSpace.Sm),
        verticalArrangement = Arrangement.spacedBy(FerroSpace.Sm)
    ) {
        tasks.take(LibraryDownloads.MAX_POPUPS).forEach { task ->
            key(task.id) {
                val status = task.parsedStatus
                val statusText = when (status) {
                    DownloadStatus.DOWNLOADING ->
                        "${strings.statusDownloadingFmt.format((task.progressFraction * 100).toInt())} • ${FormatUtils.formatSpeed(task.speedBytesPerSec)}"
                    DownloadStatus.FAILED -> task.errorMessage?.takeIf { it.isNotBlank() } ?: strings.statusFailed
                    DownloadStatus.PAUSED -> strings.statusPaused
                    else -> strings.statusQueued
                }
                Surface(
                    modifier = Modifier
                        .fillMaxWidth()
                        .shadow(12.dp, FerroRadius.LgShape)
                        .clip(FerroRadius.LgShape)
                        .ferroGlass(hazeState)
                        .testTag("download_popup_${task.id}"),
                    shape = FerroRadius.LgShape,
                    color = Color.Transparent,
                    border = FerroGlass.hairline()
                ) {
                    Column {
                        Row(
                            modifier = Modifier.padding(start = FerroSpace.Lg, end = FerroSpace.Xs),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .padding(vertical = FerroSpace.Sm),
                                verticalArrangement = Arrangement.spacedBy(FerroSpace.Xs)
                            ) {
                                Text(
                                    text = task.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (status == DownloadStatus.FAILED) CrimsonPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            val canPause = status == DownloadStatus.DOWNLOADING || status == DownloadStatus.QUEUED
                            IconButton(
                                onClick = { if (canPause) onPause(task.id) else onResume(task.id) },
                                modifier = Modifier.testTag("download_popup_toggle_${task.id}")
                            ) {
                                Icon(
                                    imageVector = when {
                                        canPause -> Icons.Filled.Pause
                                        status == DownloadStatus.FAILED -> Icons.Filled.Refresh
                                        else -> Icons.Filled.PlayArrow
                                    },
                                    contentDescription = if (canPause) strings.pauseDownloadDesc else strings.resumeDownloadDesc,
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                            IconButton(
                                onClick = { onCancel(task) },
                                modifier = Modifier.testTag("download_popup_cancel_${task.id}")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Close,
                                    contentDescription = strings.deleteItemDesc,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                        if (status != DownloadStatus.FAILED) {
                            LinearProgressIndicator(
                                progress = { task.progressFraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(3.dp),
                                color = MaterialTheme.colorScheme.primary,
                                trackColor = Color.White.copy(alpha = 0.12f),
                                drawStopIndicator = {}
                            )
                        }
                    }
                }
            }
        }
        if (tasks.size > LibraryDownloads.MAX_POPUPS) {
            Text(
                text = strings.moreDownloadsFmt.format(tasks.size - LibraryDownloads.MAX_POPUPS),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .testTag("download_popup_more")
            )
        }
    }
}

private object LocalVideoFrameCache {
    private val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
    private val cacheSizeKb = (maxMemoryKb / 20).coerceIn(4 * 1024, 16 * 1024)
    private val bitmapCache = object : LruCache<String, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: String, value: Bitmap): Int =
            (value.byteCount / 1024).coerceAtLeast(1)
    }
    private val missingCache = LruCache<String, Boolean>(256)

    fun get(key: String): Bitmap? = bitmapCache.get(key)?.takeUnless { it.isRecycled }
    fun isMissing(key: String): Boolean = missingCache.get(key) == true

    suspend fun load(context: Context, uriOrPath: String): Bitmap? {
        val clean = uriOrPath.trim()
        if (clean.isBlank() || clean.startsWith("http", ignoreCase = true)) return null
        get(clean)?.let { return it }
        if (isMissing(clean)) return null
        return withContext(Dispatchers.IO) {
            val bmp = runCatching {
                if (clean.startsWith("content://") && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    context.contentResolver.loadThumbnail(Uri.parse(clean), Size(512, 384), null)
                } else null
            }.getOrNull() ?: runCatching {
                val retriever = MediaMetadataRetriever()
                try {
                    if (clean.startsWith("content://")) {
                        retriever.setDataSource(context, Uri.parse(clean))
                    } else if (File(clean).exists()) {
                        retriever.setDataSource(clean)
                    } else {
                        return@runCatching null
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
                        // A 4K frame is 33 MB; the list shows it the size of a thumb
                        retriever.getScaledFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 512, 512)
                            ?: retriever.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, 512, 512)
                    } else {
                        retriever.getFrameAtTime(1_000_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC) ?: retriever.getFrameAtTime(0L)
                    }
                } finally {
                    runCatching { retriever.release() }
                }
            }.getOrNull()
            if (bmp != null && !bmp.isRecycled) {
                bitmapCache.put(clean, bmp)
                bmp
            } else {
                missingCache.put(clean, true)
                null
            }
        }
    }
}

@Composable
private fun rememberLocalVideoFrame(key: String?): Bitmap? {
    val context = LocalContext.current
    var frame by remember(key) { mutableStateOf(key?.let { LocalVideoFrameCache.get(it) }) }
    LaunchedEffect(key) {
        if (key != null && frame == null) frame = LocalVideoFrameCache.load(context, key)
    }
    return frame
}

/**
 * Rounded 16:9 Cinema card banner with top-left red status pill & bottom-right red corner play badge.
 * Supports remote `http` thumbnails, local first-frame extraction fallback, and blurred AL backdrop
 * behind vertical/portrait frames.
 */
@Composable
fun MediaThumbnailBox(
    mediaKind: MediaKind,
    thumbnailUrl: String,
    badgeText: String?,
    badgeColor: Color = MaterialTheme.colorScheme.primary,
    durationText: String?,
    progressFraction: Float? = null,
    remainingText: String? = null,
    isCompact: Boolean = false,
    mediaUriOrPath: String? = null,
    hasPlayEmblem: Boolean = true,
    modifier: Modifier = Modifier
) {
    val gradientColors = when (mediaKind) {
        MediaKind.AUDIO -> listOf(Color(0xFF3A151B), themed(Color(0xFF2C1F16), Color(0xFF1A1A1A)), themed(Color(0xFF21160E), Color(0xFF121216)))
        MediaKind.CLIP -> listOf(Color(0xFF3D2212), themed(Color(0xFF2C1F16), Color(0xFF1A1A1A)), themed(Color(0xFF21160E), Color(0xFF121216)))
        MediaKind.VIDEO -> listOf(themed(Color(0xFF4A3526), Color(0xFF2A2A2A)), themed(Color(0xFF33251B), Color(0xFF1A1A1A)), themed(Color(0xFF1E140D), Color(0xFF101014)))
    }

    val shape = if (isCompact) FerroRadius.SmShape else FerroRadius.LgShape
    val hasRemoteThumb = thumbnailUrl.startsWith("http", ignoreCase = true)
    val localKey = if (!hasRemoteThumb && !mediaUriOrPath.isNullOrBlank() &&
        !mediaUriOrPath.startsWith("http", ignoreCase = true)
    ) mediaUriOrPath else null

    val localFrame = rememberLocalVideoFrame(localKey)
    var isRemotePortrait by remember(thumbnailUrl) { mutableStateOf(false) }

    Box(
        modifier = modifier
            .then(if (isCompact) Modifier else Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            .clip(shape)
            .background(Brush.linearGradient(gradientColors))
            .border(FerroGlass.BorderWidth, FerroGlass.BorderSubtle, shape)
    ) {
        val currentLocal = localFrame
        if (hasRemoteThumb) {
            if (isRemotePortrait) {
                AsyncImage(
                    model = thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(24.dp)
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.28f))
                )
                AsyncImage(
                    model = thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxHeight()
                        .align(Alignment.Center)
                )
            } else {
                AsyncImage(
                    model = thumbnailUrl,
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    onSuccess = { state ->
                        val d = state.result.drawable
                        if (d.intrinsicHeight > d.intrinsicWidth && d.intrinsicWidth > 0) {
                            isRemotePortrait = true
                        }
                    },
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.14f), Color.Black.copy(alpha = 0.50f))
                        )
                    )
            )
        } else if (currentLocal != null && !currentLocal.isRecycled) {
            if (currentLocal.height > currentLocal.width) {
                Image(
                    bitmap = currentLocal.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .fillMaxSize()
                        .blur(24.dp)
                )
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.28f))
                )
                Image(
                    bitmap = currentLocal.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxHeight()
                        .align(Alignment.Center)
                )
            } else {
                Image(
                    bitmap = currentLocal.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize()
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color.Black.copy(alpha = 0.14f), Color.Black.copy(alpha = 0.50f))
                        )
                    )
            )
        } else {
            // Subtle atmospheric emblem when offline/local file has no remote artwork
            Box(
                modifier = Modifier.fillMaxSize(),
                contentAlignment = Alignment.Center
            ) {
                Box(
                    modifier = Modifier
                        .size(if (isCompact) 42.dp else 68.dp)
                        .clip(CircleShape)
                        .background(Color.White.copy(alpha = 0.06f)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = when (mediaKind) {
                            MediaKind.AUDIO -> Icons.Outlined.MusicNote
                            MediaKind.CLIP -> Icons.Filled.GraphicEq
                            MediaKind.VIDEO -> Icons.Outlined.Videocam
                        },
                        contentDescription = null,
                        tint = Color.White.copy(alpha = 0.72f),
                        modifier = Modifier.size(if (isCompact) 22.dp else 34.dp)
                    )
                }
            }
        }

        // Top-left red/semantic pill badge (matching "Live" pill in Reference Image 1)
        if (!badgeText.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .align(Alignment.TopStart)
                    .padding(if (isCompact) 6.dp else 12.dp),
                shape = CircleShape,
                color = badgeColor
            ) {
                Text(
                    text = badgeText,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(horizontal = if (isCompact) 7.dp else 10.dp, vertical = 3.dp)
                )
            }
        }

        // Duration chip (bottom-left)
        if (!durationText.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(if (isCompact) 6.dp else 12.dp),
                shape = RoundedCornerShape(8.dp),
                color = Color.Black.copy(alpha = 0.72f)
            ) {
                Text(
                    text = durationText,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
        }

        // Time left, beside the play emblem
        if (!remainingText.isNullOrBlank()) {
            Surface(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(bottom = if (isCompact) 6.dp else 12.dp, end = if (isCompact) 36.dp else 50.dp),
                shape = RoundedCornerShape(8.dp),
                color = Color.Black.copy(alpha = 0.72f)
            ) {
                Text(
                    text = remainingText,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp)
                )
            }
        }

        // Signature bottom-right crimson circular play emblem (matching Reference Image 1)
        if (hasPlayEmblem) Box(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(if (isCompact) 6.dp else 10.dp)
                .size(if (isCompact) 24.dp else 32.dp)
                .clip(CircleShape)
                .background(MaterialTheme.colorScheme.primary),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Filled.PlayArrow,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(if (isCompact) 15.dp else 20.dp)
            )
        }

        // Bottom live progress bar if downloading
        if (progressFraction != null && progressFraction in 0.001f..0.999f) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.2f))
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(progressFraction)
                        .height(3.dp)
                        .background(MaterialTheme.colorScheme.primary)
                )
            }
        }
    }
}
