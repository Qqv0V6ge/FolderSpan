package com.folderspan.ui.state.main

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.NetworkAccess
import com.folderspan.exception.EmptyDataException
import com.folderspan.security.DestinationOperation
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.UntrustedRelativePath
import com.folderspan.security.joinValidatedTransferPath
import com.folderspan.security.relativePathWithinEndpointRoot
import com.folderspan.security.resolveContainedAbsoluteTarget
import com.folderspan.security.resolveContainedTransferPath
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils

internal class SyncEndpointFileOperations {
    fun endpointSeparator(type: SyncEndpointType, desk: DiskBase): String {
        return when (type) {
            SyncEndpointType.Local -> PathUtils.getPathSeparator()
            SyncEndpointType.Device -> (desk as? Device)?.pathSeparator ?: PathUtils.getPathSeparator()
            SyncEndpointType.Network -> (desk as? Network)?.pathSeparator ?: "/"
        }
    }

    suspend fun readPathInfo(
        type: SyncEndpointType,
        ref: String,
        desk: DiskBase,
        authorizedRoot: String,
        path: String,
    ): Result<FileSimpleInfo?> {
        val separator = endpointSeparator(type, desk)
        val normalized = secureEndpointPath(
            type = type,
            desk = desk,
            authorizedRoot = authorizedRoot,
            path = path,
            operation = DestinationOperation.Read,
        ).getOrElse { error -> return Result.failure(error) }

        return when (type) {
            SyncEndpointType.Local -> {
                wrapReadResult(FileUtils.getFile(normalized), FileProtocol.Local, "", normalized)
            }

            SyncEndpointType.Device -> {
                val device = desk as? Device
                    ?: return Result.failure(IllegalStateException("设备端点不可用"))
                wrapReadResult(device.files.get(normalized), FileProtocol.Device, ref, normalized)
            }

            SyncEndpointType.Network -> {
                val network = desk as? NetworkAccess
                    ?: return Result.failure(IllegalStateException("网络端点不可用"))
                readNetworkPathInfo(network, ref, normalized, separator)
            }
        }
    }

    suspend fun listChildren(
        type: SyncEndpointType,
        ref: String,
        desk: DiskBase,
        authorizedRoot: String,
        path: String,
    ): Result<List<FileSimpleInfo>> {
        val separator = endpointSeparator(type, desk)
        val securedPath = secureEndpointPath(
            type = type,
            desk = desk,
            authorizedRoot = authorizedRoot,
            path = path,
            operation = DestinationOperation.Read,
        ).getOrElse { error -> return Result.failure(error) }
        val result = when (type) {
            SyncEndpointType.Local -> PathUtils.getFileAndFolder(securedPath)
            SyncEndpointType.Device -> {
                val device = desk as? Device
                    ?: return Result.failure(IllegalStateException("设备端点不可用"))
                device.paths.getList(securedPath)
            }

            SyncEndpointType.Network -> {
                val network = desk as? NetworkAccess
                    ?: return Result.failure(IllegalStateException("网络端点不可用"))
                network.getList(securedPath)
            }
        }

        if (result.isFailure) {
            val error = result.exceptionOrNull() ?: IllegalStateException("读取目录失败")
            if (error is EmptyDataException) {
                return Result.success(emptyList())
            }
            return Result.failure(error)
        }

        val rawList = result.getOrDefault(emptyList())
        if (rawList.size > NetworkSecurityDefaults.networkWork.maxParsedItems) {
            return Result.failure(
                SecurityBoundaryException(
                    "PARSED_ITEMS",
                    "Sync directory listing exceeds the configured item limit",
                )
            )
        }
        return runCatching {
            val protocol = toProtocol(type)
            val parentRelative = relativePathWithinEndpointRoot(
                authorizedRoot = authorizedRoot,
                targetPath = securedPath,
                separator = separator,
            )
            val seenChildren = mutableSetOf<String>()
            rawList.map { item ->
                val name = UntrustedRelativePath.parse(item.name)
                if (name.segments.size != 1) {
                    throw SecurityBoundaryException(
                        "UNSAFE_ENTRY_NAME",
                        "Sync listing name must contain exactly one relative segment",
                    )
                }
                val childRelative = UntrustedRelativePath.fromSegments(parentRelative.segments + name.segments)
                if (!seenChildren.add(childRelative.normalized)) {
                    throw SecurityBoundaryException(
                        "REPEATED_ENTRY",
                        "Sync listing repeated the same child identity",
                    )
                }
                val reportedRelative = relativePathWithinEndpointRoot(
                    authorizedRoot = authorizedRoot,
                    targetPath = item.path,
                    separator = separator,
                    allowRoot = false,
                )
                if (reportedRelative != childRelative) {
                    throw SecurityBoundaryException(
                        "INCONSISTENT_ENTRY_PATH",
                        "Sync listing path does not match its validated name",
                    )
                }
                val childPath = resolveRelativeEndpointPath(
                    type = type,
                    desk = desk,
                    authorizedRoot = authorizedRoot,
                    relativePath = childRelative,
                    operation = DestinationOperation.Read,
                ).getOrThrow()
                item.withCopy(
                    path = childPath,
                    name = name.segments.single(),
                    protocol = protocol,
                    protocolId = ref,
                )
            }
        }
    }

