"""Offline reference labeler for the fishing minigame.

Extracts sampled frames, labels them with the independent detectors in detectors.py, writes
labels.json, overlay spot-check images and the flat out/eval.tsv export.

Usage: python3 tools/eval/labeler.py [--only SLUG ...] [--no-overlays] [--tsv-only]
Run tools/eval/calibrate.py first to (re)generate calibration.json.
"""

import argparse
import json
import os
import time
from collections import deque

import numpy as np
from PIL import Image, ImageDraw

import common as C
from common import GENERIC, PINION, RUINOUS
from detectors import detect_frame

AMBIGUOUS_FLAGS = {
    "hud_partial", "hud_weak", "hud_offscreen", "coins_visible", "bar_missing", "fish_missing",
    "bar_width_off", "bar_out_of_track", "fish_out_of_track", "slash", "minigame_transition",
}


AMBIGUOUS_FLAGS = {
    "hud_partial", "hud_weak", "hud_offscreen", "coins_visible", "bar_missing", "fish_missing",
    "bar_width_off", "bar_out_of_track", "fish_out_of_track", "slash", "minigame_transition",
}


def finalize_label(frame_num, fps, width, height, track, res, prev_mini, next_mini):
    flags = list(res["flags"])
    if prev_mini is not None and prev_mini != res["is_minigame"]:
        flags.append("minigame_transition")
    if next_mini is not None and next_mini != res["is_minigame"]:
        flags.append("minigame_transition")
    label = {
        "frame": int(frame_num),
        "time_s": round(frame_num / fps, 4),
        "file": f"frames/frame_{frame_num:06d}.png",
        "width": width,
        "height": height,
        "is_minigame": bool(res["is_minigame"]),
        "track": {"x": track["x"], "y": track["y"], "w": track["w"], "h": track["h"]},
        "bar_x1": None if res["bar"] is None else int(res["bar"][0]),
        "bar_x2": None if res["bar"] is None else int(res["bar"][1]),
        "fish_x": None if res["fish_x"] is None else int(res["fish_x"]),
        "notes": [[int(p[0]), int(p[1])] for p in res["notes"]],
        "resonance": bool(res["resonance"]),
        "presence": float(res["presence"]),
        "top_edge": float(res["top_edge"]),
        "ambiguous": any(f in AMBIGUOUS_FLAGS for f in flags),
        "flags": flags,
    }
    return label


def draw_overlay(frame, label, out_path):
    im = Image.fromarray(frame)
    d = ImageDraw.Draw(im)
    track = label["track"]
    x, y, w, h = track["x"], track["y"], track["w"], track["h"]
    d.rectangle([x, y, x + w - 1, y + h - 1], outline=(255, 220, 0), width=2)
    if label["bar_x1"] is not None:
        x1, x2 = label["bar_x1"], label["bar_x2"]
        d.line([x1, y - 14, x1, y + h + 14], fill=(0, 255, 0), width=3)
        d.line([x2, y - 14, x2, y + h + 14], fill=(0, 255, 0), width=3)
        d.line([x1, y - 16, x2, y - 16], fill=(0, 255, 0), width=2)
    if label["fish_x"] is not None:
        fx = label["fish_x"]
        d.line([fx, y - 34, fx, y + h + 34], fill=(255, 40, 40), width=3)
    for nx, ny in label["notes"]:
        d.ellipse([nx - 20, ny - 20, nx + 20, ny + 20], outline=(0, 255, 255), width=3)
        d.line([nx - 6, ny, nx + 6, ny], fill=(0, 255, 255), width=2)
        d.line([nx, ny - 6, nx, ny + 6], fill=(0, 255, 255), width=2)
    status = "MINIGAME" if label["is_minigame"] else "no-minigame"
    text = (f"frame {label['frame']}  {status}  presence {label['presence']}  "
            f"bar {label['bar_x1']}-{label['bar_x2']}  fish {label['fish_x']}  "
            f"res {label['resonance']}  notes {len(label['notes'])}  "
            f"ambiguous {label['ambiguous']}  flags {','.join(label['flags'])}")
    d.rectangle([0, 0, min(im.width, 12 * len(text) + 12), 22], fill=(0, 0, 0))
    d.text((6, 5), text, fill=(255, 255, 0))
    im.save(out_path)


