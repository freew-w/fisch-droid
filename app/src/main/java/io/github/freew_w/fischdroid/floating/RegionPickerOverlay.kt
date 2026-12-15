package io.github.freew_w.fischdroid.floating

import android.content.Context
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.graphics.Rect
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import com.google.android.material.button.MaterialButton
import io.github.freew_w.fischdroid.R

/**
 * Region picker: freezes the current frame, lets the user drag a rectangle with draggable corner
 * handles, and shows a magnifier above the finger while a corner moves.
 *
 * The window is full-screen but draws only the frozen frame and its own chrome; the floating button
 * and menu are hidden by the host while this is open.
 */
class RegionPickerOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
    private val screenBounds: Rect,
    private val frame: Bitmap,
    private val onConfirm: (Rect) -> Unit,
    private val onCancel: () -> Unit,
) {

    private val root: View =
        LayoutInflater.from(context).inflate(R.layout.view_region_picker, null, false)

    private val picker = root.findViewById<RegionPickerView>(R.id.region_picker_view)
    private val confirm = root.findViewById<MaterialButton>(R.id.region_picker_confirm)
    private val cancel = root.findViewById<MaterialButton>(R.id.region_picker_cancel)
    private val magnifierWrap = root.findViewById<View>(R.id.region_picker_magnifier_wrap)
    private val magnifier = root.findViewById<MagnifierView>(R.id.region_picker_magnifier)

    private val density = context.resources.displayMetrics.density
    private val inset = MAGNIFIER_INSET_DP * density
    private val gap = MAGNIFIER_GAP_DP * density

    private var shown = false

    init {
        picker.setFrame(frame)
        magnifier.setFrame(frame)

        picker.onConfirmableChanged = { confirm.isEnabled = it }
        picker.onCornerMoved = { x, y -> showMagnifier(x, y) }
        picker.onDragFinished = { magnifierWrap.visibility = View.GONE }

        confirm.setOnClickListener {
            val region = picker.selection() ?: return@setOnClickListener
            onConfirm(region)
        }
        cancel.setOnClickListener { onCancel() }
    }

    fun show() {
        if (shown) return
        shown = true
        val params = WindowManager.LayoutParams(
            screenBounds.width(),
            screenBounds.height(),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenBounds.left
            y = screenBounds.top
        }
        runCatching { windowManager.addView(root, params) }
    }

    fun dismiss() {
        if (!shown) return
        shown = false
        runCatching { windowManager.removeView(root) }
    }

    /** Anchors the magnifier on the dragged corner, flipping/clamping so it stays on screen. */
    private fun showMagnifier(frameX: Int, frameY: Int) {
        magnifier.setFocus(frameX, frameY)

        val scaleX = root.width.toFloat() / frame.width
        val scaleY = root.height.toFloat() / frame.height
        val anchorX = (frameX * scaleX).toInt()
        val anchorY = (frameY * scaleY).toInt()

        magnifierWrap.visibility = View.VISIBLE
        magnifierWrap.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val spot = MagnifierPlacement.place(
            anchorX = anchorX,
            anchorY = anchorY,
            popupWidth = magnifierWrap.measuredWidth,
            popupHeight = magnifierWrap.measuredHeight,
            screenWidth = screenBounds.width(),
            screenHeight = screenBounds.height(),
            inset = inset.toInt(),
            gap = gap.toInt(),
        )
        magnifierWrap.translationX = spot.x.toFloat()
        magnifierWrap.translationY = spot.y.toFloat()
    }

    private companion object {
        const val MAGNIFIER_INSET_DP = 8f
        const val MAGNIFIER_GAP_DP = 24f
    }
}
