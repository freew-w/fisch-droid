package io.github.freew_w.fischdroid.detection

import java.nio.ByteBuffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FramePixelsTest {
    private fun rgbaBuffer(rows: List<List<IntArray>>, rowStrideBytes: Int): ByteBuffer {
        val height = rows.size
        val buffer = ByteBuffer.allocate(rowStrideBytes * height)
        for ((y, row) in rows.withIndex()) {
            for ((x, rgb) in row.withIndex()) {
                val offset = y * rowStrideBytes + x * 4
                buffer.put(offset, rgb[0].toByte())
                buffer.put(offset + 1, rgb[1].toByte())
                buffer.put(offset + 2, rgb[2].toByte())
                buffer.put(offset + 3, 0xFF.toByte())
            }
        }
        return buffer
    }

    @Test
    fun readsPackedPlaneIntoRgbaWords() {
        val frame = FramePixels.allocate(2, 1, FramePixels.strideFor(2, 8, 4))
        val buffer = rgbaBuffer(listOf(listOf(intArrayOf(10, 20, 30), intArrayOf(200, 100, 50))), 8)

        assertTrue(frame.readPlane(buffer, rowStride = 8, pixelStride = 4))
        assertEquals(10, redOf(frame.pixels[0]))
        assertEquals(20, greenOf(frame.pixels[0]))
        assertEquals(30, blueOf(frame.pixels[0]))
        assertEquals(200, redOf(frame.pixels[1]))
        assertEquals(100, greenOf(frame.pixels[1]))
        assertEquals(50, blueOf(frame.pixels[1]))
    }

    @Test
    fun keepsRowStridePaddingOutOfTheVisibleWidth() {
        // Two visible pixels per row but a 12-byte row stride (3 ints per row).
        val frame = FramePixels.allocate(2, 2, FramePixels.strideFor(2, 12, 4))
        val buffer = rgbaBuffer(
            listOf(
                listOf(intArrayOf(1, 2, 3), intArrayOf(4, 5, 6)),
                listOf(intArrayOf(7, 8, 9), intArrayOf(10, 11, 12)),
            ),
            rowStrideBytes = 12,
        )

        assertTrue(frame.readPlane(buffer, rowStride = 12, pixelStride = 4))
        assertEquals(3, frame.stride)
        assertEquals(1, redOf(frame.pixels[0]))
        assertEquals(4, redOf(frame.pixels[1]))
        assertEquals(7, redOf(frame.pixels[3]))
        assertEquals(10, redOf(frame.pixels[4]))
    }

    @Test
    fun copiesRectanglesOutOfPaddedRows() {
        val frame = FramePixels.allocate(2, 2, 3)
        val buffer = rgbaBuffer(
            listOf(
                listOf(intArrayOf(1, 2, 3), intArrayOf(4, 5, 6)),
                listOf(intArrayOf(7, 8, 9), intArrayOf(10, 11, 12)),
            ),
            rowStrideBytes = 12,
        )
        frame.readPlane(buffer, rowStride = 12, pixelStride = 4)
        val out = IntArray(2)

        frame.copyRegion(x = 1, y = 0, w = 1, h = 2, out = out)

        assertArrayEquals(intArrayOf(frame.pixels[1], frame.pixels[4]), out)
    }

    @Test
    fun fallsBackToByteWiseCopyForOtherPlaneGeometries() {
        val frame = FramePixels.allocate(2, 1, FramePixels.strideFor(2, 6, 3))
        // pixelStride 3: R, G, B packed; 6 bytes per row.
        val buffer = ByteBuffer.allocate(6)
        buffer.put(0, 11.toByte())
        buffer.put(1, 22.toByte())
        buffer.put(2, 33.toByte())
        buffer.put(3, 44.toByte())
        buffer.put(4, 55.toByte())
        buffer.put(5, 66.toByte())

        assertTrue(frame.readPlane(buffer, rowStride = 6, pixelStride = 3))
        assertEquals(2, frame.stride)
        assertEquals(11, redOf(frame.pixels[0]))
        assertEquals(22, greenOf(frame.pixels[0]))
        assertEquals(33, blueOf(frame.pixels[0]))
        assertEquals(44, redOf(frame.pixels[1]))
        assertEquals(55, greenOf(frame.pixels[1]))
        assertEquals(66, blueOf(frame.pixels[1]))
    }
}
