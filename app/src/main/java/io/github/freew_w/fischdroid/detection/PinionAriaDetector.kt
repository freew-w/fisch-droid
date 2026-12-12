package io.github.freew_w.fischdroid.detection

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min

/**
 * Detector for the Pinion's Aria rod.
 *
 * The rod changes the bar's width with its Control stat, so the bar cannot be found with the
 * generic detector's fixed-width edge pairing. Instead both of its tall vertical borders are
 * counted, and the bar's extent is the range of columns that carry a border. During a missed note
 * the border and fill flash red, which is handled by the same column count.
 *
 * The rod also drops notes over the track and enters a Resonance state. Notes are only returned
 * once they are in the lead band near the track; the bird sprite lives inside the excluded gap
 * directly above the track.
 *
 * The frame is copied into an [IntArray] once per detection. `Bitmap.getPixel` is a JNI call, and
 * a full-region scan with it costs far more than the scan itself; array indexing keeps the
 * detector within a frame budget.
 */
class PinionAriaDetector : MinigameAnalyzer {
    private companion object {
        const val BAR_SCAN_MARGIN = 5
        const val BAR_TOP_INSET = 3
        const val BAR_BOTTOM_INSET = 6
        const val NOTE_BAND_TOP_FRACTION = 0.70f
        const val NOTE_BAND_BOTTOM_FRACTION = 0.075f
        const val NOTE_BAND_BOTTOM_FRACTION_RESONANCE = 0.16f
        const val NOTE_MAX_GROUPS = 4
        const val RESONANCE_X_START_FRACTION = 0.10f
        const val RESONANCE_X_END_FRACTION = 0.90f
        const val RESONANCE_Y_START_FRACTION = 0.86f
        const val RESONANCE_Y_END_FRACTION = 0.97f
        const val RESONANCE_SAMPLE_STEP = 12
        const val MAX_MISSED_FRAMES = 3
    }

    private var lastFish: Fish? = null
    private var lastBar: Bar? = null
    private var fishMisses = 0
    private var barMisses = 0
    private var pixels = IntArray(0)

    override fun detect(bitmap: Bitmap, spec: DetectionSpec): MinigameObservation {
        val track = spec.track
        if (track.width <= 0 || track.height <= 0) {
            return MinigameObservation()
        }

        val width = bitmap.width
        val height = bitmap.height
        val required = width * height
        if (pixels.size < required) pixels = IntArray(required)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)

        val fish = findFish(pixels, width, height, track)
        val bar = findBar(pixels, width, height, track)
        val resonance = isResonance(pixels, width, height, track)
        val notes = findNotes(pixels, width, height, track, resonance)

