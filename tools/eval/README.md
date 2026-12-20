# Offline reference labeler and eval dataset

Builds an offline ground-truth dataset for the fishing-minigame detectors from the reference
clips in `references/`. The labeler is an independent Python implementation: it labels the
visible UI (track band, bar, fish marker, notes, resonance, minigame state) from colour and
shape traits. It does not import or call any app code, so detector changes cannot silently
move the labels.

No OpenCV: frames are decoded through `ffmpeg` pipes and processed with numpy + Pillow.

## Requirements

- Python 3.14 with numpy 2.x and Pillow 13.x
- `ffmpeg` / `ffprobe` on `PATH`
- The reference videos at the paths listed in `common.py` (`VIDEOS`)

## Regenerate

```bash
python3 tools/eval/calibrate.py   # ~2.5 min, writes calibration.json
python3 tools/eval/labeler.py     # ~10 min, writes out/
```

`calibrate.py` decodes 32 evenly spaced probe frames per video, measures the track rect and the
visible bar width, and writes `calibration.json` (checked in). `labeler.py` reads it, samples and
labels every video, saves the selected frames, and writes `labels.json`, overlays and
`out/index.json`. `out/` is gitignored (~4 GB of full-resolution PNGs).

Options:

- `calibrate.py --only SLUG ... --probe N`
- `labeler.py --only SLUG ... --no-overlays --out DIR --tsv-only`

## Output layout

```
tools/eval/
  common.py          video decoding, colour masks, track calibration, drawing helpers
  calibrate.py       track rect + bar width / rodControl calibration
  detectors.py       independent per-rod detectors and per-frame label fields
  labeler.py         frame selection, overlays, labels.json / eval.tsv export
  REVIEW.md          visual sanity pass, labeler fixes, reference-detector notes
  calibration.json   per-video track rect, measured bar width, rodControl
  out/               generated, gitignored
    index.json       per-video metadata, stats, overlay frame list, schema
    eval.tsv         flat export for DetectorReplayEvalTest (see below)
    <slug>/labels.json
    <slug>/frames/frame_<frame:06d>.png     original video frame index in the name
    <slug>/overlays/overlay_<frame:06d>.png  labels drawn on the frame
```

### Videos and sampling

| slug | rod | source | size | fps | sampled every | minigame stride |
|---|---|---|---|---|---|---|
| default-waydroid-long | default UI, Long Rod | `Default UI Rods/waydroid/Long Rod.mp4` | 1920x1080 | 60 | 3 | 1 |
| default-waydroid-nolife | default UI, No-Life Rod | `Default UI Rods/waydroid/No-Life Rod.mp4` | 1920x1080 | 60 | 3 | 1 |
| default-waydroid-depths | default UI, Rod Of The Depths | `Default UI Rods/waydroid/Rod Of The Depths.mp4` | 1920x1080 | 60 | 3 | 1 |
| default-redmi-nolife | default UI, No-Life Rod | `Default UI Rods/redmi/No-Life Rod.mp4` | 1600x720 | 30 | 2 | 1 |
| pinion-waydroid | Pinion Aria | `Pinion Aria/waydroid.mp4` | 1920x1080 | 60 | 3 | 2 |
| pinion-redmi | Pinion Aria | `Pinion Aria/redmi.mp4` | 1600x720 | 30 | 2 | 4 |
| ruinous-waydroid | Ruinous Oath | `Ruinous Oath/waydroid.mp4` | 1920x1080 | 60 | 3 | 1 |
| ruinous-redmi | Ruinous Oath | `Ruinous Oath/redmi.mp4` | 1600x720 | 30 | 2 | 1 |

- A frame is saved when it is a minigame frame and `sampled_index % minigame_stride == 0`, when it
  is the frame immediately before/after a minigame start or end (always, so transitions are
  represented), or when it is a non-minigame frame at `non_minigame_stride`
  (`round(sampled_count / 50)`). `labels.json` lists exactly the frames on disk.
