package io.github.freew_w.fischdroid.detection

import kotlin.math.max
import kotlin.math.min

/**
 * Vertical layout around the calibrated track, shared by the detectors and the detection HUD.
 *
 * The stretch of screen between the bottom of the note band and the top of the fish headroom is
 * never scanned, so the HUD can draw its fish/bar/note markers there without becoming part of the
 * next captured frame's detections.
 */
object MinigameLayout {
    const val NOTE_BAND_TOP_FRACTION = 0.70f
    const val NOTE_BAND_BOTTOM_FRACTION = 0.075f
    const val NOTE_BAND_BOTTOM_FRACTION_RESONANCE = 0.16f

    /** Rows the fish fallback may scan just above the calibrated track. */
    fun fishHeadroom(trackHeight: Int): Int = max(2, trackHeight / 8)

    /** Top row (inclusive) of the note band in the given state. */
    fun noteBandTopY(trackY: Int, frameHeight: Int, resonance: Boolean): Int =
        if (resonance) 0 else max(0, trackY - (frameHeight * NOTE_BAND_TOP_FRACTION).toInt())

    /** Bottom row (inclusive) of the note band in the given state. */
    fun noteBandBottomY(trackY: Int, frameHeight: Int, resonance: Boolean): Int {
        val fraction = if (resonance) {
            NOTE_BAND_BOTTOM_FRACTION_RESONANCE
        } else {
            NOTE_BAND_BOTTOM_FRACTION
        }
        return min(frameHeight - 1, trackY - (frameHeight * fraction).toInt())
    }

    /**
     * Centre y of the HUD lane: the midpoint of the unscanned gutter above the track. [halfHeightPx]
     * is the outer half-height of the tallest marker; the result is clamped so the markers stay
     * inside the gutter when it is tall enough to hold them.
     */
    fun hudLaneY(trackY: Int, trackHeight: Int, frameHeight: Int, halfHeightPx: Float): Float {
        val bandBottom = noteBandBottomY(trackY, frameHeight, resonance = false)
        val fishTop = trackY - fishHeadroom(trackHeight)
        val midpoint = (bandBottom + fishTop) / 2f
        val minCenter = bandBottom + 1f + halfHeightPx
        val maxCenter = fishTop - 1f - halfHeightPx
        return if (minCenter <= maxCenter) midpoint.coerceIn(minCenter, maxCenter) else midpoint
    }
}
