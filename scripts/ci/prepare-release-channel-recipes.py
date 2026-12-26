"""Generate release channel recipes from built artifacts.

Channel edition policy:
- Open-source / FOSS platforms (F-Droid, IzzyOnDroid, Nixpkgs, AppImageHub): standard edition (no-pro, Apache-2.0 own code).
- General / commercial platforms (WinGet, Scoop, Chocolatey, Homebrew Cask, AUR, Snap Store): Pro edition (pro, LICENSING.md).
"""

import hashlib
import json
from pathlib import Path
import re
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory


ROOT = Path(__file__).resolve().parents[2]
PACKAGING = ROOT / "packaging"
REPO = "https://github.com/Qqv0V6ge/FolderSpan"
RAW_REPO = "https://raw.githubusercontent.com/Qqv0V6ge/FolderSpan"
SUPPORTED_EDITIONS = ("pro", "no-pro")


def digest(path: Path) -> str:
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def desktop_asset_url(version: str, platform: str, path: Path, edition: str) -> str:
    return f"{REPO}/releases/download/v{version}/desktop-{platform}-{edition}-{path.name}"


def android_asset_url(version: str, path: Path, edition: str) -> str:
    return f"{REPO}/releases/download/v{version}/android-{edition}-{path.name}"


def one_asset(artifacts: Path, artifact_dir: str, pattern: str) -> Path:
    matches = list((artifacts / artifact_dir).rglob(pattern))
    if len(matches) != 1:
        raise FileNotFoundError(f"Expected exactly 1 asset matching {artifact_dir}/{pattern}, found {len(matches)}")
    return matches[0]


def optional_asset(artifacts: Path, artifact_dir: str, pattern: str) -> Path | None:
    target = artifacts / artifact_dir
    if not target.is_dir():
        return None
    matches = list(target.rglob(pattern))
    if not matches:
        return None
    if len(matches) != 1:
        raise FileNotFoundError(f"Expected at most 1 asset matching {artifact_dir}/{pattern}, found {len(matches)}")
    return matches[0]


def read_msi_properties(msi: Path) -> dict[str, str]:
    properties = subprocess.check_output(["msiinfo", "export", str(msi), "Property"], text=True)
    result = dict(line.split("\t", 1) for line in properties.splitlines() if "\t" in line)
    install_version = result.get("ProductVersion", "")
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", install_version):
        raise ValueError(f"MSI ProductVersion must be a numeric install version, got {install_version!r}")
    return result


