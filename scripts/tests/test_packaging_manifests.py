import hashlib
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import unittest
import xml.etree.ElementTree as ET
from zipfile import ZipFile


ROOT = Path(__file__).resolve().parents[2]
PACKAGING = ROOT / "packaging"


class PackagingManifestsTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.releases = json.loads((PACKAGING / "releases.json").read_text(encoding="utf-8"))
        cls.v200 = cls.releases["2.0.0"]

    def test_v200_non_oss_channels_target_pro_with_exact_hashes(self):
        v = self.v200
        # WinGet (Pro: x64 MSI + arm64 ZIP + en-US + zh-CN)
        winget_dir = PACKAGING / "winget"
        version_yaml = (winget_dir / "FolderSpan.FolderSpan.yaml").read_text(encoding="utf-8")
        installer_yaml = (winget_dir / "FolderSpan.FolderSpan.installer.yaml").read_text(encoding="utf-8")
        locale_en = (winget_dir / "FolderSpan.FolderSpan.locale.en-US.yaml").read_text(encoding="utf-8")
        locale_zh = (winget_dir / "FolderSpan.FolderSpan.locale.zh-CN.yaml").read_text(encoding="utf-8")
        self.assertIn(f"PackageVersion: {v['windows_install_version']}", version_yaml)
        self.assertIn(v["windows-x64-pro-msi"]["url"], installer_yaml)
        self.assertIn(v["windows-x64-pro-msi"]["sha256"].upper(), installer_yaml)
        self.assertIn(v["windows_msi_product_code"], installer_yaml)
        self.assertIn(v["windows_msi_upgrade_code"], installer_yaml)
        self.assertIn(v["windows-arm64-pro"]["url"], installer_yaml)
        self.assertIn(v["windows-arm64-pro"]["sha256"].upper(), installer_yaml)
        for text in (locale_en, locale_zh):
            self.assertIn("License: Proprietary", text)
            self.assertIn("/blob/v2.0.0/LICENSING.md", text)

        # Scoop (Pro: arm64 ZIP)
        scoop = json.loads((PACKAGING / "scoop/bucket/folderspan.json").read_text(encoding="utf-8"))
        self.assertEqual(scoop["version"], "2.0.0")
        self.assertEqual(scoop["license"]["identifier"], "Proprietary")
        self.assertEqual(scoop["architecture"]["arm64"]["url"], v["windows-arm64-pro"]["url"])
        self.assertEqual(scoop["architecture"]["arm64"]["hash"], v["windows-arm64-pro"]["sha256"])

        # Chocolatey (Pro: x64 MSI)
        nuspec = (PACKAGING / "chocolatey/folderspan.nuspec").read_text(encoding="utf-8")
        ET.fromstring(nuspec)
        self.assertIn("<id>folderspan</id>", nuspec)
        self.assertIn("<version>2.0.0</version>", nuspec)
        self.assertIn("<iconUrl>https://cdn.jsdelivr.net/gh/Qqv0V6ge/FolderSpan@", nuspec)
        self.assertIn("/blob/v2.0.0/LICENSING.md", nuspec)
        self.assertIn("not fully open source", nuspec)
        self.assertIn("Paid Basic Membership", nuspec)
        self.assertIn("512 MiB", nuspec)
        choco_install = (PACKAGING / "chocolatey/tools/chocolateyInstall.ps1").read_text(encoding="utf-8")
        self.assertIn(v["windows-x64-pro-msi"]["url"], choco_install)
        self.assertIn(v["windows-x64-pro-msi"]["sha256"].upper(), choco_install)

        # Homebrew Cask (Pro: arm64 + x64 notarized PKG)
        cask = (PACKAGING / "homebrew/Casks/folderspan.rb").read_text(encoding="utf-8")
        self.assertIn('version "2.0.0"', cask)
        self.assertIn(v["macos-arm64-pro-pkg"]["sha256"], cask)
        self.assertIn(v["macos-x64-pro-pkg"]["sha256"], cask)
        self.assertIn('uninstall pkgutil: "com.folderspan"', cask)

        # AUR (Pro: x86_64 + aarch64 TAR.GZ)
        pkgbuild = (PACKAGING / "aur/PKGBUILD").read_text(encoding="utf-8")
        srcinfo = (PACKAGING / "aur/.SRCINFO").read_text(encoding="utf-8")
        subprocess.run(["bash", "-n"], input=pkgbuild.encode("utf-8"), check=True)
        for text in (pkgbuild, srcinfo):
            self.assertIn(v["linux-x64-pro"]["sha256"], text)
            self.assertIn(v["linux-arm64-pro"]["sha256"], text)
            self.assertIn("LicenseRef-proprietary", text)
            self.assertIn("aarch64", text)

        # Snap (Pro: amd64 + arm64 TAR.GZ)
        snap = (PACKAGING / "snap/snapcraft.yaml").read_text(encoding="utf-8")
        self.assertIn("name: folderspan", snap)
        self.assertIn("grade: stable", snap)
        self.assertIn("license: Proprietary", snap)
        self.assertIn(v["linux-x64-pro"]["url"], snap)
        self.assertIn(v["linux-x64-pro"]["sha256"], snap)
        self.assertIn(v["linux-arm64-pro"]["url"], snap)
        self.assertIn(v["linux-arm64-pro"]["sha256"], snap)

    def test_v200_open_source_channels_target_no_pro_with_exact_hashes(self):
        v = self.v200
        # Nixpkgs (OSS: no-pro x86_64 + aarch64)
        nix = (PACKAGING / "nix/package.nix").read_text(encoding="utf-8")
        self.assertIn('version = "2.0.0"', nix)
        nix_resolved = nix.replace("${version}", "2.0.0")
        self.assertIn(v["linux-x64"]["url"], nix_resolved)
        self.assertIn(v["linux-x64"]["sha256"], nix)
        self.assertIn(v["linux-arm64"]["url"], nix_resolved)
        self.assertIn(v["linux-arm64"]["sha256"], nix)
        self.assertIn("lib.licenses.asl20", nix)

        # F-Droid (OSS: no-pro source build)
        fdroid = (PACKAGING / "fdroid/metadata/com.folderspan.yml").read_text(encoding="utf-8")
        self.assertIn("License: Apache-2.0", fdroid)
        self.assertIn("includeProMain=false", fdroid)
        self.assertIn("versionName: 2.0.0", fdroid)
        self.assertIn(f"versionCode: {v['android_version_code']}", fdroid)
        self.assertIn(f"commit: {v['commit']}", fdroid)

        # IzzyOnDroid (OSS: no-pro APK)
        izzy = (PACKAGING / "izzyondroid/com.folderspan.yml").read_text(encoding="utf-8")
        self.assertIn("License: Apache-2.0", izzy)
        self.assertIn(v["android-no-pro-universal-apk"]["sha256"], izzy)
        self.assertIn(v["android-no-pro-arm64-apk"]["sha256"], izzy)

    def test_json_store_listings_and_obtainium_configs_are_valid(self):
        json_paths = [
            PACKAGING / "releases.json",
            PACKAGING / "scoop/bucket/folderspan.json",
            PACKAGING / "microsoft-store/listing.en-US.json",
            PACKAGING / "microsoft-store/listing.zh-CN.json",
            PACKAGING / "obtainium/folderspan-pro.json",
            PACKAGING / "obtainium/folderspan-no-pro.json",
            PACKAGING / "stores/google-play/listing.en-US.json",
            PACKAGING / "stores/google-play/listing.zh-CN.json",
            PACKAGING / "stores/china-android/listing.zh-CN.json",
            PACKAGING / "stores/amazon-appstore/listing.en-US.json",
        ]
        for path in json_paths:
            with self.subTest(path=str(path.relative_to(ROOT))):
                data = json.loads(path.read_text(encoding="utf-8"))
                self.assertIsInstance(data, dict)
        for path in (PACKAGING / "obtainium/folderspan-pro.json", PACKAGING / "obtainium/folderspan-no-pro.json"):
            data = json.loads(path.read_text(encoding="utf-8"))
            nested = json.loads(data["additionalSettings"])
            self.assertIn("apkFilterRegEx", nested)
            re.compile(nested["apkFilterRegEx"])
        ET.fromstring((PACKAGING / "microsoft-store/AppxManifest.xml.template").read_text(encoding="utf-8"))

    def test_fastlane_metadata_respects_store_length_limits(self):
        base = PACKAGING / "fastlane/metadata/android"
        for locale in ("en-US", "zh-CN"):
            with self.subTest(locale=locale):
                title = (base / locale / "title.txt").read_text(encoding="utf-8").strip()
                short = (base / locale / "short_description.txt").read_text(encoding="utf-8").strip()
                full = (base / locale / "full_description.txt").read_text(encoding="utf-8").strip()
                changelog = (base / locale / "changelogs/33557541.txt").read_text(encoding="utf-8").strip()
                self.assertTrue(1 <= len(title) <= 30, len(title))
                self.assertTrue(1 <= len(short) <= 80, len(short))
                self.assertTrue(1 <= len(full) <= 4000, len(full))
                self.assertTrue(1 <= len(changelog) <= 500, len(changelog))

    def test_flatpak_metainfo_has_valid_public_urls(self):
        metainfo = PACKAGING / "flatpak/com.folderspan.FolderSpan.metainfo.xml"
        text = metainfo.read_text(encoding="utf-8")
        self.assertNotIn("Qqv0V6ge/FileManager", text)
        self.assertIn("https://folderspan.com", text)
        self.assertIn("https://github.com/Qqv0V6ge/FolderSpan/issues", text)
        ET.fromstring(text)

    def test_prepare_release_channel_recipes_generates_oss_and_pro_channels(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            fixtures = (
                ("release-desktop-windows-x64-pro", "FolderSpan-2.0.999.msi", b"win-x64-pro"),
                ("release-desktop-windows-x64-no-pro", "FolderSpan-2.0.999.msi", b"win-x64-oss"),
                ("release-desktop-windows-arm64-pro", "FolderSpan-2.0.1-windows-arm64.zip", b"win-arm64-pro"),
                ("release-desktop-linux-x64-pro", "com.folderspan-2.0.1.tar.gz", b"linux-x64-pro"),
                ("release-desktop-linux-arm64-pro", "com.folderspan-2.0.1.tar.gz", b"linux-arm64-pro"),
                ("release-desktop-linux-x64-no-pro", "com.folderspan-2.0.1.tar.gz", b"linux-x64-oss"),
                ("release-desktop-linux-arm64-no-pro", "com.folderspan-2.0.1.tar.gz", b"linux-arm64-oss"),
                ("release-desktop-macos-arm64-pro", "FolderSpan-2.0.1.pkg", b"macos-arm64-pro"),
                ("release-desktop-macos-x64-pro", "FolderSpan-2.0.1.pkg", b"macos-x64-pro"),
                ("release-android-no-pro", "androidApp-universal-release.apk", b"android-oss-uni"),
                ("release-android-no-pro", "androidApp-arm64-v8a-release.apk", b"android-oss-arm64"),
            )
            for folder, filename, content in fixtures:
                target = root / folder / filename
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(content)

            msiinfo = root / "msiinfo"
            msiinfo.write_text("#!/bin/sh\nprintf 'ProductCode\\t{PROD-201}\\nUpgradeCode\\t{UPG-201}\\nProductVersion\\t2.0.999\\n'\n")
            msiinfo.chmod(0o755)

            commit = "b" * 40
            subprocess.run(
                [sys.executable, str(ROOT / "scripts/ci/prepare-release-channel-recipes.py"),
                 "recipes", "2.0.1", commit, "33557999", str(root), str(root)],
                env=dict(os.environ, PATH=f"{root}{os.pathsep}{os.environ['PATH']}"),
                check=True,
            )

            with ZipFile(root / "FolderSpan-2.0.1-channel-recipes.zip") as bundle:
                names = set(bundle.namelist())
                expected = {
                    "winget/FolderSpan.FolderSpan.yaml",
                    "winget/FolderSpan.FolderSpan.installer.yaml",
                    "winget/FolderSpan.FolderSpan.locale.en-US.yaml",
                    "winget/FolderSpan.FolderSpan.locale.zh-CN.yaml",
                    "scoop/bucket/folderspan.json",
                    "chocolatey/folderspan.nuspec",
                    "chocolatey-standard/folderspan.nuspec",
                    "homebrew/Casks/folderspan.rb",
                    "aur/PKGBUILD",
                    "aur/.SRCINFO",
                    "aur/folderspan.desktop",
                    "nix/package.nix",
                    "fdroid/metadata/com.folderspan.yml",
                    "izzyondroid/com.folderspan.yml",
                    "obtainium/folderspan-pro.json",
                    "obtainium/folderspan-no-pro.json",
                }
                self.assertTrue(expected <= names, expected - names)

                winget_installer = bundle.read("winget/FolderSpan.FolderSpan.installer.yaml").decode()
                self.assertIn("desktop-windows-x64-pro-FolderSpan-2.0.999.msi", winget_installer)
                self.assertIn(hashlib.sha256(b"win-x64-pro").hexdigest().upper(), winget_installer)
                self.assertIn("desktop-windows-arm64-pro-FolderSpan-2.0.1-windows-arm64.zip", winget_installer)
                self.assertIn(hashlib.sha256(b"win-arm64-pro").hexdigest().upper(), winget_installer)

                cask = bundle.read("homebrew/Casks/folderspan.rb").decode()
                self.assertIn(hashlib.sha256(b"macos-arm64-pro").hexdigest(), cask)
                self.assertIn(hashlib.sha256(b"macos-x64-pro").hexdigest(), cask)

                aur = bundle.read("aur/PKGBUILD").decode()
                subprocess.run(["bash", "-n"], input=aur.encode(), check=True)
                self.assertIn(hashlib.sha256(b"linux-x64-pro").hexdigest(), aur)
                self.assertIn(hashlib.sha256(b"linux-arm64-pro").hexdigest(), aur)

                nix = bundle.read("nix/package.nix").decode()
                self.assertIn(hashlib.sha256(b"linux-x64-oss").hexdigest(), nix)
                self.assertIn(hashlib.sha256(b"linux-arm64-oss").hexdigest(), nix)

                izzy = bundle.read("izzyondroid/com.folderspan.yml").decode()
                self.assertIn(hashlib.sha256(b"android-oss-uni").hexdigest(), izzy)
                self.assertIn(hashlib.sha256(b"android-oss-arm64").hexdigest(), izzy)

    def test_linux_repo_templates_generation(self):
        with tempfile.TemporaryDirectory() as directory:
            out = Path(directory) / "repo"
            subprocess.run(
                [sys.executable, str(PACKAGING / "linux-repo/generate_repo_metadata.py"),
                 "--packages-dir", directory, "--output-dir", str(out), "--only", "templates"],
                check=True,
            )
            self.assertIn("Types: deb", (out / "folderspan.sources").read_text(encoding="utf-8"))
            self.assertIn("[folderspan]", (out / "folderspan.repo").read_text(encoding="utf-8"))


if __name__ == "__main__":
    unittest.main()
