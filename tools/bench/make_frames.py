#!/usr/bin/env python3
"""Extract the benchmark's sample frames and meta.json from the reference videos.

Run from anywhere: the script resolves the repository root from its own path. Output goes to
tools/bench/frames (or the directory given as argv[1]). Frames are full-resolution PNGs, because
the benchmark must time the detectors on the same full-frame Bitmaps production captures.

For each video: 4 minigame timestamps x 5 consecutive frames + 4 non-minigame frames = 24 frames.
Track rectangles and the generic detector's rodControl are derived from the pixel content so the
timing runs on realistic DetectionSpec inputs.
"""
import json
import os
import shutil
import subprocess
import sys
import tempfile

import numpy as np
from PIL import Image

ROOT = os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))

# Track band measured from the frames (x/y top-left, inclusive width/height).
TRACKS = {
    "waydroid": {"x": 572, "y": 904, "width": 776, "height": 31},
    "redmi": {"x": 504, "y": 585, "width": 594, "height": 24},
}
FISH_COLOR = 0x434B5B

# (relative video path, key, video label, resolution, rod profile, minigame times, other times)
# Lean baseline: 2 minigame timestamps x 2 consecutive frames + 2 non-minigame frames = 6 frames
# per video (48 total). Bump these lists and FRAMES_PER_TIMESTAMP for a deeper run.
VIDEOS = [
    ("references/Default UI Rods/waydroid/Long Rod.mp4", "waydroid_longrod",
     "waydroid/Long Rod", "waydroid", "GENERIC",
     [2.0, 6.0], [14.0, 14.06]),
    ("references/Default UI Rods/waydroid/No-Life Rod.mp4", "waydroid_nolife",
     "waydroid/No-Life Rod", "waydroid", "GENERIC",
     [1.0, 5.0], [11.0, 11.2]),
    ("references/Default UI Rods/waydroid/Rod Of The Depths.mp4", "waydroid_depths",
     "waydroid/Rod Of The Depths", "waydroid", "GENERIC",
     [2.0, 10.0], [0.0, 0.1]),
    ("references/Default UI Rods/redmi/No-Life Rod.mp4", "redmi_nolife",
     "redmi/No-Life Rod", "redmi", "GENERIC",
     [2.0, 4.0], [0.0, 0.1]),
    ("references/Pinion Aria/waydroid.mp4", "waydroid_pinion",
     "waydroid/Pinion Aria", "waydroid", "PINION_ARIA",
     [5.0, 10.0], [16.0, 16.2]),
    ("references/Pinion Aria/redmi.mp4", "redmi_pinion",
     "redmi/Pinion Aria", "redmi", "PINION_ARIA",
     [4.0, 26.0], [22.2, 22.6]),
    ("references/Ruinous Oath/waydroid.mp4", "waydroid_ruinous",
     "waydroid/Ruinous Oath", "waydroid", "RUINOUS_OAUTH",
     [9.0, 13.0], [17.6, 18.0]),
    ("references/Ruinous Oath/redmi.mp4", "redmi_ruinous",
     "redmi/Ruinous Oath", "redmi", "RUINOUS_OAUTH",
     [3.0, 11.0], [0.5, 0.8]),
]
FRAMES_PER_TIMESTAMP = 2
ITERATIONS = 6
WARMUP = 20


def run(cmd):
    subprocess.run(cmd, check=True)


def extract_frame(video, t, out_path):
    run(["ffmpeg", "-v", "error", "-y", "-ss", f"{t:.3f}", "-i", video,
         "-frames:v", "1", "-compression_level", "6", out_path])


def extract_sequence(video, t, out_dir, prefix, count):
    # Start from an exact frame at t, then take consecutive frames.
    run(["ffmpeg", "-v", "error", "-y", "-ss", f"{t:.3f}", "-i", video,
         "-frames:v", str(count), "-start_number", "0",
         "-compression_level", "6", os.path.join(out_dir, prefix + "_%d.png")])


