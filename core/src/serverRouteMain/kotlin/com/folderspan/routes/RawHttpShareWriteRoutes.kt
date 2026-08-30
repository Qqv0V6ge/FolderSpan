package com.folderspan.routes

import com.folderspan.utils.FileAccessPermission
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.exception.AuthorityException
import com.folderspan.exception.EmptyDataException
import com.folderspan.exception.ParameterErrorException
import com.folderspan.extensions.parsePath
import com.folderspan.service.data.CreateFileRequest
import com.folderspan.service.data.CreateFolderRequest
import com.folderspan.service.data.DeleteRequest
import com.folderspan.service.data.RenameInfo
import com.folderspan.service.data.RenameRequest
import com.folderspan.service.data.ShareCapabilities
import com.folderspan.service.data.WriteBytesStreamRequest
import com.folderspan.service.data.toSerializableResult
import com.folderspan.service.http.client.HttpRouteClientManager
import com.folderspan.ui.state.file.FileShareState
import com.folderspan.ui.state.file.ShareTokenFingerprint
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import com.folderspan.utils.ProtoBufCodec
import kotlin.io.encoding.Base64
import strings.AppStrings

internal enum class ShareWriteOperation {
    Upload,
    Rename,
    Delete,
}

internal data class AuthorizedShareTarget(
    val absolutePath: String,
    val rootPath: String,
    val relativeSegments: List<String>,
    val allowHidden: Boolean,
    val capabilities: ShareCapabilities,
)

internal suspend fun RawHttpApiDispatcher.handleShareCreateFolders(request: RawHttpRequest): RawHttpResponse {
    val body = request.decodeProtobuf<CreateFolderRequest>()
    return shareBatchResponse(body.paths.map { path ->
        runCatching {
            val target = fileShareState.resolveAuthorizedShareCreateTarget(
                request.authToken(),
                path,
                request.buildShareTokenFingerprint(),
                ShareWriteOperation.Upload,
            )
            FileUtils.createFolder(FileAccessPermission.Allowed, target.absolutePath).getOrThrow()
        }
    })
}

internal suspend fun RawHttpApiDispatcher.handleShareCreateFiles(request: RawHttpRequest): RawHttpResponse {
    val body = request.decodeProtobuf<CreateFileRequest>()
    return shareBatchResponse(body.paths.map { path ->
        runCatching {
            val target = fileShareState.resolveAuthorizedShareCreateTarget(
                request.authToken(),
                path,
                request.buildShareTokenFingerprint(),
                ShareWriteOperation.Upload,
            )
            FileUtils.createFile(FileAccessPermission.Allowed, target.absolutePath).getOrThrow()
        }
    })
}

internal suspend fun RawHttpApiDispatcher.handleShareRenames(request: RawHttpRequest): RawHttpResponse {
    val body = request.decodeProtobuf<RenameRequest>()
    return shareBatchResponse(body.renameInfos.map { info ->
        runCatching { renameSharedItem(fileShareState, request, info) }
    })
}

private suspend fun renameSharedItem(
    fileShareState: FileShareState,
    request: RawHttpRequest,
    info: RenameInfo,
): Boolean {
    if (info.hasEmptyField() || !info.oldName.isSafeShareFileName() || !info.newName.isSafeShareFileName()) {
        throw ParameterErrorException(AppStrings.ui_shared_renaming_of_parameters_is_invalid)
    }
    val parent = info.path.normalizedShareEndpointPath()
    val sourcePath = parent.appendShareName(info.oldName)
    val targetPath = parent.appendShareName(info.newName)
    val fingerprint = request.buildShareTokenFingerprint()
    val source = fileShareState.resolveAuthorizedShareExistingTarget(
        request.authToken(), sourcePath, fingerprint, ShareWriteOperation.Rename,
    )
    val target = fileShareState.resolveAuthorizedShareCreateTarget(
        request.authToken(), targetPath, fingerprint, ShareWriteOperation.Rename,
    )
    if (source.rootPath != target.rootPath || source.relativeSegments.dropLast(1) != target.relativeSegments.dropLast(1)) {
        throw AuthorityException(AppStrings.ui_shared_renaming_cannot_cross_the_authorization_directory)
    }
    val separator = PathUtils.getPathSeparator()
    val parentPath = source.absolutePath.substringBeforeLast(separator, "")
    if (parentPath.isBlank()) throw ParameterErrorException(AppStrings.ui_shared_root_directory_cannot_be_renamed)
    return FileUtils.rename(FileAccessPermission.Allowed, parentPath, info.oldName, info.newName).getOrThrow()
}

