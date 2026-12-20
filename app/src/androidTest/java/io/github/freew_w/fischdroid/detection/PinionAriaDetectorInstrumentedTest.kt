package io.github.freew_w.fischdroid.detection

import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PinionAriaDetectorInstrumentedTest {
    private val width = 800
    private val height = 120

    @Test
    fun findsTheMarkerWhenItsCyanTipIsAboveTheTrackRegion() {
        // The marker starts above the calibrated track, so the strict cyan mask finds nothing and
        // the cyan-to-purple gradient fallback has to find it.
        val bitmap = frame(markerX = 400, fill = false)
        val spec = DetectionSpec(TrackGeometry(0, 50, width, 30, 0f), 0)

        val fish = PinionAriaDetector().detect(FramePixels.fromBitmap(bitmap), spec).fish

        assertNotNull(fish)
        assertEquals(400f, fish!!.x.toFloat(), 2f)
    }

    @Test
    fun doesNotMistakeTheFlatBarFillForTheFish() {
        val bitmap = frame(markerX = 600, fill = true)
        val spec = DetectionSpec(TrackGeometry(0, 50, width, 30, 0f), 0)

        val fish = PinionAriaDetector().detect(FramePixels.fromBitmap(bitmap), spec).fish

        assertNotNull(fish)
        assertEquals(600f, fish!!.x.toFloat(), 2f)
    }

    @Test
    fun reportsNoFishForAFlatCyanBar() {
        val bitmap = frame(markerX = -1, fill = true)
        val spec = DetectionSpec(TrackGeometry(0, 50, width, 30, 0f), 0)

        assertNull(PinionAriaDetector().detect(FramePixels.fromBitmap(bitmap), spec).fish)
    }

    @Test
    fun ignoresNotesAboveTheLeadBand() {
        // With the track at y=270 in a 300 px frame, the normal band starts at y=60. A note above
        // that must not pull the bar away from the fish; only the note inside the band is returned.
        val bitmap = Bitmap.createBitmap(width, 300, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(40, 40, 44))
        for (y in 270 until 300) {
            for (x in 0 until width) bitmap.setPixel(x, y, Color.rgb(168, 183, 207))
        }
        for (y in 2 until 18) {
            for (x in 400 until 430) bitmap.setPixel(x, y, Color.rgb(190, 207, 255))
        }
        for (y in 80 until 110) {
            for (x in 500 until 530) bitmap.setPixel(x, y, Color.rgb(190, 207, 255))
        }
        val spec = DetectionSpec(TrackGeometry(0, 270, width, 30, 0f), 0)

        val notes = PinionAriaDetector().detect(FramePixels.fromBitmap(bitmap), spec).notes

        assertEquals(1, notes.size)
        assertEquals(515f, notes[0].x.toFloat(), 2f)
        assertEquals(95f, notes[0].y.toFloat(), 3f)
    }

    @Test
    fun resonanceIgnoresTheBirdsDecorativeNotes() {
        // In a 600 px frame with the track at y=200, Resonance ends the note band at y=104 while
        // the normal band reaches y=155. A static decorative note at y=140..170 must be ignored in
        // Resonance but a falling note at y=50..80 must still be found.
        val spec = DetectionSpec(TrackGeometry(0, 200, width, 30, 0f), 0)
        val resonance = PinionAriaDetector().detect(
            FramePixels.fromBitmap(resonanceFrame(decorative = true, resonance = true)), spec
        )
        val normal = PinionAriaDetector().detect(
            FramePixels.fromBitmap(resonanceFrame(decorative = true, resonance = false)), spec
        )

        assertTrue(resonance.resonance)
        assertEquals(1, resonance.notes.size)
        assertEquals(115f, resonance.notes[0].x.toFloat(), 2f)

        assertFalse(normal.resonance)
        assertEquals(2, normal.notes.size)
    }

    private fun resonanceFrame(decorative: Boolean, resonance: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(width, 600, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(40, 40, 44))
        for (y in 200 until 230) {
            for (x in 0 until width) bitmap.setPixel(x, y, Color.rgb(168, 183, 207))
        }
        for (y in 50 until 80) {
            for (x in 100 until 130) bitmap.setPixel(x, y, Color.rgb(190, 207, 255))
        }
        if (decorative) {
            for (y in 140 until 170) {
                for (x in 500 until 530) bitmap.setPixel(x, y, Color.rgb(190, 207, 255))
            }
        }
        // The game's Resonance gradient at the bottom of the frame.
        if (resonance) {
            for (y in 530 until 582) {
                for (x in 80 until 720) bitmap.setPixel(x, y, Color.rgb(107, 117, 178))
            }
        }
        return bitmap
    }

    private fun frame(markerX: Int, fill: Boolean): Bitmap {
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(Color.rgb(40, 40, 44))
        for (y in 50 until 80) {
            for (x in 0 until width) bitmap.setPixel(x, y, Color.rgb(168, 183, 207))
        }
        if (fill) {
            for (y in 50 until 80) {
                for (x in 100 until 300) bitmap.setPixel(x, y, Color.rgb(162, 213, 252))
            }
        }
        if (markerX >= 0) {
            for (y in 40 until 80) {
                val t = (y - 40) / 39f
                val r = (130 + (200 - 130) * t).toInt()
                val g = (225 + (158 - 225) * t).toInt()
                val b = (250 + (250 - 250) * t).toInt()
                bitmap.setPixel(markerX, y, Color.rgb(r, g, b))
            }
        }
        return bitmap
    }
}
