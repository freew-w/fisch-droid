package io.github.freew_w.fischdroid.detection

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the Soul Judgement quick-time event in a full-frame pixel buffer.
 *
 * The TAP panel is a wide rounded rectangle whose top and bottom borders are bright horizontal
 * lines against its dark interior. Those two lines give the panel bounds and therefore the knife
 * centre (the panel is centred over the knife) without hard-coded screen coordinates.
 *
 * The indicator is a translucent vertical strip that moves towards that centre. Its position is
 * the column that brightened most between consecutive frames inside the band below the panel.
 * The strip is tracked across frames and must be seen on two consecutive frames before it is
 * reported, which rejects one-off scene motion. The panel geometry is cached for the duration of
 * an appearance so one-pixel detection jitter cannot restart the strip tracker.
 */
internal class SoulJudgementScanner {
    private companion object {
        const val PANEL_MIN_STRENGTH = 22f
        const val PANEL_MIN_WIDTH_FRACTION = 0.20f
        const val PANEL_MAX_WIDTH_FRACTION = 0.75f
        const val PANEL_MIN_HEIGHT_FRACTION = 0.06f
        const val PANEL_MAX_HEIGHT_FRACTION = 0.25f
        const val PANEL_BORDER_RUN_THRESHOLD = 15
        const val PANEL_BORDER_GAP_FRACTION = 0.006f

        /** Indicator search band below the panel, as multiples of the panel height. */
        const val BAND_TOP_MULTIPLIER = 0.50f
        const val BAND_BOTTOM_MULTIPLIER = 2.00f

        /** Per-pixel brightening below this is compression noise. */
        const val INDICATOR_NOISE_FLOOR = 2
        const val INDICATOR_MIN_SCORE = 4f
        const val INDICATOR_PEAK_FRACTION = 0.35f
        const val INDICATOR_MAX_WIDTH_FRACTION = 0.025f
        const val INDICATOR_MAX_MISSES = 2

        /** Half-width of the success window around the knife centre. */
        const val TOLERANCE_FRACTION = 0.012f
        const val MIN_TOLERANCE_PX = 6
    }

    private class Panel(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val centerX = (left + right) / 2
        val centerY = (top + bottom) / 2
        val height = bottom - top
    }

    private var panelLum = IntArray(0)
    private var panelStrength = FloatArray(0)
    private var lineContrast = IntArray(0)

    private var eventPanel: Panel? = null
    private var previousBand = IntArray(0)
    private var currentBand = IntArray(0)
    private var hasPreviousFrame = false
    private var bandWidth = 0
    private var bandHeight = 0
    private var bandLeft = 0
    private var bandTop = 0
    private var scores = FloatArray(0)
    private var smoothed = FloatArray(0)

    private var trackedX: Int? = null
    private var previousX: Int? = null
    private var misses = 0

    fun reset() {
        eventPanel = null
        previousBand = IntArray(0)
        currentBand = IntArray(0)
        hasPreviousFrame = false
        bandWidth = 0
        bandHeight = 0
        trackedX = null
        previousX = null
        misses = 0
    }

    fun scan(pixels: IntArray, width: Int, height: Int): SoulJudgement? {
        val detected = findPanel(pixels, width, height)
        if (detected == null) {
            resetIndicator()
            eventPanel = null
            return null
        }

        val cached = eventPanel
        val panel = if (cached != null && sameLayout(cached, detected, width)) {
            cached
        } else {
            resetIndicator()
            detected.also { eventPanel = it }
        }

        val indicatorX = findIndicator(pixels, width, height, panel)
        return SoulJudgement(
            targetX = panel.centerX,
            targetY = min(height - 1, panel.bottom + (panel.height * 1.25f).toInt()),
            tapX = panel.centerX,
            tapY = panel.centerY,
            tolerancePx = max(MIN_TOLERANCE_PX, (width * TOLERANCE_FRACTION).toInt()),
            indicatorX = indicatorX,
        )
    }

    private fun sameLayout(a: Panel, b: Panel, width: Int): Boolean {
        val slack = max(4, (width * 0.015f).toInt())
        return abs(a.left - b.left) <= slack &&
            abs(a.right - b.right) <= slack &&
            abs(a.top - b.top) <= slack &&
            abs(a.bottom - b.bottom) <= slack
    }

    private fun resetIndicator() {
        previousBand = IntArray(0)
        currentBand = IntArray(0)
        hasPreviousFrame = false
        bandWidth = 0
        bandHeight = 0
        trackedX = null
        previousX = null
        misses = 0
    }

