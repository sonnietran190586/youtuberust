package com.example.ui.components

import com.example.core.HqHost
import com.example.core.ParsedYtDlpFormat
import com.example.core.QuickAddFormats
import com.example.ui.i18n.LocalPageStrings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.core.QuickAddSheetState
import com.example.data.model.CutRangeValidator
import com.example.data.model.MediaKind
import com.example.ui.i18n.LocalFerroStrings
import com.example.ui.theme.CrimsonPrimaryLight
import com.example.ui.theme.CrimsonPrimary
import com.example.ui.theme.FerroGlass
import com.example.ui.theme.FerroGlassTextField
import com.example.ui.theme.FerroRadius
import com.example.ui.theme.FerroSpace

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuickAddDownloadSheet(
    state: QuickAddSheetState,
    onDismiss: () -> Unit,
    onUrlChange: (String, Boolean) -> Unit,
    onTitleChange: (String) -> Unit,
    onResetTitle: () -> Unit,
    onDescriptionChange: (String) -> Unit = {},
    onFileNameChange: (String) -> Unit = {},
    onResetFileName: () -> Unit = {},
    onProbeClick: () -> Unit,
    onMediaKindChange: (MediaKind) -> Unit,
    onSelectFormatId: (String?) -> Unit = {},
    onSelectAudioFormatId: (String?) -> Unit = {},
    onThreadsChange: (Int) -> Unit,
    onEnableCutChange: (Boolean) -> Unit,
    onCutStartChange: (String) -> Unit,
    onCutEndChange: (String) -> Unit,
    onSubmitDownload: () -> Unit,
    onStreamLive: () -> Unit = {},
    onSaveLink: () -> Unit = {},
    onSavedListChange: (String) -> Unit = {},
    onOpenLocalFileClick: () -> Unit
) {
    if (!state.isVisible) return

    val strings = LocalFerroStrings.current
    val clipboard = LocalClipboardManager.current
    var optionsExpanded by remember(state.isVisible) { mutableStateOf(false) }

    val glassSurfaceColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.58f)
    val glassBorderStroke = FerroGlass.hairline()
    val glassFieldColors = OutlinedTextFieldDefaults.colors(
        focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.80f),
        unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.52f),
        focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.72f),
        unfocusedBorderColor = MaterialTheme.colorScheme.outline.copy(alpha = 0.55f),
        focusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        unfocusedLabelColor = MaterialTheme.colorScheme.onSurfaceVariant,
        cursorColor = MaterialTheme.colorScheme.primary
    )

    FerroSheet(
        name = "add link",
        onDismiss = onDismiss,
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.96f),
        scrimColor = Color.Black.copy(alpha = 0.52f),
        dragHandle = {
            Box(
                modifier = Modifier
                    .padding(top = 12.dp, bottom = 6.dp)
                    .size(width = 38.dp, height = 4.dp)
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.35f))
            )
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .sheetScroll()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = FerroSpace.ScreenHorizontal)
                .padding(top = FerroSpace.Sm, bottom = FerroSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(FerroSpace.Lg)
        ) {
            // Sheet Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = strings.quickAddTitle,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Surface(
                    onClick = onDismiss,
                    shape = CircleShape,
                    color = Color.White.copy(alpha = 0.09f),
                    modifier = Modifier.size(34.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            // Glass URL Input Field
            FerroGlassTextField(
                value = state.urlInput,
                onValueChange = { onUrlChange(it, false) },
                label = { Text(strings.quickAddUrlLabel) },
                singleLine = true,
                shape = FerroRadius.MdShape,
                trailingIcon = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(end = 4.dp)
                    ) {
                        IconButton(
                            onClick = {
                                val pasted = clipboard.getText()?.text.orEmpty().trim()
                                if (pasted.isNotBlank()) onUrlChange(pasted, true)
                            },
                            modifier = Modifier.testTag("sheet_paste_url_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.ContentPaste,
                                contentDescription = strings.quickAddPasteDesc,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(20.dp)
                            )
                        }
                        IconButton(
                            onClick = onProbeClick,
                            modifier = Modifier.testTag("sheet_probe_url_button")
                        ) {
                            if (state.isProbing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Filled.Search,
                                    contentDescription = strings.quickAddProbeDesc,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quick_add_url_input")
            )

            // Probed Thumbnail & Title Preview Card
            val hasThumbnail = state.thumbnailUrl.startsWith("http")
            val hasTitle = state.titleInput.isNotBlank()
            if (hasThumbnail || hasTitle) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = glassSurfaceColor,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column {
                        if (hasThumbnail) {
                            MediaThumbnailBox(
                                mediaKind = state.mediaKind,
                                thumbnailUrl = state.thumbnailUrl,
                                badgeText = state.probedAuthor.takeIf { it.isNotBlank() && it != "Unknown" },
                                badgeColor = MaterialTheme.colorScheme.primary,
                                durationText = if (state.probedDurationMs > 0L) {
                                    CutRangeValidator.formatTimestamp(state.probedDurationMs)
                                } else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("quick_add_thumbnail_preview")
                            )
                        }
                        if (hasTitle) {
                            Text(
                                text = state.titleInput,
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(
                                    horizontal = FerroSpace.Lg,
                                    vertical = FerroSpace.Md
                                )
                            )
                        }
                    }
                }
            }

            // Always-visible Title & Description inputs (no expand needed)
            FerroGlassTextField(
                value = state.titleInput,
                onValueChange = onTitleChange,
                label = { Text(strings.quickAddTitleInputLabel) },
                wraps = true,
                shape = FerroRadius.MdShape,
                trailingIcon = if (state.isTitleUserEdited && state.originalProbedTitle.isNotBlank()) {
                    {
                        IconButton(onClick = onResetTitle) {
                            Icon(
                                imageVector = Icons.Filled.RestartAlt,
                                contentDescription = strings.quickAddResetTitle,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                } else null,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quick_add_title_textfield")
            )

            FerroGlassTextField(
                value = state.descriptionInput,
                onValueChange = onDescriptionChange,
                label = { Text(LocalPageStrings.current.description) },
                singleLine = false,
                maxLines = 4,
                shape = FerroRadius.MdShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("quick_add_description_textfield")
            )

            // Probe Error Pill
            if (!state.probeError.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = CrimsonPrimary.copy(alpha = 0.12f),
                    border = BorderStroke(0.5.dp, CrimsonPrimary.copy(alpha = 0.34f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = state.probeError,
                        style = MaterialTheme.typography.bodySmall,
                        color = CrimsonPrimaryLight,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                    )
                }
            }

            // Picture and sound to download, once yt-dlp has listed them
            val pictures = remember(state.availableFormats) { QuickAddFormats.pictures(state.availableFormats) }
            val sounds = remember(state.availableFormats) { QuickAddFormats.sounds(state.availableFormats) }
            val picture = pictures.firstOrNull { it.formatId == state.selectedFormatId }
            if (state.mediaKind == MediaKind.VIDEO && pictures.isNotEmpty()) {
                FormatRow(
                    title = LocalPageStrings.current.pictureQuality,
                    formats = pictures,
                    label = QuickAddFormats::pictureLabel,
                    selectedId = state.selectedFormatId,
                    onSelect = onSelectFormatId,
                    modifier = Modifier.testTag("quick_add_picture_quality")
                )
            }
            // A picture that already holds its sound leaves nothing to choose
            if (sounds.isNotEmpty() && (state.mediaKind == MediaKind.AUDIO || picture?.hasAudio != true)) {
                FormatRow(
                    title = LocalPageStrings.current.soundQuality,
                    formats = sounds,
                    label = QuickAddFormats::soundLabel,
                    selectedId = state.selectedAudioFormatId,
                    onSelect = onSelectAudioFormatId,
                    modifier = Modifier.testTag("quick_add_sound_quality")
                )
            }

            // Collapsible Options Glass Card (seamless borderless tonal surface)
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = glassSurfaceColor,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    val kindBadge = if (state.mediaKind == MediaKind.VIDEO) "Video" else "Audio"
                    val summaryLabel = buildString {
                        append(kindBadge)
                        if (state.enableCutRange) {
                            append(" • A–B")
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(20.dp))
                            .clickable { optionsExpanded = !optionsExpanded }
                            .padding(FerroSpace.Lg)
                            .testTag("quick_add_options_toggle"),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (optionsExpanded) LocalPageStrings.current.downloadOptions + " ▴" else LocalPageStrings.current.downloadOptions + " ▾",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (!optionsExpanded) {
                            Text(
                                text = summaryLabel,
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(start = 12.dp)
                            )
                        }
                    }

                    AnimatedVisibility(
                        visible = optionsExpanded,
                        enter = expandVertically() + fadeIn(),
                        exit = shrinkVertically() + fadeOut()
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                            verticalArrangement = Arrangement.spacedBy(16.dp)
                        ) {
                            // Download Filename (editable)
                            FerroGlassTextField(
                                value = state.fileNameInput,
                                onValueChange = onFileNameChange,
                                label = { Text(LocalPageStrings.current.downloadFileName) },
                                placeholder = { Text(state.titleInput.ifBlank { "YoutubeRust Media" }) },
                                wraps = true,
                                shape = FerroRadius.MdShape,
                                trailingIcon = if (state.isFileNameUserEdited) {
                                    {
                                        IconButton(onClick = onResetFileName) {
                                            Icon(
                                                imageVector = Icons.Filled.RestartAlt,
                                                contentDescription = LocalPageStrings.current.restoreFileName,
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(18.dp)
                                            )
                                        }
                                    }
                                } else null,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("quick_add_filename_textfield")
                            )

                            // Video / Audio Segmented Glass Toggle
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = Color.White.copy(alpha = 0.06f),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(4.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                                ) {
                                    GlassSegmentPill(
                                        label = strings.quickAddVideoChip,
                                        selected = state.mediaKind == MediaKind.VIDEO,
                                        onClick = { onMediaKindChange(MediaKind.VIDEO) },
                                        modifier = Modifier.weight(1f)
                                    )
                                    GlassSegmentPill(
                                        label = strings.quickAddAudioChip,
                                        selected = state.mediaKind == MediaKind.AUDIO,
                                        onClick = { onMediaKindChange(MediaKind.AUDIO) },
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }

                            // A–B Cut Toggle & Inputs
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(end = 12.dp),
                                    verticalArrangement = Arrangement.spacedBy(FerroSpace.Xs)
                                ) {
                                    Text(
                                        text = strings.quickAddEnableCutTitle,
                                        style = MaterialTheme.typography.titleSmall,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    Text(
                                        text = strings.quickAddEnableCutSubtitle,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Switch(
                                    checked = state.enableCutRange,
                                    onCheckedChange = onEnableCutChange
                                )
                            }

                            AnimatedVisibility(
                                visible = state.enableCutRange,
                                enter = expandVertically() + fadeIn(),
                                exit = shrinkVertically() + fadeOut()
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    FerroGlassTextField(
                                        value = state.cutStartSec,
                                        onValueChange = onCutStartChange,
                                        label = { Text(strings.quickAddCutStartLabel) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        singleLine = true,
                                        shape = FerroRadius.MdShape,
                                        modifier = Modifier.weight(1f)
                                    )
                                    FerroGlassTextField(
                                        value = state.cutEndSec,
                                        onValueChange = onCutEndChange,
                                        label = { Text(strings.quickAddCutEndLabel) },
                                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                        singleLine = true,
                                        shape = FerroRadius.MdShape,
                                        modifier = Modifier.weight(1f)
                                    )
                                }
                            }
                        }
                    }
                }
            }

            SavedListRow(url = state.urlInput, chosen = state.savedList, onChoose = onSavedListChange)

            // Balanced 3-Button Action Bar (Xem | Lưu | Tải về)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = FerroSpace.Xs),
                horizontalArrangement = Arrangement.spacedBy(FerroSpace.Sm)
            ) {
                OutlinedButton(
                    onClick = onStreamLive,
                    enabled = state.readyToPlay,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = if (state.readyToPlay) 0.75f else 0.25f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("quick_add_stream_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.PlayArrow,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = LocalPageStrings.current.watch,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                OutlinedButton(
                    onClick = onSaveLink,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    colors = ButtonDefaults.outlinedButtonColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.72f),
                        contentColor = MaterialTheme.colorScheme.onSurface
                    ),
                    border = BorderStroke(0.5.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.75f)),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("quick_add_save_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.BookmarkBorder,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = LocalPageStrings.current.save,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Button(
                    onClick = onSubmitDownload,
                    enabled = state.readyToPlay,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    ),
                    elevation = ButtonDefaults.buttonElevation(
                        defaultElevation = 2.dp,
                        pressedElevation = 0.dp
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(48.dp)
                        .testTag("quick_add_submit_button")
                ) {
                    Icon(
                        imageVector = Icons.Filled.Download,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = LocalPageStrings.current.download,
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}

@Composable
private fun GlassSegmentPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(10.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.96f)
        } else {
            Color.Transparent
        },
        modifier = modifier.height(40.dp)
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.padding(horizontal = 10.dp)
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) {
                    MaterialTheme.colorScheme.onSurface
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun FormatRow(
    title: String,
    formats: List<ParsedYtDlpFormat>,
    label: (ParsedYtDlpFormat) -> String,
    selectedId: String?,
    onSelect: (String?) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(FerroSpace.Sm)) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(FerroSpace.Sm)) {
            item {
                GlassFormatChip(LocalPageStrings.current.qualityDefault, selected = selectedId == null) { onSelect(null) }
            }
            items(formats, key = { it.formatId }) { format ->
                GlassFormatChip(label(format), selected = selectedId == format.formatId) { onSelect(format.formatId) }
            }
        }
    }
}

