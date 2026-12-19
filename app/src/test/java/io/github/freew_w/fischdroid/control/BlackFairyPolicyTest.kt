package io.github.freew_w.fischdroid.control

import io.github.freew_w.fischdroid.detection.Bar
import io.github.freew_w.fischdroid.detection.Fish
import io.github.freew_w.fischdroid.detection.MinigameObservation
import io.github.freew_w.fischdroid.detection.SoulJudgement
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class BlackFairyPolicyTest {
    private val target = 800
    private val tolerance = 20

    private fun event(indicatorX: Int?) = SoulJudgement(
        targetX = target,
        targetY = 400,
        tapX = 805,
        tapY = 190,
        tolerancePx = tolerance,
        indicatorX = indicatorX,
    )

    private fun frame(indicatorX: Int?, fishX: Int = 500): MinigameObservation =
        MinigameObservation(
            fish = fishX.takeIf { it >= 0 }?.let { Fish(it) },
            bar = Bar(400, 640),
            soulJudgement = indicatorX?.let { event(it) },
        )

    @Test
    fun barSteeringContinuesWhileTheQteIsVisible() {
        val policy = BlackFairyPolicy()
        val tap = policy.tap(frame(650), 0)

        assertNull("the indicator is far from the centre", tap)
        assertEquals(500f, policy.targetX(frame(650))!!, 0f)
    }

    @Test
    fun tapFiresOnceWhenTheIndicatorReachesTheCentreFromTheLeft() {
        val policy = BlackFairyPolicy()
        assertNull(policy.tap(frame(700), 0))
        assertNull(policy.tap(frame(730), 33))
        val tap = policy.tap(frame(760), 66)

        assertNotNull(tap)
        assertEquals(805, tap!!.x)
        assertEquals(190, tap.y)
        assertEquals(40L, tap.durationMs)
        assertNull("one tap per appearance", policy.tap(frame(800), 99))
        assertNull(policy.tap(frame(805), 132))
    }

    @Test
    fun tapWorksWhenTheIndicatorComesFromTheRight() {
        val policy = BlackFairyPolicy()
        assertNull(policy.tap(frame(900), 0))
        assertNull(policy.tap(frame(870), 33))
        assertNotNull(policy.tap(frame(840), 66))
    }

    @Test
    fun duplicateIndicatorPositionsDoNotInflateTheVelocity() {
        val policy = BlackFairyPolicy()
        assertNull(policy.tap(frame(700), 0))
        assertNull(policy.tap(frame(700), 33))
        assertNull(policy.tap(frame(700), 66))
        assertNull("35 px over 99 ms must not look like 35 px over 33 ms", policy.tap(frame(735), 99))
        assertNotNull(policy.tap(frame(760), 132))
    }

    @Test
    fun tapFiresWhenAFrameJumpsAcrossTheCentre() {
        val policy = BlackFairyPolicy()
        assertNull(policy.tap(frame(760), 0))
        assertNotNull(policy.tap(frame(840), 33))
    }

    @Test
    fun noTapWithoutTheIndicatorOrTheEvent() {
        val policy = BlackFairyPolicy()
        assertNull(policy.tap(frame(null), 0))
        assertNull(policy.tap(frame(null, fishX = -1), 33))
    }

    @Test
    fun aNewAppearanceCanTapAgainAfterTheAbsenceDebounce() {
        val policy = BlackFairyPolicy()
        assertNotNull(policy.tap(frame(795), 0))
        assertNull(policy.tap(frame(795), 50))

        assertNull("still the same appearance", policy.tap(frame(null), 100))
        assertNull("not yet debounced", policy.tap(frame(null), 150))
        assertNull("debounced, but no new event yet", policy.tap(frame(null), 300))

        assertNotNull(policy.tap(frame(795), 350))
    }

    @Test
    fun fishLossHoldsTheBarInsteadOfReleasingIt() {
        val policy = BlackFairyPolicy()
        val noFish = MinigameObservation(bar = Bar(400, 640))
        assertEquals(520f, policy.targetX(noFish)!!, 0f)
        assertEquals(520f, policy.targetX(noFish)!!, 0f)
    }
}
