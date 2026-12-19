package io.github.freew_w.fischdroid.detection

import android.graphics.Bitmap
import kotlin.math.max
import kotlin.math.min

/**
 * Detector for the Black Fairy rod.
 *
 * The fish is the rod's teal fish sprite, found as the largest connected teal region in the track's
 * horizontal range. The control bar is the dark outlined rectangle on the themed rod; it is found
 * by [BlackFairyBarScanner]. Neither detection uses the overlap/fill state, which this rod keeps
 * constant.
 *
 * The same frame may also contain the Soul Judgement quick-time UI, so [SoulJudgementScanner]
 * runs every frame alongside the fish and bar. A QTE does not hide the bar.
 */
class BlackFairyDetector : MinigameAnalyzer {
    private companion object {
        const val FISH_SEARCH_SIDE_MARGIN = 0.08f
        const val FISH_MIN_AREA_DIVISOR = 2000
        const val FISH_MIN_AREA_FLOOR = 30
        const val MAX_FISH_MISSES = 6
    }

    private val barScanner = BlackFairyBarScanner()
    private val soulScanner = SoulJudgementScanner()

    private var pixels = IntArray(0)
    private var mask = BooleanArray(0)
    private var queue = IntArray(0)
    private var lastFish: Fish? = null
    private var fishMisses = 0

    override fun detect(bitmap: Bitmap, spec: DetectionSpec): MinigameObservation {
        val width = bitmap.width
        val height = bitmap.height
        val track = spec.track
        if (width <= 0 || height <= 0 || track.width <= 0 || track.height <= 0) {
            return MinigameObservation()
        }

        val required = width * height
        if (pixels.size < required) pixels = IntArray(required)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        return detectPixels(pixels, width, height, track)
    }

    override fun reset() {
        barScanner.reset()
        soulScanner.reset()
        lastFish = null
        fishMisses = 0
    }

    /**
     * Pure-JVM entry point for tests: [pixels] is a full-frame ARGB image.
     */
    internal fun detectPixels(
        pixels: IntArray,
        width: Int,
        height: Int,
        track: TrackGeometry,
    ): MinigameObservation {
        if (width <= 0 || height <= 0 || track.width <= 0 || track.height <= 0) {
            return MinigameObservation()
        }
        val fish = findFish(pixels, width, height, track)
        val bar = barScanner.find(pixels, width, height, track)
        val soulJudgement = soulScanner.scan(pixels, width, height)
        return MinigameObservation(
            fish = fish,
            bar = bar,
            soulJudgement = soulJudgement,
        )
    }

    private fun findFish(
        pixels: IntArray,
        width: Int,
        height: Int,
        track: TrackGeometry,
    ): Fish? {
        if (track.width <= 0 || track.height <= 0) return null
        val sideMargin = (width * FISH_SEARCH_SIDE_MARGIN).toInt()
        val regionX1 = max(0, track.x - sideMargin)
        val regionX2 = min(width, track.x + track.width + sideMargin)
        val regionY1 = 0
        val regionY2 = height
        val regionWidth = regionX2 - regionX1
        val regionHeight = regionY2 - regionY1
        if (regionWidth <= 0 || regionHeight <= 0) return null

        val regionSize = regionWidth * regionHeight
        if (mask.size < regionSize) mask = BooleanArray(regionSize)
        if (queue.size < regionSize) queue = IntArray(regionSize)

        for (y in 0 until regionHeight) {
            val src = (regionY1 + y) * width + regionX1
            val dst = y * regionWidth
            for (x in 0 until regionWidth) {
                val color = pixels[src + x]
                val r = color shr 16 and 0xFF
                val g = color shr 8 and 0xFF
                val b = color and 0xFF
                mask[dst + x] = r < 80 && g in 55..130 && b in 80..160 &&
                    g - r > 22 && b - g < 55
            }
        }

        var bestArea = 0
        var bestMinX = 0
        var bestMaxX = 0
        var bestMinY = 0
        var bestMaxY = 0
        for (idx in 0 until regionSize) {
            if (!mask[idx]) continue
            var head = 0
            var tail = 0
            queue[tail++] = idx
            mask[idx] = false
            var area = 0
            var minX = regionWidth
            var maxX = -1
            var minY = regionHeight
            var maxY = -1
            while (head < tail) {
                val current = queue[head++]
                val x = current % regionWidth
                val y = current / regionWidth
                area++
                if (x < minX) minX = x
                if (x > maxX) maxX = x
                if (y < minY) minY = y
                if (y > maxY) maxY = y
                if (x > 0) {
                    val left = current - 1
                    if (mask[left]) {
                        mask[left] = false
                        queue[tail++] = left
                    }
                }
                if (x + 1 < regionWidth) {
                    val right = current + 1
                    if (mask[right]) {
                        mask[right] = false
                        queue[tail++] = right
                    }
                }
                if (y > 0) {
                    val up = current - regionWidth
                    if (mask[up]) {
                        mask[up] = false
                        queue[tail++] = up
                    }
                }
                if (y + 1 < regionHeight) {
                    val down = current + regionWidth
                    if (mask[down]) {
                        mask[down] = false
                        queue[tail++] = down
                    }
                }
            }
            if (area > bestArea) {
                bestArea = area
                bestMinX = minX
                bestMaxX = maxX
                bestMinY = minY
                bestMaxY = maxY
            }
        }

        val minArea = max(FISH_MIN_AREA_FLOOR, width * height / FISH_MIN_AREA_DIVISOR)
        val minWidth = max(8, width / 50)
        val found = if (
            bestArea >= minArea &&
            bestMaxX - bestMinX + 1 >= minWidth &&
            bestMaxY - bestMinY + 1 >= max(4, width / 200)
        ) {
            val centerX = regionX1 + (bestMinX + bestMaxX) / 2
            Fish(centerX)
        } else {
            null
        }

        if (found != null) {
            lastFish = found
            fishMisses = 0
            return found
        }
        fishMisses++
        if (lastFish != null && fishMisses <= MAX_FISH_MISSES) return lastFish
        lastFish = null
        return null
    }
}
