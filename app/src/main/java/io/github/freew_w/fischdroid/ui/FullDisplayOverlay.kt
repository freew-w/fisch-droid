package io.github.freew_w.fischdroid.ui

import android.content.Context
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import androidx.window.layout.WindowMetricsCalculator

/**
 * Layout params for a full-display accessibility overlay that draws in absolute capture pixels.
 *
 * Do not use MATCH_PARENT for these windows: WindowManager fits it to the safe area, so on a
 * phone with a display cutout the window starts at the cutout edge (Redmi 13C: x=68 in landscape)
 * and every rectangle or marker is shifted by the cutout width. Explicit maximum-display bounds
 * keep window coordinates equal to screen and capture coordinates.
 */
fun fullDisplayOverlayParams(
    context: Context,
    flags: Int,
): WindowManager.LayoutParams {
    val bounds = WindowMetricsCalculator.getOrCreate()
        .computeMaximumWindowMetrics(context).bounds
    return WindowManager.LayoutParams(
        bounds.width(),
        bounds.height(),
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        flags,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        x = bounds.left
        y = bounds.top
    }
}
