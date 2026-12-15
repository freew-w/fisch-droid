package io.github.freew_w.fischdroid.floating

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.View
import kotlin.math.roundToInt
import io.github.freew_w.fischdroid.R
import com.google.android.material.R as MaterialR

/**
 * Nearest-neighbour magnifier around one pixel of a frozen frame.
 *
 * The viewport is `size / zoom` frame pixels wide, centred on [setFocus], so the crosshair sits on
 * the pixel under the cursor and each source pixel is painted as a crisp [zoom]×[zoom] square.
 */
class MagnifierView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    /** Theme lookup receiver; `themeColor` needs a Context, not the Paint in `apply` blocks. */
    private val themed = context

    private val density = resources.displayMetrics.density

    private var frame: Bitmap? = null
    private var focusX = 0f
    private var focusY = 0f

    /** Frame pixels per view pixel; 6 keeps individual pixels legible at a 132 dp popup. */
    var zoom: Float = 6f
        set(value) {
            field = value.coerceAtLeast(1f)
            invalidate()
        }

    private val imagePaint = Paint().apply {
        isFilterBitmap = false
        isAntiAlias = false
    }
    private val backgroundPaint = Paint().apply {
        color = themed.themeColor(MaterialR.attr.colorSurfaceContainerHighest, Color.DKGRAY)
    }
    private val crosshairShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.argb(150, 0, 0, 0)
        strokeWidth = 3f * density
    }
    private val crosshairPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = Color.WHITE
        strokeWidth = 1.5f * density
    }
    private val pixelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        color = themed.themeColor(androidx.appcompat.R.attr.colorPrimary, Color.CYAN)
        strokeWidth = 1.5f * density
    }

    private val source = Rect()
    private val destination = RectF()

    init {
        contentDescription = context.getString(R.string.floating_magnifier_desc)
    }

    fun setFrame(bitmap: Bitmap?) {
        frame = bitmap
        invalidate()
    }

    /** Centres the viewport on a frame pixel. */
    fun setFocus(x: Int, y: Int) {
        focusX = x.toFloat()
        focusY = y.toFloat()
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPaint(backgroundPaint)
        val bitmap = frame ?: return
        if (width == 0 || height == 0) return

        // An odd number of source pixels keeps one pixel exactly under the crosshair, and taking
        // the count as an integer keeps the pixel grid aligned with the frame.
        val columns = (width / zoom).roundToInt().coerceAtLeast(1) or 1
        val rows = (height / zoom).roundToInt().coerceAtLeast(1) or 1
        val left = focusX.roundToInt() - columns / 2
        val top = focusY.roundToInt() - rows / 2
        source.set(left, top, left + columns, top + rows)
        destination.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawBitmap(bitmap, source, destination, imagePaint)

        // The centre pixel's cell in the view, so the outline lands on the sampled pixel exactly.
        val cellWidth = width / columns.toFloat()
        val cellHeight = height / rows.toFloat()
        val pixelLeft = (columns / 2) * cellWidth
        val pixelTop = (rows / 2) * cellHeight
        val centreX = width / 2f
        val centreY = height / 2f

        // Crosshair: full-width/height guides with a dark underlay so they read on any frame.
        for (paint in listOf(crosshairShadowPaint, crosshairPaint)) {
            canvas.drawLine(0f, centreY, width.toFloat(), centreY, paint)
            canvas.drawLine(centreX, 0f, centreX, height.toFloat(), paint)
        }

        canvas.drawRect(
            pixelLeft,
            pixelTop,
            pixelLeft + cellWidth,
            pixelTop + cellHeight,
            pixelPaint,
        )
    }
}
