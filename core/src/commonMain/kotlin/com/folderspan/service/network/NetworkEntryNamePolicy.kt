package com.folderspan.service.network

import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.UntrustedRelativePath

internal fun requireSafeNetworkEntryName(value: String): String {
    val relativePath = UntrustedRelativePath.parse(value)
    if (relativePath.segments.size != 1) {
        throw SecurityBoundaryException(
            code = "REMOTE_ENTRY_NAME",
            message = "Remote directory entry must be a single relative path segment",
        )
    }
    return relativePath.segments.single()
}
