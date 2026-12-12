# AGENTS.md

FischDroid is a single-module Android app (`:app`) automating a fishing minigame: MediaProjection
captures frames, `FishingPipeline` classifies each and runs an explicit game-state machine,
accessibility overlays draw detections, `TapService` dispatches gestures. Package
`io.github.freew_w.fischdroid`, classic Views/XML (no Compose). No README or CI: Gradle and source are
the truth.

## Source layout

Root: `FischDroidApp`, `MainActivity`, `Orchestrator` (composition root).

- `automation/` — `FishingPipeline` (state machine), `GameState`, `FrameObservation`, ports in
  `Ports.kt` (`GestureSink`, `DetectionHudSink`, `Clock`).
- `detection/` — `MinigameDetector`, `PinionAriaDetector`, `CoinsDetector`, `ShakeDetector`,
  interfaces in `Analyzers.kt`, `DetectionSpec`, `TrackGeometry`, `Detections.kt`,
  `MinigameObservation`. Thresholds: `docs/detection.md`.
- `control/` — `BarController` (PD loop), `ControlTuning`.
- `config/` — `Config` (SharedPreferences), `Settings` (per-frame snapshot), `RodProfile`,
  `PixelRegion`.
- `services/` — `ScreenCaptureService`, `TapService` (implements `GestureSink`, owns `OverlayHost`).
- `overlay/` — `OverlayHost`, `DetectionHud`, `FloatingControls`.
- `setup/` — first-run wizard, pixel picker (`SetupActivity`/`PixelPickerView`), field models.

`automation` depends on `detection`/`control`/`config`; `overlay` implements its HUD port; `services`
is the Android boundary. Detectors never import overlays or services; the pipeline never reaches for
`TapService`, `Config`, or a singleton overlay.

UI is fixed Material 3 (sea-blue primary, slate secondary, sand tertiary, dynamic color off); colors
in `values/colors.xml` + `values-night/`, shared styles in `values/themes.xml`. Use M3 components and
theme attributes, not ad-hoc colors.

## Build and verify

- `./gradlew :app:assembleDebug` — APK at `app/build/outputs/apk/debug/app-debug.apk`.
- `./gradlew :app:testDebugUnitTest` — host tests; one class via
  `--tests "io.github.freew_w.fischdroid.automation.FishingPipelineTest"`.
- `./gradlew :app:lintDebug`; device: `:app:installDebug`, `:app:connectedDebugAndroidTest`.
- Needs Android SDK 37, the JDK 25 toolchain from `gradle/gradle-daemon-jvm.properties`, and
  `local.properties` with `sdk.dir`; Java source/target 11. Kotlin comes from AGP's built-in support
  (no `kotlin-android` plugin); versions in `gradle/libs.versions.toml`.

## Runtime wiring and gotchas

- `MainActivity` opens `SetupWizardActivity` on first launch while `isSetupComplete` is false, i.e.
  `!Config.trackRegion.isEmpty && !Config.blockedRegion.isEmpty`; so an install without both regions
  always lands in the wizard, which cannot be skipped — its only ways out are back (nothing stored)
  and the final Next, which validates both regions before writing them. `PixelRegion.isEmpty` (width
  or height <= 0) is "not picked", and `contains` is false then.
- After the wizard `MainActivity` requests `POST_NOTIFICATIONS` on Android 13+, then MediaProjection
  consent; accepting starts `ScreenCaptureService`. Capture is gated on accessibility:
  `TapService.isEnabled(context)` reads the system's enabled-service list, `btn_toggle_capture` is
  disabled until true, the launch helpers toast `capture_requires_accessibility`, and
  `ScreenCaptureService.onStartCommand` refuses a non-STOP start. Intent extras are private: only
  `startIntent(context, resultCode, data)` and `stopIntent(context)` build requests.
- `ScreenCaptureService.isActive` (companion flag + listener registry) is set on session creation and
  cleared in `releaseSession`; `MainActivity.renderStatus` mirrors it plus the accessibility gate in
  `card_hero`, and `renderCaptureButton` shows one stateful "Start capture"/"Stop capture" button.
