@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package com.example.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.model.FormatUtils
import com.example.data.local.DownloadTaskEntity
import com.example.data.model.DownloadStatus
import com.example.ui.components.MediaThumbnailBox
import com.example.ui.i18n.LocalFerroStrings
import com.example.ui.theme.AmberScheduled
import com.example.ui.theme.FerroRadius
import com.example.ui.theme.FerroSpace

/** A video on its way: its picture under a dark veil, what happens in the middle, and how far it is along the bottom edge. */
@Composable
internal fun DownloadingCard(
    task: DownloadTaskEntity,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    val strings = LocalFerroStrings.current
    val status = task.parsedStatus
    val isRunning = status == DownloadStatus.DOWNLOADING
    val canPause = isRunning || status == DownloadStatus.QUEUED
    Column(
        modifier = modifier.fillMaxWidth().testTag("home_downloading_${task.id}"),
        verticalArrangement = Arrangement.spacedBy(FerroSpace.Md)
    ) {
        Box(Modifier.clip(FerroRadius.LgShape)) {
            MediaThumbnailBox(
                mediaKind = task.parsedKind,
                thumbnailUrl = task.thumbnailUrl,
                badgeText = null,
                durationText = null,
                hasPlayEmblem = false
            )
            Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.40f)))
            Column(
                modifier = Modifier.align(Alignment.Center).padding(horizontal = FerroSpace.Lg),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(FerroSpace.Xs)
            ) {
                when (status) {
                    DownloadStatus.DOWNLOADING -> {
                        MovingDots(strings.statusDownloadingFmt.format((task.progressFraction * 100).toInt()))
                        if (task.speedBytesPerSec > 0L) {
                            Text(FormatUtils.formatSpeed(task.speedBytesPerSec), style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.82f))
                        }
                    }
                    DownloadStatus.QUEUED -> MovingDots(strings.statusQueued)
                    DownloadStatus.PAUSED -> Text(strings.statusPaused, style = MaterialTheme.typography.titleMedium, color = Color.White)
                    else -> {
                        Text(strings.statusFailed, style = MaterialTheme.typography.titleMedium, color = Color.White)
                        task.errorMessage?.takeIf { it.isNotBlank() }?.let {
                            Text(it, style = MaterialTheme.typography.labelMedium, color = Color.White.copy(alpha = 0.82f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
            val line = Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(4.dp)
            val track = Color.White.copy(alpha = 0.16f)
            if (isRunning && task.progressFraction <= 0f) {
                LinearProgressIndicator(line, color = MaterialTheme.colorScheme.primary, trackColor = track)
            } else {
                LinearProgressIndicator({ task.progressFraction }, line, color = MaterialTheme.colorScheme.primary, trackColor = track, gapSize = 0.dp, drawStopIndicator = {})
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                text = task.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            IconButton(onClick = if (canPause) onPause else onResume, modifier = Modifier.testTag("home_downloading_toggle_${task.id}")) {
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
            IconButton(onClick = onCancel, modifier = Modifier.testTag("home_downloading_cancel_${task.id}")) {
                Icon(Icons.Filled.Close, contentDescription = strings.deleteItemDesc, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** The text, then dots that come one by one. They keep their place, so the text stands still. */
@Composable
private fun MovingDots(text: String) {
    val step by rememberInfiniteTransition(label = "dots").animateFloat(
        initialValue = 0f, targetValue = 4f, animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing)), label = "dots"
    )
    val shown = step.toInt().coerceAtMost(3)
    Row {
        Text(text, style = MaterialTheme.typography.titleMedium, color = Color.White)
        repeat(3) { Text(".", style = MaterialTheme.typography.titleMedium, color = if (it < shown) Color.White else Color.Transparent) }
    }
}

@Composable
internal fun HomeSourceRow(
    sourceName: String,
    badgeBg: Color,
    badgeFg: Color,
    metaSuffix: String? = null,
    isWarning: Boolean = false
) {
    val initial = sourceName.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "•"
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FerroSpace.Sm)
    ) {
        Box(
            modifier = Modifier
                .size(22.dp)
                .clip(CircleShape)
                .background(badgeBg),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = initial,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.Bold,
                color = badgeFg,
                maxLines = 1
            )
        }
        Text(
            text = sourceName,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.Medium,
            color = if (isWarning) AmberScheduled else MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f, fill = false)
        )
        if (!metaSuffix.isNullOrBlank()) {
            Text(
                text = "• $metaSuffix",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
