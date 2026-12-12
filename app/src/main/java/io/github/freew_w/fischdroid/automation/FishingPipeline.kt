package io.github.freew_w.fischdroid.automation

import android.graphics.Bitmap
import io.github.freew_w.fischdroid.config.RodProfile
import io.github.freew_w.fischdroid.config.Settings
import io.github.freew_w.fischdroid.control.BarController
import io.github.freew_w.fischdroid.detection.CoinsAnalyzer
import io.github.freew_w.fischdroid.detection.DetectionSpec
import io.github.freew_w.fischdroid.detection.MinigameAnalyzer
import io.github.freew_w.fischdroid.detection.MinigameObservation
import io.github.freew_w.fischdroid.detection.ShakeAnalyzer
import io.github.freew_w.fischdroid.detection.ShakeButton

/**
 * Per-frame state machine for the whole automation loop.
 *
 * The pipeline owns all session state (game state, controller history, scan throttles) and talks
 * to the outside world only through [GestureSink] and [DetectionHudSink]. Frame capture and
 * detection happen on the caller's worker thread; the sinks marshal to whatever thread they need.
 *
 * To add a new mode, add a [GameState] and a branch in [step]; detectors and gestures stay
 * unchanged. To test the decision logic without Android, call [step] with a [FrameObservation].
 */