def chocolatey(edition: str, version: str, msi: Path, destination: Path) -> None:
    if edition not in SUPPORTED_EDITIONS:
        raise ValueError(f"Invalid Chocolatey edition: {edition}")
    checksum = digest(msi).upper()
    url = desktop_asset_url(version, "windows-x64", msi, edition)
    package_id = "folderspan" if edition == "pro" else "folderspan-standard"
    title = "FolderSpan (Pro)" if edition == "pro" else "FolderSpan (Standard Edition)"
    license_file = "LICENSING.md" if edition == "pro" else "LICENSE"
    description = (
        "FolderSpan Pro is a cross-platform file manager, remote storage client, download manager, "
        "and plugin workspace. This package installs the Pro build, which is not fully open source: "
        "while the open-source core (standard edition, no-pro) is Apache-2.0, the Pro build includes "
        "proprietary Pro/plugin modules and third-party components governed by LICENSING.md. "
        "Local file management works offline without signing in. A free account supports up to "
        "3 signed-in devices and 50 MiB of plugin cloud storage (plugin data only); optional paid "
        "Basic Membership plans (https://folderspan.com/en/pricing/) raise limits to 5 devices and "
        "512 MiB of plugin cloud storage, and individual paid plugins in the marketplace may require "
        "separate purchase. This Chocolatey package installs the Windows x64 Pro MSI."
        if edition == "pro"
        else "FolderSpan standard edition is an open-source cross-platform file manager and file sharing tool. "
        "Own code is licensed under Apache-2.0; third-party components retain their respective terms. "
        "This Chocolatey package installs the Windows x64 standard-edition MSI."
    )
    icon_url = (
        "https://cdn.jsdelivr.net/gh/Qqv0V6ge/FolderSpan@60d0342ac6e993e562c042f4ca6e544e55971a7c/"
        "fastlane/metadata/android/en-US/images/icon.png"
    )
    tags = (
        "folderspan file-manager file-transfer lan remote-storage sync download-manager ftp sftp smb webdav s3 freemium"
        if edition == "pro"
        else "folderspan file-manager file-transfer lan remote-storage sync download-manager ftp sftp smb webdav s3"
    )

    tools_dir = destination / "tools"
    tools_dir.mkdir(parents=True, exist_ok=True)
    (destination / "folderspan.nuspec").write_text(
        f"""<?xml version="1.0" encoding="utf-8"?>
<package xmlns="http://schemas.microsoft.com/packaging/2015/06/nuspec.xsd">
  <metadata>
    <id>{package_id}</id>
    <version>{version}</version>
    <title>{title}</title>
    <authors>FolderSpan</authors>
    <owners>FolderSpan</owners>
    <projectUrl>https://folderspan.com</projectUrl>
    <iconUrl>{icon_url}</iconUrl>
    <licenseUrl>{REPO}/blob/v{version}/{license_file}</licenseUrl>
    <projectSourceUrl>{REPO}</projectSourceUrl>
    <packageSourceUrl>{REPO}/tree/v{version}/packaging/chocolatey</packageSourceUrl>
    <docsUrl>https://folderspan.com/docs/client/next/intro/</docsUrl>
    <bugTrackerUrl>{REPO}/issues</bugTrackerUrl>
    <summary>Cross-platform file manager, remote storage client, download manager, and file sharing tool.</summary>
    <description><![CDATA[{description}]]></description>
    <releaseNotes>{REPO}/releases/tag/v{version}</releaseNotes>
    <tags>{tags}</tags>
  </metadata>
  <files>
    <file src="tools\\chocolateyInstall.ps1" target="tools" />
    <file src="tools\\VERIFICATION.txt" target="tools" />
  </files>
</package>
""",
        encoding="utf-8",
    )
    (tools_dir / "chocolateyInstall.ps1").write_text(
        f"""$ErrorActionPreference = 'Stop'

if ((Get-OSArchitectureWidth) -ne 64) {{
  throw 'This FolderSpan package provides only the Windows x64 MSI.'
}}

$packageArgs = @{{
  packageName    = $env:ChocolateyPackageName
  fileType       = 'msi'
  url64bit       = '{url}'
  checksum64     = '{checksum}'
  checksumType64 = 'sha256'
  silentArgs     = '/qn /norestart'
  validExitCodes = @(0, 3010, 1641)
}}

Install-ChocolateyPackage @packageArgs
""",
        encoding="utf-8",
    )
    (tools_dir / "VERIFICATION.txt").write_text(
        f"{title} {version}\n"
        f"Installer: {url}\n"
        f"SHA-256: {checksum}\n",
        encoding="utf-8",
    )


