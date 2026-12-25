#!/usr/bin/env bash
set -euo pipefail

# Emit only the ELF on stdout. The host verifies its digest before repacking the JAR.
exec 3>&1 1>&2
snapshot="https://snapshot.ubuntu.com/ubuntu/$1"
for suite in jammy jammy-updates jammy-security; do
    printf 'deb %s %s main universe\n' "$snapshot" "$suite"
done > /etc/apt/sources.list
apt_options=(-o Acquire::https::CAInfo=/host-ca.pem -o Acquire::Check-Valid-Until=false)
apt-get "${apt_options[@]}" update
DEBIAN_FRONTEND=noninteractive apt-get "${apt_options[@]}" install --no-install-recommends -y \
    gcc libc6-dev binutils pkg-config openjdk-17-jdk-headless libgstreamer1.0-dev \
    libgstreamer-plugins-base1.0-dev libegl-dev
export JAVA_HOME=/usr/lib/jvm/java-17-openjdk-amd64 NATIVE_LIBS_OUTPUT_DIR=/tmp/out LC_ALL=C
bash /src/media-engine/src/main/native/linux/build.sh
cat /tmp/out/linux-x64/libnucleus_mediaplayer.so >&3
