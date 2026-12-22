#!/usr/bin/env bash
# Rebuilds the FOSS APK the way F-Droid does. Runs as root inside F-Droid's buildserver image:
#   docker run --rm -v "$PWD/scripts:/scripts:ro" -v "$PWD/fdroid:/out" \
#     registry.gitlab.com/fdroid/fdroidserver:buildserver-trixie \
#     bash /scripts/fdroid_rebuild.sh <repo-url> <commit> <version-name> <version-code>
# The commit must be reachable from the repository URL. The unsigned APK lands in /out.
set -euo pipefail

repo=$1 commit=$2 version_name=$3 version_code=$4
app=com.metrolist.music
vagrant_home=/home/vagrant
data=/builds/fdroid/fdroiddata
server=/opt/fdroidserver

export DEBIAN_FRONTEND=noninteractive
apt-get update -qq
apt-get dist-upgrade -y -qq >/dev/null
apt-get install -y -qq git sudo openjdk-21-jdk-headless >/dev/null
# The image sets these in a login profile that reads unset variables.
set +u
source /etc/profile.d/bsenv.sh
set -u
sdkmanager "platform-tools" "build-tools;31.0.0"
git clone -q --depth 1 https://gitlab.com/fdroid/fdroidserver.git "$server"
git -C "$vagrant_home/gradlew-fdroid" pull -q

mkdir -p "$data"/{metadata,logs,tmp,unsigned,build} "$vagrant_home"/{metadata,.android,.gradle}
ln -s "$data/tmp" "$vagrant_home/tmp"

# Keep the build block in step with metadata/com.metrolist.music.yml in fdroiddata.
cat > "$vagrant_home/metadata/$app.yml" <<RECIPE
Categories:
  - Multimedia
License: GPL-3.0-only
SourceCode: https://github.com/MetrolistGroup/Metrolist
AutoName: Metrolist
RepoType: git
Repo: $repo
Builds:
  - versionName: $version_name
    versionCode: $version_code
    commit: $commit
    timeout: 14400
    subdir: androidApp
    submodules: true
    sudo:
      - apt-get update
      - apt-get install -y --no-install-recommends openjdk-25-jdk-headless
      - update-alternatives --set java /usr/lib/jvm/java-25-openjdk-amd64/bin/java
    gradle:
      - foss
    rm:
      - shared/src/jvmSharedTest/resources/glyphmind/mandarin.bin
    prebuild: sdkmanager 'cmake;4.1.2'
    ndk: 30.0.16248370
RECIPE

# F-Droid starts every build on Java 21; the recipe switches to 25.
update-alternatives --set java /usr/lib/jvm/java-21-openjdk-amd64/bin/java
chown -R vagrant "$vagrant_home" /builds "$ANDROID_HOME"
cd "$vagrant_home"
build_path="$server:$(sudo --user vagrant -i printenv PATH)"
# fdroid removes sudo from the container once the recipe's sudo commands have run.
sudo --preserve-env --user vagrant env PATH="$build_path" PYTHONPATH="$server" PYTHONUNBUFFERED=true \
    HOME="$vagrant_home" GRADLE_USER_HOME="$vagrant_home/.gradle" \
    fdroid build --verbose --test --refresh-scanner --on-server --no-tarball "$app:$version_code"

PYTHONPATH="$server" "$server/fdroid" scanner --verbose --exit-code "$data/tmp/${app}_$version_code.apk"
cp "$data/tmp/${app}_$version_code.apk" /out/Metrolist-foss-unsigned.apk