def prepare_snap_project(version: str, edition: str, app_dir: Path, destination: Path) -> None:
    if edition not in SUPPORTED_EDITIONS:
        raise ValueError(f"Invalid Snap edition: {edition}")
    local_app = destination / "local" / "application"
    local_app.parent.mkdir(parents=True, exist_ok=True)
    if local_app.exists():
        shutil.rmtree(local_app)
    shutil.copytree(app_dir, local_app)

    desktop_text = (PACKAGING / "linux" / "folderspan.desktop").read_text(encoding="utf-8")
    if edition == "no-pro":
        desktop_text = desktop_text.replace("Name=FolderSpan\n", "Name=FolderSpan Standard\n", 1)
    (destination / "local" / "folderspan.desktop").write_text(desktop_text, encoding="utf-8")

    snap_name = "folderspan" if edition == "pro" else "folderspan-standard"
    snap_license = "Proprietary" if edition == "pro" else "Apache-2.0"
    description = (
        "  FolderSpan Pro brings local folders, authorized devices, network storage,\n"
        "  URL download management, folder sync tasks, and plugins into one workspace.\n"
        "  Local file management works without signing in. Pro modules and bundled\n"
        "  components retain their respective license terms (see LICENSING.md and\n"
        "  lib/runtime/legal).\n"
        if edition == "pro"
        else "  FolderSpan standard edition is an open-source file manager and sharing tool.\n"
        "  Its own source code is Apache-2.0; bundled components retain their\n"
        "  respective licenses in lib/app/resources/licenses and lib/runtime/legal.\n"
    )
    (destination / "snapcraft.yaml").write_text(
        f"""name: {snap_name}
version: '{version}'
base: core24
grade: devel
confinement: strict
summary: Cross-platform file manager, remote storage client, and file sharing tool
description: |
{description}  This strict Snap has limited filesystem access. Hidden home directories,
  removable media, and other users' files are not universally accessible.
license: {snap_license}
website: https://folderspan.com
issues: {REPO}/issues
source-code: {REPO}
platforms:
  amd64:
    build-on: [amd64]
    build-for: [amd64]
apps:
  {snap_name}:
    command: bin/FolderSpan
    extensions: [gnome]
    desktop: share/applications/folderspan.desktop
    plugs: [home, removable-media, network, network-bind]
parts:
  application:
    plugin: dump
    source: local/application
    stage-packages:
      - libasound2t64
      - libxcomposite1
      - libxdamage1
      - libxfixes3
      - libxrandr2
      - libxtst6
      - libgbm1
      - libdrm2
      - libsystemd0
    override-build: |
      craftctl default
      chmod 755 "$CRAFT_PART_INSTALL/bin/FolderSpan" "$CRAFT_PART_INSTALL/lib/runtime/lib/jspawnhelper" "$CRAFT_PART_INSTALL/lib/runtime/lib/jexec"
      test -x "$CRAFT_PART_INSTALL/bin/FolderSpan"
      mkdir -p "$CRAFT_PART_INSTALL/share/applications" "$CRAFT_PART_INSTALL/share/pixmaps"
      cp "$CRAFT_PROJECT_DIR/local/folderspan.desktop" "$CRAFT_PART_INSTALL/share/applications/"
      sed -i 's|Exec=folderspan %U|Exec=FolderSpan %U|' "$CRAFT_PART_INSTALL/share/applications/folderspan.desktop"
      cp "$CRAFT_PART_INSTALL/lib/FolderSpan.png" "$CRAFT_PART_INSTALL/share/pixmaps/folderspan.png"
""",
        encoding="utf-8",
    )


def render_winget(
    version: str,
    install_version: str,
    msi_url: str,
    msi_sha256: str,
    product_code: str,
    upgrade_code: str,
    arm64_url: str | None,
    arm64_sha256: str | None,
    destination: Path,
) -> None:
    destination.mkdir(parents=True, exist_ok=True)
    (destination / "FolderSpan.FolderSpan.yaml").write_text(
        f"""# yaml-language-server: $schema=https://aka.ms/winget-manifest.version.1.10.0.schema.json
PackageIdentifier: FolderSpan.FolderSpan
PackageVersion: {install_version}
DefaultLocale: en-US
ManifestType: version
ManifestVersion: 1.10.0
""",
        encoding="utf-8",
    )

    arm64_block = ""
    if arm64_url and arm64_sha256:
        arm64_block = f"""  - Architecture: arm64
    InstallerType: zip
    NestedInstallerType: portable
    NestedInstallerFiles:
      - RelativeFilePath: FolderSpan\\FolderSpan.exe
        PortableCommandAlias: folderspan
    InstallerUrl: {arm64_url}
    InstallerSha256: {arm64_sha256}
"""

    (destination / "FolderSpan.FolderSpan.installer.yaml").write_text(
        f"""# yaml-language-server: $schema=https://aka.ms/winget-manifest.installer.1.10.0.schema.json
PackageIdentifier: FolderSpan.FolderSpan
PackageVersion: {install_version}
InstallerLocale: en-US
Installers:
  - Architecture: x64
    InstallerType: msi
    Scope: machine
    InstallerUrl: {msi_url}
    InstallerSha256: {msi_sha256}
    ProductCode: '{product_code}'
    InstallerSwitches:
      Silent: /qn /norestart
      SilentWithProgress: /qb /norestart
    AppsAndFeaturesEntries:
      - DisplayName: FolderSpan
        Publisher: FolderSpan
        DisplayVersion: {install_version}
        ProductCode: '{product_code}'
        UpgradeCode: '{upgrade_code}'
{arm64_block}ManifestType: installer
ManifestVersion: 1.10.0
""",
        encoding="utf-8",
    )

    for locale_file in ("FolderSpan.FolderSpan.locale.en-US.yaml", "FolderSpan.FolderSpan.locale.zh-CN.yaml"):
        text = (PACKAGING / "winget" / locale_file).read_text(encoding="utf-8")
        text = re.sub(r"(?m)^(PackageVersion:)[ ]*.*$", rf"\g<1> {install_version}", text)
        text = re.sub(r"/blob/v[0-9]+\.[0-9]+\.[0-9]+/LICENSING\.md", f"/blob/v{version}/LICENSING.md", text)
        text = re.sub(r"/releases/tag/v[0-9]+\.[0-9]+\.[0-9]+", f"/releases/tag/v{version}", text)
        text = re.sub(r"FolderSpan [0-9]+\.[0-9]+\.[0-9]+ \((?:Windows install version|Windows 安装版本) [0-9]+\.[0-9]+\.[0-9]+\)",
                      lambda m: f"FolderSpan {version} ({'Windows 安装版本' if '安装' in m.group(0) else 'Windows install version'} {install_version})",
                      text)
        (destination / locale_file).write_text(text, encoding="utf-8")


