package com.folderspan.ui.state.device

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.utils.PathUtils

data class DeviceSharePathGrant(
    val path: String,
    val isDirectory: Boolean,
)

class DeviceSharePathScope(
    grants: List<DeviceSharePathGrant>,
    private val pathSeparator: String = PathUtils.getPathSeparator(),
) {
    val grants: List<DeviceSharePathGrant> = grants
        .mapNotNull { grant ->
            normalizeDeviceSharePath(grant.path, pathSeparator)
                .takeIf(String::isNotBlank)
                ?.let { normalized -> grant.copy(path = normalized) }
        }
        .distinctBy { grant -> pathKey(grant.path) to grant.isDirectory }

    fun matchingContentGrant(path: String): DeviceSharePathGrant? {
        val normalized = normalizeDeviceSharePath(path, pathSeparator)
        if (normalized.isBlank()) return null
        return grants.firstOrNull { grant ->
            pathsEqual(normalized, grant.path) ||
                (grant.isDirectory && isChildPath(normalized, grant.path))
        }
    }

    fun allowsContentPath(path: String): Boolean = matchingContentGrant(path) != null

    fun allowsListingPath(path: String): Boolean {
        val normalized = normalizeDeviceSharePath(path, pathSeparator)
        if (normalized.isBlank()) return false
        return allowsContentPath(normalized) || grants.any { grant -> isChildPath(grant.path, normalized) }
    }

    fun filterListing(entries: List<FileSimpleInfo>): List<FileSimpleInfo> {
        return entries.filter { entry ->
            allowsContentPath(entry.path) || grants.any { grant -> isChildPath(grant.path, entry.path) }
        }
    }

    private fun pathsEqual(first: String, second: String): Boolean {
        return if (isWindowsPath()) first.equals(second, ignoreCase = true) else first == second
    }

    private fun isChildPath(path: String, parent: String): Boolean {
        if (pathsEqual(path, parent)) return false
        val parentWithSeparator = if (isRootPath(parent)) parent else parent.trimEnd('/', '\\') + pathSeparator
        return if (isWindowsPath()) {
            path.startsWith(parentWithSeparator, ignoreCase = true)
        } else {
            path.startsWith(parentWithSeparator)
        }
    }

    private fun pathKey(path: String): String = if (isWindowsPath()) path.lowercase() else path

    private fun isWindowsPath(): Boolean = pathSeparator == "\\"

    private fun isRootPath(path: String): Boolean = path == "/" || path == "\\" ||
        (isWindowsPath() && Regex("^[a-zA-Z]:\\\\$").matches(path))
}

internal fun normalizeDeviceSharePath(path: String, pathSeparator: String = PathUtils.getPathSeparator()): String {
    val trimmed = path.trim()
    if (trimmed.isEmpty()) return ""
    val windows = pathSeparator == "\\"
    val separator = if (windows) '\\' else '/'
    val unified = if (windows) trimmed.replace('/', '\\') else trimmed.replace('\\', '/')
    val drive = if (windows && unified.length >= 2 && unified[1] == ':' && unified[0].isLetter()) {
        unified.substring(0, 2).lowercase()
    } else {
        ""
    }
    val absolute = drive.isNotEmpty() || unified.startsWith(separator)
    val withoutPrefix = if (drive.isNotEmpty()) unified.substring(2) else unified
    val segments = mutableListOf<String>()
    withoutPrefix.split(separator).forEach { rawSegment ->
        when (val segment = rawSegment.trim()) {
            "", "." -> Unit
            ".." -> if (segments.isNotEmpty()) segments.removeAt(segments.lastIndex)
            else -> segments += segment
        }
    }
    val prefix = when {
        drive.isNotEmpty() -> "$drive$separator"
        absolute -> separator.toString()
        else -> ""
    }
    val normalized = prefix + segments.joinToString(separator.toString())
    return when {
        normalized.isNotEmpty() -> normalized
        absolute -> prefix
        else -> ""
    }
}
