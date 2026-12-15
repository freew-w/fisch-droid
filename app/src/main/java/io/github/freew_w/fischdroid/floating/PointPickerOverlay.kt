package io.github.freew_w.fischdroid.floating

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import io.github.freew_w.fischdroid.R
import io.github.freew_w.fischdroid.ui.toHexColor

/**
 * Point picker: samples one pixel of the frozen frame. The magnifier plus colour readout follows the
 * finger; the cursor is placed on release and re-pressing restarts the selection.
 */
class PointPickerOverlay(
    private val context: Context,
    private val windowManager: WindowManager,
    private val screenBounds: Rect,
    private val frame: Bitmap,
    private val onConfirm: (color: Int) -> Unit,
    private val onCancel: () -> Unit,
) {

    private val root: View =
        LayoutInflater.from(context).inflate(R.layout.view_point_picker, null, false)

    private val picker = root.findViewById<PointPickerView>(R.id.point_picker_view)
    private val confirm = root.findViewById<MaterialButton>(R.id.point_picker_confirm)
    private val cancel = root.findViewById<MaterialButton>(R.id.point_picker_cancel)
    private val magnifierWrap = root.findViewById<View>(R.id.point_picker_magnifier_wrap)
    private val magnifier = root.findViewById<MagnifierView>(R.id.point_picker_magnifier)
    private val swatch = root.findViewById<View>(R.id.point_picker_swatch)
    private val hex = root.findViewById<TextView>(R.id.point_picker_hex)

    private val density = context.resources.displayMetrics.density
    private val inset = MAGNIFIER_INSET_DP * density
    private val gap = MAGNIFIER_GAP_DP * density

    private var shown = false
    private var sampled = Color.TRANSPARENT

    init {
        picker.setFrame(frame)
        magnifier.setFrame(frame)

        picker.onPointerPressed = { x, y ->
            confirm.isEnabled = false
            showMagnifier(x, y)
            updateReadout(x, y)
        }
        picker.onPointerMoved = { x, y ->
            showMagnifier(x, y)
            updateReadout(x, y)
        }
        picker.onPointerReleased = { x, y ->
            magnifierWrap.visibility = View.GONE
            updateReadout(x, y)
            confirm.isEnabled = true
        }

        confirm.setOnClickListener { onConfirm(sampled) }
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

    private fun updateReadout(frameX: Int, frameY: Int) {
        sampled = runCatching { frame.getPixel(frameX, frameY) }.getOrDefault(Color.TRANSPARENT)
        swatch.backgroundTintList = ColorStateList.valueOf(sampled)
        hex.text = sampled.toHexColor()
    }

    /** Keeps the magnifier next to the finger, flipping/clamping so it stays on screen. */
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
