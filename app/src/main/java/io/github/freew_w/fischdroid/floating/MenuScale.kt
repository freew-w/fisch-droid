package io.github.freew_w.fischdroid.floating

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.view.ContextThemeWrapper
import io.github.freew_w.fischdroid.R
import kotlin.math.roundToInt

/**
 * Default scale for the floating menu, chosen so the menu opens at a comfortable share of the
 * screen height instead of being clamped to the full height on a phone in landscape.
 */
internal object MenuScale {
    const val TARGET_HEIGHT_FRACTION = 0.65f
    const val MIN = 0.5f
    const val MAX = 1f

    fun forScreen(screenHeightPx: Int, defaultMenuHeightPx: Int): Float {
        if (screenHeightPx <= 0 || defaultMenuHeightPx <= 0) return MAX
        return (screenHeightPx * TARGET_HEIGHT_FRACTION / defaultMenuHeightPx)
            .coerceIn(MIN, MAX)
    }
}

/**
 * Owns the menu's density-scaled context and the sizes derived from it, so text, controls and
 * spacing shrink together. The button and pickers keep the service's own context at 1x.
 */
internal class MenuSizing(
    private val service: AccessibilityService,
    private val baseContext: Context,
) {
    var scale = 1f
        private set
    var context: Context = baseContext
        private set

    private val baseShadowPad =
        service.resources.getDimensionPixelSize(R.dimen.floating_shadow_pad)
    private val res: Resources get() = context.resources

    val shadowPad: Int get() = res.getDimensionPixelSize(R.dimen.floating_shadow_pad)
    val defaultWidth: Int
        get() = res.getDimensionPixelSize(R.dimen.floating_menu_width) + 2 * shadowPad
    val defaultHeight: Int
        get() = res.getDimensionPixelSize(R.dimen.floating_menu_height) + 2 * shadowPad
    val minWidth: Int
        get() = res.getDimensionPixelSize(R.dimen.floating_menu_min_width) + 2 * shadowPad
    val minHeight: Int
        get() = res.getDimensionPixelSize(R.dimen.floating_menu_min_height) + 2 * shadowPad

    /**
     * Recomputes the default scale for [screenHeightPx] and returns the ratio to the previous
     * scale (1 when unchanged).
     */
    fun updateForScreen(screenHeightPx: Int): Float {
        val naturalHeight = service.resources.getDimensionPixelSize(R.dimen.floating_menu_height) +
            2 * baseShadowPad
        val next = MenuScale.forScreen(screenHeightPx, naturalHeight)
        if (next == scale) return 1f
        val ratio = next / scale
        scale = next
        context = contextFor(next)
        return ratio
    }

    private fun contextFor(scale: Float): Context {
        if (scale == 1f) return baseContext
        val config = Configuration(service.resources.configuration)
        config.densityDpi = (config.densityDpi * scale).roundToInt()
        val scaled = service.createConfigurationContext(config)
        return ContextThemeWrapper(scaled, R.style.Theme_FischDroid)
    }
}
