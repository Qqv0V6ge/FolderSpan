"""Rebuild the pinned Windows x64 Media Foundation DLL with BGRA output."""

import argparse
import hashlib
import io
import json
import locale
import os
from pathlib import Path
import shutil
import struct
import subprocess
import tarfile
import tempfile
from urllib.request import urlopen
from zipfile import ZIP_STORED, ZipFile, ZipInfo


HERE = Path(__file__).resolve().parent
LOCK = json.loads((HERE / "nucleus-media.lock.json").read_text(encoding="utf-8"))
CPP = "media-engine/src/main/native/windows/mediaplayer_windows.cpp"
SOURCE_FILES = (CPP, "media-engine/src/main/native/windows/audio_effect.h", "native-common/nucleus_jni.h", "LICENSE")
LICENSE_ENTRY = "META-INF/LICENSE-Nucleus.txt"


def sha256(data):
    return hashlib.sha256(data).hexdigest()


def verify(data, expected, label):
    actual = sha256(data)
    if actual != expected:
        raise RuntimeError(f"{label} SHA-256 mismatch: {actual}")
    return data


def read_source(supplied_archive):
    locked = LOCK["source"]
    if supplied_archive is None:
        with urlopen(locked["url"], timeout=60) as response:
            data = response.read()
    else:
        data = supplied_archive.read_bytes()
    verify(data, locked["sha256"], "Nucleus source archive")
    prefix = "Nucleus-" + locked["commit"] + "/"
    files = {}
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as source:
        for name in SOURCE_FILES:
            matches = [entry for entry in source.getmembers() if entry.name == prefix + name]
            if len(matches) != 1 or not matches[0].isfile():
                raise RuntimeError(f"Expected one regular Nucleus source entry: {name}")
            with source.extractfile(matches[0]) as entry:
                files[name] = entry.read()
    # The decoder and the shared texture must agree on the output format.
    files[CPP] = verify(
        files[CPP].replace(b"DXGI_FORMAT_R8G8B8A8_UNORM", b"DXGI_FORMAT_B8G8R8A8_UNORM"),
        locked["patchedCppSha256"], "Nucleus BGRA source",
    )
    return files


def verify_x64_dll(data):
    pe = struct.unpack_from("<I", data, 0x3C)[0] if len(data) >= 0x40 else 0
    if (data[:2] != b"MZ" or pe + 24 > len(data) or data[pe:pe + 6] != b"PE\0\0d\x86"
            or not struct.unpack_from("<H", data, pe + 22)[0] & 0x2000):
        raise RuntimeError("Rebuilt Nucleus media library is not a Windows x64 DLL")
    return data


def build_native(files, jdk, output):
    if not (jdk / "include/jni.h").is_file() or not (jdk / "include/win32/jni_md.h").is_file():
        raise RuntimeError("Building the private Windows x64 media library requires a Windows JDK with JNI headers")
    vswhere = Path(os.environ.get("ProgramFiles(x86)", r"C:\Program Files (x86)")) / "Microsoft Visual Studio/Installer/vswhere.exe"
    if not vswhere.is_file():
        raise RuntimeError("Building the private Windows x64 media library requires Visual Studio C++ Build Tools and a Windows SDK")
    installation = subprocess.check_output(
        [str(vswhere), "-latest", "-products", "*", "-requires",
         "Microsoft.VisualStudio.Component.VC.Tools.x86.x64", "-property", "installationPath", "-utf8"],
        encoding="utf-8-sig",
    ).strip()
    vcvars = Path(installation) / "VC/Auxiliary/Build/vcvars64.bat"
    if not installation or not vcvars.is_file():
        raise RuntimeError("No Visual Studio x64 C++ build tools found")

    with tempfile.TemporaryDirectory(dir=output) as temporary:
        scratch = Path(temporary)
        for name, data in files.items():
            path = scratch / name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)
        shutil.copyfile(HERE / "build.cmd", scratch / "build.cmd")
        # Discard compiler flag injection from any previously configured shell.
        env = {k: v for k, v in os.environ.items() if k.upper() not in {"CL", "_CL_", "LINK", "_LINK_"}}
        env.update(FOLDERSPAN_NUCLEUS_VCVARS=str(vcvars), FOLDERSPAN_NUCLEUS_JDK=str(jdk))
        result = subprocess.run(
            [os.environ.get("ComSpec", "cmd.exe"), "/d", "/c", "build.cmd"],
            cwd=scratch, env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
        )
        (output / "build.log").write_bytes(result.stdout)
        result.check_returncode()
        native = verify_x64_dll((scratch / "nucleus_mediaplayer.dll").read_bytes())
    build_log = result.stdout.decode(locale.getpreferredencoding(False), errors="replace")
    toolchain = dict(line.split("=", 1) for line in build_log.splitlines()
                     if line.startswith(("VCToolsVersion=", "WindowsSDKVersion=")))
    return native, {"visualStudio": installation, "jdk": str(jdk), **toolchain}


def original_media(source):
    locked = LOCK["maven"]
    name = locked["nativeEntry"]
    if source.namelist().count(name) != 1 or LICENSE_ENTRY in source.namelist():
        raise RuntimeError("Unexpected entries in the pinned JVM media JAR")
    verify(source.read(name), locked["nativeSha256"], name)
    return name


def repack(source, destination, native_entry, native, license_data):
    with ZipFile(destination, "w") as target:
        for entry in source.infolist():
            data = native if entry.filename == native_entry else source.read(entry)
            target.writestr(entry, data, compress_type=ZIP_STORED)
        target.writestr(ZipInfo(LICENSE_ENTRY), license_data)


def prepare(original, output, jdk, source_archive):
    data = verify(original.read_bytes(), LOCK["maven"]["jarSha256"], "Nucleus JVM media JAR")
    with ZipFile(io.BytesIO(data)) as source:
        name = original_media(source)
        files = read_source(source_archive)
        output.mkdir(parents=True, exist_ok=True)
        native, toolchain = build_native(files, jdk.resolve(), output)
        temporary = output / "media-engine.tmp"
        repack(source, temporary, name, native, files["LICENSE"])
        temporary.replace(output / "media-engine-jvm.jar")
    receipt = {
        "sourceCommit": LOCK["source"]["commit"],
        "sourceArchiveSha256": LOCK["source"]["sha256"],
        "patchedCppSha256": sha256(files[CPP]),
        "originalJarSha256": sha256(data),
        "nativeEntry": name,
        "builtDllSha256": sha256(native),
        "toolchain": toolchain,
    }
    (output / "verification.json").write_text(json.dumps(receipt, indent=2) + "\n", encoding="utf-8")
    print(f"Nucleus Windows x64 media DLL SHA-256: {receipt['builtDllSha256']}")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("original", type=Path)
    parser.add_argument("output", type=Path)
    parser.add_argument("--jdk", type=Path, required=True)
    parser.add_argument("--source-archive", type=Path)
    args = parser.parse_args()
    prepare(args.original, args.output, args.jdk, args.source_archive)
