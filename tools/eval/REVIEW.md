# Labeler review notes

## Visual sanity pass

Overlays in `out/<slug>/overlays/` were reviewed with the image viewer for both resolutions and
all three rod UIs, including minigame, non-minigame, transition and ambiguous frames:

- default waydroid Long / No-Life / Depths and redmi No-Life: white and green-tinted bars, bar
  edges, fish markers, and the redmi hotbar-only frames (no track HUD) are classified non-minigame.
- Pinion waydroid / redmi: pill bar edges in bright and dim border states, marker, single and
  multi-note glyphs, Resonance frames, and the `hud_weak` / `bar_missing` frames.
- Ruinous waydroid / redmi: white, pink, red, brown and Perfect-Catch-shrunk bars, markers,
  slash frames (marker visible and occluded), transition frames.

Mistakes found and fixed during that pass:

1. Luminance overflowed `int16` in the first prototype; all masks now compute in `int32`.
2. Generic bar fill missed the dark green/olive tinted bar (`#...` olive); the fill mask now
   includes warm/green fills down to luma 35.
3. Pinion fish detection was fooled by the bar's cyan/purple end borders; switched to the
   overhang-scored candidate selection described above.
4. Pinion bar detection by fill brightness failed across its bright/dim/mauve states; switched to
   pill-border runs plus vertical end borders.
5. Ruinous slash detection initially fired on the pink/red bar itself and missed faint slashes;
   the region now excludes the bar overhang and the threshold was set from inspected frames.
6. Non-minigame redmi frames with only the hotbar overlapping the track had `presence` ~0.75;
   the `top_edge` test was added to separate them.

A second review after replaying the real detectors against the labels found and fixed:

7. **Minigame state around transitions**: the track HUD fades/slides in a little after the C$ HUD
   disappears and fades out before C$ returns. Frames whose track/bar was visible but displaced
   (e.g. default-redmi frame 36, default-waydroid-depths frames 30/54, ruinous-redmi frames
   42/56/672/678, pinion-waydroid frames 1008/1944) were labelled non-minigame. The C$ HUD test
   now marks the whole C$ hidden phase as minigame: intro/outro/prompt frames become
   `is_minigame: true` with `hud_offscreen` + `ambiguous` and null bar/fish, and track-visible
   frames where C$ is already returning get `coins_visible` + `ambiguous`.
   Frames with the C$ HUD visible plus the hotbar or a catch-result screen (e.g. ruinous-redmi
   frame 0, pinion-redmi frames 0/340) are correctly non-minigame; see the note on the reference
   C$ detector below.
8. **Generic bar left/right edge**: the redmi UI's 2px warm/green track end cap was being counted
   as bar fill (default-redmi frames 108/110/118/124 had `bar_x1 = 502`; frames 144..210 had
   `bar_x2 = 1097`). It is now excluded, so those read `bar_x1 = 510/511/516/510` and the true
   fill ends (e.g. 1081/1085/1086); every redmi generic bar is now 431-432 px (expected 432).
9. **Generic depths edge**: default-waydroid-depths frames 435/438/441 had `bar_x1 = 834`, a
   diagonal white effect crossing the track edge; the fill-column rule and fish cut-out now give
   847/860/876 (true fill starts 847/860/874; the 2 px on 441 is anti-aliasing at the rounded
   end). A white streak alone cannot make a column fill.
10. **Pinion bar vs fish marker**: pinion-waydroid frame 24 included the marker columns in the
    bar (old label `bar = (807, 1065)`); with the marker cut out of both the horizontal border
    run and the vertical end-border groups the bar reads `(805, 1044)`, matching the visible pill
    border. The vertical end-border cross-check also fixed the pill ends in dim-border states.
11. **Pinion fish**: the overhang score had picked wide bar-end borders over the thinner marker
    in some frames (pinion-redmi frame 384 was `fish_x = 716`); the per-column
    `min(above, below)` score gives `fish_x = 800`, where the cyan-to-purple line sits.
12. **Ruinous fish**: ruinous-waydroid frame 966 was checked: the grey marker is at x ~ 959-960
    (column RGB ~ (61,54,70) with pale outline at 954/964), so `fish_x = 959` is correct; the
    reference detector's 1348 is the track's right end (end-cap pixels (67,80,84)), not a marker.
13. **Ruinous bar end caps**: the same 2px brown/green track end cap is now excluded from the
    Ruinous bar too (e.g. ruinous-redmi frame 244 read `bar_x1 = 502` -> `504`; frame 272 read
    `bar_x2 = 1097` -> `1084`).

### Note on the reference `CoinsDetector` (detector issue, not a label issue)

The labeler's C$ HUD test and the app's `CoinsDetector` disagree on some 1600x720 frames where
the C$ HUD *is* visible:

- The 720p C$ glyphs are only ~11 px tall (e.g. ruinous-redmi frame 0: cream fill components at
  (1563,649,11x11) and (1578,646,8x11)). `CoinsDetector.MIN_GLYPH_HEIGHT_FRACTION = 0.018` gives
  `minHeight = max(1, int(720 * 0.018)) = 12`, so it rejects them and reads "in minigame" for a
  non-minigame frame.
- The readout also fades: on catch-result frames (pinion-redmi frame 340) the C$ text is ~
  (223,231,253), outside the cream `#FFFDE4 +/-12` tolerance, so the detector misses it there too.
- The labeler's test counts neutral pale pixels (luma >= 100) in the readout corner, which catches
  both the 11 px glyphs and the faded readout. The labels `is_minigame = false` on those frames
  match what is on screen.

