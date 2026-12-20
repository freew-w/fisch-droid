package io.github.freew_w.fischdroid.detection

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Finds the fish marker and the control bar inside the calibrated [TrackGeometry] for the default
 * rod UI: a dark track, a bright/progress-tinted bar and a thin grey fish marker inside the track.
 *
 * The detector is stateful: the previous fish/bar positions narrow the next scan range and break
 * ties between candidate bars. Keep one instance per capture session and call [reset] whenever
 * automation stops or the game leaves the minigame.
 */
class MinigameDetector : MinigameAnalyzer {
    private companion object {
        const val WIDTH_TOLERANCE = 4
        const val FISH_COLOR_TOLERANCE = 5

        /**
         * Squared RGB distance of an edge. A CIELAB delta of 10 on the dark track corresponds to
         * roughly this squared RGB distance; importing ColorUtils.RGBToLAB made the detector spend
         * most of its time converting two pixels per adjacent pair.
         */
        const val EDGE_DISTANCE_SQ = 1323
    }

    private var lastFish: Fish? = null
    private var lastBar: Bar? = null
    private var pixels = IntArray(0)

    private fun colorIntWithinRgbRange(
        color: Int, r: Int, g: Int, b: Int, threshold: Int
    ): Boolean {
        val cr = redOf(color)
        val cg = greenOf(color)
        val cb = blueOf(color)
        return abs(cr - r) <= threshold && abs(cg - g) <= threshold && abs(cb - b) <= threshold
    }

    private fun edgeDistanceSq(a: Int, b: Int): Int {
        val dr = redOf(a) - redOf(b)
        val dg = greenOf(a) - greenOf(b)
        val db = blueOf(a) - blueOf(b)
        return dr * dr + dg * dg + db * db
    }

    private fun findPossibleBarsFromEdges(edges: List<Int>, spec: DetectionSpec): List<Bar> {
        val bars = mutableListOf<Bar>()
        for (i in 0 until edges.size - 1) {
            for (j in i + 1 until edges.size) {
                val width = edges[j] - edges[i]
                if (width in spec.barWidth - WIDTH_TOLERANCE..spec.barWidth + WIDTH_TOLERANCE) {
                    bars.add(Bar(edges[i], edges[j]))
                }
            }
        }
        return bars
    }

    private fun findFishAndBar(
        pixels: IntArray,
        roiW: Int,
        roiX1: Int,
        rowOffset: Int,
        spec: DetectionSpec,
        lastBar: Bar?,
        fishScanX1: Int,
        fishScanX2: Int,
        barScanX1: Int,
        barScanX2: Int,
    ): Pair<Fish?, Bar?> {
        var fish: Fish? = null
        val edges = ArrayList<Int>()
        // fishColor is an Android ARGB colour from Config, not a FramePixels word.
        val fishR = (spec.fishColor shr 16) and 0xFF
        val fishG = (spec.fishColor shr 8) and 0xFF
        val fishB = spec.fishColor and 0xFF

        // Fish: the run of matching pixels nearest the previous marker (or the longest run when
        // there is none); its centre is more stable than the last matching pixel.
        val previousFish = lastFish
        var runStart = -1
        var bestScore = Double.NEGATIVE_INFINITY
        for (x in fishScanX1..fishScanX2) {
            val color = pixels[rowOffset + x - roiX1]
            if (colorIntWithinRgbRange(color, fishR, fishG, fishB, FISH_COLOR_TOLERANCE)) {
                if (runStart < 0) runStart = x
                val len = x - runStart + 1
                val center = (runStart + x) / 2
                val score = if (previousFish != null) {
                    len * 2.0 - abs(center - previousFish.x)
                } else {
                    len.toDouble()
                }
                if (score > bestScore) {
                    bestScore = score
                    fish = Fish(center)
                }
            } else {
                runStart = -1
            }
        }

        for (x in barScanX1 + 1..barScanX2) {
            val colorLeft = pixels[rowOffset + x - 1 - roiX1]
            val colorRight = pixels[rowOffset + x - roiX1]
            if (edgeDistanceSq(colorLeft, colorRight) >= EDGE_DISTANCE_SQ) {
                edges.add(x)
            }
        }

        val candidates = findPossibleBarsFromEdges(edges, spec)
        if (candidates.isEmpty()) return fish to null

        var bestBar: Bar? = null
        var bestBarScore = -Double.MAX_VALUE

        for (bar in candidates) {
            // A real bar is bright across its whole span; a spurious pair (fish-marker edge to
            // bar-end arrow, both one bar-width apart) crosses dark track and lowers the mean.
            // The previous position only breaks near-ties.
            var score = meanLuminance(pixels, rowOffset, roiX1, bar.x1, bar.x2)
            if (lastBar != null) {
                score -= abs(bar.center - lastBar.center) * 0.05
            }

            if (score > bestBarScore) {
                bestBarScore = score
                bestBar = bar
            }
        }

        return fish to bestBar
    }

