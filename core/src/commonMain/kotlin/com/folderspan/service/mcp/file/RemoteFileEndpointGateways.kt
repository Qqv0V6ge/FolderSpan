package com.folderspan.service.mcp.file

import com.folderspan.utils.FileAccessPermission
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.network.Network
import com.folderspan.data.main.share.Share
import com.folderspan.service.data.RenameInfo
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import com.folderspan.utils.requireFileAccess

class DeviceFileEndpointGateway(
    private val device: Device,
) : FileEndpointGateway {
    override val endpoint = FileEndpointRef(FileProtocol.Device, device.id)
    override val pathSeparator: String = device.pathSeparator
    override val permissions = FileEndpointPermissions.from(device.menuPermission)

    override suspend fun list(path: String): Result<List<FileEndpointEntry>> =
        device.paths.getList(normalizeEndpointPath(path, pathSeparator)).map { entries ->
            entries.map { it.scoped(endpoint).toEndpointEntry(endpoint, permissions) }
        }

    override suspend fun info(path: String): Result<FileEndpointEntry> =
        device.files.get(normalizeEndpointPath(path, pathSeparator)).map { entry ->
            rejectUnknownOrSymbolicLink(entry)
            entry.scoped(endpoint).toEndpointEntry(endpoint, permissions)
        }

    override suspend fun readRange(path: String, offset: Long, length: Int): Result<FileRangeResult> = runCatching {
        requireRange(offset, length)
        requireFileAccess(FileAccessPermission.Denied)
        val entry = info(path).getOrThrow()
        if (entry.isDirectory) throw FileEndpointException(FileEndpointErrorCode.InvalidArgument, "directory content cannot be read")
        if (offset > entry.size) throw FileEndpointException(FileEndpointErrorCode.InvalidArgument, "offset exceeds file size")
        val end = (offset + length).coerceAtMost(entry.size)
        FileRangeResult(device.files.readBytes(entry.path, offset, end).getOrThrow(), entry.size, offset)
    }

    override suspend fun rename(path: String, newName: String): Result<FileEndpointEntry> = runCatching {
        validateEndpointLeafName(newName)
        val (parent, oldName) = parentAndName(path, pathSeparator)
        val result = device.files.rename(listOf(RenameInfo(parent, oldName, newName))).getOrThrow().singleOrNull()
            ?: throw FileEndpointException(FileEndpointErrorCode.IoError, "rename result is missing")
        result.getOrThrow()
        info(joinEndpointPath(parent, newName, pathSeparator)).getOrThrow()
    }

    override suspend fun createDirectory(path: String): Result<FileEndpointEntry> = runCatching {
        val normalized = normalizeEndpointPath(path, pathSeparator)
        device.files.createFolders(listOf(normalized)).getOrThrow().single().getOrThrow()
        info(normalized).getOrThrow()
    }

    override suspend fun createFile(path: String): Result<FileEndpointEntry> = runCatching {
        val normalized = normalizeEndpointPath(path, pathSeparator)
        device.files.createFiles(listOf(normalized)).getOrThrow().single().getOrThrow()
        info(normalized).getOrThrow()
    }

    override suspend fun delete(path: String): Result<Boolean> = runCatching {
        val normalized = normalizeEndpointPath(path, pathSeparator)
        parentAndName(normalized, pathSeparator)
        device.files.delete(listOf(normalized)).getOrThrow().single().getOrThrow()
    }

    override suspend fun writeRange(path: String, fileSize: Long, offset: Long, bytes: ByteArray): Result<Boolean> =
        device.files.writeBytes(normalizeEndpointPath(path, pathSeparator), fileSize, bytes, offset)
}

