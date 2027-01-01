package com.example.ui.screens

import com.example.ui.components.ChoiceRow
import com.example.ui.components.OptionSheet
import com.example.ui.components.SwitchRow
import com.example.ui.components.ValueRow
import com.example.ui.components.RowDivider
import com.example.ui.components.SettingsGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.Row
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import com.example.core.FerroUiState
import com.example.core.SiteAccount
import com.example.data.local.GestureSettings
import com.example.data.local.StreamQuality
import com.example.data.model.VideoEffect
import com.example.ui.components.FerroRoundedSlider
import com.example.ui.i18n.LocalFerroStrings
import com.example.ui.i18n.LocalPageStrings
import com.example.ui.theme.FerroSpace
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

private enum class SettingsSheet { STREAM_QUALITY, VIDEO_EFFECT, THREADS, CONCURRENT, BANDWIDTH, ZONE, TOP_SPEED, HOLD_SPEED }

/** One line per setting: name on the left, current value on the right, choices in a sheet. */
@Composable
fun SettingsScreen(
    uiState: FerroUiState,
    onBack: () -> Unit = {},
    onThreadsChange: (Int) -> Unit,
    onMaxConcurrentChange: (Int) -> Unit,
    onSpeedLimitChange: (Int) -> Unit,
    onUpdateGestures: (GestureSettings) -> Unit = {},
    onVideoEffectChange: (VideoEffect) -> Unit = {},
    onStreamQualityChange: (StreamQuality) -> Unit = {},
    onBackgroundPlayChange: (Boolean) -> Unit = {},
    signedInAccounts: Set<SiteAccount> = emptySet(),
    bottomContentPadding: Dp
) {
    val strings = LocalFerroStrings.current
    val page = LocalPageStrings.current
    val settings = uiState.settings
    val g = settings.gestures
    val effectLabel = { e: VideoEffect ->
        when (e) {
            VideoEffect.OFF -> page.off
            VideoEffect.ENHANCE_LOW -> page.fxEnhanceLow
            VideoEffect.ENHANCE_MEDIUM -> page.fxEnhanceMedium
            VideoEffect.ENHANCE_HIGH -> page.fxEnhanceHigh
            VideoEffect.VIVID -> page.fxVivid
            VideoEffect.SHARPEN -> page.fxSharpen
        }
    }
    val qualityLabel = { q: StreamQuality ->
        when (q) {
            StreamQuality.AUTO -> page.qualityAuto
            StreamQuality.HIGHEST -> page.qualityHighest
            StreamQuality.P1080 -> "1080p"
            StreamQuality.P720 -> "720p"
            StreamQuality.P480 -> "480p"
            StreamQuality.P360 -> "360p"
        }
    }
    var sheet by rememberSaveable { mutableStateOf<SettingsSheet?>(null) }
    var account by rememberSaveable { mutableStateOf<SiteAccount?>(null) }

    val bandwidths = listOf(
        0 to strings.settingsBandwidthUnlimited,
        512 to "512 KB/s",
        2048 to "2 MB/s",
        5120 to "5 MB/s"
    )
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .testTag("settings_screen"),
        contentPadding = PaddingValues(
            start = FerroSpace.ScreenHorizontal,
            end = FerroSpace.ScreenHorizontal,
            top = FerroSpace.Lg,
            bottom = bottomContentPadding + FerroSpace.Xl
        ),
        verticalArrangement = Arrangement.spacedBy(FerroSpace.Xl)
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack, modifier = Modifier.testTag("settings_back_button")) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = strings.backContentDesc,
                        tint = MaterialTheme.colorScheme.onBackground
                    )
                }
                Text(
                    text = strings.settingsTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onBackground
                )
            }
        }

        item {
            SettingsGroup(page.accounts) {
                SiteAccount.entries.filter { it != SiteAccount.YOUTUBE }.forEachIndexed { index, site ->
                    if (index > 0) RowDivider()
                    ValueRow(
                        if (site.experimental) page.experimental(site.label) else site.label,
                        if (site in signedInAccounts) page.signedIn else page.notSignedIn,
                        "settings_account_${site.name.lowercase()}_row"
                    ) { account = site }
                }
            }
        }

        item {
            SettingsGroup(page.navVideo) {
                ValueRow(page.streamQuality, qualityLabel(settings.streamQuality), "settings_stream_quality_row") {
                    sheet = SettingsSheet.STREAM_QUALITY
                }
                RowDivider()
                ValueRow(page.videoEffect, effectLabel(settings.videoEffect), "settings_video_effect_row") {
                    sheet = SettingsSheet.VIDEO_EFFECT
                }
                RowDivider()
                SwitchRow(page.backgroundPlay, settings.backgroundPlay, onBackgroundPlayChange, "settings_background_play_switch")
            }
        }

        item {
            SettingsGroup(strings.settingsDownloadPerfTitle) {
                ValueRow(
                    strings.settingsDefaultThreadsLabel,
                    settings.defaultThreads.toString(),
                    "settings_threads_row"
                ) { sheet = SettingsSheet.THREADS }
                RowDivider()
                ValueRow(
                    strings.settingsMaxConcurrentLabel,
                    settings.maxConcurrentDownloads.toString(),
                    "settings_max_concurrent_row"
                ) { sheet = SettingsSheet.CONCURRENT }
                RowDivider()
                ValueRow(
                    strings.settingsBandwidthLimitLabel,
                    bandwidths.firstOrNull { it.first == settings.speedLimitKbps }?.second ?: "${settings.speedLimitKbps} KB/s",
                    "settings_bandwidth_row"
                ) { sheet = SettingsSheet.BANDWIDTH }
            }
        }

        item {
            SettingsGroup(page.gestures) {
                ValueRow(page.gestureZone, "${g.zonePercent}%", "settings_zone_row") { sheet = SettingsSheet.ZONE }
                RowDivider()
                SwitchRow(page.gestureBrightness, g.brightnessEnabled, { onUpdateGestures(g.copy(brightnessEnabled = it)) }, "settings_brightness_switch")
                RowDivider()
                SwitchRow(page.gestureVolume, g.volumeEnabled, { onUpdateGestures(g.copy(volumeEnabled = it)) }, "settings_volume_switch")
                RowDivider()
                ValueRow(
                    page.gestureTopSpeed,
                    if (g.topSpeedSwipeEnabled) times(g.topSpeedStep) else page.off,
                    "settings_top_speed_row"
                ) { sheet = SettingsSheet.TOP_SPEED }
                RowDivider()
                ValueRow(
                    page.gestureHoldSpeed,
                    if (g.bottomHoldSpeedEnabled) times(g.bottomHoldBaseSpeed) else page.off,
                    "settings_hold_speed_row"
                ) { sheet = SettingsSheet.HOLD_SPEED }
            }
        }

    }

    account?.let { AccountSheet(it, signedIn = it in signedInAccounts, onDismiss = { account = null }) }

    val close = { sheet = null }
    when (sheet) {
        null -> Unit
        SettingsSheet.STREAM_QUALITY -> OptionSheet(page.streamQuality, close) {
            StreamQuality.entries.forEach { q ->
                ChoiceRow(qualityLabel(q), settings.streamQuality == q, "settings_stream_quality_${q.name}") {
                    onStreamQualityChange(q); close()
                }
            }
        }
        SettingsSheet.VIDEO_EFFECT -> OptionSheet(page.videoEffect, close) {
            VideoEffect.entries.forEach { e ->
                ChoiceRow(effectLabel(e), settings.videoEffect == e, "settings_video_effect_${e.name}") {
                    onVideoEffectChange(e); close()
                }
            }
        }
        SettingsSheet.BANDWIDTH -> OptionSheet(strings.settingsBandwidthLimitLabel, close) {
            bandwidths.forEach { (kbps, label) ->
                ChoiceRow(label, settings.speedLimitKbps == kbps) { onSpeedLimitChange(kbps); close() }
            }
        }
        SettingsSheet.THREADS -> OptionSheet(strings.settingsDefaultThreadsLabel, close) {
            SliderValue(settings.defaultThreads.toString(), settings.defaultThreads.toFloat(), 1f..8f, 6) {
                onThreadsChange(it.roundToInt())
            }
        }
        SettingsSheet.CONCURRENT -> OptionSheet(strings.settingsMaxConcurrentLabel, close) {
            SliderValue(
                settings.maxConcurrentDownloads.toString(),
                settings.maxConcurrentDownloads.toFloat(),
                1f..4f,
                2,
                Modifier.testTag("settings_max_concurrent_slider")
            ) { onMaxConcurrentChange(it.roundToInt()) }
        }
        SettingsSheet.ZONE -> OptionSheet(page.gestureZone, close) {
            SliderValue("${g.zonePercent}%", g.zonePercent.toFloat(), 20f..50f, 5) {
                onUpdateGestures(g.copy(zonePercent = it.roundToInt().coerceIn(20, 50)))
            }
        }
        SettingsSheet.TOP_SPEED -> OptionSheet(page.gestureTopSpeed, close) {
            SwitchRow(page.on, g.topSpeedSwipeEnabled, { onUpdateGestures(g.copy(topSpeedSwipeEnabled = it)) }, "settings_top_speed_switch")
            if (g.topSpeedSwipeEnabled) {
                SheetLabel(page.gestureStep)
                listOf(0.05f, 0.10f, 0.25f).forEach { step ->
                    ChoiceRow(times(step), abs(g.topSpeedStep - step) < 0.005f) { onUpdateGestures(g.copy(topSpeedStep = step)) }
                }
            }
        }
        SettingsSheet.HOLD_SPEED -> OptionSheet(page.gestureHoldSpeed, close) {
            SwitchRow(page.on, g.bottomHoldSpeedEnabled, { onUpdateGestures(g.copy(bottomHoldSpeedEnabled = it)) }, "settings_hold_speed_switch")
            if (g.bottomHoldSpeedEnabled) {
                SheetLabel(page.gestureHoldBase)
                listOf(1.5f, 2.0f, 2.5f, 3.0f).forEach { speed ->
                    ChoiceRow(times(speed), abs(g.bottomHoldBaseSpeed - speed) < 0.01f) { onUpdateGestures(g.copy(bottomHoldBaseSpeed = speed)) }
                }
                SheetLabel(page.gestureHoldStep)
                listOf(0.25f, 0.50f, 1.00f).forEach { step ->
                    ChoiceRow(times(step), abs(g.bottomHoldSwipeStep - step) < 0.005f) { onUpdateGestures(g.copy(bottomHoldSwipeStep = step)) }
                }
            }
        }
    }
}

private fun times(value: Float): String =
    String.format(Locale.US, "%.2f", value).trimEnd('0').trimEnd('.') + "×"

@Composable
private fun SheetLabel(text: String) = Text(
    text,
    style = MaterialTheme.typography.labelLarge,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(start = FerroSpace.Lg, end = FerroSpace.Lg, top = FerroSpace.Lg, bottom = FerroSpace.Xs)
)

@Composable
private fun SliderValue(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    steps: Int,
    modifier: Modifier = Modifier,
    onChange: (Float) -> Unit
) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = FerroSpace.Lg, vertical = FerroSpace.Md),
        verticalArrangement = Arrangement.spacedBy(FerroSpace.Lg),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(label, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
        FerroRoundedSlider(value = value, onValueChange = onChange, valueRange = range, steps = steps, modifier = modifier)
    }
}
