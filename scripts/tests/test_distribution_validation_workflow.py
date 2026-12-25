import json
from pathlib import Path
import re
import struct
import subprocess
import unittest

import yaml


ROOT = Path(__file__).resolve().parents[2]
PACKAGING = ROOT / "packaging"
SCRIPTS = ROOT / "scripts"
WORKFLOW_PATH = ROOT / ".github/workflows/distribution-validation.yml"
ROOT_FASTLANE = ROOT / "fastlane/metadata/android"


class DistributionValidationWorkflowTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.releases = json.loads((PACKAGING / "releases.json").read_text(encoding="utf-8"))
        cls.v200 = cls.releases["2.0.0"]

    def test_package_distribution_linux_script_targets_v200_oss_appimage(self):
        script_path = SCRIPTS / "package_distribution_linux.sh"
        text = script_path.read_text(encoding="utf-8")
        subprocess.run(["bash", "-n", str(script_path)], check=True)
        self.assertIn('version="${RELEASE_VERSION:-2.0.0}"', text)
        self.assertIn("release['linux-x64']", text)
        self.assertIn("FolderSpan-${version}-x86_64.AppImage", text)
        self.assertIn("appimagetool/releases/download/1.9.1/appimagetool-x86_64.AppImage", text)
        self.assertIn("type2-runtime/releases/download/20251108/runtime-x86_64", text)
        self.assertIn("LICENSE NOTICE LICENSING.md THIRD_PARTY_NOTICES.txt", text)
        self.assertNotIn("1.0.1", text)
        self.assertNotIn("THIRD_PARTY_NOTICES-2026-10-27.txt", text)

    def test_verify_distribution_windows_script_targets_v200_pro_channels(self):
        script_path = SCRIPTS / "verify_distribution_windows.ps1"
        text = script_path.read_text(encoding="utf-8")
        self.assertIn("[string]$TargetVersion = '2.0.0'", text)
        self.assertIn("[string]$PreviousVersion = '1.0.1'", text)
        self.assertIn("windows_install_version", text)
        self.assertIn("'windows-x64-pro-msi'", text)
        self.assertIn("'windows-arm64-pro'", text)
        self.assertIn("FolderSpan.FolderSpan.locale.en-US.yaml", text)
        self.assertIn("FolderSpan.FolderSpan.locale.zh-CN.yaml", text)
        self.assertIn("folderspan.$TargetVersion.nupkg", text)
        self.assertIn("packaging/scoop/bucket/folderspan.json", text)
        self.assertNotIn("822028533@qq.com", text)

    def test_distribution_validation_workflow_aligns_with_v200_and_gradle_wrapper(self):
        if not WORKFLOW_PATH.is_file():
            self.skipTest("distribution-validation.yml is maintained in FolderSpan private repo")

        raw = WORKFLOW_PATH.read_text(encoding="utf-8")
        data = yaml.safe_load(raw)
        on_section = data.get("on", data.get(True))
        self.assertIsInstance(on_section, dict)
        self.assertIn("workflow_dispatch", on_section)
        self.assertNotIn("codex/channel-validation", raw)

        env = data["env"]
        self.assertEqual(env["RELEASE_VERSION"], "2.0.0")
        self.assertEqual(env["ANDROID_VERSION_CODE"], str(self.v200["android_version_code"]))

        wrapper_props = (ROOT / "gradle/wrapper/gradle-wrapper.properties").read_text(encoding="utf-8")
        match = re.search(r"gradle-([0-9]+\.[0-9]+(?:\.[0-9]+)?)-bin\.zip", wrapper_props)
        self.assertIsNotNone(match)
        self.assertEqual(env["GRADLE_VERSION"], match.group(1))
        self.assertRegex(env["GRADLE_SHA256"], r"^[0-9a-f]{64}$")

        jobs = data["jobs"]
        for required_job in (
            "fdroid",
            "dependency-inventory",
            "appimage",
            "appimage-compat",
            "snap",
            "aur",
            "nix",
            "windows",
        ):
            self.assertIn(required_job, jobs)

        self.assertNotIn("com.folderspan:5", raw)
        self.assertNotIn("com.folderspan_5.apk", raw)
        self.assertNotIn("1.0.1", raw)

        aur_text = yaml.safe_dump(jobs["aur"])
        self.assertIn("packaging/aur/PKGBUILD", aur_text)
        self.assertIn("packaging/linux/folderspan.desktop", aur_text)
        self.assertIn("/usr/share/licenses/folderspan-bin/LICENSING.md", aur_text)

        snap_text = yaml.safe_dump(jobs["snap"])
        self.assertIn("packaging/snap", snap_text)
        self.assertIn("packaging/linux/folderspan.desktop", snap_text)

        nix_text = yaml.safe_dump(jobs["nix"])
        self.assertIn("packaging/nix/package.nix", nix_text)
        self.assertIn("x86_64-linux", nix_text)
        self.assertIn("aarch64-linux", nix_text)

        windows_text = yaml.safe_dump(jobs["windows"])
        self.assertIn("verify_distribution_windows.ps1", windows_text)
        self.assertIn("RELEASE_VERSION", windows_text)

    def test_root_fastlane_metadata_matches_packaging_and_has_512_png_icon(self):
        if not ROOT_FASTLANE.is_dir():
            self.skipTest("Root fastlane/metadata/android is maintained in FolderSpanPublic")

        src_meta = PACKAGING / "fastlane/metadata/android"
        src_icon = ROOT / "app/desktopApp/src/main/resources/packaging/icon-512.png"
        icon_bytes = src_icon.read_bytes()
        self.assertTrue(icon_bytes.startswith(b"\x89PNG\r\n\x1a\n"))
        width, height = struct.unpack(">II", icon_bytes[16:24])
        self.assertEqual((width, height), (512, 512))

        for locale in ("en-US", "zh-CN"):
            with self.subTest(locale=locale):
                for rel in (
                    "title.txt",
                    "short_description.txt",
                    "full_description.txt",
                    f"changelogs/{self.v200['android_version_code']}.txt",
                ):
                    self.assertEqual(
                        (ROOT_FASTLANE / locale / rel).read_bytes(),
                        (src_meta / locale / rel).read_bytes(),
                        f"{locale}/{rel} out of sync with packaging/fastlane",
                    )
                self.assertEqual(
                    (ROOT_FASTLANE / locale / "images/icon.png").read_bytes(),
                    icon_bytes,
                    f"{locale}/images/icon.png does not match icon-512.png",
                )


if __name__ == "__main__":
    unittest.main()
