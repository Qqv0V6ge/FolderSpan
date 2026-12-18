import os
from pathlib import Path
import re
import subprocess
import tempfile
import textwrap
import unittest

from test_platform_selection_workflows import workflow_matrices


ROOT = Path(__file__).resolve().parents[2]
WORKFLOWS = ROOT / ".github" / "workflows"


class SinglePackageWorkflowsTest(unittest.TestCase):
    def test_pro_desktop_toolchain(self):
        for name in ("shared-quality", "build-preview", "build-release"):
            workflow = (WORKFLOWS / f"{name}.yml").read_text()
            desktop = workflow if name == "shared-quality" else workflow.split("\n  desktop:", 1)[1]
            self.assertIn('java-version: "21"', desktop)
            self.assertIn("if: runner.os == 'Windows' && matrix.edition == 'pro'", desktop)
            self.assertIn("run: ./scripts/ci/setup-quickjs-zig.ps1", desktop)
        self.assertTrue((WORKFLOWS.parents[1] / "scripts/ci/setup-quickjs-zig.ps1").is_file())

    def test_macos_quality_runner_is_independent_of_packaging(self):
        workflow = (WORKFLOWS / "shared-quality.yml").read_text()
        self.assertIn("runs-on: ${{ matrix.platform.os }}", workflow)
        self.assertIn(
            "- os: ${{ vars.FOLDERSPAN_MACOS_TEST_ARCH == 'arm64' && 'macos-15' || 'macos-15-intel' }}\n"
            "            label: macos",
            workflow,
        )
        self.assertIn("swift test --package-path app/desktopApp/installer", workflow)
        for name in ("build-preview", "build-release"):
            self.assertNotIn("FOLDERSPAN_MACOS_TEST_ARCH", (WORKFLOWS / f"{name}.yml").read_text())

    def test_mac_keychain_restored_when_jvm_tests_fail(self):
        workflow = (WORKFLOWS / "shared-quality.yml").read_text()
        section = workflow.split("      - name: Run JVM tests on Linux and macOS", 1)[1]
        script = textwrap.dedent(section.split("        run: |", 1)[1].split("\n      - name:", 1)[0])
        with tempfile.TemporaryDirectory() as tmp:
            mock = """security() {
                if [[ "$*" == "default-keychain -d user" ]]; then
                    echo '    "/tmp/previous keychain"'
                else
                    echo "$1 ${!#}" >> calls
                fi
            }
            """
            gradle = Path(tmp) / "gradlew"
            gradle.write_text("#!/bin/bash\necho test >> calls\nexit 7\n")
            gradle.chmod(0o755)
            result = subprocess.run(["bash", "-e", "-c", mock + script], cwd=tmp,
                                    env=dict(os.environ, RUNNER_OS="macOS", RUNNER_TEMP=tmp,
                                             ORG_GRADLE_PROJECT_includeProMain="true"))
            self.assertEqual(result.returncode, 7)
            keychain = f"{tmp}/folderspan-test.keychain-db"
            self.assertEqual((Path(tmp) / "calls").read_text().splitlines()[-5:], [
                f"unlock-keychain {keychain}", f"default-keychain {keychain}", "test",
                "default-keychain /tmp/previous keychain", f"delete-keychain {keychain}",
            ])

    def test_graphics_inputs_are_checked_before_jvm_tests(self):
        quality = (WORKFLOWS / "shared-quality.yml").read_text()
        before_jvm = quality.split("      - name: Run JVM tests on Linux and macOS", 1)[0]
        check = before_jvm.split("      - name: Check plugin graphics inputs and configuration cache", 1)[1]
        self.assertIn("runner.os == 'Linux' && matrix.edition == 'pro'", check)
        self.assertIn("--configuration-cache --configuration-cache-problems=fail", check)
        for task in ("prepareGraphicsNestedArrayCarriers", "prepareGraphicsAndroidPathIteratorLifetime",
                     "prepareGraphicsAndroidNestedArrayModule", "preparePluginSkikoRuntimeJs",
                     "preparePluginSkikoRuntimeWasmJs"):
            self.assertIn(task, check)

    def test_pro_compilation_limits(self):
        quality = (WORKFLOWS / "shared-quality.yml").read_text()
        self.assertEqual(quality.count("--max-workers=1"), 3)
        self.assertEqual(quality.count("-Pkotlin.daemon.jvmargs=-Xmx6g"), 2)
        for name in ("build-preview.yml", "build-release.yml"):
            self.assertNotIn("-Pkotlin.daemon.jvmargs=-Xmx2g", (WORKFLOWS / name).read_text())

    def test_private_checkouts_preserve_contract_bytes_on_windows(self):
        action = (WORKFLOWS.parent / "actions/checkout-private-sources/action.yml").read_text()
        cases = (
            ("Check out Pro sources", "plugin_docs_markdown_contract.json", b'{\n  "pages": []\n}\n'),
            ("Check out pinned plugin sources", "types.ts", b"type Blend =\n  | 'src'\n  | 'dst'\n"),
        )
        for step_name, filename, original in cases:
            with self.subTest(step=step_name), tempfile.TemporaryDirectory() as tmp:
                step = action.split(f"name: {step_name}", 1)[1].split("uses:", 1)[0]
                config = dict(re.findall(r' (GIT_CONFIG_\w+): "?([^"\s]+)', step))

                def git(*args, **env):
                    return subprocess.check_output(["git", *args], cwd=tmp, env={**os.environ, **env})

                git("init", "-q")
                git("config", "core.autocrlf", "true")
                source = Path(tmp) / filename
                source.write_bytes(original)
                git("-c", "core.autocrlf=false", "add", filename)
                source.unlink()
                git("checkout-index", filename, **config)
                self.assertEqual(source.read_bytes(), original)

    def test_jvm_workflows_collect_independent_failures(self):
        workflow = (WORKFLOWS / "shared-quality.yml").read_text()
        for launcher in ("./gradlew ", ".\\gradlew.bat "):
            command = next(line for line in workflow.splitlines() if launcher in line)
            self.assertIn("--continue", command)

    def test_build_and_quality_matrices_only_include_pro(self):
        paths = [
            path for path in WORKFLOWS.glob("build-*.yml") if path.name != "build-release.yml"
        ] + [WORKFLOWS / "shared-quality.yml"]
        for path in paths:
            with self.subTest(workflow=path.name):
                text = path.read_text()
                editions = re.findall(r"^\s+edition: \[([^\]]+)\]$", text, re.M)
                self.assertTrue(editions)
                self.assertTrue(all(value.strip() == "pro" for value in editions), editions)
                self.assertNotIn("packageDistributionForCurrentOS", text)
                self.assertNotIn("packageReleaseDistributionForCurrentOS", text)
                self.assertNotIn("Build Flatpak", text)

    def test_each_platform_selects_matching_packaging_tasks_and_outputs(self):
        entries = []
        for path in WORKFLOWS.glob("build-*.yml"):
            if path.name != "build-release.yml":
                entries.extend(dict(entry, workflow=path.name) for entry in self.read_static_package_entries(path))

        self.assertEqual(len(entries), 6)
        for entry in entries:
            label, output, task = entry["label"], entry["paths"], entry["tasks"]
            with self.subTest(platform=label, output=output):
                module = re.search(r":app:(desktopApp):", task).group(1)
                mode = "Release" if "/main-release/" in output else ""
                if label.startswith("linux-"):
                    selected = [(f"package{mode}TarGz", ".tar.gz")]
                elif label == "windows-x64":
                    selected = [(f"package{mode}Msi", ".msi")]
                elif label == "windows-arm64":
                    selected = [(f"create{mode}Distributable", ".zip")]
                elif label.startswith("macos-"):
                    selected = [(f"package{mode}Dmg", ".dmg")]
                else:
                    self.fail(f"未指定打包策略的平台：{label}")
                self.assertEqual(task.split(), [f":app:{module}:{name}" for name, _ in selected])
                outputs = output.splitlines()
                self.assertEqual(len(outputs), len(selected))
                for pattern, (_, extension) in zip(outputs, selected):
                    self.assertTrue(pattern.startswith(f"app/{module}/build/compose/binaries/"))
                    self.assertTrue(pattern.endswith(extension))

    @staticmethod
    def read_static_package_entries(path):
        for group, entries in workflow_matrices(path).items():
            if group != "web":
                yield from entries

    def test_previews_only_dispatch_manually(self):
        for file_name in ("build-preview.yml",):
            workflow = (WORKFLOWS / file_name).read_text()
            trigger = workflow.split("\non:\n", 1)[1].split("\npermissions:", 1)[0]
            self.assertEqual(re.findall(r"^  ([\w-]+):", trigger, re.M), ["workflow_dispatch"])

    def test_upload_guard_accepts_one_package_and_rejects_missing_or_duplicate_files(self):
        guards = 0
        for path in WORKFLOWS.glob("build-*.yml"):
            blocks = re.findall(
                r"^      - name: Verify single platform package\n.*?        run: \|\n"
                r"(.*?)(?=^      - |^  [\w-]+:|\Z)",
                path.read_text(), re.M | re.S,
            )
            for block in blocks:
                script = textwrap.dedent(block)
                with tempfile.TemporaryDirectory() as directory:
                    root = Path(directory)
                    for count in range(3):
                        if count:
                            (root / f"package {count}.pkg").touch()
                        result = subprocess.run(
                            ["bash", "-e", "-o", "pipefail", "-c", script],
                            env=dict(os.environ, PACKAGE_PATH=str(root / "*.pkg")),
                            capture_output=True, text=True,
                        )
                        with self.subTest(workflow=path.name, packages=count):
                            self.assertEqual(result.returncode == 0, count == 1, result.stdout + result.stderr)
                guards += 1
        self.assertEqual(guards, 1)

    def test_apple_store_builds_default_to_pro_and_only_pro_fetches_the_submodule(self):
        release = (WORKFLOWS / "build-release.yml").read_text()
        if "APPLE_STORE_EDITION:" in release:
            self.assertIn("APPLE_STORE_EDITION: pro", release)
            self.assertNotIn("vars.APPLE_STORE_EDITION", release)
        for path in WORKFLOWS.glob("apple-store-*.yml"):
            text = path.read_text()
            self.assertEqual(path.name, "apple-store-pro.yml")
            edition_check = "${{ (inputs.edition || 'pro') == 'pro' }}"
            self.assertIn("default: pro", text)
            self.assertIn(f"ORG_GRADLE_PROJECT_includeProMain: {edition_check}", text)
            self.assertIn(f"if: {edition_check}\n        uses: ./.github/actions/checkout-private-sources", text)
            self.assertIn("secrets.PLUGIN_REPOSITORY_TOKEN", text)
            self.assertIn("secrets.PROMAIN_REPOSITORY_TOKEN", text)


if __name__ == "__main__":
    unittest.main()
