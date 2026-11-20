#!/usr/bin/env python3
"""Explicit disposable-instance qualification; a false result is evidence, not an enabled provider capability."""
import argparse
import base64
import concurrent.futures
import json
import os
from pathlib import Path
import threading
import urllib.error
import urllib.parse
import urllib.request
import uuid


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--run-disposable-qualification", action="store_true", required=True)
    args = parser.parse_args()
    if not args.run_disposable_qualification:
        raise RuntimeError("Explicit disposable qualification opt-in is required")
    credentials = Path(os.environ["FOLDERSPAN_NEXTCLOUD_TEST_CONFIG"])
    if credentials.stat().st_mode & 0o077:
        raise RuntimeError("Qualification credentials must be private to their owner")
    secrets = json.loads(credentials.read_text())
    server = os.environ["FOLDERSPAN_NEXTCLOUD_TEST_URL"].rstrip("/")
    parsed = urllib.parse.urlsplit(server)
    if parsed.scheme != "http" or parsed.hostname != "127.0.0.1" or parsed.username or parsed.password or parsed.path:
        raise RuntimeError("Qualification requires the dedicated loopback disposable HTTP instance")
    root = server + "/remote.php/dav/files/" + urllib.parse.quote(secrets["username"], safe="") + "/folderspan-qualification-" + str(uuid.uuid4())
    authorization = "Basic " + base64.b64encode((secrets["username"] + ":" + secrets["password"]).encode()).decode()

    def request(method, url, data=None, conditions=None):
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        headers = {"Authorization": authorization}
        headers.update(conditions or {})
        try:
            with opener.open(urllib.request.Request(url, data=data, headers=headers, method=method), timeout=20) as response:
                return response.status, response.headers.get("ETag"), response.read()
        except urllib.error.HTTPError as error:
            with error:
                return error.code, error.headers.get("ETag"), error.read()

    owned = False
    trials = []
    try:
        if request("MKCOL", root)[0] != 201:
            raise RuntimeError("Owned qualification directory could not be created")
        owned = True
        for trial in range(8):
            target = root + "/probe-" + str(trial)
            code, revision, _ = request("PUT", target, b'{"value":0}', {"If-None-Match": "*"})
            if code != 201 or not revision:
                raise RuntimeError("Qualification initial object lacks a native revision")
            create_status = request("PUT", target, b'{"value":99}', {"If-None-Match": "*"})[0]
            gate = threading.Barrier(2)

            def writer(value):
                gate.wait()
                return request("PUT", target, ('{"value":' + str(value) + '}').encode(), {"If-Match": revision})[0]

            with concurrent.futures.ThreadPoolExecutor(max_workers=2) as pool:
                statuses = list(pool.map(writer, [1, 2]))
            # This script preserves raw evidence; locks/rejected writes are never counted as successful CAS qualification.
            success = sum(200 <= status < 300 for status in statuses)
            stale_status = request("PUT", target, b'{"value":99}', {"If-Match": revision})[0]
            trials.append({"create_rejected": create_status == 412, "concurrent_statuses": statuses,
                           "stale_rejected": stale_status == 412,
                           "qualified": create_status == 412 and success == 1 and 412 in statuses and stale_status == 412})
        print(json.dumps({"qualified": all(trial["qualified"] for trial in trials), "trials": trials}, separators=(",", ":")))
    finally:
        if owned and not 200 <= request("DELETE", root)[0] < 300:
            raise RuntimeError("Owned qualification directory cleanup failed")


if __name__ == "__main__":
    try:
        main()
    except Exception:
        raise SystemExit("Disposable qualification failed; credentials, tokens and response bodies are not printed")
