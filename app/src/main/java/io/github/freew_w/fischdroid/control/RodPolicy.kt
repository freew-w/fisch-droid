package io.github.freew_w.fischdroid.control

import io.github.freew_w.fischdroid.detection.MinigameAnalyzer
import io.github.freew_w.fischdroid.detection.MinigameObservation

/**
 * One rod profile's runtime: the [detector] that fills the frame observation and the [policy] that
 * turns it into the x the bar should chase.
 *
 * Registered once per rod in `Orchestrator`; [MinigameObservation] is the only input, so a new rod
 * whose steering differs adds a policy here instead of a branch in the pipeline.
 */
data class Rod(
    val detector: MinigameAnalyzer,
    val policy: RodPolicy,
)

/**
 * Chooses the target the controller chases for one rod profile. Stateful policies keep their hold
 * position here; call [reset] when automation stops or leaves the minigame.
 */
interface RodPolicy {
    fun reset()

    /** Target x in frame pixels, or null to release the hold. */
    fun targetX(observation: MinigameObservation): Float?

    /**
     * A tap the rod needs in addition to bar steering on this frame, or null. Default policies
     * only steer; a rod with a quick-time event overrides this and keeps [targetX] running.
     */
    fun tap(observation: MinigameObservation, nowMs: Long): RodTap? = null
}

/** One tap requested by a rod policy, independent of the bar hold. */
data class RodTap(val x: Int, val y: Int, val durationMs: Long)

/** Default rods: chase the fish marker. */
class FishTarget : RodPolicy {
    override fun reset() = Unit

    override fun targetX(observation: MinigameObservation): Float? =
        observation.fish?.x?.toFloat()
}

/**
 * Ruinous Oath: a slash can hide the fish marker for several frames. Hold the bar's current
 * position with a fixed target until the marker returns, instead of releasing and letting the
 * bar drift. A moving target would be released too, because the controller releases on zero error.
 */
class SlashHoldTarget : RodPolicy {
    private var holdX: Float? = null

    override fun reset() {
        holdX = null
    }

    override fun targetX(observation: MinigameObservation): Float? {
        val fish = observation.fish?.x?.toFloat()
        if (fish != null) {
            holdX = null
            return fish
        }
        if (holdX == null) {
            holdX = observation.bar?.center?.toFloat()
        }
        return holdX
    }
}

/**
 * Pinion's Aria: catch notes first; in Resonance the fish follows the bar, so the fish marker is
 * not a useful target. With no note visible, hold the bar where it is instead of drifting back to
 * the middle of the track.
 */
class NoteFirstTarget : RodPolicy {
    private var holdX: Float? = null

    override fun reset() {
        holdX = null
    }

    override fun targetX(observation: MinigameObservation): Float? {
        val note = observation.notes.maxByOrNull { it.y }
        if (note != null) {
            holdX = null
            return note.x.toFloat()
        }
        if (observation.resonance) {
            // A fixed target keeps the PD loop holding; targeting the live bar centre would read
            // as zero error and release.
            if (holdX == null) {
                holdX = observation.bar?.center?.toFloat()
            }
            return holdX
        }
        holdX = null
        return observation.fish?.x?.toFloat()
    }
}
