# AGENTS.md

FischDroid is a single-module Android app (`:app`) automating a fishing minigame: MediaProjection
captures frames, `FishingPipeline` classifies each and runs an explicit game-state machine,
accessibility overlays draw detections, `TapService` dispatches gestures. Package
`io.github.freew_w.fischdroid`, classic Views/XML (no Compose). No CI: Gradle and source are the
truth. `README.md` covers install and release signing.

## Source layout

Root: `FischDroidApp`, `MainActivity`, `Orchestrator` (composition root).

- `automation/` — `FishingPipeline` (state machine), `GameState`, `FrameObservation`, ports in
  `Ports.kt` (`GestureSink`, `DetectionHudSink`, `Clock`).
- `detection/` — `MinigameDetector`, `PinionAriaDetector`, `RuinousOathDetector`, `CoinsDetector`, `ShakeDetector`,
  interfaces in `Analyzers.kt`, `FramePixels` (packed RGBA capture buffer, `0xAABBGGRR` words),
  `DetectionSpec`, `TrackGeometry`, `Detections.kt`, `MinigameObservation`.
- `control/` — `BarController` (PD loop), `ControlTuning`, `RodPolicy` (`Rod` = detector + target
  rule, one per rod).
- `config/` — `Config` (SharedPreferences), `Settings` (per-frame snapshot), `RodProfile`,
  `ConfigRegion`, `PixelRegion`.
- `services/` — `ScreenCaptureService`, `TapService` (implements `GestureSink`, owns `OverlayHost`).
- `overlay/` — `OverlayHost`, `DetectionHud`, `FloatingControls`.
- `floating/` — in-game configuration menu (`FloatingConfigButton`, `FloatingConfigMenu`,
  `FloatingConfigHost`, frozen-frame region/color pickers, highlights); edits `Config` live.
- `ui/` — shared view helpers (rod profile label, hex color format, system-bar insets).

`automation` depends on `detection`/`control`/`config`; `overlay` implements its HUD port; `services`
is the Android boundary. Detectors never import overlays or services; the pipeline never reaches for
`TapService`, `Config`, or a singleton overlay.

UI is fixed Material 3 (sea-blue primary, slate secondary, sand tertiary, dynamic color off); colors
in `values/colors.xml` + `values-night/`, shared styles in `values/themes.xml`, rules in `DESIGN.md`.
Use M3 components and theme attributes, not ad-hoc colors.

## Build and verify

- `./gradlew :app:assembleDebug` — APK at `app/build/outputs/apk/debug/app-debug.apk`.
- `./gradlew :app:testDebugUnitTest` — host tests; one class via
  `--tests "io.github.freew_w.fischdroid.automation.FishingPipelineTest"`.
- `./gradlew :app:lintDebug`; device: `:app:installDebug`, `:app:connectedDebugAndroidTest`.
- Needs Android SDK 37, the JDK 25 toolchain from `gradle/gradle-daemon-jvm.properties`, and
  `local.properties` with `sdk.dir`; Java source/target 11. Kotlin comes from AGP's built-in support
  (no `kotlin-android` plugin); versions in `gradle/libs.versions.toml`.
- Release signing and the R8 trap: `docs/release.md`.

## Runtime wiring and gotchas

- The main screen is only the hero card plus the automation card; all configuration (overlay switch,
  rod detector and gains, fish color, regions) lives in the floating menu and writes `Config` live.
  Regions start unpicked (`PixelRegion.isEmpty`: width or height <= 0; `contains` is false then) and
  are picked from frozen frames in the floating Setup tab, which needs an active capture session.
- `MainActivity` requests `POST_NOTIFICATIONS` on Android 13+, then MediaProjection
  consent; accepting starts `ScreenCaptureService`. Capture is gated on accessibility:
  `TapService.isEnabled(context)` reads the system's enabled-service list, `btn_toggle_capture` is
  disabled until true, the launch helpers toast `capture_requires_accessibility`, and
  `ScreenCaptureService.onStartCommand` refuses a non-STOP start. Intent extras are private: only
  `startIntent(context, resultCode, data)` and `stopIntent(context)` build requests.
- `ScreenCaptureService.isActive` (companion flag + listener registry) is set on session creation and
  cleared in `releaseSession`; `MainActivity.renderStatus` mirrors it plus the accessibility gate in
  `card_hero`, and `renderCaptureButton` shows one stateful "Start capture"/"Stop capture" button.
  `ScreenCaptureService` bulk-copies the `ImageReader` plane into a reusable `FramePixels` buffer and
  feeds it to `Orchestrator.processFrame(frame)` from its worker coroutine; detectors read their ROIs
  straight from that array and may run there, while `DetectionHud` and `TapService` marshal
  their own work to the main thread. `CaptureSession` is the single source of truth for active
  capture resources; preserve its null-field/re-entrancy handling when editing start, reconfigure,
  or release.
- Game-state decisions live only in `FishingPipeline.step`: cast cadence, shake tapping and the
  blocked-region rule. The per-rod target rule lives in `control/RodPolicy.kt`. Details:
  `docs/pipeline.md`.
- Gestures and overlays: how `TapService.setHolding` keeps one continued stroke alive, the
  release-gap rule, and overlay placement/visibility. Details: `docs/gestures.md`.
- Full-display overlays that draw in capture/screen pixels (HUD, region highlight, pickers) must
  use `ui/FullDisplayOverlay.kt` (`fullDisplayOverlayParams`, explicit display bounds), never
  `MATCH_PARENT`: WindowManager fits `MATCH_PARENT` to the cutout safe area, which shifts every
  drawn marker on a phone with a display cutout. Details: `docs/gestures.md`.

## Tests and debugging

- `ScreenCaptureService` has no frame dump; add temporary debug saving and remove it before
  committing. New frame fixtures go under `app/src/test/resources/`.
- Host tests: `control/BarControllerTest`, `config/PixelRegionTest`,
  `automation/FishingPipelineTest`, `detection/RuinousOathDetectorTest`,
  `detection/FramePixelsTest`, `floating/MagnifierPlacementTest`; instrumented:
  `detection/PinionAriaDetectorInstrumentedTest`
  (synthetic bitmap, no asset files). `FishingPipelineTest` drives `step()` with fake
  analyzers/sinks and a deterministic clock, so no `Bitmap` is needed. Capture, overlay, gesture and
  floating-menu behavior need a device.
- `tools/eval/` generates auto-labelled reference frames from `references/` (Python, gitignored
  output under `tools/eval/out/`); `detection/DetectorReplayEvalTest` replays them through the real
  detectors and is skipped when the dataset is absent. `tools/bench/` is the on-device per-stage
  timing harness (`run_bench.sh <adb-serial>`). Workflow and how to add a rod detector:
  `docs/tools.md`. Never commit `references/`, full-screen captures, `tools/eval/out/` or
  `tools/bench/frames|out/`.

## Before you write

- Search for an existing helper, constant or rule before adding a new one; a business rule lives in
  exactly one place.
- A rejected commit means a file passed 5000 tokens (~20 KB). Split it by feature and commit again.
