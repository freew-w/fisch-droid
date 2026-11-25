package io.github.freew_w.fischdroid.config

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelRegionTest {
    @Test
    fun fromCornersKeepsTheSizeInclusive() {
        val region = PixelRegion.fromCorners(10, 20, 12, 24)
        assertEquals(PixelRegion(10, 20, 3, 5), region)
    }

    @Test
    fun fromCornersAcceptsTheBottomRightCornerFirst() {
        val region = PixelRegion.fromCorners(120, 240, 100, 200)
        assertEquals(PixelRegion(100, 200, 21, 41), region)
    }

    @Test
    fun containsCoversTheLastPixelOnly() {
        val region = PixelRegion(10, 20, 30, 40)
        assertTrue(region.contains(10, 20))
        assertTrue(region.contains(39, 59))
        assertFalse(region.contains(40, 59))
        assertFalse(region.contains(39, 60))
        assertFalse(region.contains(9, 20))
    }

    @Test
    fun anUnsetRegionContainsNothing() {
        assertTrue(PixelRegion(0, 0, 0, 0).isEmpty)
        assertFalse(PixelRegion(0, 0, 0, 0).contains(0, 0))
        assertFalse(PixelRegion(0, 0, 0, 0).contains(-1, -1))
    }

    @Test
    fun roundTripsThroughAnIntArray() {
        val region = PixelRegion(1, 2, 3, 4)
        assertEquals(region, region.toIntArray().let {
            PixelRegion(it[0], it[1], it[2], it[3])
        })
    }
}
