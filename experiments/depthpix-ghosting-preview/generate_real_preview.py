#!/usr/bin/env python3
# Copyright (c) 2026 Rezoss
# SPDX-License-Identifier: GPL-3.0-or-later
"""Build an offline, self-contained real-wallpaper parallax preview in out/."""
import base64
from pathlib import Path

root = Path(__file__).resolve().parents[2]
source = Path(__file__).with_name("real-wallpaper-preview.html")
archive = root / "out/archived/liveeffect-lab-20261125/depthpix"
inputs = {
    "PHOTO_DATA": archive / "source-photo.png",
    "MASK_DATA": archive / "source-mask.png",
    "PLATE_DATA": root / "experiments/liveeffect-lab/assets/experimental-live-effect/clean-background.png",
}
html = source.read_text()
for marker, path in inputs.items():
    if marker not in html:
        raise SystemExit(f"Template marker missing: {marker}")
    payload = "data:image/png;base64," + base64.b64encode(path.read_bytes()).decode("ascii")
    html = html.replace(marker, payload)
output = archive / "real-wallpaper-preview.html"
with output.open("xb") as stream:
    stream.write(html.encode("utf-8"))
print(output)
