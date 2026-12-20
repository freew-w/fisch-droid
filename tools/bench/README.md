# On-device detector benchmark

Test-only harness that times each per-frame detection stage on a connected device using full-frame
PNG samples from the reference videos. It never launches or touches the game: the script installs
the debug APKs, pushes frames, runs `DetectorBenchmarkTest` under instrumentation, and pulls the CSV.

Shipping code is not modified; the only app change is under `app/src/androidTest/`.

## Quick start

```bash
# builds debug + androidTest APKs, extracts frames if missing, installs, pushes, runs, prints summary
tools/bench/run_bench.sh 192.168.0.6:5555          # Redmi 13C (1600x720)
tools/bench/run_bench.sh 192.168.240.112:5555      # Waydroid (1920x1080)

# optional: reuse already-built APKs
SKIP_BUILD=1 tools/bench/run_bench.sh <serial>

# optional: use a different frames dir (must contain meta.json + frames/)
tools/bench/run_bench.sh <serial> /path/to/bench_dir
```

Requirements: `adb`, `ffmpeg`/`ffprobe`, `python3` with `numpy` and `Pillow`, and the project's
normal Gradle/SDK setup.

Outputs land in `tools/bench/out/`:

- `<serial>-<timestamp>.csv` — one row per stage/video/resolution (schema below)
- `<serial>-<timestamp>.log` — script output plus the test's logcat `DetectorBench` summary

`tools/bench/frames/` and `tools/bench/out/` are gitignored.

## Files

| File | Purpose |
| --- | --- |
| `app/src/androidTest/java/io/github/freew_w/fischdroid/benchmark/DetectorBenchmarkTest.kt` | Instrumentation test: decodes frames, times stages, writes CSV + logcat summary |
| `tools/bench/make_frames.py` | Extracts sample frames + `meta.json` from `references/` and derives track/bar calibration |
| `tools/bench/run_bench.sh` | Build, install, transfer, run, pull, print summary |

## Frame set

`make_frames.py` extracts full-resolution PNGs from the reference videos into
`tools/bench/frames/frames/` and writes `tools/bench/frames/meta.json`:

- per video: 2 minigame timestamps × 2 consecutive frames + 2 non-minigame frames (C$ HUD visible)
- 8 videos × 6 frames = **48 frames** total
- `warmup = 20`, `iterations = 6` per frame per stage, plus `prewarm = 150` untimed calls the first
  time a stage runs (JIT warm-up). `meta.json` carries these; edit `VIDEOS`,
  `FRAMES_PER_TIMESTAMP`, `WARMUP`, `ITERATIONS` in `make_frames.py` for a deeper run.

| Video label | Resolution | Profile | Minigame times | Non-minigame times |
| --- | --- | --- | --- | --- |
| waydroid/Long Rod | 1920x1080 | GENERIC | 2.0, 6.0 | 14.0, 14.06 |
| waydroid/No-Life Rod | 1920x1080 | GENERIC | 1.0, 5.0 | 11.0, 11.2 |
| waydroid/Rod Of The Depths | 1920x1080 | GENERIC | 2.0, 10.0 | 0.0, 0.1 |
| redmi/No-Life Rod | 1600x720 | GENERIC | 2.0, 4.0 | 0.0, 0.1 |
| waydroid/Pinion Aria | 1920x1080 | PINION_ARIA | 5.0, 10.0 | 16.0, 16.2 |
| redmi/Pinion Aria | 1600x720 | PINION_ARIA | 4.0, 26.0 | 22.2, 22.6 |
| waydroid/Ruinous Oath | 1920x1080 | RUINOUS_OAUTH | 9.0, 13.0 | 17.6, 18.0 |
| redmi/Ruinous Oath | 1600x720 | RUINOUS_OAUTH | 3.0, 11.0 | 0.5, 0.8 |

`waydroid/Rod Of The Depths` non-minigame frames contain the visible `SHAKE` button, so
`ShakeDetector`'s word+ring path gets exercised there (the other non-minigame frames exercise the
full-frame white-component scan alone).

### Calibration in `meta.json`

Track rectangles are measured from the frames (inclusive pixel bounds of the dark track band):

- waydroid: `x=572, y=904, width=776, height=31`
- redmi: `x=504, y=585, width=594, height=24`

For GENERIC rods `rodControl` is derived from the measured bar width so
`DetectionSpec.barWidth = (track.width * (0.3 + rodControl) + 1).toInt()` matches the real bar:
Long Rod −0.1015 (155 px), No-Life waydroid 0.4281 (566 px), Rod Of The Depths 0.1472 (348 px),
No-Life redmi 0.4256 (432 px). Special rods ignore `barWidth`, so they carry `rodControl=0.0`.
`fishColor` is the app default `0x434B5B`.

