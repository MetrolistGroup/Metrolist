#!/usr/bin/env bash
set -euo pipefail

root_dir="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$root_dir"

if [[ "$(uname -s)" != "Linux" ]]; then
    echo "RPM packaging must run on a Fedora-compatible Linux host" >&2
    exit 1
fi

os_release=/etc/os-release
if [[ ! -r "$os_release" ]]; then
    echo "Cannot identify the Linux distribution: $os_release is unavailable" >&2
    exit 1
fi
os_id="$(sed -n 's/^ID=//p' "$os_release" | tr -d '"')"
os_like="$(sed -n 's/^ID_LIKE=//p' "$os_release" | tr -d '"')"
if [[ " $os_id $os_like " != *fedora* && " $os_id $os_like " != *rhel* ]]; then
    echo "RPM packaging must run on Fedora or a Fedora/RHEL-derived distribution (found: ${os_id:-unknown})" >&2
    exit 1
fi

case "$(uname -m)" in
    x86_64|amd64) architecture=x64 ;;
    aarch64|arm64) architecture=arm64 ;;
    *)
        echo "Unsupported Linux architecture: $(uname -m)" >&2
        exit 1
        ;;
esac

if ! command -v rpmbuild >/dev/null 2>&1; then
    echo "rpmbuild is required; install it with: sudo dnf install rpm-build" >&2
    exit 1
fi
if ! command -v rpm >/dev/null 2>&1; then
    echo "rpm is required to verify the generated package" >&2
    exit 1
fi
if ! command -v rpm2cpio >/dev/null 2>&1 || ! command -v cpio >/dev/null 2>&1; then
    echo "rpm2cpio and cpio are required to verify the packaged application icon" >&2
    exit 1
fi

icon_file="$root_dir/assets/app-icons/gradient/dark/full.png"
if [[ ! -f "$icon_file" ]]; then
    echo "Missing Linux RPM application icon: $icon_file" >&2
    echo "Add the Gradient Dark PNG as assets/app-icons/gradient/dark/full.png" >&2
    exit 1
fi

gradle="${GRADLE:-$root_dir/gradlew}"
"$gradle" :desktopApp:packageReleaseRpm \
    -Pmetrolist.debug=false \
    --no-daemon \
    --no-configuration-cache \
    "$@"

rpm_dir="$root_dir/desktopApp/build/compose/binaries/main-release"
version="$(sed -n 's/^appVersion=//p' "$root_dir/gradle.properties" | head -n 1)"
for argument in "$@"; do
    case "$argument" in
        -PappVersion=*) version="${argument#*=}" ;;
    esac
done
if [[ ! "$version" =~ ^([0-9]+\.[0-9]+\.[0-9]+) ]]; then
    echo "Could not read a valid appVersion from Gradle properties or arguments" >&2
    exit 1
fi
rpm_version="${BASH_REMATCH[1]}"

matching_rpms=()
while IFS= read -r -d '' candidate; do
    package_version="$(rpm -qp --qf '%{VERSION}' "$candidate")"
    package_arch="$(rpm -qp --qf '%{ARCH}' "$candidate")"
    case "$architecture:$package_arch" in
        x64:x86_64|arm64:aarch64)
            if [[ "$package_version" == "$rpm_version" ]]; then
                matching_rpms+=("$candidate")
            fi
            ;;
    esac
done < <(find "$rpm_dir" -type f -name '*.rpm' -print0 2>/dev/null)

if [[ "${#matching_rpms[@]}" -ne 1 ]]; then
    echo "Expected one RPM for version $rpm_version and architecture $architecture under $rpm_dir, found ${#matching_rpms[@]}" >&2
    exit 1
fi

package_files="$(rpm -qpl "${matching_rpms[0]}")"
if ! grep -Eq '/[^/]+\.desktop$' <<< "$package_files"; then
    echo "RPM is missing its desktop application entry" >&2
    exit 1
fi
if ! grep -Fxq '/opt/metrolist/lib/Metrolist.png' <<< "$package_files"; then
    echo "RPM is missing the application icon at /opt/metrolist/lib/Metrolist.png" >&2
    exit 1
fi
if ! rpm2cpio "${matching_rpms[0]}" |
    cpio -i --to-stdout ./opt/metrolist/lib/Metrolist.png |
    cmp - "$icon_file"; then
    echo "RPM application icon does not match $icon_file" >&2
    exit 1
fi

output="$root_dir/dist/metrolist-desktop-linux-${architecture}-${version}.rpm"
mkdir -p "$(dirname "$output")"
cp -- "${matching_rpms[0]}" "$output"

echo "Created $output"
