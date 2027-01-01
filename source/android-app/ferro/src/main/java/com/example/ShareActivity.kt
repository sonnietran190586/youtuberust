package com.example

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.core.FerroViewModel
import com.example.core.HqHost
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** The sheet for a link shared from another app, over that app. */
class ShareActivity : ComponentActivity() {
    private val viewModel: FerroViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null && !take(intent)) return finish()
        setContent {
            FerroSurroundings(viewModel) {
                val sheet by viewModel.quickAdd.collectAsStateWithLifecycle()
                AddLinkSheet(
                    viewModel, sheet,
                    onPlay = {
                        HqHost.playFromSheet(this, sheet)
                        finish()
                    }
                )
                // Saving and downloading close the sheet once they are written down, then say so
                LaunchedEffect(sheet.isVisible) {
                    if (sheet.isVisible) return@LaunchedEffect
                    viewModel.awaitDownloadsHandedOver()
                    withTimeoutOrNull(400L) { viewModel.uiState.first { it.snackbarMessage != null } }?.snackbarMessage?.let {
                        Toast.makeText(applicationContext, it, Toast.LENGTH_SHORT).show()
                    }
                    finish()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        take(intent)
    }

    private fun take(intent: Intent): Boolean {
        if (intent.action != Intent.ACTION_SEND) return false
        val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString().orEmpty()
        val opened = viewModel.handleSharedText(text)
        if (!opened) Toast.makeText(this, com.example.core.AppText.t("Không thấy liên kết nào", "No link found"), Toast.LENGTH_SHORT).show()
        return opened
    }
}