def _spread(items, count):
    if count <= 0 or not items:
        return []
    if len(items) <= count:
        return list(items)
    idxs = sorted({int(round(i * (len(items) - 1) / (count - 1))) for i in range(count)})
    return [items[i] for i in idxs]


def choose_overlays(labels, rod):
    mini = [l for l in labels if l["is_minigame"]]
    non = [l for l in labels if not l["is_minigame"]]
    picks = []
    picks += _spread(mini, 4)
    if rod == PINION:
        picks += _spread([l for l in mini if l["resonance"]], 2)
        picks += _spread([l for l in mini if l["notes"]], 2)
    picks += _spread([l for l in mini if l["ambiguous"]], 3)
    picks += _spread(non, 2)
    picks += _spread([l for l in labels if l["ambiguous"]], 4)
    seen = set()
    out = []
    for label in picks:
        if label["frame"] in seen:
            continue
        seen.add(label["frame"])
        out.append(label)
    return out[:14]


def process_video(entry, calib, out_root, overlays=True):
    slug = entry["slug"]
    rod = entry["rod"]
    path = C.video_path(entry)
    info = C.ffprobe(path)
    width, height, fps, nb_frames = info["width"], info["height"], info["fps"], info["nb_frames"]
    vcal = calib["videos"][slug]
    track = vcal["track"]
    step = entry["step"]
    rod_control = vcal.get("rod_control")
    expected_bar = None
    if rod == GENERIC and rod_control is not None:
        expected_bar = int(track["w"] * (0.3 + rod_control) + 1)
    out_dir = os.path.join(out_root, slug)
    frames_dir = os.path.join(out_dir, "frames")
    os.makedirs(frames_dir, exist_ok=True)
    n_sampled_est = max(1, (nb_frames + step - 1) // step)
    nonmini_stride = max(1, int(round(n_sampled_est / 50.0)))
    mini_stride = int(entry.get("minigame_stride", 1))

    pending = deque()
    frame_buffers = {}
    saved_labels = []
    t0 = time.time()

    def flush(item):
        k, frame_num, res, prev_mini, next_mini = item
        label = finalize_label(frame_num, fps, width, height, track, res, prev_mini, next_mini)
        transition = any(f == "minigame_transition" for f in label["flags"])
        mini_due = res["is_minigame"] and k % mini_stride == 0
        nonmini_due = (not res["is_minigame"]) and k % nonmini_stride == 0
        if transition or mini_due or nonmini_due:
            Image.fromarray(frame_buffers.pop(k)).save(
                os.path.join(frames_dir, f"frame_{frame_num:06d}.png"), compress_level=6)
            saved_labels.append(label)
        else:
            frame_buffers.pop(k, None)

    for k, (frame_num, frame) in enumerate(C.iter_sampled_frames(path, width, height, step)):
        if k % 100 == 0:
            print(f"  [{slug}] sampled {k}/{n_sampled_est} ({time.time() - t0:.1f}s)", flush=True)
        res = detect_frame(rod, frame, track, expected_bar)
        prev_mini = pending[-1][2]["is_minigame"] if pending else None
        if pending:
            pk, pf, pres, pprev, _ = pending[-1]
            pending[-1] = (pk, pf, pres, pprev, res["is_minigame"])
        pending.append((k, frame_num, res, prev_mini, None))
        frame_buffers[k] = frame
        while len(pending) >= 2:
            flush(pending.popleft())
    while pending:
        flush(pending.popleft())

    stats = {
        "sampled": int(n_sampled_est), "saved": len(saved_labels),
        "minigame": sum(1 for l in saved_labels if l["is_minigame"]),
        "non_minigame": sum(1 for l in saved_labels if not l["is_minigame"]),
        "ambiguous": sum(1 for l in saved_labels if l["ambiguous"]),
        "resonance": sum(1 for l in saved_labels if l["resonance"]),
        "with_notes": sum(1 for l in saved_labels if l["notes"]),
        "bar_missing": sum(1 for l in saved_labels if "bar_missing" in l["flags"]),
        "fish_missing": sum(1 for l in saved_labels if "fish_missing" in l["flags"]),
        "slash": sum(1 for l in saved_labels if "slash" in l["flags"]),
        "minigame_transition": sum(1 for l in saved_labels if "minigame_transition" in l["flags"]),
    }
    meta = {
        "slug": slug,
        "rod": rod,
        "rod_name": entry["rod_name"],
        "source": entry["path"],
        "width": width, "height": height, "fps": fps, "fps_text": info["fps_text"],
        "frame_count": nb_frames, "duration_s": round(info["duration"], 3),
        "sample_step": step,
        "minigame_stride": mini_stride,
        "non_minigame_stride": nonmini_stride,
        "track": track,
        "track_calibration": vcal.get("track_calibration", {}),
        "bar_width_median": vcal.get("bar_width_median"),
        "rod_control": rod_control,
        "expected_bar_width": expected_bar,
        "stats": stats,
    }
    labels_doc = {"video": meta, "frames": saved_labels}
    with open(os.path.join(out_dir, "labels.json"), "w", encoding="utf-8") as handle:
        json.dump(labels_doc, handle, indent=1)

    overlay_labels = []
    if overlays:
        overlays_dir = os.path.join(out_dir, "overlays")
        os.makedirs(overlays_dir, exist_ok=True)
        for label in choose_overlays(saved_labels, rod):
            frame = np.asarray(Image.open(os.path.join(out_dir, label["file"])).convert("RGB"))
            draw_overlay(frame, label, os.path.join(overlays_dir, f"overlay_{label['frame']:06d}.png"))
            overlay_labels.append(label["frame"])
    meta["overlays"] = overlay_labels
    print(f"  [{slug}] done: {stats} ({time.time() - t0:.1f}s)", flush=True)
    return meta


def write_eval_tsv(out_root, index):
    """Flatten every saved label into out/eval.tsv for DetectorReplayEvalTest.

    Columns (tab separated, 17): video, rod, width, height, track x, y, w, h, rod_control,
    file, is_minigame, bar_x1, bar_x2, fish_x, resonance, ambiguous, notes ("x,y;x,y").
    """
    header = ("video\trod\twidth\theight\ttrack_x\ttrack_y\ttrack_w\ttrack_h\trod_control"
              "\tfile\tis_minigame\tbar_x1\tbar_x2\tfish_x\tresonance\tambiguous\tnotes")
    rows = [header]
    for video in index["videos"]:
        labels_path = os.path.join(out_root, video["slug"], "labels.json")
        if not os.path.exists(labels_path):
            continue
        with open(labels_path, "r", encoding="utf-8") as handle:
            frames = json.load(handle)["frames"]
        track = video["track"]
        rc = video.get("rod_control")
        rc_text = "0" if rc is None else f"{float(rc):.3f}"
        for label in frames:
            notes = ";".join(f"{x},{y}" for x, y in label["notes"])
            bar_x1 = "" if label["bar_x1"] is None else str(label["bar_x1"])
            bar_x2 = "" if label["bar_x2"] is None else str(label["bar_x2"])
            fish_x = "" if label["fish_x"] is None else str(label["fish_x"])
            rows.append("\t".join([
                video["slug"], video["rod"], str(label["width"]), str(label["height"]),
                str(track["x"]), str(track["y"]), str(track["w"]), str(track["h"]), rc_text,
                label["file"], "1" if label["is_minigame"] else "0",
                bar_x1, bar_x2, fish_x, "1" if label["resonance"] else "0",
                "1" if label["ambiguous"] else "0", notes,
            ]))
    tsv_path = os.path.join(out_root, "eval.tsv")
    with open(tsv_path, "w", encoding="utf-8") as handle:
        handle.write("\n".join(rows) + "\n")
    print(f"wrote {tsv_path} ({len(rows) - 1} rows)")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--only", nargs="*", default=None, help="video slugs to process")
    parser.add_argument("--no-overlays", action="store_true")
    parser.add_argument("--out", default=C.OUT_DIR)
    parser.add_argument("--tsv-only", action="store_true",
                        help="only rebuild out/eval.tsv from existing labels.json files")
    args = parser.parse_args()
    if not os.path.exists(C.CALIBRATION_PATH):
        raise SystemExit("calibration.json missing; run: python3 tools/eval/calibrate.py")
    calib = C.load_calibration()
    os.makedirs(args.out, exist_ok=True)
    index_path = os.path.join(args.out, "index.json")
    index = {"videos": []}
    if os.path.exists(index_path):
        with open(index_path, "r", encoding="utf-8") as handle:
            old = json.load(handle)
        index["videos"] = [v for v in old.get("videos", [])]
    if args.tsv_only:
        write_eval_tsv(args.out, index)
        return
    processed = []
    for entry in C.VIDEOS:
        if args.only and entry["slug"] not in args.only:
            continue
        if entry["slug"] not in calib["videos"]:
            print(f"skipping {entry['slug']}: not in calibration.json")
            continue
        print(f"processing {entry['slug']} ...", flush=True)
        meta = process_video(entry, calib, args.out, overlays=not args.no_overlays)
        processed.append(meta)
        index["videos"] = [v for v in index["videos"] if v["slug"] != meta["slug"]] + [meta]
    index["videos"].sort(key=lambda v: [e["slug"] for e in C.VIDEOS].index(v["slug"]))
    index["schema"] = {
        "labels": "out/<slug>/labels.json: {video: {...calibrated metadata...}, frames: [label...]}",
        "tsv": "out/eval.tsv: flat export for DetectorReplayEvalTest, 17 tab-separated columns: "
               "video, rod, width, height, track x, y, w, h, rod_control, file, is_minigame, "
               "bar_x1, bar_x2, fish_x, resonance, ambiguous, notes ('x,y;x,y')",
        "sampling": "60 fps clips sample every 3rd frame, 30 fps every 2nd; minigame frames are "
                    "kept at the video's minigame_stride (2 for pinion-waydroid, 4 for "
                    "pinion-redmi, 1 otherwise); transition frames are always kept; other "
                    "non-minigame frames are spread at non_minigame_stride",
        "label": {
            "frame": "original video frame index (0-based)",
            "time_s": "frame / fps",
            "file": "PNG path relative to out/<slug>/",
            "track": "{x,y,w,h} calibrated play field",
            "bar_x1/bar_x2": "visible bar fill extent in frame pixels, inclusive; null if absent",
            "fish_x": "fish marker centre x in frame pixels; null if absent/occluded",
            "notes": "Pinion Aria [[x,y],...] note glyph centres in the actionable band",
            "resonance": "Pinion Aria resonance state",
            "presence": "fraction of calibrated track pixels matching the rod's HUD mask (0..1)",
            "top_edge": "fraction of track columns with a sharp colour jump at track.y (0..1)",
            "ambiguous": "true when any flag is set (never a guess: uncertain fields are null)",
            "flags": "see tools/eval/README.md#flags",
        },
    }
    with open(index_path, "w", encoding="utf-8") as handle:
        json.dump(index, handle, indent=1)
    write_eval_tsv(args.out, index)
    print(f"wrote {index_path} ({len(processed)} videos processed this run)")


if __name__ == "__main__":
    main()
