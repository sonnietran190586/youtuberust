package com.example.ui.components

import androidx.compose.foundation.background
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.example.ui.theme.FerroGlass
import com.example.ui.theme.LocalGolden
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeEffect

/** The colour laid over what is behind the glass. */
@Composable
fun glassTint(surface: Color = MaterialTheme.colorScheme.surface): Color = surface.copy(alpha = if (LocalGolden.current) 0.44f else 0.56f)

/**
 * The app's one glass: whatever [behind] draws shows through blurred. It has no shape of its own, so clip it first.
 * Without anything to blur it is a plain, nearly solid surface. Over a video pass a dark [surface], whatever the theme.
 */
@Composable
fun Modifier.ferroGlass(behind: HazeState?, surface: Color = MaterialTheme.colorScheme.surface): Modifier {
    if (behind == null) return background(surface.copy(alpha = 0.90f))
    return hazeEffect(behind, FerroGlass.hazeStyle(backgroundColor = surface, tintColor = glassTint(surface)))
}
