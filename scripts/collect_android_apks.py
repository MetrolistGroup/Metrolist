#!/usr/bin/env python3
"""Collect AGP's universal APK output under the name installed updaters recognize."""

import argparse
import json
import re
import shutil
import zipfile
from pathlib import Path

# Distribution variant: (Gradle variant AGP writes into output-metadata.json, APK name).
VARIANTS = {
    "debug": ("standardDebug", "metrolist-android-{version}-debug.apk"),
    "release": ("standardRelease", "Metrolist.apk"),
    # Name the release artifact after its product flavor.
    "foss": ("fossRelease", "Metrolist-foss.apk"),
}

# F-Droid rejects self-updating, tracking and proprietary code, so none of it may reach the FOSS APK.
FOSS_FORBIDDEN_CLASSES = (
    b"Landroid/content/pm/PackageInstaller$Session;",
    b"Lcom/google/android/gms/",
    b"Lcom/google/firebase/",
    b"Lio/sentry/",
    b"Lrikka/shizuku/",
    # The host in every Sentry DSN.
    b".sentry.io/",
)


def check_foss(apk: Path) -> None:
    with zipfile.ZipFile(apk) as archive:
        # The embedded git revision breaks a rebuild from a commit that only edits store texts.
        if "META-INF/version-control-info.textproto" in archive.namelist():
            raise ValueError("The FOSS APK embeds its git revision")
        for name in archive.namelist():
            if re.fullmatch(r"classes\d*\.dex", name):
                dex = archive.read(name)
                found = [item.decode() for item in FOSS_FORBIDDEN_CLASSES if item in dex]
                if found:
                    raise ValueError(f"The FOSS APK references {', '.join(found)} in {name}")


def collect(apk_dir: Path, destination: Path, version: str, variant: str) -> None:
    if variant not in VARIANTS or not re.fullmatch(r"\d+\.\d+\.\d+(?:-[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?(?:\+[0-9A-Za-z-]+(?:\.[0-9A-Za-z-]+)*)?", version):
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
    if variant == "foss":
        check_foss(source)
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