def render_scoop(version: str, arm64_url: str, arm64_sha256: str, destination: Path) -> None:
    bucket_dir = destination / "bucket"
    bucket_dir.mkdir(parents=True, exist_ok=True)
    manifest = json.loads((PACKAGING / "scoop" / "bucket" / "folderspan.json").read_text(encoding="utf-8"))
    manifest["version"] = version
    manifest["license"] = {
        "identifier": "Proprietary",
        "url": f"{REPO}/blob/v{version}/LICENSING.md",
    }
    manifest["architecture"] = {
        "arm64": {
            "url": arm64_url,
            "hash": arm64_sha256,
        }
    }
    manifest["autoupdate"] = {
        "architecture": {
            "arm64": {
                "url": f"{REPO}/releases/download/v$version/desktop-windows-arm64-pro-FolderSpan-$version-windows-arm64.zip"
            }
        }
    }
    (bucket_dir / "folderspan.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")


def render_homebrew(version: str, arm64_sha256: str, x64_sha256: str, destination: Path) -> None:
    casks_dir = destination / "Casks"
    casks_dir.mkdir(parents=True, exist_ok=True)
    (casks_dir / "folderspan.rb").write_text(
        f"""cask "folderspan" do
  arch arm: "arm64", intel: "x64"

  version "{version}"
  sha256 arm:   "{arm64_sha256}",
         intel: "{x64_sha256}"

  url "{REPO}/releases/download/v#{{version}}/desktop-macos-#{{arch}}-pro-FolderSpan-#{{version}}.pkg"
  name "FolderSpan"
  desc "Cross-platform file manager, remote storage client, and file sharing tool"
  homepage "https://folderspan.com/"

  livecheck do
    url :url
    strategy :github_latest
  end

  depends_on macos: :monterey

  pkg "desktop-macos-#{{arch}}-pro-FolderSpan-#{{version}}.pkg"

  uninstall pkgutil: "com.folderspan"

  zap trash: [
    "~/Library/Application Support/FolderSpan",
    "~/Library/Saved Application State/com.folderspan.savedState",
  ]
end
""",
        encoding="utf-8",
    )


