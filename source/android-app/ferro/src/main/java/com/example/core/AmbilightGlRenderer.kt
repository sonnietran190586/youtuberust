package com.example.core

import android.graphics.Bitmap
import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLSurface
import android.opengl.GLES30
import android.opengl.GLUtils
import com.example.data.model.AmbilightConfig
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Normalized video rectangle inside the player container (`0f..1f`, top-left origin),
 * matching `videoRectNorm` in `YoutubeRustAndroid/ambilight.js`.
 */
data class VideoRectNorm(
    val x0: Float,
    val y0: Float,
    val x1: Float,
    val y1: Float
)

data class AmbilightSpreadUv(
    val spreadUvx: Float,
    val spreadUvy: Float
)

/**
 * Pure JVM-testable math helpers ported 1:1 from `YoutubeRustAndroid/ambilight.js`
 * (lines 866-970 & 1033-1055).
 */
object AmbilightShaderMath {
    fun computeVideoRectNorm(
        containerW: Int,
        containerH: Int,
        surfaceW: Int,
        surfaceH: Int
    ): VideoRectNorm {
        if (containerW <= 0 || containerH <= 0) {
            return VideoRectNorm(0f, 0f, 1f, 1f)
        }
        val clampedW = surfaceW.coerceIn(1, containerW)
        val clampedH = surfaceH.coerceIn(1, containerH)
        val x0 = ((containerW - clampedW) / 2f / containerW.toFloat()).coerceIn(0f, 1f)
        val y0 = ((containerH - clampedH) / 2f / containerH.toFloat()).coerceIn(0f, 1f)
        val x1 = (1f - x0).coerceIn(x0, 1f)
        val y1 = (1f - y0).coerceIn(y0, 1f)
        return VideoRectNorm(x0 = x0, y0 = y0, x1 = x1, y1 = y1)
    }

    fun computeCanvasSize(containerW: Int, containerH: Int): Pair<Int, Int> {
        val cw = max(96, (containerW * 0.22f).roundToInt())
        val ch = max(96, (containerH * 0.22f).roundToInt())
        return cw to ch
    }

    fun computeFadeAlpha(config: AmbilightConfig): Float {
        val raw = if (config.alFrameBlending) {
            1.0f - config.alFrameBlendingSmoothness / 110.0f
        } else {
            1.0f - config.alFrameFading / 110.0f
        }
        return max(0.05f, raw)
    }

    fun computeBlurRadii(alBlur: Int): FloatArray {
        val blurBase = (max(0, alBlur) / 100.0f) * 2.6f
        if (blurBase <= 0.04f) return FloatArray(0)
        return floatArrayOf(
            blurBase * 0.9f,
            blurBase * 2.1f,
            blurBase * 3.8f
        )
    }

    fun computeSpreadUv(
        config: AmbilightConfig,
        canvasW: Int,
        canvasH: Int,
        videoRect: VideoRectNorm
    ): AmbilightSpreadUv {
        val spreadPct = max(5, config.alSpread) / 100.0f
        val aspect = canvasH.toFloat() / max(1, canvasW).toFloat()
        val rawSpreadUvy = (spreadPct * 0.98f).coerceIn(0.06f, 0.85f)
        val rawSpreadUvx = (rawSpreadUvy * aspect.coerceIn(0.45f, 2.2f)).coerceIn(0.06f, 0.85f)
        val availY = max(videoRect.y0, 1.0f - videoRect.y1)
        val availX = max(videoRect.x0, 1.0f - videoRect.x1)
        val spreadUvy = if (spreadPct <= 1.0f && availY > 0.01f) {
            min(rawSpreadUvy, max(0.04f, availY * 0.92f))
        } else {
            rawSpreadUvy
        }
        val spreadUvx = if (spreadPct <= 1.0f && availX > 0.01f) {
            min(rawSpreadUvx, max(0.04f, availX * 0.92f))
        } else {
            rawSpreadUvx
        }
        return AmbilightSpreadUv(spreadUvx = spreadUvx, spreadUvy = spreadUvy)
    }
}

