package io.github.freew_w.fischdroid.services

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.graphics.createBitmap
import androidx.window.layout.WindowMetricsCalculator
import io.github.freew_w.fischdroid.Orchestrator
import io.github.freew_w.fischdroid.R
import io.github.freew_w.fischdroid.detection.FramePixels
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.concurrent.CopyOnWriteArraySet

class ScreenCaptureService : Service() {
    companion object {
        private const val TAG = "ScreenCaptureService"
        private const val CHANNEL_ID = "screen_capture_channel"

        private const val EXTRA_ACTION = "ACTION"
        private const val ACTION_STOP = "STOP"
        private const val EXTRA_RESULT_CODE = "resultCode"
        private const val EXTRA_RESULT_DATA = "data"

        /** Builds the start request for a granted [MediaProjectionManager] consent result. */
        fun startIntent(context: Context, resultCode: Int, data: Intent): Intent =
            Intent(context, ScreenCaptureService::class.java)
                .putExtra(EXTRA_RESULT_CODE, resultCode)
                .putExtra(EXTRA_RESULT_DATA, data)

        /** Builds the request that ends a running capture session. */
        fun stopIntent(context: Context): Intent =
            Intent(context, ScreenCaptureService::class.java).putExtra(EXTRA_ACTION, ACTION_STOP)

        /** True while a capture session is live. Read by the main screen in the same process. */
        @Volatile
        var isActive: Boolean = false
            private set

        private val stateListeners = CopyOnWriteArraySet<(Boolean) -> Unit>()

        /** Registers [listener] and immediately reports the current state. */
        fun addStateListener(listener: (Boolean) -> Unit) {
            stateListeners += listener
            listener(isActive)
        }

        fun removeStateListener(listener: (Boolean) -> Unit) {
            stateListeners -= listener
        }

        private fun setActive(active: Boolean) {
            if (isActive == active) return
            isActive = active
            stateListeners.forEach { it(active) }
        }

        /**
         * One pending frozen-frame request. Guarded by [frameRequestLock] because it is armed from
         * the main thread and consumed on the capture worker.
         */
        private val frameRequestLock = Any()
        private var frameRequest: ((Bitmap?) -> Unit)? = null

        /**
         * Delivers a cropped copy of the next captured frame on the main thread, or null when no
         * capture session is live (or one ends before a frame arrives). Only one request is kept:
         * arming a second one completes the first with null, so a picker can never wait forever.
         */
        fun requestFrame(callback: (Bitmap?) -> Unit) {
            if (!isActive) {
                Handler(Looper.getMainLooper()).post { callback(null) }
                return
            }
            val previous = synchronized(frameRequestLock) {
                frameRequest.also { frameRequest = callback }
            }
            previous?.let { stale -> Handler(Looper.getMainLooper()).post { stale(null) } }
        }

        /** Copies the current frame for a waiting picker. Called on the capture worker. */
        private fun deliverFrame(image: Image, width: Int, height: Int) {
            val request = synchronized(frameRequestLock) {
                frameRequest.also { frameRequest = null }
            } ?: return
            val frozen = runCatching {
                val plane = image.planes[0]
                val pixelStride = plane.pixelStride
                val bufferWidth = maxOf(
                    image.width,
                    (plane.rowStride + pixelStride - 1) / pixelStride,
                )
                val buffer = plane.buffer
                buffer.rewind()
                val full = createBitmap(bufferWidth, height)
                full.copyPixelsFromBuffer(buffer)
                // The bitmap is stride padded to bufferWidth; crop back to the visible width so
                // screen coordinates map 1:1 onto the frozen frame.
                if (bufferWidth == width) {
                    full
                } else {
                    Bitmap.createBitmap(full, 0, 0, width, height).also { full.recycle() }
                }
            }.getOrNull()
            Handler(Looper.getMainLooper()).post { request(frozen) }
        }

        /** Fails a waiting request when the session goes away, so no picker stays blank forever. */
        private fun cancelFrameRequest() {
            val pending = synchronized(frameRequestLock) {
                frameRequest.also { frameRequest = null }
            } ?: return
            Handler(Looper.getMainLooper()).post { pending(null) }
        }
    }

    private data class CaptureSession(
        val projection: MediaProjection,
        var reader: ImageReader,
        var display: VirtualDisplay,
    )

    private var session: CaptureSession? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var isProcessingFrame = false

