package com.folderspan.service.network

internal fun isUnsafeNetworkPathSegment(name: String): Boolean {
    val trimmed = name.trim()
    if (trimmed.isEmpty() || trimmed == "." || trimmed == "..") return true
    if ('/' in trimmed || '\\' in trimmed || trimmed.any { it.code == 0 }) return true
    return false
}

internal fun containsUnsafeNetworkPathSegment(path: String): Boolean {
    val normalized = path.replace('\\', '/').trim('/')
    if (normalized.isEmpty()) return false
    return normalized.split('/').any(::isUnsafeNetworkPathSegment)
}
