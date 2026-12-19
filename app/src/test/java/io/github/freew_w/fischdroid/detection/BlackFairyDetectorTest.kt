package io.github.freew_w.fischdroid.detection

import javax.imageio.ImageIO
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BlackFairyDetectorTest {
    private companion object {
        const val TRACK_X = 400
        const val TRACK_Y = 300
        const val TRACK_WIDTH = 800
        const val TRACK_HEIGHT = 340
    }

    private fun track() = TrackGeometry(TRACK_X, TRACK_Y, TRACK_WIDTH, TRACK_HEIGHT, 0f)

    private fun load(name: String): Pair<IntArray, Int> {
        val stream = requireNotNull(javaClass.getResourceAsStream("/black_fairy/$name")) {
            "missing fixture $name"
        }
        val image = ImageIO.read(stream)
        val pixels = IntArray(image.width * image.height)
        image.getRGB(0, 0, image.width, image.height, pixels, 0, image.width)
        return pixels to image.width
    }

    private fun detect(detector: BlackFairyDetector, name: String): MinigameObservation {
        val (pixels, width) = load(name)
        return detector.detectPixels(pixels, width, pixels.size / width, track())
    }

    @Test
    fun normalFrameFindsFishAndBarWithoutQte() {
        val detector = BlackFairyDetector()
        val observation = detect(detector, "fish_not_on_bar.jpg")
        assertNotNull(observation.fish)
        assertNotNull(observation.bar)
        assertNull(observation.soulJudgement)
        println("normal fish=${observation.fish} bar=${observation.bar}")
    }

    @Test
    fun qteFramesFindPanelTargetAndIndicator() {
        val detector = BlackFairyDetector()
        for (name in listOf("qte_left.jpg", "qte_right.jpg", "qte_left_hit_center.jpg")) {
            detector.reset()
            val observation = detect(detector, name)
            val event = observation.soulJudgement
            assertNotNull("$name should have a Soul Judgement event", event)
            assertNotNull("$name should still find the fish", observation.fish)
            assertNotNull("$name should still find the bar", observation.bar)
            println("$name fish=${observation.fish} bar=${observation.bar} event=$event")
        }
    }

    @Test
    fun qteSequenceTracksTheIndicator() {
        val detector = BlackFairyDetector()
        val positions = mutableListOf<Int?>()
        var lastEvent: SoulJudgement? = null
        for (i in 1..15) {
            val observation = detect(detector, "qte_seq_%02d.jpg".format(i))
            val event = observation.soulJudgement
            assertNotNull("sequence frame $i should have a QTE", event)
            positions += event?.indicatorX
            lastEvent = event
        }
        val tracked = positions.filterNotNull()
        assertTrue("indicator should be tracked", tracked.isNotEmpty())
        assertTrue("indicator should move towards the centre: $tracked", tracked.last() > tracked.first())
        assertEquals(822, lastEvent?.targetX)
    }
}
