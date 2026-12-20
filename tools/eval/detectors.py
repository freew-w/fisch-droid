"""Independent per-frame detectors for the offline reference labeler.

Default UI (generic), Pinion Aria and Ruinous Oath are labelled from their visible UI traits.
This module does not import app code; labeler.py drives it and calibrate.py uses it to measure
bar widths.
"""

import numpy as np

import common as C
from common import GENERIC, PINION, RUINOUS


def _add_flag(res, flag):
    if flag not in res["flags"]:
        res["flags"].append(flag)


def _weighted_x(counts, left, right, offset):
    xs = np.arange(left, right + 1)
    weights = counts[left:right + 1].astype(np.float64)
    if weights.sum() <= 0:
        return None
    return int(round(float((xs * weights).sum() / weights.sum()))) + offset


def _marker_mask(rgb):
    """Default/Ruinous fish marker: thin grey-blue vertical line with a pale outline."""
    r = rgb[..., 0].astype(np.int32)
    g = rgb[..., 1].astype(np.int32)
    b = rgb[..., 2].astype(np.int32)
    return ((r >= 45) & (r <= 105) & (g >= 50) & (g <= 110) & (b >= 62) & (b <= 125)
            & (b - r >= 6) & (b - r <= 34) & (np.abs(r - g) <= 10))


