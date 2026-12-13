package com.youtuberust.android

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.TypedValue
import android.view.Gravity
import android.view.PixelCopy
import android.view.View
import android.view.animation.LinearInterpolator
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ExecutorService
import kotlin.math.min

class StartupSkeletonOverlay(context: Context) : FrameLayout(context) {

    companion object {
        private const val HEADER_FILE_NAME = "cached_yt_header.png"
        private const val HEADER_TMP_NAME = "cached_yt_header.png.tmp"
        private const val BG_COLOR = 0xFF0F0F0F.toInt()
    }

    private val headerImage = ImageView(context).apply {
        scaleType = ImageView.ScaleType.FIT_XY
        visibility = View.GONE
    }
    private val skeletonCanvas = SkeletonCanvasView(context)
    private var headerBitmap: Bitmap? = null
    private var dismissing = false

    init {
        setBackgroundColor(BG_COLOR)
        isClickable = true
        isFocusable = false
        visibility = View.GONE

        addView(
            skeletonCanvas,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )
        addView(
            headerImage,
            LayoutParams(LayoutParams.MATCH_PARENT, dp(48f)).apply {
                gravity = Gravity.TOP
            }
        )
    }

    fun show(watchMode: Boolean) {
        dismissing = false
        animate().cancel()
        alpha = 1f
        loadCachedHeaderIntoView()
        skeletonCanvas.setWatchMode(watchMode)
        visibility = View.VISIBLE
        skeletonCanvas.startAnim()
    }

    fun dismiss() {
        if (visibility != View.VISIBLE || dismissing) {
            skeletonCanvas.stopAnim()
            return
        }
        dismissing = true
        animate().cancel()
        animate()
            .alpha(0f)
            .setDuration(180L)
            .withEndAction {
                visibility = View.GONE
                alpha = 1f
                dismissing = false
                skeletonCanvas.stopAnim()
            }
            .start()
    }

    fun isShowing(): Boolean = visibility == View.VISIBLE && !dismissing

    fun destroyOverlay() {
        animate().cancel()
        skeletonCanvas.stopAnim()
        headerImage.setImageDrawable(null)
        headerBitmap?.recycle()
        headerBitmap = null
    }

    private fun loadCachedHeaderIntoView() {
        val file = File(context.filesDir, HEADER_FILE_NAME)
        val bmp = if (file.exists() && file.length() > 128L) {
            runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
        } else {
            null
        }
        val prev = headerBitmap
        headerBitmap = bmp
        if (bmp != null && bmp.width > 64 && bmp.height > 16) {
            headerImage.setImageBitmap(bmp)
            headerImage.visibility = View.VISIBLE
            skeletonCanvas.setHasCachedHeader(true)
        } else {
            headerImage.setImageDrawable(null)
            headerImage.visibility = View.GONE
            skeletonCanvas.setHasCachedHeader(false)
        }
        if (prev != null && prev !== bmp && !prev.isRecycled) {
            prev.recycle()
        }
    }

    fun captureHeaderFromWebView(activity: Activity, webView: WebView, ioExecutor: ExecutorService) {
        if (activity.isFinishing || activity.isDestroyed) return
        val decor = activity.window?.decorView ?: return
        val w = webView.width
        val headerH = dp(48f)
        if (w < 120 || headerH < 24 || decor.width <= 0 || decor.height <= 0) return

        val loc = IntArray(2)
        webView.getLocationInWindow(loc)
        val left = loc[0].coerceIn(0, decor.width - 1)
        val top = loc[1].coerceIn(0, decor.height - 1)
        val right = (loc[0] + w).coerceIn(left + 1, decor.width)
        val bottom = (loc[1] + headerH).coerceIn(top + 1, decor.height)
        if (right - left < 100 || bottom - top < 20) return

        val srcRect = Rect(left, top, right, bottom)
        val bmp = runCatching {
            Bitmap.createBitmap(srcRect.width(), srcRect.height(), Bitmap.Config.ARGB_8888)
        }.getOrNull() ?: return

        runCatching {
            PixelCopy.request(
                activity.window,
                srcRect,
                bmp,
                { result ->
                    if (result != PixelCopy.SUCCESS) {
                        bmp.recycle()
                        return@request
                    }
                    ioExecutor.execute {
                        try {
                            if (!hasVisibleHeaderContent(bmp)) return@execute
                            val tmp = File(context.filesDir, HEADER_TMP_NAME)
                            val target = File(context.filesDir, HEADER_FILE_NAME)
                            FileOutputStream(tmp).use { out ->
                                bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                            }
                            if (tmp.length() > 128L) {
                                if (target.exists()) target.delete()
                                tmp.renameTo(target)
                            } else {
                                tmp.delete()
                            }
                        } catch (_: Throwable) {
                        } finally {
                            bmp.recycle()
                        }
                    }
                },
                Handler(Looper.getMainLooper())
            )
        }.onFailure {
            bmp.recycle()
        }
    }

