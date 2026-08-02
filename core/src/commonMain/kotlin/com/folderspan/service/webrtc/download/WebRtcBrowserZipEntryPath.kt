package com.folderspan.service.webrtc.download

internal const val MAX_WEB_RTC_BROWSER_ZIP_ENTRY_PATH_BYTES = 4 * 1024

internal fun normalizeWebRtcBrowserZipEntryPathOrNull(
    rawPath: String,
    allowEmpty: Boolean = false,
): String? {
    if (rawPath.encodeToByteArray().size > MAX_WEB_RTC_BROWSER_ZIP_ENTRY_PATH_BYTES) {
        return null
    }
    if (rawPath.any { character -> character.code < 0x20 || character.code == 0x7F }) {
        return null
    }
    val normalized = rawPath.replace('\\', '/')
    if (normalized.isEmpty()) return "".takeIf { allowEmpty }
    if (normalized.startsWith('/')) return null
    if (
        normalized.length >= 2 &&
        normalized[0].isLetter() &&
        normalized[1] == ':'
    ) {
        return null
    }
    val segments = normalized.split('/')
    if (segments.any { segment -> segment.isEmpty() || segment == "." || segment == ".." }) {
        return null
    }
    return segments.joinToString("/")
}

internal fun requireWebRtcBrowserZipEntryPath(
    rawPath: String,
    allowEmpty: Boolean = false,
): String {
    return requireNotNull(
        normalizeWebRtcBrowserZipEntryPathOrNull(rawPath, allowEmpty)
    ) {
        "ZIP 条目路径不安全"
    }
}

internal fun safeWebRtcBrowserZipRootName(rawName: String): String {
    val leafName = rawName
        .replace('\\', '/')
        .substringAfterLast('/')
        .trim('/')
    return normalizeWebRtcBrowserZipEntryPathOrNull(leafName)
        ?.takeIf { '/' !in it }
        ?: "item"
}
