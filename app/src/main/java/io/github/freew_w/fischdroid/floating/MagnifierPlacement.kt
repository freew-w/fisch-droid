package io.github.freew_w.fischdroid.floating

/** Top-left corner of a picker popup, in screen pixels. */
data class MagnifierSpot(val x: Int, val y: Int)

/**
 * Placement rule for the picker popups (magnifier and nudge pad).
 *
 * The popup follows a finger or a region corner, so it has to stay usable at every screen edge:
 * prefer the space above the anchor, flip below when the top would be clipped, then clamp both
 * axes inside [inset]. Kept free of Android types so the rule is unit-testable on the host.
 */
object MagnifierPlacement {
    fun place(
        anchorX: Int,
        anchorY: Int,
        popupWidth: Int,
        popupHeight: Int,
        screenWidth: Int,
        screenHeight: Int,
        inset: Int = 0,
        gap: Int = 0,
    ): MagnifierSpot {
        val left = (anchorX - popupWidth / 2)
            .coerceIn(inset, maxOf(inset, screenWidth - inset - popupWidth))

        val above = anchorY - gap - popupHeight
        val below = anchorY + gap
        val top = (if (above >= inset) above else below)
            .coerceIn(inset, maxOf(inset, screenHeight - inset - popupHeight))

        return MagnifierSpot(left, top)
    }
}
