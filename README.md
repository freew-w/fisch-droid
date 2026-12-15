# Fisch Droid

An Android macro that plays the **Fisch** fishing minigame for you: it captures the screen, finds
the fish and the catch bar, and drives the rod with accessibility gestures. Not affiliated with
Fisch or its developers (see [Disclaimer](#disclaimer)).

## What it does

- Casts at the frame centre every 300 ms, and taps the shake prompt instead when it appears.
- Never taps the open-inventory triangle, so the inventory does not swallow casts.
- Fights the fish with a PD controller holding the rod; `kp` and `kd` are tunable.
- Picks a rod-specific detector from a drop-down: `Generic` for default rods, or `Pinion's Aria`
  for its variable-width bar and falling notes.
- Draws what it sees on an accessibility overlay; the "Detection overlay" switch in the floating
  menu's Main tab turns it off. A floating bubble appears once capture starts to start/stop the
  macro, and a second floating button opens the in-game configuration menu (overlay switch, rod
  detector and gains, fish colour, regions).

## Requirements

- Android 8.0+ (API 26), landscape.
- The **accessibility service** enabled — capture is refused without it.
- **Screen capture** consent (MediaProjection, per session); notifications on Android 13+.

## Install

1. Download `fisch-droid-<version>.apk` from [Releases](../../releases) and install it (allow
   unknown apps).
2. Launch the app and enable the accessibility service from the Automation card.
3. Start capture on the main screen, accept the MediaProjection prompt, then start the macro.
4. Open the floating configuration button and, in its **Setup** tab, pick the **fish line colour**,
   the **track region** (fish + catch bar strip) and the **blocked region** (open-inventory
   triangle) from the frozen frame.

Regions are a pixel calibration of one landscape screen — re-pick them on a device with a different
resolution or UI scale. The fish-colour and shake detectors need no calibration.

## Build

```bash
./gradlew :app:assembleDebug      # needs Android SDK 37 + JDK 25, sdk.dir in local.properties
./gradlew :app:testDebugUnitTest
```

Release builds are signed when a gitignored `keystore.properties` exists at the repo root:

```properties
storeFile=/absolute/path/release.jks
storePassword=…
keyAlias=…
keyPassword=…
```

`./gradlew :app:assembleRelease` then writes a signed
`app/build/outputs/apk/release/app-release.apk`. Without that file the release build is unsigned;
debug builds are unaffected either way.

## Docs

`AGENTS.md` (layout, runtime wiring, invariants), `docs/detection.md` (detector thresholds),
`docs/pipeline.md` (state machine), `docs/gestures.md` (gesture dispatch, overlays),
`docs/release.md` (signing, R8), `DESIGN.md` (Material 3 baseline).

## Disclaimer

The macro only reads the screen and sends touches; it never reads or writes game memory. Running it
is therefore not what gets you banned; publishing or widely sharing it is. Use it if you like, but
keep it to yourself.

No affiliation with, endorsement by, or support from the game's developers, and no warranty of any
kind.

## License

[MIT](LICENSE)