- The minigame strides keep long Pinion clips at roughly 400 frames while still covering the
  whole minigame timeline; `--only ... --no-overlays` plus a larger stride is the knob if a
  smaller subset is wanted.

### Flat export (`out/eval.tsv`)

`labeler.py` also writes `out/eval.tsv`, the 17-column tab-separated flattening consumed by
`DetectorReplayEvalTest` (replays the frames through the real detectors):

```
video  rod  width  height  track_x  track_y  track_w  track_h  rod_control  file
is_minigame  bar_x1  bar_x2  fish_x  resonance  ambiguous  notes
```

`rod_control` is the calibrated value for the default UI and `0` for Pinion/Ruinous; `file` is
relative to `out/`; `notes` is `x,y;x,y` or empty. `labeler.py --tsv-only` rebuilds it from the
existing `labels.json` files.

### Label schema (`out/<slug>/labels.json`)

`{"video": {...metadata...}, "frames": [label, ...]}`; every label has:

| field | meaning |
|---|---|
| `frame` | original video frame index (0-based) |
| `time_s` | `frame / fps` |
| `file` | PNG path relative to `out/<slug>/` |
| `width`, `height` | frame size |
| `is_minigame` | track HUD is present |
| `track` | `{x, y, w, h}` calibrated play field (same for every frame of a video) |
| `bar_x1`, `bar_x2` | visible bar extent in frame pixels, inclusive; `null` if the bar is absent or undetectable |
| `fish_x` | fish-marker centre x in frame pixels; `null` if absent/occluded |
| `notes` | Pinion Aria `[[x, y], ...]` note glyph centres in the actionable band |
| `resonance` | Pinion Aria Resonance state |
| `presence` | fraction of calibrated track pixels matching the rod's HUD mask |
| `top_edge` | fraction of track columns with a sharp colour jump at `track.y` |
| `ambiguous` | `true` if any flag is set; uncertain fields are `null`, never guessed |
| `flags` | list of strings, see below |

### Flags

| flag | meaning |
|---|---|
| `hud_partial` | non-minigame frame with a partially visible HUD (fade in/out) |
| `hud_weak` | minigame frame with weak HUD presence/top edge (fade, glare) |
| `bar_missing` | minigame frame with no bar found |
| `fish_missing` | minigame frame with no fish marker found (occlusion, slash, glare) |
| `hud_offscreen` | minigame phase (C$ HUD hidden) but the track HUD is not at the calibrated rect: the HUD is fading/sliding in or out, or only the "Tap & Hold Anywhere!" prompt is on screen. `bar_x1/bar_x2/fish_x` are `null` |
| `coins_visible` | track HUD is visible but the C$ HUD has already faded back in (outro overlap) |
| `bar_width_off` | measured bar width outside the plausible range (generic: off the calibrated width; Pinion: span outside 8-65% of track width, bar set to `null`; Ruinous: never, its bar shrinks on Perfect Catch) |
| `bar_out_of_track` | bar extends more than 6 px past the calibrated track ends |
| `fish_out_of_track` | fish x outside the calibrated track |
| `slash` | Ruinous Oath slash is present above the track (may hide the marker/bar) |
| `minigame_transition` | this frame's minigame state differs from a neighbouring sampled frame |

`ambiguous` is true whenever any of these flags is set.

## Minigame state

The game hides the cream "C$" money HUD for the whole minigame phase: it disappears just before
the "Tap & Hold Anywhere!" prompt / track HUD appears and returns as the minigame ends. The track
HUD itself animates (fades/slides in and out) around that, so its position alone misses the first
and last frames. The labeler combines both:

