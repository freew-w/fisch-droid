package io.github.freew_w.fischdroid.automation

import io.github.freew_w.fischdroid.control.BlackFairyPolicy
import io.github.freew_w.fischdroid.detection.BlackFairyDetector
import io.github.freew_w.fischdroid.detection.TrackGeometry
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlackFairySequenceTest {
    private fun frame(name: String): BufferedImage {
        val stream = requireNotNull(javaClass.getResourceAsStream("/black_fairy/$name"))
        return ImageIO.read(stream)
    }

    @Test
    fun extractedQteSequenceProducesOneTapAtTheCentre() {
        val detector = BlackFairyDetector()
        val policy = BlackFairyPolicy()
        val track = TrackGeometry(400, 300, 800, 340, 0f)
        val taps = mutableListOf<Triple<Int, Long, Int>>()
        var target = 0

        for (i in 1..15) {
            val image = frame("qte_seq_%02d.jpg".format(i))
            val pixels = IntArray(image.width * image.height)
            image.getRGB(0, 0, image.width, image.height, pixels, 0, image.width)
            val observation = detector.detectPixels(pixels, image.width, image.height, track)
            val event = observation.soulJudgement
            assertNotNull("frame $i should have a QTE", event)
            target = event!!.targetX
            val now = i * 1000L / 30
            policy.tap(observation, now)?.let { tap ->
                taps += Triple(tap.x, now, event.indicatorX ?: -1)
            }
        }

        assertEquals("one tap per appearance", 1, taps.size)
        val (tapX, _, indicatorAtTap) = taps.single()
        assertEquals(target, tapX)
        assertTrue(
            "tap should happen near the knife centre, indicator=$indicatorAtTap target=$target",
            abs(indicatorAtTap - target) <= 30,
        )
    }
}
