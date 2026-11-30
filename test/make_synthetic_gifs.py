# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Luigi Catello
"""Write small GIFs that exercise every disposal method, sub-rectangle frames and transparency.

Usage: uv run --with pillow python test/make_synthetic_gifs.py <out-dir>
"""

import sys
from pathlib import Path

from PIL import Image, ImageDraw


def frames(n: int, transparent_bg: bool) -> list[Image.Image]:
    out = []
    for i in range(n):
        bg = (0, 0, 0, 0) if transparent_bg else (30, 30, 60, 255)
        im = Image.new("RGBA", (64, 48), bg)
        d = ImageDraw.Draw(im)
        d.rectangle([4 + 6 * i, 6 + 3 * i, 18 + 6 * i, 20 + 3 * i], fill=(220, 40 + 20 * i, 40, 255))
        d.ellipse([40 - 3 * i, 30, 52 - 3 * i, 42], fill=(40, 200, 90, 255))
        out.append(im)
    return out


def main() -> None:
    out = Path(sys.argv[1])
    out.mkdir(parents=True, exist_ok=True)
    for disposal in (0, 1, 2, 3):
        for transparent in (False, True):
            fs = frames(7, transparent)
            name = out / f"disposal{disposal}_{'transparent' if transparent else 'opaque'}.gif"
            # optimize=True lets Pillow crop frames to the changed sub-rectangle (non-zero offsets).
            fs[0].save(name, save_all=True, append_images=fs[1:], duration=[40, 0, 10, 70, 120, 20, 50],
                       loop=0, disposal=disposal, optimize=True)
            print(name)


if __name__ == "__main__":
    main()
