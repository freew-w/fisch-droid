package io.github.freew_w.fischdroid.control

import io.github.freew_w.fischdroid.detection.MinigameObservation
import kotlin.math.abs

/**
 * Black Fairy: steer normally while the Soul Judgement quick-time event runs, and add one tap
 * when the sweeping indicator reaches the knife centre.
 *
 * The indicator moves towards the centre from either side. Its speed gives the lead needed to
 * cover touch-dispatch latency; a sign change across the centre still fires if a dropped frame
 * jumps over the success window. The tap latch survives a short absence so one noisy frame cannot
 * produce a second tap for the same appearance.
 */
class BlackFairyPolicy : RodPolicy {
    private companion object {
        const val TAP_DURATION_MS = 40L
        const val TAP_LEAD_MS = 40L
        const val EVENT_ABSENT_RESET_MS = 200L
        const val MAX_VELOCITY_GAP_MS = 160L
    }

    private var holdX: Float? = null
    private var fired = false
    private var eventSeen = false
    private var lastEventMs = 0L
    private var previousIndicatorX: Int? = null
    private var previousIndicatorMs = 0L

    override fun reset() {
        holdX = null
        fired = false
        eventSeen = false
        lastEventMs = 0L
        previousIndicatorX = null
        previousIndicatorMs = 0L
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

    override fun tap(observation: MinigameObservation, nowMs: Long): RodTap? {
        val event = observation.soulJudgement
        if (event == null) {
            if (eventSeen && nowMs - lastEventMs >= EVENT_ABSENT_RESET_MS) {
                eventSeen = false
                fired = false
                previousIndicatorX = null
            }
            return null
        }

        eventSeen = true
        lastEventMs = nowMs
        if (fired) return null

        val indicator = event.indicatorX ?: return null
        val previousX = previousIndicatorX
        val previousMs = previousIndicatorMs
        val moved = previousX == null || indicator != previousX
        val target = event.targetX
        val triggerWindow = event.tolerancePx
        val near = abs(indicator - target) <= triggerWindow
        val crossed = previousX != null && (previousX - target) * (indicator - target) <= 0
        val predicted = if (
            previousX != null && moved &&
            nowMs > previousMs && nowMs - previousMs <= MAX_VELOCITY_GAP_MS
        ) {
            val velocity = (indicator - previousX).toFloat() / (nowMs - previousMs)
            indicator + velocity * TAP_LEAD_MS
        } else {
            null
        }
        val willReachCentre = predicted != null && abs(predicted - target) <= triggerWindow
        if (moved) {
            previousIndicatorX = indicator
            previousIndicatorMs = nowMs
        }

        if (crossed || near || willReachCentre) {
            fired = true
            return RodTap(event.tapX, event.tapY, TAP_DURATION_MS)
        }
        return null
    }
}
