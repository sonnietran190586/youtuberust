package com.example.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.data.model.ActiveEqualizer
import com.example.data.model.AudioEffects
import com.example.data.model.CompressorSettings
import com.example.data.model.ConvolverSpace
import com.example.data.model.CrossfeedMode
import com.example.data.model.DdcProfile
import com.example.data.model.EffectChoice
import com.example.data.model.EqualizerConfig
import com.example.data.model.EqualizerPreset
import com.example.data.model.ExtraEffect
import com.example.data.model.ExtraGroup
import com.example.data.model.ReverbRoom
import com.example.ui.i18n.AppLanguage
import com.example.ui.i18n.LocalFerroStrings
import com.example.ui.i18n.LocalPageStrings
import com.example.ui.theme.FerroSpace
import com.example.ui.theme.MonoFontFamily
import kotlin.math.roundToInt
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MenuAnchorType
import androidx.compose.runtime.remember

/** Equalizer settings. [active] is false when the current audio does not pass through the effects. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EqualizerSheet(
    visible: Boolean,
    equalizer: ActiveEqualizer,
    active: Boolean,
    onDismiss: () -> Unit,
    onConfigChange: (EqualizerConfig) -> Unit,
    onForgetOwn: () -> Unit,
    onUseForAll: () -> Unit,
    /** Which page shows the sheet, for its log. */
    page: String = ""
) {
    if (!visible) return
    val config = equalizer.config
    val pageStrings = LocalPageStrings.current
    FerroSheet("EQ on $page", onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = FerroSpace.Lg)
                .testTag("equalizer_sheet"),
            verticalArrangement = Arrangement.spacedBy(FerroSpace.Sm)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(FerroSpace.Sm),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(FerroIcons.Equalizer, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(20.dp))
                Text(
                    text = pageStrings.eqTitle,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                Switch(
                    checked = config.enabled,
                    onCheckedChange = { onConfigChange(config.copy(enabled = it)) },
                    modifier = Modifier.testTag("eq_toggle")
                )
            }
            if (!active) {
                Text(
                    text = pageStrings.eqInactive,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (equalizer.isOwn) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = pageStrings.eqOwn,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onForgetOwn, Modifier.testTag("eq_forget_own")) { Text(pageStrings.eqForgetOwn) }
                    TextButton(onUseForAll, Modifier.testTag("eq_use_for_all")) { Text(pageStrings.eqUseForAll) }
                }
            }
            var tab by rememberSaveable { mutableIntStateOf(0) }
            TabRow(selectedTabIndex = tab, containerColor = Color.Transparent, contentColor = MaterialTheme.colorScheme.primary) {
                listOf(pageStrings.eqTabBands, pageStrings.eqTabEffects).forEachIndexed { index, title ->
                    Tab(
                        selected = tab == index,
                        onClick = { tab = index },
                        text = { Text(title) },
                        modifier = Modifier.testTag("eq_tab_$index")
                    )
                }
            }
            val list = remember(tab) { LazyListState() }
            if (tab == 0) {
                BandsPage(config, Modifier.sheetList(list), list, onConfigChange)
            } else {
                // Changing an effect turns the whole chain on.
                EffectsPage(config.effects, Modifier.sheetList(list), list) { onConfigChange(config.copy(enabled = true, effects = it)) }
            }
        }
    }
}

@Composable
private fun BandsPage(config: EqualizerConfig, modifier: Modifier, list: LazyListState, onConfigChange: (EqualizerConfig) -> Unit) {
    val vietnamese = LocalFerroStrings.current.language == AppLanguage.VI
    ChoiceDropdown(
        tag = "eq_preset",
        names = EqualizerPreset.entries.map { if (vietnamese) it.vi else it.en },
        selected = EqualizerPreset.entries.indexOfFirst { it.gainsDb == config.gainsDb },
        fallback = LocalPageStrings.current.eqCustom
    ) { onConfigChange(config.copy(enabled = true, gainsDb = EqualizerPreset.entries[it].gainsDb)) }
    LazyColumn(
        modifier = modifier.fillMaxWidth().height(340.dp),
        state = list,
        contentPadding = PaddingValues(vertical = FerroSpace.Sm)
    ) {
        items(EqualizerConfig.FREQUENCIES_HZ.size) { band ->
            val hz = EqualizerConfig.FREQUENCIES_HZ[band]
            val gain = config.gainsDb[band]
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = hertz(hz),
                    style = MaterialTheme.typography.labelMedium,
                    modifier = Modifier.width(60.dp)
                )
                FerroRoundedSlider(
                    value = gain,
                    onValueChange = {
                        // Half-decibel steps; moving a band turns the equalizer on.
                        onConfigChange(config.withBand(band, (it * 2).roundToInt() / 2f).copy(enabled = true))
                    },
                    valueRange = -EqualizerConfig.MAX_GAIN_DB..EqualizerConfig.MAX_GAIN_DB,
                    modifier = Modifier.weight(1f).testTag("eq_band_$hz")
                )
                Text(
                    text = (if (gain > 0) "+" else "") + gain.toString().removeSuffix(".0"),
                    fontFamily = MonoFontFamily,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(48.dp)
                )
            }
        }
    }
}

