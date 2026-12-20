package io.github.freew_w.fischdroid.detection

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
 * Only the track, the note band and the resonance strip are copied out of the frame. The note
 * band is the largest region; it is scanned with a frame-size-dependent pixel step, so a 720p
 * frame is not scanned pixel-for-pixel more densely than a 1080p one.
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
    private var trackPixels = IntArray(0)

    override fun detect(frame: FramePixels, spec: DetectionSpec): MinigameObservation {
        val track = spec.track
        if (track.width <= 0 || track.height <= 0) {
            return MinigameObservation()
        }

        val width = frame.width
        val height = frame.height
        val roiX0 = max(0, track.x - BAR_SCAN_MARGIN)
        val roiX1 = min(width - 1, track.x + track.width - 1 + BAR_SCAN_MARGIN)
        val roiY0 = max(0, track.y - max(2, track.height / 8))
        val roiY1 = min(height - 1, track.y + track.height - 1)
        val roiW = roiX1 - roiX0 + 1
        val roiH = roiY1 - roiY0 + 1
        if (roiW <= 0 || roiH <= 0) {
            return MinigameObservation(fish = fallbackFish(), bar = fallbackBar())
        }

        val required = roiW * roiH
        if (trackPixels.size < required) trackPixels = IntArray(required)
        frame.copyRegion(roiX0, roiY0, roiW, roiH, trackPixels)

        val fish = findFish(trackPixels, roiX0, roiY0, roiW, roiH, track)
        val bar = findBar(trackPixels, roiX0, roiY0, roiW, roiH, track)
        val resonance = isResonance(frame, width, height, track)
        val notes = findNotes(frame, width, height, track, resonance)

        return MinigameObservation(
            fish = fish,
            bar = bar,
            notes = notes,
            resonance = resonance,
        )
    }

    private fun findFish(
        pixels: IntArray,
        roiX0: Int,
        roiY0: Int,
        roiW: Int,
        roiH: Int,
        track: TrackGeometry,
    ): Fish? {
        // The marker's top is saturated cyan. This is the cheapest, most precise cue, but it can
        // disappear when screen scaling or the calibrated track starts a few pixels below the
        // marker's top. Fall back to the marker's full-height cyan-to-purple gradient.
        val fish = findCyanFish(pixels, roiX0, roiY0, roiW, roiH, track)
            ?: findGradientFish(pixels, roiX0, roiY0, roiW, roiH, track)
        if (fish == null) return fallbackFish()

        fishMisses = 0
        lastFish = fish
        return fish
    }

    private fun findCyanFish(
        pixels: IntArray,
        roiX0: Int,
        roiY0: Int,
        roiW: Int,
        roiH: Int,
        track: TrackGeometry,
    ): Fish? {
        val x1 = max(roiX0, track.x)
        val x2 = min(roiX0 + roiW - 1, track.x + track.width - 1)
        val y1 = max(roiY0, track.y)
        val y2 = min(roiY0 + roiH - 1, track.y + track.height - 1)
        if (x1 > x2 || y1 > y2) return null

        val counts = IntArray(x2 - x1 + 1)
        for (y in y1..y2) {
            val rowBase = (y - roiY0) * roiW - roiX0
            for (x in x1..x2) {
                if (isFishPixel(pixels[rowBase + x])) counts[x - x1]++
            }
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
        roiX0: Int,
        roiY0: Int,
        roiW: Int,
        roiH: Int,
        track: TrackGeometry,
    ): Fish? {
        val x1 = max(roiX0, track.x)
        val x2 = min(roiX0 + roiW - 1, track.x + track.width - 1)
        val y1 = max(roiY0, track.y - max(2, track.height / 8))
        val y2 = min(roiY0 + roiH - 1, track.y + track.height - 1)
        val rows = y2 - y1 + 1
        if (x1 > x2 || rows < 4) return null

        val minRun = max(4, rows / 10)
        val runGreens = IntArray(rows)
        var bestX = -1
        var bestScore = 0f

        for (x in x1..x2) {
            var runLength = 0
            val localX = x - roiX0
            for (y in y1..y2) {
                val color = pixels[(y - roiY0) * roiW + localX]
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
        roiX0: Int,
        roiY0: Int,
        roiW: Int,
        roiH: Int,
        track: TrackGeometry,
    ): Bar? {
        val x1 = max(roiX0, track.x - BAR_SCAN_MARGIN)
        val x2 = min(roiX0 + roiW - 1, track.x + track.width + BAR_SCAN_MARGIN)
        val y1 = max(roiY0, track.y + BAR_TOP_INSET)
        val y2 = min(roiY0 + roiH - 1, track.y + track.height - BAR_BOTTOM_INSET)
        if (x1 > x2 || y1 > y2) return fallbackBar()

        val counts = IntArray(x2 - x1 + 1)
        for (y in y1..y2) {
            val rowBase = (y - roiY0) * roiW - roiX0
            for (x in x1..x2) {
                val color = pixels[rowBase + x]
                if (isBarBorderPixel(color) || isRedBarPixel(color)) counts[x - x1]++
            }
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

        // A bar is a wide rounded rectangle; a couple of bright fill columns passing the border
        // test (or one border hidden by the fish marker) must not be reported as a 2 px bar.
        val minWidth = max(16, track.width / 8)
        if (minX < 0 || maxX - minX + 1 < minWidth) return fallbackBar()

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
        frame: FramePixels,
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

        val bagW = x2 - x1 + 1
        val bagH = y2 - y1 + 1
        val pixels = frame.pixels
        val stride = frame.stride

        // Sample the note band instead of visiting every pixel. At this step a glyph is still
        // covered by ~12 samples in each direction on both 1080p and 720p references.
        val step = max(1, frameHeight / 270)
        // Runs are measured in pixel columns, so the gap is kept in pixels too (at least one
        // sampling step, otherwise consecutive sampled columns of one glyph split the run).
        val gap = max(step, max(2, frameWidth / 480))
        val minWidth = max(8, frameWidth / 160)
        val maxWidth = max(48, frameWidth / 16)

        val count = IntArray(bagW)
        val sumY = IntArray(bagW)

        for (y in 0 until bagH step step) {
            val rowBase = (y1 + y) * stride + x1
            val absY = y + y1
            for (x in 0 until bagW step step) {
                if (isNotePixel(pixels[rowBase + x])) {
                    count[x]++
                    sumY[x] += absY
                }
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
            val runWidth = runEnd - runStart + 1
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
        frame: FramePixels,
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

        val pixels = frame.pixels
        val stride = frame.stride
        var r = 0L
        var g = 0L
        var b = 0L
        var samples = 0L
        var y = y1
        while (y <= y2) {
            val rowBase = y * stride
            var x = x1
            while (x <= x2) {
                val color = pixels[rowBase + x]
                r += redOf(color)
                g += greenOf(color)
                b += blueOf(color)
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
        val r = redOf(color)
        val g = greenOf(color)
        val b = blueOf(color)
        return r < 170 && g - r > 55 && b - r > 75 && g > 190 && b > 230
    }

    private fun isHighBluePixel(color: Int): Boolean {
        val r = redOf(color)
        val g = greenOf(color)
        val b = blueOf(color)
        return b >= 215 && g >= 140 && r <= 220
    }

    private fun isBarBorderPixel(color: Int): Boolean {
        val r = redOf(color)
        val g = greenOf(color)
        val b = blueOf(color)
        return r >= 175 && g >= 205 && b >= 235
    }

    private fun isRedBarPixel(color: Int): Boolean {
        val r = redOf(color)
        val g = greenOf(color)
        val b = blueOf(color)
        return r > 180 && r - g > 55 && r - b > 50
    }

    private fun isNotePixel(color: Int): Boolean {
        val r = redOf(color)
        val g = greenOf(color)
        val b = blueOf(color)
        return b > 235 && g > 185 && r > 155 && b - r > 35 && b - g > 20
    }

    override fun reset() {
        lastFish = null
        lastBar = null
        fishMisses = 0
        barMisses = 0
    }
}
