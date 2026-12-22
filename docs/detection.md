# Detectors and controller

The detail behind `app/src/main/java/io/github/freew_w/fischdroid/detection/` and
`control/BarController.kt`. `AGENTS.md` only keeps the layout and the cross-cutting rules; this file
is the reference for tuning a threshold.

## `CoinsDetector` (calibration-free)

Detects the cream "C$" HUD indicator. Visible means the HUD is showing and the game is **not** in
the minigame.

- Masks the cream `#FFFDE4` fill (+/-12 per channel).
- Scans only the bottom-right ROI (`x >= 0.90 w`, `y >= 0.85 h`).
- Keeps components 1.4-5.5 % of frame height with glyph aspect 0.30-1.30; the 1.4 % floor
  admits the ~11 px C$ glyphs at 720p, which the old 1.8 % floor rejected.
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

## `FramePixels` (capture buffer)

Every detector receives a `FramePixels`: the whole frame copied once from the `ImageReader` plane
into an `IntArray` whose words are native RGBA_8888 order (`0xAABBGGRR`; red in the low byte,
`redOf`/`greenOf`/`blueOf` helpers). The copy is a bulk `IntBuffer` memcpy (~1.5 ms for 720p, 2.5 ms
for 1080p); `Bitmap.getPixels` and per-pixel `ByteBuffer` loops were 20-50x slower on the test
devices. `FramePixels.readPlane` keeps row-stride padding out of the visible width and has a
byte-wise fallback for unusual plane geometries; `copyRegion` copies packed ROI rows for detectors
that keep a local array.

## `MinigameDetector` (stateful, generic)

Finds the fish marker and the control bar for the default rods.

- Scans the whole calibrated track width on every row of `spec.scanYs`; the old previous-position
  scan windows lost the bar at the window boundary and the fish when it moved faster than 20 px per
  frame. The previous fish/bar positions only break ties and choose between fish-coloured runs.
- Bar edges are adjacent-pixel colour transitions measured with a squared RGB distance
  (`EDGE_DISTANCE_SQ`) instead of `ColorUtils.RGBToLAB` per pair; the bar is the edge pair whose
  width is within `WIDTH_TOLERANCE` of `spec.barWidth` and whose centre is brightest/closest to the
  previous bar. The reported extent is the median measured edge pair (`Bar(x1, x2)`), not a
  reconstructed fixed width.
- Fish: the centre of the run of `spec.fishColor` +/-5 pixels with the best
  `length * 2 - distanceFromPrevious` score (longest run on the first frame).
- Samples five rows across the track and takes medians.
- `reset()` is required when stopping or leaving the minigame.
- Inputs come from `DetectionSpec`: track `x1Iter`/`x2Iter`, the five `scanYs` and the expected
  `barWidth` (`track.width * (0.3f + rodControl)`).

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
  notes and the fish pill do not widen it. Red flash: `r > 180 && r-g > 55 && r-b > 50`. A result
  narrower than `max(16, track.width / 8)` is rejected and falls back to the held bar, so a few
  bright fill columns passing the border test cannot become a 2 px bar.
- Notes: brighter periwinkle glyphs (`b > 235 && g > 185 && r > 155 && b-r > 35 && b-g > 20`) in
  the band `track.y - 0.70h .. track.y - 0.075h`, grouped into glyph runs of at least
  `max(8, w/160)` and at most `max(48, w/16)` px. The band is sampled every
  `max(1, h/270)` pixels in both axes (4 px at 1080p, 2 px at 720p) and read directly from
  `FramePixels`; run widths are pixel distances, and the merge gap is at least one sampling step
  (`max(step, max(2, w/480))`) so sampled columns of one glyph stay in one run. The band excludes
  the bird directly above the track and starts high enough for a far-side note but not so high that
  the macro abandons the fish for notes that are still far away. In Resonance the top edge is `0`
  and the bottom edge rises to `track.y - 0.16h`, so notes are taken as soon as they appear while
  the bird's static decorative notes are ignored.
- The detector copies only the track ROI (plus the gradient-fish headroom above it) into a reusable
  array; note and resonance bands are read straight from `FramePixels` with its row stride.
- Resonance: mean of the bottom band (`10-90%` x, `86-97%` y, below the track) has `avgB > 95`,
  `avgR > 50`, `avgB - avgR > 20` and `avgB > avgG`.
