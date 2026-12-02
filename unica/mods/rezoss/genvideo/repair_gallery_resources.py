#!/usr/bin/env python3
# SPDX-License-Identifier: GPL-3.0-or-later
"""Restore the donor's stripped Gallery attribute across Apktool versions."""
import re
import sys
from pathlib import Path
import xml.etree.ElementTree as ET

NAME = "state_expansion_button_floated"
RESOURCE_ID = "0x7f0405c3"


def repair(decoded):
    values = Path(decoded) / "res/values"
    pending = []
    for filename, tag, declaration in (
        ("attrs.xml", "attr", f'    <attr name="{NAME}" format="boolean" />'),
        ("public.xml", "public", f'    <public type="attr" name="{NAME}" id="{RESOURCE_ID}" />'),
    ):
        path = values / filename
        text = path.read_text()
        root = ET.fromstring(text)
        matches = [node for node in root.findall(tag) if node.get("name") == NAME
                   and (tag != "public" or node.get("type") == "attr")]
        if len(matches) > 1:
            raise ValueError(f"{path}: duplicate {NAME}; use a fresh decode")
        if tag == "public":
            collisions = [node for node in root.findall("public")
                          if node.get("id", "").lower() == RESOURCE_ID
                          and (node.get("name") != NAME or node.get("type") != "attr")]
            if collisions or (matches and matches[0].get("id", "").lower() != RESOURCE_ID):
                raise ValueError(f"{path}: conflicting resource ID for {NAME}")
        if not matches:
            if tag == "public" and root.tag != "resources":
                raise ValueError(f"{path}: expected resources root")
            if text.count("</resources>") != 1:
                raise ValueError(f"{path}: expected one resources closing tag")
            text = text.replace("</resources>", declaration + "\n</resources>")
        elif tag == "attr" and matches[0].get("format") != "boolean":
            # Apktool 3 reconstructs the missing ID with an untyped placeholder.
            if matches[0].get("format") is not None or len(matches[0]):
                raise ValueError(f"{path}: unexpected attribute definition for {NAME}")
            pattern = rf'<attr\b(?=[^>]*\bname="{NAME}")[^>]*/>'
            text, count = re.subn(pattern, declaration.strip(), text)
            if count != 1:
                raise ValueError(f"{path}: expected one placeholder for {NAME}")
        ET.fromstring(text)
        pending.append((path, text))
    # Validate both files before changing either; repeated calls leave them intact.
    for path, text in pending:
        if path.read_text() != text:
            path.write_text(text)
    print(f"Gallery resource verified: {NAME} = {RESOURCE_ID}")


if __name__ == "__main__":
    repair(sys.argv[1])
