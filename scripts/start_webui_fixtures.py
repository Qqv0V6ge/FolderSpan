#!/usr/bin/env python3
"""Start two disposable FolderSpanHeadless hosts and a static Web site.

Arguments: folderspan-headless web-distribution-dir output-dir
Writes fixtures.json and private per-host secret.txt. Stop with Ctrl+C.
"""
import json
import os
import re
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
            child = subprocess.Popen(args, cwd=directory, stdout=stream, stderr=subprocess.STDOUT, env=env)
        children.append(child)
        return child

    def interrupted(*_):
        raise KeyboardInterrupt

    signal.signal(signal.SIGTERM, interrupted)
    try:
        site_port = free_port()
        site_url = f"http://127.0.0.1:{site_port}"
        site = start([sys.executable, "-m", "http.server", str(site_port), "--bind", "127.0.0.1", "--directory", str(distribution)],
                     output, output / "site.log")
        deadline = time.monotonic() + 10
        while True:
            if site.poll() is not None or time.monotonic() >= deadline:
                raise RuntimeError("Static fixture failed; inspect site.log")
            try:
                with urllib.request.urlopen(site_url, timeout=1):
                    break
            except OSError:
                time.sleep(0.1)
        runtime_env = {**os.environ, "FOLDERSPAN_WEB_UI_ALLOWED_ORIGINS": site_url}
        for label in ("a", "b"):
            directory = output / label
            (directory / "home").mkdir(parents=True)
            (directory / "home/alpha.txt").write_text(label + ": alpha")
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
                startup = re.search(r"^FolderSpanHeadless v(\d+): (http://127\.0\.0\.1:\d+) and ", log.read_text(), re.M)
                if startup is None:
                    time.sleep(0.1)
                    continue
                version, url = int(startup[1]), startup[2]
                try:
                    with urllib.request.urlopen(url + "/api/web-ui/bootstrap", timeout=1) as reply:
                        if json.load(reply) == {"mode": "attached", "protocolVersion": version, "transport": "websocket"}:
                            break
                except (OSError, ValueError):
                    time.sleep(0.1)
            secret = re.search(r"^Web UI key \(shown once\): (fwui_[A-Za-z0-9_]+)$", log.read_text(), re.M)
            if secret is None:
                raise RuntimeError("Disposable Runtime did not generate its credential")
            secret_file = directory / "secret.txt"
            secret_file.touch(mode=0o600)
            secret_file.write_text(secret[1])
            device_port = free_device_port()
            runtimes.append({"url": url, "protocolVersion": version, "directory": str(directory), "pid": child.pid,
                             "devicePort": device_port, "sharePort": free_port(), "mcpPort": free_port()})
        fixtures = {"site": {"url": site_url, "pid": site.pid}, "runtimes": runtimes}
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
