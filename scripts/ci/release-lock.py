"""Record the documentation revision and exact assets of a client release."""

import hashlib
import json
from pathlib import Path
import re
import sys


def revision(value):
    if not isinstance(value, str) or not re.fullmatch(r"[0-9a-f]{40}", value):
        raise ValueError("Expected a full Git commit SHA")
    return value


def documentation(version):
    data = json.loads(Path("packaging/release-docs.json").read_text(encoding="utf-8"))
    if data["version"] != version:
        raise ValueError(f"Documentation revision is missing for version {version}")
    return revision(data["revision"])


def main():
    command, version, *args = sys.argv[1:]
    if not re.fullmatch(r"(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)", version):
        raise ValueError(f"Invalid release version: {version}")
    docs_revision = documentation(version)
    if command == "docs" and not args:
        print(docs_revision)
        return
    if command != "write" or len(args) != 3:
        raise ValueError("Usage: release-lock.py docs VERSION | write VERSION REPOSITORY COMMIT ASSET_DIRECTORY")

    repository, commit, directory = args
    directory = Path(directory)
    assets = []
    for asset in sorted(directory.iterdir()):
        if asset.is_file() and asset.name not in {"release-lock.json", "SHA256SUMS.txt"}:
            with asset.open("rb") as stream:
                assets.append({"name": asset.name, "sha256": hashlib.file_digest(stream, "sha256").hexdigest()})
    if not assets:
        raise ValueError("No release assets to record")
    lock = {
        "product": "client",
        "version": version,
        "repository": repository,
        "tag": f"v{version}",
        "commit": revision(commit),
        "docs": {"repository": "Qqv0V6ge/file-manager-docs", "commit": docs_revision},
        "assets": assets,
    }
    (directory / "release-lock.json").write_text(json.dumps(lock, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    try:
        main()
    except (KeyError, OSError, ValueError) as error:
        sys.exit(f"Client release: {error}")
