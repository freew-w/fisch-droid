# Automation state machine

The detail behind `automation/FishingPipeline.kt`. `AGENTS.md` keeps only the layout and the
cross-cutting rules; this file is the reference for how a frame turns into input.

## States

`FishingPipeline` is the only place game-state decisions live: `IDLE`, `SEARCHING`, `SHAKING`,
`MINIGAME`. `step(FrameObservation, Settings, nowMs)` is the public, Android-free decision seam
`FishingPipelineTest` drives. Add a mode by adding a `GameState` and a branch in `step`, not by
widening detector types; phase changes go through `resetTransientState()`, the cast/hold point
through `FrameObservation.centerX/centerY`.

## Per-frame flow

`processFrame` asks `CoinsDetector.isVisible` first: cream "C$" visible means **not** in the
minigame.

Outside the minigame `ShakeDetector` is sampled at most every `SHAKE_SCAN_INTERVAL_MS` (50 ms).
The button is cached and re-reported on every frame, so the tap is throttled by the same constant.

- A sighting enters `SHAKING` and taps its centre for `SHAKE_TAP_DURATION_MS` (40 ms). It also
  delays the next cast, because a shake detection counts as an interaction.
- Otherwise the state is `SEARCHING` and the frame centre is pressed for `CAST_DURATION_MS`
  (300 ms) at most once per `CAST_AFTER_MS` (300 ms).

In the minigame the profile's `MinigameAnalyzer` + `RodPolicy` + `BarController` drive
`GestureSink.setHolding` at the frame centre:

- `GENERIC` targets the fish (`FishTarget`).
- `RUINOUS_OAUTH` targets the fish with its own width-agnostic/contrast detector. The analyzer
  holds the last fish/bar for up to 6 missed frames; if the slash still hides the fish,
  `SlashHoldTarget` fixes the target at the bar's centre on the first fish-less frame and returns
  it until the fish reappears, so a hidden marker does not release and let the bar drift (an error
  of 0 releases, so targeting the live bar centre would not hold).
- `PINION_ARIA` targets the lowest detected note (the analyzer reports notes in the lead band above
  the track, or from the top of the frame in Resonance), falls back to the fish, and `NoteFirstTarget`
  holds the bar's current centre in Resonance when no note is visible.
- `BLACK_FAIRY` uses its own detector: the fish is the teal sprite, the bar is the outlined dark
  rectangle on the themed rod, and a Soul Judgement panel/knife/indicator may appear over the same
  frame. Bar steering continues during the QTE; `BlackFairyPolicy.tap` adds one tap when the
  sweeping strip is predicted to reach the knife centre. The panel and indicator are found from the
  frame, with the panel geometry cached for one appearance.

Each rod's target rule, hold state and optional quick tap live in its `RodPolicy`
(`control/RodPolicy.kt`), not in the pipeline: adding a rod is one `RodProfile` entry and one
`Rod(detector, policy)` line in `Orchestrator`. The pipeline calls `targetX` for steering and
`tap` separately, so a quick-time tap does not stop the controller.

`IDLE` (stopped or portrait frame) releases the hold and clears the HUD. Leaving the minigame
resets detectors, rod policies, controller and shake cache and restarts the cast cadence, so a won/lost closing
screen does not swallow the next cast.

## The blocked region

The blocked region is the open-inventory control: the black triangle above the hotbar centre and
the "Touch To Open" label. Its tappable area is larger than the art, so a shake tap near it opens
the inventory and every cast gets swallowed.

A sighting whose centre falls inside `Settings.blockedRegion` is therefore **not tapped** and
**not a shake detection**: it does not move `lastInteractionMs` (the control is permanently on
screen, so delaying would stall the macro), the state stays `SEARCHING`, and the HUD draws the
blocked style. The cast needs no check — the frame centre is far from that corner, and the macro
never uses the in-game cast button.

## Settings snapshot

`Settings`/`Config.snapshot()` is read once per frame, so edits apply live (including `fishColor`
and `rodProfile`) without giving the pipeline a `SharedPreferences` dependency.

A new scalar tunable goes into `Settings`, `Config` and `Config.snapshot()`. A new picked
rectangle also needs a prefix constant and one `var` whose getter/setter go through
`readRegion`/`writeRegion`, writing all four keys together.

Coordinates are calibrated to one landscape screen: `track_*`, `rod_control`,
`position_gain`/`velocity_gain`, `blocked_*`, `fish_color`, edited in the floating configuration
menu. Recalibrate the `Config` defaults for another device; the C$ and shake
detectors are calibration-free.
