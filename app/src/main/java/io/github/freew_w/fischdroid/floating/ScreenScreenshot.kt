package io.github.freew_w.fischdroid.floating

import android.accessibilityservice.AccessibilityService
import android.graphics.Bitmap
import android.os.Build
import android.view.Display
import androidx.core.content.ContextCompat

/**
 * One-shot display screenshot through the accessibility service. Used by the pickers when
 * MediaProjection has no fresh frame to give, which happens whenever the screen is static.
 */
internal fun captureScreen(service: AccessibilityService, onResult: (Bitmap?) -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
        onResult(null)
        return
    }
    runCatching {
        service.takeScreenshot(
            Display.DEFAULT_DISPLAY,
            ContextCompat.getMainExecutor(service),
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(screenshot: AccessibilityService.ScreenshotResult) {
                    val buffer = screenshot.hardwareBuffer
                    val bitmap = runCatching {
                        val wrapped = Bitmap.wrapHardwareBuffer(buffer, screenshot.colorSpace)
                        wrapped?.copy(Bitmap.Config.ARGB_8888, false)?.also { wrapped.recycle() }
                    }.getOrNull()
                    buffer.close()
                    onResult(bitmap)
                }

                override fun onFailure(errorCode: Int) {
                    onResult(null)
                }
            },
        )
    }.onFailure { onResult(null) }
}