    /** Reused packed frame buffer; resized only when the capture geometry changes. */
    private var frameBuffer: FramePixels? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.getStringExtra(EXTRA_ACTION) == ACTION_STOP) {
            stop()
            return START_NOT_STICKY
        }

        // Accessibility is a hard prerequisite: without it frames are ignored and taps cannot be
        // injected, so refuse to hold a projection instead of confusing the user.
        if (!TapService.isEnabled(this)) {
            Log.w(TAG, "Refusing screen capture: accessibility service is not enabled")
            stopSelf()
            return START_NOT_STICKY
        }

        startForegroundWithNotification()

        val resultCode =
            intent?.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
                ?: Activity.RESULT_CANCELED
        @Suppress("DEPRECATION")
        val data = intent?.getParcelableExtra<Intent>(EXTRA_RESULT_DATA) ?: run {
            stop()
            return START_NOT_STICKY
        }

        val manager = getSystemService(MediaProjectionManager::class.java)
        val projection = manager.getMediaProjection(resultCode, data) ?: run {
            stop()
            return START_NOT_STICKY
        }
        projection.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                stop()
                super.onStop()
            }
        }, null)

        val size = screenMetrics()
        val reader = newImageReader(size.width, size.height)
        val display = projection.createVirtualDisplay(
            "FischDroidCapture",
            size.width,
            size.height,
            size.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader.surface,
            null,
            null
        ) ?: run {
            reader.close()
            projection.stop()
            stop()
            return START_NOT_STICKY
        }
        session = CaptureSession(projection, reader, display)
        attachFrameListener(reader)
        setActive(true)

        return START_NOT_STICKY
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)

        val current = session ?: return
        current.reader.close()

        val size = screenMetrics()
        val reader = newImageReader(size.width, size.height)
        current.reader = reader
        current.display.resize(size.width, size.height, size.densityDpi)
        current.display.surface = reader.surface
        attachFrameListener(reader)
    }

    override fun onDestroy() {
        releaseSession()
        serviceScope.cancel()
        super.onDestroy()
    }

    /** The capture size in pixels plus the display density the projection must be created with. */
    private data class CaptureSize(val width: Int, val height: Int, val densityDpi: Int)

    private fun startForegroundWithNotification() {
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                getString(R.string.capture_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            )
        )
        val notification =
            NotificationCompat.Builder(this, CHANNEL_ID)
                .setContentTitle(getString(R.string.app_name))
                .setContentText(getString(R.string.capture_notification_text))
                .setSmallIcon(R.drawable.ic_launcher_monochrome).build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(1, notification)
        }
    }

    private fun stop() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun releaseSession() {
        setActive(false)
        Orchestrator.stop()
        cancelFrameRequest()
        val current = session ?: return
        session = null
        current.projection.stop()
        current.reader.close()
        current.display.release()
    }

    private fun screenMetrics(): CaptureSize {
        val metrics = WindowMetricsCalculator.getOrCreate().computeMaximumWindowMetrics(this)
        val bounds = metrics.bounds
        return CaptureSize(bounds.width(), bounds.height(), resources.displayMetrics.densityDpi)
    }

    private fun newImageReader(width: Int, height: Int): ImageReader =
        ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 2)

    private fun attachFrameListener(reader: ImageReader) {
        reader.setOnImageAvailableListener({ onImageAvailable(it) }, mainHandler)
    }

    private fun onImageAvailable(reader: ImageReader) {
        if (session == null) return
        val image = reader.acquireLatestImage() ?: return

        if (isProcessingFrame) {
            image.close()
            return
        }
        isProcessingFrame = true

        val plane = image.planes[0]
        val frameWidth = image.width
        val frameHeight = image.height

        serviceScope.launch {
            try {
                deliverFrame(image, frameWidth, frameHeight)
                // Bulk-copy the plane into the packed pixel buffer once; detectors index it
                // directly. The Image stays open until the frame has been processed.
                val stride = FramePixels.strideFor(frameWidth, plane.rowStride, plane.pixelStride)
                val cached = frameBuffer
                val frame = if (
                    cached != null &&
                    cached.width == frameWidth &&
                    cached.height == frameHeight &&
                    cached.stride == stride
                ) {
                    cached
                } else {
                    FramePixels.allocate(frameWidth, frameHeight, stride)
                        .also { frameBuffer = it }
                }
                if (frame.readPlane(plane.buffer, plane.rowStride, plane.pixelStride)) {
                    Orchestrator.processFrame(frame)
                }
            } finally {
                runCatching { image.close() }
                isProcessingFrame = false
            }
        }
    }
}
