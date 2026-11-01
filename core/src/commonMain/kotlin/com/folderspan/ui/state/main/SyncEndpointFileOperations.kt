package com.folderspan.ui.state.main

import com.folderspan.data.StatusEnum
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.main.DiskBase
import com.folderspan.data.main.device.Device
import com.folderspan.data.main.network.Network
import com.folderspan.data.main.network.NetworkAccess
import com.folderspan.data.main.network.ChunkReadableNetworkAccess
import com.folderspan.ui.state.file.IGNORE_FILE_OPERATION_MAX_BYTES
import com.folderspan.exception.EmptyDataException
import com.folderspan.service.network.StorageEntryNotFoundException
import com.folderspan.utils.FileAccessPermission
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import strings.AppStrings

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
        path: String,
        location: FileSimpleInfo? = null,
    ): Result<FileSimpleInfo?> {
        val separator = endpointSeparator(type, desk)
        val normalized = normalizePathForCompare(path, separator)

        return when (type) {
            SyncEndpointType.Local -> {
                wrapReadResult(
                    FileUtils.getFile(FileAccessPermission.Allowed, normalized),
                    FileProtocol.Local,
                    "",
                )
            }

            SyncEndpointType.Device -> {
                val device = desk as? Device
                    ?: return Result.failure(IllegalStateException(AppStrings.ui_device_endpoint_unavailable))
                wrapReadResult(device.files.get(normalized), FileProtocol.Device, ref)
            }

            SyncEndpointType.Network -> {
                val network = desk as? NetworkAccess
                    ?: return Result.failure(IllegalStateException(AppStrings.ui_network_endpoint_unavailable))
                readNetworkPathInfo(network, ref, normalized, separator, location)
            }
        }
    }

    suspend fun listChildren(
        type: SyncEndpointType,
        ref: String,
        desk: DiskBase,
        path: String,
        location: FileSimpleInfo? = null,
    ): Result<List<FileSimpleInfo>> {
        val result = when (type) {
            SyncEndpointType.Local -> PathUtils.getFileAndFolder(FileAccessPermission.Allowed, path)
            SyncEndpointType.Device -> {
                val device = desk as? Device
                    ?: return Result.failure(IllegalStateException(AppStrings.ui_device_endpoint_unavailable))
                device.paths.getList(path)
            }

            SyncEndpointType.Network -> {
                val network = desk as? NetworkAccess
                    ?: return Result.failure(IllegalStateException(AppStrings.ui_network_endpoint_unavailable))
                network.getList(location?.withCopy(path = path) ?: FileSimpleInfo.pathFileSimpleInfo(path))
            }
        }

        if (result.isFailure) {
            val error = result.exceptionOrNull() ?: IllegalStateException(AppStrings.ui_failed_read_directory)
            if (error is EmptyDataException) {
                return Result.success(emptyList())
            }
            return Result.failure(error)
        }

        val protocol = toProtocol(type)
        val list = result.getOrDefault(emptyList()).map { item ->
            item.withCopy(
                protocol = protocol,
                protocolId = ref,
            )
        }
        return Result.success(list)
    }

    suspend fun readIgnoreLines(type: SyncEndpointType, desk: DiskBase, file: FileSimpleInfo): Result<List<String>> {
        if (file.isDirectory || file.isSymbolicLink || file.size !in 0..IGNORE_FILE_OPERATION_MAX_BYTES.toLong()) {
            return Result.failure(IllegalArgumentException(AppStrings.operation_ignore_file_unreadable))
        }
        return when (type) {
            SyncEndpointType.Local -> runCatching { FileUtils.readFileLines(FileAccessPermission.Allowed, file.path) }
            SyncEndpointType.Device -> (desk as? Device)?.files?.readLines(file.path)
                ?: Result.failure(IllegalStateException(AppStrings.ui_device_endpoint_unavailable))
            SyncEndpointType.Network -> {
                val reader = desk as? ChunkReadableNetworkAccess
                    ?: return Result.failure(IllegalStateException(AppStrings.operation_ignore_network_read_not_supported))
                val chunks = mutableListOf<ByteArray>()
                var size = 0
                val result = reader.downloadFileByChunks(Task(taskType = TaskType.Copy, status = StatusEnum.LOADING), file) { chunk, _ ->
                    if (chunk.size > IGNORE_FILE_OPERATION_MAX_BYTES - size) Result.failure(IllegalArgumentException(AppStrings.operation_ignore_file_unreadable))
                    else { chunks.add(chunk); size += chunk.size; Result.success(Unit) }
                }
                result.map {
                    val bytes = ByteArray(size)
                    var offset = 0
                    for (chunk in chunks) { chunk.copyInto(bytes, offset); offset += chunk.size }
                    bytes.decodeToString().lines()
                }
            }
        }
    }

    suspend fun createDirectory(
        type: SyncEndpointType,
        desk: DiskBase,
        path: String,
        location: FileSimpleInfo? = null,
    ): Result<Boolean> {
        val separator = endpointSeparator(type, desk)
        val normalized = normalizePathForCompare(path, separator)

        return when (type) {
            SyncEndpointType.Local -> FileUtils.createFolder(FileAccessPermission.Allowed, normalized)
            SyncEndpointType.Device -> {
                val device = desk as? Device
                    ?: return Result.failure(IllegalStateException(AppStrings.ui_device_endpoint_unavailable))
                device.paths.createDirectory(normalized)
            }

            SyncEndpointType.Network -> {
                val network = desk as? NetworkAccess
                    ?: return Result.failure(IllegalStateException(AppStrings.ui_network_endpoint_unavailable))
                if (isRootPath(normalized, separator)) {
                    Result.success(true)
                } else {
                    val name = fileNameOf(normalized, separator)
                    if (name.isBlank()) {
                        Result.success(true)
                    } else {
                        network.createFolder(location?.withCopy(path = normalized)?.storagePath ?: FileSimpleInfo.pathFileSimpleInfo(normalized).storagePath)
                    }
                }
            }
        }
    }

    suspend fun deletePath(
        type: SyncEndpointType,
        desk: DiskBase,
        path: String,
        isDirectory: Boolean,
        location: FileSimpleInfo? = null,
    ): Result<Boolean> {
        return when (type) {
            SyncEndpointType.Local -> FileUtils.deleteFile(FileAccessPermission.Allowed, path)
            SyncEndpointType.Device -> {
                val device = desk as? Device
                    ?: return Result.failure(IllegalStateException(AppStrings.ui_device_endpoint_unavailable))
                if (isDirectory) {
                    device.paths.deleteDirectory(path)
                } else {
                    val result = device.files.delete(listOf(path))
                    if (result.isFailure) {
                        Result.failure(result.exceptionOrNull() ?: IllegalStateException(AppStrings.ui_delete_failed))
                    } else {
                        val value = result.getOrDefault(emptyList()).firstOrNull()?.getOrDefault(false) ?: true
                        Result.success(value)
                    }
                }
            }

            SyncEndpointType.Network -> {
                val network = desk as? NetworkAccess
                    ?: return Result.failure(IllegalStateException(AppStrings.ui_network_endpoint_unavailable))
                network.delete((location ?: FileSimpleInfo.pathFileSimpleInfo(path)).withCopy(path = path, isDirectory = isDirectory))
            }
        }
    }

    suspend fun ensureDirectoryExists(
        type: SyncEndpointType,
        ref: String,
        desk: DiskBase,
        path: String,
        knownDirectories: MutableSet<String>,
        occupiedPaths: MutableSet<String>,
        location: FileSimpleInfo? = null,
    ): Result<Boolean> {
        val separator = endpointSeparator(type, desk)
        val normalized = normalizePathForCompare(path, separator)

        if (normalized.isBlank()) return Result.success(true)
        if (isRootPath(normalized, separator)) {
            knownDirectories.add(normalized)
            occupiedPaths.add(normalized)
            return Result.success(true)
        }

        if (knownDirectories.contains(normalized)) {
            occupiedPaths.add(normalized)
            return Result.success(true)
        }

        val existsResult = readPathInfo(type, ref, desk, normalized, location)
        if (existsResult.isFailure) {
            return Result.failure(existsResult.exceptionOrNull() ?: IllegalStateException(AppStrings.ui_failed_read_directory))
        }

        val existing = existsResult.getOrNull()
        if (existing?.isDirectory == true) {
            knownDirectories.add(normalized)
            occupiedPaths.add(normalized)
            return Result.success(true)
        }

        if (existing != null && !existing.isDirectory) {
            val deleteResult = deletePath(type, desk, normalized, false, existing)
            if (deleteResult.isFailure || !deleteResult.getOrDefault(false)) {
                val error = deleteResult.exceptionOrNull() ?: IllegalStateException(AppStrings.ui_target_path_and_directory_conflict)
                return Result.failure(error)
            }
        }

        val parent = parentPathOf(normalized, separator)
        if (parent != normalized) {
            val parentResult = ensureDirectoryExists(
                type = type,
                ref = ref,
                desk = desk,
                path = parent,
                knownDirectories = knownDirectories,
                occupiedPaths = occupiedPaths,
                location = location,
            )
            if (parentResult.isFailure) {
                return parentResult
            }
        }

        val createResult = createDirectory(type, desk, normalized, location)
        if (createResult.isFailure || !createResult.getOrDefault(false)) {
            return Result.failure(createResult.exceptionOrNull() ?: IllegalStateException(AppStrings.ui_failed_create_directory))
        }

        knownDirectories.add(normalized)
        occupiedPaths.add(normalized)
        return Result.success(createResult.getOrDefault(true))
    }

    private fun wrapReadResult(
        result: Result<FileSimpleInfo>,
        protocol: FileProtocol,
        protocolId: String,
    ): Result<FileSimpleInfo?> {
        if (result.isSuccess) {
            val info = result.getOrThrow().withCopy(protocol = protocol, protocolId = protocolId)
            return Result.success(info)
        }

        val error = result.exceptionOrNull()
        if (isNotFoundMessage(error?.message)) {
            return Result.success(null)
        }

        return Result.failure(error ?: IllegalStateException(AppStrings.ui_read_path_failed))
    }

    private suspend fun readNetworkPathInfo(
        access: NetworkAccess,
        protocolId: String,
        path: String,
        separator: String,
        location: FileSimpleInfo?,
    ): Result<FileSimpleInfo?> {
        val selected = location?.withCopy(path = path)
        if (selected?.storageReference != null) {
            val result = access.getFile(selected)
            val error = result.exceptionOrNull()
            return if (error is StorageEntryNotFoundException) Result.success(null)
            else result.map { it.withCopy(protocol = FileProtocol.Network, protocolId = protocolId) }
        }
        if (isRootPath(path, separator)) {
            val root = (access as? Network)?.getFile(path)?.getOrNull()
            return Result.success(
                (root ?: FileSimpleInfo.pathFileSimpleInfo(path)).withCopy(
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
            return Result.failure(error ?: IllegalStateException(AppStrings.ui_read_the_network_path_failed))
        }

        val list = listResult.getOrDefault(emptyList())
        val matches = list.filter { item ->
            normalizePathForCompare(item.path, separator) == path || item.name == name
        }

        if (matches.size > 1) return Result.failure(IllegalStateException("Storage path is ambiguous; select the item from the file list"))
        return Result.success(matches.singleOrNull()?.withCopy(protocol = FileProtocol.Network, protocolId = protocolId))
    }
}
