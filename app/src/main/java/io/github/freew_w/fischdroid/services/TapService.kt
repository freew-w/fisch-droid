package io.github.freew_w.fischdroid.services

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Path
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityManager
import io.github.freew_w.fischdroid.Orchestrator
import io.github.freew_w.fischdroid.automation.GestureSink
import io.github.freew_w.fischdroid.config.Config
import io.github.freew_w.fischdroid.floating.FloatingConfigHost
import io.github.freew_w.fischdroid.overlay.OverlayHost

class TapService : AccessibilityService(), GestureSink {
    companion object {
        private const val TAG = "TapService"

        /**
         * Duration of the single stroke that starts a hold. The stroke asks to continue, so its
         * pointer stays down after the gesture completes; this duration does not bound the hold.
         */
        private const val HOLD_STROKE_MS = 20L
        private const val RELEASE_DURATION_MS = 1L

        /**
         * Quiet time between the `ACTION_UP` that ends a hold and the `ACTION_DOWN` that starts the
         * next one. The controller toggles far faster than a screen refresh, and an UP followed by a
         * DOWN within the same input frame can be reordered or dropped by the game: it then ignores
         * every following `ACTION_MOVE` for the rest of the minigame. `dispatchGesture` still reports
         * success for such a hold and the system-level pointer stays down, so nothing else in this
         * class can detect it — the gap has to prevent it.
         *
         * Deliberately not a setting: it is a protocol detail with one safe value per screen refresh
         * rate, and a smaller value simply reintroduces the bug while looking like a tuning knob.
         * 60 ms is ~3.6 frames at 60 Hz; the extra sink per release is cheap next to a dead hold.
         */
        private const val MIN_RELEASE_GAP_MS = 60L

        private const val HUD_OFFSET_PX = 150f

        /**
         * Whether the system currently has this accessibility service enabled. Reads the system
         * setting rather than the pipeline, so it is correct before the service process connects
         * (and while it is dead). No permission required.
         */
        fun isEnabled(context: Context): Boolean {
            val manager = context.getSystemService(AccessibilityManager::class.java) ?: return false
            if (!manager.isEnabled) return false
            val serviceName = TapService::class.java.name
            return manager
                .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { info ->
                    val serviceInfo = info.resolveInfo?.serviceInfo ?: return@any false
                    serviceInfo.packageName == context.packageName && serviceInfo.name == serviceName
                }
        }
    }

    /**
     * Every gesture call and its result callback runs on this handler, so all the hold state
     * below is confined to the main thread even though callers live on background dispatchers.
     */
    private val mainHandler = Handler(Looper.getMainLooper())

    private var holdRequested = false

    /**
     * The point the current hold is anchored at. It is latched when the hold starts: a continuing
     * stroke keeps its pointer down there, so later coordinates do not move it (the pipeline always
     * passes the frame centre, and moving the touch would turn the game's camera). A release
     * continues from this same point.
     */
    private var holdX = 0f
    private var holdY = 0f

    /** The stroke the system accepted last, and the gesture carrying it while it is in flight. */
    private var stroke: GestureDescription.StrokeDescription? = null
    private var gesture: GestureDescription? = null

    /** Uptime of the last `ACTION_UP` (or cancel) that ended a hold; see [MIN_RELEASE_GAP_MS]. */
    private var lastReleaseMs = 0L

    /** Delayed hold start, kept addressable so a release in the meantime can cancel it. */
    private val pendingHold = Runnable { startHold() }

    private data class PendingTap(val x: Int, val y: Int, val durationMs: Long)

    /** A tap requested while a hold is active; dispatched once the hold is released. */
    private var pendingTap: PendingTap? = null
    private var tapInFlight = false
    private var tapGesture: GestureDescription? = null

    /**
     * The injector only learns the touch point when it *processes* the gesture, not when
     * `dispatchGesture` returns. A continuation arriving before that is rejected, and the system
     * then drops the gesture's still-queued `ACTION_DOWN`, so the game never sees the touch at all.
     * Every continuation below is therefore dispatched from a result callback (or while [gesture]
     * is null), never on top of a gesture that is still in flight.
     */
    private val holdCallback = object : GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            if (gestureDescription !== gesture) return
            gesture = null

            // A stroke that does not ask to continue is the release: its ACTION_UP has just been
            // injected, so the next DOWN has to stay away for the gap.
            val continuing = stroke?.willContinue() == true
            if (!continuing) lastReleaseMs = SystemClock.elapsedRealtime()

            if (pendingTap != null) {
                maybeStartPendingTap()
                return
            }

