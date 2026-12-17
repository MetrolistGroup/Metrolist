#!/usr/bin/env python3
"""Resolve and check the entitlements build_ios.sh signs into the IPA.

Sideloading tools such as SideStore read entitlements from the signed binaries and register an app group only when
the binary declares one, so the app and its widget need their real entitlements to share data.

  ios_entitlements.py resolve SETTINGS_JSON BUNDLE BUNDLE_ID OUTPUT
      Writes the entitlements of the target building BUNDLE with build settings substituted, or nothing when it has
      none.
      SETTINGS_JSON is `xcodebuild -showBuildSettings -json -alltargets` output.
  ios_entitlements.py check BUNDLE EXPECTED
      Fails unless the bundle's signature carries exactly the entitlements in EXPECTED.
"""

import json
import plistlib
import re
import subprocess
import sys
from pathlib import Path

VARIABLE = re.compile(r"\$(?:\(([^)]*)\)|\{([^}]*)\})")


def expand(value, settings: dict, source: str):
    if isinstance(value, str):
        def substitute(match: re.Match) -> str:
            name = match.group(1) or match.group(2)
            if name not in settings:
                raise SystemExit(f"{source}: build setting {name} is not defined")
            return settings[name]

        return VARIABLE.sub(substitute, value)
    if isinstance(value, list):
        return [expand(item, settings, source) for item in value]
    if isinstance(value, dict):
        return {key: expand(item, settings, source) for key, item in value.items()}
    return value


def entitlements_of(settings: dict):
    relative = settings.get("CODE_SIGN_ENTITLEMENTS", "")
    if not relative:
        return None
    source = Path(settings["SRCROOT"]) / relative
    return expand(plistlib.loads(source.read_bytes()), settings, str(source))


def resolve(settings_path: Path, bundle: Path, bundle_id: str, output: Path) -> None:
    entries = json.loads(settings_path.read_text())
    # -alltargets can list a target more than once, so matching entries only have to agree.
    resolved = [
        entitlements_of(entry["buildSettings"])
        for entry in entries
        if entry.get("buildSettings", {}).get("PRODUCT_BUNDLE_IDENTIFIER") == bundle_id
        and entry["buildSettings"].get("FULL_PRODUCT_NAME") == bundle.name
    ]
    if not resolved or any(item != resolved[0] for item in resolved):
        found = ", ".join(
            f"{entry.get('target')} ({entry.get('buildSettings', {}).get('FULL_PRODUCT_NAME')}, "
            f"{entry.get('buildSettings', {}).get('PRODUCT_BUNDLE_IDENTIFIER')})"
            for entry in entries
        )
        problem = "no target" if not resolved else "targets with different entitlements"
        raise SystemExit(f"Found {problem} building {bundle.name} as {bundle_id} among: {found}")
    if resolved[0] is not None:
        output.write_bytes(plistlib.dumps(resolved[0]))


def check(bundle: Path, expected_path: Path) -> None:
    result = subprocess.run(
        ["codesign", "-d", "--entitlements", "-", "--xml", str(bundle)],
        check=True,
        capture_output=True,
    )
    signed = plistlib.loads(result.stdout) if result.stdout.strip() else {}
    expected = plistlib.loads(expected_path.read_bytes())
    if signed != expected:
        raise SystemExit(f"{bundle} is signed with {signed}, expected {expected}")


def main() -> None:
    arguments = sys.argv[1:]
    if len(arguments) == 5 and arguments[0] == "resolve":
        resolve(Path(arguments[1]), Path(arguments[2]), arguments[3], Path(arguments[4]))
    elif len(arguments) == 3 and arguments[0] == "check":
        check(Path(arguments[1]), Path(arguments[2]))
    else:
        raise SystemExit(__doc__)


if __name__ == "__main__":
    main()
