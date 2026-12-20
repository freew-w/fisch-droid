package io.github.freew_w.fischdroid.floating

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.view.View
import android.view.WindowManager
import androidx.appcompat.R as AppCompatR
import io.github.freew_w.fischdroid.ui.fullDisplayOverlayParams

/**
 * Display-only rectangle overlay for one selected region.
 *
 * Mirrors the detection HUD: a full-screen, non-touchable accessibility overlay that draws the
 * region in absolute screen pixels and never receives input.
 */
class RegionHighlight(
    private val context: Context,
    private val windowManager: WindowManager,
) {

    private val view = HighlightView(context)
    private var attached = false
    private var params: WindowManager.LayoutParams? = null

    /** Shows the rectangle for [region] (capture/screen pixels) tinted with [accent]. */
    fun show(region: Rect, accent: Int) {
        view.setRegion(region, accent)
        val next = fullDisplayOverlayParams(context, OVERLAY_FLAGS)
        if (!attached) {
            runCatching { windowManager.addView(view, next) }
            params = next
            attached = true
        } else {
            val current = params
            if (current == null || current.width != next.width || current.height != next.height ||
                current.x != next.x || current.y != next.y
            ) {
                runCatching { windowManager.updateViewLayout(view, next) }
                params = next
            }
            view.invalidate()
        }
    }

    fun hide() {
        if (!attached) return
        runCatching { windowManager.removeView(view) }
        attached = false
        params = null
    }

    private class HighlightView(context: Context) : View(context) {
        private val density = resources.displayMetrics.density
        private var region = Rect()

        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
        }
        private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 2.5f * density
        }
        private val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeWidth = 5f * density
            color = Color.argb(150, 0, 0, 0)
        }

        init {
            isClickable = false
            isFocusable = false
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        }

        fun setRegion(rect: Rect, accent: Int) {
            region = Rect(rect)
            fillPaint.color = Color.argb(48, Color.red(accent), Color.green(accent), Color.blue(accent))
            strokePaint.color = accent
        }

        override fun onDraw(canvas: Canvas) {
            if (region.isEmpty) return

            // Keep the outline the same weight at every screen density; the rectangle is in px.
            val inset = strokePaint.strokeWidth / 2f
            canvas.drawRect(
                region.left + inset,
                region.top + inset,
                region.right - inset,
                region.bottom - inset,
                fillPaint,
            )
            canvas.drawRect(region, haloPaint)
            canvas.drawRect(
                region.left + inset,
                region.top + inset,
                region.right - inset,
                region.bottom - inset,
                strokePaint,
            )
        }
    }

    companion object {
        private val OVERLAY_FLAGS = WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS

        /** Theme color for a region highlight, the same for blocked and track regions. */
        fun accentFor(context: Context): Int =
            context.themeColor(AppCompatR.attr.colorPrimary, Color.CYAN)
    }
}
