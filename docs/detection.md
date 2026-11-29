# Detectors and controller

The detail behind `app/src/main/java/io/github/freew_w/fischdroid/detection/` and
`control/BarController.kt`. `AGENTS.md` only keeps the layout and the cross-cutting rules; this file
is the reference for tuning a threshold.

## `CoinsDetector` (calibration-free)

Detects the cream "C$" HUD indicator. Visible means the HUD is showing and the game is **not** in
the minigame.

- Masks the cream `#FFFDE4` fill (+/-12 per channel).
- Scans only the bottom-right ROI (`x, y >= 0.85` of the frame).
- Keeps components 1.8-5.5 % of frame height with glyph aspect 0.30-1.30.
- Accepts the first `C`/`$` pair (combined aspect 0.85-1.60, height ratio <= 1.45, right edge within
  0.8 glyph heights) whose centre is at `x >= 0.93 w`, `y >= 0.88 h`. Only the presence of a pair
  matters, so the search stops at the first candidate that clears every ratio check.
- Colour and ratio tunables are the constants in its companion object.
- Pass the real frame width/height, not `bitmap.width`, which may include row-stride padding.
- While a full-screen overlay hides "C$", the pipeline reads "in minigame", which is accepted.

## `ShakeDetector` (calibration-free)

Finds the "SHAKE" button; returns null for portrait frames.

- Looks for five equal-height white glyphs in a roughly 4:1 row inside a bright ring and dark disk,
  rejecting the jump button's arrow.
- The overlay draws a cyan ring, or a dashed red (`md_error`) ring when the sighting falls inside the
  blocked region.
- `find(IntArray, width, height)` is a pure-JVM entry point for tests.

## `MinigameDetector` (stateful)

Finds the fish marker and the control bar.

- The previous fish/bar positions narrow the next scan range and break ties between candidate bars.
- Samples five rows across the track and takes medians.
- `reset()` is required when stopping or leaving the minigame.
- Inputs come from `DetectionSpec`: track `x1Iter`/`x2Iter`, the five `scanYs`, the expected
  `barWidth` (`track.width * (0.3f + rodControl)`) and `nextBarScanRangeOffset`.

## `BarController` (raw PD)

```
u = positionGain * (fishX - barX) - velocityGain * (barV - fishV)
```

- Defaults are 4.0 and 3.2; switch band 200.
- Holds when `u > switchBand`, or when already holding and `u > -switchBand`.
- 3-sample warm-up; `reset()` on session and minigame transitions.
- No bar smoothing, motion model, or prediction.

## Testing

`ShakeDetector.find(IntArray, width, height)` is pure JVM and testable without Android.
`MinigameDetector` and `CoinsDetector` take `Bitmap`/`ColorUtils` and need a device or Robolectric for
full-frame tests. There are no committed frame fixtures under `app/src/test/resources/`; put new ones
there. Repo-root `Pictures/` is gitignored and may be absent.