/**
 * Exact 1:1 native Android GLES 3.0 port of `YoutubeRustAndroid/ambilight.js` Module B:
 * - Pass 0 (`FS_BLEND`, 192x108): Black-bar UV crop + color adjust (brightness, contrast,
 *   saturation, vibrance) + luminance flicker reduction + temporal frame blending (`uPrev`).
 * - Pass 1 (`FS_PROJECT`, 192x192): Concentric multi-ring radial projection outward from `uVideoRect`
 *   with `uEdgeStep`.
 * - Passes 2..4 (`FS_BLUR`, 192x192): 3 cascading H+V separable 5-tap Gaussian blur passes.
 * - Pass 5 (`FS_SHADOW_OUT`, 22% screen canvas): Desktop ProjectorShadow falloff curve with
 *   `uSpreadUv`, `uFadeStart`, `uFadeCurve`, directional `uDirs`, and OLED film-grain debanding.
 *
 * Runs strictly on a dedicated background GL thread bound to a `TextureView` behind `SurfaceView`,
 * keeping Ambilight 100% decoupled from the `libmpv` video presentation path.
 */
class AmbilightGlRenderer {
    private data class FboPair(val w: Int, val h: Int, val tex: Int, val fbo: Int)

    private var eglDisplay: EGLDisplay? = null
    private var eglContext: EGLContext? = null
    private var eglSurface: EGLSurface? = null
    private var eglConfig: EGLConfig? = null

    private var glReady = false
    private var glFailed = false
    private var surfaceWidth = 96
    private var surfaceHeight = 96
    private var window: SurfaceTexture? = null

    private var progBlend = 0
    private var progProject = 0
    private var progBlur = 0
    private var progOut = 0

    // Uniform locations: Blend
    private var uBlendSrc = -1
    private var uBlendPrev = -1
    private var uBlendCropMin = -1
    private var uBlendCropMax = -1
    private var uBlendFadeAlpha = -1
    private var uBlendFlicker = -1
    private var uBlendBrightness = -1
    private var uBlendContrast = -1
    private var uBlendVibrance = -1
    private var uBlendSaturation = -1
    private var uBlendFirstFrame = -1

    // Uniform locations: Project
    private var uProjBlend = -1
    private var uProjVideoRect = -1
    private var uProjEdgeStep = -1

    // Uniform locations: Blur
    private var uBlurTex = -1
    private var uBlurDir = -1
    private var uBlurRadius = -1

    // Uniform locations: Shadow Out
    private var uOutTex = -1
    private var uOutVideoRect = -1
    private var uOutDirs = -1
    private var uOutSpreadUv = -1
    private var uOutFadeStart = -1
    private var uOutFadeCurve = -1
    private var uOutDebanding = -1

    private var quadVao = 0
    private var quadVbo = 0
    private var srcTex = 0
    private var srcTexW = 0
    private var srcTexH = 0
    private var blendFboA: FboPair? = null
    private var blendFboB: FboPair? = null
    private var useBlendA = true
    private var projFbo: FboPair? = null
    private var blurA: FboPair? = null
    private var blurB: FboPair? = null

    private var firstFrame = true

