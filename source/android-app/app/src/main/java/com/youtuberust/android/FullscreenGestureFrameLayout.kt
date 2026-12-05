package com.youtuberust.android

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.AttributeSet
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Fullscreen container supporting intuitive swipe gestures:
 * - Left vertical swipe: window brightness + compact HUD pill
 * - Right vertical swipe: system media volume with Android native slider (FLAG_SHOW_UI)
 * - Top-half horizontal swipe: playback speed (0.25x - 3.00x, step 0.05x) + HUD pill
 */
class FullscreenGestureFrameLayout @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : FrameLayout(context, attrs, defStyleAttr) {

    private enum class GestureMode { NONE, BRIGHTNESS, VOLUME, SPEED }

    var gesturesEnabled: Boolean = true
    var canInterceptGesture: (() -> Boolean)? = null
    var currentBrightnessProvider: (() -> Float)? = null
    var onBrightnessChange: ((Float) -> Unit)? = null
    var currentPlaybackRateProvider: (() -> Float)? = null
    var onSpeedChange: ((Float) -> Unit)? = null
    var onSpeedCommit: ((Float) -> Unit)? = null
    var videoTopPxProvider: (() -> Int)? = null
    var isLandscapeProvider: (() -> Boolean)? = null
    var onTouchDiagnostic: ((String, Float, Float, String) -> Unit)? = null

    private val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
    private val density = resources.displayMetrics.density
    private val uiHandler = Handler(Looper.getMainLooper())
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager

    private var mode = GestureMode.NONE
    private var activePointerId = -1
    private var downX = 0f
    private var downY = 0f
    private var baselineVol = 0
    private var lastAppliedVol = -1
    private var lastVolumeUiPingAt = 0L
    private var baselineBrightness = 0.5f
    private var baselineSpeed = 1.0f
    private var lastAppliedSpeed = 1.0f

    private enum class HudIconKind { BRIGHTNESS, SPEED }

