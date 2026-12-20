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
}

/**
 * Chases the fish marker. When the marker is missing (a brief occlusion, the Ruinous Oath slash, or
 * a missed detection) hold the bar at its current centre instead of releasing and letting it drift.
 * The hold position is fixed on the first fish-less frame: chasing the live bar centre would read
 * as zero error and release.
 */
class FishTarget : RodPolicy {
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
