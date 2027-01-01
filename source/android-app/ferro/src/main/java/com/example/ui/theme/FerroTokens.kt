package com.example.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint

/**
 * 3-layer design token system derived from `design-system/ferrodl/MASTER.md` & `tokens.json`
 * (ui-ux-pro-max OLED Dark + Glassmorphism, Density 3/10 Spacious).
 */
object FerroSpace {
    val Xs: Dp = 4.dp
    val Sm: Dp = 8.dp
    val Md: Dp = 12.dp
    val Lg: Dp = 16.dp
    val Xl: Dp = 24.dp
    val Xxl: Dp = 32.dp
    val ScreenHorizontal: Dp = 16.dp
}

object FerroRadius {
    val Sm: Dp = 12.dp
    val Md: Dp = 16.dp
    val Lg: Dp = 24.dp
    val Full = CircleShape

    val SmShape = RoundedCornerShape(Sm)
    val MdShape = RoundedCornerShape(Md)
    val LgShape = RoundedCornerShape(Lg)
}

object FerroGlass {
    val BorderWidth: Dp = 0.5.dp
    val BorderColor: Color = Color(0x29FFFFFF)
    val BorderSubtle: Color = Color(0x1AFFFFFF)
    val BlurRadius: Dp = 24.dp
    val TintDark: Color = Color(0x99181818)
    val TintElevated: Color = Color(0xB31C1C22)
    val TintPill: Color = Color(0x661C1C22)

    fun hairline(color: Color = BorderColor): BorderStroke = BorderStroke(BorderWidth, color)

    fun hazeStyle(
        backgroundColor: Color = ObsidianSurface,
        tintColor: Color = TintDark,
        blurRadius: Dp = BlurRadius,
        noiseFactor: Float = 0.04f
    ): HazeStyle = HazeStyle(
        backgroundColor = backgroundColor,
        tints = listOf(HazeTint(tintColor)),
        blurRadius = blurRadius,
        noiseFactor = noiseFactor
    )
}

/** How far a title's field grows before it scrolls. */
const val WRAPPED_LINES = 6

fun String.onOneLine(): String = replace(LINE_BREAKS, " ")

private val LINE_BREAKS = Regex("[\\r\\n]+")

@Composable
fun FerroGlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    label: (@Composable () -> Unit)? = null,
    placeholder: (@Composable () -> Unit)? = null,
    leadingIcon: (@Composable () -> Unit)? = null,
    trailingIcon: (@Composable () -> Unit)? = null,
    supportingText: (@Composable () -> Unit)? = null,
    isError: Boolean = false,
    singleLine: Boolean = true,
    /** One line of text, such as a title, that is shown whole on as many lines as it needs. */
    wraps: Boolean = false,
    maxLines: Int = if (wraps) WRAPPED_LINES else if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    shape: Shape = FerroRadius.MdShape
) {
    OutlinedTextField(
        value = value,
        onValueChange = if (wraps) { text -> onValueChange(text.onOneLine()) } else onValueChange,
        modifier = modifier.heightIn(min = 52.dp),
        enabled = enabled,
        readOnly = readOnly,
        label = label,
        placeholder = placeholder,
        leadingIcon = leadingIcon,
        trailingIcon = trailingIcon,
        supportingText = supportingText,
        isError = isError,
        singleLine = singleLine && !wraps,
        maxLines = maxLines,
        minLines = minLines,
        keyboardOptions = if (wraps) keyboardOptions.copy(imeAction = ImeAction.Done) else keyboardOptions,
        keyboardActions = keyboardActions,
        shape = shape,
        textStyle = MaterialTheme.typography.bodyMedium,
        colors = OutlinedTextFieldDefaults.colors(
            focusedContainerColor = Color.White.copy(alpha = 0.10f),
            unfocusedContainerColor = Color.White.copy(alpha = 0.06f),
            disabledContainerColor = Color.White.copy(alpha = 0.04f),
            errorContainerColor = Color.White.copy(alpha = 0.06f),
            focusedBorderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
            unfocusedBorderColor = Color.Transparent,
            disabledBorderColor = Color.Transparent,
            errorBorderColor = MaterialTheme.colorScheme.error,
            focusedTextColor = MaterialTheme.colorScheme.onSurface,
            unfocusedTextColor = MaterialTheme.colorScheme.onSurface,
            focusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.72f),
            unfocusedPlaceholderColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.64f)
        )
    )
}
