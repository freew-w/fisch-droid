package io.github.freew_w.fischdroid.floating

import android.graphics.Bitmap
import android.graphics.Color
import android.os.Handler
import android.os.Looper
import io.github.freew_w.fischdroid.services.ScreenCaptureService
import kotlin.math.abs

/**
 * Copies the frozen frame for a picker with the menu hidden, without trusting a fixed delay.
 *
 * The picker draws the copied frame, so a menu still on screen at copy time is baked into it; on
 * a small display that menu sits right over the bar the user is trying to select. A slow device
 * can also deliver an already-queued frame long after the menu window was removed.
 *
 * The menu therefore paints a tiny opaque marker for the handshake: the copy first waits for a
 * captured frame that shows the marker while the menu is still up, then removes the menu and waits
 * for a captured frame where the marker is gone. Both steps observe the captured stream itself, so
 * they follow the compositor rather than racing it. If the marker cannot be confirmed (for example
 * a display whose capture is offset from window coordinates), the old timed path is used instead so
 * picking still works. Frame requests time out, and a static screen that stops producing
 * MediaProjection frames falls back to an accessibility screenshot.
 *
 * The caller owns the menu window, the marker view and the picker overlays; this class only walks
 * the frame handshake and reports a clean frame or asks the caller to restore the menu.
 */
