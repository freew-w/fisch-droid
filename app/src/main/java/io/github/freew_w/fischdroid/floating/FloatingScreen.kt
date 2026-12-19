package io.github.freew_w.fischdroid.floating

import android.content.Context
import android.graphics.Rect
import androidx.window.layout.WindowMetricsCalculator

/**
 * Display bounds for the floating windows, plus the clamps that keep them on screen.
 *
 * Overlay windows are positioned in absolute display pixels, but the accessibility service
 * outlives rotation. [refresh] re-reads the bounds so clamping follows the new orientation.
 */
class FloatingScreen(context: Context) {

    private val readBounds = {
        WindowMetricsCalculator.getOrCreate().computeMaximumWindowMetrics(context).bounds
    }

    var bounds: Rect = readBounds()
        private set

    val width: Int get() = bounds.width()
    val height: Int get() = bounds.height()

    /** Re-reads the display bounds. Returns true when the display area changed. */
    fun refresh(): Boolean {
        val next = readBounds()
        if (next == bounds) return false
        bounds = next
        return true
    }

    fun clampX(x: Int, windowWidth: Int): Int =
        x.coerceIn(0, (width - windowWidth).coerceAtLeast(0))

    fun clampY(y: Int, windowHeight: Int): Int =
        y.coerceIn(0, (height - windowHeight).coerceAtLeast(0))

    /** Shrinks [windowWidth] to fit; never below [minWidth] unless the screen itself is smaller. */
    fun fitWidth(windowWidth: Int, minWidth: Int): Int =
        windowWidth.coerceIn(minWidth.coerceAtMost(width), width)

    /** Shrinks [windowHeight] to fit; never below [minHeight] unless the screen itself is smaller. */
    fun fitHeight(windowHeight: Int, minHeight: Int): Int =
        windowHeight.coerceIn(minHeight.coerceAtMost(height), height)

    /** Fits [windowWidth] between [minWidth] and the space from [x] to the right screen edge. */
    fun fitWidthAt(x: Int, windowWidth: Int, minWidth: Int): Int =
        windowWidth.coerceIn(minWidth, (width - x).coerceAtLeast(minWidth))

    /** Fits [windowHeight] between [minHeight] and the space from [y] to the bottom screen edge. */
    fun fitHeightAt(y: Int, windowHeight: Int, minHeight: Int): Int =
        windowHeight.coerceIn(minHeight, (height - y).coerceAtLeast(minHeight))
}
