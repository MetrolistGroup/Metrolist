#!/usr/bin/env bash
# Runs F-Droid's publishing check inside its buildserver image: copy the signature from a signed APK
# onto an unsigned rebuild and verify the result. Usage: verify_fdroid_signature.sh <signed> <unsigned>
set -euo pipefail

signed=$(realpath "$1") unsigned=$(realpath "$2")
set +u
source /etc/profile.d/bsenv.sh
set -u
git clone -q --depth 1 https://gitlab.com/fdroid/fdroidserver.git /opt/fdroidserver
work=$(mktemp -d)
cd "$work"
PYTHONPATH=/opt/fdroidserver python3 - "$signed" "$unsigned" "$work" <<'PYTHON'
import sys
from types import SimpleNamespace

from fdroidserver import common

common.options = SimpleNamespace(verbose=False)
common.get_config()
# verify_apks returns None on success and a description of the mismatch otherwise.
error = common.verify_apks(*sys.argv[1:])
if error:
    sys.exit(f"F-Droid cannot publish this signature: {error}")
print("F-Droid can publish this signature")
PYTHON
