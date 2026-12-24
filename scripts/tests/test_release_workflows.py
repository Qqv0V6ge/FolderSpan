import fnmatch
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import textwrap
import unittest
from zipfile import ZipFile

from test_platform_selection_workflows import workflow_matrices


ROOT = Path(__file__).resolve().parents[2]
WORKFLOWS = ROOT / ".github" / "workflows"


def step_script(workflow, name):
    step = workflow.split(f"      - name: {name}\n", 1)[1].split("\n      - name:", 1)[0]
    body = step.split("        run: |\n", 1)[1]
    return textwrap.dedent(re.match(r"(?: {10}[^\n]*(?:\n|$)|\n)+", body).group())


class ReleaseWorkflowsTest(unittest.TestCase):
    def test_application_release_restores_both_editions_and_platform_formats(self):
        workflow = (WORKFLOWS / "build-release.yml").read_text()
        self.assertEqual(re.findall(r"^        edition: (.*)$", workflow, re.M), ["[pro, no-pro]"] * 4)
        self.assertIn(":app:androidApp:bundleRelease", workflow)
        self.assertIn("-PandroidEnableAbiSplits=false", workflow)
        self.assertIn("outputs/bundle/release/*.aab release-artifacts/android/", workflow)
        self.assertIn("outputs/apk/release/*.apk release-artifacts/android/", workflow)
        self.assertIn("path: release-artifacts/android/*", workflow)
        desktop = {entry["label"]: entry for entry in workflow_matrices(WORKFLOWS / "build-release.yml")["native"]}
        expected = {
            "linux-x64": {".deb", ".rpm", ".tar.gz", ".flatpak"},
            "linux-arm64": {".deb", ".rpm", ".tar.gz", ".flatpak"},
            "windows-x64": {".msi", ".exe"},
            "windows-arm64": {".zip"},
            "macos-x64": {".dmg", ".pkg"},
            "macos-arm64": {".dmg", ".pkg"},
        }
        for label, formats in expected.items():
            with self.subTest(platform=label):
                self.assertEqual(set(re.findall(r"\*\.(\w+(?:\.gz)?)$", desktop[label]["paths"], re.M)),
                                 {extension[1:] for extension in formats})
        for extra in ("release-linux-channel-${{ matrix.edition }}", "release-chocolatey-${{ matrix.edition }}",
                      "release-channel-recipes"):
            self.assertIn(extra, workflow)

    def test_desktop_release_requires_every_format(self):
        workflow = (WORKFLOWS / "build-release.yml").read_text()
        script = step_script(workflow, "Verify desktop package formats")
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for expected_success in (False, True):
                (root / "package.deb").write_bytes(b"deb")
                if expected_success:
                    (root / "package.rpm").write_bytes(b"rpm")
                result = subprocess.run(
                    ["bash", "-e", "-o", "pipefail", "-c", script],
                    env=dict(os.environ, PACKAGE_PATHS=f"{root}/*.deb\n{root}/*.rpm"),
                    capture_output=True, text=True,
                )
                self.assertEqual(result.returncode == 0, expected_success, result.stderr + result.stdout)

    def test_channel_recipes_use_the_current_build_inputs(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for platform, edition, name, content in (
                ("windows-x64", "no-pro", "FolderSpan-1.2.3.msi", b"windows-x64"),
                ("windows-x64", "pro", "FolderSpan-1.2.3.msi", b"windows-x64-pro"),
                ("windows-arm64", "pro", "FolderSpan-1.2.3-windows-arm64.zip", b"windows-arm64-pro"),
                ("linux-x64", "no-pro", "com.folderspan-1.2.3.tar.gz", b"linux-x64"),
                ("linux-arm64", "no-pro", "com.folderspan-1.2.3.tar.gz", b"linux-arm64"),
                ("linux-x64", "pro", "com.folderspan-1.2.3.tar.gz", b"linux-x64-pro"),
                ("linux-arm64", "pro", "com.folderspan-1.2.3.tar.gz", b"linux-arm64-pro"),
                ("macos-arm64", "pro", "FolderSpan-1.2.3.pkg", b"macos-arm64-pro"),
                ("macos-x64", "pro", "FolderSpan-1.2.3.pkg", b"macos-x64-pro"),
            ):
                target = root / f"release-desktop-{platform}-{edition}" / name
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(content)
            for name, content in (
                ("androidApp-universal-release.apk", b"android-oss-universal"),
                ("androidApp-arm64-v8a-release.apk", b"android-oss-arm64"),
            ):
                target = root / "release-android-no-pro" / name
                target.parent.mkdir(parents=True, exist_ok=True)
                target.write_bytes(content)
            msiinfo = root / "msiinfo"
            msiinfo.write_text("#!/bin/sh\nprintf 'ProductCode\\t{PRODUCT}\\nUpgradeCode\\t{UPGRADE}\\nProductVersion\\t1.2.181\\n'\n")
            msiinfo.chmod(0o755)
            commit = "a" * 40
            subprocess.run(
                [sys.executable, str(ROOT / "scripts/ci/prepare-release-channel-recipes.py"),
                 "recipes", "1.2.3", commit, "42", str(root), str(root)],
                env=dict(os.environ, PATH=f"{root}{os.pathsep}{os.environ['PATH']}"), check=True,
            )
            with ZipFile(root / "FolderSpan-1.2.3-channel-recipes.zip") as bundle:
                self.assertTrue({
                    "aur/.SRCINFO", "aur/folderspan.desktop", "nix/package.nix",
                    "homebrew/Casks/folderspan.rb", "izzyondroid/com.folderspan.yml",
                    "obtainium/folderspan-pro.json", "obtainium/folderspan-no-pro.json",
                    "winget/FolderSpan.FolderSpan.locale.zh-CN.yaml",
                } <= set(bundle.namelist()))
                installer = bundle.read("winget/FolderSpan.FolderSpan.installer.yaml").decode()
                self.assertIn("releases/download/v1.2.3/desktop-windows-x64-pro-FolderSpan-1.2.3.msi", installer)
                self.assertIn(hashlib.sha256(b"windows-x64-pro").hexdigest().upper(), installer)
                self.assertIn(hashlib.sha256(b"windows-arm64-pro").hexdigest().upper(), installer)
                self.assertIn("{PRODUCT}", installer)
                self.assertIn("{UPGRADE}", installer)
                self.assertIn("DisplayVersion: 1.2.181", installer)
                for name in ("FolderSpan.FolderSpan.yaml", "FolderSpan.FolderSpan.locale.en-US.yaml",
                             "FolderSpan.FolderSpan.locale.zh-CN.yaml", "FolderSpan.FolderSpan.installer.yaml"):
                    self.assertIn("PackageVersion: 1.2.181", bundle.read(f"winget/{name}").decode())
                scoop = json.loads(bundle.read("scoop/bucket/folderspan.json"))
                self.assertEqual(scoop["architecture"]["arm64"]["hash"], hashlib.sha256(b"windows-arm64-pro").hexdigest())
                self.assertEqual(scoop["license"]["identifier"], "Proprietary")
                cask = bundle.read("homebrew/Casks/folderspan.rb").decode()
                self.assertIn(hashlib.sha256(b"macos-arm64-pro").hexdigest(), cask)
                self.assertIn(hashlib.sha256(b"macos-x64-pro").hexdigest(), cask)
                fdroid = bundle.read("fdroid/metadata/com.folderspan.yml").decode()
                self.assertIn("Disabled:", fdroid)
                self.assertIn(f"commit: {commit}", fdroid)
                self.assertIn("androidVersionCode=42", fdroid)
                izzy = bundle.read("izzyondroid/com.folderspan.yml").decode()
                self.assertIn(hashlib.sha256(b"android-oss-universal").hexdigest(), izzy)
                self.assertIn(hashlib.sha256(b"android-oss-arm64").hexdigest(), izzy)
                for channel, edition, package_id, content in (
                    ("chocolatey", "pro", "folderspan", b"windows-x64-pro"),
                    ("chocolatey-standard", "no-pro", "folderspan-standard", b"windows-x64"),
                ):
                    nuspec = bundle.read(f"{channel}/folderspan.nuspec").decode()
                    installer = bundle.read(f"{channel}/tools/chocolateyInstall.ps1").decode()
                    self.assertIn(f"<id>{package_id}</id>", nuspec)
                    self.assertIn(f"desktop-windows-x64-{edition}-FolderSpan-1.2.3.msi", installer)
                    self.assertIn(hashlib.sha256(content).hexdigest().upper(), installer)
                    if edition == "pro":
                        self.assertIn("/blob/v1.2.3/LICENSING.md", nuspec)
                for recipe in ("aur/PKGBUILD", "aur/.SRCINFO"):
                    text = bundle.read(recipe).decode()
                    self.assertIn(hashlib.sha256(b"linux-x64-pro").hexdigest(), text)
                    self.assertIn(hashlib.sha256(b"linux-arm64-pro").hexdigest(), text)
                    self.assertNotIn("THIRD_PARTY_NOTICES-2026-10-27", text)
                nix = bundle.read("nix/package.nix").decode()
                self.assertIn(hashlib.sha256(b"linux-x64").hexdigest(), nix)
                self.assertIn(hashlib.sha256(b"linux-arm64").hexdigest(), nix)
                self.assertNotIn("THIRD_PARTY_NOTICES-2026-10-27", nix)
                subprocess.run(["bash", "-n"], input=bundle.read("aur/PKGBUILD"), check=True)

    def test_snap_stages_the_matching_edition_and_license(self):
        workflow = (WORKFLOWS / "build-release.yml").read_text()
        script = step_script(workflow, "Prepare strict Snap from the app image")
        for edition, name, license_type in (
            ("pro", "folderspan", "Proprietary"),
            ("no-pro", "folderspan-standard", "Apache-2.0"),
        ):
            with self.subTest(edition=edition), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                app = root / "app/desktopApp/build/compose/binaries/main-release/app/FolderSpan"
                app.mkdir(parents=True)
                (app / "launcher").write_text(edition)
                for source in ("packaging/linux/folderspan.desktop", "scripts/ci/prepare-release-channel-recipes.py"):
                    target = root / source
                    target.parent.mkdir(parents=True, exist_ok=True)
                    shutil.copyfile(ROOT / source, target)
                subprocess.run(
                    ["bash", "-e", "-o", "pipefail", "-c", script], cwd=root, check=True,
                    env=dict(os.environ, ORG_GRADLE_PROJECT_releaseVersion="v1.2.3", PACKAGE_EDITION=edition),
                )
                project = root / "build/release-snap"
                content = (project / "snapcraft.yaml").read_text()
                self.assertIn(f"name: {name}\n", content)
                self.assertIn(f"apps:\n  {name}:\n", content)
                self.assertIn(f"license: {license_type}\n", content)
                self.assertIn("version: '1.2.3'", content)
                self.assertIn("source: local/application", content)
                self.assertNotIn("v1.0.1", content)
                self.assertEqual((project / "local/application/launcher").read_text(), edition)
                if edition == "pro":
                    self.assertNotIn("Apache-2.0", content)

    def test_application_checks_remote_release_tag_before_packaging(self):
        workflow = (WORKFLOWS / "build-release.yml").read_text()
        prepare, remaining = workflow.split("\n  quality:\n", 1)
        self.assertIn("Verify remote tag before packaging", prepare)
        self.assertIn("    needs: prepare\n", remaining)
        self.assertIn("if: startsWith(github.ref, 'refs/tags/v') || inputs.create_draft", prepare)
        script = step_script(prepare, "Verify remote tag before packaging")
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)

            def git(*args):
                return subprocess.check_output(["git", *args], cwd=root, text=True).strip()

            git("init", "--quiet")
            git("-c", "user.name=Test", "-c", "user.email=test@example.test",
                "commit", "--quiet", "--allow-empty", "-m", "Release")
            current_sha = git("rev-parse", "HEAD")
            git("tag", "v1.2.3")
            git("-c", "user.name=Test", "-c", "user.email=test@example.test",
                "tag", "-a", "v1.2.4", "-m", "Annotated release")
            git("remote", "add", "origin", str(root))
            for name, ok in (("v1.2.3", True), ("v2.0.0", False)):
                with self.subTest(trigger=name):
                    result = subprocess.run(
                        ["bash", "-eo", "pipefail", "-c", script], cwd=root, capture_output=True,
                        env=dict(os.environ, RELEASE_TAG="v1.2.3", RELEASE_SHA=current_sha,
                                 REBUILD="false", GITHUB_REF_TYPE="tag", GITHUB_REF_NAME=name),
                    )
                    self.assertEqual(result.returncode == 0, ok, result.stdout)
            for tag, sha, should_succeed in (
                ("v1.2.5", current_sha, True),
                ("v1.2.3", current_sha, True),
                ("v1.2.4", current_sha, True),
                ("v1.2.3", "other-commit", False),
                ("v1.2.4", "other-commit", False),
            ):
                with self.subTest(tag=tag, sha=sha):
                    result = subprocess.run(
                        ["bash", "-e", "-o", "pipefail", "-c", script], cwd=root,
                        capture_output=True, text=True,
                        env=dict(os.environ, RELEASE_TAG=tag, RELEASE_SHA=sha, REBUILD="false",
                                 GITHUB_REF_TYPE="branch", GITHUB_REF_NAME="master"),
                    )
                    self.assertEqual(result.returncode == 0, should_succeed, result.stderr + result.stdout)
                    if not should_succeed:
                        self.assertIn(tag, result.stdout)
                        self.assertIn(current_sha, result.stdout)
                        self.assertIn(sha, result.stdout)

    def test_existing_tag_rebuild_uses_the_tag_commit_instead_of_the_dispatch_commit(self):
        workflow = (WORKFLOWS / "build-release.yml").read_text()
        script = step_script(workflow, "Resolve immutable release source")
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            def git(*args):
                return subprocess.check_output(["git", *args], cwd=root, text=True).strip()

            git("init", "--quiet")
            for title in ("source", "workflow"):
                git("-c", "user.name=Test", "-c", "user.email=test@example.test",
                    "commit", "--quiet", "--allow-empty", "-m", title)
            original = git("rev-parse", "HEAD^")
            git("tag", "v2.0.0", original)
            for version, branch, ok in (("2.0.1", "master", False), ("2.0.0", "other", False),
                                        ("2.0.0", "master", True)):
                with self.subTest(version=version, branch=branch):
                    out = root / "output"
                    result = subprocess.run(
                        ["bash", "-eo", "pipefail", "-c", script], cwd=root, capture_output=True,
                        env=dict(os.environ, REBUILD="true", VERSION=version, DEFAULT_BRANCH="master",
                                 GITHUB_REF="refs/heads/" + branch, GITHUB_OUTPUT=str(out)),
                    )
                    self.assertEqual(result.returncode == 0, ok, result.stderr)
            self.assertEqual(out.read_text().strip(), "sha=" + original)
            self.assertEqual(git("rev-parse", "HEAD"), original)
        self.assertEqual(workflow.count("ref: ${{ needs.prepare.outputs.source_sha }}"), 4)
        self.assertEqual(workflow.count("source_sha: ${{ needs.prepare.outputs.source_sha }}"), 2)
        self.assertNotIn("$GITHUB_SHA", workflow)

    def test_application_rebuild_retargets_only_an_untagged_draft(self):
        workflow = (WORKFLOWS / "build-release.yml").read_text()
        script = step_script(workflow, "Create or update draft GitHub Release")
        stub = """\
git() { [[ "$EXISTING_TAG" == true ]]; }
gh() {
  if [[ "$1 $2" == "release view" && "$5" == "isDraft,targetCommitish" ]]; then
    printf '%s\\t%s\\n' "$IS_DRAFT" old-commit
    return
  fi
  printf '%s\\n' "$*" >> "$GH_CALL_LOG"
}
"""
        for is_draft, tag_exists in (("true", "false"), ("true", "true"), ("false", "true")):
            with self.subTest(draft=is_draft, tag=tag_exists), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                (root / "release-assets").mkdir()
                (root / "release-assets/package").write_bytes(b"package")
                calls = root / "calls"
                result = subprocess.run(
                    ["bash", "-e", "-o", "pipefail", "-c", stub + script], cwd=root,
                    capture_output=True, text=True,
                    env=dict(os.environ, RELEASE_TAG="v1.2.3", RELEASE_SHA="new-commit", IS_DRAFT=is_draft,
                             EXISTING_TAG=tag_exists, GH_CALL_LOG=str(calls),
                             GITHUB_STEP_SUMMARY=str(root / "summary")),
                )
                self.assertEqual(result.returncode == 0, is_draft == "true", result.stderr + result.stdout)
                if is_draft == "true":
                    self.assertIn("release upload v1.2.3 release-assets/package --clobber", calls.read_text())
                    self.assertEqual("release edit v1.2.3 --target new-commit" in calls.read_text(), tag_exists == "false")
                else:
                    self.assertFalse(calls.exists())

    def test_application_builds_leave_headless_to_the_native_repository(self):
        self.assertEqual(list(WORKFLOWS.glob("build-headless*.yml")), [])
        for kind in ("release", "preview"):
            application = (WORKFLOWS / f"build-{kind}.yml").read_text()
            self.assertNotIn(":app:headlessRuntime:", application)
        triggers = (WORKFLOWS / "build-release.yml").read_text().split("\npermissions:", 1)[0]
        patterns = re.findall(r'^      - "([^"]+)"$', triggers, re.M)
        self.assertTrue(any(fnmatch.fnmatchcase("v1.2.3", pattern) for pattern in patterns))
        self.assertFalse(any(fnmatch.fnmatchcase("headless-v1.2.3", pattern) for pattern in patterns))

    def test_ios_hold_only_affects_selected_tag_and_keeps_manual_build(self):
        ios = (WORKFLOWS / "build-release.yml").read_text().split("\n  ios:\n", 1)[1].split("    needs:", 1)[0]
        self.assertIn("github.event_name == 'workflow_dispatch' && inputs.build_ios", ios)
        self.assertIn("github.event_name != 'workflow_dispatch' && github.ref_name != vars.DEFER_IOS_TAG", ios)

    def test_headless_apple_silicon_cross_build_checks_output_architecture(self):
        workflow = (WORKFLOWS / "package-native-headless.yml").read_text()
        self.assertIn('"os":"macos-15-intel","label":"macos-arm64","target":"aarch64-apple-darwin"', workflow)
        self.assertIn('lipo "target/$RUST_TARGET/release/folderspan-headless" -verify_arch arm64', workflow)

    def test_ios_pro_prepares_kotlin_native_before_archive(self):
        workflow = (WORKFLOWS / "apple-store-pro.yml").read_text()
        setup, archive = workflow.split("      - name: Archive and export signed iOS IPA", 1)
        step = "Prepare Kotlin/Native compiler for iOS Pro"
        self.assertIn(f"- name: {step}\n        if: matrix.platform == 'ios' && env.APPLE_EDITION == 'pro'", setup)
        script = step_script(setup, step)
        self.assertIn("-PincludeProMain=false :app:shared:downloadKotlinNativeDistribution", script)
        self.assertIn("ios-owner-runtime-113.lock.json", script)
        self.assertLess(script.index("-Pkotlin.native.version="), script.index("graphics_konanc="))
        self.assertLess(script.index("graphics_konanc="), script.rindex('"${download[@]}"'))
        self.assertIn('test -x "$(cat app/shared/build/konan.txt)/bin/konanc"', script)
        self.assertLess(script.index(":plugin:graphics:prepareGraphicsNestedArrayCarriers"),
                        script.index(":plugin:graphics:buildGraphicsWebInterfaceDefaultSuperCarrier"))
        self.assertNotIn("GITHUB_ENV", script)
        self.assertIn('if [[ "$APPLE_EDITION" == pro ]]', archive)
        self.assertIn("-Dorg.gradle.configuration-cache=false", archive)
        self.assertIn("-Dorg.gradle.project.folderspan.graphics.ios.konanc=$GRAPHICS_KONANC", archive)
        self.assertIn('GRADLE_OPTS="$GRADLE_OPTS" archive', archive)
        self.assertNotIn("includeProMain=false", archive)

    def test_ios_tag_rebuilds_can_finish_across_workflow_fixes(self):
        release = (WORKFLOWS / "build-release.yml").read_text()
        group = release.split("\nconcurrency:\n", 1)[1].split("\n", 1)[0]
        self.assertIn("inputs.rebuild_tag && inputs.build_ios && !inputs.create_draft && github.sha || github.ref", group)

    def test_ios_pro_builds_quickjs_with_python_tar_filters_before_xcode(self):
        workflow = (WORKFLOWS / "apple-store-pro.yml").read_text()
        setup = workflow.split("      - name: Archive and export signed iOS IPA", 1)[0]
        python = setup.split("      - uses: actions/setup-python@v6", 1)[1]
        self.assertIn("python-version: '3.12'", python)
        self.assertIn("IOS_NATIVE_XCFRAMEWORKS_ROOT: ${{ github.workspace }}/build/ios-native-xcframeworks", setup)
        self.assertIn(":plugin:quickjs-patched:buildOwnedQuickJsIosArm64", python)

    def test_application_ios_workflows_reuse_signing_and_route_ipa(self):
        preview = (WORKFLOWS / "build-preview.yml").read_text()
        release = (WORKFLOWS / "build-release.yml").read_text()
        apple = (WORKFLOWS / "apple-store-pro.yml").read_text()
        for kind, workflow in (("preview", preview), ("release", release)):
            ios = workflow.split("\n  ios:\n", 1)[1].split("\n  web:\n", 1)[0]
            with self.subTest(workflow=kind):
                self.assertIn("uses: ./.github/workflows/apple-store-pro.yml", ios)
                artifact_name = "preview-ios-pro" if kind == "preview" else "release-ios-${{ matrix.edition }}"
                self.assertIn(f"ipa_artifact_name: {artifact_name}", ios)
                self.assertNotIn("APPLE_APP_SPECIFIC_PASSWORD", ios)
        self.assertIn("inputs.build_ios", preview)
        self.assertIn("version: ${{ needs.prepare.outputs.version }}", release)
        self.assertIn("edition: ${{ matrix.edition }}", release.split("\n  ios:\n", 1)[1].split("\n  web:\n", 1)[0])
        self.assertIn("needs.prepare.outputs.apple_build_number", release)
        self.assertIn("needs.prepare.outputs.apple_no_pro_build_number", release)
        self.assertIn("prepare, quality, android, ios, web, desktop", release.split("\n  release:\n", 1)[1])
        self.assertIn("needs.ios.result == 'success'", release)
        self.assertIn("path: ${{ env.APPLE_PACKAGE }}", apple)
        self.assertIn("inputs.ipa_artifact_name == '' && inputs.upload_to_app_store", apple)

    def test_application_release_stages_exactly_one_ipa_per_edition_with_checksums(self):
        workflow = (WORKFLOWS / "build-release.yml").read_text()
        script = step_script(workflow, "Prepare release assets and checksums")
        for pro, ordinary in ((0, 1), (1, 0), (1, 1), (2, 1), (1, 2)):
            with self.subTest(pro=pro, ordinary=ordinary), tempfile.TemporaryDirectory() as directory:
                root = Path(directory)
                for edition, count in (("pro", pro), ("no-pro", ordinary)):
                    ios = root / f"artifacts/release-ios-{edition}"
                    ios.mkdir(parents=True)
                    for index in range(count):
                        (ios / f"FolderSpan-{index}.ipa").write_bytes(edition.encode())
                (root / "scripts/ci").mkdir(parents=True)
                (root / "packaging").mkdir()
                shutil.copyfile(ROOT / "scripts/ci/release-lock.py", root / "scripts/ci/release-lock.py")
                (root / "packaging/release-docs.json").write_text(json.dumps({"version": "1.1.2", "revision": "b" * 40}))
                result = subprocess.run(
                    ["bash", "-e", "-o", "pipefail", "-c", script], cwd=root, capture_output=True, text=True,
                    env=dict(os.environ, BUILD_IOS="true", ORG_GRADLE_PROJECT_releaseVersion="1.1.2",
                             GITHUB_REPOSITORY="test/FolderSpan", RELEASE_SHA="a" * 40),
                )
                self.assertEqual(result.returncode == 0, (pro, ordinary) == (1, 1), result.stdout + result.stderr)
                if (pro, ordinary) == (1, 1):
                    assets = root / "release-assets"
                    lock = json.loads((assets / "release-lock.json").read_text())
                    self.assertEqual(lock["tag"], "v1.1.2")
                    self.assertEqual(lock["commit"], "a" * 40)
                    self.assertEqual(lock["docs"]["commit"], "b" * 40)
                    self.assertIn("release-lock.json", (assets / "SHA256SUMS.txt").read_text())
                    for edition in ("pro", "no-pro"):
                        package = f"ios-{edition}-FolderSpan-0.ipa"
                        self.assertEqual((assets / package).read_bytes(), edition.encode())
                        self.assertIn(package, (assets / "SHA256SUMS.txt").read_text())
                        self.assertIn({"name": package, "sha256": hashlib.sha256(edition.encode()).hexdigest()}, lock["assets"])

    def test_application_release_rejects_a_duplicate_channel_filename(self):
        workflow = (WORKFLOWS / "build-release.yml").read_text()
        script = step_script(workflow, "Prepare release assets and checksums")
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for edition in ("pro", "no-pro"):
                for artifact, filename in (("ios", "FolderSpan.ipa"), ("linux-channel", "FolderSpan.AppImage")):
                    target = root / f"artifacts/release-{artifact}-{edition}" / filename
                    target.parent.mkdir(parents=True)
                    target.write_bytes(edition.encode())
            result = subprocess.run(
                ["bash", "-e", "-o", "pipefail", "-c", script], cwd=root, capture_output=True, text=True,
                env=dict(os.environ, BUILD_IOS="true"),
            )
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("Duplicate release asset name", result.stdout)

if __name__ == "__main__":
    unittest.main()
