package com.folderspan.service.file

import com.folderspan.createSettings
import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.exception.AuthorityException
import com.folderspan.extensions.parentPath
import com.folderspan.security.DestinationOperation
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.UntrustedRelativePath
import com.folderspan.security.platformDestinationContainment
import com.folderspan.service.data.*
import com.folderspan.service.http.client.HttpRouteClientManager.Companion.MAX_LENGTH
import com.folderspan.service.operation.*
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.utils.FileUtils
import com.folderspan.utils.LogKit
import com.folderspan.utils.PathUtils
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class PreparedWriteBytesRequest(
    val path: String,
    val fileSize: Long,
    val blockOffset: Long,
    val blockLength: Long,
)

data class PreparedReadBytesRequest(
    val path: String,
    val startOffset: Long,
    val endOffset: Long,
    val requestSize: Long,
)

class DeviceFileService(
    private val deviceCertificateState: DeviceCertificateState,
    private val maxByteRangeLength: Int = MAX_LENGTH,
    private val localDeviceIdProvider: () -> String = {
        createSettings().getString(SettingsUtils.KEY_DEVICE_ID, "")
    },
) {
    internal constructor(
        deviceCertificateState: DeviceCertificateState,
        maxByteRangeLength: Int = MAX_LENGTH,
        folderCreateParallelismProvider: () -> OperationParallelismConfig,
        folderCreateRuntimeMaxParallelismProvider: () -> Int,
        createFolder: suspend (String) -> Result<Boolean>,
        localDeviceIdProvider: () -> String = {
            createSettings().getString(SettingsUtils.KEY_DEVICE_ID, "")
        },
    ) : this(
        deviceCertificateState = deviceCertificateState,
        maxByteRangeLength = maxByteRangeLength,
        localDeviceIdProvider = localDeviceIdProvider,
    ) {
        this.folderCreateParallelismProvider = folderCreateParallelismProvider
        this.folderCreateRuntimeMaxParallelismProvider = folderCreateRuntimeMaxParallelismProvider
        this.createFolder = createFolder
    }

    private var folderCreateParallelismProvider: () -> OperationParallelismConfig = {
        resolveOperationParallelism(TraversalEndpointKind.Local)
    }
    private var folderCreateRuntimeMaxParallelismProvider: () -> Int = {
        resolveOperationRuntimeMaxParallelism(TraversalEndpointKind.Local)
    }
    private var createFolder: suspend (String) -> Result<Boolean> = { path -> FileUtils.createFolder(path) }

    suspend fun renames(authToken: String, request: RenameRequest): Result<List<Result<Boolean>>> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) return Result.failure(authResult.exceptionOrNull()!!)
        if (request.renameInfos.isEmpty()) {
            return Result.failure(IllegalArgumentException("重命名信息不能为空"))
        }

        val results = request.renameInfos.map { renameInfo ->
            if (renameInfo.hasEmptyField()) {
                return@map Result.failure(IllegalArgumentException("重命名参数无效"))
            }
            if (!renameInfo.oldName.isSafeRenameFileName() || !renameInfo.newName.isSafeRenameFileName()) {
                return@map Result.failure(IllegalArgumentException("重命名文件名无效"))
            }
            val separator = PathUtils.getPathSeparator()
            val oldPath = "${renameInfo.path}$separator${renameInfo.oldName}"
            val oldTarget = resolveAuthorizedDestination(
                authToken = authToken,
                permissionPath = oldPath,
                targetPath = oldPath,
                permission = "rename",
                operation = DestinationOperation.Rename,
            ).getOrElse { return@map Result.failure(it) }
            val renameRoot = oldTarget.parentPath(separator)
            val newTarget = platformDestinationContainment()
                .resolve(
                    authorizedRoot = renameRoot,
                    relativePath = UntrustedRelativePath.parse(renameInfo.newName),
                    operation = DestinationOperation.Rename,
                )
                .getOrElse { return@map Result.failure(it) }
                .targetPath
            withContext(Dispatchers.Default) {
                FileUtils.rename(
                    oldTarget.parentPath(separator),
                    oldTarget.substringAfterLast(separator),
                    newTarget.substringAfterLast(separator),
                )
            }
        }
        return Result.success(results)
    }

    suspend fun createFolders(authToken: String, request: CreateFolderRequest): Result<List<Result<Boolean>>> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) return Result.failure(authResult.exceptionOrNull()!!)
        if (request.paths.isEmpty()) {
            return Result.failure(IllegalArgumentException("文件夹名称不能为空"))
        }

        val separator = PathUtils.getPathSeparator()
        val results = MutableList<Result<Boolean>?>(request.paths.size) { null }
        val createRequests = mutableListOf<IndexedFolderCreateRequest>()
        request.paths.forEachIndexed { index, path ->
            val parentPath = path.parentPath(separator)
            val targetPath = resolveAuthorizedDestination(
                authToken = authToken,
                permissionPath = parentPath,
                targetPath = path,
                permission = "write",
                operation = DestinationOperation.Create,
            ).getOrElse { error ->
                results[index] = Result.failure(error)
                return@forEachIndexed
            }
            createRequests += IndexedFolderCreateRequest(index, targetPath)
        }
        val resultMutex = Mutex()
        processItemsAdaptive(
            items = createRequests,
            config = folderCreateParallelismProvider(),
            dynamicMaxParallelismProvider = folderCreateRuntimeMaxParallelismProvider,
        ) { requestItem ->
            val result = try {
                createFolder(requestItem.path)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (error: Throwable) {
                Result.failure(error)
            }
            resultMutex.withLock {
                results[requestItem.index] = result
            }
        }
        return Result.success(
            results.map { result ->
                result ?: Result.failure(IllegalStateException("创建文件夹未执行"))
            }
        )
    }

    suspend fun createFiles(authToken: String, request: CreateFileRequest): Result<List<Result<Boolean>>> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) return Result.failure(authResult.exceptionOrNull()!!)
        if (request.paths.isEmpty()) {
            return Result.failure(IllegalArgumentException("文件名称不能为空"))
        }

        val separator = PathUtils.getPathSeparator()
        val results = request.paths.map { path ->
            val parentPath = path.parentPath(separator)
            val targetPath = resolveAuthorizedDestination(
                authToken = authToken,
                permissionPath = parentPath,
                targetPath = path,
                permission = "write",
                operation = DestinationOperation.Create,
            ).getOrElse { return@map Result.failure(it) }
            withContext(Dispatchers.Default) {
                FileUtils.createFile(targetPath)
            }
        }
        return Result.success(results)
    }

    suspend fun deletes(authToken: String, request: DeleteRequest): Result<List<Result<Boolean>>> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) return Result.failure(authResult.exceptionOrNull()!!)
        if (request.paths.isEmpty()) {
            return Result.failure(IllegalArgumentException("删除路径不能为空"))
        }

        val results = request.paths.map { path ->
            val targetPath = resolveAuthorizedDestination(
                authToken = authToken,
                permissionPath = path,
                targetPath = path,
                permission = "remove",
                operation = DestinationOperation.Delete,
            ).getOrElse { return@map Result.failure(it) }
            withContext(Dispatchers.Default) {
                FileUtils.deleteFile(targetPath)
            }
        }
        return Result.success(results)
    }

    suspend fun writeBytes(authToken: String, request: WriteBytesRequest): Result<Boolean> {
        val prepared = prepareWriteBytes(authToken, request.toStreamRequest()).getOrElse {
            return Result.failure(it)
        }
        if (request.byteArray.size.toLong() != prepared.blockLength) {
            return Result.failure(IllegalArgumentException("数据大小与声明的块长度不匹配"))
        }
        return FileUtils.writeBytes(
            prepared.path,
            prepared.fileSize,
            request.byteArray,
            prepared.blockOffset
        )
    }

    suspend fun prepareWriteBytes(
        authToken: String,
        request: WriteBytesStreamRequest,
        maxBlockLength: Long = maxByteRangeLength.toLong(),
    ): Result<PreparedWriteBytesRequest> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) return Result.failure(authResult.exceptionOrNull()!!)

        val resolvedFileSize = request.resolveFileSize().getOrElse { return Result.failure(it) }
        if (request.blockIndex < 0L || request.blockLength < 0L || request.path.isEmpty()) {
            return Result.failure(IllegalArgumentException("写入参数无效"))
        }
        val containedPath = resolveAuthorizedDestination(
            authToken = authToken,
            permissionPath = request.path,
            targetPath = request.path,
            permission = "write",
            operation = DestinationOperation.Write,
        ).getOrElse { return Result.failure(it) }
        val maxBlockSize = maxBlockLength.coerceAtLeast(0L)
        if (request.blockLength > maxBlockSize) {
            return Result.failure(IllegalArgumentException("单次写入数据过大"))
        }
        // 旧客户端没有 blockStartOffset，只能按历史 8MB blockIndex 解释偏移。
        val blockOffset = request.resolveBlockStartOffset(MAX_LENGTH.toLong()).getOrElse {
            return Result.failure(it)
        }
        val blockEnd = blockOffset + request.blockLength
        if (blockEnd > resolvedFileSize) {
            return Result.failure(IllegalArgumentException("块范围超过文件大小"))
        }
        return Result.success(
            PreparedWriteBytesRequest(
                path = containedPath,
                fileSize = resolvedFileSize,
                blockOffset = blockOffset,
                blockLength = request.blockLength,
            )
        )
    }

    suspend fun readBytes(authToken: String, request: ReadBytesRequest): Result<ByteArray> {
        val prepared = prepareReadBytes(authToken, request).getOrElse {
            return Result.failure(it)
        }
        return withContext(Dispatchers.Default) {
            FileUtils.readFileRange(prepared.path, prepared.startOffset, prepared.endOffset)
        }.mapCatching { data ->
            if (data.size.toLong() != prepared.requestSize) {
                throw IllegalStateException("读取的数据长度与请求范围不匹配")
            }
            data
        }
    }

    suspend fun prepareReadBytes(
        authToken: String,
        request: ReadBytesRequest,
        maxRangeLength: Long = maxByteRangeLength.toLong(),
    ): Result<PreparedReadBytesRequest> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) return Result.failure(authResult.exceptionOrNull()!!)

        if (deviceCertificateState.checkPermission(authToken, request.path, "read")) {
            return Result.failure(AuthorityException("没有权限读取该路径"))
        }
        if (request.startOffset < 0L || request.endOffset < 0L || request.path.isEmpty() || request.startOffset > request.endOffset) {
            return Result.failure(IllegalArgumentException("读取参数无效"))
        }
        val maxBlockSize = maxRangeLength.coerceAtLeast(0L)
        val requestSize = request.endOffset - request.startOffset
        if (requestSize > maxBlockSize) {
            return Result.failure(IllegalArgumentException("单次读取数据过大"))
        }
        val fileInfo = withContext(Dispatchers.Default) {
            FileUtils.getFile(request.path)
        }.getOrElse { error ->
            return Result.failure(error)
        }
        if (fileInfo.isDirectory) {
            return Result.failure(IllegalArgumentException("暂不支持目录读取"))
        }
        if (request.endOffset > fileInfo.size) {
            return Result.failure(IllegalArgumentException("读取范围超过文件大小"))
        }
        return Result.success(
            PreparedReadBytesRequest(
                path = request.path,
                startOffset = request.startOffset,
                endOffset = request.endOffset,
                requestSize = requestSize,
            )
        )
    }

    suspend fun prepareStreamFile(
        authToken: String,
        request: DeviceStreamFileRequest,
        maxRangeLength: Long,
    ): Result<PreparedReadBytesRequest> = prepareReadBytes(
        authToken = authToken,
        request = ReadBytesRequest(
            path = request.path,
            startOffset = request.startOffset,
            endOffset = request.endOffset,
        ),
        maxRangeLength = maxRangeLength,
    )

    suspend fun getFileByPath(authToken: String, request: GetFileByPathRequest): Result<FileSimpleInfo> {
        return getFileSimpleInfo(
            authToken = authToken,
            path = request.path,
            load = { FileUtils.getFile(request.path) }
        )
    }

    suspend fun getFileByPathAndName(authToken: String, request: GetFileByPathAndNameRequest): Result<FileSimpleInfo> {
        val fullPath = "${request.path}${PathUtils.getPathSeparator()}${request.name}"
        return getFileSimpleInfo(
            authToken = authToken,
            path = fullPath,
            validate = {
                if (request.path.isEmpty() || request.name.isEmpty()) {
                    Result.failure(IllegalArgumentException("路径和文件名不能为空"))
                } else {
                    Result.success(Unit)
                }
            },
            load = { FileUtils.getFile(request.path, request.name) }
        )
    }

    suspend fun getFileInfoByPath(authToken: String, request: GetFileByPathRequest): Result<FileInfo> {
        return getFileInfo(
            authToken = authToken,
            path = request.path,
            load = { FileUtils.getFileInfo(request.path) }
        )
    }

    suspend fun getFileInfoByPathAndName(authToken: String, request: GetFileByPathAndNameRequest): Result<FileInfo> {
        val fullPath = "${request.path}${PathUtils.getPathSeparator()}${request.name}"
        return getFileInfo(
            authToken = authToken,
            path = fullPath,
            validate = {
                if (request.path.isEmpty() || request.name.isEmpty()) {
                    Result.failure(IllegalArgumentException("路径和文件名不能为空"))
                } else {
                    Result.success(Unit)
                }
            },
            load = { FileUtils.getFileInfo(fullPath) }
        )
    }

    suspend fun readFileLines(authToken: String, request: ReadFileLinesRequest): Result<List<String>> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) return Result.failure(authResult.exceptionOrNull()!!)
        if (deviceCertificateState.checkPermission(authToken, request.path, "read")) {
            return Result.failure(AuthorityException("没有权限读取该文件"))
        }
        if (request.path.isEmpty()) {
            return Result.failure(IllegalArgumentException("路径不能为空"))
        }
        return withContext(Dispatchers.Default) {
            runCatching { FileUtils.readFileLines(request.path) }
        }.onFailure { error ->
            LogKit.e("读取文件行失败: ${error.message}", error)
        }
    }

    suspend fun appendToFile(authToken: String, request: AppendToFileRequest): Result<Boolean> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) return Result.failure(authResult.exceptionOrNull()!!)
        if (deviceCertificateState.checkPermission(authToken, request.path, "write")) {
            return Result.failure(AuthorityException("没有权限写入该文件"))
        }
        if (request.path.isEmpty()) {
            return Result.failure(IllegalArgumentException("路径不能为空"))
        }
        return withContext(Dispatchers.Default) {
            runCatching {
                FileUtils.appendToFile(request.path, request.content)
                true
            }
        }.onFailure { error ->
            LogKit.e("追加文件内容失败: ${error.message}", error)
        }
    }

    suspend fun prepareStreamRead(authToken: String, path: String): Result<FileSimpleInfo> {
        return getFileSimpleInfo(
            authToken = authToken,
            path = path,
            load = { FileUtils.getFile(path) }
        ).mapCatching { info ->
            if (info.isDirectory) {
                throw IllegalArgumentException("暂不支持目录流传输")
            }
            info
        }
    }

    suspend fun prepareStreamWrite(authToken: String, path: String, fileSize: Long): Result<Boolean> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) return Result.failure(authResult.exceptionOrNull()!!)
        if (path.isEmpty()) {
            return Result.failure(IllegalArgumentException("路径不能为空"))
        }
        if (fileSize < 0L) {
            return Result.failure(IllegalArgumentException("文件大小无效"))
        }
        if (deviceCertificateState.checkPermission(authToken, path, "write")) {
            return Result.failure(AuthorityException("没有权限写入该路径"))
        }
        return Result.success(true)
    }

    private suspend fun getFileSimpleInfo(
        authToken: String,
        path: String,
        validate: () -> Result<Unit> = {
            if (path.isEmpty()) Result.failure(IllegalArgumentException("路径不能为空"))
            else Result.success(Unit)
        },
        load: () -> Result<FileSimpleInfo>,
    ): Result<FileSimpleInfo> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) return Result.failure(authResult.exceptionOrNull()!!)
        if (deviceCertificateState.checkPermission(authToken, path, "read")) {
            return Result.failure(AuthorityException("没有权限访问该路径"))
        }
        val validateResult = validate()
        if (validateResult.isFailure) return Result.failure(validateResult.exceptionOrNull()!!)
        val info = withContext(Dispatchers.Default) {
            load()
        }.getOrElse { error ->
            return Result.failure(error)
        }
        return Result.success(info.withCopy(protocol = FileProtocol.Device, protocolId = localDeviceIdProvider()))
    }

    private suspend fun getFileInfo(
        authToken: String,
        path: String,
        validate: () -> Result<Unit> = {
            if (path.isEmpty()) Result.failure(IllegalArgumentException("路径不能为空"))
            else Result.success(Unit)
        },
        load: () -> Result<FileInfo>,
    ): Result<FileInfo> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) return Result.failure(authResult.exceptionOrNull()!!)
        if (deviceCertificateState.checkPermission(authToken, path, "read")) {
            return Result.failure(AuthorityException("没有权限访问该路径"))
        }
        val validateResult = validate()
        if (validateResult.isFailure) return Result.failure(validateResult.exceptionOrNull()!!)
        val info = withContext(Dispatchers.Default) {
            load()
        }.getOrElse { error ->
            return Result.failure(error)
        }
        return Result.success(info.copy(protocol = FileProtocol.Device, protocolId = localDeviceIdProvider()))
    }

    private fun ensureAuthorized(authToken: String): Result<Unit> {
        if (authToken.isBlank()) return Result.failure(AuthorityException("无效的认证令牌"))
        if (!deviceCertificateState.isTokenValid(authToken)) {
            return Result.failure(AuthorityException("无效的认证令牌"))
        }
        return Result.success(Unit)
    }

    private suspend fun resolveAuthorizedDestination(
        authToken: String,
        permissionPath: String,
        targetPath: String,
        permission: String,
        operation: DestinationOperation,
    ): Result<String> = runCatching {
        val authorizedPath = deviceCertificateState.authorizedRootFor(
            token = authToken,
            path = permissionPath,
            permission = permission,
        ) ?: throw AuthorityException("没有权限")
        val separator = PathUtils.getPathSeparator().ifBlank { "/" }
        val rootWithForwardSeparators = authorizedPath.replace('\\', '/')
        val normalizedRoot = rootWithForwardSeparators.trimEnd('/').ifBlank {
            if (rootWithForwardSeparators.startsWith('/')) "/" else ""
        }
        val normalizedTarget = targetPath.replace('\\', '/').trimEnd('/')
        val ignoreCase = separator == "\\"
        val rootForContainment: String
        val relative: String
        if (normalizedTarget.equals(normalizedRoot, ignoreCase = ignoreCase)) {
            val parent = normalizedRoot.substringBeforeLast('/', missingDelimiterValue = "")
            if (parent.isBlank()) {
                throw SecurityBoundaryException(
                    code = "INVALID_AUTHORIZED_ROOT",
                    message = "A filesystem root cannot be used as a direct mutation target",
                )
            }
            rootForContainment = parent.replace("/", separator)
            relative = normalizedRoot.substringAfterLast('/')
        } else {
            val prefix = if (normalizedRoot == "/") "/" else "$normalizedRoot/"
            if (!normalizedTarget.startsWith(prefix, ignoreCase = ignoreCase)) {
                throw SecurityBoundaryException(
                    code = "DESTINATION_ESCAPE",
                    message = "Destination escapes the authorized permission root",
                )
            }
            rootForContainment = authorizedPath
            relative = normalizedTarget.substring(prefix.length)
        }
        platformDestinationContainment()
            .resolve(
                authorizedRoot = rootForContainment,
                relativePath = UntrustedRelativePath.parse(relative),
                operation = operation,
            )
            .getOrThrow()
            .targetPath
    }

    private fun String.isSafeRenameFileName(): Boolean {
        return isNotBlank() &&
            this != "." &&
            this != ".." &&
            !contains('\u0000') &&
            !contains('/') &&
            !contains('\\')
    }

    private data class IndexedFolderCreateRequest(
        val index: Int,
        val path: String,
    )
}