internal suspend fun RawHttpApiDispatcher.handleShareDeletes(request: RawHttpRequest): RawHttpResponse {
    val body = request.decodeProtobuf<DeleteRequest>()
    val results = MutableList<Result<Boolean>>(body.paths.size) {
        Result.failure(IllegalStateException(AppStrings.ui_delete_the_remaining_task))
    }
    body.paths.withIndex()
        .sortedByDescending { indexed -> indexed.value.parsePath().size }
        .forEach { indexed ->
            results[indexed.index] = runCatching {
                val target = fileShareState.resolveAuthorizedShareExistingTarget(
                    request.authToken(),
                    indexed.value,
                    request.buildShareTokenFingerprint(),
                    ShareWriteOperation.Delete,
                )
                if (target.relativeSegments.isEmpty()) throw AuthorityException(AppStrings.ui_shared_root_directory_cannot_be_deleted)
                FileUtils.deleteFile(FileAccessPermission.Allowed, target.absolutePath).getOrThrow()
            }
        }
    return shareBatchResponse(results)
}

internal suspend fun RawHttpApiDispatcher.handleShareStreamUpload(request: RawHttpRequest): RawHttpResponse {
    val metadataHeader = request.writeBytesMetadataHeader()
        ?: return shareFailure(IllegalArgumentException(AppStrings.ui_missing_metadata_writing))
    val metadata = runCatching {
        ProtoBufCodec.decode<WriteBytesStreamRequest>(Base64.decode(metadataHeader))
    }.getOrElse { return shareFailure(IllegalArgumentException(AppStrings.error_write_metadata_invalid, it)) }
    val token = request.authToken()
    val target = runCatching {
        fileShareState.resolveAuthorizedShareCreateTarget(
            token,
            metadata.path,
            request.buildShareTokenFingerprint(),
            ShareWriteOperation.Upload,
            allowExistingUploadTemp = true,
        )
    }.getOrElse { return shareFailure(it.asException()) }
    val result = writeSharedUploadBlock(
        target = target,
        token = token.orEmpty(),
        metadata = metadata,
        body = request.body,
        bodyReader = request.bodyReader,
    )
    return result.fold(
        onSuccess = { protobuf(Result.success(it).toSerializableResult()) },
        onFailure = { shareFailure(it.asException()) },
    )
}

internal suspend fun RawHttpApiDispatcher.handleShareStreamUploadCancel(request: RawHttpRequest): RawHttpResponse {
    val body = request.decodeProtobuf<com.folderspan.service.data.ListRequest>()
    val token = request.authToken()
    val target = runCatching {
        fileShareState.resolveAuthorizedShareCreateTarget(
            token,
            body.path,
            request.buildShareTokenFingerprint(),
            ShareWriteOperation.Upload,
            allowExistingUploadTemp = true,
        )
    }.getOrElse { return shareFailure(it.asException()) }
    val tempPath = target.uploadTempPath(token.orEmpty())
    val result = if (FileUtils.getFile(FileAccessPermission.Allowed, tempPath).isSuccess) FileUtils.deleteFile(FileAccessPermission.Allowed, tempPath) else Result.success(true)
    return protobuf(result.toSerializableResult())
}

