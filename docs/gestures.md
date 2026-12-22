# Gesture dispatch and overlays

The detail behind `services/TapService.kt`. `AGENTS.md` keeps only the layout and the
cross-cutting rules; this file is the reference for how a hold is kept alive.

## Lifecycle

`TapService.onServiceConnected` creates the `OverlayHost`, calls
`Orchestrator.attach(this, overlays.hud)` and starts the overlays; `onUnbind` calls
`Orchestrator.detach()` and hides them. `Orchestrator` builds the `FishingPipeline` with one
minigame analyzer per `RodProfile` plus the real detectors/controller and `Config::snapshot`,
exposing `processFrame`/`toggle`/`isRunning`. Before attach, `processFrame` is a no-op (defensive
only; capture cannot start first).

The accessibility service must be enabled manually before overlays or gestures work.
`TapService.isEnabled(context)` reads the system's enabled-service list; capture, the capture
button and the launch helpers all gate on it.

## Hold mechanics

`setHolding` starts one stationary stroke on the hold point with `willContinue = true` and sends
nothing while the hold is requested: a continued stroke keeps its pointer down after the gesture
completes, so no keep-alive events are needed and the game has no pointer motion to turn into
camera movement. Release sends a 1 ms continuation with `willContinue = false`; its `ACTION_UP`
is the event the system needs, so the stationary release path is accepted.

A hold latches its point when the pointer goes down; `setHolding(true, ...)` while it is down does
not move the touch. The release continuation continues from that same point.

A fresh stroke starts its path on the hold point, because path start is where `ACTION_DOWN` lands.
`setHolding`/`press` come from the worker thread, so requests and hold state marshal to the main
thread; `press` is the finite-tap API for shakes and casts.

Do not send a zero-motion continuation to keep a hold alive: a continuation that produces no
MotionEvent is reported as cancelled. The earlier 20 ms continuation loop worked around that by
moving 1 px on every segment, which also made the game's camera shake and left it offset by 1 px
after each hold.

The release continuation must only be dispatched after the hold gesture's result callback: the
dispatcher records the touch point when the system processes the gesture, so an earlier
continuation is rejected and the still queued `ACTION_DOWN` is removed — the game receives no
touch at all (see `holdCallback`/`gesture`).

A fresh `ACTION_DOWN` also waits `MIN_RELEASE_GAP_MS` (60 ms) after the previous `ACTION_UP`: the
controller toggles faster than a screen refresh, and a game that gets the pair in one input frame
can apply the release after the press (or drop the press), then ignore every `ACTION_MOVE` for the
rest of the minigame while `dispatchGesture` still reports success and the system pointer stays
down. That failure is invisible here, so the gap is the only defence — always re-press through
`startHold`, which enforces it.

## Overlay placement

The HUD's Y comes from `MinigameLayout.hudLaneY`: the midpoint of the unscanned gutter between the
note band's lower edge and the fish headroom above the track, clamped so the markers fit. Fish, bar
and notes (drawn as x-only ticks) all sit on that lane, never in a detector's scan rows, because
MediaProjection captures the overlay into the frames the detectors read. `OverlayHost` owns both
overlays with one `show()`/`hide()` lifecycle;
`DetectionHud` implements `DetectionHudSink`, coalesces identical updates (shake button plus
blocked flag) and posts view mutations to the main thread; `FloatingControls` takes
`isRunning`/`onToggle` callbacks. Both use `TYPE_ACCESSIBILITY_OVERLAY`; there is no
`SYSTEM_ALERT_WINDOW` permission.

Every full-display overlay that draws in capture or screen coordinates (`DetectionHud`,
`RegionHighlight`, `RegionPickerOverlay`, `PointPickerOverlay`) builds its window params through
`ui/FullDisplayOverlay.kt`'s `fullDisplayOverlayParams`: the window is sized and positioned
explicitly to `WindowMetricsCalculator.computeMaximumWindowMetrics` bounds at top-start, with
`FLAG_LAYOUT_IN_SCREEN | FLAG_LAYOUT_NO_LIMITS`. Never use `MATCH_PARENT` for one of these windows:
WindowManager fits it to the safe area, so on a phone with a display cutout (Redmi 13C: 68 px on
the left in landscape) the window frame starts at the cutout edge (`dumpsys window` showed
`frame=[68,0][1600,720]`) and every rectangle, detection marker or frozen frame is shifted right by
the cutout width. WayDroid has no cutout, so the bug did not show there. `DetectionHud` re-fits in
`OverlayHost.onConfigurationChanged()` (called from `TapService`); `RegionHighlight` re-fits in
`show()` through `FloatingConfigHost`'s `syncHighlights()` after a display change; the pickers are
recreated after rotation. New overlays that map capture coordinates must use the helper.

`DetectionHud`'s visibility follows the "Detection overlay" switch in the floating configuration
menu (`FloatingConfigMenu`/`FloatingConfigHost`): it is stored as `Config.showDetectionOverlay`
(deliberately not in `Settings`, since the pipeline never reads it), read through `OverlayHost`'s
`hudVisible` lambda, and `TapService` registers a
`Config.addPreferenceListener` to re-apply it live — the listener stays a field because
`SharedPreferences` holds listeners weakly. `OverlayHost.setControlsVisible` only attaches the
start/stop bubble while `ScreenCaptureService.isActive`, driven by `addStateListener` (registered
in `onServiceConnected`, removed in `onUnbind`/`onDestroy`). A hidden bubble is not an overlay, so
it cannot be dragged until capture starts. The bubble's Start side is disabled and greyed out until
both regions are picked (`OverlayHost`'s `canStart` lambda); the same `Config` preference listener
re-renders it so it enables as soon as the Setup tab stores them.
