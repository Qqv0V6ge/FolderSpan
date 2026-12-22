#!/usr/bin/env bash
# Run on Linux with the release toolchain. Set ORG_GRADLE_PROJECT_includeProMain for Pro.
set -euo pipefail
cd "$(dirname "$0")/../.."

# The shared Wasm target compiles the browser clipboard interop. Run all Linux
# formats in one graph so Gradle checks AppImage producers against Deb and Rpm.
./gradlew --no-daemon "$@" \
    :app:shared:compileKotlinWasmJs \
    :app:desktopApp:packageReleaseDistributionForCurrentOS \
    :app:desktopApp:packageReleaseTarGz

root=app/desktopApp/build/compose/binaries/main-release
for pattern in 'deb/*.deb' 'rpm/*.rpm' 'targz/*.tar.gz'; do
    compgen -G "$root/$pattern" >/dev/null || {
        echo "Missing Linux package $root/$pattern" >&2
        exit 1
    }
done
