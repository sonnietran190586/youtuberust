package com.example.core

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.os.Handler
import android.os.HandlerThread
import android.view.PixelCopy
import android.view.SurfaceView
import android.view.TextureView
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.model.AmbilightConfig
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

data class CroppedSurfaceLayout(
    val frameW: Int,
    val frameH: Int,
    val surfaceW: Int,
    val surfaceH: Int
)

/**
 * Pure JVM-testable policy for Decoupled Ambilight (ADR-0003).
 * Ensures Ambilight NEVER sits on the critical video presentation path:
 * - Caps active sampling strictly to 1–10 Hz (`>=100ms` interval).
 * - Disables live sampling in Save Mode when running on battery (falls back to static thumbnail).
 */
object DecoupledAmbilightPolicy {
    fun effectiveSampleIntervalMs(
        config: AmbilightConfig,
        savesPower: Boolean,
        isPlaying: Boolean
    ): Long? {
        if (!config.alEnabled || !isPlaying) return null
        if (config.alSaveMode && savesPower) return null
        val fps = config.effectiveRuntimeFps().coerceIn(1, 10)
        return (1000L / fps).coerceAtLeast(100L)
    }

    /**
     * Normalizes any integer angle in degrees into canonical `{0, 90, 180, 270}`
     * matching `ferrodl_kernel::video_geom::normalize_rotation_deg`.
     */
    fun normalizeRotationDeg(rawDeg: Int): Int {
        val rem = rawDeg.toLong() % 360L
        val m = if (rem < 0L) rem + 360L else rem
        return when {
            m < 45L || m >= 315L -> 0
            m < 135L -> 90
            m < 225L -> 180
            else -> 270
        }
    }

    /**
     * Computes centered [SurfaceView] dimensions inside `(containerW, containerH)`.
     * `FILL` and `ZOOM` occupy the full container (libmpv handles panscan/zoom directly).
     * `FIT` and `FORCE_16_9` preserve exact aspect ratio, applying a subtle 4% margin
     * only in inline non-fullscreen New UI mode when Ambilight is enabled.
     */
    fun computeSurfaceBoxSize(
        containerW: Int,
        containerH: Int,
        videoW: Int,
        videoH: Int,
        aspectMode: VideoAspectMode,
        ambilightEnabled: Boolean,
        newUiPlayer: Boolean,
        isFullscreen: Boolean,
        rotationDeg: Int = 0
    ): Pair<Int, Int> {
        if (containerW <= 0 || containerH <= 0) return 0 to 0
        if (videoW <= 0 || videoH <= 0) return containerW to containerH
        if (aspectMode == VideoAspectMode.FILL || aspectMode == VideoAspectMode.ZOOM) {
            return containerW to containerH
        }

        val canonicalRot = normalizeRotationDeg(rotationDeg)
        val rotated = canonicalRot == 90 || canonicalRot == 270
        val effW = if (rotated) videoH else videoW
        val effH = if (rotated) videoW else videoH

        val targetAspect = if (aspectMode == VideoAspectMode.FORCE_16_9) {
            if (rotated) 9f / 16f else 16f / 9f
        } else {
            effW.toFloat() / effH.toFloat()
        }
        val useInlineMargin = ambilightEnabled && newUiPlayer && !isFullscreen
        val availW = when {
            isFullscreen -> (containerW * 0.97f).coerceAtLeast(1f) // 1.5% inset per side, exact aspect preserved
            useInlineMargin -> (containerW * 0.96f).coerceAtLeast(1f)
            else -> containerW.toFloat()
        }
        val availH = when {
            useInlineMargin -> (containerH * 0.96f).coerceAtLeast(1f)
            else -> containerH.toFloat()
        }
        val containerAspect = availW / availH

        val (outW, outH) = if (targetAspect > containerAspect) {
            availW to (availW / targetAspect)
        } else {
            (availH * targetAspect) to availH
        }
        return outW.roundToInt().coerceIn(1, containerW) to outH.roundToInt().coerceIn(1, containerH)
    }