- `TapService.onServiceConnected` creates the `OverlayHost`, calls
  `Orchestrator.attach(this, overlays.hud)` and starts the overlays; `onUnbind` calls
  `Orchestrator.detach()` and hides them. `Orchestrator` builds the `FishingPipeline` with one
  minigame analyzer per `RodProfile` plus the real detectors/controller and `Config::snapshot`,
  exposing `processFrame`/`toggle`/`isRunning`. Before
  attach, `processFrame` is a no-op (defensive only; capture cannot start first).
- `ScreenCaptureService` feeds frames to `Orchestrator.processFrame(bitmap, frameWidth, frameHeight)`
  from its worker coroutine; detectors may run there, while `DetectionHud` and `TapService` marshal
  their own work to the main thread. `ScreenCaptureService.CaptureSession` is the single source of
  truth for active capture resources; preserve its null-field/re-entrancy handling when editing start,
  reconfigure, or release.
- `FishingPipeline` is the only place game-state decisions live (`IDLE`, `SEARCHING`, `SHAKING`,
  `MINIGAME`). `processFrame` asks `CoinsDetector.isVisible` first: cream "C$" visible means **not**
  in the minigame. Outside it, `ShakeDetector` is sampled at most every `SHAKE_SCAN_INTERVAL_MS`
  (50 ms); a sighting enters `SHAKING` and taps its centre for 40 ms, throttled by the same constant
  because the button is cached and re-reported every frame. Otherwise the state is `SEARCHING` and
  the frame centre is pressed for 500 ms at most once per second; a shake sighting also delays the
  next cast. In the minigame the profile's `MinigameAnalyzer` + `BarController` drive
  `GestureSink.setHolding` at the frame centre. `GENERIC` targets the fish. `PINION_ARIA` targets
  the lowest detected note (the analyzer reports notes in the lead band above the track, or from
  the top of the frame in Resonance), falls back to the fish, and holds the bar's current centre in
  Resonance when no note is visible. `IDLE` (stopped or portrait
  frame) releases the hold and clears the HUD; leaving
  the minigame resets detector, controller and shake cache and restarts the cast cadence, so a
  won/lost closing screen does not swallow the next cast. `step(FrameObservation, Settings, nowMs)`
  is the public, Android-free decision seam `FishingPipelineTest` drives. Add a mode by adding a
  `GameState` and a branch in `step`, not by widening detector types; phase changes go through
  `resetTransientState()`, the cast/hold point through `FrameObservation.centerX/centerY`.
- The blocked region is the open-inventory control: the black triangle above the hotbar centre and
  the "Touch To Open" label. Its tappable area is larger than the art, so a shake tap near it opens
  the inventory and every cast gets swallowed. A sighting whose centre falls inside
  `Settings.blockedRegion` is therefore **not tapped** and **not a shake detection**: it does not
  move `lastInteractionMs` (the control is permanently on screen, so delaying would stall the macro),
  the state stays `SEARCHING`, and the HUD draws the blocked style. The cast needs no check — the
  frame centre is far from that corner, and the macro never uses the in-game cast button.
- `Settings`/`Config.snapshot()` is read once per frame, so edits apply live (including `fishColor`
  and `rodProfile`) without giving the pipeline a `SharedPreferences` dependency. A new scalar
  tunable goes into
  `Settings`, `Config` and `Config.snapshot()`; a new picked rectangle also needs a prefix constant
  and one `var` whose getter/setter go through `readRegion`/`writeRegion`, writing all four keys
  together. Coordinates are calibrated to one landscape screen: `track_*`, `rod_control`,
  `position_gain`/`velocity_gain`, `blocked_*`, `fish_color`, edited on the main screen
  or in `setup/SetupActivity`. Recalibrate the `Config` defaults for another device; the C$ and shake
  detectors are calibration-free. The HUD's Y is `trackRegion.y + height / 2 - 150 px` in `TapService`.
