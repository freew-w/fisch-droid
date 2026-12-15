package io.github.freew_w.fischdroid.floating

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import androidx.appcompat.R as AppCompatR
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Frozen frame plus the region rectangle drawn on top of it.
 *
 * The rectangle lives in frame pixels; touches are mapped through the frame-to-view scale, so the
 * rectangle stays exact even if the preview is scaled. The first drag starts the rectangle at the
 * touch point; once drawn, only its corner handles resize it from the opposite corner. Touches
 * elsewhere on the frame are ignored, so a new selection means cancelling and picking again. After
 * a drag the corner the finger released on is remembered so arrow buttons can nudge it by 1 px.
 */
class RegionPickerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : View(context, attrs, defStyleAttr) {

    enum class Handle { NONE, TOP_LEFT, BOTTOM_RIGHT }

    /** Fired while the finger moves during a drag, with the finger position in frame pixels. */
    var onCornerMoved: ((x: Int, y: Int) -> Unit)? = null

    /** Fired on press when a drag begins, so the magnifier and nudge pad can step aside. */
    var onDragStarted: (() -> Unit)? = null

    /** Fired on release, so the magnifier can hide and the nudge pad can appear. */
    var onDragFinished: (() -> Unit)? = null

    /** Fired whenever the rectangle becomes large enough to confirm (or stops being so). */
    var onConfirmableChanged: ((Boolean) -> Unit)? = null

    private val density = resources.displayMetrics.density
    private val themed = context

    private var frame: Bitmap? = null
    private val rect = RectF()

    private var dragging = Handle.NONE
    private var lastHandle = Handle.NONE
    private var anchorX = 0f
    private var anchorY = 0f
    private var confirmable = false

