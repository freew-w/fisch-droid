#!/usr/bin/env bash
# Build, install and run the on-device detector benchmark on one device.
#
#   tools/bench/run_bench.sh <adb-serial> [framesDir]
#
# framesDir defaults to tools/bench/frames; it is populated from the reference videos with
# make_frames.py when meta.json/frames are missing. Results land in tools/bench/out/.
set -euo pipefail

if [ "$#" -lt 1 ] || [ "$#" -gt 2 ]; then
    echo "usage: $0 <adb-serial> [framesDir]" >&2
    exit 2
fi

SERIAL="$1"
REPO_ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../.." && pwd)"
BENCH_LOCAL="$REPO_ROOT/tools/bench"
FRAMES_DIR="${2:-$BENCH_LOCAL/frames}"
FRAMES_DIR="$(realpath -m "$FRAMES_DIR")"

APP_ID="io.github.freew_w.fischdroid"
TEST_APK_ID="$APP_ID.test"
RUNNER="androidx.test.runner.AndroidJUnitRunner"
TEST_CLASS="io.github.freew_w.fischdroid.benchmark.DetectorBenchmarkTest"
# Frames are transferred through the app's external files dir. Files that adb pushes there keep
# shell ownership, and both test ROMs deny the app read access to shell-owned files (MIUI and
# Waydroid), so the directory is opened up with chmod before the run. Results are written into the
# same directory so the script can pull them without run-as (Waydroid's run-as is broken).
DEVICE_BENCH="/storage/emulated/0/Android/data/$APP_ID/files/bench"
APP_APK="$REPO_ROOT/app/build/outputs/apk/debug/app-debug.apk"
TEST_APK="$REPO_ROOT/app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk"

ADB=(adb -s "$SERIAL")

echo "== device $SERIAL"
STATE="$("${ADB[@]}" get-state 2>/dev/null || true)"
if [ "$STATE" != "device" ]; then
    echo "error: device $SERIAL is not available (state: ${STATE:-none})" >&2
    exit 1
fi

echo "== frames"
if [ ! -f "$FRAMES_DIR/meta.json" ] || [ ! -d "$FRAMES_DIR/frames" ]; then
    echo "extracting sample frames into $FRAMES_DIR"
    python3 "$BENCH_LOCAL/make_frames.py" "$FRAMES_DIR"
else
    echo "reusing frames in $FRAMES_DIR"
fi

if [ "${SKIP_BUILD:-0}" != "1" ]; then
    echo "== build"
    (cd "$REPO_ROOT" && ./gradlew :app:assembleDebug :app:assembleDebugAndroidTest)
else
    echo "== build skipped (SKIP_BUILD=1)"
fi

if [ ! -f "$APP_APK" ] || [ ! -f "$TEST_APK" ]; then
    echo "error: APKs missing: $APP_APK / $TEST_APK" >&2
    exit 1
fi

echo "== install"
"${ADB[@]}" install -r -t "$APP_APK"
"${ADB[@]}" install -r -t "$TEST_APK"

FRAME_COUNT="$(python3 -c "import json,sys; m=json.load(open(sys.argv[1])); print(f\"{len(m['frames'])} frames, warmup={m['warmup']}, iterations={m['iterations']}\")" "$FRAMES_DIR/meta.json")"
echo "== push frames ($FRAME_COUNT)"
"${ADB[@]}" shell "rm -rf $DEVICE_BENCH && mkdir -p $DEVICE_BENCH/frames"
"${ADB[@]}" push "$FRAMES_DIR/meta.json" "$DEVICE_BENCH/meta.json"
"${ADB[@]}" push "$FRAMES_DIR/frames/." "$DEVICE_BENCH/frames/"
"${ADB[@]}" shell "chmod -R a+rwX $DEVICE_BENCH"

mkdir -p "$BENCH_LOCAL/out"
TAG="$(echo "$SERIAL" | tr ':/' '__')-$(date +%Y%m%d-%H%M%S)"
OUT_NAME="results-$TAG.csv"
OUT_LOG="$BENCH_LOCAL/out/$TAG.log"
OUT_CSV="$BENCH_LOCAL/out/$TAG.csv"

echo "== run instrumentation"
"${ADB[@]}" logcat -c || true
set +e
"${ADB[@]}" shell am instrument -w \
    -e class "$TEST_CLASS" \
    -e benchDir "$DEVICE_BENCH" \
    -e out "$OUT_NAME" \
    "$TEST_APK_ID/$RUNNER" | tee "$OUT_LOG"
STATUS=${PIPESTATUS[0]}
set -e
"${ADB[@]}" logcat -d -s DetectorBench:I >> "$OUT_LOG" 2>/dev/null || true
if [ "$STATUS" -ne 0 ] || ! grep -q "OK (1 test)" "$OUT_LOG"; then
    echo "error: instrumentation failed (exit $STATUS); see $OUT_LOG" >&2
    exit 1
fi

echo "== pull results"
"${ADB[@]}" exec-out cat "$DEVICE_BENCH/$OUT_NAME" > "$OUT_CSV"
# Keep only a bounded set of pulled results.
ls -1t "$BENCH_LOCAL"/out/*.csv 2>/dev/null | tail -n +21 | xargs -r rm -f

echo "== summary ($SERIAL)"
python3 - "$OUT_CSV" <<'PY'
import csv
import sys

path = sys.argv[1]
rows = list(csv.DictReader(open(path)))
print(f"csv: {path}")
header = f"{'stage':<28} {'video':<24} {'size':<10} {'p50_ms':>8} {'p95_ms':>8} {'mean_ms':>8} {'n':>6} {'hits':>5}"
print(header)
print("-" * len(header))
for r in rows:
    size = f"{r['width']}x{r['height']}"
    print(
        f"{r['stage']:<28} {r['video']:<24} {size:<10} "
        f"{float(r['p50_ms']):>8.3f} {float(r['p95_ms']):>8.3f} {float(r['mean_ms']):>8.3f} "
        f"{int(r['iterations']):>6} {int(r.get('hits', 0)):>5}"
    )
PY
