package com.folderspan.service.network

import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.UntrustedRelativePath

internal const val MAX_REMOTE_ENTRY_NAME_BYTES = 1024

internal fun requireSafeRemoteEntryName(rawName: String): String {
    val parsed = runCatching { UntrustedRelativePath.parse(rawName) }
        .getOrElse {
            throw SecurityBoundaryException(
                code = "UNSAFE_ENTRY_NAME",
                message = "Remote listing returned an unsafe entry name",
            )
        }
    val name = parsed.segments.singleOrNull()
        ?: throw SecurityBoundaryException(
            code = "UNSAFE_ENTRY_NAME",
            message = "Remote listing entry name must contain exactly one segment",
        )
    if (name.encodeToByteArray().size > MAX_REMOTE_ENTRY_NAME_BYTES) {
        throw SecurityBoundaryException(
            code = "ENTRY_NAME_BYTES",
            message = "Remote listing entry name exceeds the configured byte limit",
        )
    }
    return name
}

internal fun requireMatchingRemoteEntryName(
    rawName: String,
    relativePath: UntrustedRelativePath,
): String {
    val name = requireSafeRemoteEntryName(rawName)
    if (relativePath.segments.lastOrNull() != name) {
        throw SecurityBoundaryException(
            code = "ENTRY_NAME_PATH_MISMATCH",
            message = "Remote listing entry name does not match its validated path",
        )
    }
    return name
}
