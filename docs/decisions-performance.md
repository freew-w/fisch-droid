# Performance and detection decisions

Living log for the speed / accuracy work. Each entry is a settled decision plus the reason; open
questions are listed separately at the bottom.

## Settled

### D1 — The goal is reaction latency to fish movement

Optimise the delay from a frame reaching the app to the bar responding to fish movement, so bar
tracking in the minigame improves. Tracking is currently acceptable on WayDroid and visibly worse on
the Redmi 13C. Success must be measured (frame delivery rate,per-frame detection time, end-to-end
decision-to-gesture latency), not judged by feel.

### D2 — Target devices

WayDroid (1920x1080, 60 fps, Android 13, x86_64) and Redmi 13C (`23108RN04Y`, 720x1600 portrait /
1600x720 landscape, 30-40 fps, Android 13, mt6768). Both are reachable over `adb` on this machine.
Lower-end (Redmi 13C) is the acceptance target; WayDroid must not regress.

### D3 — Accuracy priorities by impact

Bar edges are the must-have: a wrong bar edge breaks fish catching. Fish marker missing or hidden by
the Ruinous Oath slash is acceptable if the bar holds still. Rod-specific elements (e.g. Pinion Aria
notes) are lower priority: missing them only lowers reward, not the catch. Target: detection never
misses bar or fish under any rod UI.

### D4 — No OpenCV by default

OpenCV is acceptable only if it demonstrably improves speed/accuracy after measurement; a
pure-Kotlin implementation that is faster and more accurate wins. No native dependency for its own
sake.

### D5 — Restructuring is allowed below the architecture line

Duplicated mask/run-scan logic across detectors, full-frame work in the capture-to-pipeline path, and
dead code may be restructured or removed. Ports, the pipeline state-machine boundary, and the rules
documented in `docs/` stay.

### D6 — Black Fairy is out of scope for now

Its detector lives on another branch pending tester verification (no rod owned).

### D7 — "Custom UI" means non-default rod UI; manual track calibration stays

Custom UI covers rod-specific visuals: default UI (white bar when overlapping the fish, red-to-green
tint by progress when not), Pinion Aria's differently coloured bar/fish/track, Ruinous Oath's
slash/red bar/dark arena, notes/resonance. It does not mean player-level UI themes. Auto-locating the
track is a separate later feature; the picked `track_*` region stays manual for now.

### D8 — Control loop and gesture timing are in scope

May change `BarController` (time-scaled gains, prediction, target smoothing, frame-rate
independence), detection scheduling, and gesture dispatch timing, as well as detection speed.

### D9 — Device measurement on demand

Both devices may be installed/run/measured (debug-only timing path, removable or gated before
merging). Game control over adb is awkward; before any test that needs the game scene, tell the user
which scene/rod/UI is needed so they can set it up. Benchmarks that do not need the game (synthetic
or reference-frame replay) should be used where possible.

### D10 — Keep the current architecture for now

No speculative feature contract or redesign now: do the optimization, refactor when the first real
future feature (likely nuke) arrives. The user expects those features to run concurrently with the
fishing loop, but their exact interaction is not yet defined and must not drive premature
abstractions.

### D11 — Capture-path changes allowed, decided by measurement

ROI-only reading, downscaled detection, pixel format, or bypassing the full-frame Bitmap copy are
permitted if accuracy targets hold, including at Redmi scale.

### D12 — Future features run between fishing minigames

Auto aquarium runs hourly between fishing minigames; auto totem and auto nuke run detection between
each fishing minigame to decide whether to act. They are not simultaneous action features with the
fishing loop in the current plan.

### D13 — Debug/androidTest benchmark harness approved

Add a test-only harness that replays reference frames pushed to the device and reports per-stage
timings on both Redmi and WayDroid, without controlling the game. Real-game scenes remain final
validation and will be requested on demand.

### D14 — Redmi-scale references provided

Redmi 1600x720 @ 30 fps recordings per rod are now in `references/` (Default UI No-Life,
Pinion Aria, Ruinous Oath), alongside the 1920x1080 @ 60 fps WayDroid ones. Both scales are part of
the accuracy set.

### D15 — Labels auto-generated, acceptance from measured baseline

Labels (bar edge, fish x, notes, etc.) will be auto-generated from the reference videos with a
visual spot-check of a sample rather than full manual review. Acceptance thresholds are set from the
measured baseline, not guessed.

## Open questions

None blocking. Specific acceptance numbers will be proposed once the baseline benchmark has run.

## Implementation round 1 (measured)

### D16 — Capture copies the plane into a packed `FramePixels` buffer

`ScreenCaptureService` bulk-copies the `ImageReader` RGBA_8888 plane into a reused
`FramePixels` `IntArray` (`0xAABBGGRR` word order, row stride aware) and hands it to
`Orchestrator.processFrame(frame)`. Detectors index that array or copy only their ROI.
Reason: `Bitmap.getPixels` (44-87 ms full frame) and per-pixel `ByteBuffer` loops (65-130 ms)
dominated every detector; the bulk `IntBuffer` copy is 1.3 ms (Redmi 720p) / 0.76 ms (Waydroid
1080p). Picker frames are still produced from the plane only when a picker requests one. No OpenCV.

### D17 — Generic detector: full-track scan, no LAB conversion, measured bar edges

`MinigameDetector` scans the whole calibrated track each frame (removing the previous-position
scan windows that lost the fish/bar when moving fast or near the window boundary), replaces
`ColorUtils.RGBToLAB` per pixel pair with a squared RGB edge distance, scores bar candidates by
the mean luminance across the span (a spurious marker-to-arrow pair crosses dark track), and
reports the median measured edge pair instead of reconstructing `Bar(center ± barWidth/2)`.