    /**
     * Ported from `YoutubeRustAndroid/player_tools.js` (`getCroppedVideoDims` + `applyLayout`).
     * Scales the full video SurfaceView so that the active content rectangle inside black bars
     * fills the screen frame cleanly, then clips the outer black bars via ViewOutlineProvider.
     */
    fun computeCroppedSurfaceLayout(
        containerW: Int,
        containerH: Int,
        videoW: Int,
        videoH: Int,
        aspectMode: VideoAspectMode,
        ambilightEnabled: Boolean,
        newUiPlayer: Boolean,
        isFullscreen: Boolean,
        rotationDeg: Int = 0,
        autoCropBlackBars: Boolean = false,
        barState: BlackBarState = BlackBarState()
    ): CroppedSurfaceLayout {
        val (baseW, baseH) = computeSurfaceBoxSize(
            containerW = containerW,
            containerH = containerH,
            videoW = videoW,
            videoH = videoH,
            aspectMode = aspectMode,
            ambilightEnabled = ambilightEnabled,
            newUiPlayer = newUiPlayer,
            isFullscreen = isFullscreen,
            rotationDeg = rotationDeg
        )
        if (!autoCropBlackBars || !barState.fillActive ||
            videoW <= 0 || videoH <= 0 || containerW <= 0 || containerH <= 0 ||
            aspectMode == VideoAspectMode.FILL || aspectMode == VideoAspectMode.ZOOM
        ) {
            return CroppedSurfaceLayout(baseW, baseH, baseW, baseH)
        }
        val hRatio = (1f - (2f * barState.hPct) / 100f).coerceIn(0.2f, 1f)
        val vRatio = (1f - (2f * barState.vPct) / 100f).coerceIn(0.2f, 1f)
        val contentW = (videoW * vRatio).coerceAtLeast(1f)
        val contentH = (videoH * hRatio).coerceAtLeast(1f)
        val canonicalRot = normalizeRotationDeg(rotationDeg)
        val rotated = canonicalRot == 90 || canonicalRot == 270
        val ew = if (rotated) contentH else contentW
        val eh = if (rotated) contentW else contentH
        val useInlineMargin = ambilightEnabled && newUiPlayer && !isFullscreen
        val availW = when {
            isFullscreen -> (containerW * 0.97f).coerceAtLeast(1f)
            useInlineMargin -> (containerW * 0.96f).coerceAtLeast(1f)
            else -> containerW.toFloat()
        }
        val availH = when {
            useInlineMargin -> (containerH * 0.96f).coerceAtLeast(1f)
            else -> containerH.toFloat()
        }
        val scale = minOf(availW / ew, availH / eh)
        val frameW = (ew * scale).roundToInt().coerceIn(1, containerW)
        val frameH = (eh * scale).roundToInt().coerceIn(1, containerH)
        val effFullW = if (rotated) videoH.toFloat() else videoW.toFloat()
        val effFullH = if (rotated) videoW.toFloat() else videoH.toFloat()
        val surfaceW = (effFullW * scale).roundToInt().coerceAtLeast(frameW)
        val surfaceH = (effFullH * scale).roundToInt().coerceAtLeast(frameH)
        return CroppedSurfaceLayout(frameW, frameH, surfaceW, surfaceH)
    }
}

/**
 * Decoupled Ambilight backdrop rendered BEHIND the native `SurfaceView` using the exact 1:1
 * 4-pass GLES 3.0 shader pipeline ported from `YoutubeRustAndroid/ambilight.js`
 * (`FS_BLEND` -> `FS_PROJECT` concentric rings -> 3x cascading `FS_BLUR` -> `FS_SHADOW_OUT`
 * with ProjectorShadow easing, directional masks and OLED debanding). Black bars are detected
 * separately by [BlackBarScanner] and only passed in.
 *
 * Frame capture is strictly decoupled via throttled `PixelCopy` (192x108) on a background
 * `HandlerThread`, or a single static thumbnail pass in Save Mode on battery.
 */
