package io.github.freew_w.fischdroid.detection

import android.graphics.Bitmap
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * One captured frame packed into an [IntArray] in native RGBA_8888 word order: red in the low
 * byte, then green, blue and alpha, i.e. `0xAABBGGRR`.
 *
 * Bulk-copying the `ImageReader` plane into this array is a native memcpy (~1.5 ms for a 720p
 * frame on the Redmi 13C). Per-pixel `ByteBuffer` reads or `Bitmap.getPixels` are 40-50x slower,
 * so detectors index this array directly or copy the rows they scan with [copyRegion].
 */
class FramePixels(
    val pixels: IntArray,
    val width: Int,
    val height: Int,
    val stride: Int = width,
) {
    /** Copies the `w x h` rectangle at ([x], [y]) into [out] as packed rows of length `w`. */
    fun copyRegion(x: Int, y: Int, w: Int, h: Int, out: IntArray) {
        for (row in 0 until h) {
            System.arraycopy(pixels, (y + row) * stride + x, out, row * w, w)
        }
    }

    /**
     * Copies the frame out of an RGBA_8888 `ImageReader` plane. Fast path: one bulk int copy when
     * the plane rows are 4-byte aligned and [stride] is the plane's row length. Falls back to a
     * byte-wise copy for other plane geometries.
     */
    fun readPlane(buffer: ByteBuffer, rowStride: Int, pixelStride: Int): Boolean {
        if (pixelStride == 4 && rowStride % 4 == 0 && rowStride / 4 == stride) {
            val little = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
            little.rewind()
            val count = minOf(stride * height, little.capacity() / 4)
            little.asIntBuffer().get(pixels, 0, count)
            return true
        }
        if (stride != width || pixelStride <= 0 || rowStride <= 0) return false
        val source = buffer.duplicate().order(ByteOrder.LITTLE_ENDIAN)
        var index = 0
        for (row in 0 until height) {
            var offset = row * rowStride
            for (col in 0 until width) {
                if (offset + 2 >= source.capacity()) return false
                val r = source.get(offset).toInt() and 0xFF
                val g = source.get(offset + 1).toInt() and 0xFF
                val b = source.get(offset + 2).toInt() and 0xFF
                pixels[index++] = OPAQUE or (b shl 16) or (g shl 8) or r
                offset += pixelStride
            }
        }
        return true
    }

    companion object {
        private const val OPAQUE = 0xFF000000.toInt()

        /**
         * Row stride in pixels for a plane, or [width] when the plane has an unsupported geometry
         * (the byte-wise fallback packs rows).
         */
        fun strideFor(width: Int, rowStride: Int, pixelStride: Int): Int =
            if (pixelStride == 4 && rowStride % 4 == 0 && rowStride / 4 >= width) {
                rowStride / 4
            } else {
                width
            }

        fun allocate(width: Int, height: Int, stride: Int = width): FramePixels =
            FramePixels(IntArray(stride * height), width, height, stride)

        /** Test/benchmark helper: pack a decoded [Bitmap] into the same layout as a capture plane. */
        fun fromBitmap(bitmap: Bitmap): FramePixels {
            val frame = allocate(bitmap.width, bitmap.height)
            val buffer = ByteBuffer.allocateDirect(frame.pixels.size * 4)
            bitmap.copyPixelsToBuffer(buffer)
            buffer.rewind()
            buffer.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(frame.pixels)
            return frame
        }
    }
}

/** Red channel of a [FramePixels] word (`0xAABBGGRR`). */
internal fun redOf(pixel: Int): Int = pixel and 0xFF

/** Green channel of a [FramePixels] word (`0xAABBGGRR`). */
internal fun greenOf(pixel: Int): Int = (pixel ushr 8) and 0xFF

/** Blue channel of a [FramePixels] word (`0xAABBGGRR`). */
internal fun blueOf(pixel: Int): Int = (pixel ushr 16) and 0xFF