    private fun findPanel(pixels: IntArray, width: Int, height: Int): Panel? {
        val margin = 16
        if (width <= 0 || height <= 2 * margin) return null
        val xa = width * 25 / 100
        val xb = width * 75 / 100
        val cw = xb - xa
        if (cw <= 0) return null

        val lumSize = cw * height
        if (panelLum.size < lumSize) panelLum = IntArray(lumSize)
        if (panelStrength.size < height) panelStrength = FloatArray(height)

        for (y in 0 until height) {
            val row = y * width
            val out = y * cw
            for (x in 0 until cw) {
                val color = pixels[row + xa + x]
                panelLum[out + x] = ((color shr 16 and 0xFF) + (color shr 8 and 0xFF) + (color and 0xFF)) / 3
            }
        }

        for (y in 0 until height) panelStrength[y] = 0f
        for (y in margin until height - margin) {
            var total = 0f
            val currentRow = y * cw
            for (x in 0 until cw) {
                val current = panelLum[currentRow + x]
                var above = 0
                var below = 0
                for (dy in -14..-9) above += panelLum[(y + dy) * cw + x]
                for (dy in 8..13) below += panelLum[(y + dy) * cw + x]
                val contrast = min(current - above / 6, current - below / 6)
                if (contrast > 0) total += contrast
            }
            panelStrength[y] = total / cw
        }

        val peaks = ArrayList<Int>(8)
        for (y in margin until height - margin) {
            val s = panelStrength[y]
            if (s < PANEL_MIN_STRENGTH) continue
            if (s < panelStrength[y - 1] || s < panelStrength[y + 1]) continue
            if (peaks.isNotEmpty() && y - peaks.last() <= 2) {
                val lastIndex = peaks.size - 1
                if (s > panelStrength[peaks[lastIndex]]) peaks[lastIndex] = y
            } else {
                peaks.add(y)
            }
        }

        var bestTop = -1
        var bestBottom = -1
        var bestScore = -1f
        for (i in peaks.indices) {
            val top = peaks[i]
            if (top > height * 55 / 100) continue
            for (j in i + 1 until peaks.size) {
                val bottom = peaks[j]
                val panelHeight = bottom - top
                if (panelHeight < height * PANEL_MIN_HEIGHT_FRACTION) continue
                if (panelHeight > height * PANEL_MAX_HEIGHT_FRACTION) break
                val score = panelStrength[top] + panelStrength[bottom]
                if (score > bestScore) {
                    bestScore = score
                    bestTop = top
                    bestBottom = bottom
                }
            }
        }
        if (bestTop < 0) return null

        if (lineContrast.size < width) lineContrast = IntArray(width)
        val top = bestTop
        val bottom = bestBottom
        for (x in 0 until width) {
            var topLine = 0
            for (y in top - 1..top + 1) topLine += luminance(pixels, width, x, y)
            var topInside = 0
            for (y in top + 8..top + 15) topInside += luminance(pixels, width, x, y)
            var bottomLine = 0
            for (y in bottom - 1..bottom + 1) bottomLine += luminance(pixels, width, x, y)
            var bottomInside = 0
            for (y in bottom - 15..bottom - 8) bottomInside += luminance(pixels, width, x, y)
            lineContrast[x] = min(topLine / 3 - topInside / 8, bottomLine / 3 - bottomInside / 8)
        }

        val maxGap = max(3, (width * PANEL_BORDER_GAP_FRACTION).toInt())
        var runStart = -1
        var runLast = -1
        var bestLeft = -1
        var bestRight = -1
        for (x in 0 until width) {
            if (lineContrast[x] <= PANEL_BORDER_RUN_THRESHOLD) continue
            if (runStart < 0) {
                runStart = x
            } else if (x - runLast > maxGap) {
                if (runLast - runStart > bestRight - bestLeft) {
                    bestLeft = runStart
                    bestRight = runLast
                }
                runStart = x
            }
            runLast = x
        }
        if (runStart >= 0 && runLast - runStart > bestRight - bestLeft) {
            bestLeft = runStart
            bestRight = runLast
        }
        if (bestLeft < 0) return null

        val panelWidth = bestRight - bestLeft + 1
        if (panelWidth < width * PANEL_MIN_WIDTH_FRACTION) return null
        if (panelWidth > width * PANEL_MAX_WIDTH_FRACTION) return null
        return Panel(bestLeft, top, bestRight, bottom)
    }

    private fun luminance(pixels: IntArray, width: Int, x: Int, y: Int): Int {
        val color = pixels[y * width + x]
        return ((color shr 16 and 0xFF) + (color shr 8 and 0xFF) + (color and 0xFF)) / 3
    }

