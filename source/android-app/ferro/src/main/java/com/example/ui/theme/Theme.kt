package com.example.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext

private val FerroDarkColorScheme = darkColorScheme(
    primary = CrimsonPrimary,
    onPrimary = OnCrimson,
    primaryContainer = CrimsonContainer,
    onPrimaryContainer = CrimsonPrimaryLight,
    secondary = RustAccent,
    onSecondary = OnCrimson,
    secondaryContainer = ObsidianSurfaceHigh,
    onSecondaryContainer = TextPrimaryDark,
    tertiary = EmeraldSuccess,
    background = ObsidianCanvas,
    onBackground = TextPrimaryDark,
    surface = ObsidianSurface,
    onSurface = TextPrimaryDark,
    surfaceVariant = ObsidianSurfaceHigh,
    onSurfaceVariant = TextSecondaryDark,
    surfaceContainerLowest = ObsidianCanvas,
    surfaceContainerLow = ObsidianSurface,
    surfaceContainer = ObsidianSurface,
    surfaceContainerHigh = ObsidianSurfaceHigh,
    surfaceContainerHighest = ObsidianSurfaceHighest,
    outline = ObsidianOutline,
    outlineVariant = ObsidianSurfaceHighest
)

private val ColorContainerLight = androidx.compose.ui.graphics.Color(0xFFFFE5E6)

private val FerroLightColorScheme = lightColorScheme(
    primary = CrimsonPrimary,
    onPrimary = OnCrimson,
    primaryContainer = ColorContainerLight,
    onPrimaryContainer = CrimsonPrimary,
    secondary = RustAccent,
    onSecondary = OnCrimson,
    background = LightCanvas,
    onBackground = TextPrimaryLight,
    surface = LightSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = LightSurfaceHigh,
    onSurfaceVariant = TextSecondaryLight,
    surfaceContainerLowest = LightCanvas,
    surfaceContainerLow = LightSurface,
    surfaceContainer = LightSurface,
    surfaceContainerHigh = LightSurfaceHigh,
    surfaceContainerHighest = LightOutline,
    outline = LightOutline
)

/** The tape machine's brown and gold. */
private val GoldenRetroColorScheme = darkColorScheme(
    primary = GoldPrimary,
    onPrimary = OnGold,
    primaryContainer = GoldContainer,
    onPrimaryContainer = OnGoldContainer,
    secondary = Color(0xFFDBB795),
    onSecondary = OnGold,
    secondaryContainer = BrownSurfaceHigh,
    onSecondaryContainer = BrownText,
    tertiary = EmeraldSuccess,
    background = BrownCanvas,
    onBackground = BrownText,
    surface = BrownSurface,
    onSurface = BrownText,
    surfaceVariant = BrownSurfaceHigh,
    onSurfaceVariant = BrownTextSecondary,
    surfaceContainerLowest = BrownCanvas,
    surfaceContainerLow = BrownSurface,
    surfaceContainer = BrownSurface,
    surfaceContainerHigh = BrownSurfaceHigh,
    surfaceContainerHighest = BrownSurfaceHighest,
    outline = BrownOutline,
    outlineVariant = BrownSurfaceHighest
)

enum class ThemeMode {
    CINEMA_DARK,
    SYSTEM,
    LIGHT,
    GOLDEN_RETRO
}

@Composable
fun FerroDLTheme(
    themeMode: ThemeMode = ThemeMode.CINEMA_DARK,
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.CINEMA_DARK, ThemeMode.GOLDEN_RETRO -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }

    val context = LocalContext.current
    val golden = themeMode == ThemeMode.GOLDEN_RETRO
    val colorScheme = when {
        golden -> GoldenRetroColorScheme // its own colours, not the wallpaper's
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            if (useDark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        useDark -> FerroDarkColorScheme
        else -> FerroLightColorScheme
    }

    CompositionLocalProvider(LocalGolden provides golden) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = FerroTypography,
            content = content
        )
    }
}

/** Whether Golden Retro is shown here. */
val LocalGolden = staticCompositionLocalOf { false }

/** [golden] in Golden Retro, [plain] in the other themes: for a colour that the colour scheme has no name for. */
@Composable
@ReadOnlyComposable
fun themed(golden: Color, plain: Color): Color = if (LocalGolden.current) golden else plain

/** Golden Retro's page: warm light from above, darker below. */
private val GoldenBackdrop = Brush.verticalGradient(listOf(Color(0xFF4A3526), BrownCanvas, Color(0xFF271B13)))

/** Behind every page. */
val pageBackdrop: Brush
    @Composable get() = if (LocalGolden.current) GoldenBackdrop else SolidColor(MaterialTheme.colorScheme.background)
