package com.example.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Apps
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil.compose.AsyncImage
import com.example.core.AppDestination
import com.example.core.AppText
import com.example.core.FerroViewModel
import com.example.core.HqHost
import com.example.core.LibraryItem
import com.example.core.LibraryState
import com.example.core.MediaShare
import com.example.core.ShareTarget
import com.example.data.model.CutRangeValidator
import com.example.data.model.MediaKind
import com.example.ui.components.ChildTabsRow
import com.example.ui.components.FerroSheet
import com.example.ui.components.MediaThumbnailBox
import com.example.ui.components.PillTab
import com.example.ui.components.SavedListRow
import com.example.ui.components.SiteIcon
import com.example.ui.components.VideoInfoSheet
import com.example.ui.components.ferroGlass
import com.example.ui.i18n.LocalFerroStrings
import com.example.ui.theme.FerroGlass
import com.example.ui.theme.FerroSpace
import dev.chrisbanes.haze.HazeState
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

val LibraryBarHeight = 64.dp

/** History, saved and downloaded videos share one floating bar. */
val AppDestination.isLibraryPage get() = this == AppDestination.HISTORY || this == AppDestination.SAVED || this == AppDestination.LIBRARY

/** Where the user is within the library's pages. The bar and the page both need it. */
@Stable
class LibraryUiState {
    /** The bar shows the open page's own tabs in place of the three pages. */
    var isBarInside by mutableStateOf(false)
    /** Null for all sites. */
    var site by mutableStateOf<String?>(null)
    var onlyLists by mutableStateOf(false)
    var openList by mutableStateOf<String?>(null)

    val isInside get() = isBarInside || openList != null

    /** One step back: out of a list first, then from the page's tabs to the three pages. */
    fun goOut() {
        if (openList != null) openList = null else isBarInside = false
    }
}

