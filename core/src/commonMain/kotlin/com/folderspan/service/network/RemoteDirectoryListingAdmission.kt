package com.folderspan.service.network

import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityBoundaryException

internal val MAX_REMOTE_DIRECTORY_ENTRIES: Int =
    NetworkSecurityDefaults.networkWork.maxParsedItems
internal val MAX_REMOTE_DIRECTORY_LISTING_BYTES: Long =
    NetworkSecurityDefaults.networkWork.maxResponseBytes

internal fun <T, R : Any> collectBoundedRemoteDirectoryEntries(
    entries: Iterable<T>,
    maxEntries: Int = MAX_REMOTE_DIRECTORY_ENTRIES,
    transform: (T) -> R?,
): List<R> {
    require(maxEntries > 0)
    val results = ArrayList<R>(minOf(maxEntries, 256))
    var observedEntries = 0
    for (entry in entries) {
        observedEntries += 1
        if (observedEntries > maxEntries) {
            throw SecurityBoundaryException(
                code = "REMOTE_DIRECTORY_ENTRIES",
                message = "Remote directory listing exceeds the configured entry limit",
            )
        }
        transform(entry)?.let(results::add)
    }
    return results
}
