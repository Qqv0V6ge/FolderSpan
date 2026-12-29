"""Test the JAR staging helper without invoking platform-specific jpackage."""
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from zipfile import ZipFile


SCRIPT = Path(__file__).resolve().parents[2] / "app/desktopApp/scripts/TrimDesktopNatives.java"
INDEX = "META-INF/nucleus/native-libraries/nucleus.window-runtime"
# Resource paths used by the five loaders, independent of the host running the tests.
TARGETS = {
    ("linux", "x64"): ("linux-x64", "linux-x86-64", "linux-x86-64", "Linux/x86_64", "amd64/libzstd-kmp.so"),
    ("linux", "arm64"): ("linux-aarch64", "linux-aarch64", "linux-aarch64", "Linux/aarch64", "aarch64/libzstd-kmp.so"),
    ("windows", "x64"): ("win32-x64", "win32-x86-64", "win32-x86-64", "Windows/x86_64", "amd64/zstd-kmp.dll"),
    ("windows", "arm64"): ("win32-aarch64", "win32-aarch64", "win32-arm64", "Windows/aarch64", "aarch64/zstd-kmp.dll"),
    ("macos", "x64"): ("darwin-x64", "darwin-x86-64", "darwin-x86-64", "Mac/x86_64", "x86_64/libzstd-kmp.dylib"),
    ("macos", "arm64"): ("darwin-aarch64", "darwin-aarch64", "darwin-aarch64", "Mac/aarch64", "aarch64/libzstd-kmp.dylib"),
}


def libraries(target):
    nucleus, jna, tray, sqlite, zstd = TARGETS[target]
    suffix = {"linux": "so", "windows": "dll", "macos": "dylib"}[target[0]]
    files = {
        f"nucleus/native/{nucleus}/window.{suffix}",
        f"com/sun/jna/{jna}/jnidispatch.{suffix}",
        f"composetray/native/{tray}/tray.{suffix}",
        f"org/sqlite/native/{sqlite}/sqlitejdbc.{suffix}",
        f"jni/{zstd}",
    }
    if target[0] == "linux":
        files.add(f"org/sqlite/native/Linux-Musl/{sqlite.split('/')[1]}/libsqlitejdbc.so")
    return files


@unittest.skipUnless(shutil.which("javac") and shutil.which("java"), "requires the packaging JDK")
class DesktopNativeJarTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        tmp = tempfile.TemporaryDirectory()
        cls.addClassCleanup(tmp.cleanup)
        cls.root = Path(tmp.name)
        subprocess.run(["javac", "--release", "17", "-d", cls.root, SCRIPT], check=True)

    def stage(self, target, *jars):
        output = self.root / "-".join(target)
        subprocess.run(["java", "-cp", self.root, "TrimDesktopNatives", *target, output, *jars],
                       check=True, timeout=30)
        return output

    def test_target_libraries_and_cross_jar_index(self):
        common = {"driver.class", "META-INF/services/java.sql.Driver", "META-INF/LICENSE",
                  "com/sun/jna/Native.class", "jni/other/libkeep.so", "nucleus/native/NOTICE"}
        files = set.union(*(libraries(t) for t in TARGETS))
        files.add("org/sqlite/native/FreeBSD/x86_64/libsqlitejdbc.so")
        windows = {t: f"nucleus/native/{n}/libEGL.dll" for t, (n, *_) in TARGETS.items() if t[0] == "windows"}
        runtime = self.root / "runtime.jar"
        angle = self.root / "angle.jar"
        with ZipFile(runtime, "w") as jar:
            for name in sorted(files | common):
                jar.writestr(name, name)
            index = sorted(n for n in files if n.startswith("nucleus/")) + list(windows.values())
            jar.writestr(INDEX, "\n".join(index) + "\n")
        with ZipFile(angle, "w") as jar:
            jar.writestr("META-INF/LICENSE", "keep")
            for name in windows.values():
                jar.writestr(name, name)
        original = runtime.read_bytes()
        for target in TARGETS:
            with self.subTest(target=target):
                output = self.stage(target, runtime, angle)
                expected = libraries(target) | common
                egl = {windows[target]} if target in windows else set()
                with ZipFile(output / runtime.name) as jar:
                    self.assertEqual(set(jar.namelist()), expected | {INDEX})
                    for name in expected:
                        self.assertEqual(jar.read(name), name.encode())
                    paths = {n for n in libraries(target) if n.startswith("nucleus/")}
                    self.assertEqual(set(jar.read(INDEX).decode().splitlines()), paths | egl)
                with ZipFile(output / angle.name) as jar:
                    self.assertEqual(set(jar.namelist()), egl | {"META-INF/LICENSE"})
                self.assertEqual(runtime.read_bytes(), original)

    def test_protected_and_unrelated_jars_are_identical(self):
        inputs = []
        for i, marker in enumerate(("META-INF/VENDOR.SF", "META-INF/VENDOR.RSA", "META-INF/INDEX.LIST", None)):
            path = self.root / f"input-{i}.jar"
            with ZipFile(path, "w") as jar:
                jar.writestr("META-INF/LICENSE", "original")
                if marker:
                    jar.writestr(marker, "protected")
                    jar.writestr("nucleus/native/win32-x64/example.dll", "binary")
            inputs.append(path)
        output = self.stage(("linux", "x64"), *inputs)
        for path in inputs:
            self.assertEqual(path.read_bytes(), (output / path.name).read_bytes())