- `TapService.setHolding` holds via one continued accessibility stroke in 20 ms segments, alternating
  the endpoint by 1 px because a zero-motion continuation produces no event and is reported as
  cancelled; release sends a final 1 ms segment with `willContinue = false`. A fresh stroke starts its
  path on the hold point, because path start is where `ACTION_DOWN` lands. `setHolding`/`press` come
  from the worker thread, so requests and hold state marshal to the main thread; `press` is the
  finite-tap API for shakes and casts. A continuation must only be dispatched after the previous
  segment's result callback: the dispatcher records the touch point when the system processes the
  gesture, so an earlier continuation is rejected and the still queued `ACTION_DOWN` is removed — the
  game receives no touch at all (see `holdCallback`/`gesture`). A fresh `ACTION_DOWN` also waits
  `MIN_RELEASE_GAP_MS` (60 ms) after the previous `ACTION_UP`: the controller toggles faster than a
  screen refresh, and a game that gets the pair in one input frame can apply the release after the
  press (or drop the press), then ignore every `ACTION_MOVE` for the rest of the minigame while
  `dispatchGesture` still reports success and the system pointer stays down. That failure is invisible
  here, so the gap is the only defence — do not re-press from the release's own callback.
- `OverlayHost` owns both overlays with one `show()`/`hide()` lifecycle. `DetectionHud` implements
  `DetectionHudSink`, coalesces identical updates (shake button plus blocked flag) and posts view
  mutations to the main thread; `FloatingControls` takes `isRunning`/`onToggle` callbacks. Both use
  `TYPE_ACCESSIBILITY_OVERLAY`; there is no `SYSTEM_ALERT_WINDOW` permission. `DetectionHud`'s
  visibility follows the "Detection overlay" switch in `MainActivity`: it is stored as
  `Config.showDetectionOverlay` (deliberately not in `Settings`, since the pipeline never reads it),
  read through `OverlayHost`'s `hudVisible` lambda, and `TapService` registers a
  `Config.addPreferenceListener` to re-apply it live — the listener stays a field because
  `SharedPreferences` holds listeners weakly.
  `OverlayHost.setControlsVisible` only attaches the start/stop bubble while
  `ScreenCaptureService.isActive`, driven by `addStateListener` (registered in `onServiceConnected`,
  removed in `onUnbind`/`onDestroy`). A hidden bubble is not an overlay, so it cannot be dragged
  until capture starts.
- The accessibility service must be enabled manually before overlays or gestures work.
- R8 keep rules go in `app/src/main/keepRules/*.keep` (AGP 9 location), not `proguard-rules.pro`.
  Release R8 optimization runs over everything (`optimization { enable = true }`); do **not** add a
  `packageScope`, e.g. `setOf("androidx.**", "kotlin.**", "kotlinx.**")`. A scoped build installs but
  dies before the first screen with
  `java.lang.IllegalAccessError: Class kotlin.collections.d extended by class y6 is inaccessible`
  (R8 repackages the scoped classes to the default package but still narrows the superclass access to
  package-private), and only a device run shows it — lint, unit tests and `assembleRelease` all pass.

## Tests and debugging

- `ScreenCaptureService` has no frame dump; add temporary debug saving and remove it before
  committing. New frame fixtures go under `app/src/test/resources/`.
- Host tests: `ExampleUnitTest`, `control/BarControllerTest`, `config/PixelRegionTest`,
  `automation/FishingPipelineTest`; instrumented: `ExampleInstrumentedTest` and
  `detection/PinionAriaDetectorInstrumentedTest` (synthetic bitmap, no asset files).
  `FishingPipelineTest` drives `step()` with fake analyzers/sinks and a deterministic clock, so no
  `Bitmap` is needed. Capture, overlay, gesture and setup-widget behavior need a device.

## Before you write

- Search for an existing helper, constant or rule before adding a new one; a business rule lives in
  exactly one place.
- A rejected commit means a file passed 5000 tokens (~20 KB). Split it by feature and commit again.
