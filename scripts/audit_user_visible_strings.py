#!/usr/bin/env python3
"""Fail when production Kotlin code contains unclassified Chinese literals.

The application keeps a small number of Chinese literals intentionally for
legacy payload matching, protocol/template compatibility, internal diagnostics,
and raw errors that are converted to localized resources before display. Those
categories are reported separately instead of being treated as translatable UI.
"""

from __future__ import annotations

import re
from collections import Counter
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
SOURCE_ROOTS = (ROOT / "app", ROOT / "core/src", ROOT / "proMain/kotlin")

EXCLUDED_PATH_PARTS = {
    "build",
    "generated",
    "commonTest",
    "androidUnitTest",
    "androidInstrumentedTest",
    "jvmTest",
    "iosTest",
    "jsTest",
    "wasmJsTest",
}

CHINESE_LITERAL = re.compile(
    r'"(?:\\.|[^"\\\r\n])*[\u3400-\u9fff](?:\\.|[^"\\\r\n])*"'
)
DIAGNOSTIC_MARKERS = (
    "LogKit.",
    "Napier.",
    "println(",
    "print(",
    "logger.",
    "Logger.",
)
EXTERNAL_OR_LEGACY_MATCH_MARKERS = (
    ".contains(",
    ".startsWith(",
    ".endsWith(",
    " == ",
    " != ",
    "Regex(",
    "matchEntire(",
)
ERROR_FALLBACK_MARKERS = (
    "Exception(",
    "Result.failure(",
    "throw ",
    "error(",
    "require(",
    "check(",
)
LEGACY_COMPATIBILITY_FILES = {
    "LocalizedMessage.kt",
    "TaskDisplaySupport.kt",
    "TaskFailureSupport.kt",
    "TaskModel.kt",
    "TaskProgressSupport.kt",
}

TASK_DISPLAY_BOUNDARY_FILES = {
    "FileInfo.kt",
    "Device.kt",
    "Network.kt",
    "FileOperationIgnoreResolver.kt",
    "FilePasteTaskExecutor.kt",
    "FileRuntimeTaskExecutor.kt",
    "FileStateBasicOperations.kt",
    "FileStateCopyCoordinator.kt",
    "FileStateDirectoryCollector.kt",
    "FileStateEntryReader.kt",
    "FileStateWebRtcBrowserZipDownloader.kt",
    "SyncEndpointFileOperations.kt",
    "SyncState.kt",
    "TaskFileTransferRecovery.kt",
}

DIRECT_USER_VISIBLE_MARKERS = (
    "Text(",
    "BasicText(",
    "showSnackbar(",
    "contentDescription =",
    "placeholder =",
    "title =",
    "message =",
    "description =",
    "category =",
    "label =",
    "errorText =",
)


def is_production_kotlin(path: Path) -> bool:
    relative_parts = path.relative_to(ROOT).parts
    if any(part in EXCLUDED_PATH_PARTS for part in relative_parts):
        return False
    return not path.name.endswith("Test.kt")


def classify(path: Path, line: str) -> str | None:
    stripped = line.lstrip()
    if stripped.startswith("//") or stripped.startswith("*"):
        return "comment"
    if path.name.endswith("Preview.kt"):
        return "preview-fixture"
    if "/service/http/server/templates/" in path.as_posix():
        return "browser-localized-web-template"
    if path.name == "ShareHistoryStore.kt" and "label =" in line:
        return "stable-storage-label"
    if path.name == "ShareHistoryStore.kt" and '"分享历史"' in line:
        return "stable-storage-label"
    if path.name in LEGACY_COMPATIBILITY_FILES:
        return "legacy-payload-compatibility"
    if path.name in TASK_DISPLAY_BOUNDARY_FILES:
        return "task-internal-or-protocol-text"
    if "/editor/" in path.as_posix():
        return "editor-internal-error"
    if "/service/webrtc/" in path.as_posix():
        return "webrtc-protocol-or-diagnostic"
    if "/service/http/server/linkshare/" in path.as_posix():
        return "browser-localized-link-share-response"
    if "/service/http/client/" in path.as_posix():
        return "task-internal-or-protocol-text"
    if path.name in {
        "NetworkAccess.kt",
        "DeviceCopyUnsupportedException.kt",
        "NetworkUnsupportedException.kt",
        "DeviceBookmarkService.kt",
        "DevicePathService.kt",
    }:
        return "domain-error-fallback"
    if "/serverRouteMain/kotlin/com/folderspan/routes/" in path.as_posix():
        return "remote-protocol-error"
    if any(marker in line for marker in DIRECT_USER_VISIBLE_MARKERS):
        return None
    if any(marker in line for marker in DIAGNOSTIC_MARKERS):
        return "diagnostic"
    if path.name == "TaskRuntimePersistenceStore.kt":
        return "storage-diagnostic"
    if "/service/network/" in path.as_posix():
        return "network-error-fallback"
    if path.name == "IosTlsIdentityFileStore.kt":
        return "security-storage-diagnostic"
    if path.name == "IosSecurityScopeStore.kt":
        return "platform-error-fallback"
    if any(marker in line for marker in EXTERNAL_OR_LEGACY_MATCH_MARKERS):
        return "external-or-legacy-match"
    if any(marker in line for marker in ERROR_FALLBACK_MARKERS):
        return "raw-error-fallback"
    if "const val" in line:
        return "protocol-or-storage-value"
    return None


def main() -> int:
    classified: Counter[str] = Counter()
    unexpected: list[str] = []

    for source_root in SOURCE_ROOTS:
        for path in sorted(source_root.rglob("*.kt")):
            if not is_production_kotlin(path):
                continue
            for line_number, line in enumerate(
                path.read_text(encoding="utf-8").splitlines(),
                start=1,
            ):
                if not CHINESE_LITERAL.search(line):
                    continue
                category = classify(path, line)
                relative = path.relative_to(ROOT)
                if category is None:
                    unexpected.append(f"{relative}:{line_number}: {line.strip()}")
                else:
                    classified[category] += 1

    for category, count in sorted(classified.items()):
        print(f"{category}: {count}")

    if unexpected:
        print("unclassified-user-visible-literals:")
        print("\n".join(unexpected))
        return 1

    print("Localization literal audit passed.")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
