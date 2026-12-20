package io.github.freew_w.fischdroid.benchmark

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import io.github.freew_w.fischdroid.automation.Clock
import io.github.freew_w.fischdroid.automation.FishingPipeline
import io.github.freew_w.fischdroid.automation.GameState
import io.github.freew_w.fischdroid.config.PixelRegion
import io.github.freew_w.fischdroid.config.RodProfile
import io.github.freew_w.fischdroid.config.Settings
import io.github.freew_w.fischdroid.control.BarController
import io.github.freew_w.fischdroid.control.ControlTuning
import io.github.freew_w.fischdroid.control.FishTarget
import io.github.freew_w.fischdroid.control.NoteFirstTarget
import io.github.freew_w.fischdroid.control.Rod
import io.github.freew_w.fischdroid.control.SlashHoldTarget
import io.github.freew_w.fischdroid.detection.Bar
import io.github.freew_w.fischdroid.detection.CoinsDetector
import io.github.freew_w.fischdroid.detection.DetectionSpec
import io.github.freew_w.fischdroid.detection.FramePixels
import io.github.freew_w.fischdroid.detection.MinigameDetector
import io.github.freew_w.fischdroid.detection.PinionAriaDetector
import io.github.freew_w.fischdroid.detection.RuinousOathDetector
import io.github.freew_w.fischdroid.detection.ShakeDetector
import io.github.freew_w.fischdroid.detection.TrackGeometry
import java.io.File
import java.nio.ByteBuffer
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith

/**
 * On-device timing harness for the per-frame detection stages.
 *
 * Reads PNG frames + meta.json from the bench directory (pushed by tools/bench/run_bench.sh),
 * decodes each frame to an ARGB_8888 Bitmap once outside timing, then times every stage over
 * repeated iterations with System.nanoTime(). Detectors are stateful, so each frame gets a fresh
 * instance, [WARMUP] untimed calls, then [iterations] timed calls without reset.
 *
 * Writes one CSV per run to the bench directory and logs a readable summary under [TAG].
 */
@RunWith(AndroidJUnit4::class)
class DetectorBenchmarkTest {
    private companion object {
        const val TAG = "DetectorBench"
        const val DEFAULT_ITERATIONS = 20
        const val DEFAULT_WARMUP = 10
        const val DEFAULT_PREWARM = 150
        const val FRAME_STEP_MS = 16L

        val STAGES = listOf(
            "coins.isVisible",
            "detect.MinigameDetector",
            "detect.PinionAriaDetector",
            "detect.RuinousOathDetector",
            "shake.find",
            "controller.decide",
            "pipeline.processFrame",
            "framepixels.copyRegionFull",
            "plane.intCopy",
            "plane.byteCopy",
            "bitmap.copyPixelsFromBuffer",
            "bitmap.getPixels",
        )
        val STAGE_ORDER = STAGES.withIndex().associate { it.value to it.index }
    }

    private val buckets = LinkedHashMap<RowKey, Bucket>()
    private val warmedStages = HashSet<String>()

    private fun warmupFor(stage: String, warmup: Int, prewarm: Int): Int =
        if (warmedStages.add(stage)) prewarm else warmup

    private fun bucket(stage: String, video: String, width: Int, height: Int): Bucket =
        buckets.getOrPut(RowKey(stage, video, width, height)) { Bucket() }

    private inline fun <T> timeStage(
        bucket: Bucket,
        warmup: Int,
        iterations: Int,
        isHit: (T) -> Boolean,
        block: () -> T,
    ) {
        repeat(warmup) { block() }
        repeat(iterations) {
            val start = System.nanoTime()
            val result = block()
            val elapsed = System.nanoTime() - start
            bucket.ns.add(elapsed)
            if (isHit(result)) bucket.hits++
        }
    }

