package io.github.freew_w.fischdroid.floating

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import io.github.freew_w.fischdroid.R
import com.google.android.material.R as MaterialR

/**
 * Visible resize handle for the bottom-right corner of the floating menu.
 *
 * Reports raw screen deltas so the menu can resize without the handle's own position feeding back
 * into the drag (the window grows underneath the finger while it is held).
 */
class ResizeGripView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    /** Raw touch delta since the previous move, in screen pixels. */
    var onResize: ((dx: Float, dy: Float) -> Unit)? = null

    /** Theme lookup receiver; `themeColor` needs a Context, not the Paint in `apply` blocks. */
    private val themed = context

    private val density = resources.displayMetrics.density
    private val edgeRect = RectF()
    private val accent = themed.themeColor(MaterialR.attr.colorOnSurfaceVariant, Color.GRAY)

    private val backgroundPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(28, Color.red(accent), Color.green(accent), Color.blue(accent))
    }
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = accent
        strokeWidth = 1.6f * density
        strokeCap = Paint.Cap.ROUND
    }

    private var lastRawX = 0f
    private var lastRawY = 0f

    init {
        isClickable = true
        contentDescription = context.getString(R.string.floating_resize)
    }

    override fun onDraw(canvas: Canvas) {
        val inset = 1f * density
        val radius = 8f * density
        edgeRect.set(inset, inset, width - inset, height - inset)
        canvas.drawRoundRect(
            edgeRect,
            radius,
            radius,
            backgroundPaint,
        )

        val margin = 7f * density
        val step = 5f * density
        for (index in 0..2) {
            val startX = width - margin - index * step
            val startY = height - margin
            val endX = width - margin
            val endY = height - margin - index * step
            canvas.drawLine(startX, startY, endX, endY, linePaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                lastRawX = event.rawX
                lastRawY = event.rawY
                isPressed = true
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                val dx = event.rawX - lastRawX
                val dy = event.rawY - lastRawY
                lastRawX = event.rawX
                lastRawY = event.rawY
                if (dx != 0f || dy != 0f) onResize?.invoke(dx, dy)
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (event.actionMasked == MotionEvent.ACTION_UP) performClick()
                isPressed = false
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
