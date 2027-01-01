package com.example.ui.components

import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.core.AppText
import com.example.core.HqHost

/** The three pieces of the YoutubeRust logo, as player_tools.js draws them. */
private val R_BLOCKS = listOf(
    "M88.8 69.6 L171.2 117.2 L171.2 138.8 L157.2 146.9 L138.4 136.1 L152.5 128.0 L107.3 101.9 L107.3 110.0 L88.8 99.3 Z",
    "M88.8 108.3 L107.3 119.0 L107.3 127.1 L171.2 164.0 L171.2 185.6 L88.8 138.0 Z",
    "M88.8 147.0 L122.2 166.3 L88.8 185.6 Z"
).map { PathParser().parsePathString(it).toPath() }

private fun DrawScope.drawR(lit: (Int) -> Float) = withTransform({
    scale(size.width / 160f, size.height / 160f, androidx.compose.ui.geometry.Offset.Zero)
    translate(-50f, -47.6f)
}) {
    R_BLOCKS.forEachIndexed { i, block ->
        val on = lit(i)
        scale(0.94f + 0.09f * on, block.getBounds().center) { drawPath(block, Color.White, alpha = 0.2f + 0.8f * on) }
    }
}

private val PULSE = CubicBezierEasing(0.4f, 0f, 0.2f, 1f)
private const val PULSE_MS = 1050

/** The app's own sign for "loading": the pieces of the logo light up one after the other. */
@Composable
fun RLogoLoader(modifier: Modifier = Modifier) {
    val time by rememberInfiniteTransition(label = "loading")
        .animateFloat(0f, 1f, infiniteRepeatable(tween(PULSE_MS, easing = LinearEasing)), label = "loading")
    Canvas(modifier) {
        drawR { i ->
            val t = (time - i * 220f / PULSE_MS + 1f) % 1f
            when {
                t < 0.18f -> PULSE.transform(t / 0.18f)
                t < 0.30f -> 1f
                t < 0.62f -> 1f - PULSE.transform((t - 0.30f) / 0.32f)
                else -> 0f
            }
        }
    }
}

/** The R button at the left of the fullscreen player, with the entries of the web page's menu that make sense here. */
@Composable
fun RMenuButton(
    sourceLink: String?,
    isBookmarked: Boolean,
    autoCrop: Boolean,
    onInteracted: () -> Unit,
    onOpenSource: (String) -> Boolean,
    onToggleBookmark: () -> Unit,
    onDownload: () -> Unit,
    onToggleAutoCrop: () -> Unit,
    onOpenWebSheet: (String) -> Unit
) {
    var open by remember { mutableStateOf(false) }
    Box {
        val label = AppText.t("Công cụ YoutubeRust", "YoutubeRust tools")
        IconButton({ onInteracted(); open = true }, Modifier.testTag("fs_r_button").semantics { contentDescription = label }) {
            Canvas(Modifier.size(22.dp)) { drawR { 1f } }
        }
        DropdownMenu(
            expanded = open,
            onDismissRequest = { open = false },
            shape = RoundedCornerShape(12.dp),
            containerColor = Color(0xFF202020),
            border = BorderStroke(1.dp, Color(0xFF444444))
        ) {
            @Composable
            fun entry(text: String, tag: String, action: () -> Unit) = DropdownMenuItem(
                text = { Text(text, color = Color.White) },
                onClick = { open = false; onInteracted(); action() },
                modifier = Modifier.testTag(tag)
            )
            if (sourceLink != null) {
                entry(if (isBookmarked) AppText.t("Bỏ lưu video", "Remove saved video") else AppText.t("Lưu video", "Save video"), "r_menu_save", onToggleBookmark)
                entry(AppText.t("Tải xuống", "Download"), "r_menu_download", onDownload)
                if (HqHost.isYouTube(sourceLink)) entry(AppText.t("Về trang YouTube", "Back to the YouTube page"), "r_menu_page") { onOpenSource(sourceLink) }
            }
            entry(AppText.t("Lịch sử xem", "Watch history"), "r_menu_history") { onOpenWebSheet("history") }
            DropdownMenuItem(
                text = { Text(AppText.t("Tự động ẩn nền đen", "Auto-crop black bars"), color = Color.White) },
                trailingIcon = { Switch(autoCrop, onCheckedChange = null) },
                onClick = { onInteracted(); onToggleAutoCrop() },
                modifier = Modifier.testTag("r_menu_auto_crop")
            )
            entry(AppText.t("Cài đặt", "Settings"), "r_menu_settings") { onOpenWebSheet("home") }
        }
    }
}
