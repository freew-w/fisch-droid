# Ruinous Oath decisions

Living log for the Ruinous Oath rod work. Each entry is a settled decision plus the reason; open
questions are listed separately at the bottom.

## Settled

### D1 — Required scope

Deliver bar tracking at any width/colour, and keep steering when the slash crosses the fish. Do
**not** add Perfect Catch tracking to the pipeline/HUD, and do **not** inject slash gestures: the
slash passive fires automatically.

- Reason: only these behaviours affect the macro. Perfect Catch cannot be re-entered in a minigame
  session, and the bar grows back, so a lost Perfect Catch is not worth state machinery. The user
  explicitly deselected a Perfect Catch state and slash input.

### D2 — Dedicated `RuinousOathDetector`, not a widened generic detector

Add a `RodProfile.RUINOUS_OAUTH` entry with its own analyzer. Keep `MinigameDetector` (generic)
behaviour unchanged. The two detectors intentionally do not share their colour predicates: the
generic detector matches a calibrated colour, while this one needs contrast/red fill and the dark
marker, and sharing would couple unrelated visual rules.

- Reason: widening the generic bar-width window changes false-positive and regression surface for
  every existing rod. The special rod's width-agnostic/contrast bar search is isolated.
- Reuse: the `MAX_MISSED_FRAMES` hold pattern and the track-region pixel copy follow
  `PinionAriaDetector`; neither is a business rule that needs a shared abstraction.

### D3 — The tracked fish is the thin dark marker, not the light-blue icon

The pipeline follows a narrow dark vertical line inside the track (`spec.fishColor`, the default
`#434B5B`). The light-blue fish icon floats above the track and the "Tap & Hold" finger is a
different, lighter blue; neither is tracked. The slash can cover the marker's band rows completely,
in which case the detector holds the previous position for a few frames.

- Reason: the marker is the only fish cue in the scan region; the icon/finger live outside it.
- Evidence: in `slash blocking fish 1/2.jpg` the thin dark line at the fish's x is fully covered by
  the streak; the blue icon remains visible above.

### D4 — Bar width changes continuously; no width prior

Perfect Catch shrinks the bar, and when it breaks the bar grows back gradually. The detector still
measures the fill extent every frame instead of predicting width; a bounded hold covers a sudden
loss.

- Reason: the measured fill is more reliable than a width-window prior, and there is no need to
  model the shrink rate.

### D5 — Bar fill is found by contrast/red, not a fixed colour

Normal fill is off-white (`~#F1F1F1`), progress tints it toward blue-white, and Perfect Catch
tints it red down to `~#EC142C`; in the new dark-blue arena the low-progress fill can also be a
dark warm brown (`~#4C2C30`). Fill is any pixel with `luminance >= 100`, or `luminance >= 40`
and warmer/greener than the blue track (`r-b >= 8 || g-b >= 8`); the dark track stays below that
warmth and the track band is found first. Minimum detected width is `max(12, track.width / 20)`
(the reference narrow bar is 147 px in an 840 px crop, ~17.5 %); fill runs separated by up to
12 empty columns are merged (a slash cut or the bar's centre handle). The gap is counted as empty
columns between fill columns: the old `x - lastHit > 12` comparison only bridged 11, so the 12-px
slash cuts in `fail 2/` truncated the smallest red bar to one of its halves.

- Reason: matching a single RGB value would miss both the alpha/progress tint and the red phase;
  a plain `luminance >= 70` floor missed the dark red/brown fill in the new arena, while an
  unconditional `r >= b - 8` accepted the neutral track (measured 45-52 luminance).

### D6 — Find the dark track band first

The calibrated track includes the fish area above the game's dark bar track. The old arena above
it is bright, but the new arena is dark blue and would pass a plain `luminance < 70` test. A track
pixel is therefore very dark **and** not blue (`luminance <= 55 && b-r <= 40`); a row belongs to
the band when its track-pixel count reaches `max(width / 4, darkestRow / 2)`, and the longest run
of such rows (>= 3) is the band. Bar fill is counted only inside those rows.

- Reason: without the hue check, the dark-blue arena becomes a 90-150 px "band" above the real
  one; the checked reference frames then lose the bar entirely.

### D7 — Fish is found by column counts inside the band

For each column in the band, count pixels within +/-10 per channel of `spec.fishColor`; require
`max(3, bandRows / 4)` matches, merge gaps up to 5 px, reject runs wider than 16 px, and take the
run nearest the last marker (else the strongest). The coordinate is the count-weighted centre.

- Reason: column counts tolerate a thin streak and the marker's soft edges, while a light-blue icon
  or a wide marker-coloured region is rejected by the width limit.

### D8 — Hold bad detections for six frames, then hold the target

`RuinousOathDetector` returns the last bar/fish for `MAX_MISSED_FRAMES = 6` misses (~100 ms at
60 fps), then null. If the fish is still missing, `FishingPipeline` fixes the target at the bar's
centre on the first fish-less frame and returns it until the fish reappears. It does not return the
live bar centre: `BarController` releases on a zero error, so a moving target would drop the hold.

- Reason: a slash can hide the fish marker for longer than six frames; releasing there lets the
  bar drift and breaks Perfect Catch. A fixed target keeps the PD loop holding without a fish
  reading. The detector fallback still covers the short bar dropouts.

### D9 — Control tuning is unchanged

The controller only consumes the bar centre; keep the existing PD gains. Adjust only if device
testing shows oscillation in the narrow phase.

### D10 — Out of scope

Perfect Catch state in the pipeline/HUD, slash gesture injection, and predicting the fish through
a full occlusion. The detector reports the game's own bar width; no extra bar-width control is
required in setup beyond the existing rod-control value (unused by this detector).

## Tests and fixtures

- `RuinousOathDetectorTest` (host JVM) covers synthetic white/tinted/narrow-red/dark-warm bars,
  bright and dark-blue backgrounds, thin slashes, partial coverage, icon rejection, the 6-frame
  hold, and three real reference crops loaded with `javax.imageio.ImageIO`.
- `FishingPipelineTest.ruinousOathHoldsTheBarWhenTheSlashHidesTheFish` covers the fixed-target hold
  after the detector's 6-frame fallback.
- Crops (840x75, from `references/Ruinous Oath/`, track region `(540,840)-(1380,915)`):
  `ruinous-oath-narrow-red.png`, `ruinous-oath-normal.png`, `ruinous-oath-normal-white.png`,
  `ruinous-oath-slash.png` under `app/src/test/resources/`.

## Open questions

None. Device-only checks: confirm the marker's calibrated colour (`Config.fishColor`) is the dark
line, not the blue icon, and confirm the actual minimum bar width on a large track; the 5 % floor
is deliberately below the measured 17.5 % so a narrower late-game bar still passes.
