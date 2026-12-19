package io.github.freew_w.fischdroid.detection

import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Finds Black Fairy's control bar: a dark, low-texture rectangle with a thin outline.
 *
 * The bar's fill stays the same whether or not it overlaps the fish, so the detector scores a
 * rectangle instead of a fill-colour state. A perimeter of strong edges around a smooth, darker
 * interior rejects the themed rod art, which has strong edges but a busy interior. The rectangle
 * size comes from the frame width because this rod's UI has a fixed aspect.
 *
 * One instance is stateful: the last bar position narrows the next scan to its row, while a short
 * miss tolerance avoids flicker.
 */
internal class BlackFairyBarScanner {
    private companion object {
        const val ROI_MARGIN = 16
        const val BAR_WIDTH_FRACTION = 0.15f
        const val BAR_HEIGHT_FRACTION = 0.125f

        const val INNER_INSET_X = 5
        const val INNER_INSET_Y = 5
        const val INNER_BOTTOM_INSET = 4
        const val SIDE_EDGE_OFFSET = 3
        const val HORIZONTAL_EDGE_OFFSET = 3
        const val OUTSIDE_GAP = 8
        const val OUTSIDE_STRIP = 5

        const val GRADIENT_PENALTY = 8f
        const val DARKNESS_BONUS = 0.8f
        const val MIN_SCORE = 35f
        const val ROW_SEARCH_SLACK = 32
        const val COLUMN_SEARCH_FRACTION = 0.5f

        /** How many base-score finalists get the more expensive outline check. */
        const val FINALIST_COUNT = 8
        const val OUTLINE_TOP_OFFSET_MIN = -3
        const val OUTLINE_TOP_OFFSET_MAX = 4
        const val OUTLINE_BOTTOM_OFFSET_MIN = -5
        const val OUTLINE_BOTTOM_OFFSET_MAX = 2
        const val OUTLINE_LEFT_OFFSET_MIN = -2
        const val OUTLINE_LEFT_OFFSET_MAX = 4
        const val OUTLINE_RIGHT_OFFSET_MIN = -5
        const val OUTLINE_RIGHT_OFFSET_MAX = 1
        const val VERTICAL_OUTLINE_WEIGHT = 2f
        const val HORIZONTAL_OUTLINE_WEIGHT = 0.5f
    }

    private var luminance = IntArray(0)
    private var lumPrefix = IntArray(0)
    private var gradPrefix = IntArray(0)
    private var horizontalPrefix = IntArray(0)
    private var verticalPrefix = IntArray(0)
    private var outlineHorizontalPrefix = IntArray(0)
    private var outlineVerticalPrefix = IntArray(0)
    private var stride = 0

    private var lastBar: Bar? = null
    private var lastTop: Int? = null

    fun reset() {
        lastBar = null
        lastTop = null
    }

