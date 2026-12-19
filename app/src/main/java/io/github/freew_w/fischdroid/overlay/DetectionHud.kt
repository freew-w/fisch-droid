package io.github.freew_w.fischdroid.overlay

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.WindowManager
import androidx.core.content.ContextCompat
import androidx.core.graphics.ColorUtils
import io.github.freew_w.fischdroid.R
import io.github.freew_w.fischdroid.automation.DetectionHudSink
import io.github.freew_w.fischdroid.detection.Bar
import io.github.freew_w.fischdroid.detection.Fish
import io.github.freew_w.fischdroid.detection.Note
import io.github.freew_w.fischdroid.detection.ShakeButton
import io.github.freew_w.fischdroid.detection.SoulJudgement

/**
 * Full-screen, non-touchable debug HUD that draws the latest detections.
 *
 * The pipeline calls the sink methods from its worker thread; this class coalesces identical
 * updates and posts the actual view mutation to the main thread.
 */
class DetectionHud(
    private val service: AccessibilityService,
    private val drawY: () -> Float,
    private val trackRight: () -> Float,
    private val trackCenterY: () -> Float,
) : DetectionHudSink {
    private class HudView(
        context: Context,
        private val drawY: () -> Float,
        private val trackRight: () -> Float,
        private val trackCenterY: () -> Float,
    ) : View(context) {
        private val density = resources.displayMetrics.density

        private fun dp(value: Float): Float = value * density

        private val barHeight = dp(8f)
        private val barStroke = dp(2f)
        private val fishRadius = dp(6f)
        private val fishHaloStroke = dp(2f)
        private val fishStroke = dp(2f)
        private val shakeStroke = dp(3f)
        private val noteRadius = dp(7f)
        private val noteHaloStroke = dp(2f)
        private val noteStroke = dp(2f)

        private val secondary = ContextCompat.getColor(context, R.color.md_secondary)
        private val onSecondary = ContextCompat.getColor(context, R.color.md_on_secondary)
        private val primary = ContextCompat.getColor(context, R.color.md_primary)
        private val onPrimary = ContextCompat.getColor(context, R.color.md_on_primary)
        private val surface = ContextCompat.getColor(context, R.color.md_surface)
        private val onSurface = ContextCompat.getColor(context, R.color.md_on_surface)
        private val error = ContextCompat.getColor(context, R.color.md_error)
        private val resonanceText = context.getString(R.string.hud_resonance)
        private val resonanceTextSize = dp(18f)
        private val halo = ColorUtils.setAlphaComponent(surface, 180)

        private val barHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = halo
            style = Paint.Style.FILL
        }
        private val barFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = secondary
            style = Paint.Style.FILL
        }
        private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onSecondary
            style = Paint.Style.STROKE
            strokeWidth = barStroke
        }
        private val fishHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = halo
            style = Paint.Style.STROKE
            strokeWidth = fishHaloStroke
        }
        private val fishFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primary
            style = Paint.Style.FILL
        }
        private val fishPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onPrimary
            style = Paint.Style.STROKE
            strokeWidth = fishStroke
        }
        private val shakePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = secondary
            style = Paint.Style.STROKE
            strokeWidth = shakeStroke
            strokeCap = Paint.Cap.ROUND
        }
        private val noteHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = halo
            style = Paint.Style.STROKE
            strokeWidth = noteHaloStroke
        }
        private val noteFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = primary
            style = Paint.Style.FILL
        }
        private val notePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onPrimary
            style = Paint.Style.STROKE
            strokeWidth = noteStroke
        }
        private val resonanceTextHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = halo
            style = Paint.Style.STROKE
            strokeWidth = dp(2f)
            textSize = resonanceTextSize
            textAlign = Paint.Align.LEFT
            typeface = Typeface.DEFAULT_BOLD
        }
        private val resonanceTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = onSurface
            style = Paint.Style.FILL
            textSize = resonanceTextSize
            textAlign = Paint.Align.LEFT
            typeface = Typeface.DEFAULT_BOLD
        }

        /**
         * A shake sighting the pipeline refused to tap because it lands inside the blocked region:
         * dashed and in the error colour, so it never reads as a real detection.
         */
        private val shakeBlockedPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = error
            style = Paint.Style.STROKE
            strokeWidth = shakeStroke
            strokeCap = Paint.Cap.ROUND
            pathEffect = DashPathEffect(floatArrayOf(dp(8f), dp(6f)), 0f)
        }

        var fish: Fish? = null
        var bar: Bar? = null
        var notes: List<Note> = emptyList()
        var resonance = false
        var soulJudgement: SoulJudgement? = null
        var shake: ShakeButton? = null
        var shakeBlocked = false

        fun clearDetections() {
            fish = null
            bar = null
            notes = emptyList()
            resonance = false
            soulJudgement = null
            shake = null
            shakeBlocked = false
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)

            // Shared horizontal baseline: every marker is centred vertically on the HUD line.
            val centerY = drawY()
            val barRadius = barHeight / 2f
            val haloPad = dp(2f)

            if (resonance) {
                val textWidth = resonanceTextPaint.measureText(resonanceText)
                val x = minOf(trackRight() + dp(16f), width - textWidth - dp(8f))
                val metrics = resonanceTextPaint.fontMetrics
                val baseline = trackCenterY() - (metrics.ascent + metrics.descent) / 2f
                canvas.drawText(resonanceText, x, baseline, resonanceTextHaloPaint)
                canvas.drawText(resonanceText, x, baseline, resonanceTextPaint)
            }

            // Halos go down first so each theme-coloured marker keeps a contrasting edge
            // over bright water or dark cave frames.
            bar?.let {
                canvas.drawRoundRect(
                    it.x1.toFloat() - haloPad,
                    centerY - barRadius - haloPad,
                    it.x2.toFloat() + haloPad,
                    centerY + barRadius + haloPad,
                    barRadius + haloPad,
                    barRadius + haloPad,
                    barHaloPaint,
                )
            }

            bar?.let {
                canvas.drawRoundRect(
                    it.x1.toFloat(),
                    centerY - barRadius,
                    it.x2.toFloat(),
                    centerY + barRadius,
                    barRadius,
                    barRadius,
                    barFillPaint,
                )
                canvas.drawRoundRect(
                    it.x1.toFloat(),
                    centerY - barRadius,
                    it.x2.toFloat(),
                    centerY + barRadius,
                    barRadius,
                    barRadius,
                    barPaint,
                )
            }

            fish?.let {
                canvas.drawCircle(
                    it.x.toFloat(), centerY, fishRadius + fishHaloStroke, fishHaloPaint
                )
                canvas.drawCircle(it.x.toFloat(), centerY, fishRadius, fishFillPaint)
                canvas.drawCircle(it.x.toFloat(), centerY, fishRadius, fishPaint)
            }

            notes.forEach { note ->
                val x = note.x.toFloat()
                val y = note.y.toFloat()
                canvas.drawCircle(x, y, noteRadius + noteHaloStroke, noteHaloPaint)
                canvas.drawCircle(x, y, noteRadius, noteFillPaint)
                canvas.drawCircle(x, y, noteRadius, notePaint)
            }

            soulJudgement?.let { event ->
                canvas.drawCircle(event.tapX.toFloat(), event.tapY.toFloat(), dp(18f), shakePaint)
                val targetX = event.targetX.toFloat()
                val targetY = event.targetY.toFloat()
                canvas.drawLine(
                    targetX,
                    targetY - dp(28f),
                    targetX,
                    targetY + dp(28f),
                    fishPaint,
                )
                event.indicatorX?.let {
                    canvas.drawCircle(it.toFloat(), targetY, noteRadius, noteFillPaint)
                }
            }

            shake?.let {
                val centerX = it.centerX.toFloat()
                val y = it.centerY.toFloat()
                val radius = it.radius.toFloat()
                val ringPaint = if (shakeBlocked) shakeBlockedPaint else shakePaint
                canvas.drawCircle(centerX, y, radius, ringPaint)
            }
        }
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val windowManager =
        service.getSystemService(AccessibilityService.WINDOW_SERVICE) as WindowManager

    private var hudView: HudView? = null
    private var lastFish: Fish? = null
    private var lastBar: Bar? = null
    private var lastNotes: List<Note> = emptyList()
    private var lastResonance = false
    private var lastSoulJudgement: SoulJudgement? = null
    private var lastShake: ShakeButton? = null
    private var lastShakeBlocked = false
    private var shakeVisible = false

    @Synchronized
    fun show() {
        if (hudView != null) return

        val view = HudView(service, drawY, trackRight, trackCenterY).apply {
            isClickable = false
            isFocusable = false
        }

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        )

        windowManager.addView(view, params)
        hudView = view
        lastFish = null
        lastBar = null
        lastNotes = emptyList()
        lastResonance = false
        lastSoulJudgement = null
        lastShake = null
        shakeVisible = false
    }

    @Synchronized
    fun hide() {
        val view = hudView ?: return
        runCatching { windowManager.removeView(view) }
        hudView = null
        lastFish = null
        lastBar = null
        lastNotes = emptyList()
        lastResonance = false
        lastSoulJudgement = null
        lastShake = null
        shakeVisible = false
    }

    @Synchronized
    override fun showMinigame(
        fish: Fish?,
        bar: Bar?,
        notes: List<Note>,
        resonance: Boolean,
        soulJudgement: SoulJudgement?,
    ) {
        if (fish == lastFish && bar == lastBar &&
            notes == lastNotes && resonance == lastResonance &&
            soulJudgement == lastSoulJudgement
        ) return
        lastFish = fish
        lastBar = bar
        lastNotes = notes
        lastResonance = resonance
        lastSoulJudgement = soulJudgement
        mainHandler.post {
            hudView?.let {
                it.fish = fish
                it.bar = bar
                it.notes = notes
                it.resonance = resonance
                it.soulJudgement = soulJudgement
                it.invalidate()
            }
        }
    }

    @Synchronized
    override fun showShake(button: ShakeButton?, blocked: Boolean) {
        if (shakeVisible && button == lastShake && blocked == lastShakeBlocked) return
        shakeVisible = true
        lastShake = button
        lastShakeBlocked = blocked
        mainHandler.post {
            hudView?.let {
                it.shake = button
                it.shakeBlocked = blocked
                it.invalidate()
            }
        }
    }

    @Synchronized
    override fun clear() {
        if (lastFish == null && lastBar == null && lastNotes.isEmpty() &&
            !lastResonance && lastSoulJudgement == null && !shakeVisible
        ) return
        lastFish = null
        lastBar = null
        lastNotes = emptyList()
        lastResonance = false
        lastSoulJudgement = null
        lastShake = null
        lastShakeBlocked = false
        shakeVisible = false
        mainHandler.post {
            hudView?.let {
                it.clearDetections()
                it.invalidate()
            }
        }
    }
}