def _track_end_border(frame, track):
    """Number of warm dark border columns at the track's left/right end (the redmi UI draws a
    2px brown end cap). The waydroid track has none, and a bar fill covering the end is bright,
    so the check is on the colour at the end columns' middle rows."""
    H, W = frame.shape[:2]
    x, y, w, h = track["x"], track["y"], track["w"], track["h"]
    rows = (y + h // 4, y + h // 2, y + 3 * h // 4)

    def is_border(col):
        if not (0 <= col < W):
            return False
        for row in rows:
            if not (0 <= row < H):
                continue
            r, g, b = (int(v) for v in frame[row, col])
            lum = (r * 299 + g * 587 + b * 114) // 1000
            if 35 <= lum <= 100 and ((r - b >= 8) or (g - b >= 8)):
                return True
        return False

    left = 2 if is_border(x) and is_border(x + 1) else 0
    right = 2 if is_border(x + w - 1) and is_border(x + w - 2) else 0
    return left, right


def _bar_columns_generic(frame, track, expected_bar, fish_x=None):
    x, y, w, h = track["x"], track["y"], track["w"], track["h"]
    band = frame[y + 2:y + h - 2].astype(np.int32)
    r, g, b = band[..., 0], band[..., 1], band[..., 2]
    lum = C.luminance(band)
    # White bar or a tinted (red/green/olive) bar. The dark warm track end border (luma ~55) sits
    # below the warm floor, and a column must be fill on >=25 % of rows so a bright speck at the
    # track edge or a partly clipped glow cannot extend the bar.
    fill = (lum >= 120) | ((lum >= 45) & ((r - b >= 8) | (g - b >= 8)))
    all_rows = fill.mean(axis=0)
    # The rounded bar ends are anti-aliased and only fill the middle of the track height, while a
    # bright effect touching the bar from above can fill a similar share of rows. A weak column
    # (10-25 % of rows) only counts when it is fill in the middle band of the track.
    mid = fill[max(0, h // 4 - 2):max(1, h - h // 4 + 2)].mean(axis=0)
    col = (all_rows >= 0.25) | ((all_rows >= 0.10) & (mid >= 0.5))
    # The track's warm dark end cap is not bar fill.
    left_cap, right_cap = _track_end_border(frame, track)
    if left_cap:
        col[max(0, x):min(col.size, x + left_cap)] = False
    if right_cap:
        col[max(0, x + w - right_cap):min(col.size, x + w)] = False
    # The fish marker's pale outline is bright; cut the marker out so it cannot extend the bar
    # when it sits just outside the fill. The marker gap inside the bar is bridged by the gap.
    if fish_x is not None:
        col[max(0, fish_x - 10):min(col.size, fish_x + 11)] = False
    runs = C._runs(col[x - 4:x + w + 4], min_len=max(8, int(0.15 * w)), gap=24)
    if not runs:
        return None, ["bar_missing"]
    left, right = max(runs, key=lambda p: p[1] - p[0])
    x1, x2 = x - 4 + left, x - 4 + right
    # If the marker covered a bar edge, that edge is lost with the cut-out columns. The default
    # UI bar has a fixed width per rod, so rebuild the covered edge from the intact one.
    if expected_bar and fish_x is not None:
        near_left = abs(x1 - fish_x) <= 12
        near_right = abs(x2 - fish_x) <= 12
        if near_left and not near_right:
            x1 = x2 - expected_bar + 1
        elif near_right and not near_left:
            x2 = x1 + expected_bar - 1
    flags = []
    if expected_bar and abs((x2 - x1 + 1) - expected_bar) > max(10, 0.18 * expected_bar):
        flags.append("bar_width_off")
    return [int(x1), int(x2)], flags


def _bar_columns_ruinous(frame, track):
    x, y, w, h = track["x"], track["y"], track["w"], track["h"]
    band = frame[y + 2:y + h - 2].astype(np.int32)
    r, g, b = band[..., 0], band[..., 1], band[..., 2]
    lum = C.luminance(band)
    fill = (lum >= 120) | ((lum >= 35) & ((r - b >= 12) | (g - b >= 12)))
    frac = fill.mean(axis=0)
    # The redmi track draws a 2px brown end cap; it is warm like a brown fill, so drop it.
    left_cap, right_cap = _track_end_border(frame, track)
    if left_cap:
        frac[max(0, x):min(frac.size, x + left_cap)] = 0
    if right_cap:
        frac[max(0, x + w - right_cap):min(frac.size, x + w)] = 0
    runs = C._runs(frac[x - 4:x + w + 4] >= 0.5, min_len=max(12, w // 20), gap=12)
    if not runs:
        return None, ["bar_missing"]
    left, right = max(runs, key=lambda p: p[1] - p[0])
    return [int(x - 4 + left), int(x - 4 + right)], []


def _pinion_horizontal_bar(frame, track, fish_x=None):
    """Longest border-coloured horizontal run in the rows just above/below the track.

    The pill is taller than the track, so its cyan top/bottom border rows sit above/below the
    band and span the pill's full width. Looking row by row (instead of averaging a band) keeps
    the 3-4 px border sharp when the pill height/position shifts between states.
    """
    H, W = frame.shape[:2]
    x, y, w, h = track["x"], track["y"], track["w"], track["h"]
    xs0, xs1 = max(0, x - 10), min(W, x + w + 10)
    rows = list(range(max(0, y - 16), max(0, y))) + list(
        range(min(H, y + h), min(H, y + h + 16)))
    best = None
    for yy in rows:
        row = frame[yy, xs0:xs1].astype(np.int32)
        r, g, b = row[:, 0], row[:, 1], row[:, 2]
        border = (b >= 220) & (g >= 195) & (r >= 170) & (b - r >= 25)
        hit = np.zeros(W, dtype=bool)
        hit[xs0:xs1] = border
        if fish_x is not None:
            hit[max(0, fish_x - 8):min(W, fish_x + 9)] = False
        for left, right in C._runs(hit, min_len=max(40, int(0.12 * w)), gap=22):
            if right < x or left > x + w:
                continue
            if best is None or (right - left) > (best[1] - best[0]):
                best = (left, right)
    return best


def _pinion_vertical_groups(frame, track, fish_x=None):
    """Runs of columns whose vertical bar border spans the band (the pill's end borders)."""
    H, W = frame.shape[:2]
    x, y, w, h = track["x"], track["y"], track["w"], track["h"]
    band = frame[y + 3:y + h - 4].astype(np.int32)
    r, g, b = band[..., 0], band[..., 1], band[..., 2]
    # The pill's vertical end borders can be cyan or purple, like the fish marker; the marker
    # columns are cut out, and only thin groups (an end border, not a fill highlight) count.
    cyan_border = (g >= 195) & (b >= 200) & (r <= 165) & (b - r >= 60)
    purple_border = (b >= 205) & (r >= 165) & (g <= 180) & (r - g >= 35)
    cyan_fill = (b >= 220) & (g >= 195) & (r >= 170) & (b - r >= 25) & (g - r >= 5)
    red = (r > 180) & (r - g > 55) & (r - b > 50)
    counts = (cyan_border | purple_border | cyan_fill | red).sum(axis=0)
    cols = np.flatnonzero(counts[x - 4:x + w + 4] >= 0.6 * max(1, h - 7)) + x - 4
    if fish_x is not None:
        cols = cols[np.abs(cols - fish_x) > 10]
    groups = []
    if cols.size:
        start = prev = int(cols[0])
        for col in cols[1:]:
            if col - prev <= 2:
                prev = int(col)
            else:
                if 2 <= prev - start + 1 <= 16:
                    groups.append((start, prev))
                start = prev = int(col)
        if 2 <= prev - start + 1 <= 16:
            groups.append((start, prev))
    return groups


def _bar_columns_pinion(frame, track, fish_x=None):
    H, W = frame.shape[:2]
    x, y, w, h = track["x"], track["y"], track["w"], track["h"]
    span = None
    groups = _pinion_vertical_groups(frame, track, fish_x)
    run = _pinion_horizontal_bar(frame, track, fish_x)
    row_span = None
    if run is not None:
        # The horizontal border's rounded corners end inside the pill's vertical end borders.
        # When the vertical borders agree with that span, they give the true edge.
        row_span = [max(x - 4, run[0] - 2), min(x + w + 4, run[1] + 2)]
        if groups:
            if abs(groups[0][0] - row_span[0]) <= 8:
                row_span[0] = groups[0][0]
            if abs(groups[-1][1] - row_span[1]) <= 8:
                row_span[1] = groups[-1][1]
    v_span = None
    if len(groups) >= 2:
        vl, vr = groups[0][0], groups[-1][1]
        if int(0.08 * w) <= vr - vl + 1 <= int(0.65 * w):
            v_span = (vl, vr)
    span = None
    if row_span is not None:
        span = (row_span[0], row_span[1])
        # If both ends disagree with the vertical borders, the horizontal row caught only part
        # of the pill (fill highlight, in-band pill); the vertical end borders win.
        if v_span is not None and abs(v_span[0] - row_span[0]) > 8 and abs(
                v_span[1] - row_span[1]) > 8:
            span = v_span
    elif v_span is not None:
        span = v_span
    elif groups:
        span = (groups[0][0], groups[-1][1])
    if span is None:
        return None, ["bar_missing"]
    x1, x2 = int(span[0]), int(span[1])
    if (x2 - x1 + 1) < int(0.08 * w) or (x2 - x1 + 1) > int(0.65 * w):
        # A wild span means a UI element (snowflake, note) was caught; do not guess.
        return None, ["bar_width_off"]
    return [x1, x2], []


def _fish_columns_generic(frame, track):
    H = frame.shape[0]
    x, y, w, h = track["x"], track["y"], track["w"], track["h"]
    ext = max(12, int(round(h * 0.5)))
    y0, y1 = max(0, y - ext), min(H, y + h + ext)
    counts = _marker_mask(frame[y0:y1, x:x + w]).sum(axis=0)
    runs = [p for p in C._runs(counts >= 0.5 * (y1 - y0), min_len=2, gap=1) if p[1] - p[0] + 1 <= 16]
    if not runs:
        return None
    left, right = max(runs, key=lambda p: int(counts[p[0]:p[1] + 1].sum()))
    return _weighted_x(counts, left, right, x)


def _fish_columns_ruinous(frame, track):
    H = frame.shape[0]
    x, y, w, h = track["x"], track["y"], track["w"], track["h"]
    ext = max(12, int(round(h * 0.5)))
    y0, y1 = max(0, y - ext), min(H, y + h + ext)
    counts = _marker_mask(frame[y0:y1, x:x + w]).sum(axis=0)
    runs = [p for p in C._runs(counts >= 0.45 * (y1 - y0), min_len=2, gap=1) if p[1] - p[0] + 1 <= 16]
    if not runs:
        return None
    left, right = max(runs, key=lambda p: int(counts[p[0]:p[1] + 1].sum()))
    return _weighted_x(counts, left, right, x)


def _fish_columns_pinion(frame, track):
    """Cyan-to-purple vertical marker, told apart from the bar's cyan/purple end borders.

    The bar end borders can match the marker's colour, so candidates are scored by how far the
    line overhangs above/below the bar pill, where only the fish marker extends.
    """
    H, W = frame.shape[:2]
    x, y, w, h = track["x"], track["y"], track["w"], track["h"]
    ext = max(14, int(round(h * 0.5)))
    y0, y1 = max(0, y - ext), min(H, y + h + ext)
    win = frame[y0:y1, x:x + w].astype(np.int32)
    r, g, b = win[..., 0], win[..., 1], win[..., 2]
    cyan = (g >= 195) & (b >= 200) & (r <= 165) & (b - r >= 60)
    purple = (b >= 205) & (r >= 165) & (g <= 180) & (r - g >= 35)
    counts = (cyan | purple).sum(axis=0)
    runs = [p for p in C._runs(counts >= 0.2 * (y1 - y0), min_len=2, gap=1) if p[1] - p[0] + 1 <= 14]
    if not runs:
        return None

    def overhang(rows):
        sub = frame[rows, x:x + w].astype(np.int32)
        if sub.size == 0:
            return np.zeros(w, dtype=np.int32)
        rr, gg, bb = sub[..., 0], sub[..., 1], sub[..., 2]
        return ((bb >= 180) & (bb - rr >= 40) & (rr >= 80)).sum(axis=0)

    above = overhang(slice(max(0, y - 18), max(1, y - 9)))
    below = overhang(slice(min(H, y + h + 9), min(H, y + h + 18)))
    scored = []
    for left, right in runs:
        span = right - left + 1
        # A marker crosses the pill, so it overhangs on both sides; a bar end border only has
        # the one-sided glow. Averaging per column stops a wide border run outscoring the
        # thinner marker.
        up_mean = float(above[left:right + 1].sum()) / span
        down_mean = float(below[left:right + 1].sum()) / span
        scored.append((min(up_mean, down_mean), up_mean + down_mean, left, right))
    scored.sort(reverse=True)
    best = scored[0]
    if best[0] < 0.4:
        return None
    if len(scored) > 1 and scored[1][0] >= best[0]:
        return None  # cannot tell the marker from a bar end border
    return _weighted_x(counts, best[2], best[3], x)


def _ruinous_slash(frame, track):
    """Dark-red slash crossing the area above the track near the fish."""
    H, W = frame.shape[:2]
    x, y, w = track["x"], track["y"], track["w"]
    y0 = max(0, y - int(0.16 * H))
    # Stop 10 px above the track so the bar's top overhang (it is taller than the track) is not
    # mistaken for the slash.
    up = frame[y0:max(y0 + 1, y - 10), x + 10:x + w - 10].astype(np.int32)
    r, g, b = up[..., 0], up[..., 1], up[..., 2]
    red = ((r >= 35) & (r <= 150) & (r - g >= 25) & (r - b >= 12)
           & ((r * 299 + g * 587 + b * 114) // 1000 <= 100))
    return int(red.sum()) >= 2


def _pinion_resonance(frame, track):
    H, W = frame.shape[:2]
    x, y, w, h = track["x"], track["y"], track["w"], track["h"]
    rx0, rx1 = int(0.10 * W), int(0.90 * W)
    ry0 = max(y + h + max(4, h // 2), int(0.86 * H))
    ry1 = min(H, int(0.97 * H))
    if ry1 <= ry0:
        return False
    sub = frame[ry0:ry1:6, rx0:rx1:6].astype(np.float32).reshape(-1, 3)
    avg_r, avg_g, avg_b = sub.mean(axis=0)
    return bool(avg_b > 100 and avg_r > 55 and avg_b - avg_r > 20 and avg_b > avg_g)


def _pinion_notes(frame, track, resonance):
    H, W = frame.shape[:2]
    x, y, w = track["x"], track["y"], track["w"]
    y0 = 0 if resonance else max(0, y - int(0.70 * H))
    y1 = min(H - 1, y - int((0.16 if resonance else 0.075) * H))
    notes = []
    if y1 <= y0:
        return notes
    band = frame[y0:y1 + 1, x:x + w].astype(np.int32)
    r, g, b = band[..., 0], band[..., 1], band[..., 2]
    # Bright periwinkle note glyphs; the bar fill and the bird are excluded by the blue excess.
    note = (b >= 235) & (g >= 180) & (r >= 160) & (b - r >= 25) & (b - g >= 25)
    col_count = note.sum(axis=0)
    row_sum = (note * (np.arange(note.shape[0])[:, None] + y0)).sum(axis=0)
    for left, right in C._runs(col_count > 0, min_len=1, gap=3):
        width = right - left + 1
        if not (8 <= width <= 96):
            continue
        total = int(col_count[left:right + 1].sum())
        if total < 16:
            continue
        cx = x + (left + right) / 2.0
        cy = float(row_sum[left:right + 1].sum() / total)
        notes.append([int(round(cx)), int(round(cy))])
    notes.sort(key=lambda p: p[1])
    return notes


def _coins_hud_visible(frame):
    """True when the cream "C$" money HUD is showing in the bottom-right corner.

    The game hides the C$ HUD for the whole minigame phase (including the HUD fade-in/out and the
    "Tap & Hold Anywhere!" prompt). The money readout sits at x >= 0.915W, y >= 0.885H; its glyphs
    are neutral/cream and fade in and out, so the test counts neutral pale pixels rather than
    matching one exact colour. Minigame frames have none there.
    """
    H, W = frame.shape[:2]
    sub = frame[int(H * 0.885):, int(W * 0.915):].astype(np.int32)
    r, g, b = sub[..., 0], sub[..., 1], sub[..., 2]
    lum = (r * 299 + g * 587 + b * 114) // 1000
    mx = np.maximum(np.maximum(r, g), b)
    mn = np.minimum(np.minimum(r, g), b)
    neutral = (mx - mn <= 60) & (r - g <= 25) & (g <= r + 10)
    return int((neutral & (lum >= 100)).sum()) >= 40


def detect_frame(rod, frame, track, expected_bar=None):
    """Label one frame. Returns a dict with presence / is_minigame / bar / fish_x / notes ..."""
    H, W = frame.shape[:2]
    x, y, w, h = track["x"], track["y"], track["w"], track["h"]
    res = {
        "presence": 0.0, "top_edge": 0.0, "coins_visible": True, "is_minigame": False,
        "bar": None, "fish_x": None, "notes": [], "resonance": False, "flags": [],
    }
    rows = slice(max(0, y + 3), min(H, y + h - 3))
    roi = frame[rows, max(0, x + 4):min(W, x + w - 4)]
    presence = float(C.hud_mask(rod, roi).mean())
    top_edge = C.top_edge_fraction(frame, track)
    res["presence"] = round(presence, 3)
    res["top_edge"] = round(top_edge, 3)
    coins_visible = _coins_hud_visible(frame)
    res["coins_visible"] = coins_visible
    # The track HUD is present when its body covers the band and the band has the track's sharp
    # top edge; a hotbar panel overlapping the band fails the edge test.
    track_present = presence >= 0.5 and top_edge >= 0.35
    # The game hides the C$ HUD for the whole minigame phase. The track HUD fades/slides in a
    # little after C$ disappears and fades out before C$ returns, so "C$ hidden" marks the
    # pre-HUD intro and the fading outro as minigame too (HUD not at the calibrated track yet).
    res["is_minigame"] = bool(track_present or not coins_visible)
    if not res["is_minigame"]:
        # A partially visible HUD (fade in/out) has both some track body and some top edge; a
        # hotbar overlapping the band has high presence but no top edge and is not flagged.
        if (presence > 0.25 and top_edge > 0.15) or top_edge > 0.5:
            _add_flag(res, "hud_partial")
        return res
    if not track_present:
        # Minigame phase with the HUD not on the calibrated track (fade-in/out, prompt, HUD
        # sliding in from below); bar/fish are null and the frame is ambiguous.
        _add_flag(res, "hud_offscreen")
        return res
    if presence < 0.7 or top_edge < 0.4:
        _add_flag(res, "hud_weak")
    if coins_visible:
        # The C$ HUD is already fading back in while the track HUD is still visible (outro).
        _add_flag(res, "coins_visible")

    if rod == GENERIC:
        fish = _fish_columns_generic(frame, track)
        bar, flags = _bar_columns_generic(frame, track, expected_bar, fish)
    elif rod == RUINOUS:
        bar, flags = _bar_columns_ruinous(frame, track)
        fish = _fish_columns_ruinous(frame, track)
        if _ruinous_slash(frame, track):
            _add_flag(res, "slash")
    elif rod == PINION:
        fish = _fish_columns_pinion(frame, track)
        bar, flags = _bar_columns_pinion(frame, track, fish)
        res["resonance"] = _pinion_resonance(frame, track)
        res["notes"] = _pinion_notes(frame, track, res["resonance"])
    else:
        raise ValueError(f"unknown rod {rod}")

    for flag in flags:
        _add_flag(res, flag)
    if bar is not None:
        res["bar"] = bar
    if fish is not None:
        res["fish_x"] = fish
    if fish is None:
        _add_flag(res, "fish_missing")
    # The pill border/glow can stick out a few pixels past the calibrated track ends.
    if bar is not None and not (x - 6 <= bar[0] < bar[1] <= x + w + 5):
        _add_flag(res, "bar_out_of_track")
    if fish is not None and not (x <= fish <= x + w - 1):
        _add_flag(res, "fish_out_of_track")
    return res