    @Test
    fun benchmarkDetectors() {
        val args = InstrumentationRegistry.getArguments()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val externalFiles = context.getExternalFilesDir(null)
            ?: error("external files dir unavailable")
        val benchDir = File(args.getString("benchDir") ?: File(externalFiles, "bench").absolutePath)
        val framesDir = File(args.getString("framesDir") ?: File(benchDir, "frames").absolutePath)
        val metaFile = File(args.getString("meta") ?: File(benchDir, "meta.json").absolutePath)
        val outName = args.getString("out") ?: "results-${System.currentTimeMillis()}.csv"
        benchDir.mkdirs()

        Log.i(
            TAG,
            "externalFiles=$externalFiles internalFiles=${context.filesDir} " +
                "benchDir=$benchDir meta=${metaFile.absolutePath} exists=${metaFile.isFile} " +
                "externalExists=${externalFiles.exists()} externalList=${externalFiles.list()?.toList()} " +
                "benchExists=${benchDir.exists()} benchList=${benchDir.list()?.toList()} " +
                "framesList=${framesDir.list()?.take(3)}",
        )
        check(metaFile.isFile) {
            val listing = framesDir.parentFile?.list()?.joinToString() ?: "?"
            "missing metadata file $metaFile (parent listing: $listing)"
        }
        val meta = JSONObject(metaFile.readText())
        val iterations = meta.optInt("iterations", DEFAULT_ITERATIONS)
        val warmup = meta.optInt("warmup", DEFAULT_WARMUP)
        val prewarm = meta.optInt("prewarm", DEFAULT_PREWARM)
        val frames = meta.getJSONArray("frames")
        check(frames.length() > 0) { "no frames in $metaFile" }

        Log.i(
            TAG,
            "device=${Build.MANUFACTURER} ${Build.MODEL} sdk=${Build.VERSION.SDK_INT} " +
                "frames=${frames.length()} warmup=$warmup iterations=$iterations " +
                "method=per-rod-detector+per-state-shake",
        )

        val tuning = ControlTuning(1f, 0.5f)
        val copyBaselines = HashMap<String, CopyBaseline>()
        val pixelBuffers = HashMap<String, IntArray>()
        val planeBuffers = HashMap<String, ByteBuffer>()
        val intDestBuffers = HashMap<String, IntArray>()
        val byteDestBuffers = HashMap<String, ByteArray>()
        val decodeOptions = BitmapFactory.Options().apply {
            inPreferredConfig = Bitmap.Config.ARGB_8888
            inScaled = false
        }

        for (i in 0 until frames.length()) {
            val frame = frames.getJSONObject(i)
            val video = frame.getString("video")
            val width = frame.getInt("width")
            val height = frame.getInt("height")
            val trackJson = frame.getJSONObject("track")
            val track = TrackGeometry(
                x = trackJson.getInt("x"),
                y = trackJson.getInt("y"),
                width = trackJson.getInt("width"),
                height = trackJson.getInt("height"),
                rodControl = trackJson.getDouble("rodControl").toFloat(),
            )
            val fishColor = frame.getInt("fishColor")
            val rodProfile = RodProfile.valueOf(frame.getString("rodProfile"))
            val minigame = frame.optBoolean("minigame", true)
            val spec = DetectionSpec(track, fishColor)
            val frameFile = File(framesDir, frame.getString("file"))
            check(frameFile.isFile) { "missing frame $frameFile" }

            val decoded = BitmapFactory.decodeFile(frameFile.absolutePath, decodeOptions)
                ?: error("failed to decode $frameFile")
            val bitmap = if (decoded.config == Bitmap.Config.ARGB_8888) {
                decoded
            } else {
                decoded.copy(Bitmap.Config.ARGB_8888, false).also { decoded.recycle() }
            }
            check(bitmap.width == width && bitmap.height == height) {
                "frame size ${bitmap.width}x${bitmap.height} != meta ${width}x$height for $frameFile"
            }

            // Production hands the detectors the capture plane; rebuild that view from the decoded
            // Bitmap once per frame, outside timing (copyPixelsToBuffer writes RGBA bytes).
            val planeBuffer = planeBuffers.getOrPut("${width}x$height") {
                ByteBuffer.allocateDirect(width * height * 4)
            }
            planeBuffer.rewind()
            bitmap.copyPixelsToBuffer(planeBuffer)
            planeBuffer.rewind()
            val framePixels = FramePixels.fromBitmap(bitmap)

            try {
                // Cream "C$" HUD indicator check; a fresh detector per frame mirrors a new session.
                val coins = CoinsDetector()
                bucket("coins.isVisible", video, width, height).frames++
                timeStage(
                    bucket("coins.isVisible", video, width, height),
                    warmupFor("coins.isVisible", warmup, prewarm), iterations, { it },
                ) {
                    coins.isVisible(framePixels)
                }

                // Only the frame's own rod detector: the other rod detectors are not used by the
                // pipeline on this frame, and running them all would triple the run time.
                val detectorStage: String
                val detectorResult: () -> io.github.freew_w.fischdroid.detection.MinigameObservation
                when (rodProfile) {
                    RodProfile.GENERIC -> {
                        val detector = MinigameDetector()
                        detectorStage = "detect.MinigameDetector"
                        detectorResult = { detector.detect(framePixels, spec) }
                    }
                    RodProfile.PINION_ARIA -> {
                        val detector = PinionAriaDetector()
                        detectorStage = "detect.PinionAriaDetector"
                        detectorResult = { detector.detect(framePixels, spec) }
                    }
                    RodProfile.RUINOUS_OAUTH -> {
                        val detector = RuinousOathDetector()
                        detectorStage = "detect.RuinousOathDetector"
                        detectorResult = { detector.detect(framePixels, spec) }
                    }
                }
                val detectorBucket = bucket(detectorStage, video, width, height)
                detectorBucket.frames++
                timeStage(
                    detectorBucket, warmupFor(detectorStage, warmup, prewarm), iterations,
                    { it.fish != null || it.bar != null || it.notes.isNotEmpty() || it.resonance },
                ) { detectorResult() }

                // The pipeline only scans for the shake button when the C$ HUD is visible.
                if (!minigame) {
                    val shake = ShakeDetector()
                    val shakeBucket = bucket("shake.find", video, width, height)
                    shakeBucket.frames++
                    timeStage(
                        shakeBucket, warmupFor("shake.find", warmup, prewarm), iterations,
                        { it != null },
                    ) { shake.find(framePixels) }
                }

                // Controller with a plausible bar/target so decide() runs the full PD update.
                val controller = BarController()
                val barWidth = maxOf(20, spec.barWidth)
                val barCenter = track.x + track.width / 2
                val bar = Bar(barCenter - barWidth / 2, barCenter + barWidth / 2)
                val targetX = track.x + track.width * 0.6f
                var controllerMs = 0L
                bucket("controller.decide", video, width, height).frames++
                timeStage(
                    bucket("controller.decide", video, width, height),
                    warmupFor("controller.decide", warmup, prewarm), iterations, { it != null },
                ) {
                    controllerMs += FRAME_STEP_MS
                    controller.decide(
                        targetX,
                        bar,
                        controllerMs,
                        tuning,
                        track.width * 0.05f,
                    )
                }

                // Full pipeline with no-op sinks, an empty blocked region and a deterministic clock.
                val settings = Settings(
                    track = track,
                    control = tuning,
                    blockedRegion = PixelRegion(0, 0, 0, 0),
                    fishColor = fishColor,
                    rodProfile = rodProfile,
                )
                var pipelineMs = 0L
                val pipeline = FishingPipeline(
                    rods = mapOf(
                        RodProfile.GENERIC to Rod(MinigameDetector(), FishTarget()),
                        RodProfile.PINION_ARIA to Rod(PinionAriaDetector(), NoteFirstTarget()),
                        RodProfile.RUINOUS_OAUTH to Rod(RuinousOathDetector(), SlashHoldTarget()),
                    ),
                    coinsDetector = CoinsDetector(),
                    shakeDetector = ShakeDetector(),
                    controller = BarController(),
                    gestures = NoopGestures,
                    hud = NoopHud,
                    settings = { settings },
                    clock = Clock {
                        pipelineMs += FRAME_STEP_MS
                        pipelineMs
                    },
                )
                pipeline.start()
                bucket("pipeline.processFrame", video, width, height).frames++
                timeStage(
                    bucket("pipeline.processFrame", video, width, height),
                    warmupFor("pipeline.processFrame", warmup, prewarm), iterations,
                    { it != GameState.IDLE },
                ) {
                    pipeline.processFrame(framePixels)
                    pipeline.currentState
                }
                pipeline.stop()

                // Capture-copy baseline: one full-frame copy into a pre-allocated mutable Bitmap.
                val sizeKey = "${width}x${height}"
                val baseline = copyBaselines.getOrPut(sizeKey) {
                    CopyBaseline(
                        Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888),
                        ByteBuffer.allocateDirect(width * height * 4),
                    )
                }
                val copyBucket = bucket("bitmap.copyPixelsFromBuffer", video, width, height)
                copyBucket.frames++
                repeat(1) {
                    baseline.buffer.rewind()
                    baseline.bitmap.copyPixelsFromBuffer(baseline.buffer)
                }
                repeat(2) {
                    baseline.buffer.rewind()
                    val start = System.nanoTime()
                    baseline.bitmap.copyPixelsFromBuffer(baseline.buffer)
                    val elapsed = System.nanoTime() - start
                    copyBucket.ns.add(elapsed)
                    copyBucket.hits++
                }

                // Copy-in baseline: full-frame getPixels into a reused IntArray.
                val pixels = pixelBuffers.getOrPut(sizeKey) { IntArray(width * height) }
                bucket("bitmap.getPixels", video, width, height).frames++
                timeStage(
                    bucket("bitmap.getPixels", video, width, height),
                    1, 2, { true },
                ) {
                    bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
                }

                // Array-to-array copy of the whole packed frame.
                bucket("framepixels.copyRegionFull", video, width, height).frames++
                timeStage(
                    bucket("framepixels.copyRegionFull", video, width, height),
                    1, 2, { true },
                ) {
                    framePixels.copyRegion(0, 0, width, height, pixels)
                }

                // Production capture copy: bulk native plane IntBuffer -> IntArray.
                val intDest = intDestBuffers.getOrPut(sizeKey) { IntArray(width * height) }
                bucket("plane.intCopy", video, width, height).frames++
                timeStage(
                    bucket("plane.intCopy", video, width, height),
                    3, 3, { true },
                ) {
                    planeBuffer.rewind()
                    planeBuffer.asIntBuffer().get(intDest)
                }
                val byteDest = byteDestBuffers.getOrPut(sizeKey) { ByteArray(width * height * 4) }
                bucket("plane.byteCopy", video, width, height).frames++
                timeStage(
                    bucket("plane.byteCopy", video, width, height),
                    3, 3, { true },
                ) {
                    planeBuffer.rewind()
                    planeBuffer.get(byteDest)
                }
            } finally {
                bitmap.recycle()
            }
            if (i % 16 == 0 || i == frames.length() - 1) {
                Log.i(TAG, "frame $i/${frames.length()} ${frame.getString("file")}")
            }
        }

        writeBenchmarkResults(buckets, STAGE_ORDER, File(benchDir, outName))
    }

}
