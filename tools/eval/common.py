"""Shared helpers for the offline reference labeler.

Decodes video through ffmpeg pipes and works on numpy arrays; never imports app code.
"""

import json
import os
import subprocess

import numpy as np

GENERIC = "generic"
PINION = "pinion"
RUINOUS = "ruinous"

# Video table. `rod` selects the independent labeler for that UI family.
REPO_ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
REFERENCES = os.path.join(REPO_ROOT, "references")
OUT_DIR = os.path.join(REPO_ROOT, "tools", "eval", "out")
CALIBRATION_PATH = os.path.join(REPO_ROOT, "tools", "eval", "calibration.json")

VIDEOS = [
    {
        "slug": "default-waydroid-long",
        "rod": GENERIC,
        "rod_name": "Long Rod",
        "path": "references/Default UI Rods/waydroid/Long Rod.mp4",
        "step": 3, "minigame_stride": 1,
    },
    {
        "slug": "default-waydroid-nolife",
        "rod": GENERIC,
        "rod_name": "No-Life Rod",
        "path": "references/Default UI Rods/waydroid/No-Life Rod.mp4",
        "step": 3, "minigame_stride": 1,
    },
    {
        "slug": "default-waydroid-depths",
        "rod": GENERIC,
        "rod_name": "Rod Of The Depths",
        "path": "references/Default UI Rods/waydroid/Rod Of The Depths.mp4",
        "step": 3, "minigame_stride": 1,
    },
    {
        "slug": "default-redmi-nolife",
        "rod": GENERIC,
        "rod_name": "No-Life Rod",
        "path": "references/Default UI Rods/redmi/No-Life Rod.mp4",
        "step": 2, "minigame_stride": 1,
    },
    {
        "slug": "pinion-waydroid",
        "rod": PINION,
        "rod_name": "Pinion Aria",
        "path": "references/Pinion Aria/waydroid.mp4",
        "step": 3, "minigame_stride": 2,
    },
    {
        "slug": "pinion-redmi",
        "rod": PINION,
        "rod_name": "Pinion Aria",
        "path": "references/Pinion Aria/redmi.mp4",
        "step": 2, "minigame_stride": 4,
    },
    {
        "slug": "ruinous-waydroid",
        "rod": RUINOUS,
        "rod_name": "Ruinous Oath",
        "path": "references/Ruinous Oath/waydroid.mp4",
        "step": 3, "minigame_stride": 1,
    },
    {
        "slug": "ruinous-redmi",
        "rod": RUINOUS,
        "rod_name": "Ruinous Oath",
        "path": "references/Ruinous Oath/redmi.mp4",
        "step": 2, "minigame_stride": 1,
    },
]


def video_path(entry):
    return os.path.join(REPO_ROOT, entry["path"])


def ffprobe(path):
    out = subprocess.check_output(
        [
            "ffprobe", "-v", "error", "-select_streams", "v:0",
            "-show_entries", "stream=width,height,r_frame_rate,nb_frames",
            "-show_entries", "format=duration", "-of", "json", path,
        ],
        text=True,
    )
    info = json.loads(out)
    stream = info["streams"][0]
    num, den = stream["r_frame_rate"].split("/")
    return {
        "width": int(stream["width"]),
        "height": int(stream["height"]),
        "fps": float(num) / float(den),
        "fps_text": stream["r_frame_rate"],
        "nb_frames": int(stream.get("nb_frames", 0)),
        "duration": float(info["format"]["duration"]),
    }


def decode_frame_at(path, index, width, height, fps):
    """Accurately decode one frame by index using a fast input seek."""
    t = max(0.0, index / fps - 0.001)
    raw = subprocess.check_output(
        [
            "ffmpeg", "-v", "error", "-ss", f"{t:.4f}", "-i", path,
            "-frames:v", "1", "-f", "rawvideo", "-pix_fmt", "rgb24", "-",
        ]
    )
    if len(raw) < width * height * 3:
        return None
    return np.frombuffer(raw, dtype=np.uint8, count=width * height * 3).reshape(height, width, 3)