- **Track HUD present**: `presence >= 0.5` on the calibrated track interior (share of track
  pixels matching the rod's HUD colour mask: track body, bar fill, marker, arrows; Pinion's mask
  also covers the dim pink/mauve fill states) **and** `top_edge >= 0.35` (share of track columns
  with a sharp colour jump between rows just above the track and rows just inside it; this rejects
  a hotbar panel overlapping the band in non-minigame frames, which has high `presence` but no
  top edge).
- **C$ HUD hidden**: no neutral/cream text pixels in the bottom-right money readout region
  (`x >= 0.915W`, `y >= 0.885H`, luma >= 100, >= 40 pixels). The readout fades, so the test counts
  neutral pale pixels rather than one exact cream colour. Non-minigame frames normally show it.

`is_minigame = track HUD present OR C$ HUD hidden`. Consequences:

- HUD present and C$ hidden: plain minigame frame; bar/fish labelled.
- HUD present and C$ visible: outro overlap; minigame, flagged `coins_visible` (ambiguous).
- HUD not on the calibrated track and C$ hidden: intro/outro/prompt frame; minigame, flagged
  `hud_offscreen` (ambiguous), bar/fish `null` (the HUD is not where the app's calibrated
  detector looks).
- HUD absent and C$ visible: non-minigame. A remaining partial HUD is flagged `hud_partial`.

A track-present minigame frame with `presence < 0.7 or top_edge < 0.4` is also flagged `hud_weak`.

## Calibration

`calibrate.py` decodes 32 evenly spaced probe frames per video and measures:

1. **Track band**: rows where a majority of probe frames have a track-coloured run spanning the
   frame centre (>=30% of width); x extent is the most common per-frame track span (column
   occupancy of the HUD mask inside the band; the bar's cyan end borders and the marker are
   bridged/excluded). The arrow heads outside the track are not part of the rect.
2. **Bar width**: median visible bar extent over HUD probe frames.
3. **rodControl** (default UI only): the value for which the app's formula
   `int(track.width * (0.3 + rodControl) + 1)` reproduces the measured bar width.

| slug | track x, y, w, h | bar width median (min..max in probes) | rodControl | formula width |
|---|---|---|---|---|
| default-waydroid-long | 572, 904, 778, 30 | 155 (137..156) | **-0.102** | 155 |
| default-waydroid-nolife | 572, 902, 778, 34 | 566 (554..566) | **0.427** | 566 |
| default-waydroid-depths | 572, 904, 778, 30 | 349 (337..349) | **0.148** | 349 |
| default-redmi-nolife | 502, 585, 596, 24 | 432 (423..432) | **0.424** | 432 |
| pinion-waydroid | 571, 904, 778, 32 | 267 (bar varies with Control) | n/a | n/a |
| pinion-redmi | 502, 585, 596, 23 | 219 (bar varies with Control) | n/a | n/a |
| ruinous-waydroid | 572, 904, 778, 30 | 293 (bar shrinks on Perfect Catch) | n/a | n/a |
| ruinous-redmi | 502, 585, 596, 23 | 225 (bar shrinks on Perfect Catch) | n/a | n/a |

Notes:

- The track x range is 572..1349 on 1920x1080 and 502..1097 on 1600x720 (Pinion waydroid
  measures 571..1348, one pixel inside the rounded end).
- Track y is the band interior (rows that are track-coloured in a majority of probe frames), so
  it can sit 1-3 px inside the anti-aliased band edge. The labeler scans track interior rows;
  this does not affect the label positions.
- `rodControl` is a dataset-level fit to the bar the game actually draws for that rod; the app
  only uses it for the default UI. No-Life independently calibrates to 0.427 (waydroid) and
  0.424 (redmi), agreeing within a pixel of rounding. The low ends of the probe ranges (e.g.
  137 for Long, 554 for No-Life, 337 for Depths, 423 for redmi) are transition frames with a bar
  growing in; the median uses the steady bar.
- `calibration.json` also stores the per-video bar-width histogram and the probe-frame row votes.

## Per-rod labeler

### Default UI (`generic`)