def render_aur(
    version: str,
    x64_url: str,
    x64_sha256: str,
    arm64_url: str | None,
    arm64_sha256: str | None,
    licensing_sha256: str,
    destination: Path,
) -> None:
    destination.mkdir(parents=True, exist_ok=True)
    desktop_src = PACKAGING / "linux" / "folderspan.desktop"
    desktop_sha256 = digest(desktop_src)
    shutil.copyfile(desktop_src, destination / "folderspan.desktop")

    arches = ["x86_64"] + (["aarch64"] if arm64_url and arm64_sha256 else [])
    arch_str = " ".join(f"'{item}'" for item in arches)
    arm64_source_line = (
        f'source_aarch64=("folderspan-pro-$pkgver-aarch64.tar.gz::{arm64_url.replace(version, "$pkgver")}")\n'
        if arm64_url and arm64_sha256
        else ""
    )
    arm64_sum_line = f"sha256sums_aarch64=('{arm64_sha256}')\n" if arm64_url and arm64_sha256 else ""

    (destination / "PKGBUILD").write_text(
        f"""# Maintainer: FolderSpan <572169725@qq.com>
pkgname=folderspan-bin
pkgver={version}
pkgrel=1
pkgdesc='Cross-platform file manager, remote storage client, download manager, and plugin workspace (Pro edition)'
arch=({arch_str})
url='https://folderspan.com/'
# Pro edition includes proprietary modules alongside open-source components and bundled JRE.
license=('LicenseRef-proprietary' 'GPL-2.0-only WITH Classpath-exception-2.0')
depends=('glibc' 'gcc-libs' 'alsa-lib' 'fontconfig' 'freetype2' 'ttf-dejavu' 'libglvnd'
         'libx11' 'libxext' 'libxi' 'libxrender' 'libxtst' 'libxcomposite'
         'libxdamage' 'libxfixes' 'libxrandr' 'glib2' 'dbus' 'systemd-libs'
         'libdrm' 'mesa' 'gtk3')
optdepends=('gstreamer: in-app plugin video preview'
            'gst-plugins-base: in-app plugin video preview'
            'gst-plugins-good: MP4/HTTP demuxing for plugin video preview'
            'gst-libav: H.264/AAC decoding for plugin video preview')
provides=('folderspan')
conflicts=('folderspan')
options=('!strip' '!debug')
source=('folderspan.desktop'
        "LICENSING-$pkgver.md::{RAW_REPO}/v$pkgver/LICENSING.md")
source_x86_64=("folderspan-pro-$pkgver-x86_64.tar.gz::{x64_url.replace(version, '$pkgver')}")
{arm64_source_line}sha256sums=('{desktop_sha256}'
            '{licensing_sha256}')
sha256sums_x86_64=('{x64_sha256}')
{arm64_sum_line}
prepare() {{
  chmod 755 "$srcdir/bin/FolderSpan" "$srcdir/lib/runtime/lib/jspawnhelper" "$srcdir/lib/runtime/lib/jexec"
}}

package() {{
  test -x "$srcdir/bin/FolderSpan"
  test -d "$srcdir/lib/runtime/legal"
  install -dm755 "$pkgdir/opt/folderspan" "$pkgdir/usr/bin"
  cp -a "$srcdir/bin" "$srcdir/lib" "$pkgdir/opt/folderspan/"
  ln -s /opt/folderspan/bin/FolderSpan "$pkgdir/usr/bin/folderspan"
  install -Dm644 "$srcdir/folderspan.desktop" "$pkgdir/usr/share/applications/folderspan.desktop"
  install -Dm644 "$srcdir/lib/FolderSpan.png" "$pkgdir/usr/share/pixmaps/folderspan.png"
  install -dm755 "$pkgdir/usr/share/licenses/$pkgname"
  install -m644 "$srcdir/LICENSING-$pkgver.md" "$pkgdir/usr/share/licenses/$pkgname/LICENSING.md"
  ln -s /opt/folderspan/lib/runtime/legal "$pkgdir/usr/share/licenses/$pkgname/runtime-legal"
}}
""",
        encoding="utf-8",
    )

    arch_srcinfo = "\n".join(f"\tarch = {item}" for item in arches)
    arm64_srcinfo = (
        f"\tsource_aarch64 = folderspan-pro-{version}-aarch64.tar.gz::{arm64_url}\n"
        f"\tsha256sums_aarch64 = {arm64_sha256}\n"
        if arm64_url and arm64_sha256
        else ""
    )
    (destination / ".SRCINFO").write_text(
        f"""pkgbase = folderspan-bin
\tpkgdesc = Cross-platform file manager, remote storage client, download manager, and plugin workspace (Pro edition)
\tpkgver = {version}
\tpkgrel = 1
\turl = https://folderspan.com/
{arch_srcinfo}
\tlicense = LicenseRef-proprietary
\tlicense = GPL-2.0-only WITH Classpath-exception-2.0
\tdepends = glibc
\tdepends = gcc-libs
\tdepends = alsa-lib
\tdepends = fontconfig
\tdepends = freetype2
\tdepends = ttf-dejavu
\tdepends = libglvnd
\tdepends = libx11
\tdepends = libxext
\tdepends = libxi
\tdepends = libxrender
\tdepends = libxtst
\tdepends = libxcomposite
\tdepends = libxdamage
\tdepends = libxfixes
\tdepends = libxrandr
\tdepends = glib2
\tdepends = dbus
\tdepends = systemd-libs
\tdepends = libdrm
\tdepends = mesa
\tdepends = gtk3
\toptdepends = gstreamer: in-app plugin video preview
\toptdepends = gst-plugins-base: in-app plugin video preview
\toptdepends = gst-plugins-good: MP4/HTTP demuxing for plugin video preview
\toptdepends = gst-libav: H.264/AAC decoding for plugin video preview
\tprovides = folderspan
\tconflicts = folderspan
\toptions = !strip
\toptions = !debug
\tsource = folderspan.desktop
\tsource = LICENSING-{version}.md::{RAW_REPO}/v{version}/LICENSING.md
\tsha256sums = {desktop_sha256}
\tsha256sums = {licensing_sha256}
\tsource_x86_64 = folderspan-pro-{version}-x86_64.tar.gz::{x64_url}
\tsha256sums_x86_64 = {x64_sha256}
{arm64_srcinfo}
pkgname = folderspan-bin
""",
        encoding="utf-8",
    )


