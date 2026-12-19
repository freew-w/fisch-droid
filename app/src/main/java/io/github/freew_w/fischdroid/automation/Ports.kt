package io.github.freew_w.fischdroid.automation

import android.os.SystemClock
import io.github.freew_w.fischdroid.detection.Bar
import io.github.freew_w.fischdroid.detection.Fish
import io.github.freew_w.fischdroid.detection.Note
import io.github.freew_w.fischdroid.detection.ShakeButton
import io.github.freew_w.fischdroid.detection.SoulJudgement

/**
 * Ports used by [FishingPipeline]. The pipeline never reaches for `TapService`, an overlay
 * singleton or the system clock directly, which keeps the state machine testable and lets another
 * input/overlay implementation be plugged in later.
 */

/** The only way the pipeline can inject touches. Implemented by `TapService`. */
interface GestureSink {
    fun press(x: Int, y: Int, durationMs: Long)

    fun setHolding(hold: Boolean, x: Int, y: Int)

    /**
     * Taps without cancelling the desired hold state: the implementation interrupts an active
     * hold for the tap and resumes holding afterwards if [setHolding] still requests it.
     */
    fun tapWhileHolding(x: Int, y: Int, durationMs: Long)
}

/** The pipeline's view of the debug overlay. Implementations decide which thread to draw on. */
interface DetectionHudSink {
    fun showMinigame(
        fish: Fish?,
        bar: Bar?,
        notes: List<Note> = emptyList(),
        resonance: Boolean = false,
        soulJudgement: SoulJudgement? = null,
    )

    fun showShake(button: ShakeButton?, blocked: Boolean = false)

    fun clear()
}

/** Injectable time source so the state machine can be tested without a device clock. */
fun interface Clock {
    fun nowMs(): Long
}

/** Production clock backed by the monotonic uptime clock used by the rest of the pipeline. */
object RealClock : Clock {
    override fun nowMs(): Long = SystemClock.elapsedRealtime()
}
