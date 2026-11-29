package io.github.freew_w.fischdroid.ui

import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

/**
 * Pads this root view with the system bars, the display cutout and the keyboard, so an
 * edge-to-edge activity keeps its content clear of them.
 *
 * Padding the root (not the scroll view inside it) because the app-bar behavior shrinks the
 * scroll view to the padded parent, which keeps its reported height equal to the visible
 * viewport and therefore keeps `requestRectangleOnScreen()` accurate.
 *
 * [onInsetsChanged] runs whenever the padding actually changes, and tells whether the keyboard
 * is what made it change — an inset change is a layout change, not a scroll, so a field the user
 * is typing into has to be brought into view explicitly.
 */
fun View.padBySystemBars(onInsetsChanged: (keyboardOpen: Boolean) -> Unit = {}) {
    ViewCompat.setOnApplyWindowInsetsListener(this) { view, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
        )
        val ime = insets.getInsets(WindowInsetsCompat.Type.ime())
        val bottom = maxOf(bars.bottom, ime.bottom)
        // Comparing every side matters: a device with gesture navigation reports no navigation
        // bar inset at all, so a check on the bottom alone would skip the top padding too and
        // leave a toolbar under the status bar.
        val changed = view.paddingLeft != bars.left || view.paddingTop != bars.top ||
            view.paddingRight != bars.right || view.paddingBottom != bottom
        if (changed) {
            view.setPadding(bars.left, bars.top, bars.right, bottom)
            onInsetsChanged(ime.bottom > bars.bottom)
        }
        insets
    }
}