    fun find(
        pixels: IntArray,
        width: Int,
        height: Int,
        track: TrackGeometry,
    ): Bar? {
        if (track.width <= 0 || track.height <= 0) return null
        val barWidth = max(12, (width * BAR_WIDTH_FRACTION).roundToInt())
        val barHeight = max(6, (barWidth * BAR_HEIGHT_FRACTION).roundToInt())

        val roiX = max(0, track.x - ROI_MARGIN)
        val roiY = max(0, track.y - ROI_MARGIN)
        val roiRight = minOf(width, track.x + track.width + ROI_MARGIN)
        val roiBottom = minOf(height, track.y + track.height + ROI_MARGIN)
        val roiWidth = roiRight - roiX
        val roiHeight = roiBottom - roiY
        if (roiWidth <= 2 * ROI_MARGIN || roiHeight <= 2 * ROI_MARGIN) return null
        if (track.width < barWidth || track.height < barHeight) return null

        buildPrefixes(pixels, width, roiX, roiY, roiWidth, roiHeight)

        val localTrackX = track.x - roiX
        val localTrackY = track.y - roiY
        val maxX = localTrackX + track.width - barWidth
        val maxY = localTrackY + track.height - barHeight

        val previous = lastBar
        val previousTop = lastTop
        val topBase = FloatArray(FINALIST_COUNT) { -Float.MAX_VALUE }
        val topX = IntArray(FINALIST_COUNT)
        val topY = IntArray(FINALIST_COUNT)

        fun offer(x: Int, y: Int) {
            val base = score(x, y, barWidth, barHeight)
            var worst = 0
            for (i in 1 until FINALIST_COUNT) {
                if (topBase[i] < topBase[worst]) worst = i
            }
            if (base > topBase[worst]) {
                topBase[worst] = base
                topX[worst] = x
                topY[worst] = y
            }
        }

        if (previous != null && previousTop != null) {
            val yCenter = previousTop - roiY
            val yStart = max(localTrackY, yCenter - ROW_SEARCH_SLACK)
            val yEnd = minOf(maxY, yCenter + ROW_SEARCH_SLACK)
            val previousX = previous.x1 - roiX
            val columnSlack = max(40, (barWidth * COLUMN_SEARCH_FRACTION).roundToInt())
            val xStart = max(localTrackX, previousX - columnSlack)
            val xEnd = minOf(maxX, previousX + columnSlack)
            for (y in yStart..yEnd) {
                for (x in xStart..xEnd) {
                    offer(x, y)
                }
            }
        } else {
            for (y in localTrackY..maxY step 2) {
                for (x in localTrackX..maxX step 2) {
                    offer(x, y)
                }
            }
        }

        var bestX = -1
        var bestY = -1
        var bestScore = -Float.MAX_VALUE
        for (i in 0 until FINALIST_COUNT) {
            if (topBase[i] == -Float.MAX_VALUE) continue
            val finalScore = topBase[i] + outlineScore(topX[i], topY[i], barWidth, barHeight)
            if (finalScore > bestScore) {
                bestScore = finalScore
                bestX = topX[i]
                bestY = topY[i]
            }
        }

        if (bestX < 0 || bestScore < MIN_SCORE) {
            return lastBar
        }

        val frameX1 = roiX + bestX
        val frameX2 = frameX1 + barWidth
        val bar = Bar(frameX1, frameX2)
        lastBar = bar
        lastTop = roiY + bestY
        return bar
    }

