package io.github.freew_w.fischdroid.detection

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Detector for the Ruinous Oath rod.
 *
 * The rod's Perfect Catch shrinks the control bar and tints it red, so the generic detector's
 * fixed-width edge pairing loses it exactly when losing it matters most. This detector instead
 * finds the dark control-bar track band, then measures the fill columns by brightness/redness;
 * the fill's alpha and progress tint therefore do not matter.
 *
 * The fish is the thin dark marker line, not the decorative fish icon above the track. A slash
 * covers only part of its few columns, so a column count tolerates it; a bounded fallback covers a
 * frame where the slash hides it completely.
 *
 * Stateful like [MinigameDetector]: keep one instance per capture session and call [reset] when
 * automation stops or the minigame ends.
 */
class RuinousOathDetector : MinigameAnalyzer {
    private companion object {
        /**
         * Track pixels: very dark and no bluer than the neutral track. The arena behind the band
         * is also dark, but it is blue (B - R around 50-70), so the hue check keeps it out.
         */
        const val DARK_MAX_LUMINANCE = 55
        const val DARK_MAX_BLUE_OVER_RED = 40

        /** A band row needs at least this fraction of the track width to be track pixels. */
        const val BAND_WIDTH_DIVISOR = 4

        /** White/highlight fill, whatever its faint tint. */
        const val FILL_BRIGHT_LUMINANCE = 100

        /**
         * Coloured fill (Perfect Catch red, progress green/brown) stays below [FILL_BRIGHT_LUMINANCE],
         * so it is recognised by being warmer or greener than the blue track instead.
         */
        const val FILL_MIN_LUMINANCE = 40
        const val FILL_MIN_WARMTH = 8

        /** A bar column must be fill in at least half of the band's rows. */
        const val BAR_COLUMN_DIVISOR = 2

        /** Merge fill runs separated by up to this many empty columns (slash cut, centre handle). */
        const val BAR_GAP_MERGE = 12

        /** Reject thin streaks (the slash) and small track-end markers. */
        const val BAR_MIN_WIDTH_FLOOR = 12
        const val BAR_MIN_WIDTH_DIVISOR = 20

        /**
         * The dark fish marker is a thin blue-grey line. Its rendered colour shifts darker when
         * it crosses a bright bar (e.g. ~#3B3746 instead of ~#434B5B), so the colour window is
         * wider than the nominal colour and bounded by luminance/blueness to keep warm dark bar
         * fills and the dark-green track-end arrows out.
         */
        const val FISH_COLOR_TOLERANCE = 20
        const val FISH_MIN_LUMINANCE = 45
        const val FISH_MAX_LUMINANCE = 105
        const val FISH_MIN_BLUE_OVER_RED = 5
        const val FISH_COLUMN_DIVISOR = 4
        const val FISH_MIN_COLUMNS = 3
        const val FISH_GAP_MERGE = 5

        /** Reject the 1 px light track-border lines, which otherwise match the marker colour. */
        const val FISH_MIN_WIDTH = 2
        const val FISH_MAX_WIDTH = 16

        /** Hold the previous position for ~100 ms at 60 fps instead of releasing on one miss. */
        const val MAX_MISSED_FRAMES = 6
    }

    private var lastFish: Fish? = null
    private var lastBar: Bar? = null
    private var fishMisses = 0
    private var barMisses = 0
    private var pixels = IntArray(0)

    override fun detect(frame: FramePixels, spec: DetectionSpec): MinigameObservation {
        val track = spec.track
        if (track.width <= 0 || track.height <= 0) return MinigameObservation()

        // Work on the track region only; this detector never needs anything outside it.
        val x = max(0, track.x)
        val y = max(0, track.y)
        val w = min(frame.width - x, track.width)
        val h = min(frame.height - y, track.height)
        if (w <= 0 || h <= 0) return MinigameObservation()

        val required = w * h
        if (pixels.size < required) pixels = IntArray(required)
        frame.copyRegion(x, y, w, h, pixels)

        val localSpec = DetectionSpec(
            TrackGeometry(0, 0, w, h, track.rodControl),
            spec.fishColor,
        )
        val observation = detectPixels(pixels, w, h, localSpec)
        return observation.copy(
            fish = observation.fish?.let { Fish(it.x + x) },
            bar = observation.bar?.let { Bar(it.x1 + x, it.x2 + x) },
        )
    }

