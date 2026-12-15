package io.github.freew_w.fischdroid.floating

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.appcompat.R as AppCompatR
import kotlin.math.roundToInt

/**
 * Frozen frame plus a cursor for sampling one pixel.
 *
 * The cursor is placed on release; pressing again discards the previous cursor and starts a new
 * selection (the magnifier follows the finger meanwhile). Cursor and frame coordinates are the same
 * space, so the sampled pixel is exactly the one under the crosshair.
 */
class PointPickerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    /** Finger moved while down, in frame pixels. */
    var onPointerMoved: ((x: Int, y: Int) -> Unit)? = null

    /** Finger released: the cursor is now placed here (frame pixels). */
    var onPointerReleased: ((x: Int, y: Int) -> Unit)? = null

    /** Down: the previous cursor is discarded and the magnifier should appear. */
    var onPointerPressed: ((x: Int, y: Int) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val themed = context

    private var frame: Bitmap? = null

    private var cursorX = -1
    private var cursorY = -1
    private var pressing = false

    private val destination = Rect()

    private val scrimPaint = Paint().apply { color = Color.argb(48, 0, 0, 0) }
    private val cursorShadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f * density
        color = Color.argb(140, 0, 0, 0)
    }
    private val cursorPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = themed.themeColor(AppCompatR.attr.colorPrimary, Color.CYAN)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.WHITE
    }

    fun setFrame(bitmap: Bitmap) {
        frame = bitmap
        cursorX = -1
        cursorY = -1
        pressing = false
        invalidate()
    }

    /** Selected pixel in frame coordinates, or null before the first release. */
    fun cursor(): Pair<Int, Int>? =
        if (cursorX < 0 || cursorY < 0) null else cursorX to cursorY

    override fun onDraw(canvas: Canvas) {
        val bitmap = frame ?: return
        if (width == 0 || height == 0) return

        destination.set(0, 0, width, height)
        canvas.drawBitmap(bitmap, null, destination, null)
        // Light scrim keeps the cursor and chrome readable over bright frames.
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), scrimPaint)

        if (cursorX < 0 || cursorY < 0) return
        val scaleX = width / bitmap.width.toFloat()
        val scaleY = height / bitmap.height.toFloat()
        val x = cursorX * scaleX
        val y = cursorY * scaleY
        val radius = CURSOR_RADIUS_DP * density

        for (paint in listOf(cursorShadowPaint, cursorPaint)) {
            canvas.drawCircle(x, y, radius, paint)
            canvas.drawLine(x - radius * 2f, y, x + radius * 2f, y, paint)
            canvas.drawLine(x, y - radius * 2f, x, y + radius * 2f, paint)
        }
        canvas.drawCircle(x, y, 1.8f * density, dotPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bitmap = frame ?: return false
        if (width == 0 || height == 0) return false
        val scaleX = width / bitmap.width.toFloat()
        val scaleY = height / bitmap.height.toFloat()
        val frameX = (event.x / scaleX).toInt().coerceIn(0, bitmap.width - 1)
        val frameY = (event.y / scaleY).toInt().coerceIn(0, bitmap.height - 1)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                // A new gesture restarts the selection: the old cursor is discarded immediately.
                cursorX = -1
                cursorY = -1
                pressing = true
                onPointerPressed?.invoke(frameX, frameY)
                invalidate()
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (!pressing) return true
                onPointerMoved?.invoke(frameX, frameY)
                return true
            }

            MotionEvent.ACTION_UP -> {
                if (!pressing) return true
                pressing = false
                performClick()
                cursorX = frameX
                cursorY = frameY
                onPointerReleased?.invoke(frameX, frameY)
                invalidate()
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                pressing = false
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private companion object {
        const val CURSOR_RADIUS_DP = 10f
    }
}