    private fun buildPrefixes(
        pixels: IntArray,
        width: Int,
        roiX: Int,
        roiY: Int,
        roiWidth: Int,
        roiHeight: Int,
    ) {
        val lumSize = roiWidth * roiHeight
        if (luminance.size < lumSize) luminance = IntArray(lumSize)
        for (y in 0 until roiHeight) {
            val src = (roiY + y) * width + roiX
            val dst = y * roiWidth
            for (x in 0 until roiWidth) {
                val color = pixels[src + x]
                luminance[dst + x] =
                    ((color shr 16 and 0xFF) + (color shr 8 and 0xFF) + (color and 0xFF)) / 3
            }
        }

        stride = roiWidth + 1
        val prefixSize = stride * (roiHeight + 1)
        if (lumPrefix.size < prefixSize) {
            lumPrefix = IntArray(prefixSize)
            gradPrefix = IntArray(prefixSize)
            horizontalPrefix = IntArray(prefixSize)
            verticalPrefix = IntArray(prefixSize)
            outlineHorizontalPrefix = IntArray(prefixSize)
            outlineVerticalPrefix = IntArray(prefixSize)
        }

        lumPrefix.fill(0, 0, prefixSize)
        gradPrefix.fill(0, 0, prefixSize)
        horizontalPrefix.fill(0, 0, prefixSize)
        verticalPrefix.fill(0, 0, prefixSize)
        outlineHorizontalPrefix.fill(0, 0, prefixSize)
        outlineVerticalPrefix.fill(0, 0, prefixSize)

        for (y in 0 until roiHeight) {
            val rowLum = y * roiWidth
            val rowUp = max(0, y - 1) * roiWidth
            val rowDown = minOf(roiHeight - 1, y + 1) * roiWidth
            val rowTop = max(0, y - HORIZONTAL_EDGE_OFFSET) * roiWidth
            val rowBottom = minOf(roiHeight - 1, y + HORIZONTAL_EDGE_OFFSET) * roiWidth
            val outlineTopRow = max(0, y - 4) * roiWidth
            val outlineBottomRow = minOf(roiHeight - 1, y + 4) * roiWidth
            var lumRow = 0
            var gradRow = 0
            var horizontalRow = 0
            var verticalRow = 0
            var outlineHorizontalRow = 0
            var outlineVerticalRow = 0
            val prefixRow = (y + 1) * stride
            val prefixAbove = y * stride
            for (x in 0 until roiWidth) {
                val c = luminance[rowLum + x]
                lumRow += c
                val grad = absDiff(
                    luminance[rowLum + minOf(roiWidth - 1, x + 1)],
                    luminance[rowLum + max(0, x - 1)],
                ) + absDiff(luminance[rowDown + x], luminance[rowUp + x])
                gradRow += grad
                val horizontal = absDiff(
                    luminance[rowTop + x],
                    luminance[rowBottom + x],
                )
                horizontalRow += horizontal
                val vertical = absDiff(
                    luminance[rowLum + minOf(roiWidth - 1, x + SIDE_EDGE_OFFSET)],
                    luminance[rowLum + max(0, x - SIDE_EDGE_OFFSET)],
                )
                verticalRow += vertical

                val outlineHorizontal = maxOf(
                    0,
                    minOf(
                        c - luminance[outlineTopRow + x],
                        c - luminance[outlineBottomRow + x],
                    ),
                )
                outlineHorizontalRow += outlineHorizontal
                val outlineVertical = maxOf(
                    0,
                    minOf(
                        c - luminance[rowLum + max(0, x - 4)],
                        c - luminance[rowLum + minOf(roiWidth - 1, x + 4)],
                    ),
                )
                outlineVerticalRow += outlineVertical

                val p = prefixRow + x + 1
                lumPrefix[p] = lumPrefix[prefixAbove + x + 1] + lumRow
                gradPrefix[p] = gradPrefix[prefixAbove + x + 1] + gradRow
                horizontalPrefix[p] = horizontalPrefix[prefixAbove + x + 1] + horizontalRow
                verticalPrefix[p] = verticalPrefix[prefixAbove + x + 1] + verticalRow
                outlineHorizontalPrefix[p] =
                    outlineHorizontalPrefix[prefixAbove + x + 1] + outlineHorizontalRow
                outlineVerticalPrefix[p] =
                    outlineVerticalPrefix[prefixAbove + x + 1] + outlineVerticalRow
            }
        }
    }

    private fun score(x: Int, y: Int, barWidth: Int, barHeight: Int): Float {
        val x2 = x + barWidth
        val y2 = y + barHeight
        val innerY1 = y + INNER_INSET_Y
        val innerY2 = y2 - INNER_BOTTOM_INSET
        val leftStart = x + INNER_INSET_X
        val leftEnd = x + (barWidth * 33 / 100)
        val rightStart = x + (barWidth * 67 / 100)
        val rightEnd = x2 - INNER_INSET_X
        if (leftEnd <= leftStart || rightEnd <= rightStart || innerY2 <= innerY1) return -1f

        val sideArea = (leftEnd - leftStart) * (innerY2 - innerY1) * 2
        val gradSum = sum(gradPrefix, leftStart, innerY1, leftEnd, innerY2) +
            sum(gradPrefix, rightStart, innerY1, rightEnd, innerY2)
        val lumSum = sum(lumPrefix, leftStart, innerY1, leftEnd, innerY2) +
            sum(lumPrefix, rightStart, innerY1, rightEnd, innerY2)
        val gradMean = gradSum.toFloat() / sideArea
        val insideMean = lumSum.toFloat() / sideArea

        val outsideX1 = x + INNER_INSET_X
        val outsideX2 = x2 - INNER_INSET_X
        val aboveY1 = y - OUTSIDE_GAP
        val aboveY2 = y - OUTSIDE_GAP + OUTSIDE_STRIP
        val belowY1 = y2 + OUTSIDE_GAP - OUTSIDE_STRIP
        val belowY2 = y2 + OUTSIDE_GAP
        val outsideArea = (outsideX2 - outsideX1) * OUTSIDE_STRIP * 2
        val outsideSum = sum(lumPrefix, outsideX1, aboveY1, outsideX2, aboveY2) +
            sum(lumPrefix, outsideX1, belowY1, outsideX2, belowY2)
        val outsideMean = outsideSum.toFloat() / outsideArea

        val verticalHeight = innerY2 - innerY1
        val leftEdge = sum(verticalPrefix, x, innerY1, x + 1, innerY2).toFloat() / verticalHeight
        val rightEdge = sum(verticalPrefix, x2, innerY1, x2 + 1, innerY2).toFloat() / verticalHeight
        val horizontalWidth = outsideX2 - outsideX1
        val topEdge = sum(horizontalPrefix, outsideX1, y, outsideX2, y + 1).toFloat() / horizontalWidth
        val bottomEdge =
            sum(horizontalPrefix, outsideX1, y2, outsideX2, y2 + 1).toFloat() / horizontalWidth

        val edges = minOf(leftEdge, rightEdge) + minOf(topEdge, bottomEdge)
        val darkness = max(0f, outsideMean - insideMean) * DARKNESS_BONUS
        return edges - gradMean * GRADIENT_PENALTY + darkness
    }

