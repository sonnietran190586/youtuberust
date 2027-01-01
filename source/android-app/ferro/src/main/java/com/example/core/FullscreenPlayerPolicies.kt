package com.example.core

import com.example.data.model.MediaKind
import kotlin.math.roundToInt

/**
 * The screen is held on only while a video plays. Paused or ended, the phone's own screen timeout applies.
 * `forceSleepNow` (sleep timer, or no answer to "still watching?") also dims at once, except in PiP,
 * whose window is not full screen.
 */
data class ScreenPowerDecision(
    val keepScreenOn: Boolean,
    val dimForSoftSleep: Boolean
)

object SoftScreenSleepPolicy {
    fun evaluate(
        isResumed: Boolean,
        isLoaded: Boolean,
        isPlaying: Boolean,
        eofReached: Boolean,
        forceSleepNow: Boolean = false,
        isInPip: Boolean = false
    ): ScreenPowerDecision {
        if (isInPip) {
            return ScreenPowerDecision(
                keepScreenOn = isLoaded && isPlaying && !eofReached && !forceSleepNow,
                dimForSoftSleep = false
            )
        }
        if (!isResumed || !isLoaded) {
            return ScreenPowerDecision(keepScreenOn = false, dimForSoftSleep = false)
        }
        if (forceSleepNow) {
            return ScreenPowerDecision(keepScreenOn = false, dimForSoftSleep = true)
        }
        return ScreenPowerDecision(keepScreenOn = isPlaying && !eofReached, dimForSoftSleep = false)
    }
}

/** Width-to-height ratio of the PiP window: the same picture the player shows, without hidden bars. */
object PipAspectPolicy {
    const val MIN_RATIO: Float = 0.45f
    const val MAX_RATIO: Float = 2.35f

    fun ratio(
        videoW: Int,
        videoH: Int,
        rotationDeg: Int,
        aspectMode: VideoAspectMode,
        autoCropBlackBars: Boolean,
        barState: BlackBarState
    ): Float {
        if (videoW <= 0 || videoH <= 0) return 16f / 9f
        val crop = autoCropBlackBars && barState.fillActive &&
            (aspectMode == VideoAspectMode.FIT || aspectMode == VideoAspectMode.FORCE_16_9)
        val unrotated = when {
            crop -> (videoW * (1f - 2f * barState.vPct / 100f)) / (videoH * (1f - 2f * barState.hPct / 100f))
            aspectMode == VideoAspectMode.FORCE_16_9 -> 16f / 9f
            else -> videoW.toFloat() / videoH
        }
        val shown = if (BlackBarScanPolicy.isQuarterTurn(rotationDeg)) 1f / unrotated else unrotated
        return shown.coerceIn(MIN_RATIO, MAX_RATIO)
    }
}

/**
 * Deterministic speed math for:
 * - Speed picker (`0.05x` step, `0.25x..4.00x`)
 * - Lower-zone hold (`2.0x`) + horizontal drag (`0.2x` per step, `0.25x..4.00x`)
 */
object HoldSpeedSwipeCalculator {
    const val MIN_SPEED: Float = 0.25f
    const val MAX_SPEED: Float = 4.00f
    const val HOLD_BASE_SPEED: Float = 2.00f
    const val HOLD_SWIPE_STEP: Float = 0.20f
    const val PICKER_STEP: Float = 0.05f

    fun snapPickerSpeed(raw: Float): Float {
        val steps = (raw / PICKER_STEP).roundToInt()
        return (steps * PICKER_STEP).coerceIn(MIN_SPEED, MAX_SPEED)
    }

    fun computeHoldSpeed(steps: Int, baseSpeed: Float = HOLD_BASE_SPEED): Float {
        val raw = baseSpeed + steps * HOLD_SWIPE_STEP
        val snapped = (raw * 20f).roundToInt() / 20f
        return snapped.coerceIn(MIN_SPEED, MAX_SPEED)
    }
}

data class AutoFullscreenDecision(
    val enterFullscreen: Boolean,
    val exitFullscreen: Boolean = false,
    val consumeRequest: Boolean
)

/**
 * Policy governing automatic fullscreen entry when streaming from QuickAdd
 * opened via Android ACTION_SEND share intent.
 */
object QuickAddFullscreenPolicy {
    fun shouldAutoEnterFullscreenOnStream(
        openedFromShare: Boolean,
        mediaKind: MediaKind
    ): Boolean = openedFromShare && mediaKind != MediaKind.AUDIO

    fun evaluateAutoFullscreen(
        autoEnterRequested: Boolean,
        isOnPlayerDestination: Boolean,
        isLoaded: Boolean,
        hasVideo: Boolean
    ): AutoFullscreenDecision {
        if (!autoEnterRequested) {
            return AutoFullscreenDecision(
                enterFullscreen = false,
                exitFullscreen = false,
                consumeRequest = false
            )
        }
        if (!isOnPlayerDestination) {
            return AutoFullscreenDecision(
                enterFullscreen = false,
                exitFullscreen = false,
                consumeRequest = true
            )
        }
        if (!isLoaded) {
            return AutoFullscreenDecision(
                enterFullscreen = true,
                exitFullscreen = false,
                consumeRequest = false
            )
        }
        return AutoFullscreenDecision(
            enterFullscreen = hasVideo,
            exitFullscreen = !hasVideo,
            consumeRequest = true
        )
    }
}
