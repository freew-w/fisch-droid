package io.github.freew_w.fischdroid.floating

import org.junit.Assert.assertEquals
import org.junit.Test

/** Edge behaviour of the picker magnifier: never clipped, never inverted along the way. */
class MagnifierPlacementTest {

    private fun place(
        anchorX: Int = 500,
        anchorY: Int = 500,
        popup: Int = 200,
        screenW: Int = 1000,
        screenH: Int = 1000,
        inset: Int = 8,
        gap: Int = 24,
    ) = MagnifierPlacement.place(
        anchorX = anchorX,
        anchorY = anchorY,
        popupWidth = popup,
        popupHeight = popup,
        screenWidth = screenW,
        screenHeight = screenH,
        inset = inset,
        gap = gap,
    )

    @Test
    fun `sits above a central anchor and centres on it`() {
        val spot = place()
        assertEquals(400, spot.x)
        assertEquals(500 - 24 - 200, spot.y)
    }

    @Test
    fun `flips below when the top would be clipped`() {
        val spot = place(anchorY = 100)
        assertEquals(100 + 24, spot.y)
    }

    @Test
    fun `clamps to the left and right insets`() {
        assertEquals(8, place(anchorX = 10).x)
        assertEquals(1000 - 8 - 200, place(anchorX = 995).x)
    }

    @Test
    fun `clamps a popup that is wider than the screen to the inset`() {
        val spot = place(popup = 1200)
        assertEquals(8, spot.x)
        assertEquals(8, spot.y)
    }

    @Test
    fun `keeps the popup above the anchor at the bottom edge when it still fits`() {
        val spot = place(anchorY = 999)
        assertEquals(999 - 24 - 200, spot.y)
    }

    @Test
    fun `flip below keeps the popup inside the bottom inset`() {
        // Above would be clipped, and below fits (74 + 200 <= 292), so nothing is pushed off screen.
        val spot = place(anchorY = 50, screenH = 300, popup = 200)
        assertEquals(50 + 24, spot.y)
        assertEquals(true, spot.y + 200 <= 300 - 8)
    }

    @Test
    fun `flip below is clamped when even that overflows the bottom inset`() {
        val spot = place(anchorY = 150, screenH = 300, popup = 200)
        assertEquals(300 - 8 - 200, spot.y)
    }
}
