#!/usr/bin/env python3
"""Collect AGP's universal APK output under the name installed updaters recognize."""

import argparse
import json
import re
import shutil
from pathlib import Path

# Distribution variant: (Gradle variant AGP writes into output-metadata.json, APK name).
VARIANTS = {
    "debug": ("standardDebug", "metrolist-android-{version}-debug.apk"),
    "release": ("standardRelease", "Metrolist.apk"),
    # The FOSS build keeps the asset name the IzzyOnDroid repository downloads.
    "foss": ("fossRelease", "Metrolist-izzy.apk"),
}


def collect(apk_dir: Path, destination: Path, version: str, variant: str) -> None:
    if variant not in VARIANTS or not re.fullmatch(r"\d+\.\d+\.\d+(?:-[A-Za-z0-9][A-Za-z0-9._-]*)?(?:\+[0-9A-Za-z.-]+)?", version):
        raise ValueError("Invalid Android variant or version")
    gradle_variant, apk_name = VARIANTS[variant]
    metadata = json.loads((apk_dir / "output-metadata.json").read_text())
    if metadata["variantName"] != gradle_variant:
        raise ValueError("APK variant does not match the requested build")
    elements = metadata["elements"]
    if len(elements) != 1 or elements[0]["filters"]:
        raise ValueError("Expected exactly one universal APK output")
    element = elements[0]
    if element["versionName"] != version:
        raise ValueError("APK version does not match the requested build")
    source = (apk_dir / element["outputFile"]).resolve()
    if source.parent != apk_dir.resolve() or source.suffix != ".apk" or not source.is_file():
        raise ValueError("Invalid or missing APK output")
    destination.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, destination / apk_name.format(version=version))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("apk_dir", type=Path)
    parser.add_argument("destination", type=Path)
    parser.add_argument("version")
    parser.add_argument("variant", choices=tuple(VARIANTS))
    args = parser.parse_args()
    collect(args.apk_dir, args.destination, args.version, args.variant)