    private val scrimPaint = Paint().apply { color = Color.argb(90, 0, 0, 0) }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        val primary = themed.themeColor(AppCompatR.attr.colorPrimary, Color.CYAN)
        color = Color.argb(48, Color.red(primary), Color.green(primary), Color.blue(primary))
    }
    private val outlinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = themed.themeColor(AppCompatR.attr.colorPrimary, Color.CYAN)
    }
    private val handleFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(themed, android.R.color.white)
    }
    private val handleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f * density
        color = themed.themeColor(AppCompatR.attr.colorPrimary, Color.CYAN)
    }

    private val drawnRect = RectF()
    private val destination = RectF()
    private val handleSize = HANDLE_DP * density

    fun setFrame(bitmap: Bitmap) {
        frame = bitmap
        rect.setEmpty()
        dragging = Handle.NONE
        lastHandle = Handle.NONE
        setConfirmable(false)
        invalidate()
    }

    /** The corner the last drag released on, or [Handle.NONE] before any drag. */
    fun lastHandle(): Handle = lastHandle

    /** Moves [lastHandle] by whole frame pixels, keeping the rectangle inside the frame. */
    fun nudgeLastHandle(dx: Int, dy: Int) {
        val bitmap = frame ?: return
        val handle = lastHandle
        if (handle == Handle.NONE || rect.isEmpty) return
        var left = rect.left.roundToInt()
        var top = rect.top.roundToInt()
        var right = rect.right.roundToInt()
        var bottom = rect.bottom.roundToInt()
        when (handle) {
            Handle.TOP_LEFT -> {
                left = (left + dx).coerceIn(0, right - 1)
                top = (top + dy).coerceIn(0, bottom - 1)
            }

            Handle.BOTTOM_RIGHT -> {
                right = (right + dx).coerceIn(left + 1, bitmap.width - 1)
                bottom = (bottom + dy).coerceIn(top + 1, bitmap.height - 1)
            }

            Handle.NONE -> return
        }
        rect.set(left.toFloat(), top.toFloat(), right.toFloat(), bottom.toFloat())
        setConfirmable(rect.width() >= MIN_SELECTION_PX && rect.height() >= MIN_SELECTION_PX)
        invalidate()
    }

    /** Current rectangle in frame pixels, or null when nothing meaningful is selected. */
    fun selection(): Rect? {
        if (rect.width() < MIN_SELECTION_PX || rect.height() < MIN_SELECTION_PX) return null
        return bounds()
    }

    /** The drawn rectangle in frame pixels, even while too small to confirm. */
    fun bounds(): Rect? {
        if (rect.isEmpty) return null
        return Rect(rect.left.roundToInt(), rect.top.roundToInt(), rect.right.roundToInt(), rect.bottom.roundToInt())
    }

    private fun setConfirmable(value: Boolean) {
        if (confirmable == value) return
        confirmable = value
        onConfirmableChanged?.invoke(value)
    }

    override fun onDraw(canvas: Canvas) {
        val bitmap = frame ?: return
        if (width == 0 || height == 0) return

        val scaleX = width / bitmap.width.toFloat()
        val scaleY = height / bitmap.height.toFloat()
        destination.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawBitmap(bitmap, null, destination, null)

        if (rect.isEmpty) return

        drawnRect.set(
            rect.left * scaleX,
            rect.top * scaleY,
            rect.right * scaleX,
            rect.bottom * scaleY,
        )

        // Dim everything outside the selection so the picked strip reads at a glance.
        canvas.drawRect(0f, 0f, width.toFloat(), drawnRect.top, scrimPaint)
        canvas.drawRect(0f, drawnRect.bottom, width.toFloat(), height.toFloat(), scrimPaint)
        canvas.drawRect(0f, drawnRect.top, drawnRect.left, drawnRect.bottom, scrimPaint)
        canvas.drawRect(drawnRect.right, drawnRect.top, width.toFloat(), drawnRect.bottom, scrimPaint)

        canvas.drawRect(drawnRect, fillPaint)
        canvas.drawRect(drawnRect, outlinePaint)

        drawHandle(canvas, drawnRect.left, drawnRect.top)
        drawHandle(canvas, drawnRect.right, drawnRect.bottom)
    }

    private fun drawHandle(canvas: Canvas, x: Float, y: Float) {
        val half = handleSize / 2f
        canvas.drawRect(x - half, y - half, x + half, y + half, handleFillPaint)
        canvas.drawRect(x - half, y - half, x + half, y + half, handleStrokePaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val bitmap = frame ?: return false
        if (width == 0 || height == 0) return false
        val scaleX = width / bitmap.width.toFloat()
        val scaleY = height / bitmap.height.toFloat()

        val frameX = (event.x / scaleX).coerceIn(0f, bitmap.width - 1f)
        val frameY = (event.y / scaleY).coerceIn(0f, bitmap.height - 1f)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (rect.isEmpty) {
                    // Fresh rectangle: the finger lands on one corner and drags the other.
                    anchorX = frameX
                    anchorY = frameY
                    rect.set(frameX, frameY, frameX, frameY)
                    dragging = Handle.BOTTOM_RIGHT
                } else {
                    val slop = HANDLE_TOUCH_DP * density
                    dragging = when {
                        distance(event.x, event.y, rect.left * scaleX, rect.top * scaleY) <= slop -> {
                            anchorX = rect.right
                            anchorY = rect.bottom
                            Handle.TOP_LEFT
                        }

                        distance(event.x, event.y, rect.right * scaleX, rect.bottom * scaleY) <= slop -> {
                            anchorX = rect.left
                            anchorY = rect.top
                            Handle.BOTTOM_RIGHT
                        }

                        // Outside the handles: the selection is settled; only Cancel starts over.
                        else -> Handle.NONE
                    }
                }
                if (dragging != Handle.NONE) {
                    onDragStarted?.invoke()
                    moveCorner(frameX, frameY)
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (dragging == Handle.NONE) return true
                moveCorner(frameX, frameY)
                return true
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (dragging == Handle.NONE) return true
                if (event.actionMasked == MotionEvent.ACTION_UP) {
                    performClick()
                    moveCorner(frameX, frameY)
                    snapToPixels()
                    lastHandle = nearestHandle(frameX, frameY)
                }
                dragging = Handle.NONE
                onDragFinished?.invoke()
                invalidate()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    /** Builds the rectangle from the fixed anchor and the moving finger, keeping it normalized. */
    private fun moveCorner(frameX: Float, frameY: Float) {
        rect.set(
            min(anchorX, frameX),
            min(anchorY, frameY),
            max(anchorX, frameX),
            max(anchorY, frameY),
        )
        setConfirmable(rect.width() >= MIN_SELECTION_PX && rect.height() >= MIN_SELECTION_PX)
        if (dragging != Handle.NONE) onCornerMoved?.invoke(frameX.roundToInt(), frameY.roundToInt())
        invalidate()
    }

    /** Rounds the rectangle to whole frame pixels so nudging and the final region agree. */
    private fun snapToPixels() {
        rect.set(
            rect.left.roundToInt().toFloat(),
            rect.top.roundToInt().toFloat(),
            rect.right.roundToInt().toFloat(),
            rect.bottom.roundToInt().toFloat(),
        )
    }

    /** Whichever corner the released finger sits on becomes the nudge target. */
    private fun nearestHandle(frameX: Float, frameY: Float): Handle {
        val toLeft = distance(frameX, frameY, rect.left, rect.top)
        val toRight = distance(frameX, frameY, rect.right, rect.bottom)
        return if (toLeft <= toRight) Handle.TOP_LEFT else Handle.BOTTOM_RIGHT
    }

    private fun distance(x1: Float, y1: Float, x2: Float, y2: Float): Float {
        val dx = x1 - x2
        val dy = y1 - y2
        return kotlin.math.hypot(dx, dy)
    }

    private companion object {
        const val MIN_SELECTION_PX = 8f
        const val HANDLE_DP = 14f
        const val HANDLE_TOUCH_DP = 28f
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
