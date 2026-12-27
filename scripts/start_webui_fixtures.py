#!/usr/bin/env python3
"""Start two disposable FolderSpanHeadless HTTPS hosts serving the Web UI.

Arguments: folderspan-headless web-distribution-dir output-dir
Writes fixtures.json and private per-host secret.txt. Stop with Ctrl+C.
"""
import hashlib
import json
import os
import re
import secrets
import signal
import socket
import subprocess
import sys
import time
import urllib.request
from pathlib import Path


def free_port():
    with socket.socket() as sock:
        sock.bind(("127.0.0.1", 0))
        return sock.getsockname()[1]


def free_device_port():
    while True:
        with socket.socket() as session, socket.socket() as approval:
            session.bind(("127.0.0.1", 0))
            port = session.getsockname()[1]
            if port > 65533:
                continue
            try:
                approval.bind(("127.0.0.1", port + 2))
                return port
            except OSError:
                continue


def main():
    if len(sys.argv) != 4:
        raise SystemExit(__doc__)
    if sys.platform not in ("linux", "darwin"):
        raise SystemExit("The fixture launcher requires an isolated HOME on Linux or macOS")
    binary, distribution, output = map(lambda item: Path(item).resolve(), sys.argv[1:])
    distribution = distribution.resolve(strict=True)
    if not binary.is_file() or not os.access(binary, os.X_OK):
        raise SystemExit(f"FolderSpanHeadless binary is not executable: {binary}")
    if not (distribution / "index.html").is_file():
        raise SystemExit(f"Web distribution has no index.html: {distribution}")
    os.umask(0o077)
    output.mkdir(parents=True, exist_ok=False)
    children = []
    runtimes = []

    def start(args, directory, log, env=None):
        log.touch(mode=0o600)
        with log.open("w") as stream:
            child = subprocess.Popen(args, cwd=directory, stdin=subprocess.DEVNULL, stdout=stream, stderr=subprocess.STDOUT, env=env)
        children.append(child)
        return child

    def interrupted(*_):
        raise KeyboardInterrupt

    signal.signal(signal.SIGTERM, interrupted)
    try:
        runtime_env = {**os.environ, "FOLDERSPAN_WEB_UI_ALLOWED_ORIGINS": ""}
        for label in ("a", "b"):
            directory = output / label
            (directory / "home").mkdir(parents=True)
            (directory / "home/alpha.txt").write_text(label + ": alpha")
            # The non-interactive host requires a pre-provisioned key. Limit it to this fixture.
            secret = "fwui_" + secrets.token_hex(32)
            (directory / "secret.txt").write_text(secret)
            data = directory / "data"
            data.mkdir()
            credential = {
                "id": secrets.token_hex(16), "name": "Browser fixture",
                "access": {"mode": "scoped", "features": ["storage", "devices", "shares", "mcp", "outbound_http"],
                           "directories": [{"path": str(directory / "home"), "write": True}]},
                "digest": list(hashlib.sha256(secret.encode()).digest()),
            }
            (data / "web-ui-key.sha256").write_text(json.dumps({"version": 1, "keys": [credential]}))
            log = directory / "runtime.log"
            child = start(
                [str(binary), "--data-dir", str(directory / "data"),
                 "--web-root", str(distribution), "--bind-address", "127.0.0.1", "--port", "0"],
                directory, log,
                env={**runtime_env, "HOME": str(directory / "home"), "XDG_DATA_HOME": str(directory / "xdg")},
            )
            deadline = time.monotonic() + 45
            while True:
                if child.poll() is not None or time.monotonic() >= deadline:
                    raise RuntimeError(f"Runtime {label} failed; inspect its private runtime.log")
                startup = re.search(r"^FolderSpanHeadless v[^:]+: http://127\.0\.0\.1:(\d+) and "
                                    r"https://127\.0\.0\.1:\1 \(protocol v(\d+)\)", log.read_text(), re.M)
                if startup is None:
                    time.sleep(0.1)
                    continue
                url, version = f"http://127.0.0.1:{startup[1]}", int(startup[2])
                try:
                    with urllib.request.urlopen(url + "/api/web-ui/bootstrap", timeout=1) as reply:
                        if json.load(reply) == {"mode": "attached", "protocolVersion": version, "transport": "websocket"}:
                            break
                except (OSError, ValueError):
                    time.sleep(0.1)
            device_port = free_device_port()
            runtimes.append({"url": url.replace("http:", "https:"), "protocolVersion": version, "directory": str(directory), "pid": child.pid,
                             "devicePort": device_port, "sharePort": free_port(), "mcpPort": free_port()})
        fixtures = {"runtimes": runtimes}
        (output / "fixtures.json").write_text(json.dumps(fixtures, indent=2))
        print(str(output / "fixtures.json"), flush=True)
        while True:
            time.sleep(1)
    except KeyboardInterrupt:
        pass
    finally:
        for child in children:
            if child.poll() is None:
                child.send_signal(signal.SIGINT)
        for child in children:
            try:
                child.wait(timeout=10)
            except subprocess.TimeoutExpired:
                child.terminate()
                try:
                    child.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    child.kill()
                    child.wait()
        print("Fixture processes exited", flush=True)


if __name__ == "__main__":
    main()
