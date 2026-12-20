package io.github.freew_w.fischdroid.benchmark

import android.graphics.Bitmap
import io.github.freew_w.fischdroid.automation.DetectionHudSink
import io.github.freew_w.fischdroid.automation.GestureSink
import io.github.freew_w.fischdroid.detection.Bar
import io.github.freew_w.fischdroid.detection.Fish
import io.github.freew_w.fischdroid.detection.Note
import io.github.freew_w.fischdroid.detection.ShakeButton
import java.io.File
import java.nio.ByteBuffer
import java.util.Locale
import kotlin.math.ceil

internal data class RowKey(val stage: String, val video: String, val width: Int, val height: Int)

internal class Bucket {
    val ns = ArrayList<Long>()
    var hits = 0
    var frames = 0
}

internal class CopyBaseline(val bitmap: Bitmap, val buffer: ByteBuffer)

internal fun writeBenchmarkResults(
    buckets: Map<RowKey, Bucket>,
    stageOrder: Map<String, Int>,
    outFile: File,
) {
    val rows = buckets.entries.sortedWith(
        compareBy(
            { stageOrder[it.key.stage] ?: Int.MAX_VALUE },
            { it.key.video },
            { it.key.width },
            { it.key.height },
        ),
    )

    val summary = StringBuilder()
    summary.append(
        String.format(
            Locale.US,
            "%-27s %-24s %-10s %9s %9s %9s %7s %6s %6s",
            "stage", "video", "size", "p50_ms", "p95_ms", "mean_ms", "n", "hits", "frames",
        ),
    )
    outFile.bufferedWriter().use { writer ->
        writer.write("stage,video,width,height,p50_ms,p95_ms,mean_ms,iterations,hits,frames\n")
        for ((key, bucket) in rows) {
            if (bucket.ns.isEmpty()) continue
            val sorted = bucket.ns.sorted()
            val n = sorted.size
            val p50 = percentile(sorted, 0.50)
            val p95 = percentile(sorted, 0.95)
            val mean = sorted.sumOf { it.toDouble() } / n / 1_000_000.0
            writer.write(
                String.format(
                    Locale.US,
                    "%s,%s,%d,%d,%.4f,%.4f,%.4f,%d,%d,%d%n",
                    key.stage, key.video, key.width, key.height, p50, p95, mean, n,
                    bucket.hits, bucket.frames,
                ),
            )
            summary.append('\n').append(
                String.format(
                    Locale.US,
                    "%-27s %-24s %-10s %9.3f %9.3f %9.3f %7d %6d %6d",
                    key.stage, key.video, "${key.width}x${key.height}", p50, p95, mean, n,
                    bucket.hits, bucket.frames,
                ),
            )
        }
    }
    android.util.Log.i("DetectorBench", "BENCH_CSV ${outFile.absolutePath}")
    android.util.Log.i("DetectorBench", "BENCH_SUMMARY\n$summary")
}

/** Nearest-rank percentile of an ascending array, in milliseconds. */
private fun percentile(sorted: List<Long>, fraction: Double): Double {
    if (sorted.isEmpty()) return 0.0
    val rank = ceil(fraction * sorted.size).toInt().coerceIn(1, sorted.size)
    return sorted[rank - 1] / 1_000_000.0
}

internal object NoopGestures : GestureSink {
    override fun press(x: Int, y: Int, durationMs: Long) = Unit

    override fun setHolding(hold: Boolean, x: Int, y: Int) = Unit
}

internal object NoopHud : DetectionHudSink {
    override fun showMinigame(
        fish: Fish?,
        bar: Bar?,
        notes: List<Note>,
        resonance: Boolean,
    ) = Unit

    override fun showShake(button: ShakeButton?, blocked: Boolean) = Unit

    override fun clear() = Unit
}
