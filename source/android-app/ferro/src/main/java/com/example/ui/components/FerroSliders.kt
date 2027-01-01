package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * Clean rounded-capsule Slider without Material3 1.3's tall vertical bar thumb.
 * Both ends of the active and inactive tracks are fully rounded.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FerroRoundedSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    activeTrackColor: Color = MaterialTheme.colorScheme.primary,
    inactiveTrackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    thumbColor: Color = activeTrackColor,
    trackHeight: Dp = 6.dp,
    modifier: Modifier = Modifier,
    onValueChangeFinished: (() -> Unit)? = null
) {
    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    val thumbBorderColor = MaterialTheme.colorScheme.onPrimary

    Slider(
        value = value,
        onValueChange = onValueChange,
        onValueChangeFinished = onValueChangeFinished,
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        thumb = {
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(if (enabled) thumbColor else thumbColor.copy(alpha = 0.4f))
                    .border(2.dp, thumbBorderColor.copy(alpha = if (enabled) 0.92f else 0.4f), CircleShape)
            )
        },
        track = {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(trackHeight)
            ) {
                val h = size.height
                val radius = CornerRadius(h / 2f, h / 2f)
                drawRoundRect(
                    color = inactiveTrackColor,
                    topLeft = Offset.Zero,
                    size = Size(size.width, h),
                    cornerRadius = radius
                )
                val activeW = (size.width * fraction).coerceAtLeast(if (fraction > 0f) h else 0f)
                if (activeW > 0f) {
                    drawRoundRect(
                        color = if (enabled) activeTrackColor else activeTrackColor.copy(alpha = 0.4f),
                        topLeft = Offset.Zero,
                        size = Size(activeW.coerceAtMost(size.width), h),
                        cornerRadius = radius
                    )
                }
            }
        }
    )
}

/**
 * Clean rounded-capsule RangeSlider without Material3 1.3's tall vertical bar thumbs.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FerroRoundedRangeSlider(
    value: ClosedFloatingPointRange<Float>,
    onValueChange: (ClosedFloatingPointRange<Float>) -> Unit,
    valueRange: ClosedFloatingPointRange<Float> = 0f..1f,
    steps: Int = 0,
    enabled: Boolean = true,
    activeTrackColor: Color = MaterialTheme.colorScheme.primary,
    inactiveTrackColor: Color = MaterialTheme.colorScheme.surfaceVariant,
    thumbColor: Color = activeTrackColor,
    trackHeight: Dp = 6.dp,
    modifier: Modifier = Modifier
) {
    val span = (valueRange.endInclusive - valueRange.start).takeIf { it > 0f } ?: 1f
    val startFraction = ((value.start - valueRange.start) / span).coerceIn(0f, 1f)
    val endFraction = ((value.endInclusive - valueRange.start) / span).coerceIn(startFraction, 1f)
    val thumbBorderColor = MaterialTheme.colorScheme.onPrimary

    RangeSlider(
        value = value,
        onValueChange = onValueChange,
        valueRange = valueRange,
        steps = steps,
        enabled = enabled,
        modifier = modifier.heightIn(min = 48.dp),
        startThumb = {
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(if (enabled) thumbColor else thumbColor.copy(alpha = 0.4f))
                    .border(2.dp, thumbBorderColor.copy(alpha = if (enabled) 0.92f else 0.4f), CircleShape)
            )
        },
        endThumb = {
            Box(
                modifier = Modifier
                    .size(16.dp)
                    .clip(CircleShape)
                    .background(if (enabled) thumbColor else thumbColor.copy(alpha = 0.4f))
                    .border(2.dp, thumbBorderColor.copy(alpha = if (enabled) 0.92f else 0.4f), CircleShape)
            )
        },
        track = {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(trackHeight)
            ) {
                val h = size.height
                val radius = CornerRadius(h / 2f, h / 2f)
                drawRoundRect(
                    color = inactiveTrackColor,
                    topLeft = Offset.Zero,
                    size = Size(size.width, h),
                    cornerRadius = radius
                )
                val startX = size.width * startFraction
                val activeW = (size.width * (endFraction - startFraction)).coerceAtLeast(h)
                drawRoundRect(
                    color = if (enabled) activeTrackColor else activeTrackColor.copy(alpha = 0.4f),
                    topLeft = Offset(startX, 0f),
                    size = Size(activeW.coerceAtMost(size.width - startX), h),
                    cornerRadius = radius
                )
            }
        }
    )
}
