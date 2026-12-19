package io.github.freew_w.fischdroid.config

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PixelRegionTest {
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
}