def iter_sampled_frames(path, width, height, step):
    """Yield (original_frame_index, rgb uint8 array) for frames n where n % step == 0."""
    proc = subprocess.Popen(
        [
            "ffmpeg", "-v", "error", "-i", path,
            "-vf", f"select='not(mod(n\\,{step}))'", "-fps_mode", "passthrough",
            "-f", "rawvideo", "-pix_fmt", "rgb24", "-",
        ],
        stdout=subprocess.PIPE,
    )
    frame_bytes = width * height * 3
    k = 0
    try:
        while True:
            buf = proc.stdout.read(frame_bytes)
            if len(buf) < frame_bytes:
                break
            frame = np.frombuffer(buf, dtype=np.uint8).reshape(height, width, 3)
            yield k * step, frame
            k += 1
    finally:
        proc.stdout.close()
        proc.wait()


def luminance(rgb):
    """Integer luma (0..255) for an int array shaped (..., 3)."""
    r = rgb[..., 0].astype(np.int32)
    g = rgb[..., 1].astype(np.int32)
    b = rgb[..., 2].astype(np.int32)
    return (r * 299 + g * 587 + b * 114) // 1000


def track_mask(rod, rgb):
    """Pixels that can only be part of the track HUD (track body, bar fill, marker, arrows).

    Blue-dominant dark pixels are gameplay background. For the default/Ruinous dark track the
    body is near-black with a low blue excess; the fill is bright or warm/green. Pinion's track
    is a saturated lavender band, brighter than the dark-blue arena.
    """
    r = rgb[..., 0].astype(np.int32)
    g = rgb[..., 1].astype(np.int32)
    b = rgb[..., 2].astype(np.int32)
    if rod == PINION:
        return (b >= 190) & (r >= 130) & (b - r >= 25) & (g >= r - 15)
    lum = (r * 299 + g * 587 + b * 114) // 1000
    dark_track = (lum <= 60) & (b - r <= 25)
    bright = lum >= 100
    warm = (lum >= 40) & ((r - b >= 8) | (g - b >= 8))
    return dark_track | bright | warm


def hud_mask(rod, rgb):
    """Pixels that belong to the track HUD in any of its states (used only for presence)."""
    mask = track_mask(rod, rgb)
    if rod == PINION:
        # The Pinion bar fill can be a dim pink/lavender whose blue excess is below the track
        # mask threshold; include it so a wide bar cannot hide the HUD.
        r = rgb[..., 0].astype(np.int32)
        g = rgb[..., 1].astype(np.int32)
        b = rgb[..., 2].astype(np.int32)
        mask |= (b >= 180) & (r >= 150) & (b - r >= 10) & (g >= 130) & (g - r <= 25)
        # ... or a dim mauve/pink bar fill that is darker than the track (b <= r).
        mask |= (r >= 140) & (g >= 100) & (b >= 140) & (r - g >= 20)
    return mask


def top_edge_fraction(rgb, track):
    """Fraction of track columns whose colour jumps between just above the track and inside it.

    The track has a sharp horizontal top edge over the gameplay background; a UI panel that
    merely overlaps the band (the hotbar in non-minigame frames) has no such edge at track.y.
    """
    H, W = rgb.shape[:2]
    x, y, w = track["x"], track["y"], track["w"]
    x0, x1 = max(0, x + 4), min(W, x + w - 4)
    if x1 <= x0 or y < 3:
        return 0.0
    above = rgb[max(0, y - 6):max(1, y - 3), x0:x1].astype(np.int32).mean(axis=0)
    inside = rgb[min(H - 1, y + 2):min(H, y + 5), x0:x1].astype(np.int32).mean(axis=0)
    diff = np.abs(above - inside).mean(axis=1)
    return float((diff >= 18).mean())


def _runs(flags, min_len=1, gap=0):
    """Return inclusive (start, end) runs of True, merging runs separated by <= gap False px."""
    idx = np.flatnonzero(flags)
    if idx.size == 0:
        return []
    out = []
    start = prev = int(idx[0])
    for i in idx[1:]:
        i = int(i)
        if i - prev <= gap + 1:
            prev = i
        else:
            if prev - start + 1 >= min_len:
                out.append((start, prev))
            start = prev = i
    if prev - start + 1 >= min_len:
        out.append((start, prev))
    return out


