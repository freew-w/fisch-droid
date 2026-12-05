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

## `MinigameDetector` (stateful, generic)

Finds the fish marker and the control bar for the default rods.

- The previous fish/bar positions narrow the next scan range and break ties between candidate bars.
- Samples five rows across the track and takes medians.
- `reset()` is required when stopping or leaving the minigame.
- Inputs come from `DetectionSpec`: track `x1Iter`/`x2Iter`, the five `scanYs`, the expected
  `barWidth` (`track.width * (0.3f + rodControl)`) and `nextBarScanRangeOffset`.

## `PinionAriaDetector` (stateful, special rod)

Selected with `RodProfile.PINION_ARIA`; its bar width changes with Control, so it cannot use the
fixed-width edge pairing.

- Fish: first a strict saturated-cyan column mask in the track (the marker's top); its lower half
  fades to purple, so the column threshold is `track.height / 8`; the strongest run no wider than
  `track.width / 20` (minimum 8 px) is the marker; wider cyan runs are the bar fill or a note. If
  that finds nothing (e.g. the calibrated track starts below the cyan tip), a fallback
  finds continuous high-blue runs per column and scores each by the green difference between its
  first and last three pixels. A run needs a gradient of at least 22 and a score of 500; the marker's
  cyan-to-purple run scores ~3000, while the flat track/bar fill, the weak bar border and flat notes
  are rejected. The run is measured wherever it sits in the column, so a loosely calibrated track
  region with extra space above the track does not hide it.
- Bar: scans `track.y + 3 .. track.y + track.height - 6` and counts pale-cyan border or red-flash
  columns. Columns present for at least two-thirds of the rows are the bar's extent, so floating
  notes and the fish pill do not widen it. Red flash: `r > 180 && r-g > 55 && r-b > 50`.
- Notes: brighter periwinkle glyphs (`b > 235 && g > 185 && r > 155 && b-r > 35 && b-g > 20`) in
  the band `track.y - 0.70h .. track.y - 0.075h`, grouped into 8-96 px-wide glyphs. The band
  excludes the bird directly above the track and starts high enough for a far-side note but not so
  high that the macro abandons the fish for notes that are still far away. In Resonance the top
  edge is `0` and the bottom edge rises to `track.y - 0.16h`, so notes are taken as soon as they
  appear while the bird's static decorative notes are ignored.
- Resonance: mean of the bottom band (`10-90%` x, `86-97%` y, below the track) has `avgB > 95`,
  `avgR > 50`, `avgB - avgR > 20` and `avgB > avgG`.
- The HUD draws notes as filled primary dots with `on-primary` outlines at their real frame
  coordinates and puts the `RESONANCE` label just right of the track, vertically centred on it,
  when the state is detected.

## `BarController` (raw PD)

```
u = positionGain * (targetX - barX) - velocityGain * (barV - targetV)
```

The pipeline chooses `targetX`: the fish for `GENERIC`; the lowest note, else the fish, else the
bar's current centre in Resonance for `PINION_ARIA`. `decide(targetX, ...)` resets the target velocity when the
target jumps more than `track.width * 0.05`, so switching from a fish to a note is displacement,
not a derivative spike.

- Defaults are 1.0 and 0.5.
- Holds when `u > 0`, releases otherwise; no switching band or hysteresis.
- 3-sample warm-up; `reset()` on session and minigame transitions.
- No bar smoothing, motion model, or prediction.

## Testing

`ShakeDetector.find(IntArray, width, height)` is pure JVM and testable without Android.
`MinigameDetector`, `PinionAriaDetector` and `CoinsDetector` take `Bitmap`/`ColorUtils` and need a
device or Robolectric for full-frame tests. There are no committed frame fixtures under `app/src/test/resources/`; put new ones
there. Repo-root `Pictures/` is gitignored and may be absent.
