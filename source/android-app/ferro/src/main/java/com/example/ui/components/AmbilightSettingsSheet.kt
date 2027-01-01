package com.example.ui.components

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.RestartAlt
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.model.AmbilightConfig
import com.example.ui.i18n.LocalFerroStrings
import com.example.ui.theme.AmberScheduled
import com.example.ui.theme.EmeraldSuccess
import com.example.ui.theme.MonoFontFamily
import kotlin.math.roundToInt

private enum class AmbilightTab {
    GENERAL,
    LIGHT,
    COLOR,
    PERFORMANCE
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AmbilightSettingsSheet(
    visible: Boolean,
    config: AmbilightConfig,
    savesPower: Boolean,
    onDismiss: () -> Unit,
    onConfigChange: (AmbilightConfig) -> Unit,
    onResetDefaults: () -> Unit
) {
    if (!visible) return
    val strings = LocalFerroStrings.current
    var activeTab by remember { mutableStateOf(AmbilightTab.GENERAL) }

    val statusText = when {
        !config.alEnabled -> strings.alStatusDisabled
        config.alSaveMode && savesPower -> strings.alStatusSaveModeStatic
        config.alSaveMode && !savesPower -> strings.alStatusRealtimeCharging
        else -> strings.alStatusRealtimeAlways
    }
    val statusColor = when {
        !config.alEnabled -> MaterialTheme.colorScheme.onSurfaceVariant
        config.alSaveMode && savesPower -> AmberScheduled
        else -> EmeraldSuccess
    }

    FerroSheet("Ambient Light", onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 16.dp)
                .testTag("ambilight_settings_sheet")
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = strings.alSheetTitle,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                }
                Switch(
                    checked = config.alEnabled,
                    onCheckedChange = { onConfigChange(config.copy(alEnabled = it)) },
                    modifier = Modifier.testTag("al_quick_toggle")
                )
            }

            Spacer(modifier = Modifier.height(4.dp))
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            Spacer(modifier = Modifier.height(12.dp))

            val tabs = listOf(
                AmbilightTab.GENERAL to strings.alTabGeneral,
                AmbilightTab.LIGHT to strings.alTabLight,
                AmbilightTab.COLOR to strings.alTabColor,
                AmbilightTab.PERFORMANCE to strings.alTabPerformance
            )
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(tabs) { (tab, label) ->
                    FilterChip(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        label = { Text(label) },
                        modifier = Modifier.testTag("al_tab_${tab.name.lowercase()}")
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))

            val list = rememberLazyListState()
            LazyColumn(
                state = list,
                modifier = Modifier
                    .sheetList(list)
                    .fillMaxWidth()
                    .height(340.dp),
                contentPadding = PaddingValues(vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                when (activeTab) {
                    AmbilightTab.GENERAL -> {
                        item {
                            AlSwitchRow(
                                title = strings.alSaveModeTitle,
                                subtitle = strings.alSaveModeHint,
                                checked = config.alSaveMode,
                                onCheckedChange = { onConfigChange(config.copy(alSaveMode = it)) }
                            )
                        }
                        item {
                            AlSwitchRow(
                                title = strings.alAutoCropTitle,
                                subtitle = strings.alAutoCropHint,
                                checked = config.autoCropBlackBars,
                                onCheckedChange = { onConfigChange(config.copy(autoCropBlackBars = it)) }
                            )
                        }
                        item {
                            AlSwitchRow(
                                title = strings.alNewUiTitle,
                                subtitle = strings.alNewUiHint,
                                checked = config.newUiPlayer,
                                onCheckedChange = { onConfigChange(config.copy(newUiPlayer = it)) }
                            )
                        }
                        if (config.newUiPlayer) {
                            item {
                                AlSliderRow(
                                    label = strings.alShadowSizeLabel,
                                    value = config.videoShadowSize,
                                    min = 0,
                                    max = 100,
                                    unit = "px",
                                    onValueChange = { onConfigChange(config.copy(videoShadowSize = it)) }
                                )
                            }
                            item {
                                AlSliderRow(
                                    label = strings.alShadowOpacityLabel,
                                    value = config.videoShadowOpacity,
                                    min = 0,
                                    max = 100,
                                    unit = "%",
                                    onValueChange = { onConfigChange(config.copy(videoShadowOpacity = it)) }
                                )
                            }
                        }
                        item {
                            OutlinedButton(
                                onClick = onResetDefaults,
                                shape = CircleShape,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Filled.RestartAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(strings.alResetDefaults)
                            }
                        }
                    }

                    AmbilightTab.LIGHT -> {
                        item {
                            AlSliderRow(strings.alBlurLabel, config.alBlur, 0, 100, "%") {
                                onConfigChange(config.copy(alBlur = it))
                            }
                        }
                        item {
                            AlSliderRow(strings.alEdgeLabel, config.alEdge, 2, 50, "%") {
                                onConfigChange(config.copy(alEdge = it))
                            }
                        }
                        item {
                            AlSliderRow(strings.alSpreadLabel, config.alSpread, 0, 400, "%") {
                                onConfigChange(config.copy(alSpread = it))
                            }
                        }
                        item {
                            AlSliderRow(strings.alFadeStartLabel, config.alSpreadFadeStart, -50, 100, "%") {
                                onConfigChange(config.copy(alSpreadFadeStart = it))
                            }
                        }
                        item {
                            AlSliderRow(strings.alFadeCurveLabel, config.alSpreadFadeCurve, 1, 100, "%") {
                                onConfigChange(config.copy(alSpreadFadeCurve = it))
                            }
                        }
                        item {
                            AlSliderRow(strings.alFrameFadingLabel, config.alFrameFading, 0, 100, "%") {
                                onConfigChange(config.copy(alFrameFading = it))
                            }
                        }
                        item {
                            AlSliderRow(strings.alFlickerReductionLabel, config.alFlickerReduction, 0, 100, "%") {
                                onConfigChange(config.copy(alFlickerReduction = it))
                            }
                        }
                        item {
                            AlSwitchRow(
                                title = strings.alFrameBlendingLabel,
                                subtitle = "",
                                checked = config.alFrameBlending,
                                onCheckedChange = { onConfigChange(config.copy(alFrameBlending = it)) }
                            )
                        }
                        item {
                            AlSliderRow(strings.alFrameBlendingSmoothLabel, config.alFrameBlendingSmoothness, 0, 100, "%") {
                                onConfigChange(config.copy(alFrameBlendingSmoothness = it))
                            }
                        }
                        item {
                            Text(
                                text = strings.alDirectionsTitle,
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                        item {
                            AlSwitchRow(strings.alDirTop, "", config.alDirTop) {
                                onConfigChange(config.copy(alDirTop = it))
                            }
                        }
                        item {
                            AlSwitchRow(strings.alDirRight, "", config.alDirRight) {
                                onConfigChange(config.copy(alDirRight = it))
                            }
                        }
                        item {
                            AlSwitchRow(strings.alDirBottom, "", config.alDirBottom) {
                                onConfigChange(config.copy(alDirBottom = it))
                            }
                        }
                        item {
                            AlSwitchRow(strings.alDirLeft, "", config.alDirLeft) {
                                onConfigChange(config.copy(alDirLeft = it))
                            }
                        }
                    }

                    AmbilightTab.COLOR -> {
                        item {
                            AlSliderRow(strings.alBrightnessLabel, config.alBrightness, 0, 200, "%") {
                                onConfigChange(config.copy(alBrightness = it))
                            }
                        }
                        item {
                            AlSliderRow(strings.alContrastLabel, config.alContrast, 0, 200, "%") {
                                onConfigChange(config.copy(alContrast = it))
                            }
                        }
                        item {
                            AlSliderRow(strings.alVibranceLabel, config.alVibrance, 0, 200, "%") {
                                onConfigChange(config.copy(alVibrance = it))
                            }
                        }
                        item {
                            AlSliderRow(strings.alSaturationLabel, config.alSaturation, 0, 200, "%") {
                                onConfigChange(config.copy(alSaturation = it))
                            }
                        }
                    }

                    AmbilightTab.PERFORMANCE -> {
                        item {
                            AlSliderRow(strings.alFpsLimitLabel, config.alFpsLimit, 1, 60, " fps") {
                                onConfigChange(config.copy(alFpsLimit = it))
                            }
                        }
                        item {
                            AlSwitchRow(
                                title = strings.alEnergySaverLabel,
                                subtitle = strings.alEnergySaverHint,
                                checked = config.alEnergySaver,
                                onCheckedChange = { onConfigChange(config.copy(alEnergySaver = it)) }
                            )
                        }
                        item {
                            AlSliderRow(strings.alDebandingLabel, config.alDebanding, 0, 100, "%") {
                                onConfigChange(config.copy(alDebanding = it))
                            }
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
        }
    }
}

@Composable
private fun AlSwitchRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable { onCheckedChange(!checked) }
            .padding(vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(text = title, style = MaterialTheme.typography.bodyMedium)
            if (subtitle.isNotBlank()) {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun AlSliderRow(
    label: String,
    value: Int,
    min: Int,
    max: Int,
    unit: String,
    onValueChange: (Int) -> Unit
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(text = label, style = MaterialTheme.typography.bodyMedium)
            Text(
                text = "$value$unit",
                fontFamily = MonoFontFamily,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.Bold
            )
        }
        FerroRoundedSlider(
            value = value.toFloat().coerceIn(min.toFloat(), max.toFloat()),
            onValueChange = { onValueChange(it.roundToInt().coerceIn(min, max)) },
            valueRange = min.toFloat()..max.toFloat()
        )
    }
}
