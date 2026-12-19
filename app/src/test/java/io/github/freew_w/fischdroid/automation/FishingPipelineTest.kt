package io.github.freew_w.fischdroid.automation

import android.graphics.Bitmap
import io.github.freew_w.fischdroid.config.PixelRegion
import io.github.freew_w.fischdroid.config.RodProfile
import io.github.freew_w.fischdroid.config.Settings
import io.github.freew_w.fischdroid.control.BarController
import io.github.freew_w.fischdroid.control.BlackFairyPolicy
import io.github.freew_w.fischdroid.control.ControlTuning
import io.github.freew_w.fischdroid.control.FishTarget
import io.github.freew_w.fischdroid.control.NoteFirstTarget
import io.github.freew_w.fischdroid.control.Rod
import io.github.freew_w.fischdroid.control.SlashHoldTarget
import io.github.freew_w.fischdroid.detection.Bar
import io.github.freew_w.fischdroid.detection.CoinsAnalyzer
import io.github.freew_w.fischdroid.detection.DetectionSpec
import io.github.freew_w.fischdroid.detection.Fish
import io.github.freew_w.fischdroid.detection.MinigameAnalyzer
import io.github.freew_w.fischdroid.detection.MinigameObservation
import io.github.freew_w.fischdroid.detection.Note
import io.github.freew_w.fischdroid.detection.ShakeAnalyzer
import io.github.freew_w.fischdroid.detection.ShakeButton
import io.github.freew_w.fischdroid.detection.SoulJudgement
import io.github.freew_w.fischdroid.detection.TrackGeometry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FishingPipelineTest {
    private val settings = Settings(
        track = TrackGeometry(x = 0, y = 0, width = 1000, height = 100, rodControl = 0f),
        control = ControlTuning(positionGain = 4f, velocityGain = 3.2f),
        blockedRegion = PixelRegion(
            x = BLOCKED_X,
            y = BLOCKED_Y,
            width = BLOCKED_W,
            height = BLOCKED_H,
        ),
        fishColor = 0,
        rodProfile = RodProfile.GENERIC,
    )

    private val gestures = FakeGestures()
    private val hud = FakeHud()
    private val pipeline = FishingPipeline(
        rods = mapOf(
            RodProfile.GENERIC to Rod(UnusedMinigameDetector(), FishTarget()),
            RodProfile.PINION_ARIA to Rod(UnusedMinigameDetector(), NoteFirstTarget()),
            RodProfile.RUINOUS_OAUTH to Rod(UnusedMinigameDetector(), SlashHoldTarget()),
        ),
        coinsDetector = UnusedCoinsDetector(),
        shakeDetector = UnusedShakeDetector(),
        controller = BarController(),
        gestures = gestures,
        hud = hud,
        settings = { settings },
        clock = { 0L },
    )

    @Test
    fun plainCastUsesTheFrameCentre() {
        pipeline.start()

        pipeline.step(frame(), settings, nowMs = 2_000L)

        assertEquals(GameState.SEARCHING, pipeline.currentState)
        assertEquals(listOf(Triple(CENTRE_X, CENTRE_Y, CAST_DURATION_MS)), gestures.presses)
    }

    @Test
    fun repeatCastsKeepTheCastCadence() {
        pipeline.start()
        pipeline.step(frame(), settings, nowMs = 2_000L)

        pipeline.step(frame(), settings, nowMs = 2_150L)
        assertEquals("no cast before a full cadence elapsed", 1, gestures.presses.size)

        pipeline.step(frame(), settings, nowMs = 2_300L)
        assertEquals(2, gestures.presses.size)
    }

    @Test
    fun shakeButtonTapsAndSuppressesCasting() {
        val button = outsideButton()
        pipeline.start()

        pipeline.step(frame(shakeButton = button), settings, 2_000L)
        assertEquals(GameState.SHAKING, pipeline.currentState)
        assertEquals(1, gestures.presses.size)
        assertEquals(button.centerX, gestures.presses[0].first)
        assertEquals(40L, gestures.presses[0].third)
        assertEquals(false, hud.shakeBlocked)

        pipeline.step(frame(shakeButton = button), settings, 2_020L)
        assertEquals("taps are throttled to the 50 ms scan interval", 1, gestures.presses.size)

        pipeline.step(frame(shakeButton = button), settings, 2_050L)
        assertEquals(2, gestures.presses.size)

        pipeline.step(frame(), settings, 2_200L)
        assertEquals(
            "no cast immediately after the shake button disappears",
            2,
            gestures.presses.size
        )

        pipeline.step(frame(), settings, 3_200L)
        assertEquals(
            "the cast resumes one cadence after the last sighting",
            3,
            gestures.presses.size
        )
        assertEquals(Triple(CENTRE_X, CENTRE_Y, CAST_DURATION_MS), gestures.presses.last())
    }

    @Test
    fun shakeTapInsideTheBlockedRegionIsDropped() {
        val button = blockedButton()
        pipeline.start()

        pipeline.step(frame(shakeButton = button), settings, 2_000L)

        assertTrue(
            "the open-inventory control is never tapped, only the centre cast fires",
            gestures.presses.all { it.first == CENTRE_X && it.second == CENTRE_Y }
        )
        assertEquals(
            "the blocked sighting is still drawn, in the blocked style",
            button,
            hud.shake
        )
        assertTrue(hud.shakeBlocked)
        assertEquals(GameState.SEARCHING, pipeline.currentState)
    }

    @Test
    fun blockedSightingDoesNotDelayTheCast() {
        val button = blockedButton()
        pipeline.start()

        // The triangle sits on screen permanently, so a sighting over it must never push the cast
        // cadence back — otherwise the macro would never cast at all.
        pipeline.step(frame(shakeButton = button), settings, 100L)
        assertTrue(gestures.presses.isEmpty())

        pipeline.step(frame(shakeButton = button), settings, 400L)
        assertEquals(listOf(Triple(CENTRE_X, CENTRE_Y, CAST_DURATION_MS)), gestures.presses)
    }

    @Test
    fun shakeTapOutsideTheBlockedRegionIsPressed() {
        val button = outsideButton()
        assertTrue(
            "the fixture must keep the shake button clear of the blocked region",
            !settings.blockedRegion.contains(button.centerX, button.centerY),
        )
        pipeline.start()
        pipeline.step(frame(shakeButton = button), settings, 2_000L)

        assertEquals(1, gestures.presses.size)
        assertEquals(button.centerX, gestures.presses[0].first)
        assertEquals(button.centerY, gestures.presses[0].second)
    }

    @Test
    fun blockedRegionContainsOnlyItsOwnPixels() {
        val region = PixelRegion(x = 10, y = 20, width = 30, height = 40)

        assertTrue(region.contains(10, 20))
        assertTrue(region.contains(39, 59))
        assertFalse(region.contains(40, 59))
        assertFalse(region.contains(39, 60))
        assertFalse(region.contains(9, 20))
        assertTrue("an empty region contains nothing", !PixelRegion(0, 0, 0, 0).contains(0, 0))
    }

    @Test
    fun minigameHoldsAtTheFrameCentre() {
        pipeline.start()

        fishFrame()
        pipeline.step(frame(shakeButton = null), settings, 2_100L)

        assertEquals(GameState.SEARCHING, pipeline.currentState)
        assertEquals(Pair(CENTRE_X, CENTRE_Y), gestures.holdPoints.last())
    }

    @Test
    fun minigameDrivesTheControllerAndHold() {
        pipeline.start()

        fishFrame()

        assertEquals(GameState.MINIGAME, pipeline.currentState)
        assertEquals(true, gestures.holds.last())
        assertEquals(Pair(CENTRE_X, CENTRE_Y), gestures.holdPoints.last())
        assertEquals(Fish(300), hud.fish)
        assertEquals(Bar(100, 100), hud.bar)
    }

    @Test
    fun ruinousOathHoldsTheBarWhenTheSlashHidesTheFish() {
        val ruinousSettings = settings.copy(rodProfile = RodProfile.RUINOUS_OAUTH)
        val ruinous = FishingPipeline(
            rods = mapOf(
                RodProfile.RUINOUS_OAUTH to Rod(UnusedMinigameDetector(), SlashHoldTarget()),
            ),
            coinsDetector = UnusedCoinsDetector(),
            shakeDetector = UnusedShakeDetector(),
            controller = BarController(),
            gestures = gestures,
            hud = hud,
            settings = { ruinousSettings },
            clock = { 0L },
        )
        ruinous.start()

        ruinous.step(minigame(fish = Fish(300), bar = Bar(100, 100)), ruinousSettings, 2_000L)
        ruinous.step(minigame(fish = Fish(300), bar = Bar(100, 100)), ruinousSettings, 2_016L)
        ruinous.step(minigame(fish = Fish(300), bar = Bar(100, 100)), ruinousSettings, 2_032L)
        assertEquals(true, gestures.holds.last())

        // First frame without the marker fixes the hold target at the bar's current centre.
        ruinous.step(minigame(fish = null, bar = Bar(100, 100)), ruinousSettings, 2_048L)
        // The bar has drifted left, so the fixed target must pull it back (hold), not release.
        ruinous.step(minigame(fish = null, bar = Bar(80, 80)), ruinousSettings, 2_064L)

        assertEquals(
            "a hidden fish marker must not release the bar",
            true,
            gestures.holds.last(),
        )
    }

    @Test
    fun blackFairyTapsDuringTheMinigameWithoutStoppingBarControl() {
        val blackFairySettings = settings.copy(rodProfile = RodProfile.BLACK_FAIRY)
        val blackFairy = FishingPipeline(
            rods = mapOf(
                RodProfile.BLACK_FAIRY to Rod(UnusedMinigameDetector(), BlackFairyPolicy()),
            ),
            coinsDetector = UnusedCoinsDetector(),
            shakeDetector = UnusedShakeDetector(),
            controller = BarController(),
            gestures = gestures,
            hud = hud,
            settings = { blackFairySettings },
            clock = { 0L },
        )
        blackFairy.start()

        fun qteFrame(indicator: Int) = FrameObservation(
            inMinigame = true,
            frameWidth = FRAME_WIDTH,
            frameHeight = FRAME_HEIGHT,
            fish = Fish(700),
            bar = Bar(100, 180),
            soulJudgement = SoulJudgement(
                targetX = 800,
                targetY = 400,
                tapX = 805,
                tapY = 190,
                tolerancePx = 20,
                indicatorX = indicator,
            ),
        )

        blackFairy.step(qteFrame(700), blackFairySettings, 2_000L)
        blackFairy.step(qteFrame(750), blackFairySettings, 2_033L)
        blackFairy.step(qteFrame(790), blackFairySettings, 2_066L)

        assertEquals(1, gestures.holdingTaps.size)
        assertEquals(Triple(805, 190, 40L), gestures.holdingTaps.single())
        assertEquals(
            "the controller still requests the hold on the tap frame",
            true,
            gestures.holds.last(),
        )
        assertEquals(790, hud.soulJudgement?.indicatorX)
    }

    @Test
    fun pinionProfileChasesTheLowestNote() {
        val pinion = settings.copy(rodProfile = RodProfile.PINION_ARIA)
        // The bar sits between the lower note (left) and the fish (right). Only a note target
        // releases; chasing the fish would hold.
        val notes = listOf(Note(900, 600), Note(400, 800))
        pipeline.start()

        repeat(3) { index ->
            pipeline.step(
                FrameObservation(
                    inMinigame = true,
                    frameWidth = FRAME_WIDTH,
                    frameHeight = FRAME_HEIGHT,
                    fish = Fish(900),
                    bar = Bar(500, 700),
                    notes = notes,
                ),
                pinion,
                2_000L + index * 16L,
            )
        }

        assertEquals(false, gestures.holds.last())
        assertEquals(notes, hud.notes)
    }

    @Test
    fun pinionResonanceWithoutNotesKeepsTheBarInPlace() {
        val pinion = settings.copy(rodProfile = RodProfile.PINION_ARIA)
        pipeline.start()

        repeat(3) { index ->
            pipeline.step(
                FrameObservation(
                    inMinigame = true,
                    frameWidth = FRAME_WIDTH,
                    frameHeight = FRAME_HEIGHT,
                    fish = Fish(100),
                    bar = Bar(100, 300),
                    resonance = true,
                ),
                pinion,
                2_000L + index * 16L,
            )
        }

        // The target is the bar's current centre (200), not the track centre (500), so the
        // controller has nothing to correct and the bar stays put.
        assertEquals(false, gestures.holds.last())
        assertTrue(hud.resonance)

        // If the bar drifts left, the fixed hold target stays at 200, so the controller holds.
        pipeline.step(
            FrameObservation(
                inMinigame = true,
                frameWidth = FRAME_WIDTH,
                frameHeight = FRAME_HEIGHT,
                fish = Fish(100),
                bar = Bar(50, 250),
                resonance = true,
            ),
            pinion,
            2_000L + 3 * 16L,
        )
        assertEquals(true, gestures.holds.last())
    }

    @Test
    fun genericProfileIgnoresNotes() {
        pipeline.start()

        repeat(3) { index ->
            pipeline.step(
                FrameObservation(
                    inMinigame = true,
                    frameWidth = FRAME_WIDTH,
                    frameHeight = FRAME_HEIGHT,
                    fish = Fish(100),
                    bar = Bar(100, 100),
                    notes = listOf(Note(900, 800)),
                ),
                settings,
                2_000L + index * 16L,
            )
        }

        assertEquals(false, gestures.holds.last())
    }

    @Test
    fun leavingMinigameDelaysTheNextCastByOneCadence() {
        pipeline.start()
        fishFrame()

        pipeline.step(frame(), settings, 2_100L)

        assertEquals(GameState.SEARCHING, pipeline.currentState)
        assertEquals(false, gestures.holds.last())
        assertTrue("no cast on the closing screen", gestures.presses.isEmpty())

        pipeline.step(frame(), settings, 2_300L)
        assertEquals("the cadence restarts when the minigame ended", 0, gestures.presses.size)

        pipeline.step(frame(), settings, 2_400L)
        assertEquals(listOf(Triple(CENTRE_X, CENTRE_Y, CAST_DURATION_MS)), gestures.presses)
    }

    @Test
    fun leavingMinigameReleasesTheHoldAndClearsDetections() {
        pipeline.start()
        fishFrame()

        pipeline.step(frame(), settings, 2_100L)

        assertEquals(GameState.SEARCHING, pipeline.currentState)
        assertEquals(false, gestures.holds.last())
        assertNull(hud.fish)
        assertNull(hud.bar)
    }

    @Test
    fun stopReleasesTheHoldAndClearsTheHud() {
        pipeline.start()
        fishFrame()
        assertTrue(gestures.holds.last())

        pipeline.stop()

        assertEquals(GameState.IDLE, pipeline.currentState)
        assertEquals(false, gestures.holds.last())
        assertTrue(hud.clearCount > 0)
        assertNull(hud.fish)
        assertNull(hud.bar)
    }

    /** Drives three minigame frames so [BarController] finishes its warm-up and holds. */
    private fun fishFrame() {
        pipeline.step(
            FrameObservation(
                inMinigame = true,
                frameWidth = FRAME_WIDTH,
                frameHeight = FRAME_HEIGHT,
                fish = Fish(100),
                bar = Bar(100, 100),
            ),
            settings,
            2_000L
        )
        pipeline.step(
            FrameObservation(
                inMinigame = true,
                frameWidth = FRAME_WIDTH,
                frameHeight = FRAME_HEIGHT,
                fish = Fish(300),
                bar = Bar(100, 100),
            ),
            settings,
            2_016L
        )
        pipeline.step(
            FrameObservation(
                inMinigame = true,
                frameWidth = FRAME_WIDTH,
                frameHeight = FRAME_HEIGHT,
                fish = Fish(300),
                bar = Bar(100, 100),
            ),
            settings,
            2_032L
        )
    }

    private fun frame(
        shakeButton: ShakeButton? = null,
        fish: Fish? = null,
        bar: Bar? = null,
    ) = FrameObservation(
        inMinigame = false,
        frameWidth = FRAME_WIDTH,
        frameHeight = FRAME_HEIGHT,
        fish = fish,
        bar = bar,
        shakeButton = shakeButton,
    )

    private fun minigame(fish: Fish?, bar: Bar?) = FrameObservation(
        inMinigame = true,
        frameWidth = FRAME_WIDTH,
        frameHeight = FRAME_HEIGHT,
        fish = fish,
        bar = bar,
    )

    /** Sits well clear of the blocked region. */
    private fun outsideButton() =
        ShakeButton(centerX = CENTRE_X, centerY = CENTRE_Y, radius = 40, score = 1.0)

    /** Sits in the middle of the blocked region, where the open-inventory control lives. */
    private fun blockedButton() = ShakeButton(
        centerX = BLOCKED_X + BLOCKED_W / 2,
        centerY = BLOCKED_Y + BLOCKED_H / 2,
        radius = 40,
        score = 1.0,
    )

    private class FakeGestures : GestureSink {
        val presses = mutableListOf<Triple<Int, Int, Long>>()
        val holds = mutableListOf<Boolean>()
        val holdPoints = mutableListOf<Pair<Int, Int>>()
        val holdingTaps = mutableListOf<Triple<Int, Int, Long>>()

        override fun press(x: Int, y: Int, durationMs: Long) {
            presses += Triple(x, y, durationMs)
        }

        override fun setHolding(hold: Boolean, x: Int, y: Int) {
            holds += hold
            holdPoints += Pair(x, y)
        }

        override fun tapWhileHolding(x: Int, y: Int, durationMs: Long) {
            holdingTaps += Triple(x, y, durationMs)
        }
    }

    private class FakeHud : DetectionHudSink {
        var fish: Fish? = null
        var bar: Bar? = null
        var notes: List<Note> = emptyList()
        var resonance = false
        var soulJudgement: SoulJudgement? = null
        var shake: ShakeButton? = null
        var shakeBlocked = false
        var clearCount = 0

        override fun showMinigame(
            fish: Fish?,
            bar: Bar?,
            notes: List<Note>,
            resonance: Boolean,
            soulJudgement: SoulJudgement?,
        ) {
            this.fish = fish
            this.bar = bar
            this.notes = notes
            this.resonance = resonance
            this.soulJudgement = soulJudgement
        }

        override fun showShake(button: ShakeButton?, blocked: Boolean) {
            shake = button
            shakeBlocked = blocked
        }

        override fun clear() {
            clearCount++
            fish = null
            bar = null
            notes = emptyList()
            resonance = false
            soulJudgement = null
            shake = null
            shakeBlocked = false
        }
    }

    private class UnusedMinigameDetector : MinigameAnalyzer {
        override fun detect(bitmap: Bitmap, spec: DetectionSpec): MinigameObservation =
            error("step tests do not detect frames")

        override fun reset() = Unit
    }

    private class UnusedCoinsDetector : CoinsAnalyzer {
        override fun isVisible(bitmap: Bitmap, width: Int, height: Int): Boolean =
            error("step tests do not detect frames")
    }

    private class UnusedShakeDetector : ShakeAnalyzer {
        override fun find(bitmap: Bitmap, width: Int, height: Int): ShakeButton? =
            error("step tests do not detect frames")
    }

    private companion object {
        const val FRAME_WIDTH = 1920
        const val FRAME_HEIGHT = 1080
        const val CENTRE_X = FRAME_WIDTH / 2
        const val CENTRE_Y = FRAME_HEIGHT / 2

        /** Pins the cast length the pipeline sends; the pipeline keeps its own constant. */
        const val CAST_DURATION_MS = 300L

        /** A hotbar-centre control, low on the screen and away from the frame centre. */
        const val BLOCKED_X = 800
        const val BLOCKED_Y = 800
        const val BLOCKED_W = 320
        const val BLOCKED_H = 200
    }
}
