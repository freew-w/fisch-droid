package io.github.freew_w.fischdroid.detection

import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RuinousOathDetectorTest {
    private companion object {
        const val WIDTH = 400
        const val HEIGHT = 80
        const val BAND_TOP = 40
        const val BAND_BOTTOM = 59

        /** Converts an Android ARGB colour into the packed FramePixels word 0xAABBGGRR. */
        fun word(argb: Int): Int =
            (argb and 0xFF000000.toInt()) or
                ((argb and 0xFF) shl 16) or
                (argb and 0xFF00) or
                ((argb ushr 16) and 0xFF)

        val BACKGROUND = word(0xFFF2F2F2.toInt())
        val TRACK = word(0xFF141414.toInt())
        val DARK_BLUE_ARENA = word(0xFF2B3C6A.toInt())
        val NEUTRAL_TRACK = word(0xFF303234.toInt())
        val DARK_RED_BAR = word(0xFF4C2C30.toInt())
        val WHITE_BAR = word(0xFFF1F1F1.toInt())
        val TINTED_BAR = word(0xFFD2E1EB.toInt())
        val RED_BAR = word(0xFFEC142C.toInt())
        val MARKER = word(0xFF464B5B.toInt())
        val SLASH = word(0xFFB41E1E.toInt())
        val FISH_ICON = word(0xFFA8B0BA.toInt())

        /** The marker colour the generic detector tracks; also the app's default fish colour. */
        val FISH_COLOR = (67 shl 16) or (75 shl 8) or 91
    }

    private fun spec(width: Int = WIDTH, height: Int = HEIGHT) =
        DetectionSpec(TrackGeometry(0, 0, width, height, 0f), FISH_COLOR)

    private fun frame(
        barX1: Int? = null,
        barX2: Int? = null,
        barColor: Int = WHITE_BAR,
        markerX: Int? = null,
        markerWidth: Int = 6,
        slashX: Int? = null,
        slashWidth: Int = 4,
        slashColor: Int = SLASH,
        icon: Boolean = false,
        band: Boolean = true,
        background: Int = BACKGROUND,
        track: Int = TRACK,
    ): IntArray {
        val pixels = IntArray(WIDTH * HEIGHT) { background }
        if (band) {
            for (y in BAND_TOP..BAND_BOTTOM) {
                for (x in 0 until WIDTH) pixels[y * WIDTH + x] = track
            }
            if (barX1 != null && barX2 != null) {
                for (y in BAND_TOP..BAND_BOTTOM) {
                    for (x in barX1..barX2) pixels[y * WIDTH + x] = barColor
                }
            }
            if (markerX != null) {
                for (y in BAND_TOP..BAND_BOTTOM) {
                    for (x in markerX until markerX + markerWidth) {
                        pixels[y * WIDTH + x] = MARKER
                    }
                }
            }
            if (slashX != null) {
                for (y in BAND_TOP..BAND_BOTTOM) {
                    for (x in slashX until slashX + slashWidth) {
                        pixels[y * WIDTH + x] = slashColor
                    }
                }
            }
        }
        if (icon) {
            for (y in 10..25) {
                for (x in 150..190) pixels[y * WIDTH + x] = FISH_ICON
            }
        }
        return pixels
    }

    private fun loadFixture(name: String): IntArray {
        val stream = checkNotNull(javaClass.getResourceAsStream("/$name")) {
            "fixture $name is missing"
        }
        val image: BufferedImage = checkNotNull(ImageIO.read(stream)) { "cannot decode $name" }
        val pixels = IntArray(image.width * image.height)
        image.getRGB(0, 0, image.width, image.height, pixels, 0, image.width)
        for (i in pixels.indices) pixels[i] = word(pixels[i])
        return pixels
    }

    private fun detect(pixels: IntArray) =
        RuinousOathDetector().detectPixels(pixels, WIDTH, HEIGHT, spec())

    @Test
    fun findsNormalWhiteBarAndMarker() {
        val observation = detect(frame(barX1 = 140, barX2 = 260, markerX = 200))

        val bar = checkNotNull(observation.bar)
        assertTrue("bar left ${bar.x1}", abs(bar.x1 - 140) <= 2)
        assertTrue("bar right ${bar.x2}", abs(bar.x2 - 260) <= 2)
        assertEquals(200f, checkNotNull(observation.fish).x.toFloat(), 2f)
    }

    @Test
    fun findsTintedBarWithAlpha() {
        val observation = detect(
            frame(barX1 = 140, barX2 = 260, barColor = TINTED_BAR, markerX = 200),
        )

        val bar = checkNotNull(observation.bar)
        assertTrue("bar left ${bar.x1}", abs(bar.x1 - 140) <= 2)
        assertTrue("bar right ${bar.x2}", abs(bar.x2 - 260) <= 2)
    }

    @Test
    fun findsNarrowPerfectCatchRedBar() {
        val observation = detect(
            frame(barX1 = 170, barX2 = 230, barColor = RED_BAR, markerX = 200),
        )

        val bar = checkNotNull(observation.bar)
        assertTrue("bar left ${bar.x1}", abs(bar.x1 - 170) <= 2)
        assertTrue("bar right ${bar.x2}", abs(bar.x2 - 230) <= 2)
    }

    @Test
    fun findsDarkWarmBarInDarkBlueArena() {
        // The new arena is dark blue and the low-progress bar is a dark warm brown, so neither a
        // plain brightness threshold nor a plain red threshold finds either one.
        val observation = detect(
            frame(
                barX1 = 140,
                barX2 = 260,
                barColor = DARK_RED_BAR,
                markerX = 200,
                background = DARK_BLUE_ARENA,
                track = NEUTRAL_TRACK,
            ),
        )

        val bar = checkNotNull(observation.bar)
        assertTrue("bar left ${bar.x1}", abs(bar.x1 - 140) <= 2)
        assertTrue("bar right ${bar.x2}", abs(bar.x2 - 260) <= 2)
        assertNotNull(observation.fish)
    }

    @Test
    fun darkBlueArenaDoesNotCreateABar() {
        val observation = detect(
            frame(markerX = 200, background = DARK_BLUE_ARENA, track = NEUTRAL_TRACK),
        )

        assertNull(observation.bar)
    }

    @Test
    fun brightBackgroundDoesNotCreateABar() {
        val observation = detect(frame(markerX = null))

        assertNull(observation.bar)
    }

    @Test
    fun thinSlashIsNotABar() {
        val observation = detect(frame(slashX = 200, slashWidth = 4))

        assertNull(observation.bar)
    }

    @Test
    fun findsMarkerWhenASlashCoversPartOfIt() {
        val observation = detect(
            frame(markerX = 200, markerWidth = 6, slashX = 200, slashWidth = 3),
        )

        val fish = checkNotNull(observation.fish)
        assertTrue("marker moved too far: ${fish.x}", abs(fish.x - 203) <= 4)
    }

    @Test
    fun lightBlueFishIconIsNotTheMarker() {
        val observation = detect(frame(icon = true))

        assertNull(observation.fish)
    }

    @Test
    fun wideMarkerColouredRegionIsRejected() {
        val observation = detect(frame(markerX = 180, markerWidth = 40))

        assertNull(observation.fish)
    }

    @Test
    fun holdsMissingDetectionsForSixFramesThenReleases() {
        val detector = RuinousOathDetector()
        val first = detector.detectPixels(
            frame(barX1 = 140, barX2 = 260, markerX = 200),
            WIDTH,
            HEIGHT,
            spec(),
        )
        assertNotNull(first.bar)
        assertNotNull(first.fish)

        repeat(6) {
            val held = detector.detectPixels(frame(band = false), WIDTH, HEIGHT, spec())
            assertNotNull("bar released too early at frame $it", held.bar)
            assertNotNull("fish released too early at frame $it", held.fish)
        }

        val released = detector.detectPixels(frame(band = false), WIDTH, HEIGHT, spec())
        assertNull(released.bar)
        assertNull(released.fish)
    }

    @Test
    fun findsNarrowRedBarAndMarkerInReferenceFrame() {
        val pixels = loadFixture("ruinous-oath-narrow-red.png")
        val observation = RuinousOathDetector().detectPixels(
            pixels,
            840,
            75,
            spec(840, 75),
        )

        val bar = checkNotNull(observation.bar)
        assertTrue("bar left ${bar.x1}", abs(bar.x1 - 383) <= 3)
        assertTrue("bar right ${bar.x2}", abs(bar.x2 - 529) <= 3)
        // The fill body is 147 px; the pale anti-aliased border adds a few pixels symmetrically,
        // which does not move the centre the controller uses.
        assertTrue("bar width ${bar.x2 - bar.x1 + 1}", abs(bar.x2 - bar.x1 + 1 - 147) <= 6)
        assertEquals(420f, checkNotNull(observation.fish).x.toFloat(), 3f)
    }

    @Test
    fun findsNormalBarAndMarkerInReferenceFrame() {
        val pixels = loadFixture("ruinous-oath-normal.png")
        val observation = RuinousOathDetector().detectPixels(
            pixels,
            840,
            75,
            spec(840, 75),
        )

        val bar = checkNotNull(observation.bar)
        assertTrue("bar left ${bar.x1}", abs(bar.x1 - 477) <= 3)
        assertTrue("bar right ${bar.x2}", abs(bar.x2 - 770) <= 3)
        assertEquals(661f, checkNotNull(observation.fish).x.toFloat(), 3f)
    }

    @Test
    fun mergesABarCutByATwelvePixelSlash() {
        // `slash cut bar detection 1/3` in the references cut the smallest red bar with a 12-column
        // slash; the old merge compared neighbouring column indices and needed 13.
        val observation = detect(
            frame(
                barX1 = 100,
                barX2 = 260,
                barColor = RED_BAR,
                markerX = 200,
                slashX = 180,
                slashWidth = 12,
                slashColor = word(0xFF301010.toInt()),
            ),
        )

        val bar = checkNotNull(observation.bar)
        assertEquals(100, bar.x1)
        assertEquals(260, bar.x2)
    }

    @Test
    fun slashFrameKeepsTheMarkerFromThePreviousFrame() {
        val detector = RuinousOathDetector()
        val normal = detector.detectPixels(
            loadFixture("ruinous-oath-normal-white.png"),
            840,
            75,
            spec(840, 75),
        )
        val markerX = checkNotNull(normal.fish).x

        val slash = detector.detectPixels(
            loadFixture("ruinous-oath-slash.png"),
            840,
            75,
            spec(840, 75),
        )

        assertEquals(markerX, checkNotNull(slash.fish).x)
        val bar = checkNotNull(slash.bar)
        // The slash cuts the bar into two runs; they must merge back into one bar.
        assertTrue("bar width ${bar.x2 - bar.x1 + 1}", abs(bar.x2 - bar.x1 + 1 - 295) <= 5)
    }
}