            if (holdRequested) {
                // A continuing hold stroke leaves its pointer down; there is nothing to send until
                // the release. Only a finished release (pointer already up) needs a new press.
                if (!continuing) startHold()
            } else if (continuing) {
                releaseHold()
            } else {
                stroke = null
            }
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            if (gestureDescription !== gesture) return
            // The system dropped the touch (another input event arrived, or it refused the
            // continuation), so the stroke id chain is gone and the hold has to be re-pressed.
            Log.w(TAG, "hold gesture dropped")
            gesture = null
            stroke = null
            // The touch is gone as far as the system is concerned, so the gap applies here too.
            lastReleaseMs = SystemClock.elapsedRealtime()

            if (pendingTap != null) {
                maybeStartPendingTap()
                return
            }
            if (!tapInFlight && holdRequested) {
                startHold()
            }
        }
    }

    private val tapCallback = object : GestureResultCallback() {
        override fun onCompleted(gestureDescription: GestureDescription?) {
            if (gestureDescription !== tapGesture) return
            finishTap()
        }

        override fun onCancelled(gestureDescription: GestureDescription?) {
            if (gestureDescription !== tapGesture) return
            Log.w(TAG, "tap gesture dropped")
            finishTap()
        }
    }

    private var overlayHost: OverlayHost? = null

    /** Floating configuration menu; edits [Config] live from the in-game overlay. */
    private var floatingConfigHost: FloatingConfigHost? = null

    /** Keeps the floating start/stop bubble in step with screen capture being active. */
    private val captureStateListener: (Boolean) -> Unit = { active ->
        overlayHost?.setControlsVisible(active)
        floatingConfigHost?.onCaptureStateChanged(active)
    }

    /**
     * Applies the detection-overlay switch while the service is connected. Held as a field because
     * `SharedPreferences` keeps only a weak reference to its listeners.
     */
    private val configListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ ->
        overlayHost?.refreshHudVisibility()
        overlayHost?.refreshControls()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The floating windows clamp against display bounds cached at attach time; rotation
        // (for example entering a landscape game) must refresh them.
        floatingConfigHost?.onConfigurationChanged()
    }

    override fun onServiceConnected() {
        Log.i(TAG, "onServiceConnected")
        super.onServiceConnected()

        overlayHost?.hide()
        Config.removePreferenceListener(configListener)
        Config.addPreferenceListener(configListener)
        val trackMidY = { Config.trackRegion.let { it.y + it.height / 2f } }
        val overlays = OverlayHost(
            service = this,
            drawY = { trackMidY() - HUD_OFFSET_PX },
            trackRight = { Config.trackRegion.let { (it.x + it.width).toFloat() } },
            trackCenterY = trackMidY,
            isRunning = { Orchestrator.isRunning },
            onToggle = { Orchestrator.toggle() },
            canStart = { !Config.trackRegion.isEmpty && !Config.blockedRegion.isEmpty },
            hudVisible = { Config.showDetectionOverlay },
        )
        overlays.show()
        overlayHost = overlays
        Orchestrator.attach(gestures = this, hud = overlays.hud)
        // addStateListener reports the current value immediately, so this also sets the initial state.
        ScreenCaptureService.addStateListener(captureStateListener)

        floatingConfigHost?.detach()
        floatingConfigHost = FloatingConfigHost(
            service = this,
            isCaptureActive = { ScreenCaptureService.isActive },
        ).also { it.attach() }
    }

    override fun onUnbind(intent: Intent?): Boolean {
        Log.i(TAG, "onUnbind")
        ScreenCaptureService.removeStateListener(captureStateListener)
        Config.removePreferenceListener(configListener)
        Orchestrator.detach()
        overlayHost?.hide()
        overlayHost = null
        floatingConfigHost?.detach()
        floatingConfigHost = null
        pendingTap = null
        resetHold()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        ScreenCaptureService.removeStateListener(captureStateListener)
        Config.removePreferenceListener(configListener)
        floatingConfigHost?.detach()
        floatingConfigHost = null
        super.onDestroy()
    }

    /**
     * Dispatches a single-stroke tap and reports the outcome in the log once it settles.
     */
    override fun press(x: Int, y: Int, durationMs: Long) {
        mainHandler.post {
            // The tap is a new gesture, so any tracked hold is no longer valid.
            pendingTap = null
            resetHold()

            val tapPath = Path().apply { moveTo(x.toFloat(), y.toFloat()) }
            val tapStroke = GestureDescription.StrokeDescription(tapPath, 0L, durationMs)
            val tapGesture = GestureDescription.Builder().addStroke(tapStroke).build()

            if (!dispatchGesture(tapGesture, object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        Log.i(TAG, "press completed at $x, $y")
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        Log.i(TAG, "press at $x, $y cancelled")
                    }
                }, mainHandler)
            ) {
                Log.e(TAG, "press: dispatchGesture was rejected by the system.")
            }
        }
    }

    override fun setHolding(hold: Boolean, x: Int, y: Int) {
        mainHandler.post { updateHolding(hold, x.toFloat(), y.toFloat()) }
    }

    override fun tapWhileHolding(x: Int, y: Int, durationMs: Long) {
        mainHandler.post {
            if (tapInFlight || pendingTap != null) return@post
            pendingTap = PendingTap(x, y, durationMs)
            maybeStartPendingTap()
        }
    }

    private fun maybeStartPendingTap() {
        val tap = pendingTap ?: return
        if (tapInFlight || gesture != null) return
        if (stroke?.willContinue() == true) {
            releaseHold()
            return
        }
        pendingTap = null
        dispatchTap(tap)
    }

    private fun dispatchTap(tap: PendingTap) {
        val path = Path().apply { moveTo(tap.x.toFloat(), tap.y.toFloat()) }
        val tapStroke = GestureDescription.StrokeDescription(path, 0L, tap.durationMs)
        val nextGesture = GestureDescription.Builder().addStroke(tapStroke).build()
        tapInFlight = true
        tapGesture = nextGesture
        if (!dispatchGesture(nextGesture, tapCallback, mainHandler)) {
            Log.e(TAG, "tap: dispatchGesture was rejected by the system.")
            tapGesture = null
            tapInFlight = false
            if (holdRequested) startHold()
        }
    }

    private fun finishTap() {
        tapGesture = null
        tapInFlight = false
        lastReleaseMs = SystemClock.elapsedRealtime()
        if (pendingTap != null) {
            maybeStartPendingTap()
        } else if (holdRequested) {
            startHold()
        }
    }

    private fun updateHolding(hold: Boolean, x: Float, y: Float) {
        if (hold == holdRequested) return
        holdRequested = hold
        if (!hold) {
            releaseHold()
            return
        }

        // A continuing stroke has its pointer down at the current hold point, so a hold request
        // while it exists keeps that point. A release in flight has already fixed its UP point, so
        // a new hold request can store the point for the next press.
        if (stroke?.willContinue() != true) {
            holdX = x
            holdY = y
        }
        if (gesture == null) startHold()
    }

    private fun startHold() {
        // Never press on top of a gesture the injector has not seen yet; the pending callback will.
        if (gesture != null || tapInFlight || pendingTap != null) return
        // A delayed press that outlived the request (the pipeline released again in the meantime).
        if (!holdRequested) return

        val remainingGap = lastReleaseMs + MIN_RELEASE_GAP_MS - SystemClock.elapsedRealtime()
        if (remainingGap > 0) {
            mainHandler.removeCallbacks(pendingHold)
            mainHandler.postDelayed(pendingHold, remainingGap)
            return
        }

        // One stationary stroke starts the hold. Marking it as continuing leaves the pointer down
        // after the gesture completes; nothing else is sent until the release, so the pointer
        // never moves and the game has no camera drag to follow. A fresh stroke starts *on* the
        // hold point: path start is where the ACTION_DOWN lands.
        val path = Path().apply { moveTo(holdX, holdY) }
        val next = GestureDescription.StrokeDescription(path, 0L, HOLD_STROKE_MS, true)
        Log.i(TAG, "hold down at $holdX, $holdY")
        dispatchStroke(next)
    }

    private fun releaseHold() {
        if (gesture != null) return

        val previous = stroke
        if (previous == null || !previous.willContinue()) {
            resetHold()
            return
        }

        // A zero-length continuation is still injected as a plain ACTION_UP.
        val path = Path().apply { moveTo(holdX, holdY) }
        dispatchStroke(previous.continueStroke(path, 0L, RELEASE_DURATION_MS, false))
    }

    private fun dispatchStroke(next: GestureDescription.StrokeDescription) {
        val nextGesture = GestureDescription.Builder().addStroke(next).build()
        stroke = next
        gesture = nextGesture

        if (!dispatchGesture(nextGesture, holdCallback, mainHandler)) {
            Log.e(TAG, "hold: dispatchGesture was rejected by the system.")
            resetHold()
        }
    }

    private fun resetHold() {
        holdRequested = false
        stroke = null
        gesture = null
        mainHandler.removeCallbacks(pendingHold)
    }
}