@Composable
fun DecoupledAmbilightBackdrop(
    surfaceViewProvider: () -> SurfaceView?,
    thumbnailBitmap: Bitmap?,
    config: AmbilightConfig,
    savesPower: Boolean,
    isPlaying: Boolean,
    hasVideoFrame: Boolean = false,
    videoRectNorm: VideoRectNorm = VideoRectNorm(0f, 0f, 1f, 1f),
    mediaKey: String = "",
    barState: BlackBarState = BlackBarState(),
    modifier: Modifier = Modifier
) {
    val safeConfig = remember(config) { config.clamped() }
    if (!safeConfig.alEnabled) return

    val latestConfig by rememberUpdatedState(safeConfig)
    val latestVideoRect by rememberUpdatedState(videoRectNorm)
    val latestBarState by rememberUpdatedState(barState)

    val glThread = remember {
        HandlerThread("FerroAmbilightGL").apply { start() }
    }
    val glHandler = remember(glThread) { Handler(glThread.looper) }
    val copyThread = remember {
        HandlerThread("FerroAmbilightCopy").apply { start() }
    }
    val copyHandler = remember(copyThread) { Handler(copyThread.looper) }
    val renderer = remember { AmbilightGlRenderer() }
    var surfaceGeneration by remember { mutableIntStateOf(0) }

    DisposableEffect(glThread, copyThread, renderer) {
        onDispose {
            glHandler.post {
                renderer.release()
                runCatching { glThread.quitSafely() }
            }
            runCatching { copyThread.quitSafely() }
        }
    }

    LaunchedEffect(mediaKey, safeConfig.autoCropBlackBars) {
        glHandler.post {
            renderer.resetTemporalHistory()
        }
    }

    AndroidView(
        factory = { ctx ->
            TextureView(ctx).apply {
                isOpaque = false
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(surface: SurfaceTexture, width: Int, height: Int) {
                        val (cw, ch) = AmbilightShaderMath.computeCanvasSize(width, height)
                        glHandler.post {
                            if (renderer.attachSurface(surface, cw, ch)) {
                                surfaceGeneration++
                            }
                        }
                    }

                    override fun onSurfaceTextureSizeChanged(surface: SurfaceTexture, width: Int, height: Int) {
                        val (cw, ch) = AmbilightShaderMath.computeCanvasSize(width, height)
                        glHandler.post {
                            renderer.updateSurfaceSize(surface, cw, ch)
                            surfaceGeneration++
                        }
                    }

                    override fun onSurfaceTextureDestroyed(surface: SurfaceTexture): Boolean {
                        surfaceGeneration = 0
                        glHandler.post {
                            renderer.release()
                            runCatching { surface.release() }
                        }
                        return false
                    }

                    override fun onSurfaceTextureUpdated(surface: SurfaceTexture) = Unit
                }
            }
        },
        modifier = modifier.fillMaxSize()
    )

    val sampleIntervalMs = DecoupledAmbilightPolicy.effectiveSampleIntervalMs(
        config = safeConfig,
        savesPower = savesPower,
        isPlaying = isPlaying
    )

    // Static Save Mode (or pre-first-frame fallback): render 1 GLES3 frame from thumbnail and idle
    LaunchedEffect(
        surfaceGeneration,
        thumbnailBitmap,
        safeConfig.settingsHash(),
        videoRectNorm,
        sampleIntervalMs,
        hasVideoFrame
    ) {
        if (surfaceGeneration <= 0) return@LaunchedEffect
        val useStaticThumb = sampleIntervalMs == null || !hasVideoFrame
        if (!useStaticThumb) return@LaunchedEffect
        val bmp = thumbnailBitmap
        if (bmp != null && !bmp.isRecycled) {
            glHandler.post {
                renderer.renderFrame(
                    bitmap = bmp,
                    config = latestConfig,
                    videoRect = latestVideoRect,
                    barState = BlackBarState(),
                    forceFirstFrame = true
                )
            }
        } else if (!hasVideoFrame) {
            glHandler.post { renderer.clearToTransparent() }
        }
    }

    // Active Live Mode: throttled 192x108 PixelCopy -> 4-pass GLES3 pipeline
    LaunchedEffect(
        surfaceGeneration,
        safeConfig.settingsHash(),
        savesPower,
        isPlaying,
        hasVideoFrame
    ) {
        if (surfaceGeneration <= 0 || sampleIntervalMs == null || !hasVideoFrame) {
            return@LaunchedEffect
        }
        val scratchA = Bitmap.createBitmap(112, 64, Bitmap.Config.ARGB_8888)
        val scratchB = Bitmap.createBitmap(112, 64, Bitmap.Config.ARGB_8888)
        val inFlight = AtomicBoolean(false)
        val cancelled = AtomicBoolean(false)
        var useA = true
        try {
            while (isActive) {
                val sv = surfaceViewProvider()
                if (sv != null && sv.holder.surface.isValid && sv.width > 0 && sv.height > 0 &&
                    inFlight.compareAndSet(false, true)
                ) {
                    val target = if (useA) scratchA else scratchB
                    useA = !useA
                    val started = runCatching {
                        PixelCopy.request(
                            sv,
                            target,
                            { result ->
                                if (result == PixelCopy.SUCCESS && !cancelled.get()) {
                                    glHandler.post {
                                        if (!cancelled.get()) {
                                            renderer.renderFrame(
                                                bitmap = target,
                                                config = latestConfig,
                                                videoRect = latestVideoRect,
                                                barState = latestBarState,
                                                forceFirstFrame = false
                                            )
                                        }
                                        inFlight.set(false)
                                    }
                                } else {
                                    inFlight.set(false)
                                }
                            },
                            copyHandler
                        )
                    }.isSuccess
                    if (!started) inFlight.set(false)
                }
                delay(sampleIntervalMs)
            }
        } finally {
            // The bitmaps are not recycled: the system may still be copying into one, and then aborts the app
            cancelled.set(true)
        }
    }
}
