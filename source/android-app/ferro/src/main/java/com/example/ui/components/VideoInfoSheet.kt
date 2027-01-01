package com.example.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.core.AppText
import com.example.ui.i18n.LocalPageStrings
import com.example.ui.theme.FerroGlassTextField
import com.example.ui.theme.FerroRadius
import com.example.ui.theme.FerroSpace
import com.example.ui.theme.onOneLine
import com.example.ui.theme.themed

/** The names and cover of a video, to be changed. Without a [description] there is no field for one. */
@Composable
fun VideoInfoSheet(
    key: String,
    title: String,
    author: String,
    thumbnailUrl: String,
    description: String?,
    onDismiss: () -> Unit,
    onSave: (title: String, author: String, thumbnailUrl: String, description: String) -> Unit
) {
    val text = LocalPageStrings.current
    var titleDraft by remember(key, title) { mutableStateOf(title) }
    var authorDraft by remember(key, author) { mutableStateOf(author) }
    var thumbDraft by remember(key, thumbnailUrl) { mutableStateOf(thumbnailUrl) }
    var descDraft by remember(key, description) { mutableStateOf(description.orEmpty()) }
    var writing by remember(key) { mutableStateOf<InfoField?>(null) }
    FerroSheet(name = "video info", onDismiss = onDismiss, containerColor = themed(Color(0xFF3D2C20), Color(0xFF1A1A1A))) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .sheetScroll()
                .imePadding()
                .navigationBarsPadding()
                .padding(horizontal = FerroSpace.ScreenHorizontal)
                .padding(bottom = FerroSpace.Xl),
            verticalArrangement = Arrangement.spacedBy(FerroSpace.Lg)
        ) {
            Text(text.editVideoInfo, style = MaterialTheme.typography.titleLarge, color = Color.White)
            LongTextField(titleDraft, text.titleField, "player_meta_title_input") { writing = InfoField.TITLE }
            FerroGlassTextField(
                value = authorDraft,
                onValueChange = { authorDraft = it },
                label = { Text(text.authorField) },
                wraps = true,
                shape = FerroRadius.MdShape,
                modifier = Modifier.fillMaxWidth().testTag("player_meta_author_input")
            )
            FerroGlassTextField(
                value = thumbDraft,
                onValueChange = { thumbDraft = it },
                label = { Text(text.coverUrlField) },
                wraps = true,
                shape = FerroRadius.MdShape,
                modifier = Modifier.fillMaxWidth().testTag("player_meta_thumb_input")
            )
            if (description != null) LongTextField(descDraft, text.description, "player_meta_description_input") { writing = InfoField.DESCRIPTION }
            Button(
                onClick = {
                    onDismiss()
                    onSave(titleDraft, authorDraft, thumbDraft, descDraft)
                },
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary),
                modifier = Modifier.fillMaxWidth().height(48.dp).testTag("player_meta_save_button")
            ) {
                Text(text.saveChanges, style = MaterialTheme.typography.labelLarge)
            }
        }
    }
    when (writing) {
        InfoField.TITLE -> WritingPage(text.titleField, titleDraft, { titleDraft = it.onOneLine() }) { writing = null }
        InfoField.DESCRIPTION -> WritingPage(text.description, descDraft, { descDraft = it }) { writing = null }
        null -> Unit
    }
}

private enum class InfoField { TITLE, DESCRIPTION }

/** Shows the start of a text that may be long. It is written on a page of its own, which a tap opens. */
@Composable
private fun LongTextField(value: String, label: String, tag: String, onOpen: () -> Unit) {
    Box {
        FerroGlassTextField(
            value = value,
            onValueChange = {},
            readOnly = true,
            label = { Text(label) },
            singleLine = false,
            maxLines = 3,
            shape = FerroRadius.MdShape,
            modifier = Modifier.fillMaxWidth().clearAndSetSemantics {}
        )
        Box(
            Modifier
                .matchParentSize()
                .clip(FerroRadius.MdShape)
                .clickable(onClickLabel = label, role = Role.Button, onClick = onOpen)
                .semantics { contentDescription = "$label: $value" }
                .testTag(tag)
        )
    }
}

/** The whole screen for one text. Leaving keeps what was written; only the sheet below saves it. */
@Composable
private fun WritingPage(label: String, value: String, onValueChange: (String) -> Unit, onDone: () -> Unit) {
    Dialog(onDismissRequest = onDone, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = FerroSpace.Lg)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onBackground, modifier = Modifier.weight(1f))
                    TextButton(onDone, Modifier.testTag("writing_done")) { Text(AppText.t("Xong", "Done")) }
                }
                FerroGlassTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = false,
                    shape = FerroRadius.MdShape,
                    modifier = Modifier.fillMaxWidth().weight(1f).padding(bottom = FerroSpace.Lg).testTag("writing_field")
                )
            }
        }
    }
}
