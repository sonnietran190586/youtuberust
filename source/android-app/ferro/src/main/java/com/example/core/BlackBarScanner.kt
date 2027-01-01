package com.example.core

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.PixelCopy
import android.view.SurfaceHolder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import kotlin.coroutines.resume
import kotlin.math.abs

/** Decides when a video frame may be sampled for black bars. Independent of Ambilight and charging. */
object BlackBarScanPolicy {
    private const val ASPECT_TOLERANCE = 0.02f

    fun shouldScan(autoCrop: Boolean, player: PlayerUiState): Boolean =
        autoCrop &&
            player.isLoaded &&
            player.isPlaying &&
            player.telemetry.hasVideo &&
            player.mediaKey.isNotBlank() &&
            player.videoWidth > 0 &&
            player.videoHeight > 0 &&
            player.positionMs > 0L &&
            (player.aspectMode == VideoAspectMode.FIT || player.aspectMode == VideoAspectMode.FORCE_16_9)

    /**
     * While a surface is being resized its proportions differ from the video, and mpv pads the
     * picture with its own black bars. Such a frame must not be sampled.
     */
    fun surfaceMatchesVideo(surfaceW: Int, surfaceH: Int, player: PlayerUiState): Boolean {
        if (surfaceW <= 0 || surfaceH <= 0 || player.videoWidth <= 0 || player.videoHeight <= 0) return false
        val rotated = isQuarterTurn(player.videoRotate)
        val surface = surfaceW.toFloat() / surfaceH
        fun matches(w: Int, h: Int): Boolean {
            val expected = if (rotated) h.toFloat() / w else w.toFloat() / h
            return abs(surface / expected - 1f) <= ASPECT_TOLERANCE
        }
        return matches(player.videoWidth, player.videoHeight) ||
            (player.aspectMode == VideoAspectMode.FORCE_16_9 && matches(16, 9))
    }

    fun isQuarterTurn(rotationDeg: Int): Boolean =
        DecoupledAmbilightPolicy.normalizeRotationDeg(rotationDeg).let { it == 90 || it == 270 }

    /** Converts between what is on screen and unrotated video space; a quarter turn swaps the axes. */
    fun mapAxes(state: BlackBarState, rotationDeg: Int): BlackBarState =
        if (isQuarterTurn(rotationDeg)) state.copy(hPct = state.vPct, vPct = state.hPct) else state
}

/**
 * Samples the active video surface once a second until [BlackBarDetector] locks, and keeps the
 * result per media key so inline, fullscreen and PiP all share it. Percentages are in unrotated
 * video space.
 */
class BlackBarScanner(
    scope: CoroutineScope,
    private val playerState: StateFlow<PlayerUiState>,
    private val surfaceHolder: () -> SurfaceHolder?
) {
    private data class ScanTarget(val mediaKey: String, val rotated: Boolean)

    private val enabled = MutableStateFlow(false)
    private val _bars = MutableStateFlow<Map<String, BlackBarState>>(emptyMap())
    val bars: StateFlow<Map<String, BlackBarState>> = _bars.asStateFlow()

    private val detector = BlackBarDetector()
    private val handler = Handler(Looper.getMainLooper())
    private var detectorTarget: ScanTarget? = null

    init {
        scope.launch(Dispatchers.Main) {
            combine(enabled, playerState) { on, ps ->
                if (BlackBarScanPolicy.shouldScan(on, ps)) {
                    ScanTarget(ps.mediaKey, BlackBarScanPolicy.isQuarterTurn(ps.videoRotate))
                } else {
                    null
                }
            }.distinctUntilChanged().collectLatest { target ->
                if (target != null) scan(target)
            }
        }
    }

    /** Turning the option off forgets every result, so turning it on again always rescans. */
    fun setEnabled(on: Boolean) {
        if (!on) {
            _bars.value = emptyMap()
            detectorTarget = null
        }
        enabled.value = on
    }

    private suspend fun scan(target: ScanTarget) {
        if (_bars.value[target.mediaKey]?.locked == true) return
        if (detectorTarget != target) {
            detector.reset(target.mediaKey)
            detectorTarget = target
        }
        val bitmap = Bitmap.createBitmap(BlackBarDetector.BAR_DIM, BlackBarDetector.BAR_DIM, Bitmap.Config.ARGB_8888)
        val rgba = ByteArray(BlackBarDetector.BAR_DIM * BlackBarDetector.BAR_DIM * 4)
        while (!detector.isLocked) {
            delay(1_000L)
            if (!copyFrame(bitmap)) continue
            bitmap.copyPixelsToBuffer(ByteBuffer.wrap(rgba))
            withContext(Dispatchers.Default) { detector.processRgbaFrame(target.mediaKey, rgba, true) }
            publish(target.mediaKey, detector.state)
        }
    }

    private fun publish(mediaKey: String, onScreen: BlackBarState) {
        val inVideoSpace = BlackBarScanPolicy.mapAxes(onScreen, playerState.value.videoRotate)
        _bars.update { if (inVideoSpace.fillActive) it + (mediaKey to inVideoSpace) else it - mediaKey }
    }

    private suspend fun copyFrame(target: Bitmap): Boolean {
        val holder = surfaceHolder() ?: return false
        val frame = holder.surfaceFrame
        if (!BlackBarScanPolicy.surfaceMatchesVideo(frame.width(), frame.height(), playerState.value)) return false
        return suspendCancellableCoroutine { cont ->
            runCatching {
                PixelCopy.request(holder.surface, target, { result ->
                    if (cont.isActive) cont.resume(result == PixelCopy.SUCCESS)
                }, handler)
            }.onFailure { if (cont.isActive) cont.resume(false) }
        }
    }
}
