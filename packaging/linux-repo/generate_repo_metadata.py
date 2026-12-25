#!/usr/bin/env python3
"""Generate static APT (DEB) and RPM repository layouts from FolderSpan Pro release packages."""

import argparse
from pathlib import Path
import shutil
import subprocess
import sys


REPO_URL_DEFAULT = "https://folderspan.com/linux-repo"


def run(command, cwd=None, stdout=None):
    subprocess.run(command, cwd=cwd, stdout=stdout, check=True)


def build_apt(packages_dir: Path, output_dir: Path, suite: str, component: str, gpg_key: str | None):
    debs = sorted(packages_dir.glob("desktop-linux-*-pro-*.deb"))
    if not debs:
        raise RuntimeError(f"No Pro .deb packages found in {packages_dir}")

    pool_dir = output_dir / "apt" / "pool" / component / "f" / "folderspan"
    pool_dir.mkdir(parents=True, exist_ok=True)
    for deb in debs:
        shutil.copy2(deb, pool_dir / deb.name)

    apt_root = output_dir / "apt"
    dist_dir = apt_root / "dists" / suite
    for arch in ("amd64", "arm64"):
        binary_dir = dist_dir / component / f"binary-{arch}"
        binary_dir.mkdir(parents=True, exist_ok=True)
        packages_file = binary_dir / "Packages"
        with packages_file.open("wb") as stream:
            run(["dpkg-scanpackages", "--arch", arch, "pool"], cwd=apt_root, stdout=stream)
        run(["gzip", "-kf9", str(packages_file)])

    release_file = dist_dir / "Release"
    with release_file.open("wb") as stream:
        run(
            [
                "apt-ftparchive",
                "-o", "APT::FTPArchive::Release::Origin=FolderSpan",
                "-o", "APT::FTPArchive::Release::Label=FolderSpan",
                "-o", f"APT::FTPArchive::Release::Suite={suite}",
                "-o", f"APT::FTPArchive::Release::Codename={suite}",
                "-o", "APT::FTPArchive::Release::Architectures=amd64 arm64",
                "-o", f"APT::FTPArchive::Release::Components={component}",
                "release",
                str(dist_dir),
            ],
            stdout=stream,
        )

    if gpg_key:
        run(["gpg", "--batch", "--yes", "-u", gpg_key, "-abs", "-o", str(dist_dir / "Release.gpg"), str(release_file)])
        run(["gpg", "--batch", "--yes", "-u", gpg_key, "--clearsign", "-o", str(dist_dir / "InRelease"), str(release_file)])


def build_rpm(packages_dir: Path, output_dir: Path, gpg_key: str | None):
    rpms = sorted(packages_dir.glob("desktop-linux-*-pro-*.rpm"))
    if not rpms:
        raise RuntimeError(f"No Pro .rpm packages found in {packages_dir}")

    rpm_root = output_dir / "rpm"
    for arch_tag, repo_arch in (("x64", "x86_64"), ("arm64", "aarch64")):
        arch_dir = rpm_root / repo_arch
        arch_dir.mkdir(parents=True, exist_ok=True)
        matched = [p for p in rpms if f"desktop-linux-{arch_tag}-pro-" in p.name]
        for rpm in matched:
            shutil.copy2(rpm, arch_dir / rpm.name)
        if matched:
            run(["createrepo_c", str(arch_dir)])
            if gpg_key:
                repomd = arch_dir / "repodata" / "repomd.xml"
                run(["gpg", "--batch", "--yes", "-u", gpg_key, "--detach-sign", "--armor", "-o", f"{repomd}.asc", str(repomd)])


def write_client_templates(output_dir: Path, base_url: str, suite: str, component: str):
    base_url = base_url.rstrip("/")
    (output_dir / "folderspan.sources").write_text(
        f"Types: deb\n"
        f"URIs: {base_url}/apt\n"
        f"Suites: {suite}\n"
        f"Components: {component}\n"
        f"Signed-By: /usr/share/keyrings/folderspan-archive-keyring.gpg\n",
        encoding="utf-8",
    )
    (output_dir / "folderspan.repo").write_text(
        f"[folderspan]\n"
        f"name=FolderSpan Pro Repository\n"
        f"baseurl={base_url}/rpm/$basearch\n"
        f"enabled=1\n"
        f"gpgcheck=1\n"
        f"repo_gpgcheck=1\n"
        f"gpgkey={base_url}/folderspan-archive-keyring.asc\n",
        encoding="utf-8",
    )


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--packages-dir", required=True, type=Path, help="Directory containing Pro .deb/.rpm assets")
    parser.add_argument("--output-dir", required=True, type=Path, help="Target static repository root")
    parser.add_argument("--base-url", default=REPO_URL_DEFAULT, help="Public HTTPS base URL for client templates")
    parser.add_argument("--suite", default="stable", help="APT suite/codename (default: stable)")
    parser.add_argument("--component", default="main", help="APT component (default: main)")
    parser.add_argument("--gpg-key", default=None, help="Optional GPG key ID/fingerprint for signing Release and repomd.xml")
    parser.add_argument("--only", choices=("all", "apt", "rpm", "templates"), default="all")
    args = parser.parse_args()

    args.output_dir.mkdir(parents=True, exist_ok=True)
    if args.only in ("all", "apt"):
        build_apt(args.packages_dir, args.output_dir, args.suite, args.component, args.gpg_key)
    if args.only in ("all", "rpm"):
        build_rpm(args.packages_dir, args.output_dir, args.gpg_key)
    if args.only in ("all", "templates"):
        write_client_templates(args.output_dir, args.base_url, args.suite, args.component)


if __name__ == "__main__":
    try:
        main()
    except Exception as exc:
        sys.exit(f"linux-repo: {exc}")
