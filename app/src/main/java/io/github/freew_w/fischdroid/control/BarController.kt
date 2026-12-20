package io.github.freew_w.fischdroid.control

import io.github.freew_w.fischdroid.detection.Bar
import kotlin.math.abs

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
        var targetX: Float,
        var targetV: Float,
        var holding: Boolean,
        var samples: Int,
    )

    /** The first sample only records the initial positions; the second gives the first velocity. */
    private companion object {
        const val MIN_SAMPLES = 2
    }

    private var state: State? = null

    fun reset() {
        state = null
    }

    /**
     * The target can be a fish, a falling note, or the bar's current centre. A target that jumps farther
     * than [targetJumpThreshold] between frames starts a fresh target-velocity estimate, so
     * switching sources does not create a false derivative spike.
     *
     * [targetJumpThreshold] has no default because it is resolution-dependent: the pipeline passes
     * `track.width * 0.05`.
     */
    fun decide(
        targetX: Float,
        bar: Bar,
        nowMs: Long,
        tuning: ControlTuning,
        targetJumpThreshold: Float,
    ): Boolean? {
        val s = state
        if (s == null) {
            state = State(nowMs, bar.center.toFloat(), 0f, targetX, 0f, false, 1)
            return null
        }

        val dtMs = nowMs - s.lastSampleMs
        if (dtMs <= 0L) return if (s.samples >= MIN_SAMPLES) s.holding else null
        val dt = dtMs / 1000f

        val barX = bar.center.toFloat()
        val targetJumped = abs(targetX - s.targetX) > targetJumpThreshold
        s.barV = (barX - s.barX) / dt
        s.targetV = if (targetJumped) 0f else (targetX - s.targetX) / dt
        s.barX = barX
        s.targetX = targetX

        s.lastSampleMs = nowMs
        s.samples++
        if (s.samples < MIN_SAMPLES) return null

        val error = s.targetX - s.barX
        val relativeVelocity = s.barV - s.targetV
        val control = tuning.positionGain * error - tuning.velocityGain * relativeVelocity

        s.holding = control > 0f
        return s.holding
    }
}