def track_run_at_row(row_mask, width, gap=12):
    """The long track run for one band row, or None.

    The track/bar always spans the frame centre, so the merged run containing the centre (or
    nearest to it) is the track; other dark/bright patches in the gameplay background are
    discarded. Returns (left, right) or None when the run is shorter than 30 % of the width.
    """
    runs = _runs(row_mask, min_len=1, gap=gap)
    if not runs:
        return None
    cx = width // 2
    chosen = None
    for left, right in runs:
        if left <= cx <= right:
            chosen = (left, right)
            break
    if chosen is None:
        chosen = min(runs, key=lambda lr: abs((lr[0] + lr[1]) / 2.0 - cx))
    if chosen[1] - chosen[0] + 1 < 0.3 * width:
        return None
    return chosen


def probe_video_frames(path, width, height, nb_frames, fps, n_probe=32):
    """Decode evenly spaced probe frames (one seek each)."""
    indices = sorted({int((i + 0.5) * nb_frames / n_probe) for i in range(n_probe)})
    frames = []
    for idx in indices:
        frame = decode_frame_at(path, idx, width, height, fps)
        if frame is not None:
            frames.append(frame)
    return frames


def calibrate_track_from_frames(rod, frames, width, height):
    """Measure the visible track band from probe frames.

    Rows where a long track-like run spans the centre vote for the track y band; the x extent
    is the median run edge over those rows/frames, which rejects arrow heads and glancing
    overlaps.
    """
    row_counts = {}
    row_runs = {}
    y_lo, y_hi = int(0.55 * height), int(0.98 * height)
    for frame in frames:
        mask = track_mask(rod, frame)
        for y in range(y_lo, y_hi):
            run = track_run_at_row(mask[y], width)
            if run is not None:
                row_counts[y] = row_counts.get(y, 0) + 1
                row_runs.setdefault(y, []).append(run)
    if not row_counts:
        raise RuntimeError(f"could not find a track band in {path}")
    max_count = max(row_counts.values())
    threshold = max(2, int(np.ceil(0.5 * max_count)))
    rows = sorted(y for y, c in row_counts.items() if c >= threshold)
    groups = []
    start = prev = rows[0]
    for y in rows[1:]:
        if y == prev + 1:
            prev = y
        else:
            groups.append((start, prev))
            start = prev = y
    groups.append((start, prev))
    # Longest group; ties broken by summed votes.
    y0, y1 = max(groups, key=lambda g: (g[1] - g[0], sum(row_counts.get(y, 0) for y in range(g[0], g[1] + 1))))
    # x extent: per-frame column occupancy of the HUD mask inside the band. Track columns are
    # occupied across the band rows; arrow heads, the thin marker gap and the bar (which may be a
    # dim fill) are handled by the gap merge. The bar splits the track into left/right segments
    # only when it is wide and dim, so the span takes the track segment on each side of centre;
    # the union over frames recovers both ends because the bar moves.
    lo, hi = int(0.2 * width), int(0.8 * width)
    cx = width // 2
    min_len = max(8, int(0.08 * width))
    spans = []
    for frame in frames:
        mask = hud_mask(rod, frame)
        frac = mask[y0:y1 + 1, lo:hi].mean(axis=0)
        runs = [(lo + l, lo + r) for l, r in _runs(frac >= 0.6, min_len=min_len, gap=12)]
        if not runs:
            continue
        containing = [p for p in runs if p[0] <= cx <= p[1]]
        if containing:
            spans.append(containing[0])
            continue
        left_runs = [p for p in runs if p[1] < cx]
        right_runs = [p for p in runs if p[0] > cx]
        if left_runs and right_runs:
            left = max(left_runs, key=lambda p: p[1] - p[0])[0]
            right = max(right_runs, key=lambda p: p[1] - p[0])[1]
            spans.append((left, right))
    if spans:
        # The track span repeats across frames, while gameplay objects that happen to cross the
        # band (or the hotbar in non-minigame frames) vary; the most common pair is the track.
        counts = {}
        for span in spans:
            counts[span] = counts.get(span, 0) + 1
        (x0, x1), _ = max(counts.items(), key=lambda kv: (kv[1], kv[0][1] - kv[0][0]))
    else:
        x0, x1 = 0, width - 1
    return {
        "track": {"x": x0, "y": int(y0), "w": x1 - x0 + 1, "h": int(y1 - y0 + 1)},
        "probe_frames": len(frames),
        "voted_rows": {str(y): int(row_counts[y]) for y in range(max(y_lo, y0 - 3), min(y_hi, y1 + 4)) if y in row_counts},
    }


def load_calibration():
    with open(CALIBRATION_PATH, "r", encoding="utf-8") as handle:
        return json.load(handle)