@Composable
private fun EffectsPage(effects: AudioEffects, modifier: Modifier, list: LazyListState, onChange: (AudioEffects) -> Unit) {
    val text = LocalPageStrings.current
    val vietnamese = LocalFerroStrings.current.language == AppLanguage.VI
    LazyColumn(
        modifier = modifier.fillMaxWidth().height(396.dp).testTag("eq_effects"),
        state = list,
        contentPadding = PaddingValues(vertical = FerroSpace.Sm),
        verticalArrangement = Arrangement.spacedBy(FerroSpace.Sm)
    ) {
        item {
            SliderEffect("bass", text.fxBass, effects.bassDb, AudioEffects.DEFAULT_BASS_DB, AudioEffects.BASS_DB, 0.5f, { "+${it.short()} dB" }) {
                onChange(effects.copy(bassDb = it))
            }
        }
        item {
            SliderEffect("tube", text.fxTube, effects.tubeDb, AudioEffects.DEFAULT_TUBE_DB, AudioEffects.TUBE_DB, 0.5f, { "${it.short()} dB" }) {
                onChange(effects.copy(tubeDb = it))
            }
        }
        item {
            CompressorEffect(effects.compressor) { onChange(effects.copy(compressor = it)) }
        }
        item {
            SliderEffect("widening", text.fxWidening, effects.widening, AudioEffects.DEFAULT_WIDENING, AudioEffects.WIDENING, 0.01f, { "${(it * 100).roundToInt()}%" }) {
                onChange(effects.copy(widening = it))
            }
        }
        item {
            ChoiceEffect("reverb", text.fxReverb, effects.reverb, ReverbRoom.entries) { onChange(effects.copy(reverb = it)) }
        }
        item {
            ChoiceEffect("crossfeed", text.fxCrossfeed, effects.crossfeed, CrossfeedMode.entries) { onChange(effects.copy(crossfeed = it)) }
        }
        item {
            ChoiceEffect("convolver", text.fxConvolver, effects.convolver, ConvolverSpace.entries) { onChange(effects.copy(convolver = it)) }
        }
        item {
            ChoiceEffect("ddc", text.fxDdc, effects.ddc, DdcProfile.entries) { onChange(effects.copy(ddc = it)) }
        }
        item {
            GraphicEqEffect(effects.graphicEq) { onChange(effects.copy(graphicEq = it)) }
        }
        ExtraGroup.entries.forEach { group ->
            item(key = group.name) {
                Text(
                    text = if (vietnamese) group.vi else group.en,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(top = FerroSpace.Sm)
                )
            }
            items(ExtraEffect.entries.filter { it.group == group }, key = { it.name }) { extra ->
                ExtraRow(extra, effects.extras[extra], vietnamese) { onChange(effects.withExtra(extra, it)) }
            }
        }
    }
}

private fun Float.short() = toString().removeSuffix(".0")

@Composable
private fun EffectHeader(tag: String, title: String, on: Boolean, onToggle: (Boolean) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = on, onCheckedChange = onToggle, modifier = Modifier.testTag("fx_$tag"))
    }
}

@Composable
private fun SliderEffect(
    tag: String,
    title: String,
    value: Float?,
    default: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    label: (Float) -> String,
    onChange: (Float?) -> Unit
) {
    Column {
        EffectHeader(tag, title, value != null) { onChange(if (it) default else null) }
        if (value != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                FerroRoundedSlider(
                    value = value,
                    onValueChange = { onChange(snap(it, step, range)) },
                    valueRange = range,
                    modifier = Modifier.weight(1f).testTag("fx_${tag}_slider")
                )
                Text(
                    text = label(value),
                    fontFamily = MonoFontFamily,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.primary,
                    textAlign = TextAlign.End,
                    modifier = Modifier.width(72.dp)
                )
            }
        }
    }
}

