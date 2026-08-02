package com.folderspan.service.path

import com.folderspan.createSettings
import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.exception.AuthorityException
import com.folderspan.exception.EmptyDataException
import com.folderspan.extensions.getFileAndFolder
import com.folderspan.security.DestinationOperation
import com.folderspan.security.ContainedDestination
import com.folderspan.security.NetworkSecurityDefaults
import com.folderspan.security.SecurityBoundaryException
import com.folderspan.security.UntrustedRelativePath
import com.folderspan.security.platformDestinationContainment
import com.folderspan.security.platformHandleBoundLocalPathAccess
import com.folderspan.service.data.CreateDirectoryRequest
import com.folderspan.service.data.DeleteDirectoryRequest
import com.folderspan.service.data.ListRequest
import com.folderspan.service.data.PathExistsRequest
import com.folderspan.ui.state.device.DeviceCertificateState
import com.folderspan.utils.LogKit
import com.folderspan.utils.PathUtils
import com.folderspan.utils.SettingsUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

typealias DevicePathEntries = Map<Pair<FileProtocol, String>, MutableList<FileSimpleInfo>>

class DevicePathService internal constructor(
    private val deviceCertificateState: DeviceCertificateState,
    private val listDirectory: suspend (ContainedDestination) -> Result<List<FileSimpleInfo>>,
    private val listLimiter: DirectoryListLimiter,
    private val localDeviceIdProvider: () -> String,
) {
    constructor(
        deviceCertificateState: DeviceCertificateState,
        localDeviceIdProvider: () -> String = {
            createSettings().getString(SettingsUtils.KEY_DEVICE_ID, "")
        },
    ) : this(
        deviceCertificateState = deviceCertificateState,
        listDirectory = { destination ->
            withContext(Dispatchers.Default) {
                platformHandleBoundLocalPathAccess().list(destination)
            }
        },
        listLimiter = defaultDirectoryListLimiter(
            maxConcurrency = DEVICE_PATH_LIST_MAX_CONCURRENT_REQUESTS,
        ),
        localDeviceIdProvider = localDeviceIdProvider,
    )

    suspend fun list(authToken: String, request: ListRequest): Result<DevicePathEntries> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) {
            return Result.failure(authResult.exceptionOrNull() ?: AuthorityException("无效的认证令牌"))
        }
        if (request.path.isEmpty()) {
            return Result.failure(IllegalArgumentException("路径不能为空"))
        }
        val destination = resolveAuthorizedPath(
            authToken = authToken,
            targetPath = request.path,
            permission = "read",
            operation = DestinationOperation.Read,
        ).getOrElse { error -> return Result.failure(error) }

        val fileAndFolder = listLimiter.withPermit {
            listDirectory(destination)
        }
        if (fileAndFolder.isFailure) {
            val error = fileAndFolder.exceptionOrNull() ?: Exception("获取路径失败")
            if (error is EmptyDataException) {
                return Result.success(emptyMap())
            }
            return Result.failure(error)
        }
        val listedEntries = fileAndFolder.getOrDefault(emptyList())
        if (listedEntries.size > NetworkSecurityDefaults.networkWork.maxParsedItems) {
            return Result.failure(
                SecurityBoundaryException(
                    code = "DIRECTORY_ENTRY_LIMIT",
                    message = "目录条目数量超过设备接口安全上限",
                ),
            )
        }

        val localDeviceId = localDeviceIdProvider()
        return Result.success(
            buildDevicePathEntries(
                requestPath = destination.targetPath,
                localDeviceId = localDeviceId,
                fileSimpleInfos = listedEntries
            )
        )
    }

    suspend fun rootPaths(authToken: String): Result<List<PathInfo>> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) {
            return Result.failure(authResult.exceptionOrNull() ?: AuthorityException("无效的认证令牌"))
        }
        val denied = deviceCertificateState.checkPermission(authToken, "rootPaths", "read")
        if (denied) {
            return Result.failure(AuthorityException("没有权限访问根目录"))
        }
        val rootPaths = withContext(Dispatchers.Default) {
            PathUtils.getRootPaths()
        }
        val result = if (rootPaths.isFailure) {
            emptyList()
        } else {
            rootPaths.getOrNull() ?: emptyList()
        }
        return Result.success(result)
    }

    suspend fun exists(authToken: String, request: PathExistsRequest): Result<Boolean> {
        return executeBooleanPathOperation(
            authToken = authToken,
            path = request.path,
            permission = "read",
            emptyPathMessage = "路径不能为空",
            operation = DestinationOperation.Read,
        ) { destination ->
            platformHandleBoundLocalPathAccess().exists(destination).getOrThrow()
        }
    }

    suspend fun createDirectory(authToken: String, request: CreateDirectoryRequest): Result<Boolean> {
        return executeBooleanPathOperation(
            authToken = authToken,
            path = request.path,
            permission = "write",
            emptyPathMessage = "路径不能为空",
            operation = DestinationOperation.Create,
        ) { destination ->
            platformHandleBoundLocalPathAccess().createDirectories(destination).getOrThrow()
        }
    }

    suspend fun deleteDirectory(authToken: String, request: DeleteDirectoryRequest): Result<Boolean> {
        return executeBooleanPathOperation(
            authToken = authToken,
            path = request.path,
            permission = "remove",
            emptyPathMessage = "路径不能为空",
            operation = DestinationOperation.Delete,
        ) { destination ->
            platformHandleBoundLocalPathAccess().deleteDirectory(destination).getOrThrow()
        }
    }

    private suspend fun executeBooleanPathOperation(
        authToken: String,
        path: String,
        permission: String,
        emptyPathMessage: String,
        operation: DestinationOperation,
        block: (ContainedDestination) -> Boolean,
    ): Result<Boolean> {
        val authResult = ensureAuthorized(authToken)
        if (authResult.isFailure) {
            return Result.failure(authResult.exceptionOrNull() ?: AuthorityException("无效的认证令牌"))
        }
        if (path.isEmpty()) {
            return Result.failure(IllegalArgumentException(emptyPathMessage))
        }
        val destination = resolveAuthorizedPath(
            authToken = authToken,
            targetPath = path,
            permission = permission,
            operation = operation,
        ).getOrElse { error -> return Result.failure(error) }
        return withContext(Dispatchers.Default) {
            runCatching { block(destination) }
        }.onFailure { error ->
            LogKit.e("设备路径操作失败: permission=$permission, msg=${error.message}", error)
        }
    }

    private suspend fun resolveAuthorizedPath(
        authToken: String,
        targetPath: String,
        permission: String,
        operation: DestinationOperation,
    ): Result<ContainedDestination> = runCatching {
        val authorizedPath = deviceCertificateState.authorizedRootFor(
            token = authToken,
            path = targetPath,
            permission = permission,
        ) ?: throw AuthorityException("没有权限访问该路径")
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
            val parent = normalizedRoot
                .substringBeforeLast('/', missingDelimiterValue = "")
                .let { candidate ->
                    if (candidate.length == 2 && candidate[1] == ':') "$candidate/" else candidate
                }
            if (parent.isBlank()) {
                throw SecurityBoundaryException(
                    code = "INVALID_AUTHORIZED_ROOT",
                    message = "A filesystem root cannot be used as a direct device path target",
                )
            }
            rootForContainment = parent.replace("/", separator)
            relative = normalizedRoot.substringAfterLast('/')
        } else {
            val prefix = if (normalizedRoot == "/") "/" else "$normalizedRoot/"
            if (!normalizedTarget.startsWith(prefix, ignoreCase = ignoreCase)) {
                throw SecurityBoundaryException(
                    code = "DESTINATION_ESCAPE",
                    message = "Device path escapes the authorized permission root",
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
    }

    private fun ensureAuthorized(authToken: String): Result<Unit> {
        if (authToken.isBlank()) {
            return Result.failure(AuthorityException("无效的认证令牌"))
        }
        if (!deviceCertificateState.isTokenValid(authToken)) {
            return Result.failure(AuthorityException("无效的认证令牌"))
        }
        return Result.success(Unit)
    }

    companion object {
        private const val DEVICE_PATH_LIST_MAX_CONCURRENT_REQUESTS = 12
    }
}

fun buildDevicePathEntries(
    requestPath: String,
    localDeviceId: String,
    fileSimpleInfos: List<FileSimpleInfo>,
): DevicePathEntries {
    return buildProtocolPathEntries(
        localProtocol = FileProtocol.Device,
        localDeviceId = localDeviceId,
        fileSimpleInfos = fileSimpleInfos,
    ) { fileSimpleInfo ->
        fileSimpleInfo.path.replace(requestPath, "")
    }
}

fun buildProtocolPathEntries(
    localProtocol: FileProtocol,
    localDeviceId: String,
    fileSimpleInfos: List<FileSimpleInfo>,
    relativePath: (FileSimpleInfo) -> String,
): DevicePathEntries {
    return mutableMapOf<Pair<FileProtocol, String>, MutableList<FileSimpleInfo>>().apply {
        fileSimpleInfos.forEach { fileSimpleInfo ->
            val key = if (fileSimpleInfo.protocol == FileProtocol.Local) {
                Pair(localProtocol, localDeviceId)
            } else {
                Pair(fileSimpleInfo.protocol, fileSimpleInfo.protocolId)
            }

            val normalizedInfo = fileSimpleInfo.withCopy(
                path = relativePath(fileSimpleInfo),
                protocol = FileProtocol.Local,
                protocolId = ""
            )
            getOrPut(key) { mutableListOf() }.add(normalizedInfo)
        }
    }
}

fun restoreDevicePathEntries(
    requestPath: String,
    entries: DevicePathEntries,
): List<FileSimpleInfo> {
    return buildList {
        entries.forEach { (protocol, fileInfos) ->
            fileInfos.forEach { info ->
                add(
                    info.withCopy(
                        protocol = protocol.first,
                        protocolId = protocol.second,
                        path = requestPath + info.path
                    )
                )
            }
        }
    }
}
