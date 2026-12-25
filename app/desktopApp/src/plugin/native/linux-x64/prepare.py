"""Replace only the pinned upstream Linux x64 media library, not the JVM or other payloads."""

import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
from urllib.request import urlopen
from zipfile import ZIP_STORED, ZipFile, ZipInfo


HERE = Path(__file__).resolve().parent
LOCK = json.loads((HERE / "nucleus-media.lock.json").read_text())


def verify(data, sha256, label):
    actual = hashlib.sha256(data).hexdigest()
    if actual != sha256:
        raise RuntimeError(f"{label} SHA-256 mismatch: {actual}")
    return data


def build_native(output):
    lock = LOCK["build"]
    patch = HERE / "nucleus-3.0.4-egl.patch"
    builder = HERE / "build-in-ubuntu.sh"
    verify(patch.read_bytes(), lock["patchSha256"], patch.name)
    verify(builder.read_bytes(), lock["recipeSha256"], builder.name)
    # A verified build can be reused without re-fetching the pinned toolchain.
    cached = output / "libnucleus_mediaplayer.so"
    if cached.exists():
        return verify(cached.read_bytes(), lock["nativeSha256"], cached.name)

    engine = shutil.which("podman") or shutil.which("docker")
    if engine is None:
        raise RuntimeError("Building the private Linux x64 media library requires Podman or Docker")
    with tempfile.TemporaryDirectory(dir=output) as scratch:
        scratch = Path(scratch)
        source = scratch / "source"
        source.mkdir()
        archive = scratch / "source.tar.gz"
        with urlopen(LOCK["source"]["url"], timeout=60) as response:
            archive.write_bytes(verify(response.read(), LOCK["source"]["sha256"], "Nucleus source"))
        subprocess.run(["tar", "-xzf", archive, "--strip-components=1", "-C", source], check=True)
        subprocess.run(["patch", "-p1", "--fuzz=0", "--batch", "--forward", "-i", patch], cwd=source, check=True)

        podman = Path(engine).name == "podman"
        command = [engine, *(["--tmpdir", str(scratch)] if podman else []),
                   "run", "--rm", "--platform=linux/amd64"]
        if podman:
            command += ["--security-opt", "label=disable"]
        command += ["-v", f"{source}:/src:ro", "-v", f"{builder}:/build.sh:ro",
                    "-v", "/etc/ssl/certs/ca-certificates.crt:/host-ca.pem:ro",
                    lock["image"], "bash", "/build.sh", lock["ubuntuSnapshot"]]
        native = verify(subprocess.check_output(command, env={**os.environ, "TMPDIR": str(scratch)}),
                        lock["nativeSha256"], "rebuilt Nucleus Linux x64 native library")
        cached.write_bytes(native)
        return native


def repack(original, output):
    locked_jar = LOCK["maven"]
    verify(original.read_bytes(), locked_jar["jarSha256"], original.name)
    native_entry = locked_jar["linuxX64Entry"]
    output.mkdir(parents=True, exist_ok=True)
    with ZipFile(original) as source:
        if source.namelist().count(native_entry) != 1:
            raise RuntimeError("Pinned JVM media JAR lacks a unique Linux x64 native entry")
        verify(source.read(native_entry), locked_jar["originalNativeSha256"], native_entry)
        native = build_native(output)
        temporary = output / "media-engine.tmp"
        with ZipFile(temporary, "w") as target:
            for entry in source.infolist():
                target.writestr(entry, native if entry.filename == native_entry else source.read(entry),
                                compress_type=ZIP_STORED)
            target.writestr(ZipInfo("META-INF/LICENSE-Nucleus.txt"), (HERE / "LICENSE-Nucleus.txt").read_bytes())
        temporary.replace(output / "media-engine-jvm.jar")


if __name__ == "__main__":
    repack(*map(Path, sys.argv[1:]))
