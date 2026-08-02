package com.folderspan.security

import com.folderspan.data.file.FileSimpleInfo
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * A local filesystem capability whose final operation is performed relative to already-opened
 * directory handles. Implementations must never authorize a pathname and then reopen that pathname
 * for the sensitive operation.
 */
internal interface HandleBoundLocalReadHandle {
    val size: Long

    fun read(offset: Long, length: Int): Result<ByteArray>

    fun close()
}

internal interface HandleBoundLocalPathAccess {
    fun openRead(destination: ContainedDestination): Result<HandleBoundLocalReadHandle>

    fun fileInfo(destination: ContainedDestination): Result<FileSimpleInfo>

    fun list(destination: ContainedDestination): Result<List<FileSimpleInfo>>

    fun exists(destination: ContainedDestination): Result<Boolean>

    fun createDirectories(destination: ContainedDestination): Result<Boolean>

    fun createFile(destination: ContainedDestination): Result<Boolean>

    fun writeRange(
        destination: ContainedDestination,
        fileSize: Long,
        data: ByteArray,
        offset: Long,
    ): Result<Boolean>

    fun deleteFile(destination: ContainedDestination): Result<Boolean>

    fun deleteDirectory(destination: ContainedDestination): Result<Boolean>

    fun move(
        source: ContainedDestination,
        destination: ContainedDestination,
        replaceExisting: Boolean = true,
    ): Result<Boolean>
}

internal expect fun platformHandleBoundLocalPathAccess(): HandleBoundLocalPathAccess

internal expect fun platformCanonicalTrustedDirectory(path: String): String

internal fun HandleBoundLocalPathAccess.readRange(
    destination: ContainedDestination,
    start: Long,
    end: Long,
): Result<ByteArray> {
    if (start < 0L || end < start) {
        return Result.failure(IllegalArgumentException("Invalid secure read range"))
    }
    val length = end - start
    if (length > Int.MAX_VALUE.toLong()) {
        return Result.failure(IllegalArgumentException("Secure read range is too large"))
    }
    val handle = openRead(destination).getOrElse { return Result.failure(it) }
    return try {
        if (end > handle.size) {
            Result.failure(IllegalArgumentException("Secure read range exceeds file size"))
        } else {
            handle.read(start, length.toInt()).mapCatching { bytes ->
                if (bytes.size.toLong() != length) {
                    throw IllegalStateException("Secure read returned fewer bytes than requested")
                }
                bytes
            }
        }
    } finally {
        handle.close()
    }
}

internal fun HandleBoundLocalPathAccess.readChunks(
    destination: ContainedDestination,
    start: Long,
    end: Long,
    chunkSize: Int,
): Flow<Result<Pair<Long, ByteArray>>> = flow {
    if (start < 0L || end < start || chunkSize <= 0) {
        emit(Result.failure(IllegalArgumentException("Invalid secure chunk read parameters")))
        return@flow
    }
    val handle = openRead(destination).getOrElse {
        emit(Result.failure(it))
        return@flow
    }
    try {
        if (end > handle.size) {
            emit(Result.failure(IllegalArgumentException("Secure chunk range exceeds file size")))
            return@flow
        }
        var offset = start
        while (offset < end) {
            val length = minOf(chunkSize.toLong(), end - offset).toInt()
            val bytes = handle.read(offset, length).getOrElse {
                emit(Result.failure(it))
                return@flow
            }
            if (bytes.size != length) {
                emit(Result.failure(IllegalStateException("Secure chunk read ended early")))
                return@flow
            }
            emit(Result.success(offset to bytes))
            offset += bytes.size.toLong()
        }
    } finally {
        handle.close()
    }
}

internal fun ContainedDestination.withRelativeLeaf(
    name: String,
    operation: DestinationOperation,
): ContainedDestination {
    val parentSegments = relativePath.segments.dropLast(1)
    val relative = UntrustedRelativePath.fromSegments(parentSegments + name)
    val separator = when {
        targetPath.contains('\\') && !targetPath.contains('/') -> "\\"
        else -> "/"
    }
    val normalizedTarget = targetPath.trimEnd('/', '\\')
    val separatorIndex = maxOf(normalizedTarget.lastIndexOf('/'), normalizedTarget.lastIndexOf('\\'))
    val parentPath = when {
        separatorIndex < 0 -> "."
        separatorIndex == 0 -> normalizedTarget.substring(0, 1)
        separatorIndex == 2 && normalizedTarget.getOrNull(1) == ':' -> normalizedTarget.substring(0, 3)
        else -> normalizedTarget.substring(0, separatorIndex)
    }
    val target = if (parentPath.endsWith(separator)) parentPath + name else parentPath + separator + name
    return copy(
        targetPath = target,
        relativePath = relative,
        operation = operation,
        noFollowPolicy = NoFollowPolicy.Required,
    )
}

internal fun ContainedDestination.parentOrNull(
    operation: DestinationOperation = DestinationOperation.Create,
): ContainedDestination? {
    val parentSegments = relativePath.segments.dropLast(1)
    if (parentSegments.isEmpty()) return null
    val normalizedTarget = targetPath.trimEnd('/', '\\')
    val separatorIndex = maxOf(normalizedTarget.lastIndexOf('/'), normalizedTarget.lastIndexOf('\\'))
    if (separatorIndex < 0) return null
    val parentPath = when {
        separatorIndex == 0 -> normalizedTarget.substring(0, 1)
        separatorIndex == 2 && normalizedTarget.getOrNull(1) == ':' -> normalizedTarget.substring(0, 3)
        else -> normalizedTarget.substring(0, separatorIndex)
    }
    return copy(
        targetPath = parentPath,
        relativePath = UntrustedRelativePath.fromSegments(parentSegments),
        operation = operation,
        noFollowPolicy = NoFollowPolicy.Required,
    )
}

internal fun handleBoundUnavailable(platform: String): SecurityBoundaryException =
    SecurityBoundaryException(
        code = "HANDLE_BOUND_IO_UNAVAILABLE",
        message = "Handle-bound local filesystem I/O is unavailable on $platform",
    )

internal fun trustedParentContainedDestination(
    absolutePath: String,
    operation: DestinationOperation,
): ContainedDestination {
    val normalized = absolutePath.trimEnd('/', '\\')
    val separatorIndex = maxOf(normalized.lastIndexOf('/'), normalized.lastIndexOf('\\'))
    if (separatorIndex < 0 || separatorIndex == normalized.lastIndex) {
        throw SecurityBoundaryException("INVALID_AUTHORIZED_ROOT", "Local path must have an absolute parent")
    }
    val parent = when {
        separatorIndex == 0 -> normalized.substring(0, 1)
        separatorIndex == 2 && normalized.getOrNull(1) == ':' -> normalized.substring(0, 3)
        else -> normalized.substring(0, separatorIndex)
    }
    val leaf = normalized.substring(separatorIndex + 1)
    return ContainedDestination(
        authorizedRoot = platformCanonicalTrustedDirectory(parent),
        targetPath = normalized,
        relativePath = UntrustedRelativePath.fromSegments(listOf(leaf)),
        operation = operation,
        noFollowPolicy = NoFollowPolicy.Required,
    )
}
