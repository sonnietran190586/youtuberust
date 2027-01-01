package com.example.ui.components

import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.ui.i18n.LocalPageStrings
import com.example.ui.theme.CrimsonPrimaryLight
import com.example.ui.theme.FerroSpace
import dev.chrisbanes.haze.HazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Takes the place of the tabs, right above the list, while files are picked by holding one of them. */
@Composable
fun SelectionBar(
    count: Int, total: Int, glass: HazeState?, onSelectAll: (Boolean) -> Unit,
    onPlay: () -> Unit, onDelete: () -> Unit, onVault: (() -> Unit)?, modifier: Modifier = Modifier
) {
    val strings = LocalPageStrings.current
    Row(
        // As high as the tabs, so the list does not jump
        modifier.tabBand(glass).height(52.dp).padding(start = FerroSpace.Sm, end = FerroSpace.Lg).testTag("selection_bar"),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CompositionLocalProvider(LocalContentColor provides MaterialTheme.colorScheme.onSurface) {
            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onPlay, Modifier.weight(1f, fill = false).testTag("selection_play"), contentPadding = PaddingValues(horizontal = FerroSpace.Sm), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onSurface)) {
                    Icon(Icons.Rounded.PlayArrow, null)
                    Text(strings.playSelected, Modifier.padding(start = FerroSpace.Xs), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onDelete, Modifier.testTag("selection_delete")) { Icon(Icons.Rounded.DeleteOutline, strings.delete, tint = CrimsonPrimaryLight) }
                if (onVault != null) IconButton(onVault, Modifier.testTag("selection_vault")) { Icon(Icons.Rounded.Lock, "Vault") }
            }
            Column(Modifier.clickable { onSelectAll(count != total) }, horizontalAlignment = Alignment.End) {
                Text(strings.vaultSelectAll, style = MaterialTheme.typography.labelMedium, maxLines = 1)
                Text(strings.selectedCount(count), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            PickBox(count == total, onSelectAll, Modifier.semantics { contentDescription = strings.vaultSelectAll }.testTag("selection_all"))
        }
    }
}

/** The check box of the files that can be picked, in one column with the one that picks them all. */
@Composable
fun PickBox(checked: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(7.dp)
    Box(modifier.size(48.dp).toggleable(checked, role = Role.Checkbox, onValueChange = onChange), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(22.dp).then(
                if (checked) Modifier.background(MaterialTheme.colorScheme.primary, shape) else Modifier.border(2.dp, MaterialTheme.colorScheme.onSurfaceVariant, shape)
            ),
            contentAlignment = Alignment.Center
        ) { if (checked) Icon(Icons.Rounded.Check, null, Modifier.size(18.dp), tint = Color.White) }
    }
}

/** Removes files from the phone; Android 11+ asks its own single question for all of them. [onDone] runs whatever the answer. */
@Composable
fun rememberFileDeletion(onDone: () -> Unit): (List<Uri>) -> Unit {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { onDone() }
    return { files ->
        scope.launch {
            // One file that is already gone would make Android refuse the whole request
            val there = withContext(Dispatchers.IO) {
                files.filter { uri -> runCatching { resolver.query(uri, arrayOf(MediaStore.MediaColumns._ID), null, null, null)?.use { it.count > 0 } }.getOrNull() == true }
            }
            if (there.isNotEmpty() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching { MediaStore.createDeleteRequest(resolver, there) }
                    .onSuccess { ask.launch(IntentSenderRequest.Builder(it.intentSender).build()) }
                    .onFailure { onDone() }
            } else {
                withContext(Dispatchers.IO) { there.forEach { runCatching { resolver.delete(it, null, null) } } }
                onDone()
            }
        }
    }
}
