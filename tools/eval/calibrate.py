"""Calibrate the track rectangle and generic-rod bar width from the reference videos.

Measures the visible track band (the play field the bar and fish move across), then measures
the bar width shown in the video and derives the `rodControl` value that makes the app's
DetectionSpec formula `int(track.width * (0.3 + rodControl) + 1)` reproduce it.

Usage: python3 tools/eval/calibrate.py [--only SLUG ...]
Writes tools/eval/calibration.json, consumed by labeler.py.
"""

import argparse
import json
import os
import sys

import numpy as np

import common as C
from common import GENERIC


def calibrate_video(entry, n_probe=32):
    from detectors import detect_frame  # local import keeps calibrate usable on its own
    slug = entry["slug"]
    rod = entry["rod"]
    path = C.video_path(entry)
    info = C.ffprobe(path)
    width, height = info["width"], info["height"]
    frames = C.probe_video_frames(path, width, height, info["nb_frames"], info["fps"], n_probe)
    track_info = C.calibrate_track_from_frames(rod, frames, width, height)
    track = track_info["track"]
    widths = []
    for frame in frames:
        res = detect_frame(rod, frame, track)
        if res["is_minigame"] and res["bar"] is not None:
            widths.append(res["bar"][1] - res["bar"][0] + 1)
    measured = int(round(float(np.median(widths)))) if widths else None
    out = {
        "rod": rod,
        "track": track,
        "track_calibration": {
            "probe_frames": track_info["probe_frames"],
            "voted_rows": track_info["voted_rows"],
        },
        "bar_width_median": measured,
        "bar_width_samples": len(widths),
        "bar_width_histogram": {
            str(k): int(v) for k, v in zip(*np.unique(widths, return_counts=True))
        } if widths else {},
    }
    if rod == GENERIC and measured:
        # Solve int(w * (0.3 + rc) + 1) == measured, with a tiny epsilon so float truncation lands
        # on `measured` rather than one below it.
        rc = round((measured - 1) / track["w"] - 0.3, 3)
        for _ in range(20):
            predicted = int(track["w"] * (0.3 + rc) + 1)
            if predicted == measured:
                break
            rc = round(rc + (0.001 if predicted < measured else -0.001), 3)
        out["rod_control"] = rc
        out["predicted_bar_width"] = int(track["w"] * (0.3 + rc) + 1)
        if out["predicted_bar_width"] != measured:
            print(f"  warning: predicted bar width {out['predicted_bar_width']} != measured {measured}")
    return out


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--only", nargs="*", default=None, help="video slugs to calibrate")
    parser.add_argument("--probe", type=int, default=32, help="probe frames per video")
    args = parser.parse_args()
    videos = {}
    if os.path.exists(C.CALIBRATION_PATH):
        with open(C.CALIBRATION_PATH, "r", encoding="utf-8") as handle:
            videos = json.load(handle).get("videos", {})
    for entry in C.VIDEOS:
        if args.only and entry["slug"] not in args.only:
            continue
        print(f"calibrating {entry['slug']} ...", flush=True)
        try:
            result = calibrate_video(entry, n_probe=args.probe)
        except Exception as exc:  # keep other videos usable when one clip is odd
            print(f"  failed: {exc}", file=sys.stderr)
            continue
        videos[entry["slug"]] = result
        summary = {k: result[k] for k in ("track", "bar_width_median", "rod_control", "predicted_bar_width") if k in result}
        print(f"  {summary}", flush=True)
    doc = {
        "method": (
            "Track band = rows where a majority of probe frames show a track-coloured run "
            "spanning the frame centre (>=30% width); x extent = median run edges. Bar width = "
            "median measured bar fill extent over probe frames; rodControl solves "
            "int(track.width*(0.3+rodControl)+1) = bar width (generic UI only)."
        ),
        "videos": videos,
    }
    with open(C.CALIBRATION_PATH, "w", encoding="utf-8") as handle:
        json.dump(doc, handle, indent=1)
    print(f"wrote {C.CALIBRATION_PATH}")


if __name__ == "__main__":
    main()