    suspend fun createDirectory(
        type: SyncEndpointType,
        desk: DiskBase,
        authorizedRoot: String,
        path: String,
    ): Result<Boolean> {
        val separator = endpointSeparator(type, desk)
        val normalized = secureEndpointPath(
            type = type,
            desk = desk,
            authorizedRoot = authorizedRoot,
            path = path,
            operation = DestinationOperation.Create,
        ).getOrElse { error -> return Result.failure(error) }

        return when (type) {
            SyncEndpointType.Local -> FileUtils.createFolder(normalized)
            SyncEndpointType.Device -> {
                val device = desk as? Device
                    ?: return Result.failure(IllegalStateException("设备端点不可用"))
                device.paths.createDirectory(normalized)
            }

            SyncEndpointType.Network -> {
                val network = desk as? NetworkAccess
                    ?: return Result.failure(IllegalStateException("网络端点不可用"))
                if (isRootPath(normalized, separator)) {
                    Result.success(true)
                } else {
                    val parent = parentPathOf(normalized, separator)
                    val name = fileNameOf(normalized, separator)
                    if (name.isBlank()) {
                        Result.success(true)
                    } else {
                        network.createFolder(parent, name)
                    }
                }
            }
        }
    }

    suspend fun deletePath(
        type: SyncEndpointType,
        desk: DiskBase,
        authorizedRoot: String,
        path: String,
        isDirectory: Boolean,
    ): Result<Boolean> {
        val securedPath = secureEndpointPath(
            type = type,
            desk = desk,
            authorizedRoot = authorizedRoot,
            path = path,
            operation = DestinationOperation.Delete,
        ).getOrElse { error -> return Result.failure(error) }
        return when (type) {
            SyncEndpointType.Local -> FileUtils.deleteFile(securedPath)
            SyncEndpointType.Device -> {
                val device = desk as? Device
                    ?: return Result.failure(IllegalStateException("设备端点不可用"))
                if (isDirectory) {
                    device.paths.deleteDirectory(securedPath)
                } else {
                    val result = device.files.delete(listOf(securedPath))
                    if (result.isFailure) {
                        Result.failure(result.exceptionOrNull() ?: IllegalStateException("删除失败"))
                    } else {
                        val value = result.getOrDefault(emptyList()).firstOrNull()?.getOrDefault(false) ?: true
                        Result.success(value)
                    }
                }
            }

            SyncEndpointType.Network -> {
                val network = desk as? NetworkAccess
                    ?: return Result.failure(IllegalStateException("网络端点不可用"))
                network.delete(securedPath, isDirectory)
            }
        }
    }

    suspend fun ensureDirectoryExists(
        type: SyncEndpointType,
        ref: String,
        desk: DiskBase,
        authorizedRoot: String,
        path: String,
        knownDirectories: MutableSet<String>,
        occupiedPaths: MutableSet<String>,
    ): Result<Boolean> {
        val separator = endpointSeparator(type, desk)
        val normalizedRoot = normalizePathForCompare(authorizedRoot, separator)
        val normalized = secureEndpointPath(
            type = type,
            desk = desk,
            authorizedRoot = normalizedRoot,
            path = path,
            operation = DestinationOperation.Create,
        ).getOrElse { error -> return Result.failure(error) }

        if (normalized.isBlank()) return Result.success(true)

        if (knownDirectories.contains(normalized)) {
            occupiedPaths.add(normalized)
            return Result.success(true)
        }

        val existsResult = readPathInfo(type, ref, desk, normalizedRoot, normalized)
        if (existsResult.isFailure) {
            return Result.failure(existsResult.exceptionOrNull() ?: IllegalStateException("读取目录失败"))
        }

        val existing = existsResult.getOrNull()
        if (existing?.isDirectory == true) {
            knownDirectories.add(normalized)
            occupiedPaths.add(normalized)
            return Result.success(true)
        }

        if (existing != null && !existing.isDirectory) {
            val deleteResult = deletePath(type, desk, normalizedRoot, normalized, false)
            if (deleteResult.isFailure || !deleteResult.getOrDefault(false)) {
                val error = deleteResult.exceptionOrNull() ?: IllegalStateException("目标路径与目录冲突")
                return Result.failure(error)
            }
        }

        val parent = parentPathOf(normalized, separator)
        if (normalized != normalizedRoot && parent != normalized) {
            val parentResult = ensureDirectoryExists(
                type = type,
                ref = ref,
                desk = desk,
                authorizedRoot = normalizedRoot,
                path = parent,
                knownDirectories = knownDirectories,
                occupiedPaths = occupiedPaths,
            )
            if (parentResult.isFailure) {
                return parentResult
            }
        }

        val createResult = createDirectory(type, desk, normalizedRoot, normalized)
        if (createResult.isFailure) {
            return Result.failure(createResult.exceptionOrNull() ?: IllegalStateException("创建目录失败"))
        }

        knownDirectories.add(normalized)
        occupiedPaths.add(normalized)
        return Result.success(createResult.getOrDefault(true))
    }

