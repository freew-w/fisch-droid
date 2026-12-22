package io.github.freew_w.fischdroid.overlay

import android.accessibilityservice.AccessibilityService
import io.github.freew_w.fischdroid.automation.DetectionHudSink

/**
 * Owns every accessibility overlay for one [AccessibilityService] instance and gives them one
 * lifecycle. The service calls [show]/[hide] once; the pipeline only ever sees the [hud] sink.
 */
class OverlayHost(
    service: AccessibilityService,
    laneY: (frameHeightPx: Int, halfHeightPx: Float) -> Float,
    trackRight: () -> Float,
    trackCenterY: () -> Float,
    isRunning: () -> Boolean,
    onToggle: () -> Unit,
    canStart: () -> Boolean = { true },
    private val hudVisible: () -> Boolean = { true },
) {
    private val detectionHud = DetectionHud(service, laneY, trackRight, trackCenterY)
    private val controls = FloatingControls(service, isRunning, onToggle, canStart)

    private var shown = false
    private var controlsVisible = false

    /** Sink handed to the automation pipeline. */
    val hud: DetectionHudSink
        get() = detectionHud

    fun show() {
        shown = true
        syncHud()
        syncControls()
    }

    fun hide() {
        shown = false
        controls.hide()
        detectionHud.hide()
    }

    /**
     * Shows or hides the floating start/stop bubble. The bubble is only useful once screen capture
     * is running, so the service keeps it hidden until the macro is actually ready to fish.
     */
    fun setControlsVisible(visible: Boolean) {
        controlsVisible = visible
        syncControls()
    }

    /** Re-reads [hudVisible] after the storing toggle changed, without touching the controls. */
    fun refreshHudVisibility() = syncHud()

    /** Re-renders the start/stop bubble after a config change (e.g. regions newly picked). */
    fun refreshControls() {
        if (shown && controlsVisible) controls.updateLabel()
    }

    /** Re-fits full-display overlays after a rotation or display size change. */
    fun onConfigurationChanged() {
        detectionHud.onDisplayChanged()
    }

    private fun syncHud() {
        if (shown && hudVisible()) detectionHud.show() else detectionHud.hide()
    }

    private fun syncControls() {
        if (shown && controlsVisible) controls.show() else controls.hide()
    }
}