class ShareFileEndpointGateway(
    private val share: Share,
) : FileEndpointGateway {
    override val endpoint = FileEndpointRef(FileProtocol.Share, share.id)
    override val pathSeparator: String = share.pathSeparator.ifBlank { "/" }
    override val permissions: FileEndpointPermissions
        get() = FileEndpointPermissions.from(share.menuPermission)

    override suspend fun list(path: String): Result<List<FileEndpointEntry>> =
        share.getFileList(normalizeEndpointPath(path, pathSeparator)).map { entries ->
            entries.map { it.scoped(endpoint).toEndpointEntry(endpoint, permissions) }
        }

    override suspend fun info(path: String): Result<FileEndpointEntry> = runCatching {
        val normalized = normalizeEndpointPath(path, pathSeparator)
        val (parent, name) = parentAndName(normalized, pathSeparator)
        val entry = share.getFileList(parent).getOrThrow().firstOrNull { it.path == normalized || it.name == name }
            ?: throw FileEndpointException(FileEndpointErrorCode.NotFound, "shared file was not found")
        rejectUnknownOrSymbolicLink(entry)
        entry.scoped(endpoint).toEndpointEntry(endpoint, permissions)
    }

    override suspend fun readRange(path: String, offset: Long, length: Int): Result<FileRangeResult> = runCatching {
        requireRange(offset, length)
        val entry = info(path).getOrThrow()
        if (!permissions.read) throw FileEndpointException(FileEndpointErrorCode.PermissionDenied, "share read capability is disabled")
        if (entry.isDirectory) throw FileEndpointException(FileEndpointErrorCode.InvalidArgument, "directory content cannot be read")
        if (offset > entry.size) throw FileEndpointException(FileEndpointErrorCode.InvalidArgument, "offset exceeds file size")
        val end = (offset + length).coerceAtMost(entry.size)
        FileRangeResult(share.readBytes(entry.path, offset, end).getOrThrow(), entry.size, offset)
    }

    override suspend fun rename(path: String, newName: String): Result<FileEndpointEntry> = runCatching {
        if (!permissions.rename) throw FileEndpointException(FileEndpointErrorCode.Unsupported, "share rename capability is disabled")
        validateEndpointLeafName(newName)
        val (parent, oldName) = parentAndName(path, pathSeparator)
        share.clientManager.renames(listOf(RenameInfo(parent, oldName, newName))).getOrThrow().single().getOrThrow()
        info(joinEndpointPath(parent, newName, pathSeparator)).getOrThrow()
    }

    override suspend fun createDirectory(path: String): Result<FileEndpointEntry> = runCatching {
        if (!permissions.write) throw FileEndpointException(FileEndpointErrorCode.Unsupported, "share upload capability is disabled")
        val normalized = normalizeEndpointPath(path, pathSeparator)
        share.clientManager.createFolders(listOf(normalized)).getOrThrow().single().getOrThrow()
        info(normalized).getOrThrow()
    }

    override suspend fun createFile(path: String): Result<FileEndpointEntry> = runCatching {
        if (!permissions.write) throw FileEndpointException(FileEndpointErrorCode.Unsupported, "share upload capability is disabled")
        val normalized = normalizeEndpointPath(path, pathSeparator)
        share.clientManager.createFiles(listOf(normalized)).getOrThrow().single().getOrThrow()
        info(normalized).getOrThrow()
    }

    override suspend fun delete(path: String): Result<Boolean> = runCatching {
        if (!permissions.delete) throw FileEndpointException(FileEndpointErrorCode.Unsupported, "share delete capability is disabled")
        val normalized = normalizeEndpointPath(path, pathSeparator)
        parentAndName(normalized, pathSeparator)
        share.clientManager.deletes(listOf(normalized)).getOrThrow().single().getOrThrow()
    }

    override suspend fun writeRange(path: String, fileSize: Long, offset: Long, bytes: ByteArray): Result<Boolean> {
        if (!permissions.write) return Result.failure(
            FileEndpointException(FileEndpointErrorCode.Unsupported, "share upload capability is disabled")
        )
        return share.clientManager.writeBytes(
            fileSize = fileSize,
            blockIndex = 0L,
            blockLength = bytes.size.toLong(),
            path = normalizeEndpointPath(path, pathSeparator),
            byteArray = bytes,
            startOffset = offset,
        )
    }

    override suspend fun abortWrite(path: String): Result<Boolean> =
        share.clientManager.cancelUpload(normalizeEndpointPath(path, pathSeparator))
}

