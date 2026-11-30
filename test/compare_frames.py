# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Luigi Catello
"""Compare frames dumped by DumpFrames.java with Pillow's composited GIF frames.

Usage: uv run --with pillow --with numpy python test/compare_frames.py <file.gif> <dump-dir>
Exits non-zero if any frame differs on a pixel that is opaque in Pillow's rendering.
"""

import sys
from pathlib import Path

import numpy as np
from PIL import Image, ImageSequence


def main() -> int:
    gif, dump = Path(sys.argv[1]), Path(sys.argv[2])
    worst = 0
    count = 0
    with Image.open(gif) as im:
        for i, frame in enumerate(ImageSequence.Iterator(im)):
            ours = np.asarray(Image.open(dump / f"frame_{i:04d}.png").convert("RGBA")).astype(int)
            ref = np.asarray(frame.convert("RGBA")).astype(int)
            if ours.shape != ref.shape:
                print(f"{gif.name}: frame {i} shape {ours.shape} != {ref.shape}")
                return 1
            opaque = ref[..., 3] == 255
            diff = np.abs(ours - ref)[opaque][:, :3]
            worst = max(worst, int(diff.max()) if diff.size else 0)
            count += 1
    expected = len(list(dump.glob("frame_*.png")))
    status = "OK" if worst == 0 and count == expected else "MISMATCH"
    print(f"{gif.name}: {count} frames vs {expected} dumped, max RGB diff on opaque pixels = {worst} -> {status}")
    return 0 if status == "OK" else 1


if __name__ == "__main__":
    sys.exit(main())
