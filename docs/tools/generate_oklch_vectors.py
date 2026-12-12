#!/usr/bin/env python3
"""Generate named pen pairs from the container and independent OKLCH vectors.

The container has no general OKLCH transform. For arbitrary sRGB use the
architecture specification (1 - L), reducing chroma only at the gamut boundary.

Run read-only with the container's Python environment:
    /home/mcsbot/remarkable/.venv/bin/python -I docs/tools/generate_oklch_vectors.py
"""

from __future__ import annotations

import json
import math
import sys
from pathlib import Path

sys.dont_write_bytecode = True
CONTAINER_SRC = Path("/home/mcsbot/remarkable/src")
if CONTAINER_SRC.is_dir() and str(CONTAINER_SRC) not in sys.path:
    sys.path.insert(0, str(CONTAINER_SRC))

from rmcompanion.render import palette as container_palette  # noqa: E402

def srgb_to_linear(u: float) -> float:
    return u / 12.92 if u <= 0.04045 else ((u + 0.055) / 1.055) ** 2.4


def linear_to_srgb(u: float) -> float:
    u = min(max(u, 0.0), 1.0)
    return 12.92 * u if u <= 0.0031308 else 1.055 * (u ** (1.0 / 2.4)) - 0.055


def srgb_to_oklch(r: int, g: int, b: int) -> tuple[float, float, float]:
    lr = srgb_to_linear(r / 255.0)
    lg = srgb_to_linear(g / 255.0)
    lb = srgb_to_linear(b / 255.0)

    l = 0.4122214708 * lr + 0.5363325363 * lg + 0.0514459929 * lb
    m = 0.2119034982 * lr + 0.6806995451 * lg + 0.1073969566 * lb
    s = 0.0883024619 * lr + 0.2817188376 * lg + 0.6299787005 * lb

    l_ = math.cbrt(l)
    m_ = math.cbrt(m)
    s_ = math.cbrt(s)

    L = 0.2104542553 * l_ + 0.7936177850 * m_ - 0.0040720468 * s_
    a = 1.9779984951 * l_ - 2.4285922050 * m_ + 0.4505937099 * s_
    b_ = 0.0259040371 * l_ + 0.7827717662 * m_ - 0.8086757660 * s_

    C = math.hypot(a, b_)
    H = math.atan2(b_, a)
    return L, C, H


def oklab_to_linear_srgb(L: float, a: float, b_: float) -> tuple[float, float, float]:
    l_ = L + 0.3963377774 * a + 0.2158037573 * b_
    m_ = L - 0.1055613458 * a - 0.0638541728 * b_
    s_ = L - 0.0894841775 * a - 1.2914855480 * b_

    l = l_ * l_ * l_
    m = m_ * m_ * m_
    s = s_ * s_ * s_

    lr = +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s
    lg = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s
    lb = -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
    return lr, lg, lb


def in_srgb_gamut(lr: float, lg: float, lb: float) -> bool:
    eps = 1e-6
    return -eps <= lr <= 1.0 + eps and -eps <= lg <= 1.0 + eps and -eps <= lb <= 1.0 + eps


def oklch_to_srgb_gamut_mapped(L: float, C: float, H: float) -> tuple[int, int, int]:
    L = min(max(L, 0.0), 1.0)
    cos_h = math.cos(H)
    sin_h = math.sin(H)

    lr, lg, lb = oklab_to_linear_srgb(L, C * cos_h, C * sin_h)
    if not in_srgb_gamut(lr, lg, lb):
        lo, hi = 0.0, C
        for _ in range(18):
            mid = 0.5 * (lo + hi)
            tr, tg, tb = oklab_to_linear_srgb(L, mid * cos_h, mid * sin_h)
            if in_srgb_gamut(tr, tg, tb):
                lo = mid
            else:
                hi = mid
        lr, lg, lb = oklab_to_linear_srgb(L, lo * cos_h, lo * sin_h)

    r = max(0, min(255, int(round(linear_to_srgb(lr) * 255.0))))
    g = max(0, min(255, int(round(linear_to_srgb(lg) * 255.0))))
    b = max(0, min(255, int(round(linear_to_srgb(lb) * 255.0))))
    return r, g, b


def invert_srgb_oklch(r: int, g: int, b: int) -> tuple[int, int, int]:
    L, C, H = srgb_to_oklch(r, g, b)
    return oklch_to_srgb_gamut_mapped(1 - L, C, H)


def main() -> None:
    repo_root = Path(__file__).resolve().parents[2]
    out_path = repo_root / "docs" / "oklch-vectors.json"

    palette_pairs = []
    for color_id, light_rgb in sorted(container_palette.RM_PALETTE_LIGHT.items()):
        dark_rgb = container_palette.lookup_color(color_id, dark_mode=True)[:3]
        palette_pairs.append(
            {
                "pen_color_id": color_id,
                "light_rgb": list(light_rgb),
                "dark_rgb": list(dark_rgb),
            }
        )

    samples: list[tuple[str, tuple[int, int, int]]] = [
        ("pure_black", (0, 0, 0)),
        ("pure_white", (255, 255, 255)),
        ("gray_32", (32, 32, 32)),
        ("gray_64", (64, 64, 64)),
        ("gray_128", (128, 128, 128)),
        ("gray_192", (192, 192, 192)),
        ("gray_240", (240, 240, 240)),
        ("pure_red", (255, 0, 0)),
        ("pure_green", (0, 255, 0)),
        ("pure_blue", (0, 0, 255)),
        ("pure_cyan", (0, 255, 255)),
        ("pure_magenta", (255, 0, 255)),
        ("pure_yellow", (255, 255, 0)),
        ("dark_navy", (15, 23, 82)),
        ("dark_maroon", (127, 29, 29)),
        ("dark_forest", (20, 83, 45)),
        ("dark_purple", (76, 29, 149)),
        ("pastel_cream", (254, 249, 195)),
        ("pastel_sky", (219, 234, 254)),
        ("pastel_rose", (252, 231, 243)),
        ("warm_orange", (234, 88, 12)),
        ("teal_ink", (13, 148, 136)),
    ]

    for color_id, rgb in sorted(container_palette.RM_PALETTE_LIGHT.items()):
        samples.append((f"rm_palette_{color_id}", rgb))

    vectors = []
    for name, rgb in samples:
        dark = invert_srgb_oklch(*rgb)
        vectors.append(
            {
                "name": name,
                "input_rgb": list(rgb),
                "dark_rgb": list(dark),
            }
        )

    payload = {
        "version": 1,
        "note": "palette_pairs from rmcompanion.render.palette.lookup_color. vectors from the independent Python OKLCH implementation in docs/tools/generate_oklch_vectors.py.",
        "palette_pairs": palette_pairs,
        "vectors": vectors,
    }
    out_path.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote {len(vectors)} OKLCH vectors and {len(palette_pairs)} palette pairs to {out_path}")


if __name__ == "__main__":
    main()
