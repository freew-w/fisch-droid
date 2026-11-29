# DESIGN.md

Baseline for UI changes in FischDroid. Values come from `app/src/main/res/values/` — this file
records them plus the rules that were decided during de-slop passes. When a rule and a screenshot
disagree, the rule wins; when a new aesthetic correction is made, it goes here with its reason.

## Color

Fixed Material 3 scheme, dynamic color off (`Base.Theme.FischDroid.dynamicColorThemeOverlay`).
Light: `res/values/colors.xml`; dark: `res/values-night/colors.xml`. One sea-blue primary
(`#00658F` / `#86D0F0`), slate secondary, sand tertiary, everything else a neutral surface derived
from the primary hue.

- Color is for content and the one primary action, not decoration. No gradients, glows, glass or
  neon edges; the shell stays neutral surfaces.
- Containers are single-purpose tinted fills: `?attr/colorErrorContainer` (blocked), 
  `?attr/colorTertiaryContainer` (waiting on capture), `?attr/colorPrimaryContainer` (ready). The
  text on a tinted container uses the matching `on*Container` role.
- Secondary/tertiary containers are for *state*, not for dressing up a section header.

## Type

Material 3 role styles only; no custom font families, no hand-tuned `textSize`. Maximum four sizes
per screen, minimum 12sp. Hierarchy comes from weight, color and spacing.

- `HeadlineSmall` — screen/step title (wizard, setup panel).
- `TitleLarge` — hero status title. `TitleMedium` — card title, readout value.
- `BodyMedium` — section explanations. `BodySmall` — secondary values and captions.
- `LabelLarge`/`LabelSmall` — progress and unit labels only (e.g. "Step 2 of 4", "1 px").
- Monospace (`android:fontFamily="monospace"`) only for hex colors and pixel coordinates.

## Shape and spacing

- Cards: 20dp radius, 0 elevation, filled `?attr/colorSurfaceContainerLow`, **no stroke** — the fill
  is the only layer, so grouping reads as one flat sheet per section.
- Text fields and their outline: 12dp radius.
- Buttons keep the M3 capsule. Inner corner radius = outer radius − padding; never a sharp box
  inside a round one.
- Spacing scale: 4/8/12/16/24/32dp (`values/dimens.xml`). Gaps between sections are 16dp, the only
  divider used.
- Interactive controls never touch: neighbouring buttons keep at least `space_m` (12dp) between them,
  so a d-pad or a button pair reads as separate targets.
- Content column is capped at 720dp (`content_max`) and centered, so tablet lines never run past
  readable length. Screens narrower than that simply fill the width.
- Body copy sits at the same left edge as its heading; only true empty states may center.

## Content

- A card heading names the section; the row under it shows the value and the action. The same name
  is never printed twice on one screen ("Track region" heading + "Track region" label is one too
  many).
- A control that is visible does not need a legend naming it: "Zoom" between two magnifiers and an
  instruction line repeating the same controls are both decoration.
- A value that duplicates another visible value is dropped (a hex next to "Current color: <hex>").
- Captions must add information the widget does not already carry ("Sampled from your screenshot"
  under a swatch + hex does not).
- Buttons are verbs ("Pick", "Load image", "Start capture"); headings are nouns.
- The product is called **Fisch Droid** in full. Never abbreviate to "Droid" in copy — the short form
  reads like a different product.
- Progress is shown once: a progress indicator plus a step count plus a step name in a label is
  three copies of the same fact.

## Icons

- Material-style 24dp vectors in `res/drawable`, drawn with `?attr/colorOnSurface*` so they follow
  the theme. One family only — do not mix in emoji or a second icon set.
- Section headers carry no icon badge: the heading already says what the section is. Icons are
  reserved for buttons and for state that color cannot carry.
- No icon-only circles in empty states; the title, one line of copy and the action button are enough.
- In a button the icon travels with its label (`app:iconGravity="textStart"`); a full-width button must
  not leave the icon pinned to the far edge while the label centers.

## Layout of a control card

The Setup widget's controls card is the reference for any card that mixes readout and controls:

1. the readout spans the full card width at the top (`Cursor 798, 900` / `■ #110E0E`);
2. one centered cluster follows — the 156dp d-pad with a vertical pair of zoom buttons `space_l` to its
   right, no text between them;
3. the gesture hint closes the group as a caption, then the primary action runs full width.

A d-pad's empty middle carries an 8dp neutral dot (`bg_nudge_center`, `colorOnSurfaceVariant` at 38%
opacity) so it reads as a pad instead of a hole; the dot is `importantForAccessibility="no"`.

## Motion

No decorative motion. State changes (capture start/stop, hero color, progress) are immediate;
only the accessibility overlay uses short fades.