    private fun hasVisibleHeaderContent(bmp: Bitmap): Boolean {
        val w = bmp.width
        val h = bmp.height
        if (w <= 0 || h <= 0) return false
        var brightPixels = 0
        val stepX = (w / 48).coerceAtLeast(4)
        val stepY = (h / 12).coerceAtLeast(3)
        var y = stepY
        while (y < h) {
            var x = stepX
            while (x < w) {
                val px = bmp.getPixel(x, y)
                val r = Color.red(px)
                val g = Color.green(px)
                val b = Color.blue(px)
                if (r > 135 || g > 135 || b > 135) {
                    brightPixels++
                    if (brightPixels >= 14) return true
                }
                x += stepX
            }
            y += stepY
        }
        return false
    }

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

    private class SkeletonCanvasView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private var watchMode = false
        private var hasCachedHeader = false
        private var shimmerPhase = 0f
        private var animStartMs = 0L

        private val shimmerPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val solidPaint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val dividerPaint = Paint().apply {
            color = 0xFF1F1F23.toInt()
            strokeWidth = density
        }
        private val rectTmp = RectF()
        private val gradientMatrix = Matrix()
        private var cachedWidth = -1
        private var shimmerShader: LinearGradient? = null

        private val rBlockPaths = listOf(
            buildPolyPath(
                floatArrayOf(88.8f, 69.6f, 171.2f, 117.2f, 171.2f, 138.8f, 157.2f, 146.9f, 138.4f, 136.1f, 152.5f, 128.0f, 107.3f, 101.9f, 107.3f, 110.0f, 88.8f, 99.3f)
            ),
            buildPolyPath(
                floatArrayOf(88.8f, 108.3f, 107.3f, 119.0f, 107.3f, 127.1f, 171.2f, 164.0f, 171.2f, 185.6f, 88.8f, 138.0f)
            ),
            buildPolyPath(
                floatArrayOf(88.8f, 147.0f, 122.2f, 166.3f, 88.8f, 185.6f)
            )
        )
        private val rCentroids = arrayOf(
            floatArrayOf(133.9f - 50f, 118.6f - 47.6f),
            floatArrayOf(122.9f - 50f, 140.3f - 47.6f),
            floatArrayOf(99.9f - 50f, 166.3f - 47.6f)
        )
        private val rDelays = floatArrayOf(0f, 0.22f, 0.44f)
        private val transformedPath = Path()
        private val rMatrix = Matrix()
        private val rPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }

        private val animator = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 1300L
            repeatCount = ValueAnimator.INFINITE
            interpolator = LinearInterpolator()
            addUpdateListener {
                shimmerPhase = it.animatedValue as Float
                invalidate()
            }
        }

        fun setWatchMode(enabled: Boolean) {
            watchMode = enabled
            invalidate()
        }

        fun setHasCachedHeader(hasHeader: Boolean) {
            hasCachedHeader = hasHeader
            invalidate()
        }

        fun startAnim() {
            animStartMs = SystemClock.uptimeMillis()
            if (!animator.isRunning) {
                animator.start()
            }
        }

        fun stopAnim() {
            if (animator.isRunning) {
                animator.cancel()
            }
        }

        private fun dp(v: Float): Float = v * density

        private fun ensureShader(w: Int) {
            if (w <= 0 || w == cachedWidth) return
            cachedWidth = w
            val span = w * 0.7f
            shimmerShader = LinearGradient(
                0f, 0f, span, 0f,
                intArrayOf(0xFF1A1A1E.toInt(), 0xFF28282F.toInt(), 0xFF1A1A1E.toInt()),
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
            shimmerPaint.shader = shimmerShader
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val w = width.toFloat()
            val h = height.toFloat()
            if (w <= 0f || h <= 0f) return

            ensureShader(width)
            val span = w * 0.7f
            val tx = -span + (w + span * 2f) * shimmerPhase
            gradientMatrix.setTranslate(tx, 0f)
            shimmerShader?.setLocalMatrix(gradientMatrix)

            val headerH = dp(48f)
            if (!hasCachedHeader) {
                drawFallbackHeader(canvas, w, headerH)
            }

            if (watchMode) {
                drawWatchSkeleton(canvas, w, h, headerH)
            } else {
                drawHomeSkeleton(canvas, w, h, headerH)
            }
        }

        private fun drawFallbackHeader(canvas: Canvas, w: Float, headerH: Float) {
            solidPaint.color = BG_COLOR
            canvas.drawRect(0f, 0f, w, headerH, solidPaint)
            rectTmp.set(dp(14f), dp(14f), dp(112f), headerH - dp(14f))
            canvas.drawRoundRect(rectTmp, dp(6f), dp(6f), shimmerPaint)
            val r = dp(12f)
            val cy = headerH / 2f
            canvas.drawCircle(w - dp(24f), cy, r, shimmerPaint)
            canvas.drawCircle(w - dp(62f), cy, r, shimmerPaint)
            canvas.drawCircle(w - dp(100f), cy, r, shimmerPaint)
        }

        private fun drawHomeSkeleton(canvas: Canvas, w: Float, h: Float, topOffset: Float) {
            // Filter chips row
            var cx = dp(12f)
            val chipY = topOffset + dp(8f)
            val chipH = dp(32f)
            val chipWidths = floatArrayOf(46f, 76f, 92f, 68f, 84f)
            for (cwDp in chipWidths) {
                val cw = dp(cwDp)
                if (cx + cw > w - dp(8f)) break
                rectTmp.set(cx, chipY, cx + cw, chipY + chipH)
                canvas.drawRoundRect(rectTmp, dp(8f), dp(8f), shimmerPaint)
                cx += cw + dp(8f)
            }

            // Video cards
            val navH = dp(58f)
            var y = chipY + chipH + dp(12f)
            val thumbH = w * 9f / 16f
            val pad = dp(12f)
            val avatarR = dp(18f)
            while (y < h - navH - dp(24f)) {
                canvas.drawRect(0f, y, w, y + thumbH, shimmerPaint)
                val metaY = y + thumbH + dp(12f)
                if (metaY + dp(44f) < h - navH) {
                    canvas.drawCircle(pad + avatarR, metaY + avatarR, avatarR, shimmerPaint)
                    val textLeft = pad + avatarR * 2f + dp(12f)
                    val textRight = w - pad
                    rectTmp.set(textLeft, metaY + dp(2f), textRight - dp(18f), metaY + dp(15f))
                    canvas.drawRoundRect(rectTmp, dp(5f), dp(5f), shimmerPaint)
                    rectTmp.set(textLeft, metaY + dp(22f), textLeft + (textRight - textLeft) * 0.56f, metaY + dp(34f))
                    canvas.drawRoundRect(rectTmp, dp(5f), dp(5f), shimmerPaint)
                }
                y = metaY + dp(58f)
            }

            // Bottom pivot bar placeholder
            solidPaint.color = BG_COLOR
            canvas.drawRect(0f, h - navH, w, h, solidPaint)
            canvas.drawLine(0f, h - navH, w, h - navH, dividerPaint)
            val cols = 4
            val slotW = w / cols
            val iconW = dp(24f)
            val iconY = h - navH + dp(10f)
            for (i in 0 until cols) {
                val center = slotW * (i + 0.5f)
                rectTmp.set(center - iconW / 2f, iconY, center + iconW / 2f, iconY + dp(20f))
                canvas.drawRoundRect(rectTmp, dp(5f), dp(5f), shimmerPaint)
                rectTmp.set(center - dp(18f), iconY + dp(26f), center + dp(18f), iconY + dp(34f))
                canvas.drawRoundRect(rectTmp, dp(4f), dp(4f), shimmerPaint)
            }
        }

        private fun drawWatchSkeleton(canvas: Canvas, w: Float, h: Float, topOffset: Float) {
            val boxH = w * 9f / 16f
            solidPaint.color = 0xFF0D0D0D.toInt()
            canvas.drawRect(0f, topOffset, w, topOffset + boxH, solidPaint)

            // Draw animated white 3-block R logo centered inside 16:9 box
            val logoSize = min(dp(64f), boxH * 0.36f)
            val scaleToView = logoSize / 160f
            val ox = (w - logoSize) / 2f
            val oy = topOffset + (boxH - logoSize) / 2f
            val elapsedSec = ((SystemClock.uptimeMillis() - animStartMs).coerceAtLeast(0L)) / 1000f
            val cycle = 1.05f

            for (i in 0..2) {
                var p = ((elapsedSec - rDelays[i]) % cycle) / cycle
                if (p < 0f) p += 1f
                val k = when {
                    p < 0.18f -> smoothstep(p / 0.18f)
                    p < 0.30f -> 1f
                    p < 0.62f -> 1f - smoothstep((p - 0.30f) / 0.32f)
                    else -> 0f
                }
                val op = 0.20f + 0.80f * k
                val sc = 0.94f + 0.09f * k
                val c = rCentroids[i]
                rMatrix.reset()
                rMatrix.postTranslate(-c[0], -c[1])
                rMatrix.postScale(sc, sc)
                rMatrix.postTranslate(c[0], c[1])
                rMatrix.postScale(scaleToView, scaleToView)
                rMatrix.postTranslate(ox, oy)
                rBlockPaths[i].transform(rMatrix, transformedPath)
                rPaint.alpha = (op * 255f).toInt().coerceIn(0, 255)
                canvas.drawPath(transformedPath, rPaint)
            }

            // Metadata placeholders below 16:9 box
            val pad = dp(14f)
            var y = topOffset + boxH + dp(16f)
            if (y + dp(90f) < h) {
                rectTmp.set(pad, y, w - pad * 1.5f, y + dp(18f))
                canvas.drawRoundRect(rectTmp, dp(6f), dp(6f), shimmerPaint)
                y += dp(26f)
                rectTmp.set(pad, y, w * 0.64f, y + dp(16f))
                canvas.drawRoundRect(rectTmp, dp(6f), dp(6f), shimmerPaint)
                y += dp(30f)
                val avR = dp(18f)
                canvas.drawCircle(pad + avR, y + avR, avR, shimmerPaint)
                rectTmp.set(pad + avR * 2f + dp(12f), y + dp(10f), pad + dp(160f), y + dp(24f))
                canvas.drawRoundRect(rectTmp, dp(5f), dp(5f), shimmerPaint)
                rectTmp.set(w - pad - dp(86f), y + dp(4f), w - pad, y + dp(34f))
                canvas.drawRoundRect(rectTmp, dp(17f), dp(17f), shimmerPaint)
            }
        }

        private fun smoothstep(t: Float): Float {
            val c = t.coerceIn(0f, 1f)
            return c * c * (3f - 2f * c)
        }

        private fun buildPolyPath(coords: FloatArray): Path {
            val p = Path()
            if (coords.size < 4) return p
            p.moveTo(coords[0] - 50f, coords[1] - 47.6f)
            var i = 2
            while (i + 1 < coords.size) {
                p.lineTo(coords[i] - 50f, coords[i + 1] - 47.6f)
                i += 2
            }
            p.close()
            return p
        }
    }
}