- **Bar**: interior rows of the track; a column counts as fill when it is bright or warm/tinted on
  >=25% of rows, or (10-25% of rows and >=50% in the middle band of the track) so the anti-aliased
  rounded bar ends are kept while a bright effect crossing the track edge is not. The redmi UI's
  2px warm/green track end cap is explicitly excluded, and the fish marker columns (+/-10 px) are
  cut out so the marker's pale outline cannot extend the bar; gaps up to 24 px bridge the marker
  when it sits inside the bar. The default UI bar has a fixed width per rod, so when the marker
  covered a bar edge the covered edge is rebuilt from the intact edge and the calibrated width.
  A width that differs from the calibrated expected width by more than `max(10 px, 18%)` is
  flagged `bar_width_off`.
- **Fish**: the marker is a thin grey-blue vertical line (~70,73,88, ~7 px wide) with a pale
  outline that overhangs the track by roughly half the track height. Columns are counted over the
  track band plus the overhang; the run with the most marker pixels gives `fish_x` (weighted
  centre). Arrow glyphs inside the bar are lighter grey and do not match.

### Pinion Aria (`pinion`)

- **Fish**: the marker is a cyan-to-purple vertical line. Candidate columns come from cyan
  (top half) and purple (bottom half) pixels; because the bar's cyan/purple end borders can match
  those colours, candidates are scored by the per-column overhang in the rows above and below the
  bar pill (`y-18..y-9` and `y+h+9..y+h+18`), where only the marker extends. A marker crosses the
  pill so it overhangs on both sides; a bar end border only has one-sided glow. The score is
  `min(above, below)` per column, which also stops a wide border run outscoring the thinner
  marker. The best candidate needs score >= 0.4 and a strictly higher score than the runner-up,
  otherwise `fish_x` is `null` + `fish_missing`.
- **Bar**: the pill is taller than the track, so its cyan top/bottom border sits in the rows just
  above/below the band and spans the pill's width. The labeler scans those rows and takes the
  longest border-coloured run (row by row, gap 22 bridges a marker/note cut, the fish marker
  columns (+/-8 px) are cut out). The pill's vertical end-border columns inside the band (cyan
  or purple; fish columns cut out, only thin 2-16 px groups count) are the cross-check: when one
  agrees with the horizontal run it refines that edge to the true border, and if both ends
  disagree the vertical span wins (a horizontal row may have caught only a fill highlight). A
  span outside 8-65% of track width is rejected as `bar_width_off` with `bar_x1/bar_x2 = null`.
- **Notes**: bright periwinkle glyph blobs within the track x range in the actionable band
  (`track.y - 0.70*frame_height .. track.y - 0.075*frame_height`, or `0 .. track.y - 0.16*frame_height`
  in Resonance), grouped by column occupancy into 8..96 px wide glyphs; `[x, y]` is the glyph
  centroid. Multi-note glyphs may be reported as one entry per note head.
- **Resonance**: mean colour of the bottom band below the track (10-90% x, `max(track.y+h+h/2,
  0.86H) .. 0.97H`) has `B > 100`, `R > 55`, `B-R > 20`, `B > G` (the purple Resonance glow).

### Ruinous Oath (`ruinous`)

- **Bar**: interior rows; a column is fill when at least half its rows are bright or warm/green
  (white, red, brown, green, dark Perfect-Catch red). The redmi UI's 2px brown/green track end
  cap is excluded. Runs are merged across up to 12 px (slash cut, marker, centre handle); runs
  narrower than `max(12, w/20)` are ignored and the longest is the bar. Bar width is not
  validated because Perfect Catch shrinks the bar.
- **Fish**: same grey-blue marker as the default UI (`fish_x` weighted centre). When the slash
  covers the marker, `fish_x` is `null` + `fish_missing`.