### D18 — Pinion Aria: ROI scans, sampled note band, narrower bar guard

The detector no longer copies the full frame: the track ROI is copied once, the note band and
resonance strip are read directly from `FramePixels` with stride. Notes are sampled every
`max(1, h/270)` px, run widths are pixel distances, the merge gap is at least one sampling step,
and the minimum width (`max(8, w/160)`) admits the ~20 px 1080p glyphs. A bar narrower than
`max(16, track.width / 8)` falls back to the held bar instead of reporting a few fill columns as
the bar. Bar edges are still the pale-cyan border / red-flash column count (the alternative
fill-mask prototype did not generalise across the muted-red and pink fill states).

### D19 — Ruinous Oath: wider marker window, blueness and width filters

The fish marker darkens when it crosses a bright bar (~`#3B3746` vs `#434B5B`), and the 1 px
pale track border matched the old exact colour. The marker window is now ±20 per channel with
luminance 45-105 and `b-r >= 5`, and runs must be 2-16 px wide. Verified on the regenerated
labels: Waydroid fish/bar 100 %, Redmi fish 98.6 % / bar 97.8 % (remaining frames are occluded
by the dark cloud/large ring).

### D20 — ShakeDetector: inline white test, no row subsampling

Row subsampling (every 2nd row) split thin glyph strokes and broke detection; it was reverted
and covered by `ShakeDetectorTest`. The row scan now tests the packed channels inline (no
per-pixel helper calls), cutting Redmi 720p shake scan from 12 ms to 6.3 ms. Detection works on
the clean redmi/waydroid SHAKE captures (no Roblox accessibility outline); the earlier fixture
with the blue keyboard-focus outline was replaced.

### D21 — Coins ROI and height floor

ROI is `x >= 0.90 w, y >= 0.85 h` (was 0.85 square) and the minimum glyph height is 1.4 % of
frame height (was 1.8 %, which rejected the ~11 px 720p C$ glyphs). Remaining coins mismatches
(1-5 per video) are frames where the C$ readout is mid-fade; those frames are labelled HUD
transition/ambiguous by the labeller.

### D22 — Accuracy / timing verification

Labels: `tools/eval/` regenerated after fixing label bugs (minigame classification, bar edges at
track ends and fish-marker overlaps, fish labels). `DetectorReplayEvalTest` replays 2,624
labelled frames through the real detectors (parallel per video); `tools/bench/` re-measures the
stages on both devices. Verified results (p50, native resolution):

| Stage | Redmi 13C 1600x720 before → after | Waydroid 1920x1080 before → after |
| --- | --- | --- |
| `coins.isVisible` | 1.69 → 0.60 ms | 1.31 → 0.23 ms |
| `detect.MinigameDetector` | 11.75 → 0.52 ms | 3.74 → 0.10 ms |
| `detect.PinionAriaDetector` | 52.78 → 3.17 ms | 46.88 → 0.65 ms |
| `detect.RuinousOathDetector` | 1.55 → 1.81 ms | 1.08 → 0.66 ms |
| `shake.find` (outside minigame) | 63.83 → 6.47 ms | 67.71 → 7.65 ms |
| `pipeline.processFrame` (minigame frames) | 12.60 → 2.61 ms | 4.83 → 0.46 ms |
| capture copy (`plane.intCopy`) | 0.62 → 1.32 ms | 0.51 → 0.76 ms |

Note: the Waydroid baseline was measured while the label-extraction job was using the host CPU
(Waydroid is a VM on the same laptop), so its earlier numbers were inflated; Redmi is a physical
device and is the reliable comparison. The new Redmi pipeline leaves >30 ms of the 33 ms frame
budget free for capture/gesture/display latency on every rod.

Accuracy after the final detector changes (4 px edge/fish tolerance; ambiguous frames excluded):
- Generic (4 videos): bar 98.6-100 % (two marginal frames remain in Long Rod, one miss), fish 100 %.
- Pinion Aria: bar 94.8 % / 88.1 %, fish 95.5 % / 96.4 %, notes 338/340 and 212/217, resonance 100 %.
  Remaining bar mismatches are soft-edge definitions and occluded edges (5-55 px on a handful of
  frames); the gross 2-6 px "bars" are now rejected via the minimum-width fallback.
- Ruinous Oath: bar 100 % / 97.8 %, fish 100 % / 98.6 %.

Not done in this round: controller prediction/latency compensation and real in-game timing; those
need a scene from the user on the Redmi. Open follow-up: a small cast of remaining Pinion edge
cases (occluded border, ~5-15 px) if in-game testing shows they matter.


## Implementation round 2 (controller)

### D23 — Missing-fish hold for every fish-target rod

`FishTarget` now holds the bar at its current centre on the first fish-less frame and keeps that
fixed target until the fish reappears; `SlashHoldTarget` was folded into it, so `GENERIC` and
`RUINOUS_OAUTH` share the rule. Reason: a single missed fish frame used to null the target, which
made the pipeline release the hold and let the bar drift; the desired behaviour when the fish
marker is hidden is to keep the bar still. `NoteFirstTarget` keeps the Pinion's Aria note/resonance
rule unchanged.

### D24 — Controller warm-up shortened to two samples

`BarController.MIN_SAMPLES` is 2: the first sample only records positions and the first decision
comes from the second sample (previously three). Reason: remove one frame of start-up delay. The
in-game effect is limited because the minigame has roughly 1.4 s of lock-up at the start (the track
slides in and the fish/bar are pinned to the centre before control matters), but it costs nothing.
Target look-ahead, velocity smoothing and gesture-gap handling remain open.
