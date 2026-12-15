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
 * handles, and shows a magnifier above the finger while a corner moves. Once a rectangle settles,
 * an arrow pad beside the released handle nudges it by 1 px per tap for pixel-perfect alignment.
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
    private val nudgeWrap = root.findViewById<View>(R.id.region_picker_nudge_wrap)

    private val density = context.resources.displayMetrics.density
    private val inset = MAGNIFIER_INSET_DP * density
    private val gap = MAGNIFIER_GAP_DP * density

    private var shown = false

    init {
        picker.setFrame(frame)
        magnifier.setFrame(frame)

        picker.onConfirmableChanged = { confirm.isEnabled = it }
        picker.onCornerMoved = { x, y -> showMagnifier(x, y) }
        picker.onDragStarted = {
            magnifierWrap.visibility = View.GONE
            nudgeWrap.visibility = View.GONE
        }
        picker.onDragFinished = { showNudgePad() }

        root.findViewById<View>(R.id.region_picker_nudge_up)
            .setOnClickListener { nudge(0, -1) }
        root.findViewById<View>(R.id.region_picker_nudge_down)
            .setOnClickListener { nudge(0, 1) }
        root.findViewById<View>(R.id.region_picker_nudge_left)
            .setOnClickListener { nudge(-1, 0) }
        root.findViewById<View>(R.id.region_picker_nudge_right)
            .setOnClickListener { nudge(1, 0) }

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

    private fun nudge(dx: Int, dy: Int) {
        picker.nudgeLastHandle(dx, dy)
        showNudgePad()
    }

    /**
     * Keeps the magnifier on the handle the last drag released on and places the arrow pad beside
     * the magnifier, so both stay visible while nudging. Hides both when no rectangle is drawn.
     */
    private fun showNudgePad() {
        val region = picker.bounds()
        val handle = picker.lastHandle()
        if (region == null || handle == RegionPickerView.Handle.NONE) {
            nudgeWrap.visibility = View.GONE
            magnifierWrap.visibility = View.GONE
            return
        }
        val cornerX = if (handle == RegionPickerView.Handle.TOP_LEFT) region.left else region.right
        val cornerY = if (handle == RegionPickerView.Handle.TOP_LEFT) region.top else region.bottom
        val magnifierSpot = showMagnifier(cornerX, cornerY)

        nudgeWrap.visibility = View.VISIBLE
        nudgeWrap.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        val padWidth = nudgeWrap.measuredWidth
        val padHeight = nudgeWrap.measuredHeight
        val toTheRight = magnifierSpot.x + magnifierWrap.measuredWidth + gap
        val maxLeft = screenBounds.width() - inset - padWidth
        val padX = if (toTheRight <= maxLeft) {
            toTheRight
        } else {
            (magnifierSpot.x - gap - padWidth).coerceAtLeast(inset)
        }
        val padY = magnifierSpot.y.coerceIn(
            inset.toInt(),
            maxOf(inset.toInt(), screenBounds.height() - inset.toInt() - padHeight),
        )
        nudgeWrap.translationX = padX
        nudgeWrap.translationY = padY.toFloat()
    }

    /** Anchors the magnifier on a frame point, flipping/clamping so it stays on screen. */
    private fun showMagnifier(frameX: Int, frameY: Int): MagnifierSpot {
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
        return spot
    }

    private companion object {
        const val MAGNIFIER_INSET_DP = 8f
        const val MAGNIFIER_GAP_DP = 24f
    }
}