    /**
     * Black Fairy's bar has a thin light outline. The right/left lines are the strongest evidence:
     * the horizontal rod stripes look like top/bottom lines but have no matching vertical sides.
     * The offsets absorb the one-to-three-pixel disagreement between the candidate rectangle and
     * the anti-aliased outline.
     */
    private fun outlineScore(x: Int, y: Int, barWidth: Int, barHeight: Int): Float {
        val x2 = x + barWidth
        val y2 = y + barHeight
        val innerX1 = x + INNER_INSET_X
        val innerX2 = x2 - INNER_INSET_X
        val innerY1 = y + INNER_INSET_Y
        val innerY2 = y2 - INNER_BOTTOM_INSET
        val width = innerX2 - innerX1
        val height = innerY2 - innerY1
        if (width <= 0 || height <= 0) return 0f

        var top = 0f
        for (offset in OUTLINE_TOP_OFFSET_MIN..OUTLINE_TOP_OFFSET_MAX) {
            val row = y + offset
            val value = sum(outlineHorizontalPrefix, innerX1, row, innerX2, row + 1).toFloat() / width
            if (value > top) top = value
        }
        var bottom = 0f
        for (offset in OUTLINE_BOTTOM_OFFSET_MIN..OUTLINE_BOTTOM_OFFSET_MAX) {
            val row = y2 + offset
            val value = sum(outlineHorizontalPrefix, innerX1, row, innerX2, row + 1).toFloat() / width
            if (value > bottom) bottom = value
        }
        var left = 0f
        for (offset in OUTLINE_LEFT_OFFSET_MIN..OUTLINE_LEFT_OFFSET_MAX) {
            val column = x + offset
            val value = sum(outlineVerticalPrefix, column, innerY1, column + 1, innerY2).toFloat() / height
            if (value > left) left = value
        }
        var right = 0f
        for (offset in OUTLINE_RIGHT_OFFSET_MIN..OUTLINE_RIGHT_OFFSET_MAX) {
            val column = x2 + offset
            val value = sum(outlineVerticalPrefix, column, innerY1, column + 1, innerY2).toFloat() / height
            if (value > right) right = value
        }
        return VERTICAL_OUTLINE_WEIGHT * minOf(left, right) +
            HORIZONTAL_OUTLINE_WEIGHT * minOf(top, bottom)
    }

    private fun sum(prefix: IntArray, x1: Int, y1: Int, x2: Int, y2: Int): Int {
        if (x2 <= x1 || y2 <= y1) return 0
        val bottomRight = y2 * stride + x2
        val topRight = y1 * stride + x2
        val bottomLeft = y2 * stride + x1
        val topLeft = y1 * stride + x1
        return prefix[bottomRight] - prefix[topRight] - prefix[bottomLeft] + prefix[topLeft]
    }

    private fun absDiff(a: Int, b: Int): Int = if (a >= b) a - b else b - a
}
