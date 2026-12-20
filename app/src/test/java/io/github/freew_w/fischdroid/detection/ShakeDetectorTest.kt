package io.github.freew_w.fischdroid.detection

import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.math.abs
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ShakeDetectorTest {
    /** Clean capture of the normal SHAKE button (references/shake button/waydroid), no focus ring. */
    @Test
    fun findsTheShakeButtonInTheWaydroidReferenceCrop() {
        val button = loadAndFind("/shake-button.png")

        assertNotNull(button)
        assertTrue("centerX ${button!!.centerX}", abs(button.centerX - 201) <= 8)
        assertTrue("centerY ${button.centerY}", abs(button.centerY - 183) <= 8)
        assertTrue("radius ${button.radius}", abs(button.radius - 64) <= 5)
    }

    @Test
    fun findsTheShakeButtonInTheRedmiReferenceCrop() {
        val button = loadAndFind("/shake-button-redmi.png")

        assertNotNull(button)
        assertTrue("centerX ${button!!.centerX}", abs(button.centerX - 209) <= 8)
        assertTrue("centerY ${button.centerY}", abs(button.centerY - 182) <= 8)
        assertTrue("radius ${button.radius}", abs(button.radius - 62) <= 5)
    }

    private fun loadAndFind(resource: String): ShakeButton? {
        val stream = checkNotNull(javaClass.getResourceAsStream(resource)) {
            "fixture $resource is missing"
        }
        val image: BufferedImage = checkNotNull(ImageIO.read(stream))
        val frame = image.toFramePixels()
        return ShakeDetector().find(frame.pixels, frame.width, frame.height)
    }

    @Test
    fun returnsNullForAPortraitFrame() {
        val pixels = IntArray(20 * 40) { 0xFF000000.toInt() }

        assertNull(ShakeDetector().find(pixels, 20, 40))
    }

    private fun BufferedImage.toFramePixels(): FramePixels {
        val argb = IntArray(width * height)
        getRGB(0, 0, width, height, argb, 0, width)
        val words = IntArray(argb.size)
        for (i in argb.indices) {
            val p = argb[i]
            words[i] = (p and 0xFF000000.toInt()) or
                ((p and 0xFF) shl 16) or
                (p and 0xFF00) or
                ((p ushr 16) and 0xFF)
        }
        return FramePixels(words, width, height)
    }
}
