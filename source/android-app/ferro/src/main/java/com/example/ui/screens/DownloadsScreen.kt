package com.example.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.core.AppText
import com.example.core.LibraryDownloads
import com.example.core.MediaShare
import com.example.core.ShareTarget
import com.example.data.local.DownloadTaskEntity
import com.example.data.model.CutRangeValidator
import com.example.data.model.DownloadStatus
import com.example.data.model.FormatUtils
import com.example.ui.components.MediaThumbnailBox
import com.example.ui.i18n.LocalFerroStrings
import com.example.ui.theme.FerroSpace

/** Every download in one list: those on their way first, then the finished ones, newest first. */
@Composable
fun DownloadsScreen(
    tasks: List<DownloadTaskEntity>,
    onBack: () -> Unit,
    onDownload: () -> Unit,
    onOpenSettings: () -> Unit,
    onPlay: (DownloadTaskEntity) -> Unit,
    onPause: (Long) -> Unit,
    onResume: (Long) -> Unit,
    onDelete: (DownloadTaskEntity) -> Unit,
    bottomContentPadding: Dp
) {
    val context = LocalContext.current
    val running = remember(tasks) { LibraryDownloads.popups(tasks) }
    val finished = remember(tasks) { tasks.filter { it.parsedStatus == DownloadStatus.COMPLETED }.sortedByDescending { it.createdAtMillis } }
    var deleting by remember { mutableStateOf<DownloadTaskEntity?>(null) }

    Box(Modifier.fillMaxSize()) {
    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = FerroSpace.Xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onBack, Modifier.testTag("downloads_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, LocalFerroStrings.current.backContentDesc, tint = MaterialTheme.colorScheme.onBackground)
            }
            Text(
                AppText.t("Tải xuống", "Downloads"),
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground,
                modifier = Modifier.weight(1f)
            )
            IconButton(onOpenSettings, Modifier.testTag("downloads_settings")) {
                Icon(Icons.Filled.Settings, AppText.t("Cài đặt", "Settings"), tint = MaterialTheme.colorScheme.onBackground)
            }
        }
        LazyColumn(
            Modifier.fillMaxSize().testTag("downloads_list"),
            contentPadding = PaddingValues(start = FerroSpace.Lg, end = FerroSpace.Lg, top = FerroSpace.Sm, bottom = bottomContentPadding + 80.dp),
            verticalArrangement = Arrangement.spacedBy(FerroSpace.Lg)
        ) {
            items(running, key = { it.id }) { task ->
                DownloadingCard(task, onPause = { onPause(task.id) }, onResume = { onResume(task.id) }, onCancel = { onDelete(task) })
            }
            items(finished, key = { it.id }) { task ->
                FinishedRow(
                    task,
                    onPlay = { onPlay(task) },
                    onShare = { MediaShare.share(context, ShareTarget.LocalFile(task.localPath), task.title, task.mimeType) },
                    onDelete = { deleting = task }
                )
            }
            if (tasks.isEmpty()) item {
                Text(
                    AppText.t("Chưa có tệp nào. Mở một video rồi bấm nút tải ở góc dưới, hoặc chép một liên kết rồi bấm nút đó.", "Nothing here yet. Open a video and tap the button below, or copy a link and tap it."),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 32.dp)
                )
            }
        }
    }
        FloatingActionButton(
            onDownload,
            Modifier.align(Alignment.BottomEnd).padding(end = FerroSpace.Lg, bottom = bottomContentPadding).testTag("downloads_new"),
            shape = CircleShape,
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ) { Icon(Icons.Filled.Download, AppText.t("Tải video", "Download a video")) }
    }

    deleting?.let { task ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(AppText.t("Xóa tệp này khỏi điện thoại?", "Delete this file from the phone?")) },
            text = { Text(task.title) },
            confirmButton = {
                TextButton({ onDelete(task); deleting = null }, Modifier.testTag("downloads_delete_confirm")) {
                    Text(AppText.t("Xóa", "Delete"), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton({ deleting = null }) { Text(AppText.t("Giữ lại", "Keep")) } }
        )
    }
}

@Composable
private fun FinishedRow(task: DownloadTaskEntity, onPlay: () -> Unit, onShare: () -> Unit, onDelete: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(onClick = onPlay).testTag("download_${task.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(FerroSpace.Md)
    ) {
        MediaThumbnailBox(
            mediaKind = task.parsedKind,
            thumbnailUrl = task.thumbnailUrl,
            badgeText = null,
            durationText = task.durationMs.takeIf { it > 0L }?.let(CutRangeValidator::formatTimestamp),
            isCompact = true,
            mediaUriOrPath = task.localPath,
            modifier = Modifier.width(132.dp)
        )
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FerroSpace.Xs)) {
            Text(task.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOf(task.author, FormatUtils.formatBytes(task.totalBytes)).filter { it.isNotBlank() }.joinToString(" • "),
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
            )
        }
        Column {
            IconButton(onShare, Modifier.testTag("download_share_${task.id}")) { Icon(Icons.Filled.Share, AppText.t("Chia sẻ", "Share"), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            IconButton(onDelete, Modifier.testTag("download_delete_${task.id}")) { Icon(Icons.Filled.Delete, AppText.t("Xóa", "Delete"), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
        }
    }
}