## What is timed

Per frame, the PNG is decoded to an ARGB_8888 `Bitmap` and packed once into a `FramePixels` array
**outside timing** (production packs the `ImageReader` plane the same way; the `plane.*` and
`bitmap.*` stages measure those copies). Detectors are stateful: each frame gets a fresh instance;
the first time a stage runs it gets `prewarm` untimed calls, every frame then gets `warmup` untimed
calls and `iterations` timed calls without reset. Each call is wrapped in `System.nanoTime()`; the
frame's timings are pooled with the other frames of the same video/resolution.

| Stage | Setup |
| --- | --- |
| `coins.isVisible` | fresh `CoinsDetector().isVisible(frame)` |
| `detect.MinigameDetector` | GENERIC frames only: fresh `MinigameDetector().detect(frame, spec)` |
| `detect.PinionAriaDetector` | PINION_ARIA frames only |
| `detect.RuinousOathDetector` | RUINOUS_OAUTH frames only |
| `shake.find` | non-minigame frames only: fresh `ShakeDetector().find(frame)` |
| `controller.decide` | fresh `BarController().decide(...)` with synthetic bar/target, 16 ms steps, `ControlTuning(1f, 0.5f)` |
| `pipeline.processFrame` | full `FishingPipeline` with real detectors/policies, no-op `GestureSink`/`DetectionHudSink`, empty blocked region, deterministic 16 ms clock, `start()` called once before warmup |
| `framepixels.copyRegionFull` | full-frame `FramePixels.copyRegion` into a reused IntArray |
| `plane.intCopy` | bulk `IntBuffer.get(IntArray)` copy of the plane (the production capture copy) |
| `plane.byteCopy` | bulk `ByteBuffer.get(ByteArray)` copy of the plane |
| `bitmap.copyPixelsFromBuffer` | full-frame copy into a pre-allocated mutable Bitmap from a direct `ByteBuffer(w*h*4)` (old capture-copy baseline) |
| `bitmap.getPixels` | full-frame `bitmap.getPixels(IntArray(w*h), 0, w, 0, 0, w, h)` into a reused array (old copy-in baseline) |

Only the frame's own rod detector runs, and `ShakeDetector` only runs on non-minigame frames,
matching what the pipeline actually calls on that frame. This keeps the baseline run fast (~100 s on
Redmi 13C, ~42 s on Waydroid for 48 frames).

### CSV schema

```
stage,video,width,height,p50_ms,p95_ms,mean_ms,iterations,hits,frames
```

- `iterations` — number of pooled timing samples in the row (`frames × timed iterations`; e.g.
  6×6 = 36, or 2×6 = 12 for `shake.find`; baseline runs used 8 iterations)
- `hits` — timed calls returning a non-empty result (e.g. `fish/bar/notes/resonance` for detectors,
  non-null for `shake.find`/`controller.decide`, `state != IDLE` for the pipeline); `hits` far below
  `iterations` means the frames did not exercise the detector
- `frames` — number of frames contributing to the row
- percentiles are nearest-rank over the pooled samples

## Device transfer notes

Frames and `meta.json` are pushed to the app's external files dir
`/storage/emulated/0/Android/data/io.github.freew_w.fischdroid/files/bench`. Files adb pushes stay
owned by `shell`, and both test devices (Redmi MIUI and Waydroid) deny the app read access to
shell-owned files in its own external dir, so the script runs `chmod -R a+rwX` on that directory
before instrumentation and pulls the CSV with plain `adb exec-out cat`. `run-as` is not usable as a
fallback: Waydroid's `run-as` fails with `setegid(AID_PACKAGE_INFO) failed`.

## Baseline results

The baseline below is 48 frames, warmup 3, timed iterations 8 (n=48 samples per row; n=16 for
`shake.find`), measured 2026-12-20 on commit `a74ed76`. Values are medians across videos of the
per-video p50/p95, in ms; per-video rows are in `tools/bench/out/`.

The `FramePixels` optimizations measured next are described in `docs/decisions-performance.md`
(results table at the bottom); they were measured with the same frame set and the current harness
settings (warmup 20, iterations 6, first-use prewarm 150).

### Redmi 13C (`192.168.0.6:5555`)