@Composable
private fun ExtraRow(extra: ExtraEffect, values: List<Float>?, vietnamese: Boolean, onChange: (List<Float>?) -> Unit) {
    Column {
        EffectHeader(extra.core, if (vietnamese) extra.vi else extra.en, values != null) { onChange(if (it) extra.defaults else null) }
        if (values == null) return@Column
        extra.settings.forEachIndexed { index, setting ->
            val label = if (vietnamese) setting.vi else setting.en
            fun change(value: Float) = onChange(values.toMutableList().also { it[index] = value })
            if (setting.choices == null) {
                LabelledSlider(label, values[index], setting.range, setting.step, { "${it.short()} ${setting.unit}".trim() }, ::change)
            } else {
                Text(label, style = MaterialTheme.typography.labelMedium)
                if (setting.choices.size > MAX_CHIPS) {
                    ChoiceDropdown("fx_${extra.core}_$index", setting.choices.map { if (vietnamese) it.vi else it.en }, values[index].roundToInt()) { change(it.toFloat()) }
                } else LazyRow(horizontalArrangement = Arrangement.spacedBy(FerroSpace.Sm)) {
                    itemsIndexed(setting.choices) { number, choice ->
                        FilterChip(
                            selected = values[index].roundToInt() == number,
                            onClick = { change(number.toFloat()) },
                            label = { Text(if (vietnamese) choice.vi else choice.en) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CompressorEffect(value: CompressorSettings?, onChange: (CompressorSettings?) -> Unit) {
    val text = LocalPageStrings.current
    Column {
        EffectHeader("compressor", text.fxCompressor, value != null) { onChange(if (it) CompressorSettings() else null) }
        if (value != null) {
            Text(
                text = text.fxCompressorHint,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            CompressorSettings.FREQUENCIES_HZ.forEachIndexed { index, hz ->
                LabelledSlider(hertz(hz), value.amounts[index], CompressorSettings.AMOUNT, 0.1f, { it.short() }) {
                    onChange(value.withAmount(index, it))
                }
            }
            LabelledSlider(text.fxTime, value.time, CompressorSettings.TIME, 0.01f, { "%.2f s".format(it) }) { onChange(value.copy(time = it)) }
            LabelledSlider(
                text.fxDetail, value.detail.toFloat(),
                CompressorSettings.DETAIL.first.toFloat()..CompressorSettings.DETAIL.last.toFloat(), 1f, { it.short() }
            ) { onChange(value.copy(detail = it.roundToInt())) }
        }
    }
}

@Composable
private fun LabelledSlider(
    label: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    step: Float,
    format: (Float) -> String,
    onChange: (Float) -> Unit
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.labelMedium, modifier = Modifier.width(96.dp))
        FerroRoundedSlider(
            value = value,
            onValueChange = { onChange(snap(it, step, range)) },
            valueRange = range,
            modifier = Modifier.weight(1f)
        )
        Text(
            text = format(value),
            fontFamily = MonoFontFamily,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.primary,
            textAlign = TextAlign.End,
            modifier = Modifier.width(72.dp)
        )
    }
}

/** The nearest multiple of [step], without float noise such as 0.70000005. */
private fun snap(value: Float, step: Float, range: ClosedFloatingPointRange<Float>): Float =
    ((value / step).roundToInt() * step.toDouble() * 1000).roundToInt().div(1000f).coerceIn(range)

private fun hertz(hz: Int) = if (hz >= 1000) "${(hz / 1000f).short()} kHz" else "$hz Hz"

@Composable
private fun <T : EffectChoice> ChoiceEffect(tag: String, title: String, value: T?, choices: List<T>, onChange: (T?) -> Unit) {
    val vietnamese = LocalFerroStrings.current.language == AppLanguage.VI
    Column {
        EffectHeader(tag, title, value != null) { onChange(if (it) choices.first() else null) }
        if (value != null && choices.size > MAX_CHIPS) {
            ChoiceDropdown("fx_${tag}_choice", choices.map { if (vietnamese) it.vi else it.en }, choices.indexOf(value)) { onChange(choices[it]) }
        } else if (value != null) {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(FerroSpace.Sm)) {
                items(choices) { choice ->
                    FilterChip(
                        selected = choice == value,
                        onClick = { onChange(choice) },
                        label = { Text(if (vietnamese) choice.vi else choice.en) }
                    )
                }
            }
        }
    }
}

@Composable
private fun GraphicEqEffect(value: String?, onChange: (String?) -> Unit) {
    val text = LocalPageStrings.current
    Column {
        EffectHeader("graphic_eq", text.fxGraphicEq, value != null) { onChange(if (it) AudioEffects.DEFAULT_GRAPHIC_EQ else null) }
        if (value != null) {
            var draft by rememberSaveable(value) { mutableStateOf(value) }
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                supportingText = { Text(text.fxGraphicEqHint) },
                textStyle = MaterialTheme.typography.bodySmall,
                maxLines = 4,
                modifier = Modifier.fillMaxWidth().testTag("fx_graphic_eq_text")
            )
            TextButton(onClick = { onChange(draft) }, enabled = draft != value) { Text(text.fxApply) }
        }
    }
}

/** Longer lists than this are picked from a menu; swiping sideways through them is slow. */
private const val MAX_CHIPS = 6

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ChoiceDropdown(tag: String, names: List<String>, selected: Int, fallback: String = "", onSelect: (Int) -> Unit) {
    var isOpen by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = isOpen, onExpandedChange = { isOpen = it }) {
        OutlinedTextField(
            value = names.getOrElse(selected) { fallback },
            onValueChange = {},
            readOnly = true,
            singleLine = true,
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(isOpen) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable).testTag(tag)
        )
        ExposedDropdownMenu(expanded = isOpen, onDismissRequest = { isOpen = false }) {
            names.forEachIndexed { index, name ->
                DropdownMenuItem(
                    text = { Text(name, color = if (index == selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface) },
                    onClick = { isOpen = false; onSelect(index) },
                    modifier = Modifier.testTag("${tag}_$index")
                )
            }
        }
    }
}