def render_nix(
    version: str,
    x64_url: str,
    x64_sha256: str,
    arm64_url: str | None,
    arm64_sha256: str | None,
    destination: Path,
) -> None:
    destination.mkdir(parents=True, exist_ok=True)
    arm64_source_block = (
        f"""    aarch64-linux = fetchurl {{
      url = "{arm64_url}";
      sha256 = "{arm64_sha256}";
    }};
"""
        if arm64_url and arm64_sha256
        else ""
    )
    platforms = '"x86_64-linux" "aarch64-linux"' if arm64_url and arm64_sha256 else '"x86_64-linux"'
    (destination / "package.nix").write_text(
        f"""{{
  lib,
  stdenv,
  fetchurl,
  autoPatchelfHook,
  makeWrapper,
  makeDesktopItem,
  makeFontsConf,
  dejavu_fonts,
  alsa-lib,
  fontconfig,
  freetype,
  libGL,
  xorg,
  glib,
  dbus,
  systemd,
  libdrm,
  libgbm,
  gtk3,
  zlib,
}}:
let
  version = "{version}";
  sources = {{
    x86_64-linux = fetchurl {{
      url = "{x64_url}";
      sha256 = "{x64_sha256}";
    }};
{arm64_source_block}  }};
  desktopItem = makeDesktopItem {{
    name = "folderspan";
    desktopName = "FolderSpan";
    comment = "Manage local and remote files and share across devices";
    exec = "folderspan %U";
    icon = "folderspan";
    terminal = false;
    categories = [ "Utility" "FileManager" "FileTransfer" ];
  }};
  runtimeLibraries = [
    stdenv.cc.cc.lib alsa-lib fontconfig freetype libGL
    xorg.libX11 xorg.libXext xorg.libXi xorg.libXrender xorg.libXtst
    xorg.libXcomposite xorg.libXdamage xorg.libXfixes xorg.libXrandr
    glib dbus systemd libdrm libgbm gtk3 zlib
  ];
in
stdenv.mkDerivation {{
  pname = "folderspan-bin";
  inherit version;
  src = sources.${{stdenv.hostPlatform.system}}
    or (throw "Unsupported system: ${{stdenv.hostPlatform.system}}");
  sourceRoot = ".";
  nativeBuildInputs = [ autoPatchelfHook makeWrapper ];
  buildInputs = runtimeLibraries;
  runtimeDependencies = map lib.getLib runtimeLibraries;
  dontConfigure = true;
  dontBuild = true;
  dontStrip = true;
  postUnpack = ''
    chmod 755 bin/FolderSpan lib/runtime/lib/jspawnhelper lib/runtime/lib/jexec
  '';
  installPhase = ''
    runHook preInstall
    test -x bin/FolderSpan
    mkdir -p "$out/opt/folderspan" "$out/bin" "$out/share/applications" "$out/share/pixmaps"
    cp -a bin lib "$out/opt/folderspan/"
    cp ${{desktopItem}}/share/applications/folderspan.desktop "$out/share/applications/folderspan.desktop"
    cp lib/FolderSpan.png "$out/share/pixmaps/folderspan.png"
    makeWrapper "$out/opt/folderspan/bin/FolderSpan" "$out/bin/folderspan" \\
      --prefix LD_LIBRARY_PATH : "${{lib.makeLibraryPath runtimeLibraries}}" \\
      --set FONTCONFIG_FILE "${{makeFontsConf {{ fontDirectories = [ dejavu_fonts ]; }}}}"
    runHook postInstall
  '';
  meta = {{
    description = "Manage local and remote files and share across devices (standard open-source edition)";
    homepage = "https://folderspan.com/";
    # Standard-edition own code (Apache-2.0) and bundled JRE (GPL-2.0 with Classpath exception);
    # each library's original notice remains under lib/app/resources/licenses and lib/runtime/legal.
    license = [ lib.licenses.asl20 {{
      fullName = "GNU GPL version 2 with Classpath exception";
      spdxId = "GPL-2.0-only WITH Classpath-exception-2.0";
      url = "https://openjdk.org/legal/gplv2+ce.html";
      free = true;
      redistributable = true;
    }} ];
    sourceProvenance = with lib.sourceTypes; [ binaryNativeCode binaryBytecode ];
    mainProgram = "folderspan";
    platforms = [ {platforms} ];
  }};
}}
""",
        encoding="utf-8",
    )