class FishingPipeline(
    private val minigameDetectors: Map<RodProfile, MinigameAnalyzer>,
    private val coinsDetector: CoinsAnalyzer,
    private val shakeDetector: ShakeAnalyzer,
    private val controller: BarController,
    private val gestures: GestureSink,
    private val hud: DetectionHudSink,
    private val settings: () -> Settings,
    private val clock: Clock = RealClock,
) {
    private companion object {
        const val CAST_AFTER_MS = 300L
        const val CAST_DURATION_MS = 300L

        /**
         * How often a shake sighting is re-scanned, and so how often one is tapped: a detected
         * button is cached and re-reported on every frame until the next scan, so the tap needs the
         * same throttle to fire once per sighting instead of once per frame.
         */
        const val SHAKE_SCAN_INTERVAL_MS = 50L
        const val SHAKE_TAP_DURATION_MS = 40L
    }

    @Volatile
    private var running = false

    @Volatile
    private var state = GameState.IDLE
    private var lastInteractionMs = 0L

    @Volatile
    private var lastShakeScanMs = 0L
    private var lastShakeTapMs = 0L

    @Volatile
    private var cachedShakeButton: ShakeButton? = null

    /** Bar position to hold while Resonance has no note visible; null when not holding. */
    private var resonanceHoldX: Float? = null

    /** Bar position to hold while a slash hides the Ruinous Oath fish marker; null otherwise. */
    private var ruinousHoldX: Float? = null

    val isRunning: Boolean
        get() = running

    val currentState: GameState
        get() = state

    @Synchronized
    fun start() {
        if (running) return
        running = true
        resetTransientState()
        lastInteractionMs = 0L
        lastShakeTapMs = 0L
        state = GameState.SEARCHING
    }

    @Synchronized
    fun stop() {
        running = false
        enterIdle()
    }

    @Synchronized
    fun toggle(): Boolean {
        if (running) stop() else start()
        return running
    }

    /**
     * Detects the current frame and feeds it to [step]. Safe to call before [start]; it simply
     * keeps the hold released and the overlay clear.
     */
    fun processFrame(bitmap: Bitmap, frameWidth: Int, frameHeight: Int) {
        if (!running) {
            synchronized(this) { if (!running) enterIdle() }
            return
        }
        if (frameHeight > frameWidth) {
            synchronized(this) { if (running) enterIdle() }
            return
        }

        val snapshot = settings()
        val now = clock.nowMs()

        // "C$" visible means the HUD is showing, which means the fishing bar is NOT on screen.
        val inMinigame = !coinsDetector.isVisible(bitmap, frameWidth, frameHeight)
        val observation = if (inMinigame) {
            cachedShakeButton = null
            val observation = minigameDetectors[snapshot.rodProfile]
                ?.detect(bitmap, DetectionSpec(snapshot.track, snapshot.fishColor))
                ?: MinigameObservation()
            FrameObservation(
                inMinigame = true,
                frameWidth = frameWidth,
                frameHeight = frameHeight,
                fish = observation.fish,
                bar = observation.bar,
                notes = observation.notes,
                resonance = observation.resonance,
            )
        } else {
            if (now - lastShakeScanMs >= SHAKE_SCAN_INTERVAL_MS) {
                lastShakeScanMs = now
                cachedShakeButton = shakeDetector.find(bitmap, frameWidth, frameHeight)
            }
            FrameObservation(
                inMinigame = false,
                frameWidth = frameWidth,
                frameHeight = frameHeight,
                shakeButton = cachedShakeButton,
            )
        }

        step(observation, snapshot, now)
    }

    /**
     * Advances the state machine from an already-classified frame. This is the seam tests use and
     * the place to add another frame source later.
     */
    @Synchronized
    fun step(observation: FrameObservation, snapshot: Settings, nowMs: Long) {
        if (!running) {
            enterIdle()
            return
        }

        if (observation.inMinigame) {
            enterMinigame(observation, snapshot, nowMs)
            return
        }

        if (state == GameState.MINIGAME) {
            leaveMinigame(observation, nowMs)
        }

        val button = observation.shakeButton
        // A sighting whose centre falls inside the blocked region is the open-inventory control, not
        // the shake button. That control is on screen permanently, so a sighting over it must not
        // push the cast cadence back — it would stall the macro — it only gets a blocked HUD ring.
        val blocked =
            button != null && snapshot.blockedRegion.contains(button.centerX, button.centerY)
        if (button != null && !blocked) {
            state = GameState.SHAKING
            // Preserve the old cast cadence: a shake detection also delays the next cast.
            lastInteractionMs = maxOf(lastInteractionMs, nowMs)
            hud.showShake(button)
            if (nowMs - lastShakeTapMs >= SHAKE_SCAN_INTERVAL_MS) {
                lastShakeTapMs = nowMs
                gestures.press(
                    button.centerX,
                    button.centerY,
                    SHAKE_TAP_DURATION_MS,
                )
            }
            return
        }

        state = GameState.SEARCHING
        hud.showShake(button, blocked)
        if (nowMs - lastInteractionMs >= CAST_AFTER_MS) {
            lastInteractionMs = nowMs
            cast(observation)
        }
    }

    /** Drops everything tied to the phase that is ending: controller history and scan caches. */
    private fun resetTransientState() {
        controller.reset()
        minigameDetectors.values.forEach { it.reset() }
        cachedShakeButton = null
        resonanceHoldX = null
        ruinousHoldX = null
        lastShakeScanMs = 0L
    }

    private fun cast(observation: FrameObservation) =
        gestures.press(observation.centerX, observation.centerY, CAST_DURATION_MS)

    private fun enterMinigame(observation: FrameObservation, snapshot: Settings, nowMs: Long) {
        if (state != GameState.MINIGAME) {
            state = GameState.MINIGAME
            resetTransientState()
        }

        hud.showShake(null)
        hud.showMinigame(
            observation.fish,
            observation.bar,
            observation.notes,
            observation.resonance,
        )

        val targetX = targetX(observation, snapshot)
        val bar = observation.bar
        val hold = if (targetX != null && bar != null) {
            lastInteractionMs = nowMs
            controller.decide(
                targetX,
                bar,
                nowMs,
                snapshot.control,
                targetJumpThreshold = snapshot.track.width * 0.05f,
            )
        } else {
            null
        }
        gestures.setHolding(hold == true, observation.centerX, observation.centerY)
    }

    /** The x the bar should chase for this rod profile. */
    private fun targetX(observation: FrameObservation, snapshot: Settings): Float? =
        when (snapshot.rodProfile) {
            RodProfile.GENERIC -> observation.fish?.x?.toFloat()

            // Ruinous Oath: a slash can hide the fish marker for several frames. Hold the bar's
            // current position with a fixed target until the marker returns, instead of dropping
            // the target and releasing (which lets the bar drift).
            RodProfile.RUINOUS_OAUTH -> {
                val fish = observation.fish?.x?.toFloat()
                if (fish != null) {
                    ruinousHoldX = null
                    fish
                } else {
                    val bar = observation.bar
                    if (bar != null && ruinousHoldX == null) {
                        ruinousHoldX = bar.center.toFloat()
                    }
                    ruinousHoldX
                }
            }

            // Pinion's Aria: catch notes first; in Resonance the fish follows the bar, so the fish
            // marker is not a useful target. With no note visible, hold the bar where it is
            // instead of drifting back to the middle of the track.
            RodProfile.PINION_ARIA -> {
                val note = observation.notes.maxByOrNull { it.y }
                if (note != null) {
                    resonanceHoldX = null
                    note.x.toFloat()
                } else if (observation.resonance) {
                    // Keep a fixed target while no note is visible. Returning the bar's current
                    // centre every frame would make the controller see zero error and release,
                    // letting the bar drift; a fixed target makes it correct any drift.
                    val bar = observation.bar
                    if (bar != null && resonanceHoldX == null) {
                        resonanceHoldX = bar.center.toFloat()
                    }
                    resonanceHoldX
                } else {
                    resonanceHoldX = null
                    observation.fish?.x?.toFloat()
                }
            }
        }

    private fun leaveMinigame(observation: FrameObservation, nowMs: Long) {
        resetTransientState()
        hud.showMinigame(null, null)
        gestures.setHolding(false, observation.centerX, observation.centerY)
        // The closing screen of a won or lost minigame still owns the screen for a moment, so the
        // first cast waits the normal cadence from here instead of firing on the next frame.
        lastInteractionMs = nowMs
        state = GameState.SEARCHING
    }

    private fun enterIdle() {
        if (state != GameState.IDLE) {
            resetTransientState()
            state = GameState.IDLE
            hud.clear()
        }
        // A released hold needs no coordinates, but keeping one argument path avoids a second API.
        gestures.setHolding(false, 0, 0)
    }
}