@Composable
fun LibraryBar(page: AppDestination, ui: LibraryUiState, viewModel: FerroViewModel, hazeState: HazeState) {
    val library by viewModel.library.state.collectAsStateWithLifecycle()
    val shape = RoundedCornerShape(24.dp)
    Surface(
        Modifier
            .navigationBarsPadding()
            .padding(horizontal = FerroSpace.Lg, vertical = 12.dp)
            .fillMaxWidth()
            .height(LibraryBarHeight)
            .clip(shape)
            .ferroGlass(hazeState)
            .testTag("library_bar"),
        shape = shape,
        color = Color.Transparent,
        border = FerroGlass.hairline()
    ) {
        AnimatedContent(ui.isBarInside && page != AppDestination.LIBRARY, transitionSpec = { fadeIn(tween(160)) togetherWith fadeOut(tween(120)) using null }, label = "library_bar") { inside ->
            if (inside) {
                val all = PillTab(null, AppText.t("Tất cả", "All"), Icons.Filled.Apps, "library_all")
                if (page == AppDestination.SAVED) ChildTabsRow(
                    listOf(all, PillTab("lists", AppText.t("Danh sách", "Lists"), Icons.Filled.Folder, "library_lists")),
                    selected = if (ui.onlyLists) "lists" else null,
                    onSelect = { ui.onlyLists = it.value != null; ui.openList = null },
                    onBack = { ui.isBarInside = false },
                    modifier = Modifier.padding(4.dp)
                ) else ChildTabsRow(
                    listOf(all) + library.sites.map { video ->
                        PillTab(video.site, video.site, null, "library_site_${video.site}") { SiteIcon(video, it) }
                    },
                    selected = ui.site,
                    onSelect = { ui.site = it.value as String? },
                    onBack = { ui.isBarInside = false },
                    modifier = Modifier.padding(4.dp)
                )
            } else Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                val open = { to: AppDestination ->
                    viewModel.navigateTo(to)
                    ui.openList = null
                    ui.isBarInside = to != AppDestination.LIBRARY
                }
                PageSlot(AppText.t("Lịch sử", "History"), Icons.Filled.History, page == AppDestination.HISTORY, "library_history") { open(AppDestination.HISTORY) }
                PageSlot(AppText.t("Đã lưu", "Saved"), Icons.Filled.Bookmark, page == AppDestination.SAVED, "library_saved") { open(AppDestination.SAVED) }
                PageSlot(AppText.t("Đã tải", "Downloaded"), Icons.Filled.Download, page == AppDestination.LIBRARY, "library_downloaded") { open(AppDestination.LIBRARY) }
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.PageSlot(label: String, icon: ImageVector, on: Boolean, tag: String, onClick: () -> Unit) {
    val tint = if (on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f)
    Column(
        Modifier
            .weight(1f)
            .fillMaxHeight()
            .clip(RoundedCornerShape(20.dp))
            .background(if (on) MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f) else Color.Transparent)
            .semantics { selected = on }
            .clickable(role = Role.Tab, onClick = onClick)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp, Alignment.CenterVertically)
    ) {
        Icon(icon, null, tint = tint, modifier = Modifier.size(24.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = tint, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** The watched and the saved videos. The downloaded ones have [DownloadsScreen]. */
@Composable
fun LibraryScreen(
    page: AppDestination,
    ui: LibraryUiState,
    viewModel: FerroViewModel,
    /** False when the app has no page for the link. */
    onOpenPage: (String) -> Boolean,
    bottomContentPadding: Dp
) {
    val library by viewModel.library.state.collectAsStateWithLifecycle()
    val changes by HqHost.libraryChanges.collectAsStateWithLifecycle()
    LaunchedEffect(page, changes) { viewModel.library.refresh() }
    // Its last video may have gone
    LaunchedEffect(library) { if (library.isRead && library.sites.none { it.site == ui.site }) ui.site = null }

    val context = LocalContext.current
    var expanded by remember(page, ui.openList) { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<LibraryItem?>(null) }
    var listing by remember { mutableStateOf<LibraryItem?>(null) }
    var naming by remember { mutableStateOf<String?>(null) }
    var asking by remember { mutableStateOf<Question?>(null) }
    val isHistory = page == AppDestination.HISTORY
    val list = ui.openList.takeIf { !isHistory }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(horizontal = FerroSpace.Xs), verticalAlignment = Alignment.CenterVertically) {
            IconButton({ if (list != null) ui.openList = null else viewModel.navigateBack() }, Modifier.testTag("library_back")) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, LocalFerroStrings.current.backContentDesc, tint = MaterialTheme.colorScheme.onBackground)
            }
            Text(
                list ?: if (isHistory) AppText.t("Lịch sử xem", "Watch history") else AppText.t("Đã lưu", "Saved"),
                style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f)
            )
            if (isHistory && library.watched.isNotEmpty()) TextButton({
                asking = Question(AppText.t("Xóa toàn bộ lịch sử xem?", "Clear the whole watch history?"), AppText.t("Video đã lưu và đã tải vẫn còn.", "Saved and downloaded videos are kept.")) {
                    viewModel.library.change { it.clearWatched() }
                }
            }, Modifier.testTag("library_clear")) { Text(AppText.t("Xóa lịch sử", "Clear"), color = MaterialTheme.colorScheme.error) }
            if (list != null) {
                IconButton({ naming = list }, Modifier.testTag("library_rename")) {
                    Icon(Icons.Filled.Edit, AppText.t("Đổi tên", "Rename"), tint = MaterialTheme.colorScheme.onBackground)
                }
                IconButton({
                    asking = Question(AppText.t("Xóa danh sách này?", "Delete this list?"), AppText.t("Các video trong đó vẫn được lưu.", "Its videos stay saved.")) {
                        ui.openList = null
                        viewModel.library.change { it.deleteList(list) }
                    }
                }, Modifier.testTag("library_delete_list")) {
                    Icon(Icons.Filled.Delete, AppText.t("Xóa danh sách", "Delete list"), tint = MaterialTheme.colorScheme.onBackground)
                }
            }
        }
        val folders = !isHistory && list == null
        val videos = when {
            isHistory -> library.watched.filter { ui.site == null || it.site == ui.site }
            list != null -> library.inList(list)
            ui.onlyLists -> emptyList()
            else -> library.inNoList
        }
        LazyColumn(
            Modifier.fillMaxSize().testTag("library_list"),
            contentPadding = PaddingValues(start = FerroSpace.Lg, end = FerroSpace.Lg, top = FerroSpace.Sm, bottom = bottomContentPadding),
            verticalArrangement = Arrangement.spacedBy(FerroSpace.Lg)
        ) {
            if (isHistory && videos.isNotEmpty()) item { Note(AppText.t("${videos.size} video • giữ trong 30 ngày", "${videos.size} videos • kept for 30 days")) }
            if (folders) {
                items((library.lists + null).chunked(2)) { pair ->
                    Row(horizontalArrangement = Arrangement.spacedBy(FerroSpace.Md)) {
                        pair.forEach { name ->
                            if (name == null) FolderCard(AppText.t("Danh sách mới", "New list"), AppText.t("Gom video theo chủ đề", "Group videos by topic"), emptyList(), Icons.Filled.Add, "library_new_list", Modifier.weight(1f)) { naming = "" }
                            else library.inList(name).let { inside ->
                                FolderCard(name, AppText.t("${inside.size} video", if (inside.size == 1) "1 video" else "${inside.size} videos"), inside, Icons.Filled.Folder, "library_folder_$name", Modifier.weight(1f)) { ui.openList = name }
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
                if (videos.isNotEmpty() && library.lists.isNotEmpty()) item { Note(AppText.t("Chưa xếp danh sách", "Not in a list")) }
            }
            items(videos, key = { it.id }) { video ->
                VideoRow(
                    video,
                    isExpanded = expanded == video.id,
                    isInList = list != null,
                    onToggle = { expanded = if (expanded == video.id) null else video.id },
                    onPlay = { if (!video.isYouTube || !onOpenPage(video.url)) viewModel.playFromLibrary(video) },
                    onEdit = { editing = video },
                    onList = { listing = video },
                    onShare = { MediaShare.share(context, ShareTarget.Link(video.url), video.title) },
                    onRemove = {
                        viewModel.library.change {
                            when {
                                isHistory -> it.removeWatched(video.id)
                                list != null -> it.save(video, "")
                                else -> it.unsave(video.id)
                            }
                        }
                    }
                )
            }
            if (library.isRead && videos.isEmpty() && !(folders && (ui.onlyLists || library.saved.isNotEmpty()))) item {
                Note(
                    when {
                        isHistory -> AppText.t("Chưa xem video nào trong 30 ngày qua.", "Nothing watched in the last 30 days.")
                        list != null -> AppText.t("Danh sách này chưa có video. Chạm vào một video đã lưu rồi chọn Thêm vào danh sách.", "No videos in this list yet. Tap a saved video and choose Add to list.")
                        else -> AppText.t("Chưa lưu video nào. Khi xem video, bấm nút R rồi chọn Lưu video.", "Nothing saved yet. While watching a video, tap the R button and choose Save video.")
                    }
                )
            }
        }
    }

    editing?.let { video ->
        VideoInfoSheet(video.id, video.title, video.author, video.thumbnailUrl, description = null, onDismiss = { editing = null }) { title, author, cover, _ ->
            viewModel.editLibraryItem(video, title, author, cover)
        }
    }
    listing?.let { video ->
        ListSheet(video, onDismiss = { listing = null }) { name -> viewModel.library.change { it.save(video, name) } }
    }
    naming?.let { old ->
        NameDialog(old, onDismiss = { naming = null }) { name ->
            if (old.isEmpty()) viewModel.library.change { it.createList(name) }
            else viewModel.library.change { ui.openList = it.renameList(old, name) }
        }
    }
    asking?.let { question ->
        AlertDialog(
            onDismissRequest = { asking = null },
            title = { Text(question.title) },
            text = { Text(question.detail) },
            confirmButton = {
                TextButton({ asking = null; question.onYes() }, Modifier.testTag("library_confirm")) { Text(AppText.t("Xóa", "Delete"), color = MaterialTheme.colorScheme.error) }
            },
            dismissButton = { TextButton({ asking = null }) { Text(AppText.t("Giữ lại", "Keep")) } }
        )
    }
}

private class Question(val title: String, val detail: String, val onYes: () -> Unit)

@Composable
private fun Note(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun VideoRow(
    video: LibraryItem,
    isExpanded: Boolean,
    isInList: Boolean,
    onToggle: () -> Unit,
    onPlay: () -> Unit,
    onEdit: () -> Unit,
    onList: () -> Unit,
    onShare: () -> Unit,
    onRemove: () -> Unit
) {
    Column {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).clickable(onClick = onToggle).testTag("library_video_${video.id}"),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(FerroSpace.Md)
            ) {
                MediaThumbnailBox(
                    mediaKind = MediaKind.VIDEO,
                    thumbnailUrl = video.thumbnailUrl,
                    badgeText = null,
                    durationText = video.durationMs.takeIf { it > 0L }?.let(CutRangeValidator::formatTimestamp),
                    progressFraction = if (video.durationMs > 0L && video.positionMs > 0L) (video.positionMs.toFloat() / video.durationMs).coerceIn(0f, 1f) else null,
                    isCompact = true,
                    hasPlayEmblem = false,
                    modifier = Modifier.width(132.dp)
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(FerroSpace.Xs)) {
                    Text(video.title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground, maxLines = if (isExpanded) 6 else 2, overflow = TextOverflow.Ellipsis)
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SiteIcon(video, Modifier.size(14.dp))
                        Text(
                            listOf(video.author.ifBlank { video.site }, if (video.atMs > 0L) SimpleDateFormat("dd/MM HH:mm", Locale.US).format(Date(video.atMs)) else "")
                                .filter { it.isNotBlank() }.joinToString(" • "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            IconButton(onPlay, Modifier.testTag("library_play_${video.id}")) {
                Box(Modifier.size(36.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.PlayArrow, AppText.t("Phát", "Play"), tint = MaterialTheme.colorScheme.onPrimary, modifier = Modifier.size(22.dp))
                }
            }
        }
        AnimatedVisibility(isExpanded) {
            Row(Modifier.fillMaxWidth().padding(top = FerroSpace.Sm)) {
                RowAction(Icons.Filled.Edit, AppText.t("Đổi thông tin", "Edit info"), "library_edit", onEdit)
                RowAction(Icons.AutoMirrored.Filled.PlaylistAdd, AppText.t("Thêm vào danh sách", "Add to list"), "library_add", onList)
                RowAction(Icons.Filled.Share, AppText.t("Chia sẻ", "Share"), "library_share", onShare)
                RowAction(Icons.Filled.Delete, if (isInList) AppText.t("Xóa khỏi danh sách", "Remove from list") else AppText.t("Xóa", "Delete"), "library_remove", onRemove)
            }
        }
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.RowAction(icon: ImageVector, label: String, tag: String, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = FerroSpace.Sm, horizontal = 2.dp).testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(FerroSpace.Xs)
    ) {
        Icon(icon, null, tint = MaterialTheme.colorScheme.onSurface, modifier = Modifier.size(22.dp))
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

/** The newest three videos spread like a hand of cards, the newest in front in the middle. */
@Composable
private fun FolderCard(name: String, detail: String, videos: List<LibraryItem>, icon: ImageVector, tag: String, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.06f))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(FerroSpace.Md)
            .testTag(tag),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(Modifier.fillMaxWidth().height(92.dp), contentAlignment = Alignment.Center) {
            val cards: List<Pair<LibraryItem?, Float>> = when (videos.size) {
                0 -> listOf(null to 0f)
                1 -> listOf(videos[0] to 0f)
                2 -> listOf(videos[1] to 1f, videos[0] to -0.4f)
                else -> listOf(videos[1] to -1f, videos[2] to 1f, videos[0] to 0f)
            }
            cards.forEach { (video, side) ->
                Box(
                    Modifier
                        .offset((side * 32).dp, (kotlin.math.abs(side) * 6).dp)
                        .rotate(side * 13)
                        .size(60.dp, 76.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF2A2A2A)),
                    contentAlignment = Alignment.Center
                ) {
                    if (video == null) Icon(icon, null, tint = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.size(28.dp))
                    else AsyncImage(video.thumbnailUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
        }
        Text(name, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ListSheet(video: LibraryItem, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    var chosen by remember(video.id) { mutableStateOf<String?>(null) }
    FerroSheet(name = "video list", onDismiss = onDismiss) {
        Column(
            Modifier.fillMaxWidth().sheetScroll().imePadding().navigationBarsPadding().padding(horizontal = FerroSpace.ScreenHorizontal).padding(bottom = FerroSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(FerroSpace.Lg)
        ) {
            Text(video.title, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface, maxLines = 2, overflow = TextOverflow.Ellipsis)
            SavedListRow(video.url, chosen) { chosen = it }
            Button(
                {
                    onDismiss()
                    onSave(chosen ?: HqHost.app?.savedListOf(video.url).orEmpty())
                },
                Modifier.fillMaxWidth().height(48.dp).testTag("library_list_save"),
                shape = CircleShape
            ) { Text(AppText.t("Lưu", "Save")) }
        }
    }
}

@Composable
private fun NameDialog(old: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
    var name by remember(old) { mutableStateOf(old) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (old.isEmpty()) AppText.t("Danh sách mới", "New list") else AppText.t("Đổi tên danh sách", "Rename list")) },
        text = { OutlinedTextField(name, { name = it }, label = { Text(AppText.t("Tên danh sách", "List name")) }, singleLine = true, modifier = Modifier.testTag("library_name")) },
        confirmButton = {
            TextButton({ onDismiss(); onDone(name.trim()) }, Modifier.testTag("library_name_done"), enabled = name.isNotBlank()) { Text(AppText.t("Xong", "Done")) }
        },
        dismissButton = { TextButton(onDismiss) { Text(AppText.t("Hủy", "Cancel")) } }
    )
}