    private fun meanLuminance(
        pixels: IntArray,
        rowOffset: Int,
        roiX1: Int,
        x1: Int,
        x2: Int,
    ): Double {
        val step = max(1, (x2 - x1) / 48)
        var sum = 0L
        var count = 0
        var x = x1 + 1
        while (x < x2) {
            sum += luminance(pixels[rowOffset + x - roiX1])
            count++
            x += step
        }
        return if (count == 0) 0.0 else sum.toDouble() / count
    }

    private fun luminance(pixel: Int): Int {
        val r = redOf(pixel)
        val g = greenOf(pixel)
        val b = blueOf(pixel)
        return (r * 299 + g * 587 + b * 114) / 1000
    }

    private fun takeMedian(list: List<Int>): Int? = if (list.isNotEmpty()) {
        list.sorted()
            .let { if (it.size % 2 == 0) (it[it.size / 2] + it[(it.size - 1) / 2]) / 2 else it[it.size / 2] }
    } else {
        null
    }

    /*
    How it works:
    Finding the fish and bar of one scan row:
        Find all edges and scan for fish with color concurrently
        Find all possible bars from edges
        Score all possible bars based on their distance from last bar and brightness to find the best bar

    Find the fish and bar for five scan rows
    For the fish and bar center:
        Filter out the nulls
        Sort them
        Take the median
        Validate them (valid when their x coordinate is within the track)
    Narrow the next scan around the previous fish and bar positions
    Return the fish and the measured bar extent
     */
    override fun detect(frame: FramePixels, spec: DetectionSpec): MinigameObservation {
        val width = frame.width
        val height = frame.height
        val track = spec.track
        if (track.width <= 0 || track.height <= 0 || width <= 0 || height <= 0) {
            return MinigameObservation()
        }

        // Scan the whole calibrated track every frame. The old scan window around the previous
        // bar/fish saved very little work (a few thousand pixels) but lost the bar edge whenever
        // it moved near the window boundary or a frame was dropped.
        val fishScanX1 = spec.x1Iter
        val fishScanX2 = spec.x2Iter
        val barScanX1 = spec.x1Iter
        val barScanX2 = spec.x2Iter

        val scanYs = spec.scanYs.filter { it in 0 until height }
        if (scanYs.isEmpty()) return MinigameObservation()

        val roiX1 = max(0, fishScanX1)
        val roiX2 = min(width - 1, max(fishScanX2, barScanX2))
        if (roiX1 > roiX2) return MinigameObservation()
        val roiY1 = scanYs.min()
        val roiY2 = scanYs.max()
        val roiW = roiX2 - roiX1 + 1
        val roiH = roiY2 - roiY1 + 1

        val required = roiW * roiH
        if (pixels.size < required) pixels = IntArray(required)
        frame.copyRegion(roiX1, roiY1, roiW, roiH, pixels)

        val fishAndBars = ArrayList<Pair<Fish?, Bar?>>(scanYs.size)
        val fx1 = max(fishScanX1, roiX1)
        val fx2 = min(fishScanX2, roiX2)
        val bx1 = max(barScanX1, roiX1)
        val bx2 = min(barScanX2, roiX2)
        for (scanY in scanYs) {
            fishAndBars += findFishAndBar(
                pixels,
                roiW,
                roiX1,
                (scanY - roiY1) * roiW,
                spec,
                lastBar,
                fx1,
                fx2,
                bx1,
                bx2,
            )
        }

        val fish = takeMedian(fishAndBars.mapNotNull { it.first }.map { it.x })?.let { Fish(it) }
        lastFish = fish

        val bars = fishAndBars.mapNotNull { it.second }
        val bar = if (bars.isEmpty()) {
            null
        } else {
            Bar(
                takeMedian(bars.map { it.x1 })!!,
                takeMedian(bars.map { it.x2 })!!,
            )
        }
        lastBar = bar

        return MinigameObservation(fish = fish, bar = bar)
    }

    override fun reset() {
        lastFish = null
        lastBar = null
    }
}
