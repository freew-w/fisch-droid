package io.github.freew_w.fischdroid.detection

/**
 * Ports for the independent visual checks. The automation pipeline depends on these interfaces,
 * not on the concrete implementations, so a new detector can be swapped in (or a fake used in
 * tests) without touching the state machine.
 */

/** Finds the minigame state inside the calibrated track. Stateful; call [reset]. */
interface MinigameAnalyzer {
    fun detect(frame: FramePixels, spec: DetectionSpec): MinigameObservation

    /** Forgets the previous frame's positions. Call when automation stops or leaves the minigame. */
    fun reset()
}

/** Reports whether the cream "C$" HUD indicator is visible (i.e. the game is *not* in the minigame). */
interface CoinsAnalyzer {
    fun isVisible(frame: FramePixels): Boolean
}

/** Finds the "SHAKE" button. Returns null for portrait frames and frames without the button. */
interface ShakeAnalyzer {
    fun find(frame: FramePixels): ShakeButton?
}