class NetworkFileEndpointGateway(
    private val network: Network,
) : FileEndpointGateway {
    override val endpoint = FileEndpointRef(FileProtocol.Network, network.protocolId)
    override val pathSeparator: String = network.pathSeparator
    override val permissions = FileEndpointPermissions.from(network.menuPermission)

    override suspend fun list(path: String): Result<List<FileEndpointEntry>> =
        network.getList(normalizeEndpointPath(path, pathSeparator)).map { entries ->
            entries.map { it.scoped(endpoint).toEndpointEntry(endpoint, permissions) }
        }

    override suspend fun info(path: String): Result<FileEndpointEntry> = runCatching {
        val normalized = normalizeEndpointPath(path, pathSeparator)
        val (parent, name) = parentAndName(normalized, pathSeparator)
        val entry = network.getList(parent).getOrThrow().firstOrNull { it.path == normalized || it.name == name }
            ?: throw FileEndpointException(FileEndpointErrorCode.NotFound, "network file was not found")
        rejectUnknownOrSymbolicLink(entry)
        entry.scoped(endpoint).toEndpointEntry(endpoint, permissions)
    }

    override suspend fun readRange(path: String, offset: Long, length: Int): Result<FileRangeResult> = runCatching {
        requireRange(offset, length)
        requireFileAccess(FileAccessPermission.Denied)
        val entry = info(path).getOrThrow()
        if (entry.isDirectory) throw FileEndpointException(FileEndpointErrorCode.InvalidArgument, "directory content cannot be read")
        if (offset > entry.size) throw FileEndpointException(FileEndpointErrorCode.InvalidArgument, "offset exceeds file size")
        val stage = stagingPath(endpoint.sourceId, entry.path)
        try {
            ensureStagingParent(stage)
            network.downloadFileToLocal(entry.toFileSimpleInfo(), stage).getOrThrow()
            val end = (offset + length).coerceAtMost(entry.size)
            FileRangeResult(FileUtils.readFileRange(FileAccessPermission.Denied, stage, offset, end).getOrThrow(), entry.size, offset)
        } finally {
            FileUtils.deleteFile(FileAccessPermission.Denied, stage)
        }
    }

    override suspend fun rename(path: String, newName: String): Result<FileEndpointEntry> = runCatching {
        validateEndpointLeafName(newName)
        val (parent, oldName) = parentAndName(path, pathSeparator)
        network.rename(parent, oldName, newName).getOrThrow()
        info(joinEndpointPath(parent, newName, pathSeparator)).getOrThrow()
    }

    override suspend fun createDirectory(path: String): Result<FileEndpointEntry> = runCatching {
        val normalized = normalizeEndpointPath(path, pathSeparator)
        val (parent, name) = parentAndName(normalized, pathSeparator)
        network.createFolder(parent, name).getOrThrow()
        info(normalized).getOrThrow()
    }

    override suspend fun createFile(path: String): Result<FileEndpointEntry> = runCatching {
        val normalized = normalizeEndpointPath(path, pathSeparator)
        val (parent, name) = parentAndName(normalized, pathSeparator)
        network.createFile(parent, name).getOrThrow()
        info(normalized).getOrThrow()
    }

    override suspend fun delete(path: String): Result<Boolean> = runCatching {
        val entry = info(path).getOrThrow()
        network.delete(entry.path, entry.isDirectory).getOrThrow()
    }

    override suspend fun writeRange(path: String, fileSize: Long, offset: Long, bytes: ByteArray): Result<Boolean> = runCatching {
        if (fileSize < 0L || offset < 0L || offset + bytes.size > fileSize) {
            throw FileEndpointException(FileEndpointErrorCode.InvalidArgument, "write range is invalid")
        }
        requireFileAccess(FileAccessPermission.Denied)
        val normalized = normalizeEndpointPath(path, pathSeparator)
        val stage = stagingPath(endpoint.sourceId, normalized)
        try {
            ensureStagingParent(stage)
            val stageExists = FileUtils.getFile(FileAccessPermission.Denied, stage).isSuccess
            if (offset == 0L && stageExists) {
                FileUtils.deleteFile(FileAccessPermission.Denied, stage).getOrThrow()
            } else if (offset > 0L && !stageExists) {
                val current = info(normalized).getOrThrow()
                network.downloadFileToLocal(current.toFileSimpleInfo(), stage).getOrThrow()
            }
            FileUtils.writeBytes(FileAccessPermission.Denied, stage, fileSize, bytes, offset).getOrThrow()
            if (offset + bytes.size == fileSize) {
                network.uploadFileFromLocal(stage, normalized, fileSize).getOrThrow()
            }
            true
        } finally {
            if (offset + bytes.size == fileSize) FileUtils.deleteFile(FileAccessPermission.Denied, stage)
        }
    }

    override suspend fun abortWrite(path: String): Result<Boolean> = runCatching {
        requireFileAccess(FileAccessPermission.Denied)
        val stage = stagingPath(endpoint.sourceId, normalizeEndpointPath(path, pathSeparator))
        val entry = FileUtils.getFile(FileAccessPermission.Denied, stage).getOrThrow()
        FileUtils.deleteFile(FileAccessPermission.Denied, entry.path).getOrThrow()
    }
}

private fun FileSimpleInfo.scoped(endpoint: FileEndpointRef): FileSimpleInfo =
    withCopy(protocol = endpoint.protocol, protocolId = endpoint.sourceId)

private fun rejectUnknownOrSymbolicLink(entry: FileSimpleInfo) {
    if (!entry.isSymbolicLinkKnown || entry.isSymbolicLink) {
        throw FileEndpointException(FileEndpointErrorCode.PermissionDenied, "endpoint did not provide safe symbolic-link metadata")
    }
}

private fun FileEndpointEntry.toFileSimpleInfo(): FileSimpleInfo = FileSimpleInfo(
    name = name,
    isDirectory = isDirectory,
    isHidden = isHidden,
    path = path,
    mineType = mimeType,
    size = size,
    createdDate = createdAt,
    updatedDate = updatedAt,
    protocol = endpoint.protocol,
    protocolId = endpoint.sourceId,
    isSymbolicLink = isSymbolicLink,
    isSymbolicLinkKnown = isSymbolicLinkKnown,
)

private fun stagingPath(sourceId: String, path: String): String {
    val separator = PathUtils.getPathSeparator()
    val suffix = (31 * sourceId.hashCode() + path.hashCode()).toUInt().toString(16)
    return PathUtils.getCachePath().trimEnd('/', '\\') + separator + "mcp-file-staging" + separator + "$suffix.tmp"
}

private fun ensureStagingParent(path: String) {
    val separator = PathUtils.getPathSeparator()
    val parent = path.substringBeforeLast(separator)
    if (FileUtils.getFile(FileAccessPermission.Denied, parent).isFailure) FileUtils.createFolder(FileAccessPermission.Denied, parent).getOrThrow()
}
