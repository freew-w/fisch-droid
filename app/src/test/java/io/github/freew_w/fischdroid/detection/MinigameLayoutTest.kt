package io.github.freew_w.fischdroid.detection

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MinigameLayoutTest {
    @Test
    fun laneSitsInTheUnscannedGutter() {
        val frameHeight = 1080
        val trackY = 880
        val trackHeight = 80
        val bandBottom = MinigameLayout.noteBandBottomY(trackY, frameHeight, resonance = false)
        val fishTop = trackY - MinigameLayout.fishHeadroom(trackHeight)
        val halfHeight = 12.7f

        val lane = MinigameLayout.hudLaneY(trackY, trackHeight, frameHeight, halfHeight)

        assertTrue(lane - halfHeight > bandBottom)
        assertTrue(lane + halfHeight < fishTop)
        assertEquals((bandBottom + fishTop) / 2f, lane, 0.01f)
    }

    @Test
    fun laneStaysClearAcrossCommonFramesAndDensities() {
        val cases = listOf(
            Triple(720, 320, 60),
            Triple(720, 320, 90),
            Triple(1080, 225, 60),
            Triple(1080, 480, 80),
            Triple(1440, 560, 90),
        )
        for ((frameHeight, dpi, trackHeight) in cases) {
            val trackY = frameHeight - 180
            val density = dpi / 160f
            val halfHeight = 9f * density
            val bandBottom = MinigameLayout.noteBandBottomY(trackY, frameHeight, resonance = false)
            val fishTop = trackY - MinigameLayout.fishHeadroom(trackHeight)

            val lane = MinigameLayout.hudLaneY(trackY, trackHeight, frameHeight, halfHeight)

            assertTrue(
                "lane top overlaps note band at ${frameHeight}px ${dpi}dpi",
                lane - halfHeight > bandBottom,
            )
            assertTrue(
                "lane bottom overlaps fish scan at ${frameHeight}px ${dpi}dpi",
                lane + halfHeight < fishTop,
            )
        }
    }

    @Test
    fun resonanceBandEndsHigherThanTheNormalBand() {
        val normal = MinigameLayout.noteBandBottomY(880, 1080, resonance = false)
        val resonance = MinigameLayout.noteBandBottomY(880, 1080, resonance = true)
        assertTrue(resonance < normal)
        assertEquals(880 - 81, normal)
        assertEquals(880 - 172, resonance)
    }

    @Test
    fun laneFallsBackToMidpointWhenTheGutterIsTooShort() {
        val lane = MinigameLayout.hudLaneY(
            trackY = 880,
            trackHeight = 900,
            frameHeight = 1080,
            halfHeightPx = 20f,
        )
        val bandBottom = MinigameLayout.noteBandBottomY(880, 1080, resonance = false)
        val fishTop = 880 - MinigameLayout.fishHeadroom(900)
        assertEquals((bandBottom + fishTop) / 2f, lane, 0.01f)
    }
}