    private fun wrapReadResult(
        result: Result<FileSimpleInfo>,
        protocol: FileProtocol,
        protocolId: String,
        securedPath: String,
    ): Result<FileSimpleInfo?> {
        if (result.isSuccess) {
            val info = result.getOrThrow().withCopy(
                path = securedPath,
                protocol = protocol,
                protocolId = protocolId,
            )
            return Result.success(info)
        }

        val error = result.exceptionOrNull()
        if (isNotFoundMessage(error?.message)) {
            return Result.success(null)
        }

        return Result.failure(error ?: IllegalStateException("读取路径失败"))
    }

    private suspend fun readNetworkPathInfo(
        access: NetworkAccess,
        protocolId: String,
        path: String,
        separator: String,
    ): Result<FileSimpleInfo?> {
        if (isRootPath(path, separator)) {
            return Result.success(
                FileSimpleInfo.pathFileSimpleInfo(path).withCopy(
                    isDirectory = true,
                    protocol = FileProtocol.Network,
                    protocolId = protocolId,
                )
            )
        }

        val parent = parentPathOf(path, separator)
        val name = fileNameOf(path, separator)
        val listResult = access.getList(parent)
        if (listResult.isFailure) {
            val error = listResult.exceptionOrNull()
            if (isNotFoundMessage(error?.message)) {
                return Result.success(null)
            }
            return Result.failure(error ?: IllegalStateException("读取网络路径失败"))
        }

        val list = listResult.getOrDefault(emptyList())
        if (list.size > NetworkSecurityDefaults.networkWork.maxParsedItems) {
            return Result.failure(
                SecurityBoundaryException(
                    "PARSED_ITEMS",
                    "Sync network listing exceeds the configured item limit",
                )
            )
        }
        val match = list.firstOrNull { item ->
            val itemName = runCatching { UntrustedRelativePath.parse(item.name) }.getOrNull()
            itemName?.segments?.singleOrNull() == name &&
                normalizePathForCompare(item.path, separator) == path
        }

        return Result.success(
            match?.withCopy(
                path = path,
                name = name,
                protocol = FileProtocol.Network,
                protocolId = protocolId,
            )
        )
    }

    suspend fun resolveRelativeEndpointPath(
        type: SyncEndpointType,
        desk: DiskBase,
        authorizedRoot: String,
        relativePath: UntrustedRelativePath,
        operation: DestinationOperation,
    ): Result<String> {
        return if (type == SyncEndpointType.Local) {
            if (relativePath.segments.isEmpty()) {
                resolveContainedAbsoluteTarget(authorizedRoot, operation)
            } else {
                resolveContainedTransferPath(authorizedRoot, relativePath, operation)
            }
        } else {
            runCatching {
                joinValidatedTransferPath(
                    rootPath = normalizePathForCompare(authorizedRoot, endpointSeparator(type, desk)),
                    relativePath = relativePath,
                    separator = endpointSeparator(type, desk),
                )
            }
        }
    }

    private suspend fun secureEndpointPath(
        type: SyncEndpointType,
        desk: DiskBase,
        authorizedRoot: String,
        path: String,
        operation: DestinationOperation,
    ): Result<String> = runCatching {
        val separator = endpointSeparator(type, desk)
        val normalizedRoot = normalizePathForCompare(authorizedRoot, separator)
        val normalizedPath = normalizePathForCompare(path, separator)
        val relativePath = relativePathWithinEndpointRoot(
            authorizedRoot = normalizedRoot,
            targetPath = normalizedPath,
            separator = separator,
        )
        resolveRelativeEndpointPath(
            type = type,
            desk = desk,
            authorizedRoot = normalizedRoot,
            relativePath = relativePath,
            operation = operation,
        ).getOrThrow()
    }
}
