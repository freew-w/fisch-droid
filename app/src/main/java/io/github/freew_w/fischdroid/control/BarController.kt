package io.github.freew_w.fischdroid.control

import io.github.freew_w.fischdroid.detection.Bar
import io.github.freew_w.fischdroid.detection.Fish

/**
 * Continuous PD controller for a plant where holding accelerates the bar right and releasing
 * accelerates it left.
 *
 *     u = POSITION_GAIN * error - VELOCITY_GAIN * relativeVelocity
 *
 * `u > 0` means "hold", `u < 0` means "release". There is no switching band: the sign of `u` alone
 * decides, because adding hysteresis changes nothing observable in the game. Positions come
 * straight from the detector and velocities are raw differences between consecutive detections;
 * there is no motion model or prediction.
 *
 * The controller is stateful. Create one per automation session and call [reset] when the session
 * stops or the game leaves the minigame.
 */
class BarController {
    private data class State(
        var lastSampleMs: Long,
        var barX: Float,
        var barV: Float,
        var fishX: Float,
        var fishV: Float,
        var holding: Boolean,
        var samples: Int,
    )

    /** Ignore the first few samples while the raw velocities settle. */
    private companion object {
        const val MIN_SAMPLES = 3
    }

    private var state: State? = null

    fun reset() {
        state = null
    }

    /** Returns true to hold, false to release, or null while there are not enough samples. */
    fun decide(fish: Fish, bar: Bar, nowMs: Long, tuning: ControlTuning): Boolean? {
        val s = state
        if (s == null) {
            state = State(nowMs, bar.center.toFloat(), 0f, fish.x.toFloat(), 0f, false, 1)
            return null
        }

        val dtMs = nowMs - s.lastSampleMs
        if (dtMs <= 0L) return if (s.samples >= MIN_SAMPLES) s.holding else null
        val dt = dtMs / 1000f

        val barX = bar.center.toFloat()
        val fishX = fish.x.toFloat()
        s.barV = (barX - s.barX) / dt
        s.fishV = (fishX - s.fishX) / dt
        s.barX = barX
        s.fishX = fishX

        s.lastSampleMs = nowMs
        s.samples++
        if (s.samples < MIN_SAMPLES) return null

        val error = s.fishX - s.barX
        val relativeVelocity = s.barV - s.fishV
        val control = tuning.positionGain * error - tuning.velocityGain * relativeVelocity

        s.holding = control > 0f
        return s.holding
    }
}