        return MinigameObservation(
            fish = fish,
            bar = bar,
            notes = notes,
            resonance = resonance,
        )
    }

    private fun findFish(pixels: IntArray, width: Int, height: Int, track: TrackGeometry): Fish? {
        // The marker's top is saturated cyan. This is the cheapest, most precise cue, but it can
        // disappear when screen scaling or the calibrated track starts a few pixels below the
        // marker's top. Fall back to the marker's full-height cyan-to-purple gradient.
        val fish = findCyanFish(pixels, width, height, track)
            ?: findGradientFish(pixels, width, height, track)
        if (fish == null) return fallbackFish()

        fishMisses = 0
        lastFish = fish
        return fish
    }

    private fun findCyanFish(
        pixels: IntArray,
        width: Int,
        height: Int,
        track: TrackGeometry,
    ): Fish? {
        val x1 = max(0, track.x)
        val x2 = min(width - 1, track.x + track.width - 1)
        val y1 = max(0, track.y)
        val y2 = min(height - 1, track.y + track.height - 1)
        if (x1 > x2 || y1 > y2) return null

        val counts = IntArray(x2 - x1 + 1)
        for (x in x1..x2) {
            var count = 0
            for (y in y1..y2) {
                if (isFishPixel(pixels[y * width + x])) count++
            }
            counts[x - x1] = count
        }

        // Only the top of the marker is saturated cyan; its lower half fades to purple. A low
        // threshold still rejects the track and the bar border, which the strict mask excludes.
        val threshold = max(2, (y2 - y1 + 1) / 8)
        val maxRunWidth = max(8, track.width / 20)
        var bestStart = -1
        var bestEnd = -1
        var bestScore = 0
        var runStart = -1
        var runScore = 0

        for (i in 0..counts.size) {
            val inRun = i < counts.size && counts[i] >= threshold
            if (inRun) {
                if (runStart < 0) runStart = i
                runScore += counts[i]
            } else if (runStart >= 0) {
                if (runScore > bestScore) {
                    bestScore = runScore
                    bestStart = runStart
                    bestEnd = i - 1
                }
                runStart = -1
                runScore = 0
            }
        }

        // The marker is a thin column. A wide run is the bar's cyan fill or a note glyph, so let
        // the gradient fallback handle that frame instead of reporting the bar as the fish.
        if (bestStart < 0 || bestEnd - bestStart + 1 > maxRunWidth) return null
        return Fish(x1 + (bestStart + bestEnd) / 2)
    }

    /**
     * Finds the marker by its colour gradient: saturated cyan at the top, pale purple at the
     * bottom. The track is lavender and the bar fill is vertically almost constant, so the
     * gradient is what separates the marker from both. The bar's cyan border is narrow and has a
     * much weaker gradient; notes are flat periwinkle. Only a continuous vertical run is scored,
     * so a note above the marker cannot stretch the gradient.
     */
    private fun findGradientFish(
        pixels: IntArray,
        width: Int,
        height: Int,
        track: TrackGeometry,
    ): Fish? {
        val x1 = max(0, track.x)
        val x2 = min(width - 1, track.x + track.width - 1)
        val y1 = max(0, track.y - max(2, track.height / 8))
        val y2 = min(height - 1, track.y + track.height - 1)
        val rows = y2 - y1 + 1
        if (x1 > x2 || rows < 4) return null

        val minRun = max(4, rows / 10)
        val runGreens = IntArray(rows)
        var bestX = -1
        var bestScore = 0f

        for (x in x1..x2) {
            var runLength = 0
            for (y in y1..y2) {
                val color = pixels[y * width + x]
                val g = (color ushr 8) and 0xFF
                if (!isHighBluePixel(color)) {
                    val score = scoreRun(runGreens, runLength, minRun)
                    if (score > bestScore) {
                        bestScore = score
                        bestX = x
                    }
                    runLength = 0
                    continue
                }
                runGreens[runLength++] = g
            }
            val score = scoreRun(runGreens, runLength, minRun)
            if (score > bestScore) {
                bestScore = score
                bestX = x
            }
        }

        return if (bestX >= 0 && bestScore >= 500f) Fish(bestX) else null
    }

    /** Scores a vertical high-blue run by its cyan-to-purple gradient. */
    private fun scoreRun(greens: IntArray, length: Int, minRun: Int): Float {
        if (length < minRun) return 0f
        val samples = min(3, length)
        var top = 0
        var bottom = 0
        for (i in 0 until samples) {
            top += greens[i]
            bottom += greens[length - 1 - i]
        }
        val gradient = (top - bottom).toFloat() / samples
        return if (gradient >= 22f) length * gradient else 0f
    }

    private fun fallbackFish(): Fish? {
        fishMisses++
        return if (fishMisses <= MAX_MISSED_FRAMES) lastFish else null
    }

    private fun findBar(
        pixels: IntArray,
        width: Int,
        height: Int,
        track: TrackGeometry,
    ): Bar? {
        val x1 = max(0, track.x - BAR_SCAN_MARGIN)
        val x2 = min(width - 1, track.x + track.width + BAR_SCAN_MARGIN)
        val y1 = max(0, track.y + BAR_TOP_INSET)
        val y2 = min(height - 1, track.y + track.height - BAR_BOTTOM_INSET)
        if (x1 > x2 || y1 > y2) return fallbackBar()

        val counts = IntArray(x2 - x1 + 1)
        for (x in x1..x2) {
            var count = 0
            for (y in y1..y2) {
                val color = pixels[y * width + x]
                if (isBarBorderPixel(color) || isRedBarPixel(color)) count++
            }
            counts[x - x1] = count
        }

        // A bar border spans the whole sampled height; a note glyph only clips the track, so a
        // two-thirds threshold keeps notes from extending the bar's bounds.
        val threshold = max(4, (y2 - y1 + 1) * 2 / 3)
        var minX = -1
        var maxX = -1
        for (i in counts.indices) {
            if (counts[i] >= threshold) {
                if (minX < 0) minX = i
                maxX = i
            }
        }

        if (minX < 0 || maxX < minX) return fallbackBar()

        barMisses = 0
        val bar = Bar(x1 + minX, x1 + maxX)
        lastBar = bar
        return bar
    }

    private fun fallbackBar(): Bar? {
        barMisses++
        return if (barMisses <= MAX_MISSED_FRAMES) lastBar else null
    }

    private fun findNotes(
        pixels: IntArray,
        frameWidth: Int,
        frameHeight: Int,
        track: TrackGeometry,
        resonance: Boolean,
    ): List<Note> {
        val x1 = max(0, track.x)
        val x2 = min(frameWidth - 1, track.x + track.width - 1)
        // Notes are only actionable once they are in the lead band above the track; scanning the
        // whole screen makes the macro chase notes before it should and abandon the fish. In
        // Resonance the fish follows the bar, so progress is no longer a reason to wait: scan
        // from the top and take every note as soon as it appears.
        val y1 = if (resonance) {
            0
        } else {
            max(0, track.y - (frameHeight * NOTE_BAND_TOP_FRACTION).toInt())
        }
        // The bird and its decorative notes sit just above the track. In Resonance those notes are
        // static and never fall, so the band ends higher and excludes them; outside Resonance the
        // lower edge is kept close to the track for maximum lead time.
        val bottomFraction = if (resonance) {
            NOTE_BAND_BOTTOM_FRACTION_RESONANCE
        } else {
            NOTE_BAND_BOTTOM_FRACTION
        }
        val rawY2 = track.y - (frameHeight * bottomFraction).toInt()
        val y2 = min(frameHeight - 1, rawY2)
        if (x1 > x2 || y1 > y2) return emptyList()

        val step = max(1, frameHeight / 540)
        // Work in sampled columns, so convert the pixel gap and glyph width limits through `step`.
        val gap = max(2, (frameWidth / 480) / step)
        val minWidth = max(8, frameWidth / 96)
        val maxWidth = max(48, frameWidth / 16)

        val count = IntArray(x2 - x1 + 1)
        val sumY = IntArray(x2 - x1 + 1)

        for (x in x1..x2 step step) {
            var columnCount = 0
            var columnSumY = 0
            for (y in y1..y2 step step) {
                if (isNotePixel(pixels[y * frameWidth + x])) {
                    columnCount++
                    columnSumY += y
                }
            }
            if (columnCount > 0) {
                count[x - x1] = columnCount
                sumY[x - x1] = columnSumY
            }
        }

        val notes = mutableListOf<Note>()
        var runStart = -1
        var runEnd = -1
        var runCount = 0
        var runSumY = 0
        var lastHit = -1

        fun flush() {
            if (runStart < 0) return
            val runWidth = (runEnd - runStart + 1) * step
            if (runWidth in minWidth..maxWidth && runCount > 0) {
                notes += Note(
                    x = x1 + (runStart + runEnd) / 2,
                    y = runSumY / runCount,
                )
            }
            runStart = -1
            runEnd = -1
            runCount = 0
            runSumY = 0
        }

        for (i in count.indices) {
            if (count[i] == 0) continue
            if (runStart >= 0 && i - lastHit > gap) flush()
            if (runStart < 0) runStart = i
            runEnd = i
            runCount += count[i]
            runSumY += sumY[i]
            lastHit = i
        }
        flush()

        return notes
            .sortedByDescending { it.y }
            .take(NOTE_MAX_GROUPS)
    }

    private fun isResonance(
        pixels: IntArray,
        frameWidth: Int,
        frameHeight: Int,
        track: TrackGeometry,
    ): Boolean {
        val x1 = max(0, (frameWidth * RESONANCE_X_START_FRACTION).toInt())
        val x2 = min(frameWidth - 1, (frameWidth * RESONANCE_X_END_FRACTION).toInt())
        val y1 = max(
            track.y + track.height + max(4, track.height / 2),
            (frameHeight * RESONANCE_Y_START_FRACTION).toInt(),
        )
        val y2 = min(frameHeight - 1, (frameHeight * RESONANCE_Y_END_FRACTION).toInt())
        if (x1 > x2 || y1 > y2) return false

        var r = 0L
        var g = 0L
        var b = 0L
        var samples = 0L
        var y = y1
        while (y <= y2) {
            var x = x1
            while (x <= x2) {
                val color = pixels[y * frameWidth + x]
                r += (color ushr 16) and 0xFF
                g += (color ushr 8) and 0xFF
                b += color and 0xFF
                samples++
                x += RESONANCE_SAMPLE_STEP
            }
            y += RESONANCE_SAMPLE_STEP
        }

        if (samples == 0L) return false
        val avgR = r / samples
        val avgG = g / samples
        val avgB = b / samples
        return avgB > 95 && avgR > 50 && avgB - avgR > 20 && avgB > avgG
    }

    private fun isFishPixel(color: Int): Boolean {
        val r = (color ushr 16) and 0xFF
        val g = (color ushr 8) and 0xFF
        val b = color and 0xFF
        return r < 170 && g - r > 55 && b - r > 75 && g > 190 && b > 230
    }

    private fun isHighBluePixel(color: Int): Boolean {
        val r = (color ushr 16) and 0xFF
        val g = (color ushr 8) and 0xFF
        val b = color and 0xFF
        return b >= 215 && g >= 140 && r <= 220
    }

    private fun isBarBorderPixel(color: Int): Boolean {
        val r = (color ushr 16) and 0xFF
        val g = (color ushr 8) and 0xFF
        val b = color and 0xFF
        return r >= 175 && g >= 205 && b >= 235
    }

    private fun isRedBarPixel(color: Int): Boolean {
        val r = (color ushr 16) and 0xFF
        val g = (color ushr 8) and 0xFF
        val b = color and 0xFF
        return r > 180 && r - g > 55 && r - b > 50
    }

    private fun isNotePixel(color: Int): Boolean {
        val r = (color ushr 16) and 0xFF
        val g = (color ushr 8) and 0xFF
        val b = color and 0xFF
        return b > 235 && g > 185 && r > 155 && b - r > 35 && b - g > 20
    }

    override fun reset() {
        lastFish = null
        lastBar = null
        fishMisses = 0
        barMisses = 0
    }
}
