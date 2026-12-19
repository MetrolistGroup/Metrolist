#!/usr/bin/env python3
"""Undo the Android-only escapes Crowdin's Android XML export adds to Compose locale catalogs."""
import re
import sys
from pathlib import Path

RESOURCES = Path(__file__).resolve().parents[1] / "shared/src/commonMain/composeResources"

# Compose renders \' and \" literally, and a leading \@ or \? as well.
QUOTE = re.compile(r"(?<!\\)\\(['\"])")
LEADING = re.compile(r"(<(?:string|item)\b[^>]*>)\\([@?])")


def normalize(text):
    return LEADING.sub(r"\1\2", QUOTE.sub(r"\1", text))


def main():
    changed = []
    for path in sorted(RESOURCES.glob("values-*/strings.xml")):
        original = path.read_text(encoding="utf-8")
        updated = normalize(original)
        if updated != original:
            path.write_text(updated, encoding="utf-8")
            changed.append(path.relative_to(RESOURCES.parents[3]))
    for path in changed:
        print(f"normalized {path}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
