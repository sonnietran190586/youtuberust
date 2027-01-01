package com.example.data.model

/**
 * Exact 1:1 settings schema from YoutubeRustAndroid (`ambilight.js` & `app_ui.js`).
 * Every integer field preserves explicit `0` (and negative `alSpreadFadeStart` down to `-50`).
 */
data class AmbilightConfig(
    val alEnabled: Boolean = true,
    val alSaveMode: Boolean = true,
    val autoCropBlackBars: Boolean = true,
    val newUiPlayer: Boolean = true,
    val videoShadowSize: Int = 28,
    val videoShadowOpacity: Int = 50,
    val alBlur: Int = 30,
    val alEdge: Int = 12,
    val alSpread: Int = 35,
    val alSpreadFadeStart: Int = 15,
    val alSpreadFadeCurve: Int = 35,
    val alFrameFading: Int = 35,
    val alFlickerReduction: Int = 20,
    val alFrameBlending: Boolean = true,
    val alFrameBlendingSmoothness: Int = 80,
    val alDirTop: Boolean = true,
    val alDirRight: Boolean = true,
    val alDirBottom: Boolean = true,
    val alDirLeft: Boolean = true,
    val alBrightness: Int = 100,
    val alContrast: Int = 100,
    val alVibrance: Int = 100,
    val alSaturation: Int = 115,
    val alFpsLimit: Int = 30,
    val alEnergySaver: Boolean = true,
    val alDebanding: Int = 30
) {
    fun clamped(): AmbilightConfig = copy(
        videoShadowSize = videoShadowSize.coerceIn(0, 100),
        videoShadowOpacity = videoShadowOpacity.coerceIn(0, 100),
        alBlur = alBlur.coerceIn(0, 100),
        alEdge = alEdge.coerceIn(2, 50),
        alSpread = alSpread.coerceIn(0, 400),
        alSpreadFadeStart = alSpreadFadeStart.coerceIn(-50, 100),
        alSpreadFadeCurve = alSpreadFadeCurve.coerceIn(1, 100),
        alFrameFading = alFrameFading.coerceIn(0, 100),
        alFlickerReduction = alFlickerReduction.coerceIn(0, 100),
        alFrameBlendingSmoothness = alFrameBlendingSmoothness.coerceIn(0, 100),
        alBrightness = alBrightness.coerceIn(0, 200),
        alContrast = alContrast.coerceIn(0, 200),
        alVibrance = alVibrance.coerceIn(0, 200),
        alSaturation = alSaturation.coerceIn(0, 200),
        alFpsLimit = alFpsLimit.coerceIn(1, 60),
        alDebanding = alDebanding.coerceIn(0, 100)
    )

    fun effectiveRuntimeFps(): Int {
        val capped = alFpsLimit.coerceIn(1, 30)
        return if (alEnergySaver && capped > 20) 20 else capped
    }

    fun effectiveSpreadPct(): Float = alSpread.coerceAtLeast(5) / 100f

    fun settingsHash(): Int = hashCode()
}
