# Detection tools workflow

How the reference-capture pipeline fits together. The tools live under `tools/` and are not used by
the app at runtime; they exist to prove a detector is fast and accurate before it ships.

**Never commit reference material.** Everything under `references/` (local recordings and
captures) and all generated output (`tools/eval/out/`, `tools/bench/frames/`,
`tools/bench/out/`) is gitignored. Only the tool scripts, `tools/eval/calibration.json`, READMEs
and the small test fixtures under `app/src/test/resources/` (crops) are committed.

## The two halves

| | `tools/eval/` — accuracy | `tools/bench/` — speed |
| --- | --- | --- |
| Question answered | Does the detector find the right bar/fish/notes? | How many ms does each stage take on a device? |
| Runs on | Host (Python + JVM unit test) | Connected Android device (`androidTest`) |
| Input | `references/` video clips | 48 sample frames extracted from the same clips |
| Output | `out/eval.tsv`, `out/eval-results.csv`, printed summary | `out/<serial>-<time>.csv`, printed summary |
| Details | [`tools/eval/README.md`](../tools/eval/README.md) | [`tools/bench/README.md`](../tools/bench/README.md) |

`tools/eval/` is a separate implementation from the app's Kotlin detectors. It labels what is
visually there (from colour/shape traits), so changing a detector cannot move the ground truth.
The Python modules are `common.py` (video decode, colour masks, track calibration helpers),
`calibrate.py` (track rect + bar width), `detectors.py` (per-rod label rules) and `labeler.py`
(frame sampling, labels, overlays, TSV export).

## Accuracy workflow

```bash
# 1. Calibrate track rectangle, visible bar width and rodControl per video (~2-3 min).
python3 tools/eval/calibrate.py                  # writes tools/eval/calibration.json (committed)
python3 tools/eval/calibrate.py --only SLUG...   # one video

# 2. Extract sampled frames and auto-label them (~10-20 min for all eight videos).
python3 tools/eval/labeler.py                    # writes tools/eval/out/ (gitignored, ~4 GB)
python3 tools/eval/labeler.py --only SLUG... --no-overlays --tsv-only

# 3. Check the drawn labels for a sample of frames (open out/<slug>/overlays/).
#    Frames the labeler is unsure about carry ambiguous:true and are excluded from scoring.

# 4. Replay the real Kotlin detectors against the labels (~1-2 min).
./gradlew :app:testDebugUnitTest --tests \
  "io.github.freew_w.fischdroid.detection.DetectorReplayEvalTest"
# Prints per-video bar/fish/note/resonance/coins accuracy and writes out/eval-results.csv.
# The test is skipped automatically when tools/eval/out/eval.tsv does not exist.
```

Labels are per frame: `is_minigame`, `bar_x1`/`bar_x2`, `fish_x`, `notes`, `resonance`,
`ambiguous` and `flags` (e.g. `fish_missing`, `slash`, `hud_offscreen`, `minigame_transition`).
`eval.tsv` is the flat export the replay test reads; `out/index.json` summarises schema and stats.

## Speed workflow

```bash
adb devices                                            # find the serial
tools/bench/run_bench.sh 192.168.0.6:5555              # Redmi 13C
tools/bench/run_bench.sh 192.168.240.112:5555          # Waydroid
SKIP_BUILD=1 tools/bench/run_bench.sh <serial>         # reuse APKs
tools/bench/run_bench.sh <serial> /path/to/bench_dir   # custom frames dir
```

`make_frames.py` extracts 48 full frames (8 videos x 6) into `tools/bench/frames/` with
`meta.json` (track rect, `rodControl`, `fishColor`, rod profile). `run_bench.sh` builds the debug
and androidTest APKs, installs them, pushes the frames, runs `DetectorBenchmarkTest` and pulls the
CSV. Timed stages: `coins.isVisible`, the frame's rod detector, `shake.find` (non-minigame frames
only), `controller.decide`, `pipeline.processFrame`, plus the capture/copy baselines
(`plane.intCopy`, `bitmap.copyPixelsFromBuffer`, `bitmap.getPixels`, ...). Each stage gets a
first-use `prewarm = 150` (JIT), `warmup = 20` per frame and `iterations = 6` timed calls.

Things that affect the numbers: the benchmark installs a **debug** APK (slower Kotlin loops than a
release build, but consistent between runs); the Waydroid VM shares the laptop CPU, so do not run
label extraction/other CPU-heavy jobs while benchmarking Waydroid; compare medians across runs, not
single p95 values. Historical baseline and post-optimisation tables are in the bench README.

## Adding a rod detector

1. **Record references** at both 1920x1080 and the Redmi's 1600x720 scale, put them under
   `references/`, and add them to `VIDEOS` in `tools/eval/common.py` (slug, rod profile, sampling).
2. **Calibrate**: run `calibrate.py --only <slug>`. If the rod uses the default UI, the existing
   `MinigameDetector` may work with the measured `rodControl`; register a `RodProfile` and
   `Rod(MinigameDetector(), FishTarget())` in `Orchestrator` and you are done.
3. **Write label rules** for a custom UI in `tools/eval/detectors.py` (an independent Python
   detector for the new visuals + flags), run `labeler.py`, and review overlays. Add a section to
   `REVIEW.md` recording what you checked.
4. **Implement the Kotlin detector** as a `MinigameAnalyzer` over `FramePixels` (see
   `docs/detection.md`): copy/scan only the ROI you need, hold last positions on dropouts, and add
   a `RodPolicy` if target selection differs (e.g. notes first). Register it in `Orchestrator`;
   extend `MinigameObservation` if the rod has new elements.
5. **Add tests and eval**: unit tests for pure-JVM pieces; in `DetectorReplayEvalTest` add the new
   `rod` value -> detector mapping (and extend `eval.tsv`/the export in `labeler.py` if the label
   schema gained fields). In `tools/bench/make_frames.py` add the video/timestamps and in
   `DetectorBenchmarkTest` map the new profile to its detector/timing stage.
6. **Measure**: run the replay eval for accuracy, fix label or detector issues, then run
   `run_bench.sh` on both devices. Repeat until both accuracy and timing are acceptable.

The tools do not generate a detector automatically. The parts that are reusable are the clip
calibration, frame extraction, overlay/label workflow, replay scoring, and device timing; a new
rod's visual rules still have to be written once for the labeler and once for the Kotlin detector.