    fun attachSurface(surfaceTexture: SurfaceTexture, width: Int, height: Int): Boolean {
        release()
        glFailed = false
        surfaceWidth = max(96, width)
        surfaceHeight = max(96, height)
        window = surfaceTexture
        surfaceTexture.setDefaultBufferSize(surfaceWidth, surfaceHeight)

        return try {
            val display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            eglDisplay = display
            if (display == null || display == EGL14.EGL_NO_DISPLAY) {
                glFailed = true
                return false
            }
            val version = IntArray(2)
            if (!EGL14.eglInitialize(display, version, 0, version, 1)) {
                glFailed = true
                return false
            }

            val configAttribs = intArrayOf(
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(display, configAttribs, 0, configs, 0, 1, numConfigs, 0) ||
                numConfigs[0] <= 0 || configs[0] == null
            ) {
                glFailed = true
                release()
                return false
            }
            eglConfig = configs[0]

            val ctxAttribs = intArrayOf(
                EGL14.EGL_CONTEXT_CLIENT_VERSION, 3,
                EGL14.EGL_NONE
            )
            val ctx = EGL14.eglCreateContext(display, eglConfig, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            eglContext = ctx
            if (ctx == null || ctx == EGL14.EGL_NO_CONTEXT) {
                glFailed = true
                release()
                return false
            }

            val surfaceAttribs = intArrayOf(EGL14.EGL_NONE)
            val surf = EGL14.eglCreateWindowSurface(display, eglConfig, surfaceTexture, surfaceAttribs, 0)
            eglSurface = surf
            if (surf == null || surf == EGL14.EGL_NO_SURFACE) {
                glFailed = true
                release()
                return false
            }

            if (!EGL14.eglMakeCurrent(display, surf, surf, ctx)) {
                glFailed = true
                release()
                return false
            }

            if (!initProgramsAndBuffers()) {
                glFailed = true
                release()
                return false
            }

            firstFrame = true
            glReady = true
            true
        } catch (_: Throwable) {
            glFailed = true
            release()
            false
        }
    }

    /**
     * TextureView puts its own full size back when the screen returns. Drawn at our small size, the
     * picture would then fill only the bottom left corner, so draw at the real size and ask for ours again.
     */
    private fun setWindowViewport(display: EGLDisplay, surface: EGLSurface) {
        val size = IntArray(2)
        EGL14.eglQuerySurface(display, surface, EGL14.EGL_WIDTH, size, 0)
        EGL14.eglQuerySurface(display, surface, EGL14.EGL_HEIGHT, size, 1)
        if (size[0] != surfaceWidth || size[1] != surfaceHeight) window?.setDefaultBufferSize(surfaceWidth, surfaceHeight)
        GLES30.glViewport(0, 0, size[0], size[1])
    }

    fun updateSurfaceSize(surfaceTexture: SurfaceTexture?, width: Int, height: Int) {
        val w = max(96, width)
        val h = max(96, height)
        surfaceWidth = w
        surfaceHeight = h
        // Always: TextureView has just put its own full size there.
        surfaceTexture?.setDefaultBufferSize(w, h)
    }

    fun resetTemporalHistory() {
        firstFrame = true
    }

    fun renderFrame(
        bitmap: Bitmap,
        config: AmbilightConfig,
        videoRect: VideoRectNorm,
        barState: BlackBarState,
        forceFirstFrame: Boolean = false
    ): Boolean {
        if (!glReady || glFailed || bitmap.isRecycled) return false
        val display = eglDisplay ?: return false
        val surface = eglSurface ?: return false
        val context = eglContext ?: return false
        if (EGL14.eglGetCurrentContext() != context || EGL14.eglGetCurrentSurface(EGL14.EGL_DRAW) != surface) {
            if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return false
        }

        val bFA = blendFboA ?: return false
        val bFB = blendFboB ?: return false
        val targetBlend = if (useBlendA) bFA else bFB
        val prevBlend = if (useBlendA) bFB else bFA
        val proj = projFbo ?: return false
        val bA = blurA ?: return false
        val bB = blurB ?: return false
        val safeCfg = config.clamped()

        // Upload source frame to srcTex (reuse GPU storage via texSubImage2D when dimensions match)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, srcTex)
        if (bitmap.width == srcTexW && bitmap.height == srcTexH && srcTexW > 0 && srcTexH > 0) {
            GLUtils.texSubImage2D(GLES30.GL_TEXTURE_2D, 0, 0, 0, bitmap)
        } else {
            GLUtils.texImage2D(GLES30.GL_TEXTURE_2D, 0, bitmap, 0)
            srcTexW = bitmap.width
            srcTexH = bitmap.height
        }

        // Pass 0: Blend + color adjust + black-bar UV crop -> ping-pong blend FBO (zero copy)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, targetBlend.fbo)
        GLES30.glViewport(0, 0, targetBlend.w, targetBlend.h)
        GLES30.glUseProgram(progBlend)
        GLES30.glUniform1i(uBlendSrc, 0)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE1)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, prevBlend.tex)
        GLES30.glUniform1i(uBlendPrev, 1)

        val hC = if (safeCfg.autoCropBlackBars && barState.fillActive) barState.hPct / 100f else 0f
        val vC = if (safeCfg.autoCropBlackBars && barState.fillActive) barState.vPct / 100f else 0f
        GLES30.glUniform2f(uBlendCropMin, vC, hC)
        GLES30.glUniform2f(uBlendCropMax, 1f - vC, 1f - hC)

        GLES30.glUniform1f(uBlendFadeAlpha, AmbilightShaderMath.computeFadeAlpha(safeCfg))
        GLES30.glUniform1f(uBlendFlicker, safeCfg.alFlickerReduction / 100f)
        GLES30.glUniform1f(uBlendBrightness, max(0, safeCfg.alBrightness) / 100f)
        GLES30.glUniform1f(uBlendContrast, max(0, safeCfg.alContrast) / 100f)
        GLES30.glUniform1f(uBlendVibrance, max(0, safeCfg.alVibrance) / 100f)
        GLES30.glUniform1f(uBlendSaturation, max(0, safeCfg.alSaturation) / 100f)
        GLES30.glUniform1f(uBlendFirstFrame, if (firstFrame || forceFirstFrame) 1.0f else 0.0f)
        drawQuad(progBlend)
        firstFrame = false
        useBlendA = !useBlendA

