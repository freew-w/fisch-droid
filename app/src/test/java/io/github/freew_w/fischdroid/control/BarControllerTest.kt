package io.github.freew_w.fischdroid.control

import io.github.freew_w.fischdroid.detection.Bar
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BarControllerTest {
    private val tuning = ControlTuning(positionGain = 4f, velocityGain = 3.2f)

    /**
     * Production passes 5 % of the track width, so the fixtures here use one fixed value and move
     * the target either not at all or far beyond it. Any threshold below the 200 px fish hop and
     * the 800 px source switch exercises the same branch.
     */
    private val jumpThreshold = 50f

    @Test
    fun warmUpReturnsNullForTheFirstSampleOnly() {
        val controller = BarController()

        assertNull(controller.decide(100f, Bar(100, 100), 0L, tuning, jumpThreshold))
        assertNotNull(controller.decide(100f, Bar(100, 100), 16L, tuning, jumpThreshold))
        assertNotNull(controller.decide(100f, Bar(100, 100), 32L, tuning, jumpThreshold))
    }

    @Test
    fun holdsWhenFishIsToTheRight() {
        val controller = BarController()
        controller.decide(100f, Bar(100, 100), 0L, tuning, jumpThreshold)
        controller.decide(300f, Bar(100, 100), 16L, tuning, jumpThreshold)

        assertEquals(true, controller.decide(300f, Bar(100, 100), 32L, tuning, jumpThreshold))
    }

    @Test
    fun releasesWhenFishIsToTheLeft() {
        val controller = BarController()
        controller.decide(100f, Bar(100, 100), 0L, tuning, jumpThreshold)
        controller.decide(100f, Bar(100, 100), 16L, tuning, jumpThreshold)

        assertEquals(false, controller.decide(100f, Bar(100, 100), 32L, tuning, jumpThreshold))
    }

    @Test
    fun targetJumpDoesNotCreateAFalseVelocitySpike() {
        val controller = BarController()
        controller.decide(100f, Bar(100, 100), 0L, tuning, jumpThreshold)
        controller.decide(100f, Bar(100, 100), 16L, tuning, jumpThreshold)
        controller.decide(100f, Bar(100, 100), 32L, tuning, jumpThreshold)

        // A fresh note 800 px away must read as displacement, not as 50 000 px/s velocity.
        assertEquals(
            true,
            controller.decide(900f, Bar(100, 100), 48L, tuning, jumpThreshold),
        )
    }

    @Test
    fun resetStartsTheWarmUpAgain() {
        val controller = BarController()
        controller.decide(100f, Bar(100, 100), 0L, tuning, jumpThreshold)
        controller.decide(300f, Bar(100, 100), 16L, tuning, jumpThreshold)
        assertNotNull(controller.decide(300f, Bar(100, 100), 32L, tuning, jumpThreshold))

        controller.reset()

        assertNull(controller.decide(300f, Bar(100, 100), 48L, tuning, jumpThreshold))
    }
}
