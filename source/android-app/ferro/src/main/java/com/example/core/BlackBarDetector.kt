package com.example.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

data class BlackBarState(
    val hPct: Float = 0f,
    val vPct: Float = 0f,
    val fillActive: Boolean = false,
    val locked: Boolean = false
)

/**
 * Exact 1:1 native port of YoutubeRustAndroid's Module A (`ambilight.js` lines 73-419):
 * Strict Desktop-Rule Black-Bar Detector (10-second scan -> hard lock).
 *
 * Designed as a pure state machine operating on 256x256 RGBA frames (read once every 1000ms
 * from a tiny GL FBO while playing, then freed immediately once locked).
 */
class BlackBarDetector {
    enum class Axis { H, V }

    private var currentMediaKey: String? = null
    private var autoCropEnabled: Boolean = true
    var activeTicks: Int = 0
        private set
    private val histH = mutableListOf<Double>()
    private val histV = mutableListOf<Double>()

    var state: BlackBarState = BlackBarState()
        private set

    val isLocked: Boolean
        get() = state.locked

    val sampleCounts: Pair<Int, Int>
        get() = histH.size to histV.size

    fun reset(mediaKey: String? = null) {
        currentMediaKey = mediaKey
        activeTicks = 0
        histH.clear()
        histV.clear()
        state = BlackBarState()
    }

    /**
     * Processes one 256x256 RGBA frame (length >= 256 * 256 * 4).
     * Returns true if `state` changed meaningfully (`>= 0.4%` or `fillActive` or `locked`).
     */
    fun processRgbaFrame(
        mediaKey: String,
        rgba: ByteArray,
        autoCropBlackBars: Boolean
    ): Boolean {
        autoCropEnabled = autoCropBlackBars
        if (mediaKey.isBlank() || !autoCropBlackBars) {
            val wasActive = currentMediaKey != null || state.fillActive || state.locked
            if (wasActive) reset(null)
            return wasActive
        }
        if (mediaKey != currentMediaKey) {
            reset(mediaKey)
        }
        if (state.locked) return false
        if (rgba.size < BAR_DIM * BAR_DIM * 4) return false

        activeTicks++

        // Skip fade-to-black / pure dark scenes so they don't corrupt samples
        var centerLum = 0.0
        var centerCount = 0
        var y = 72
        while (y < 184) {
            var x = 72
            while (x < 184) {
                val o = (y * BAR_DIM + x) * 4
                centerLum += (rgba[o].toInt() and 0xFF) +
                    (rgba[o + 1].toInt() and 0xFF) +
                    (rgba[o + 2].toInt() and 0xFF)
                centerCount++
                x += 16
            }
            y += 16
        }

        if (centerCount > 0 && centerLum / (centerCount * 3.0) >= 24.0) {
            val hVal = detectStrictAxisBar(rgba, Axis.H)
            val vVal = detectStrictAxisBar(rgba, Axis.V)
            // Guard: real videos are never pure-black boxed on all 4 sides simultaneously
            if (!(hVal != null && vVal != null && hVal >= BAR_MIN_PCT && vVal >= BAR_MIN_PCT)) {
                if (hVal != null) histH.add(hVal)
                if (vVal != null) histV.add(vVal)
            }
        }

        val done = activeTicks >= BAR_SCAN_TICKS && (histH.size >= 3 || histV.size >= 3)
        var bestH = pickModeCluster(histH, if (done) 0.45 else 0.6)
        var bestV = pickModeCluster(histV, if (done) 0.45 else 0.6)
        if (bestH >= BAR_MIN_PCT && bestV >= BAR_MIN_PCT) {
            if (bestV >= bestH) bestH = 0.0 else bestV = 0.0
        }

        return if (done) {
            publishState(bestH, bestV, locked = true)
        } else if (histH.size >= 2 || histV.size >= 2) {
            publishState(bestH, bestV, locked = false)
        } else {
            false
        }
    }

    private fun publishState(hPctRaw: Double, vPctRaw: Double, locked: Boolean): Boolean {
        val h = hPctRaw.coerceIn(0.0, BAR_MAX_PCT).toFloat()
        val v = vPctRaw.coerceIn(0.0, BAR_MAX_PCT).toFloat()
        val fillActive = autoCropEnabled && (h >= BAR_MIN_PCT || v >= BAR_MIN_PCT)
        val prev = state
        val nextH = if (fillActive) h else 0f
        val nextV = if (fillActive) v else 0f
        val changed = abs(prev.hPct - h) >= 0.4f ||
            abs(prev.vPct - v) >= 0.4f ||
            prev.fillActive != fillActive ||
            prev.locked != locked
        state = BlackBarState(
            hPct = nextH,
            vPct = nextV,
            fillActive = fillActive,
            locked = locked
        )
        return changed
    }