internal suspend fun writeSharedUploadBlock(
    target: AuthorizedShareTarget,
    token: String,
    metadata: WriteBytesStreamRequest,
    body: ByteArray = byteArrayOf(),
    bodyReader: RawHttpRequestBodyReader? = null,
): Result<Boolean> = runCatching {
    val fileSize = metadata.resolveFileSize().getOrThrow()
    val blockOffset = metadata.resolveBlockStartOffset().getOrThrow()
    val blockLength = metadata.blockLength
    val maxBlockLength = HttpRouteClientManager.DEVICE_DIRECT_STREAM_RANGE_BYTES.toLong()
    require(blockLength >= 0L && blockLength <= maxBlockLength && blockOffset >= 0L && blockOffset + blockLength <= fileSize) {
        AppStrings.ui_shared_upload_range_invalid
    }
    val bodyLength = bodyReader?.contentLength ?: body.size.toLong()
    require(bodyLength == blockLength) { AppStrings.error_share_data_size_declared_block_length_mismatch }

    val tempPath = target.uploadTempPath(token)
    if (blockOffset == 0L) {
        FileUtils.getFile(FileAccessPermission.Allowed, tempPath).getOrNull()?.let { FileUtils.deleteFile(FileAccessPermission.Allowed, tempPath) }
    } else if (FileUtils.getFile(FileAccessPermission.Allowed, tempPath).isFailure) {
        throw IllegalArgumentException(AppStrings.ui_shared_upload_target_does_not_exist_please_retry_from_the_first_block)
    }
    if (FileUtils.getFile(FileAccessPermission.Allowed, target.absolutePath).isSuccess) {
        FileUtils.deleteFile(FileAccessPermission.Allowed, tempPath)
        throw IllegalArgumentException(AppStrings.ui_shared_upload_target_already_exists)
    }

    val writeResult = if (fileSize == 0L) {
        FileUtils.createFile(FileAccessPermission.Allowed, tempPath)
    } else {
        if (bodyReader != null) {
            FileUtils.writeByteStream(FileAccessPermission.Allowed,
                path = tempPath,
                fileSize = fileSize,
                startOffset = blockOffset,
                expectedBytes = blockLength,
                bufferSize = rawRequestBodyBufferBytes(blockLength),
                readNext = { buffer, length -> bodyReader.read(buffer, 0, length) },
                onBytesWritten = { _, _ -> },
            )
        } else {
            FileUtils.writeBytes(FileAccessPermission.Allowed, tempPath, fileSize, body, blockOffset)
        }
    }
    if (writeResult.isFailure || !writeResult.getOrDefault(false)) {
        FileUtils.deleteFile(FileAccessPermission.Allowed, tempPath)
        throw writeResult.exceptionOrNull() ?: Exception(AppStrings.error_share_upload_failed)
    }

    val isComplete = blockOffset + blockLength == fileSize
    if (isComplete) {
        val separator = PathUtils.getPathSeparator()
        val parentPath = target.absolutePath.substringBeforeLast(separator, "")
        val finalName = target.absolutePath.substringAfterLast(separator)
        val tempName = tempPath.substringAfterLast(separator)
        val published = FileUtils.rename(FileAccessPermission.Allowed, parentPath, tempName, finalName)
        if (published.isFailure || !published.getOrDefault(false)) {
            FileUtils.deleteFile(FileAccessPermission.Allowed, tempPath)
            throw published.exceptionOrNull() ?: Exception(AppStrings.error_share_upload_publish_failed)
        }
    }
    true
}

private fun shareBatchResponse(results: List<Result<Boolean>>): RawHttpResponse = protobuf(
    Result.success(results.map { result -> result.toSerializableResult() }).toSerializableResult()
)

internal fun FileShareState.resolveAuthorizedShareExistingTarget(
    token: String?,
    endpointPath: String,
    fingerprint: ShareTokenFingerprint,
    operation: ShareWriteOperation,
): AuthorizedShareTarget {
    val authorization = resolveCurrentShareAuthorization(token, endpointPath, fingerprint, operation)
    val target = validateExistingSharePath(
        root = authorization.root,
        relativeSegments = authorization.relativeSegments,
        allowHidden = authorization.allowHidden,
    )
    return AuthorizedShareTarget(
        absolutePath = target.path,
        rootPath = authorization.root.path,
        relativeSegments = authorization.relativeSegments,
        allowHidden = authorization.allowHidden,
        capabilities = authorization.capabilities,
    )
}

internal fun FileShareState.resolveAuthorizedShareCreateTarget(
    token: String?,
    endpointPath: String,
    fingerprint: ShareTokenFingerprint,
    operation: ShareWriteOperation,
    allowExistingUploadTemp: Boolean = false,
): AuthorizedShareTarget {
    val authorization = resolveCurrentShareAuthorization(token, endpointPath, fingerprint, operation)
    if (authorization.relativeSegments.isEmpty()) throw AuthorityException(AppStrings.ui_the_root_directory_cannot_be_used_as_a_write_target)
    if (!authorization.allowHidden && authorization.relativeSegments.any { segment -> segment.startsWith('.') }) {
        throw AuthorityException(AppStrings.ui_the_user_refuses_to_access_hidden_files_or_folders)
    }
    val parentSegments = authorization.relativeSegments.dropLast(1)
    val parent = validateExistingSharePath(authorization.root, parentSegments, authorization.allowHidden)
    if (!parent.isDirectory) throw ParameterErrorException(AppStrings.ui_shared_write_target_parent_path_is_not_a_directory)
    val targetPath = buildSafeSharePath(authorization.root.path, authorization.relativeSegments)
    if (!PathUtils.isPathWithinRoot(FileAccessPermission.Allowed, authorization.root.path, targetPath, allowNonExistentLeaf = true)) {
        throw AuthorityException(AppStrings.ui_shared_path_cannot_pass_through_symbolic_links)
    }
    if (!allowExistingUploadTemp && FileUtils.getFile(FileAccessPermission.Allowed, targetPath).isSuccess) {
        throw IllegalArgumentException(AppStrings.ui_shared_write_target_already_exists)
    }
    return AuthorizedShareTarget(
        absolutePath = targetPath,
        rootPath = authorization.root.path,
        relativeSegments = authorization.relativeSegments,
        allowHidden = authorization.allowHidden,
        capabilities = authorization.capabilities,
    )
}

