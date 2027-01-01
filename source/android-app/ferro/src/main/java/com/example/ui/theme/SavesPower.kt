package com.example.ui.theme

import androidx.compose.runtime.compositionLocalOf

/** True while effects that only please the eye must rest, to save the battery. */
val LocalSavesPower = compositionLocalOf { false }
