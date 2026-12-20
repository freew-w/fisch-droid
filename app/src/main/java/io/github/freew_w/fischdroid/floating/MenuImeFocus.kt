package io.github.freew_w.fischdroid.floating

import android.accessibilityservice.AccessibilityService
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager

/**
 * Window-focus and keyboard handling for the floating menu.
 *
 * The menu stays non-focusable so an immersive game keeps its system bars hidden and its layout
 * untouched (showing the bars relayouts the game and moves the track). Focus is taken only while a
 * numeric field is edited; releasing it hands the display back to the game.
 */
class MenuImeFocus(
    private val service: AccessibilityService,
    private val windowManager: WindowManager,
    private val menuRoot: () -> View?,
    private val isMenuAttached: () -> Boolean,
) {
    /** Whether the menu window currently takes input focus. */
    var focusable = false
        private set

    private var listenerRoot: View? = null
    private var listener: ViewTreeObserver.OnWindowFocusChangeListener? = null

    /** Takes window focus for [view], then focuses it and raises the keyboard. */
    fun take(view: View) {
        setFocusable(true)
        val root = menuRoot() ?: return
        if (root.hasWindowFocus()) {
            focusAndShowKeyboard(view)
            return
        }
        clearPendingListener()
        val onFocus = ViewTreeObserver.OnWindowFocusChangeListener { hasFocus ->
            if (!hasFocus) return@OnWindowFocusChangeListener
            clearPendingListener()
            focusAndShowKeyboard(view)
        }
        listenerRoot = root
        listener = onFocus
        root.viewTreeObserver.addOnWindowFocusChangeListener(onFocus)
    }

    /** Drops window focus and the keyboard once editing ends, restoring the game's layout. */
    fun release() {
        clearPendingListener()
        val root = menuRoot()
        if (root != null && isMenuAttached()) {
            val imm = service.getSystemService(InputMethodManager::class.java)
            imm?.hideSoftInputFromWindow(root.windowToken, 0)
            root.findFocus()?.clearFocus()
        }
        setFocusable(false)
    }

    /** Drops a waiting window-focus callback when the menu window goes away. */
    fun clearPendingListener() {
        val root = listenerRoot
        val pending = listener
        if (root != null && pending != null && root.viewTreeObserver.isAlive) {
            root.viewTreeObserver.removeOnWindowFocusChangeListener(pending)
        }
        listenerRoot = null
        listener = null
    }

    private fun setFocusable(focusable: Boolean) {
        if (this.focusable == focusable) return
        this.focusable = focusable
        val root = menuRoot() ?: return
        if (!isMenuAttached()) return
        val params = root.layoutParams as? WindowManager.LayoutParams ?: return
        if (focusable) {
            // FLAG_ALT_FOCUSABLE_IM inverts FLAG_NOT_FOCUSABLE for IME purposes: on a focusable
            // window it makes the window ineligible as an IME target and the keyboard never shows.
            params.flags = params.flags and
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE.inv() and
                WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM.inv()
        } else {
            params.flags = params.flags or WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
            params.flags = params.flags and WindowManager.LayoutParams.FLAG_ALT_FOCUSABLE_IM.inv()
        }
        runCatching { windowManager.updateViewLayout(root, params) }
    }

    private fun focusAndShowKeyboard(view: View) {
        view.requestFocus()
        // The IME connection follows the window-focus grant asynchronously; a request in the same
        // frame is dropped, so raise the keyboard once the field is attached and focused.
        view.postDelayed({
            val imm = service.getSystemService(InputMethodManager::class.java)
            imm?.showSoftInput(view, InputMethodManager.SHOW_IMPLICIT)
        }, KEYBOARD_DELAY_MS)
    }

    private companion object {
        const val KEYBOARD_DELAY_MS = 120L
    }
}