private data class CurrentShareAuthorization(
    val root: FileSimpleInfo,
    val relativeSegments: List<String>,
    val allowHidden: Boolean,
    val capabilities: ShareCapabilities,
)

private fun FileShareState.resolveCurrentShareAuthorization(
    token: String?,
    endpointPath: String,
    fingerprint: ShareTokenFingerprint,
    operation: ShareWriteOperation,
): CurrentShareAuthorization {
    if (token.isNullOrBlank()) throw AuthorityException(AppStrings.error_path_access_denied)
    val deviceToken = deviceToken[token] ?: throw AuthorityException(AppStrings.error_path_access_denied)
    if (!deviceToken.fingerprint.matches(fingerprint)) {
        this.deviceToken.remove(token)
        shareToDevices.remove(deviceToken.deviceId)
        clearDeviceShareCapabilities(deviceToken.deviceId)
        throw AuthorityException(AppStrings.error_path_access_denied)
    }
    val access = shareToDevices[deviceToken.deviceId] ?: throw AuthorityException(AppStrings.ui_shared_authorization_has_been_revoked)
    val capabilities = resolveDeviceShareCapabilities(deviceToken.deviceId).normalized()
    val allowed = when (operation) {
        ShareWriteOperation.Upload -> capabilities.upload
        ShareWriteOperation.Rename -> capabilities.rename
        ShareWriteOperation.Delete -> capabilities.delete
    }
    if (!allowed) throw AuthorityException(AppStrings.ui_shared_conversation_is_not_allowed_arg0.format(arg0 = (operation.name.lowercase()).toString()))
    val normalizedPath = endpointPath.normalizedShareEndpointPath()
    val roots = access.second.filter { root -> access.first || !root.isHidden }
    val root = roots.firstOrNull { item -> normalizedPath.matchesShareRootName(item.name) }
        ?: throw EmptyDataException()
    return CurrentShareAuthorization(
        root = root,
        relativeSegments = resolveSafeShareRelativeSegments(normalizedPath, root.name),
        allowHidden = access.first,
        capabilities = capabilities,
    )
}

private fun validateExistingSharePath(
    root: FileSimpleInfo,
    relativeSegments: List<String>,
    allowHidden: Boolean,
): FileSimpleInfo {
    val absolutePath = buildSafeSharePath(root.path, relativeSegments)
    if (!PathUtils.isPathWithinRoot(FileAccessPermission.Allowed, root.path, absolutePath, allowNonExistentLeaf = false)) {
        throw AuthorityException(AppStrings.ui_shared_path_cannot_pass_through_symbolic_links)
    }
    relativeSegments.indices.forEach { index ->
        val componentPath = buildSafeSharePath(root.path, relativeSegments.take(index + 1))
        val component = FileUtils.getFile(FileAccessPermission.Allowed, componentPath).getOrNull() ?: throw EmptyDataException()
        if (!component.isSymbolicLinkKnown || component.isSymbolicLink) {
            throw AuthorityException(AppStrings.ui_shared_path_cannot_pass_through_symbolic_links)
        }
        if (!allowHidden && component.isHidden) throw AuthorityException(AppStrings.ui_the_user_refuses_to_access_hidden_files_or_folders)
    }
    val target = FileUtils.getFile(FileAccessPermission.Allowed, absolutePath).getOrNull() ?: throw EmptyDataException()
    if (!target.isSymbolicLinkKnown || target.isSymbolicLink) throw AuthorityException(AppStrings.ui_shared_path_cannot_pass_through_symbolic_links)
    if (!allowHidden && target.isHidden) throw AuthorityException(AppStrings.ui_the_user_refuses_to_access_hidden_files_or_folders)
    return target
}

private fun String.normalizedShareEndpointPath(): String {
    val value = trim()
    if (value.isEmpty() || value == "/") throw ParameterErrorException(AppStrings.ui_shared_path_invalid)
    return (if (value.startsWith('/')) value else "/$value").trimEnd('/')
}

private fun String.appendShareName(name: String): String = trimEnd('/') + "/" + name

private fun String.matchesShareRootName(rootName: String): Boolean =
    this == "/$rootName" || startsWith("/$rootName/")

private fun String.isSafeShareFileName(): Boolean =
    isNotBlank() && this != "." && this != ".." && !contains('/') && !contains('\\') && !contains('\u0000')

internal fun AuthorizedShareTarget.uploadTempPath(token: String): String {
    val suffix = (31 * token.hashCode() + absolutePath.hashCode()).toUInt().toString(16)
    return "$absolutePath.folderspan-upload-$suffix.tmp"
}