| Stage | 1600x720 p50 / p95 | 1920x1080 p50 / p95 |
| --- | --- | --- |
| `coins.isVisible` | 1.69 / 1.81 | 3.08 / 3.27 |
| `detect.MinigameDetector` | 11.75 / 15.23 | 11.58 / 21.76 |
| `detect.PinionAriaDetector` | 52.78 / 53.60 | 91.26 / 91.87 |
| `detect.RuinousOathDetector` | 1.55 / 1.61 | 2.61 / 3.32 |
| `shake.find` | 63.83 / 66.46 | 161.21 / 162.01 |
| `controller.decide` | 0.006 / 0.007 | 0.007 / 0.008 |
| `pipeline.processFrame` | 12.60 / 66.52 | 15.45 / 155.21 |
| `bitmap.copyPixelsFromBuffer` | 0.62 / 0.66 | 1.11 / 1.16 |
| `bitmap.getPixels` | 47.73 / 48.01 | 85.83 / 86.53 |

### Waydroid (`192.168.240.112:5555`)

| Stage | 1600x720 p50 / p95 | 1920x1080 p50 / p95 |
| --- | --- | --- |
| `coins.isVisible` | 0.75 / 1.40 | 1.31 / 2.44 |
| `detect.MinigameDetector` | 5.56 / 9.54 | 3.74 / 8.35 |
| `detect.PinionAriaDetector` | 26.95 / 47.13 | 46.88 / 103.90 |
| `detect.RuinousOathDetector` | 0.63 / 0.68 | 1.08 / 2.15 |
| `shake.find` | 32.91 / 44.97 | 67.71 / 83.44 |
| `controller.decide` | 0.001 / 0.002 | 0.001 / 0.003 |
| `pipeline.processFrame` | 5.50 / 35.19 | 4.83 / 67.63 |
| `bitmap.copyPixelsFromBuffer` | 0.27 / 0.54 | 0.51 / 0.65 |
| `bitmap.getPixels` | 25.67 / 31.16 | 44.32 / 78.92 |

Key signals: full-frame `Bitmap.getPixels` is ~35-75× slower than `copyPixelsFromBuffer` and is the
dominant cost inside `PinionAriaDetector` and `ShakeDetector`; `ShakeDetector` is the most expensive
stage on non-minigame frames (~64 ms Redmi 720p, ~68 ms Waydroid 1080p p50, ~161 ms on Redmi 1080p);
`RuinousOathDetector` (track-region copy only) and the controller are negligible. Run-to-run
variation is a few percent to ~20% on p95; compare medians across runs rather than single p95s.
`pipeline.processFrame` p95 spikes correspond to non-minigame frames where the pipeline runs
`ShakeDetector`; medians on minigame frames track the rod detector cost.

### Optimized results (FramePixels refactor)

Measured 2026-12-20 after the `FramePixels`/ROI changes, same 48 frames, warmup 20, iterations 6,
first-use prewarm 150. Values are medians across videos of the per-video p50/p95, in ms (native
resolution bold):

| Stage | Redmi 13C 1600x720 p50 / p95 | Waydroid 1920x1080 p50 / p95 |
| --- | --- | --- |
| `coins.isVisible` | **0.60 / 0.93** | **0.23 / 0.27** |
| `detect.MinigameDetector` | **0.52 / 0.64** | **0.10 / 0.29** |
| `detect.PinionAriaDetector` | **3.17 / 3.95** | **0.65 / 1.82** |
| `detect.RuinousOathDetector` | **1.81 / 2.08** | **0.66 / 0.70** |
| `shake.find` | **6.47 / 9.26** | **7.65 / 8.65** |
| `pipeline.processFrame` | **2.61 / 7.57** | **0.46 / 7.67** |
| `plane.intCopy` (capture copy) | 1.32 / 2.70 | 0.76 / 1.10 |
| `bitmap.getPixels` (old copy-in) | 49.51 / 58.19 | 23.42 / 31.58 |

Cross-resolution rows: the same frames were pushed to both devices (e.g. Redmi processing 1920x1080
frames: MinigameDetector 0.80, PinionAria 3.00, Shake 44.3 ms; see the CSV for all rows).
The Waydroid baseline above was taken while a CPU-heavy labelling job was running on the host (the
Waydroid VM shares the laptop CPU), so its absolute baseline is inflated; the Redmi device is
physical and its comparison is the reliable one. The new Redmi per-frame cost fits comfortably in
the 33 ms 30 fps budget on every rod, leaving the remainder for capture/gesture latency.

## Limits

- Sample count is small (48 frames, 2 timestamps per video) to keep the baseline run short; p95 is
  based on 48 samples (16 for `shake.find`) and sensitive to GC/thermal noise.
- Frame timings are pooled across frames of a video, so per-video rows mix minigame and
  non-minigame frames for stages that run on both.
- `shake.find` only covers the sampled non-minigame frames; only one video has the SHAKE button
  visible.
- `bitmap.getPixels` is timed on the decoded frame bitmap; `bitmap.copyPixelsFromBuffer` uses a
  separate pre-allocated mutable bitmap, so the two baselines are not measuring the same object.