- The note-band fractions and the HUD lane live in `MinigameLayout`, shared with the overlay. The
  HUD draws notes as x-only ticks on its lane above the track, never at their real band position,
  so the captured overlay cannot paint over the glyphs the detector reads. It puts the `RESONANCE`
  label just right of the track, vertically centred on it, when the state is detected.

## `RuinousOathDetector` (stateful, special rod)

Selected with `RodProfile.RUINOUS_OAUTH`. Its Perfect Catch shrinks the bar and tints it red, and
its slash passive crosses the fish marker, so neither the fixed-width edge pairing nor the five-row
fish scan of `MinigameDetector` can be used.

- Bar: finds the dark track band first. A track pixel is very dark and not blue
  (`luminance <= 55 && b-r <= 40`), which keeps the dark-blue arena out; a row belongs to the band
  when its track-pixel count is at least `max(width / 4, darkestRow / 2)`, and the longest run of
  such rows (at least 3) wins. Then it counts fill columns only inside those rows. Fill is either
  bright (`luminance >= 100`) or darker but warmer/greener than the blue track
  (`luminance >= 40 && (r-b >= 8 || g-b >= 8)`); this covers white, translucent/progress-tinted,
  brown and deep Perfect Catch red fills without a fixed colour. A column must be fill for at
  least half the band rows. Fill runs separated by up to 12 empty columns are merged (a slash cut
  or the bar's centre handle), and runs narrower than `max(12, track.width / 20)` are ignored. The
  bar's extent is the run's `min..max`.
- Fish: the thin dark blue-grey vertical marker, counted over the band rows. The pixel must be
  within 20 per channel of `spec.fishColor`, have luminance 45-105 and be bluer than red by at least
  5; the wider window covers the marker darkening when it crosses a bright bar, while luminance and
  blueness reject dark warm bar fills and the track-end arrows. A column must match for at least
  `max(3, bandRows / 4)` rows; runs are merged across gaps up to 5 px, runs narrower than 2 px (the
  1 px pale track-border lines) or wider than 16 px are rejected, and the run nearest the previous
  marker is used (otherwise the strongest one). The coordinate is the count-weighted centre.
- Both use `MAX_MISSED_FRAMES = 6` (about 100 ms at 60 fps) to return the last position through a
  detection dropout, then return null. Because a slash can hide the fish marker for longer, the
  pipeline keeps a fixed bar-centre target while `fish == null` (see `docs/pipeline.md`).
  `reset()` clears the held positions.
- `detectPixels(IntArray, width, height, DetectionSpec)` is the pure-JVM entry point; it takes a
track-local image and returns track-local coordinates. `detect(bitmap, spec)` copies only the
clamped track region and offsets the result back to frame coordinates.
- The light-blue fish icon above the track and the "Tap & Hold" finger are not detector inputs.

## `BarController` (raw PD)

```
u = positionGain * (targetX - barX) - velocityGain * (barV - targetV)
```

The pipeline chooses `targetX`: the fish for `GENERIC` and `RUINOUS_OAUTH`; the lowest note, else
the fish, else the bar's current centre in Resonance for `PINION_ARIA`. `decide(targetX, ...)`
resets the target velocity when the target jumps more than `track.width * 0.05`, so switching from
a fish to a note is displacement, not a derivative spike.

- Defaults are 1.0 and 0.5.
- Holds when `u > 0`, releases otherwise; no switching band or hysteresis.
- 2-sample warm-up (the first sample only records positions); `reset()` on session and minigame transitions.
- No bar smoothing, motion model, or prediction.

## Testing

All detectors are pure JVM over `FramePixels`; `ShakeDetector.find(IntArray, width, height)` and
`RuinousOathDetector.detectPixels(...)` are also direct array entry points. `FramePixels.fromBitmap`
(Android only) packs a `Bitmap` for instrumented tests/benchmarks. Committed frame fixtures live
under `app/src/test/resources/` (the Ruinous Oath crops are read with `javax.imageio.ImageIO`); put
new ones there. `tools/eval/` extracts auto-labelled reference frames from `references/`, and
`DetectorReplayEvalTest` replays them through the real detectors when `tools/eval/out/` exists
(skipped otherwise). `tools/bench/` measures per-stage timings on a connected device.