def render_fdroid(version: str, commit: str, version_code: str, destination: Path) -> None:
    meta_dir = destination / "metadata"
    meta_dir.mkdir(parents=True, exist_ok=True)
    text = (PACKAGING / "fdroid" / "metadata" / "com.folderspan.yml").read_text(encoding="utf-8")
    text = re.sub(r"(?m)^([ ]*- versionName:)[ ]*.*$", rf"\g<1> {version}", text)
    text = re.sub(r"(?m)^([ ]*versionCode:)[ ]*.*$", rf"\g<1> {version_code}", text)
    text = re.sub(r"(?m)^([ ]*commit:)[ ]*.*$", rf"\g<1> {commit}", text)
    text = re.sub(r"(?m)^([ ]*- releaseVersion=).*$", rf"\g<1>{version}", text)
    text = re.sub(r"(?m)^([ ]*- androidVersionCode=).*$", rf"\g<1>{version_code}", text)
    (meta_dir / "com.folderspan.yml").write_text(text, encoding="utf-8")


def render_izzyondroid(
    version: str,
    version_code: str,
    universal_apk: Path | None,
    arm64_apk: Path | None,
    destination: Path,
) -> None:
    destination.mkdir(parents=True, exist_ok=True)
    text = (PACKAGING / "izzyondroid" / "com.folderspan.yml").read_text(encoding="utf-8")
    text = re.sub(r"(?m)^(CurrentVersion:)[ ]*.*$", rf"\g<1> {version}", text)
    text = re.sub(r"(?m)^(CurrentVersionCode:)[ ]*.*$", rf"\g<1> {version_code}", text)
    text = re.sub(r"(?m)^(#   versionName:)[ ]*.*$", rf"\g<1> {version}", text)
    text = re.sub(r"(?m)^(#   versionCode:)[ ]*.*$", rf"\g<1> {version_code}", text)
    if universal_apk is not None:
        text = re.sub(
            r"(?m)^(#   asset: android-no-pro-.*universal.*\.apk\n#   sha256:)[ ]*.*$",
            rf"#   asset: android-no-pro-{universal_apk.name}\n#   sha256: {digest(universal_apk)}",
            text,
        )
    if arm64_apk is not None:
        text = re.sub(
            r"(?m)^(#   asset: android-no-pro-.*arm64-v8a.*\.apk\n#   sha256:)[ ]*.*$",
            rf"#   asset: android-no-pro-{arm64_apk.name}\n#   sha256: {digest(arm64_apk)}",
            text,
        )
    (destination / "com.folderspan.yml").write_text(text, encoding="utf-8")


def copy_obtainium(destination: Path) -> None:
    destination.mkdir(parents=True, exist_ok=True)
    for filename in ("folderspan-pro.json", "folderspan-no-pro.json"):
        shutil.copyfile(PACKAGING / "obtainium" / filename, destination / filename)


