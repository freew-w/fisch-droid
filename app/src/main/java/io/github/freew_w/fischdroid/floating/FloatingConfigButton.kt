package io.github.freew_w.fischdroid.floating

import android.content.Context
import android.view.LayoutInflater
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import io.github.freew_w.fischdroid.R
import kotlin.math.hypot

/**
 * Collapsed state: a circular button that can be dragged anywhere and expands the menu on a tap.
 *
 * A tap is a press and release whose total movement stays inside the touch slop; anything further
 * turns the gesture into a drag and never expands.
 */
class FloatingConfigButton(
    context: Context,
    private val onClick: () -> Unit,
    private val onDrag: (dx: Float, dy: Float) -> Unit,
) {

    val root: View = LayoutInflater.from(context).inflate(R.layout.view_floating_button, null, false)

    private val card: View = root.findViewById(R.id.floating_button_card)

    init {
        val touchSlop = ViewConfiguration.get(context).scaledTouchSlop.toFloat()
        var downRawX = 0f
        var downRawY = 0f
        var lastRawX = 0f
        var lastRawY = 0f
        var dragging = false

        card.setOnTouchListener { view, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawX = event.rawX
                    downRawY = event.rawY
                    lastRawX = event.rawX
                    lastRawY = event.rawY
                    dragging = false
                    view.isPressed = true
                    true
                }

                MotionEvent.ACTION_MOVE -> {
                    if (!dragging && hypot(event.rawX - downRawX, event.rawY - downRawY) > touchSlop) {
                        dragging = true
                    }
                    if (dragging) {
                        onDrag(event.rawX - lastRawX, event.rawY - lastRawY)
                        lastRawX = event.rawX
                        lastRawY = event.rawY
                    }
                    true
                }

                MotionEvent.ACTION_UP -> {
                    view.isPressed = false
                    if (!dragging) {
                        view.performClick()
                        onClick()
                    }
                    true
                }

                MotionEvent.ACTION_CANCEL -> {
                    view.isPressed = false
                    true
                }

                else -> false
            }
        }
    }
}