    companion object {
        const val BAR_DIM = 256
        const val BAR_SCAN_TICKS = 10
        const val BAR_MIN_PCT = 2.0
        const val BAR_MAX_PCT = 38.0
        const val BAR_MIN_CERTAINTY = 0.65

        private val SCAN_U = intArrayOf(42, 85, 128, 171, 214)

        internal fun easeInOutQuad(x: Double): Double =
            if (x < 0.5) 2.0 * x * x else 1.0 - (-2.0 * x + 2.0).pow(2.0) / 2.0

        private fun getPixelRgb(data: ByteArray, x: Int, y: Int): IntArray {
            val cx = x.coerceIn(0, BAR_DIM - 1)
            val cy = y.coerceIn(0, BAR_DIM - 1)
            val o = (cy * BAR_DIM + cx) * 4
            return intArrayOf(
                data[o].toInt() and 0xFF,
                data[o + 1].toInt() and 0xFF,
                data[o + 2].toInt() and 0xFF
            )
        }

        internal fun isWithinBlackDev(c: IntArray, ref: IntArray): Boolean {
            val hue = abs(c[0] - ref[0]) + abs(c[1] - ref[1]) + abs(c[2] - ref[2])
            val br = abs((c[0] + c[1] + c[2]) - (ref[0] + ref[1] + ref[2]))
            return hue <= 22 && br <= 12 && hue + br <= 28
        }

        private fun isWithinBlackDevDouble(c: DoubleArray, ref: IntArray): Boolean {
            val hue = abs(c[0] - ref[0]) + abs(c[1] - ref[1]) + abs(c[2] - ref[2])
            val br = abs((c[0] + c[1] + c[2]) - (ref[0] + ref[1] + ref[2]))
            return hue <= 22.0 && br <= 12.0 && hue + br <= 28.0
        }

        private data class BorderResult(
            val color: IntArray,
            val minSideUniformity: Double
        )

        private fun getStrictBorderColor(data: ByteArray, axis: Axis): BorderResult {
            val startPts = mutableListOf<IntArray>()
            val endPts = mutableListOf<IntArray>()
            for (d in intArrayOf(1, 2)) {
                var u = 16
                while (u <= BAR_DIM - 16) {
                    startPts.add(if (axis == Axis.H) getPixelRgb(data, u, d) else getPixelRgb(data, d, u))
                    u += 8
                }
            }
            for (d in intArrayOf(BAR_DIM - 3, BAR_DIM - 2)) {
                var u = 16
                while (u <= BAR_DIM - 16) {
                    endPts.add(if (axis == Axis.H) getPixelRgb(data, u, d) else getPixelRgb(data, d, u))
                    u += 8
                }
            }
            val pts = startPts + endPts
            if (pts.isEmpty()) return BorderResult(intArrayOf(255, 255, 255), 0.0)

            var active = pts
            val targetLen = max(12, floor(pts.size * 0.25).toInt())
            var iter = 0
            while (iter < 4 && active.size > targetLen) {
                var sr = 0.0
                var sg = 0.0
                var sb = 0.0
                for (p in active) {
                    sr += p[0]
                    sg += p[1]
                    sb += p[2]
                }
                val mr = sr / active.size
                val mg = sg / active.size
                val mb = sb / active.size
                val keep = max(targetLen, floor(active.size * 0.65).toInt())
                active = active
                    .sortedBy { p -> abs(p[0] - mr) + abs(p[1] - mg) + abs(p[2] - mb) }
                    .take(keep)
                iter++
            }

            var sr = 0.0
            var sg = 0.0
            var sb = 0.0
            for (p in active) {
                sr += p[0]
                sg += p[1]
                sb += p[2]
            }
            val color = intArrayOf(
                (sr / active.size).roundToInt(),
                (sg / active.size).roundToInt(),
                (sb / active.size).roundToInt()
            )
            var startInliers = 0
            for (p in startPts) {
                if (isWithinBlackDev(p, color)) startInliers++
            }
            var endInliers = 0
            for (p in endPts) {
                if (isWithinBlackDev(p, color)) endInliers++
            }
            val minSideUniformity = min(
                if (startPts.isNotEmpty()) startInliers.toDouble() / startPts.size else 0.0,
                if (endPts.isNotEmpty()) endInliers.toDouble() / endPts.size else 0.0
            )
            return BorderResult(color, minSideUniformity)
        }

        private fun getStepCertainty(
            data: ByteArray,
            pointU: Int,
            pointD: Int,
            axis: Axis,
            dir: Int,
            refColor: IntArray
        ): Double {
            val uHalf = 16
            val dOuter = 3
            val dInner = 5
            var score = 0.0
            var total = 0
            var du = -uHalf
            while (du <= uHalf) {
                val u = pointU + du
                for (dd in -dOuter..dInner) {
                    val d = pointD + dd * dir
                    val c = if (axis == Axis.H) getPixelRgb(data, u, d) else getPixelRgb(data, d, u)
                    total++
                    if (dd < 0) {
                        if (isWithinBlackDev(c, refColor)) score += 1.0
                    } else {
                        val hue = abs(c[0] - refColor[0]) + abs(c[1] - refColor[1]) + abs(c[2] - refColor[2])
                        val br = abs((c[0] + c[1] + c[2]) - (refColor[0] + refColor[1] + refColor[2]))
                        val devScore = ((hue + br) / 930.0 / 0.05).coerceIn(0.0, 0.75)
                        score += 0.25 + devScore
                    }
                }
                du += 2
            }
            if (total == 0) return 0.0
            val half = total / 2.0
            val raw = ((score - half) / half).coerceIn(0.0, 1.0)
            return easeInOutQuad(raw)
        }

        internal fun detectStrictAxisBar(data: ByteArray, axis: Axis): Double? {
            val (border, minSideUniformity) = getStrictBorderColor(data, axis)
            val sum = border[0] + border[1] + border[2]
            val maxDiff = max(
                abs(border[0] - border[1]),
                max(abs(border[1] - border[2]), abs(border[2] - border[0]))
            )
            if (sum > 165 || maxDiff > 14) return 0.0
            if (sum > 24 && minSideUniformity < 0.75) return 0.0

            val maxD = floor(BAR_DIM * BAR_MAX_PCT / 100.0).toInt()

            fun scanEdge(dir: Int): List<Int> {
                val valid = mutableListOf<Int>()
                for (u in SCAN_U) {
                    var foundD = -1
                    for (step in 2 until maxD) {
                        val d = if (dir == 1) step else BAR_DIM - 1 - step
                        var ar = 0.0
                        var ag = 0.0
                        var ab = 0.0
                        for (k in -2..2) {
                            val p = if (axis == Axis.H) {
                                getPixelRgb(data, u + k * 2, d)
                            } else {
                                getPixelRgb(data, d, u + k * 2)
                            }
                            ar += p[0]
                            ag += p[1]
                            ab += p[2]
                        }
                        val avg = doubleArrayOf(ar / 5.0, ag / 5.0, ab / 5.0)
                        if (!isWithinBlackDevDouble(avg, border)) {
                            val cert = getStepCertainty(data, u, d, axis, dir, border)
                            if (cert >= BAR_MIN_CERTAINTY) {
                                foundD = step
                                break
                            }
                        }
                    }
                    if (foundD >= 0) valid.add(foundD)
                }
                return valid
            }

            val startEdges = scanEdge(1)
            val endEdges = scanEdge(-1)
            if (startEdges.size < 3 || endEdges.size < 3) return null

            val sortedStart = startEdges.sorted()
            val sortedEnd = endEdges.sorted()
            val startMed = sortedStart[sortedStart.size / 2]
            val endMed = sortedEnd[sortedEnd.size / 2]
            val startPct = (startMed.toDouble() / BAR_DIM) * 100.0
            val endPct = (endMed.toDouble() / BAR_DIM) * 100.0

            if (abs(startPct - endPct) > 4.0) return null
            val pct = min(startPct, endPct)
            if (pct >= BAR_MAX_PCT - 1.0) return null
            if (pct < BAR_MIN_PCT) return 0.0
            return (pct * 10.0).roundToInt() / 10.0
        }

        internal fun pickModeCluster(hist: List<Double>, minVotesRatio: Double): Double {
            if (hist.isEmpty()) return 0.0
            var bestVal = 0.0
            var bestCount = 0
            for (v in hist) {
                var count = 0
                var sum = 0.0
                for (o in hist) {
                    if (abs(o - v) <= 0.7) {
                        count++
                        sum += o
                    }
                }
                if (count > bestCount || (count == bestCount && v < bestVal)) {
                    bestCount = count
                    bestVal = sum / count
                }
            }
            val minRequired = max(2, ceil(hist.size * minVotesRatio).toInt())
            if (bestCount < minRequired) return 0.0
            return if (bestVal < BAR_MIN_PCT) 0.0 else (bestVal * 10.0).roundToInt() / 10.0
        }
    }
}
