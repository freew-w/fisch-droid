# Floating menu decisions

Living log for the floating configuration menu's size and keyboard behaviour. Each entry is a
settled decision plus the reason; open questions are listed separately at the bottom.

## Settled

### D1 — Scale the whole menu from the screen height

At 100% the menu is 420×452dp (plus the 8dp shadow pad per side). On the Redmi 13C's 360dp-tall
landscape screen it is clamped to full height, and even the 300×320dp minimum fills most of the
screen; text and controls also feel oversized. The menu is therefore scaled uniformly by giving it
a density-scaled context, so text, touch targets and spacing shrink together. The default scale is
computed from the current screen height to aim for about 65% of the screen height, clamped to
50–100%. On the Redmi 13C landscape (720px at 320dpi) that resolves to 0.5; a taller screen resolves
higher. The 50% floor replaces the 60% discussed while deciding because 60% would still occupy 78%
of that screen.

### D2 — No in-app scale control

There is no slider or preset for the scale. The computed default applies, and the bottom-right grip
remains the only size control, which keeps the overlay UI small and avoids another setting.

### D3 — Menu size and scale are not persisted

The grip-resized window size stays session-only, as before. The scale is recomputed from the
current screen when the menu is created and on display changes (the menu is rebuilt at the new
density, keeping the current window size proportional). No `Config` fields were added.

### D4 — Keyboard needs an IME-eligible focusable window

`FLAG_ALT_FOCUSABLE_IM` inverts `FLAG_NOT_FOCUSABLE`'s IME meaning. Setting it together with a
focusable window (`FLAG_NOT_FOCUSABLE` cleared) made the menu ineligible as an IME target: the
window took focus (so the gesture bar appeared) but the keyboard was refused. The focusable state
now clears both flags; the non-focusable state keeps `FLAG_NOT_FOCUSABLE` and leaves
`FLAG_ALT_FOCUSABLE_IM` clear.

## Open

- None.