    private inner class HudIconView(context: Context) : View(context) {
        var kind: HudIconKind = HudIconKind.BRIGHTNESS
            set(value) {
                if (field != value) {
                    field = value
                    invalidate()
                }
            }

        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.STROKE
            strokeWidth = 1.7f * density
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            style = Paint.Style.FILL
        }
        private val arcRect = RectF()

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val cx = width / 2f
            val cy = height / 2f
            val r = (width.coerceAtMost(height) / 2f) - 1.5f * density
            if (kind == HudIconKind.BRIGHTNESS) {
                val coreR = r * 0.42f
                canvas.drawCircle(cx, cy, coreR, strokePaint)
                val rayStart = r * 0.66f
                val rayEnd = r * 0.94f
                for (i in 0 until 8) {
                    val rad = Math.toRadians(i * 45.0)
                    val sx = cx + (rayStart * cos(rad)).toFloat()
                    val sy = cy + (rayStart * sin(rad)).toFloat()
                    val ex = cx + (rayEnd * cos(rad)).toFloat()
                    val ey = cy + (rayEnd * sin(rad)).toFloat()
                    canvas.drawLine(sx, sy, ex, ey, strokePaint)
                }
            } else {
                val arcR = r * 0.85f
                arcRect.set(cx - arcR, cy - arcR + 1.5f * density, cx + arcR, cy + arcR + 1.5f * density)
                canvas.drawArc(arcRect, 155f, 230f, false, strokePaint)
                val needleRad = Math.toRadians(-45.0)
                val nx = cx + (arcR * 0.7f * cos(needleRad)).toFloat()
                val ny = (cy + 1.5f * density) + (arcR * 0.7f * sin(needleRad)).toFloat()
                canvas.drawLine(cx, cy + 1.5f * density, nx, ny, strokePaint)
                canvas.drawCircle(cx, cy + 1.5f * density, 1.8f * density, fillPaint)
            }
        }
    }

    private val hudPill: LinearLayout
    private val hudIcon: HudIconView
    private val hudLabel: TextView
    private val hudTrackBg: FrameLayout
    private val hudTrackFill: View
    private var lastHudTopMargin = -1
    private var hudShownForGesture = false
    private var lastHudText = ""

    private val hideHudRunnable = Runnable {
        hudShownForGesture = false
        hudPill.animate().alpha(0f).setDuration(180L).withEndAction {
            hudPill.visibility = View.GONE
        }.start()
    }

    init {
        hudPill = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            alpha = 0f
            val padH = (14 * density).roundToInt()
            val padV = (9 * density).roundToInt()
            setPadding(padH, padV, padH, padV)
            background = GradientDrawable().apply {
                setColor(Color.argb(226, 18, 18, 18))
                cornerRadius = 999f
                setStroke((1 * density).roundToInt(), Color.argb(38, 255, 255, 255))
            }
            elevation = 10 * density
        }

        hudIcon = HudIconView(context)

        hudLabel = TextView(context).apply {
            setTextColor(Color.WHITE)
            textSize = 13f
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            minWidth = (40 * density).roundToInt()
        }

        hudTrackBg = FrameLayout(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.argb(72, 255, 255, 255))
                cornerRadius = 999f
            }
        }
        hudTrackFill = View(context).apply {
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#F5C842"))
                cornerRadius = 999f
            }
            pivotX = 0f
        }
        hudTrackBg.addView(
            hudTrackFill,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)
        )

        val iconSize = (18 * density).roundToInt()
        hudPill.addView(hudIcon, LinearLayout.LayoutParams(iconSize, iconSize))
        hudPill.addView(
            hudTrackBg,
            LinearLayout.LayoutParams(
                (116 * density).roundToInt(),
                (3.5f * density).roundToInt()
            ).apply {
                marginStart = (10 * density).roundToInt()
                marginEnd = (10 * density).roundToInt()
            }
        )
        hudPill.addView(
            hudLabel,
            LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
        )

        val pillParams = LayoutParams(
            LayoutParams.WRAP_CONTENT,
            LayoutParams.WRAP_CONTENT,
            Gravity.TOP or Gravity.CENTER_HORIZONTAL
        ).apply {
            topMargin = (42 * density).roundToInt()
        }
        addView(hudPill, pillParams)
    }

    override fun onInterceptTouchEvent(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN || ev.actionMasked == MotionEvent.ACTION_UP || ev.actionMasked == MotionEvent.ACTION_CANCEL) {
            recordTouchDiagnostic(if (ev.actionMasked == MotionEvent.ACTION_DOWN) "down" else if (ev.actionMasked == MotionEvent.ACTION_UP) "up" else "cancel", ev)
        }
        if (!gesturesEnabled || (canInterceptGesture?.invoke() == false) || visibility != View.VISIBLE || childCount <= 1) {
            activePointerId = -1
            mode = GestureMode.NONE
            return super.onInterceptTouchEvent(ev)
        }
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val topIgnore = 56f * density
                val bottomIgnore = height - 88f * density
                if (ev.y < topIgnore || ev.y > bottomIgnore) {
                    activePointerId = -1
                    mode = GestureMode.NONE
                    return false
                }
                activePointerId = ev.getPointerId(0)
                downX = ev.x
                downY = ev.y
                mode = GestureMode.NONE
                baselineVol = audioManager?.getStreamVolume(AudioManager.STREAM_MUSIC) ?: 0
                lastAppliedVol = baselineVol
                val curBright = currentBrightnessProvider?.invoke() ?: -1f
                baselineBrightness = if (curBright >= 0f) {
                    curBright.coerceIn(0.01f, 1f)
                } else {
                    val sys = runCatching {
                        Settings.System.getInt(context.contentResolver, Settings.System.SCREEN_BRIGHTNESS)
                    }.getOrDefault(128)
                    (sys / 255f).coerceIn(0.01f, 1f)
                }
                baselineSpeed = (currentPlaybackRateProvider?.invoke() ?: 1.0f).coerceIn(0.25f, 3.00f)
                lastAppliedSpeed = baselineSpeed
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (activePointerId == -1 || ev.pointerCount > 1) return false
                val idx = ev.findPointerIndex(activePointerId)
                if (idx < 0) return false
                val dx = ev.getX(idx) - downX
                val dy = ev.getY(idx) - downY
                if (mode == GestureMode.NONE) {
                    if (abs(dy) > touchSlop && abs(dy) > abs(dx) * 1.15f) {
                        mode = if (downX < width / 2f) GestureMode.BRIGHTNESS else GestureMode.VOLUME
                        if (mode == GestureMode.VOLUME) {
                            audioManager?.adjustStreamVolume(
                                AudioManager.STREAM_MUSIC,
                                AudioManager.ADJUST_SAME,
                                AudioManager.FLAG_SHOW_UI
                            )
                            lastVolumeUiPingAt = android.os.SystemClock.elapsedRealtime()
                        }
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    } else if (abs(dx) > touchSlop && abs(dx) > abs(dy) * 1.15f && downY < height / 2f) {
                        mode = GestureMode.SPEED
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                }
                return mode != GestureMode.NONE
            }
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                if (mode != GestureMode.NONE) {
                    finishGesture()
                    return true
                }
                activePointerId = -1
            }
        }
        return super.onInterceptTouchEvent(ev)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            recordTouchDiagnostic(if (event.actionMasked == MotionEvent.ACTION_UP) "handled-up" else "handled-cancel", event)
        }
        if (!gesturesEnabled || mode == GestureMode.NONE) {
            return super.onTouchEvent(event)
        }
        when (event.actionMasked) {
            MotionEvent.ACTION_MOVE -> {
                val idx = event.findPointerIndex(activePointerId)
                if (idx < 0) return true
                val curX = event.getX(idx)
                val curY = event.getY(idx)
                val span = (height * 0.55f).coerceAtLeast(180f)

                when (mode) {
                    GestureMode.VOLUME -> {
                        val am = audioManager ?: return true
                        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                        val min = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                            am.getStreamMinVolume(AudioManager.STREAM_MUSIC)
                        } else {
                            0
                        }
                        val delta = ((downY - curY) / span) * (max - min)
                        val target = (baselineVol + delta).roundToInt().coerceIn(min, max)
                        if (target != lastAppliedVol) {
                            val stepDir = if (target > lastAppliedVol) {
                                AudioManager.ADJUST_RAISE
                            } else {
                                AudioManager.ADJUST_LOWER
                            }
                            val steps = abs(target - lastAppliedVol).coerceAtMost(max - min)
                            for (i in 0 until steps) {
                                am.adjustStreamVolume(
                                    AudioManager.STREAM_MUSIC,
                                    stepDir,
                                    AudioManager.FLAG_SHOW_UI
                                )
                            }
                            lastAppliedVol = target
                            lastVolumeUiPingAt = android.os.SystemClock.elapsedRealtime()
                        } else {
                            val now = android.os.SystemClock.elapsedRealtime()
                            if (now - lastVolumeUiPingAt >= 250L) {
                                am.adjustStreamVolume(
                                    AudioManager.STREAM_MUSIC,
                                    AudioManager.ADJUST_SAME,
                                    AudioManager.FLAG_SHOW_UI
                                )
                                lastVolumeUiPingAt = now
                            }
                        }
                    }
                    GestureMode.BRIGHTNESS -> {
                        val delta = (downY - curY) / span
                        val target = (baselineBrightness + delta).coerceIn(0.01f, 1.0f)
                        onBrightnessChange?.invoke(target)
                        val pct = (target * 100f).roundToInt().coerceIn(1, 100)
                        showHud(HudIconKind.BRIGHTNESS, "$pct%", target, showTrack = true)
                    }
                    GestureMode.SPEED -> {
                        val steps = ((curX - downX) / (24f * density)).roundToInt()
                        val raw = baselineSpeed + steps * 0.05f
                        val snapped = ((raw * 20f).roundToInt() / 20f).coerceIn(0.25f, 3.00f)
                        if (abs(snapped - lastAppliedSpeed) >= 0.001f) {
                            lastAppliedSpeed = snapped
                            onSpeedChange?.invoke(snapped)
                        }
                        val formatted = String.format(java.util.Locale.US, "%.2f", snapped)
                        showHud(HudIconKind.SPEED, "${formatted}×", (snapped - 0.25f) / 2.75f, showTrack = true)
                    }
                    GestureMode.NONE -> Unit
                }
                return true
            }
            MotionEvent.ACTION_POINTER_DOWN,
            MotionEvent.ACTION_UP,
            MotionEvent.ACTION_CANCEL -> {
                finishGesture()
                return true
            }
        }
        return true
    }

    private fun finishGesture() {
        val finishedMode = mode
        mode = GestureMode.NONE
        activePointerId = -1
        hudShownForGesture = false
        lastHudText = ""
        parent?.requestDisallowInterceptTouchEvent(false)
        if (finishedMode == GestureMode.SPEED) {
            onSpeedCommit?.invoke(lastAppliedSpeed)
        }
        uiHandler.removeCallbacks(hideHudRunnable)
        uiHandler.postDelayed(hideHudRunnable, 900L)
    }

    private fun recordTouchDiagnostic(action: String, event: MotionEvent) {
        val nx = (event.x / width.coerceAtLeast(1)).coerceIn(0f, 1f)
        val ny = (event.y / height.coerceAtLeast(1)).coerceIn(0f, 1f)
        val detail = "gesturesEnabled=$gesturesEnabled,mode=${mode.name},visible=${visibility == View.VISIBLE}"
        onTouchDiagnostic?.invoke(action, nx, ny, detail)
    }

    private fun positionHudPill() {
        val cutoutTop = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            rootWindowInsets?.displayCutout?.safeInsetTop ?: 0
        } else {
            0
        }
        val safeTopPx = maxOf(cutoutTop, (28 * density).roundToInt()) + (14 * density).roundToInt()
        val pillH = (38 * density).roundToInt()
        val videoTopPx = videoTopPxProvider?.invoke() ?: -1
        val isLandscape = isLandscapeProvider?.invoke() == true || width > height
        val targetTop = if (!isLandscape && videoTopPx > safeTopPx + pillH + (12 * density).roundToInt()) {
            videoTopPx - pillH - (14 * density).roundToInt()
        } else {
            safeTopPx
        }
        if (targetTop != lastHudTopMargin) {
            lastHudTopMargin = targetTop
            val lp = hudPill.layoutParams as LayoutParams
            lp.topMargin = targetTop
            hudPill.layoutParams = lp
        }
    }

    private fun showHud(iconKind: HudIconKind, text: String, progress: Float, showTrack: Boolean) {
        uiHandler.removeCallbacks(hideHudRunnable)
        if (!hudShownForGesture) {
            hudShownForGesture = true
            hudPill.animate().cancel()
            positionHudPill()
            hudPill.bringToFront()
            hudIcon.kind = iconKind
            hudTrackBg.visibility = if (showTrack) View.VISIBLE else View.GONE
            if (hudPill.visibility != View.VISIBLE) {
                hudPill.alpha = 0f
                hudPill.visibility = View.VISIBLE
            }
            hudPill.animate().alpha(1f).setDuration(80L).start()
        } else if (hudIcon.kind != iconKind) {
            hudIcon.kind = iconKind
        }
        if (text != lastHudText) {
            lastHudText = text
            hudLabel.text = text
        }
        if (showTrack) {
            hudTrackFill.scaleX = progress.coerceIn(0.02f, 1f)
        }
    }
}