    private fun findIndicator(
        pixels: IntArray,
        width: Int,
        height: Int,
        panel: Panel,
    ): Int? {
        val left = panel.left.coerceIn(0, width - 1)
        val right = panel.right.coerceIn(left, width - 1)
        val top = min(
            height - 1,
            panel.bottom + (panel.height * BAND_TOP_MULTIPLIER).toInt(),
        )
        val bottom = min(
            height,
            panel.bottom + (panel.height * BAND_BOTTOM_MULTIPLIER).toInt(),
        ).coerceAtLeast(top + 1)
        val bw = right - left + 1
        val bh = bottom - top
        if (bw < 4 || bh < 4) return null

        if (bw != bandWidth || bh != bandHeight || left != bandLeft || top != bandTop) {
            resetIndicator()
            bandWidth = bw
            bandHeight = bh
            bandLeft = left
            bandTop = top
            previousBand = IntArray(bw * bh)
            currentBand = IntArray(bw * bh)
            scores = FloatArray(bw)
            smoothed = FloatArray(bw)
        }

        for (y in 0 until bh) {
            val src = (top + y) * width + left
            val dst = y * bw
            for (x in 0 until bw) {
                val color = pixels[src + x]
                currentBand[dst + x] =
                    ((color shr 16 and 0xFF) + (color shr 8 and 0xFF) + (color and 0xFF)) / 3
            }
        }

        if (!hasPreviousFrame) {
            val swap = previousBand
            previousBand = currentBand
            currentBand = swap
            hasPreviousFrame = true
            return null
        }

        for (x in 0 until bw) {
            var sum = 0
            for (y in 0 until bh) {
                val delta = currentBand[y * bw + x] - previousBand[y * bw + x]
                if (delta > INDICATOR_NOISE_FLOOR) sum += delta - INDICATOR_NOISE_FLOOR
            }
            scores[x] = sum.toFloat() / bh
        }
        // Swap now so the next frame compares against this frame's pixels.
        val swap = previousBand
        previousBand = currentBand
        currentBand = swap

        for (x in 0 until bw) {
            val a = scores[max(0, x - 1)]
            val b = scores[x]
            val c = scores[min(bw - 1, x + 1)]
            smoothed[x] = (a + b + c) / 3f
        }

        val centerX = panel.centerX
        val last = trackedX
        val pending = previousX
        val maxJump = max(24, width / 18)
        val searchRadius = if (last != null) maxJump else bw
        val searchLeft = if (last != null) max(0, last - searchRadius - left) else 0
        val searchRight = if (last != null) min(bw - 1, last + searchRadius - left) else bw - 1

        var peak = -1
        var peakScore = 0f
        for (x in searchLeft..searchRight) {
            if (smoothed[x] > peakScore) {
                peakScore = smoothed[x]
                peak = x
            }
        }
        if (peak < 0 || peakScore < INDICATOR_MIN_SCORE) {
            return loseIndicator()
        }

        val threshold = peakScore * INDICATOR_PEAK_FRACTION
        var runLeft = peak
        while (runLeft > 0 && smoothed[runLeft - 1] >= threshold) runLeft--
        var runRight = peak
        while (runRight < bw - 1 && smoothed[runRight + 1] >= threshold) runRight++
        val peakWidth = runRight - runLeft + 1
        val maxWidth = max(8, (width * INDICATOR_MAX_WIDTH_FRACTION).toInt())
        if (peakWidth > maxWidth) return loseIndicator()

        var weighted = 0f
        var weights = 0f
        for (x in runLeft..runRight) {
            weighted += x * smoothed[x]
            weights += smoothed[x]
        }
        val candidate = left + (weighted / weights).toInt()

        if (last != null) {
            if (abs(candidate - last) > maxJump) return loseIndicator()
            if (abs(candidate - centerX) > abs(last - centerX) + max(6, width / 100)) {
                return loseIndicator()
            }
            trackedX = candidate
            previousX = candidate
            misses = 0
            return candidate
        }

        if (pending != null && abs(candidate - pending) <= maxJump) {
            val towardCentre = abs(candidate - centerX) <= abs(pending - centerX) + max(6, width / 100)
            if (towardCentre) {
                trackedX = candidate
                previousX = candidate
                misses = 0
                return candidate
            }
        }
        previousX = candidate
        return null
    }

    private fun loseIndicator(): Int? {
        misses++
        val last = trackedX ?: return null
        if (misses > INDICATOR_MAX_MISSES) {
            if (misses > INDICATOR_MAX_MISSES + 3) {
                trackedX = null
                previousX = null
            }
            return null
        }
        return last
    }
}
