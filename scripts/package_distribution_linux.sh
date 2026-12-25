#!/usr/bin/env bash
set -euo pipefail
root=$(cd -- "$(dirname -- "$0")/.." && pwd)
cd "$root"
version="${RELEASE_VERSION:-2.0.0}"
runner_temp="${RUNNER_TEMP:-${TMPDIR:-/tmp}}"
mkdir -p distribution-results "$runner_temp/folderspan-linux"
exec > >(tee distribution-results/linux-packaging.log) 2>&1
work="$runner_temp/folderspan-linux"

# AppImageHub targets the open-source standard edition (no-pro) asset in packaging/releases.json.
readarray -t asset < <(python3 - "$version" <<'PY'
import json, sys
release = json.load(open('packaging/releases.json'))[sys.argv[1]]
entry = release['linux-x64']
print(entry['url'])
print(entry['sha256'])
PY
)
curl --fail --location --retry 3 "${asset[0]}" -o "$work/payload.tar.gz"
echo "${asset[1]}  $work/payload.tar.gz" | sha256sum --check
rm -rf "$work/FolderSpan.AppDir"
mkdir -p "$work/FolderSpan.AppDir"
tar -xzf "$work/payload.tar.gz" -C "$work/FolderSpan.AppDir"
chmod 755 \
  "$work/FolderSpan.AppDir/bin/FolderSpan" \
  "$work/FolderSpan.AppDir/lib/runtime/lib/jspawnhelper" \
  "$work/FolderSpan.AppDir/lib/runtime/lib/jexec"
test -x "$work/FolderSpan.AppDir/bin/FolderSpan"

# Verify bundled standard-edition license notices exist and match any pinned digests in releases.json.
for notice in LICENSE NOTICE LICENSING.md THIRD_PARTY_NOTICES.txt; do
  notice_path="$work/FolderSpan.AppDir/lib/app/resources/licenses/$notice"
  test -s "$notice_path"
  python3 - "$version" "$notice" "$notice_path" <<'PY'
import hashlib, json, sys
from pathlib import Path
release = json.load(open('packaging/releases.json'))[sys.argv[1]]
pinned = release.get('original-notice-sha256') or {}
expected = pinned.get(sys.argv[2])
if expected:
    actual = hashlib.sha256(Path(sys.argv[3]).read_bytes()).hexdigest()
    assert actual == expected, f'{sys.argv[2]}: {actual} != {expected}'
PY
done

xvfb-run -a python3 scripts/verify_distribution_linux.py linux-tar "$work/FolderSpan.AppDir/bin/FolderSpan"

install -m755 packaging/appimage/AppRun "$work/FolderSpan.AppDir/AppRun"
cp packaging/linux/folderspan.desktop "$work/FolderSpan.AppDir/"
cp "$work/FolderSpan.AppDir/lib/FolderSpan.png" "$work/FolderSpan.AppDir/folderspan.png"
mkdir -p "$work/FolderSpan.AppDir/usr/bin"
ln -sfn ../../bin/FolderSpan "$work/FolderSpan.AppDir/usr/bin/folderspan"
desktop-file-validate "$work/FolderSpan.AppDir/folderspan.desktop"

# Pin the same appimagetool and Type 2 runtime releases as scripts/ci/package-release-appimage.sh.
curl --fail --location --retry 3 \
  https://github.com/AppImage/appimagetool/releases/download/1.9.1/appimagetool-x86_64.AppImage \
  -o "$work/appimagetool"
curl --fail --location --retry 3 \
  https://github.com/AppImage/type2-runtime/releases/download/20251108/runtime-x86_64 \
  -o "$work/runtime"
(
  cd "$work"
  sha256sum --check <<'SUMS'
ed4ce84f0d9caff66f50bcca6ff6f35aae54ce8135408b3fa33abfc3cb384eb0  appimagetool
2fca8b443c92510f1483a883f60061ad09b46b978b2631c807cd873a47ec260d  runtime
SUMS
)
chmod +x "$work/appimagetool"
appimage="$root/distribution-results/FolderSpan-${version}-x86_64.AppImage"
ARCH=x86_64 VERSION="$version" "$work/appimagetool" --appimage-extract-and-run \
  --runtime-file "$work/runtime" "$work/FolderSpan.AppDir" "$appimage"
python3 - "$appimage" <<'PY'
from pathlib import Path
import sys
with Path(sys.argv[1]).open('rb') as stream:
    magic = stream.read(11)
assert magic.startswith(b'\x7fELF') and magic[8:11] == b'AI\x02', magic
PY
xvfb-run -a python3 scripts/verify_distribution_linux.py appimage "$appimage" --appimage-extract-and-run
sha256sum "$appimage" > distribution-results/AppImage.SHA256SUMS