/** Which of the user's lists of saved videos the link goes to; a new one is named right here. */
@Composable
internal fun SavedListRow(url: String, chosen: String?, onChoose: (String) -> Unit) {
    val text = LocalPageStrings.current
    val lists = remember { HqHost.app?.savedLists().orEmpty() }
    val selected = chosen ?: remember(url) { HqHost.app?.savedListOf(url.trim()).orEmpty() }
    var naming by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(FerroSpace.Sm)) {
        Text(
            text = text.savedList,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        LazyRow(horizontalArrangement = Arrangement.spacedBy(FerroSpace.Sm), modifier = Modifier.testTag("quick_add_lists")) {
            item {
                GlassFormatChip("+ " + text.newList, selected = naming) {
                    naming = !naming
                    onChoose("")
                }
            }
            item { GlassFormatChip(text.noList, selected = !naming && selected.isEmpty()) { naming = false; onChoose("") } }
            items(lists) { name ->
                GlassFormatChip(name, selected = !naming && selected == name) { naming = false; onChoose(name) }
            }
        }
        if (naming) {
            FerroGlassTextField(
                value = chosen.orEmpty(),
                onValueChange = onChoose,
                label = { Text(text.newList) },
                singleLine = true,
                shape = FerroRadius.MdShape,
                modifier = Modifier.fillMaxWidth().testTag("quick_add_new_list")
            )
        }
    }
}

@Composable
private fun GlassFormatChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    Surface(
        onClick = onClick,
        shape = CircleShape,
        color = if (selected) {
            MaterialTheme.colorScheme.primary.copy(alpha = 0.22f)
        } else {
            Color.White.copy(alpha = 0.07f)
        }
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            color = if (selected) {
                MaterialTheme.colorScheme.onSurface
            } else {
                MaterialTheme.colorScheme.onSurfaceVariant
            },
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 9.dp)
        )
    }
}
