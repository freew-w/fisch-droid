package io.github.freew_w.fischdroid.config

/**
 * Which minigame detector/controller policy the pipeline uses.
 *
 * Add an entry here and a matching analyzer in `Orchestrator` when a rod needs special handling;
 * [GENERIC] stays the default so existing installs keep the old behaviour.
 */
enum class RodProfile {
    GENERIC,
    PINION_ARIA,
    RUINOUS_OAUTH,
    BLACK_FAIRY,
}