def recipe_bundle(version: str, commit: str, version_code: str, artifacts: Path, output: Path) -> None:
    # Non-open-source platforms -> Pro edition
    msi_pro = one_asset(artifacts, "release-desktop-windows-x64-pro", "*.msi")
    portable_arm64_pro = one_asset(artifacts, "release-desktop-windows-arm64-pro", "*.zip")
    linux_x64_pro = one_asset(artifacts, "release-desktop-linux-x64-pro", "*.tar.gz")
    linux_arm64_pro = optional_asset(artifacts, "release-desktop-linux-arm64-pro", "*.tar.gz")
    macos_arm64_pro_pkg = optional_asset(artifacts, "release-desktop-macos-arm64-pro", "*.pkg")
    macos_x64_pro_pkg = optional_asset(artifacts, "release-desktop-macos-x64-pro", "*.pkg")

    # Open-source platforms -> Standard edition (no-pro)
    linux_x64_oss = one_asset(artifacts, "release-desktop-linux-x64-no-pro", "*.tar.gz")
    linux_arm64_oss = optional_asset(artifacts, "release-desktop-linux-arm64-no-pro", "*.tar.gz")
    msi_oss = optional_asset(artifacts, "release-desktop-windows-x64-no-pro", "*.msi")
    android_oss_universal = optional_asset(artifacts, "release-android-no-pro", "*universal*release.apk")
    android_oss_arm64 = optional_asset(artifacts, "release-android-no-pro", "*arm64-v8a*release.apk")

    msi_properties = read_msi_properties(msi_pro)
    install_version = msi_properties["ProductVersion"]
    licensing_sha256 = digest(ROOT / "LICENSING.md")

    with TemporaryDirectory() as directory:
        bundle = Path(directory)
        render_winget(
            version=version,
            install_version=install_version,
            msi_url=desktop_asset_url(version, "windows-x64", msi_pro, "pro"),
            msi_sha256=digest(msi_pro).upper(),
            product_code=msi_properties["ProductCode"],
            upgrade_code=msi_properties["UpgradeCode"],
            arm64_url=desktop_asset_url(version, "windows-arm64", portable_arm64_pro, "pro"),
            arm64_sha256=digest(portable_arm64_pro).upper(),
            destination=bundle / "winget",
        )
        render_scoop(
            version=version,
            arm64_url=desktop_asset_url(version, "windows-arm64", portable_arm64_pro, "pro"),
            arm64_sha256=digest(portable_arm64_pro),
            destination=bundle / "scoop",
        )
        chocolatey("pro", version, msi_pro, bundle / "chocolatey")
        if msi_oss is not None:
            chocolatey("no-pro", version, msi_oss, bundle / "chocolatey-standard")

        if macos_arm64_pro_pkg is not None and macos_x64_pro_pkg is not None:
            render_homebrew(
                version=version,
                arm64_sha256=digest(macos_arm64_pro_pkg),
                x64_sha256=digest(macos_x64_pro_pkg),
                destination=bundle / "homebrew",
            )

        render_aur(
            version=version,
            x64_url=desktop_asset_url(version, "linux-x64", linux_x64_pro, "pro"),
            x64_sha256=digest(linux_x64_pro),
            arm64_url=desktop_asset_url(version, "linux-arm64", linux_arm64_pro, "pro") if linux_arm64_pro else None,
            arm64_sha256=digest(linux_arm64_pro) if linux_arm64_pro else None,
            licensing_sha256=licensing_sha256,
            destination=bundle / "aur",
        )
        render_nix(
            version=version,
            x64_url=desktop_asset_url(version, "linux-x64", linux_x64_oss, "no-pro"),
            x64_sha256=digest(linux_x64_oss),
            arm64_url=desktop_asset_url(version, "linux-arm64", linux_arm64_oss, "no-pro") if linux_arm64_oss else None,
            arm64_sha256=digest(linux_arm64_oss) if linux_arm64_oss else None,
            destination=bundle / "nix",
        )
        render_fdroid(version, commit, version_code, bundle / "fdroid")
        render_izzyondroid(version, version_code, android_oss_universal, android_oss_arm64, bundle / "izzyondroid")
        copy_obtainium(bundle / "obtainium")
        shutil.make_archive(str(output / f"FolderSpan-{version}-channel-recipes"), "zip", bundle)


if __name__ == "__main__":
    mode, version, *arguments = sys.argv[1:]
    if not re.fullmatch(r"[0-9]+\.[0-9]+\.[0-9]+", version):
        raise SystemExit(f"Invalid release version: {version}")
    if mode == "chocolatey":
        edition, msi, destination = arguments
        chocolatey(edition, version, Path(msi), Path(destination))
    elif mode == "snap":
        edition, app_dir, destination = arguments
        prepare_snap_project(version, edition, Path(app_dir), Path(destination))
    elif mode == "recipes":
        commit, version_code, artifacts, output = arguments
        recipe_bundle(version, commit, version_code, Path(artifacts), Path(output))
    else:
        raise SystemExit(f"Unknown mode: {mode}")