- **Slash**: dark-red pixels (`35 <= R <= 150`, `R-G >= 25`, `R-B >= 12`, luma <= 100) in the
  band above the track (`track.y - 0.16H .. track.y - 10`, the 10 px margin excludes the bar's
  top overhang). Two or more such pixels set `slash`; inspected frames show a slash with as few
  as 2 red pixels, while slash-free frames have none. Slash frames are always `ambiguous`, even
  when the marker is still found.

## Visual sanity pass

The overlays were reviewed by eye for both resolutions and all three rod UIs; what was checked,
the mistakes found and fixed, and a note on the reference `CoinsDetector` are in
[REVIEW.md](REVIEW.md).

## Current dataset stats

| slug | saved frames | minigame | non-minigame | ambiguous | notes/resonance frames | slash frames | bar missing | fish missing |
|---|---|---|---|---|---|---|---|---|
| default-waydroid-long | 285 | 283 | 2 | 5 (2%) | - | - | 0 | 0 |
| default-waydroid-nolife | 224 | 219 | 5 | 5 (2%) | - | - | 0 | 0 |
| default-waydroid-depths | 486 | 482 | 4 | 17 (3%) | - | - | 0 | 0 |
| default-redmi-nolife | 116 | 97 | 19 | 14 (12%) | - | - | 0 | 0 |
| pinion-waydroid | 488 | 477 | 11 | 37 (8%) | 343 / 65 | - | 5 | 0 |
| pinion-redmi | 400 | 384 | 16 | 59 (15%) | 217 / 43 | - | 8 | 4 |
| ruinous-waydroid | 327 | 316 | 11 | 146 (45%) | - | 126 | 0 | 38 |
| ruinous-redmi | 298 | 287 | 11 | 152 (51%) | - | 119 | 0 | 42 |

Ruinous is ambiguous mostly because its slash passive is on for ~40% of minigame frames; the
marker is still labelled in most of those. Every `fish_missing`/`bar_missing` frame is
`ambiguous: true`. `bar_missing` here counts minigame frames with no bar; for Pinion it includes
`bar_width_off` frames where the span was rejected. The default-UI videos have no missing bar or
fish labels; their ambiguity is transitions, `hud_offscreen` and `coins_visible`.

## Known limitations

- Track x/y can be 1-3 px off the anti-aliased band edge (see Calibration).
- Pinion's bar width varies with the rod's Control stat, so there is no `rodControl` for it; at
  the first frames of a minigame the pill can be in a grow-in animation and reads narrower (those
  frames are `minigame_transition`). Pinion bar edges are the pill's border columns; in dim-border
  / in-band grow states the label can differ from the visible fill edge by a few px and the frame
  is flagged `hud_weak`/`bar_missing`/`bar_width_off` (ambiguous) rather than guessed.
- The minigame-phase test uses C$ HUD visibility in the bottom-right corner. A full-screen UI that
  hides C$ outside the minigame would read as minigame, exactly as the app's C$ detector does; no
  such frame was found in the inspected clips. `hud_offscreen` frames have no bar/fish labels by
  construction (the HUD is not at the calibrated rect).
- Pinion notes are only those inside the actionable lead band the app relates to, not every
  music note on screen; in Resonance the band is above the track. A multi-head glyph can yield
  one entry per note head.
- Resonance is a colour heuristic on the bottom band; a fade or flash could mislabel it.
- Ruinous `slash` is an occlusion warning, not an occlusion mask: some slash frames still report
  a fish/bar, and a frame where the slash is almost entirely dark outline can be flagged late
  (the 2-pixel threshold was chosen from inspected frames).
- No motion-blur / roll detection; an obscured or colour-shifted marker becomes `null` +
  `fish_missing` rather than being interpolated.
- `out/` holds only the selected subset of sampled frames; use `labeler.py` with a different
  `minigame_stride` in `common.py` if denser coverage is needed.
- The `C$` HUD indicator and the SHAKE button are not labelled (this dataset targets the track,
  bar, fish and Pinion notes/resonance).
