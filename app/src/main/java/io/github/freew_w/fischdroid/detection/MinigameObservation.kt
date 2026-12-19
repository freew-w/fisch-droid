package io.github.freew_w.fischdroid.detection

/**
 * Everything one minigame analyzer can report for a frame.
 *
 * The generic analyzer fills only [fish] and [bar]; a dedicated special-rod analyzer may also
 * report [notes] and [resonance]. Keeping one shape means the pipeline and HUD do not grow a new
 * branch for every special rod.
 */
data class MinigameObservation(
    val fish: Fish? = null,
    val bar: Bar? = null,
    val notes: List<Note> = emptyList(),
    val resonance: Boolean = false,
    val soulJudgement: SoulJudgement? = null,
)
