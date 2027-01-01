package com.example.ui.components

import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import com.example.ui.i18n.LocalPageStrings

@Composable
internal fun ConfirmDelete(title: String, body: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val strings = LocalPageStrings.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(body) },
        confirmButton = {
            TextButton({ onConfirm(); onDismiss() }, Modifier.testTag("music_confirm_delete"), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                Text(strings.delete)
            }
        },
        dismissButton = { TextButton(onDismiss) { Text(strings.cancel) } }
    )
}

@Composable
fun PlaylistNameDialog(title: String, initial: String, onDismiss: () -> Unit, onSave: (String) -> Unit) {
    val strings = LocalPageStrings.current
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(name, { name = it }, singleLine = true, modifier = Modifier.testTag("playlist_name_input")) },
        confirmButton = {
            TextButton({ onSave(name); onDismiss() }, Modifier.testTag("playlist_name_save"), enabled = name.isNotBlank()) { Text(strings.save) }
        },
        dismissButton = { TextButton(onDismiss) { Text(strings.cancel) } }
    )
}
