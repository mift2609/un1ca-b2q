#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Verify both local APKs and all Git-safe donor chunks before integration."""
import hashlib
import json
from pathlib import Path

root = Path(__file__).resolve().parent
for app in json.loads((root / "donor.json").read_text())["apps"]:
    apk = root / "payload/system/system/priv-app" / app["app"] / (app["app"] + ".apk")
    chunks = sorted(apk.parent.glob(apk.name + ".[0-9][0-9]"))
    assert len(chunks) == app["chunks"], f"Missing chunks: {apk.name}"
    digest = hashlib.sha256()
    size = 0
    for index, chunk in enumerate(chunks):
        assert chunk.name.endswith(f".{index:02}"), f"Nonconsecutive chunk: {chunk}"
        data = chunk.read_bytes()
        assert len(data) <= 48 * 1024 * 1024
        digest.update(data)
        size += len(data)
    assert digest.hexdigest() == app["sha256"] and size == app["size"], f"Corrupt chunks: {apk.name}"
    if apk.exists():
        assert hashlib.sha256(apk.read_bytes()).hexdigest() == app["sha256"], f"Local APK mismatch: {apk}"
    print(f"Verified {apk.name}: {size} bytes, {len(chunks)} chunks")