    /**
     * Pure-JVM entry point for tests: [pixels] is a track-local image in the [FramePixels] word
     * layout (`0xAABBGGRR`) and the returned coordinates are local to it.
     */
    internal fun detectPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        spec: DetectionSpec,
    ): MinigameObservation {
        if (width <= 0 || height <= 0) return MinigameObservation()

        val band = findTrackBand(pixels, width, height)
            ?: return MinigameObservation(fish = fallbackFish(), bar = fallbackBar())

        val bar = findBar(pixels, width, band) ?: fallbackBar()
        val fish = findFish(pixels, width, band, spec.fishColor) ?: fallbackFish()
        return MinigameObservation(fish = fish, bar = bar)
    }

    /**
     * The control bar's dark horizontal track. A row belongs to the band when enough of its width
     * is *neutral* dark pixels: the old arena is near-white above the band, while the new arena is
     * dark blue, so a plain brightness threshold would accept the whole arena.
     */
    private fun findTrackBand(pixels: IntArray, width: Int, height: Int): IntRange? {
        if (height < 3) return null

        val counts = IntArray(height)
        var maxCount = 0
        for (y in 0 until height) {
            val row = y * width
            var count = 0
            for (x in 0 until width) {
                if (isTrackPixel(pixels[row + x])) count++
            }
            counts[y] = count
            if (count > maxCount) maxCount = count
        }

        val floor = max(1, width / BAND_WIDTH_DIVISOR)
        if (maxCount < floor) return null

        // Half of the darkest row: the bar itself covers part of the track, so a full-width
        // threshold would never match, while a fixed low threshold would accept other dark rows.
        val threshold = max(floor, maxCount / 2)
        var bestStart = -1
        var bestEnd = -1
        var start = -1
        for (y in 0..height) {
            val inRun = y < height && counts[y] >= threshold
            if (inRun) {
                if (start < 0) start = y
            } else if (start >= 0) {
                if (y - 1 - start > bestEnd - bestStart) {
                    bestStart = start
                    bestEnd = y - 1
                }
                start = -1
            }
        }

        if (bestStart < 0 || bestEnd - bestStart < 2) return null
        return bestStart..bestEnd
    }

    /**
     * The bar's horizontal extent: columns whose pixels are fill for at least half the band rows.
     * Fill is measured against the dark track, so a white, tinted or semi-transparent bar all
     * work; the Perfect Catch red is also accepted directly because its brightest-channel
     * luminance can stay below the brightness threshold.
     */
    private fun findBar(pixels: IntArray, width: Int, band: IntRange): Bar? {
        val bandRows = band.last - band.first + 1
        val required = max(2, bandRows / BAR_COLUMN_DIVISOR)
        val counts = IntArray(width)
        for (y in band) {
            val row = y * width
            for (x in 0 until width) {
                if (isBarFill(pixels[row + x])) counts[x]++
            }
        }

        val minWidth = max(BAR_MIN_WIDTH_FLOOR, width / BAR_MIN_WIDTH_DIVISOR)
        val previous = lastBar
        var best: Bar? = null
        var bestScore = -Double.MAX_VALUE
        var runStart = -1
        var lastHit = -1
        var runCount = 0L

        fun flush() {
            if (runStart < 0) return
            val end = lastHit
            val runWidth = end - runStart + 1
            if (runWidth >= minWidth) {
                val bar = Bar(runStart, end)
                val score = if (previous != null) {
                    runCount.toDouble() - abs(bar.center - previous.center)
                } else {
                    runCount.toDouble()
                }
                if (score > bestScore) {
                    bestScore = score
                    best = bar
                }
            }
            runStart = -1
            lastHit = -1
            runCount = 0
        }

        for (x in 0 until width) {
            if (counts[x] >= required) {
                if (runStart >= 0 && x - lastHit - 1 > BAR_GAP_MERGE) flush()
                if (runStart < 0) runStart = x
                lastHit = x
                runCount += counts[x]
            }
        }
        flush()

        val result = best ?: return null
        barMisses = 0
        lastBar = result
        return result
    }

    /**
     * The thin dark fish marker. It is only a few pixels wide but spans most of the band, so a
     * slash can remove some rows without removing every column. Runs are scored by the pixel count
     * and by proximity to the previous marker, which rejects unrelated marker-coloured noise.
     */
    private fun findFish(
        pixels: IntArray,
        width: Int,
        band: IntRange,
        fishColor: Int,
    ): Fish? {
        val bandRows = band.last - band.first + 1
        val required = max(FISH_MIN_COLUMNS, bandRows / FISH_COLUMN_DIVISOR)
        val counts = IntArray(width)
        for (y in band) {
            val row = y * width
            for (x in 0 until width) {
                if (matchesFish(pixels[row + x], fishColor)) counts[x]++
            }
        }

        val previous = lastFish
        var bestStart = -1
        var bestEnd = -1
        var bestScore = -Double.MAX_VALUE
        var runStart = -1
        var lastHit = -1
        var runCount = 0L

        fun flush() {
            if (runStart < 0) return
            val end = lastHit
            val runWidth = end - runStart + 1
            if (runWidth in FISH_MIN_WIDTH..FISH_MAX_WIDTH) {
                val center = if (runCount > 0) {
                    weightedCenter(counts, runStart, end)
                } else {
                    (runStart + end) / 2
                }
                val score = if (previous != null) {
                    runCount.toDouble() - abs(center - previous.x) * 4.0
                } else {
                    runCount.toDouble()
                }
                if (score > bestScore) {
                    bestScore = score
                    bestStart = runStart
                    bestEnd = end
                }
            }
            runStart = -1
            lastHit = -1
            runCount = 0
        }

        for (x in 0 until width) {
            if (counts[x] >= required) {
                if (runStart >= 0 && x - lastHit > FISH_GAP_MERGE) flush()
                if (runStart < 0) runStart = x
                lastHit = x
                runCount += counts[x]
            }
        }
        flush()

        if (bestStart < 0) return null
        val center = weightedCenter(counts, bestStart, bestEnd)
        fishMisses = 0
        return Fish(center).also { lastFish = it }
    }

    private fun weightedCenter(counts: IntArray, start: Int, end: Int): Int {
        var sum = 0L
        var weight = 0L
        for (x in start..end) {
            sum += x.toLong() * counts[x]
            weight += counts[x]
        }
        return if (weight > 0) (sum / weight).toInt() else (start + end) / 2
    }

    private fun isTrackPixel(color: Int): Boolean {
        val r = redOf(color)
        val b = blueOf(color)
        return luminance(color) <= DARK_MAX_LUMINANCE && b - r <= DARK_MAX_BLUE_OVER_RED
    }

    /**
     * Bar fill can be white/highlight or any progress tint. The latter is darker than the bright
     * threshold, so it is accepted when it is warmer or greener than the blue track (red, brown,
     * green). A neutral mid-grey mid-progress bar is not in the references; if it appears, lower
     * [FILL_BRIGHT_LUMINANCE] only after checking the track stays below it.
     */
    private fun isBarFill(color: Int): Boolean {
        val r = redOf(color)
        val g = greenOf(color)
        val b = blueOf(color)
        val level = luminance(r, g, b)
        if (level >= FILL_BRIGHT_LUMINANCE) return true
        return level >= FILL_MIN_LUMINANCE &&
            (r - b >= FILL_MIN_WARMTH || g - b >= FILL_MIN_WARMTH)
    }

    private fun matchesFish(color: Int, fishColor: Int): Boolean {
        val r = redOf(color)
        val g = greenOf(color)
        val b = blueOf(color)
        val level = luminance(r, g, b)
        if (level < FISH_MIN_LUMINANCE || level > FISH_MAX_LUMINANCE) return false
        if (b - r < FISH_MIN_BLUE_OVER_RED) return false
        // fishColor is an Android ARGB colour from Config, not a FramePixels word.
        val fr = (fishColor shr 16) and 0xFF
        val fg = (fishColor shr 8) and 0xFF
        val fb = fishColor and 0xFF
        return abs(r - fr) <= FISH_COLOR_TOLERANCE &&
            abs(g - fg) <= FISH_COLOR_TOLERANCE &&
            abs(b - fb) <= FISH_COLOR_TOLERANCE
    }

    private fun fallbackBar(): Bar? {
        barMisses++
        return if (barMisses <= MAX_MISSED_FRAMES) lastBar else null
    }

    private fun fallbackFish(): Fish? {
        fishMisses++
        return if (fishMisses <= MAX_MISSED_FRAMES) lastFish else null
    }

    private fun luminance(color: Int): Int =
        luminance(redOf(color), greenOf(color), blueOf(color))

    private fun luminance(r: Int, g: Int, b: Int): Int =
        (r * 299 + g * 587 + b * 114) / 1000

    override fun reset() {
        lastFish = null
        lastBar = null
        fishMisses = 0
        barMisses = 0
    }
}
