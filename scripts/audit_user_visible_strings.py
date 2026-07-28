#!/usr/bin/env python3
"""Fail when in-scope Kotlin UI code contains unclassified Chinese literals.

The application keeps a small number of Chinese literals intentionally for
legacy payload matching, protocol/template compatibility, diagnostics, and raw
error fallback. Those categories are reported separately instead of being
treated as translatable UI.
"""

from __future__ import annotations

import re
from collections import Counter
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
SOURCE_ROOTS = (
    ROOT / "app/shared/src/commonMain/kotlin",
    ROOT / "app/shared/src/androidMain/kotlin",
    ROOT / "app/shared/src/jvmMain/kotlin",
    ROOT / "app/shared/src/iosMain/kotlin",
    ROOT / "app/shared/src/jsMain/kotlin",
    ROOT / "app/shared/src/wasmJsMain/kotlin",
    ROOT / "app/desktopApp/src/main/kotlin",
    ROOT / "core/src/commonMain/kotlin/com/folderspan/extensions",
    ROOT / "core/src/commonMain/kotlin/com/folderspan/notification",
    ROOT / "core/src/commonMain/kotlin/com/folderspan/permission",
    ROOT / "core/src/commonMain/kotlin/com/folderspan/ui",
    ROOT / "core/src/androidMain/kotlin",
    ROOT / "core/src/jvmMain/kotlin",
    ROOT / "core/src/iosMain/kotlin",
    ROOT / "core/src/jsMain/kotlin",
    ROOT / "core/src/wasmJsMain/kotlin",
    ROOT / "proMain/kotlin",
)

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


def classify(path: Path, line: str) -> str | None:
    stripped = line.lstrip()
    if stripped.startswith("//") or stripped.startswith("*"):
        return "comment"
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
    if path.name in LEGACY_COMPATIBILITY_FILES:
        return "legacy-payload-compatibility"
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