class PickerFrameCapture(
    private val isReady: () -> Boolean,
    private val isMenuShown: () -> Boolean,
    private val showMarker: () -> IntArray?,
    private val isImeFocused: () -> Boolean,
    private val releaseIme: () -> Unit,
    private val hideMenu: () -> Unit,
    private val restoreMenu: () -> Unit,
    private val refreshScreen: () -> Unit,
    private val screenshot: ((Bitmap?) -> Unit) -> Unit,
    private val onNoCapture: () -> Unit,
) {
    private val handler = Handler(Looper.getMainLooper())

    /** True while a handshake is in flight; callers treat it as "picking". */
    var isPending = false
        private set

    private var token = 0
    private var markerX = 0
    private var markerY = 0

    /** Starts a request; [onFrame] receives the first frame that no longer contains the menu. */
    fun request(onFrame: (Bitmap) -> Unit) {
        if (isPending || !isReady() || !isMenuShown()) return
        val center = showMarker() ?: return
        markerX = center[0]
        markerY = center[1]
        isPending = true
        val requestToken = ++token
        awaitMarker(requestToken, expectMarker = true, attemptsLeft = MARKER_ATTEMPTS, onFrame)
    }

    /** Abandons an in-flight request; its late frames are recycled. */
    fun cancel() {
        isPending = false
        token++
    }

    /** Requests frames until the marker's presence in the capture matches [expectMarker]. */
    private fun awaitMarker(
        requestToken: Int,
        expectMarker: Boolean,
        attemptsLeft: Int,
        onFrame: (Bitmap) -> Unit,
    ) {
        if (!isActive(requestToken)) return
        if (expectMarker && !isMenuShown()) {
            // The user collapsed the menu while the handshake was running.
            restoreMenu()
            return
        }
        requestMediaFrame(MARKER_FRAME_TIMEOUT_MS) { frame ->
            if (!isActive(requestToken)) {
                frame?.recycle()
                return@requestMediaFrame
            }
            if (frame == null) {
                // A static screen stops producing MediaProjection frames; do not wait forever.
                if (expectMarker) awaitTimedFrame(requestToken, onFrame)
                else fallbackScreenshotOrFail(requestToken, onFrame)
                return@requestMediaFrame
            }
            if (hasMarker(frame) == expectMarker) {
                if (expectMarker) {
                    frame.recycle()
                    hideMenuForMarker(requestToken, onFrame)
                } else {
                    deliver(requestToken, frame, onFrame)
                }
                return@requestMediaFrame
            }
            frame.recycle()
            if (attemptsLeft > 1) {
                awaitMarker(requestToken, expectMarker, attemptsLeft - 1, onFrame)
            } else if (expectMarker) {
                // The marker was never confirmed; a display/capture mismatch must not make the
                // pickers unusable, so fall back to the timed copy.
                awaitTimedFrame(requestToken, onFrame)
            } else {
                // The marker is still there, so the menu window did not leave the display.
                restoreMenu()
            }
        }
    }

    /** Arms a frame request that reports null when no new frame arrives within [timeoutMs]. */
    private fun requestMediaFrame(timeoutMs: Long, onResult: (Bitmap?) -> Unit) {
        var done = false
        val timeout = Runnable {
            if (done) return@Runnable
            done = true
            onResult(null)
        }
        handler.postDelayed(timeout, timeoutMs)
        ScreenCaptureService.requestFrame { frame ->
            if (done) {
                frame?.recycle()
                return@requestFrame
            }
            done = true
            handler.removeCallbacks(timeout)
            onResult(frame)
        }
    }

    /** Hides the menu and waits for the marker to disappear from the captured stream. */
    private fun hideMenuForMarker(requestToken: Int, onFrame: (Bitmap) -> Unit) {
        if (!isActive(requestToken)) return
        val hadImeFocus = isImeFocused()
        releaseIme()
        hideMenu()
        val next = {
            awaitMarker(requestToken, expectMarker = false, attemptsLeft = MARKER_ATTEMPTS, onFrame)
        }
        if (hadImeFocus) {
            // The system bars hide and the game relayouts after IME lets go; copy after that.
            handler.postDelayed(next, IME_SETTLE_MS)
        } else {
            next()
        }
    }

    /** Timed copy used when the marker handshake cannot be confirmed. */
    private fun awaitTimedFrame(requestToken: Int, onFrame: (Bitmap) -> Unit) {
        if (!isActive(requestToken)) return
        val hadImeFocus = isImeFocused()
        releaseIme()
        hideMenu()
        val settle = if (hadImeFocus) IME_SETTLE_MS else CHROME_SETTLE_MS
        handler.postDelayed({
            if (!isActive(requestToken)) return@postDelayed
            requestMediaFrame(TIMED_FRAME_TIMEOUT_MS) { frame ->
                if (!isActive(requestToken)) {
                    frame?.recycle()
                    return@requestMediaFrame
                }
                if (frame == null) {
                    fallbackScreenshotOrFail(requestToken, onFrame)
                    return@requestMediaFrame
                }
                deliver(requestToken, frame, onFrame)
            }
        }, settle)
    }

    /** Uses an accessibility screenshot when the capture stream has no new frames to give. */
    private fun fallbackScreenshotOrFail(requestToken: Int, onFrame: (Bitmap) -> Unit) {
        screenshot { shot ->
            when {
                !isActive(requestToken) -> shot?.recycle()
                shot == null -> {
                    onNoCapture()
                    restoreMenu()
                }

                else -> deliver(requestToken, shot, onFrame)
            }
        }
    }

    /** Hands a clean frame to the picker unless the display changed while it was captured. */
    private fun deliver(requestToken: Int, frame: Bitmap, onFrame: (Bitmap) -> Unit) {
        refreshScreen()
        if (!isActive(requestToken)) {
            frame.recycle()
            return
        }
        isPending = false
        onFrame(frame)
    }

    private fun isActive(requestToken: Int): Boolean =
        requestToken == token && isPending && isReady()

    /** Whether the menu's picker marker is visible at its known screen point in this frame. */
    private fun hasMarker(frame: Bitmap): Boolean {
        if (markerX !in 0 until frame.width || markerY !in 0 until frame.height) return false
        val pixel = frame.getPixel(markerX, markerY)
        return abs(Color.red(pixel) - 255) <= MARKER_TOLERANCE &&
            Color.green(pixel) <= MARKER_TOLERANCE &&
            abs(Color.blue(pixel) - 255) <= MARKER_TOLERANCE
    }

    private companion object {
        const val IME_SETTLE_MS = 400L
        const val CHROME_SETTLE_MS = 100L
        const val MARKER_FRAME_TIMEOUT_MS = 400L
        const val TIMED_FRAME_TIMEOUT_MS = 400L
        /** Frames to wait for the picker marker handshake to confirm the menu's presence. */
        const val MARKER_ATTEMPTS = 10
        /** Per-channel slack when matching the marker through the capture's color pipeline. */
        const val MARKER_TOLERANCE = 32
    }
}