        // Pass 1: Concentric multi-layer projection -> projTex
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, proj.fbo)
        GLES30.glViewport(0, 0, proj.w, proj.h)
        GLES30.glUseProgram(progProject)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, targetBlend.tex)
        GLES30.glUniform1i(uProjBlend, 0)
        GLES30.glUniform4f(uProjVideoRect, videoRect.x0, videoRect.y0, videoRect.x1, videoRect.y1)
        GLES30.glUniform1f(uProjEdgeStep, max(0.04f, safeCfg.alEdge / 100f))
        drawQuad(progProject)

        // Passes 2..4: 3 cascading H+V separable Gaussian blur passes BEFORE shadow
        val radii = AmbilightShaderMath.computeBlurRadii(safeCfg.alBlur)
        var currentTex = proj.tex
        if (radii.isNotEmpty()) {
            GLES30.glUseProgram(progBlur)
            GLES30.glUniform1i(uBlurTex, 0)
            for (r in radii) {
                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bA.fbo)
                GLES30.glViewport(0, 0, bA.w, bA.h)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, currentTex)
                GLES30.glUniform2f(uBlurDir, 1.0f / bA.w, 0.0f)
                GLES30.glUniform1f(uBlurRadius, r)
                drawQuad(progBlur)

                GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, bB.fbo)
                GLES30.glViewport(0, 0, bB.w, bB.h)
                GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
                GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, bA.tex)
                GLES30.glUniform2f(uBlurDir, 0.0f, 1.0f / bB.h)
                drawQuad(progBlur)

                currentTex = bB.tex
            }
        }

        // Pass 5: Exact desktop ProjectorShadow curve + OLED debanding -> screen surface
        val spread = AmbilightShaderMath.computeSpreadUv(
            config = safeCfg,
            canvasW = surfaceWidth,
            canvasH = surfaceHeight,
            videoRect = videoRect
        )
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        setWindowViewport(display, surface)
        GLES30.glUseProgram(progOut)
        GLES30.glActiveTexture(GLES30.GL_TEXTURE0)
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, currentTex)
        GLES30.glUniform1i(uOutTex, 0)
        GLES30.glUniform4f(uOutVideoRect, videoRect.x0, videoRect.y0, videoRect.x1, videoRect.y1)
        GLES30.glUniform4f(
            uOutDirs,
            if (safeCfg.alDirTop) 1.0f else 0.0f,
            if (safeCfg.alDirRight) 1.0f else 0.0f,
            if (safeCfg.alDirBottom) 1.0f else 0.0f,
            if (safeCfg.alDirLeft) 1.0f else 0.0f
        )
        GLES30.glUniform2f(uOutSpreadUv, spread.spreadUvx, spread.spreadUvy)
        GLES30.glUniform1f(uOutFadeStart, safeCfg.alSpreadFadeStart / 100f)
        GLES30.glUniform1f(uOutFadeCurve, max(1, safeCfg.alSpreadFadeCurve).toFloat())
        GLES30.glUniform1f(uOutDebanding, max(0, safeCfg.alDebanding) / 100f)
        drawQuad(progOut)

        return EGL14.eglSwapBuffers(display, surface)
    }

    fun clearToTransparent() {
        if (!glReady || glFailed) return
        val display = eglDisplay ?: return
        val surface = eglSurface ?: return
        val context = eglContext ?: return
        if (!EGL14.eglMakeCurrent(display, surface, surface, context)) return
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        setWindowViewport(display, surface)
        GLES30.glClearColor(0f, 0f, 0f, 0f)
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        EGL14.eglSwapBuffers(display, surface)
    }

    fun release() {
        val display = eglDisplay
        val surface = eglSurface
        val context = eglContext
        if (glReady && display != null && display != EGL14.EGL_NO_DISPLAY &&
            context != null && context != EGL14.EGL_NO_CONTEXT &&
            surface != null && surface != EGL14.EGL_NO_SURFACE
        ) {
            runCatching {
                EGL14.eglMakeCurrent(display, surface, surface, context)
                val texIds = intArrayOf(
                    srcTex,
                    blendFboA?.tex ?: 0, blendFboB?.tex ?: 0, projFbo?.tex ?: 0,
                    blurA?.tex ?: 0, blurB?.tex ?: 0
                )
                GLES30.glDeleteTextures(texIds.size, texIds, 0)
                val fboIds = intArrayOf(
                    blendFboA?.fbo ?: 0, blendFboB?.fbo ?: 0, projFbo?.fbo ?: 0,
                    blurA?.fbo ?: 0, blurB?.fbo ?: 0
                )
                GLES30.glDeleteFramebuffers(fboIds.size, fboIds, 0)
                if (quadVao != 0) GLES30.glDeleteVertexArrays(1, intArrayOf(quadVao), 0)
                if (quadVbo != 0) GLES30.glDeleteBuffers(1, intArrayOf(quadVbo), 0)
                if (progBlend != 0) GLES30.glDeleteProgram(progBlend)
                if (progProject != 0) GLES30.glDeleteProgram(progProject)
                if (progBlur != 0) GLES30.glDeleteProgram(progBlur)
                if (progOut != 0) GLES30.glDeleteProgram(progOut)
            }
        }
        if (display != null && display != EGL14.EGL_NO_DISPLAY) {
            runCatching {
                EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
            }
            if (surface != null && surface != EGL14.EGL_NO_SURFACE) {
                runCatching { EGL14.eglDestroySurface(display, surface) }
            }
            if (context != null && context != EGL14.EGL_NO_CONTEXT) {
                runCatching { EGL14.eglDestroyContext(display, context) }
            }
            runCatching { EGL14.eglTerminate(display) }
        }
        eglDisplay = null
        eglContext = null
        eglSurface = null
        eglConfig = null
        progBlend = 0
        progProject = 0
        progBlur = 0
        progOut = 0
        quadVao = 0
        quadVbo = 0
        srcTex = 0
        srcTexW = 0
        srcTexH = 0
        blendFboA = null
        blendFboB = null
        useBlendA = true
        projFbo = null
        blurA = null
        blurB = null
        glReady = false
        firstFrame = true
    }

    private fun initProgramsAndBuffers(): Boolean {
        progBlend = linkProgram(VS_QUAD, FS_BLEND)
        progProject = linkProgram(VS_QUAD, FS_PROJECT)
        progBlur = linkProgram(VS_QUAD, FS_BLUR)
        progOut = linkProgram(VS_QUAD, FS_SHADOW_OUT)
        if (progBlend == 0 || progProject == 0 || progBlur == 0 || progOut == 0) {
            return false
        }

        uBlendSrc = GLES30.glGetUniformLocation(progBlend, "uSrc")
        uBlendPrev = GLES30.glGetUniformLocation(progBlend, "uPrev")
        uBlendCropMin = GLES30.glGetUniformLocation(progBlend, "uCropMin")
        uBlendCropMax = GLES30.glGetUniformLocation(progBlend, "uCropMax")
        uBlendFadeAlpha = GLES30.glGetUniformLocation(progBlend, "uFadeAlpha")
        uBlendFlicker = GLES30.glGetUniformLocation(progBlend, "uFlicker")
        uBlendBrightness = GLES30.glGetUniformLocation(progBlend, "uBrightness")
        uBlendContrast = GLES30.glGetUniformLocation(progBlend, "uContrast")
        uBlendVibrance = GLES30.glGetUniformLocation(progBlend, "uVibrance")
        uBlendSaturation = GLES30.glGetUniformLocation(progBlend, "uSaturation")
        uBlendFirstFrame = GLES30.glGetUniformLocation(progBlend, "uFirstFrame")

        uProjBlend = GLES30.glGetUniformLocation(progProject, "uBlend")
        uProjVideoRect = GLES30.glGetUniformLocation(progProject, "uVideoRect")
        uProjEdgeStep = GLES30.glGetUniformLocation(progProject, "uEdgeStep")

        uBlurTex = GLES30.glGetUniformLocation(progBlur, "uTex")
        uBlurDir = GLES30.glGetUniformLocation(progBlur, "uDir")
        uBlurRadius = GLES30.glGetUniformLocation(progBlur, "uRadius")

        uOutTex = GLES30.glGetUniformLocation(progOut, "uTex")
        uOutVideoRect = GLES30.glGetUniformLocation(progOut, "uVideoRect")
        uOutDirs = GLES30.glGetUniformLocation(progOut, "uDirs")
        uOutSpreadUv = GLES30.glGetUniformLocation(progOut, "uSpreadUv")
        uOutFadeStart = GLES30.glGetUniformLocation(progOut, "uFadeStart")
        uOutFadeCurve = GLES30.glGetUniformLocation(progOut, "uFadeCurve")
        uOutDebanding = GLES30.glGetUniformLocation(progOut, "uDebanding")

        val vaos = IntArray(1)
        GLES30.glGenVertexArrays(1, vaos, 0)
        quadVao = vaos[0]
        GLES30.glBindVertexArray(quadVao)

        val vbos = IntArray(1)
        GLES30.glGenBuffers(1, vbos, 0)
        quadVbo = vbos[0]
        GLES30.glBindBuffer(GLES30.GL_ARRAY_BUFFER, quadVbo)
        val quadVerts = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
        val fb: FloatBuffer = ByteBuffer.allocateDirect(quadVerts.size * 4)
            .order(ByteOrder.nativeOrder())
            .asFloatBuffer()
            .put(quadVerts)
        fb.position(0)
        GLES30.glBufferData(GLES30.GL_ARRAY_BUFFER, quadVerts.size * 4, fb, GLES30.GL_STATIC_DRAW)

        val posLoc = GLES30.glGetAttribLocation(progBlend, "aPos")
        if (posLoc >= 0) {
            GLES30.glEnableVertexAttribArray(posLoc)
            GLES30.glVertexAttribPointer(posLoc, 2, GLES30.GL_FLOAT, false, 0, 0)
        }

        srcTex = makeTex(0, 0)
        srcTexW = 0
        srcTexH = 0
        blendFboA = makeFboPair(112, 64)
        blendFboB = makeFboPair(112, 64)
        useBlendA = true
        projFbo = makeFboPair(112, 112)
        blurA = makeFboPair(112, 112)
        blurB = makeFboPair(112, 112)
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, 0)
        return true
    }

    private fun drawQuad(prog: Int) {
        GLES30.glUseProgram(prog)
        GLES30.glBindVertexArray(quadVao)
        GLES30.glDrawArrays(GLES30.GL_TRIANGLE_STRIP, 0, 4)
    }

    private fun compileShader(type: Int, src: String): Int {
        val sh = GLES30.glCreateShader(type)
        GLES30.glShaderSource(sh, src)
        GLES30.glCompileShader(sh)
        val status = IntArray(1)
        GLES30.glGetShaderiv(sh, GLES30.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            android.util.Log.e(
                "FerroAmbilightGL",
                "Shader compile failed (type=$type): ${GLES30.glGetShaderInfoLog(sh)}"
            )
            GLES30.glDeleteShader(sh)
            return 0
        }
        return sh
    }

    private fun linkProgram(vsSrc: String, fsSrc: String): Int {
        val vs = compileShader(GLES30.GL_VERTEX_SHADER, vsSrc)
        val fs = compileShader(GLES30.GL_FRAGMENT_SHADER, fsSrc)
        if (vs == 0 || fs == 0) {
            if (vs != 0) GLES30.glDeleteShader(vs)
            if (fs != 0) GLES30.glDeleteShader(fs)
            return 0
        }
        val p = GLES30.glCreateProgram()
        GLES30.glAttachShader(p, vs)
        GLES30.glAttachShader(p, fs)
        GLES30.glBindAttribLocation(p, 0, "aPos")
        GLES30.glLinkProgram(p)
        GLES30.glDeleteShader(vs)
        GLES30.glDeleteShader(fs)
        val status = IntArray(1)
        GLES30.glGetProgramiv(p, GLES30.GL_LINK_STATUS, status, 0)
        if (status[0] == 0) {
            android.util.Log.e(
                "FerroAmbilightGL",
                "Program link failed: ${GLES30.glGetProgramInfoLog(p)}"
            )
            GLES30.glDeleteProgram(p)
            return 0
        }
        return p
    }

    private fun makeTex(w: Int, h: Int): Int {
        val ids = IntArray(1)
        GLES30.glGenTextures(1, ids, 0)
        val t = ids[0]
        GLES30.glBindTexture(GLES30.GL_TEXTURE_2D, t)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MIN_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_MAG_FILTER, GLES30.GL_LINEAR)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_S, GLES30.GL_CLAMP_TO_EDGE)
        GLES30.glTexParameteri(GLES30.GL_TEXTURE_2D, GLES30.GL_TEXTURE_WRAP_T, GLES30.GL_CLAMP_TO_EDGE)
        if (w > 0 && h > 0) {
            GLES30.glTexImage2D(
                GLES30.GL_TEXTURE_2D, 0, GLES30.GL_RGBA, w, h, 0,
                GLES30.GL_RGBA, GLES30.GL_UNSIGNED_BYTE, null
            )
        }
        return t
    }

    private fun makeFboPair(w: Int, h: Int): FboPair {
        val tex = makeTex(w, h)
        val fbos = IntArray(1)
        GLES30.glGenFramebuffers(1, fbos, 0)
        val fbo = fbos[0]
        GLES30.glBindFramebuffer(GLES30.GL_FRAMEBUFFER, fbo)
        GLES30.glFramebufferTexture2D(
            GLES30.GL_FRAMEBUFFER, GLES30.GL_COLOR_ATTACHMENT0,
            GLES30.GL_TEXTURE_2D, tex, 0
        )
        return FboPair(w, h, tex, fbo)
    }

    companion object {
        internal const val VS_QUAD = """#version 300 es
layout(location = 0) in vec2 aPos;
out vec2 vUv;
void main() {
  vUv = aPos * 0.5 + 0.5;
  gl_Position = vec4(aPos, 0.0, 1.0);
}
"""

        internal const val FS_BLEND = """#version 300 es
precision mediump float;
in vec2 vUv;
out vec4 fragColor;
uniform sampler2D uSrc;
uniform sampler2D uPrev;
uniform vec2 uCropMin;
uniform vec2 uCropMax;
uniform float uFadeAlpha;
uniform float uFlicker;
uniform float uBrightness;
uniform float uContrast;
uniform float uVibrance;
uniform float uSaturation;
uniform float uFirstFrame;

vec3 adjustColors(vec3 c) {
  c = (c - 0.5) * uContrast + 0.5;
  c *= uBrightness;
  float lum = dot(c, vec3(0.2126, 0.7152, 0.0722));
  vec3 gray = vec3(lum);
  c = mix(gray, c, uSaturation);
  float maxC = max(c.r, max(c.g, c.b));
  float minC = min(c.r, min(c.g, c.b));
  float sat = maxC - minC;
  c = mix(gray, c, 1.0 + (uVibrance - 1.0) * (1.0 - sat));
  return clamp(c, 0.0, 1.0);
}

void main() {
  vec2 uv = vec2(vUv.x, 1.0 - vUv.y);
  vec2 cropped = mix(uCropMin, uCropMax, uv);
  vec3 cur = adjustColors(texture(uSrc, cropped).rgb);
  if (uFirstFrame > 0.5) {
    fragColor = vec4(cur, 1.0);
    return;
  }
  vec3 prev = texture(uPrev, vUv).rgb;
  float curLum = dot(cur, vec3(0.2126, 0.7152, 0.0722));
  float prevLum = dot(prev, vec3(0.2126, 0.7152, 0.0722));
  float maxDelta = mix(1.0, 0.04, uFlicker);
  float d = curLum - prevLum;
  if (abs(d) > maxDelta && curLum > 0.001) {
    float targetLum = prevLum + sign(d) * maxDelta;
    cur *= clamp(targetLum / curLum, 0.25, 1.8);
  }
  vec3 outC = mix(prev, cur, clamp(uFadeAlpha, 0.04, 1.0));
  fragColor = vec4(clamp(outC, 0.0, 1.0), 1.0);
}
"""

        internal const val FS_PROJECT = """#version 300 es
precision mediump float;
in vec2 vUv;
out vec4 fragColor;
uniform sampler2D uBlend;
uniform vec4 uVideoRect;
uniform float uEdgeStep;

vec3 sampleRing(vec2 centered, float scaleVal) {
  vec2 suv = clamp(centered / max(1.0, scaleVal) + 0.5, 0.0, 1.0);
  return texture(uBlend, vec2(suv.x, 1.0 - suv.y)).rgb;
}

void main() {
  vec2 screenUv = vec2(vUv.x, 1.0 - vUv.y);
  vec2 vSize = max(vec2(0.01), uVideoRect.zw - uVideoRect.xy);
  vec2 rel = (screenUv - uVideoRect.xy) / vSize;
  vec2 centered = rel - 0.5;

  float maxAxis = max(abs(centered.x), abs(centered.y)) * 2.0;
  float stepSz = max(0.04, uEdgeStep);
  vec3 col;
  if (maxAxis <= 1.0) {
    col = sampleRing(centered, 1.0);
  } else {
    float ringF = (maxAxis - 1.0) / stepSz;
    float k0 = floor(ringF);
    float frac = fract(ringF);
    float s0 = 1.0 + (k0 + 1.0) * stepSz;
    float s1 = 1.0 + (k0 + 2.0) * stepSz;
    vec3 c0 = sampleRing(centered, s0);
    vec3 c1 = sampleRing(centered, s1);
    col = mix(c0, c1, frac * 0.5);
  }
  fragColor = vec4(col, 1.0);
}
"""

        internal const val FS_BLUR = """#version 300 es
precision mediump float;
in vec2 vUv;
out vec4 fragColor;
uniform sampler2D uTex;
uniform vec2 uDir;
uniform float uRadius;
void main() {
  vec2 s = uDir * uRadius;
  vec4 sum = texture(uTex, vUv) * 0.227027;
  sum += texture(uTex, clamp(vUv + s * 1.3846, 0.0, 1.0)) * 0.316216;
  sum += texture(uTex, clamp(vUv - s * 1.3846, 0.0, 1.0)) * 0.316216;
  sum += texture(uTex, clamp(vUv + s * 3.2308, 0.0, 1.0)) * 0.070270;
  sum += texture(uTex, clamp(vUv - s * 3.2308, 0.0, 1.0)) * 0.070270;
  fragColor = sum;
}
"""

        internal const val FS_SHADOW_OUT = """#version 300 es
precision mediump float;
in vec2 vUv;
out vec4 fragColor;
uniform sampler2D uTex;
uniform vec4 uVideoRect;
uniform vec4 uDirs;
uniform vec2 uSpreadUv;
uniform float uFadeStart;
uniform float uFadeCurve;
uniform float uDebanding;

float rand(vec2 co) {
  return fract(sin(dot(co, vec2(12.9898, 78.233))) * 43758.5453);
}

void main() {
  vec3 col = texture(uTex, vUv).rgb;
  vec2 screenUv = vec2(vUv.x, 1.0 - vUv.y);

  float dxLeft = max(0.0, uVideoRect.x - screenUv.x);
  float dxRight = max(0.0, screenUv.x - uVideoRect.z);
  float dyTop = max(0.0, uVideoRect.y - screenUv.y);
  float dyBot = max(0.0, screenUv.y - uVideoRect.w);
  float dx = max(dxLeft, dxRight);
  float dy = max(dyTop, dyBot);

  float easing = 16.0 / max(1.0, uFadeCurve * 0.64);
  float spX = max(0.02, uSpreadUv.x);
  float spY = max(0.02, uSpreadUv.y);

  float startX = spX * clamp(uFadeStart, -0.35, 0.85);
  float startY = spY * clamp(uFadeStart, -0.35, 0.85);
  float pX = clamp((dx - startX) / max(0.01, spX - startX), 0.0, 1.0);
  float pY = clamp((dy - startY) / max(0.01, spY - startY), 0.0, 1.0);

  float sX = pX * pX * (3.0 - 2.0 * pX);
  float sY = pY * pY * (3.0 - 2.0 * pY);
  float lightX = 1.0 - pow(sX, easing);
  float lightY = 1.0 - pow(sY, easing);

  if (dxLeft > 0.0005 && uDirs.w < 0.5) lightX = 0.0;
  if (dxRight > 0.0005 && uDirs.y < 0.5) lightX = 0.0;
  if (dyTop > 0.0005 && uDirs.x < 0.5) lightY = 0.0;
  if (dyBot > 0.0005 && uDirs.z < 0.5) lightY = 0.0;

  float mask = clamp(lightX * lightY, 0.0, 1.0);
  vec3 rgb = col * mask;

  if (mask > 0.004 && uDebanding > 0.001) {
    float d = (rand(gl_FragCoord.xy) - 0.5) * (uDebanding * 0.018);
    rgb = max(vec3(0.0), rgb + d);
  }
  fragColor = vec4(rgb, mask);
}
"""
    }
}
