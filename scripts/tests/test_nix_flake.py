from pathlib import Path
import re
import unittest


ROOT = Path(__file__).resolve().parents[2]
FLAKE_PATH = ROOT / "flake.nix"
PACKAGE_NIX_PATH = ROOT / "packaging/nix/package.nix"


class NixFlakeTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.flake_text = FLAKE_PATH.read_text(encoding="utf-8")
        cls.package_nix_text = PACKAGE_NIX_PATH.read_text(encoding="utf-8")

    def test_root_flake_exists_and_calls_package_nix(self):
        self.assertTrue(FLAKE_PATH.is_file(), "Root flake.nix must exist")
        self.assertTrue(PACKAGE_NIX_PATH.is_file(), "packaging/nix/package.nix must exist")
        self.assertIn('nixpkgs.url = "github:NixOS/nixpkgs/nixos-unstable";', self.flake_text)
        self.assertIn("callPackage ./packaging/nix/package.nix { }", self.flake_text)

    def test_declares_supported_linux_systems_matching_package_nix(self):
        for system in ("x86_64-linux", "aarch64-linux"):
            self.assertIn(f'"{system}"', self.flake_text)
            self.assertIn(f'"{system}"', self.package_nix_text)

    def test_exposes_packages_apps_default_and_overlay(self):
        self.assertRegex(self.flake_text, r"\bpackages\s*=")
        self.assertRegex(self.flake_text, r"\bapps\s*=")
        self.assertRegex(self.flake_text, r"\bdefault\s*=")
        self.assertIn("inherit folderspan;", self.flake_text)
        self.assertIn('type = "app";', self.flake_text)
        self.assertIn('program = "${pkg}/bin/folderspan";', self.flake_text)
        self.assertRegex(self.flake_text, r"overlays\.default\s*=")

    def test_no_pro_artifacts_or_proprietary_licenses(self):
        forbidden_patterns = (
            r"(?i)proprietary",
            r"(?i)unfree",
            r"(?i)licenseref",
            r"(?i)promain",
            r"-pro-",
            r"linux-x64-pro",
            r"linux-arm64-pro",
            r"LICENSING\.md",
        )
        for pattern in forbidden_patterns:
            self.assertIsNone(
                re.search(pattern, self.flake_text),
                f"flake.nix must not match forbidden pattern: {pattern}",
            )
        # Underlying package.nix must remain standard open-source edition (no-pro)
        self.assertIn("-no-pro-", self.package_nix_text)
        self.assertIn("lib.licenses.asl20", self.package_nix_text)
        self.assertNotIn("Proprietary", self.package_nix_text)


if __name__ == "__main__":
    unittest.main()
