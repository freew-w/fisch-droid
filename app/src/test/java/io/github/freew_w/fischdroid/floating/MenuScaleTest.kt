package io.github.freew_w.fischdroid.floating

import org.junit.Assert.assertEquals
import org.junit.Test

/** Default menu scale: fit the target share of screen height, clamped to a readable range. */
class MenuScaleTest {

    private val redmiLandscape = 720 to 936 // 720px at 320dpi; (452 + 2*8)dp at 2x
    private val tallScreen = 2000 to 936

    @Test
    fun `short landscape screen hits the target height`() {
        assertEquals(0.5f, MenuScale.forScreen(redmiLandscape.first, redmiLandscape.second), 0.001f)
    }

    @Test
    fun `tall screen keeps the natural size`() {
        assertEquals(1f, MenuScale.forScreen(tallScreen.first, tallScreen.second), 0.001f)
    }

    @Test
    fun `mid screen scales proportionally`() {
        assertEquals(0.8f, MenuScale.forScreen(1152, 936), 0.001f)
    }

    @Test
    fun `never drops below the minimum`() {
        assertEquals(MenuScale.MIN, MenuScale.forScreen(100, 936), 0.001f)
    }

    @Test
    fun `degenerate sizes fall back to full scale`() {
        assertEquals(1f, MenuScale.forScreen(0, 936), 0.001f)
        assertEquals(1f, MenuScale.forScreen(720, 0), 0.001f)
    }
}