def measure_bar_width(path, track):
    """Columns whose pixels are bright fill over at least half the track rows."""
    a = np.asarray(Image.open(path).convert("RGB")).astype(int)
    x0, y0, w, h = track["x"], track["y"], track["width"], track["height"]
    band = a[y0:y0 + h, x0:x0 + w]
    bright = band.min(axis=2) > 170
    cols = np.where(bright.sum(axis=0) >= h // 2)[0]
    if len(cols) == 0:
        return None
    return int(cols.max() - cols.min() + 1)


def cream_pixels(path, frame_width, frame_height):
    a = np.asarray(Image.open(path).convert("RGB")).astype(int)
    roi = a[int(frame_height * 0.88):, int(frame_width * 0.93):]
    mask = ((np.abs(roi[:, :, 0] - 255) <= 12) &
            (np.abs(roi[:, :, 1] - 253) <= 12) &
            (np.abs(roi[:, :, 2] - 228) <= 12))
    return int(mask.sum())


def main():
    out_dir = os.path.abspath(sys.argv[1]) if len(sys.argv) > 1 else os.path.join(ROOT, "tools/bench/frames")
    frames_dir = os.path.join(out_dir, "frames")
    if os.path.isdir(frames_dir):
        shutil.rmtree(frames_dir)
    os.makedirs(frames_dir, exist_ok=True)

    sizes = {
        "waydroid": (1920, 1080),
        "redmi": (1600, 720),
    }
    frames = []
    tmp = tempfile.mkdtemp(prefix="bench_extract_")
    try:
        for rel, key, label, res, profile, mini_times, other_times in VIDEOS:
            video = os.path.join(ROOT, rel)
            if not os.path.isfile(video):
                sys.exit(f"missing reference video: {video}")
            w, h = sizes[res]
            track = dict(TRACKS[res])
            bar_samples = []

            for ti, t in enumerate(mini_times):
                prefix = f"{key}_m{ti}"
                extract_sequence(video, t, tmp, prefix, FRAMES_PER_TIMESTAMP)
                for k in range(FRAMES_PER_TIMESTAMP):
                    src = os.path.join(tmp, f"{prefix}_{k}.png")
                    name = f"{prefix}_{k}.png"
                    shutil.move(src, os.path.join(frames_dir, name))
                    if profile == "GENERIC":
                        bw = measure_bar_width(os.path.join(frames_dir, name), track)
                        if bw and 20 <= bw <= track["width"]:
                            bar_samples.append(bw)
                    frames.append({
                        "file": name,
                        "video": label,
                        "width": w,
                        "height": h,
                        "rodProfile": profile,
                        "track": track,
                        "fishColor": FISH_COLOR,
                        "minigame": True,
                        "timestamp": round(t + k / (60.0 if res == "waydroid" else 30.0), 3),
                    })

            for ti, t in enumerate(other_times):
                name = f"{key}_n{ti}.png"
                dst = os.path.join(frames_dir, name)
                extract_frame(video, t, dst)
                cream = cream_pixels(dst, w, h)
                if cream < 200:
                    print(f"warning: {name} has only {cream} cream pixels (expected C$ HUD)", file=sys.stderr)
                frames.append({
                    "file": name,
                    "video": label,
                    "width": w,
                    "height": h,
                    "rodProfile": profile,
                    "track": track,
                    "fishColor": FISH_COLOR,
                    "minigame": False,
                    "timestamp": round(t, 3),
                })

            if profile == "GENERIC" and bar_samples:
                median_bar = int(np.median(bar_samples))
                # DetectionSpec.barWidth = (track.width * (0.3 + rodControl) + 1).toInt()
                rod_control = round((median_bar - 1) / track["width"] - 0.3, 6)
            else:
                rod_control = 0.0
            for f in frames:
                if f["video"] == label:
                    f["track"] = dict(track, rodControl=rod_control)
                    f["rodControl"] = rod_control
            print(f"{label}: {w}x{h} track={track} rodControl={rod_control}"
                  f"{' (bar ' + str(int(np.median(bar_samples))) + 'px)' if bar_samples else ''}")

        meta = {
            "iterations": ITERATIONS,
            "warmup": WARMUP,
            "frames": frames,
        }
        with open(os.path.join(out_dir, "meta.json"), "w") as fh:
            json.dump(meta, fh, indent=1)
        print(f"wrote {len(frames)} frames to {frames_dir}")
    finally:
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    main()
