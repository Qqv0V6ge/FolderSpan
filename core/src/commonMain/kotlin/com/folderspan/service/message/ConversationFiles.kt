package com.folderspan.service.message

import com.folderspan.data.file.FileProtocol
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.service.network.isUnsafeNetworkPathSegment
import com.folderspan.service.webui.WebUiAttachment
import com.folderspan.ui.state.file.FileOperationState
import com.folderspan.ui.state.file.FileOperationType
import com.folderspan.ui.state.file.FilePasteOperationPlanner
import com.folderspan.ui.state.file.PendingFileOperation
import com.folderspan.utils.FileAccessPermission.Allowed
import com.folderspan.utils.FileUtils
import com.folderspan.utils.PathUtils
import korlibs.crypto.SHA256
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal suspend fun attachmentDigest(path: String, expectedSize: Long): String = withContext(Dispatchers.Default) {
    val hash = SHA256()
    var read = 0L
    FileUtils.readFileChunks(Allowed, path, 256L * 1024).collect { chunk ->
        val data = chunk.getOrThrow().second
        read += data.size
        check(read <= expectedSize)
        hash.update(data)
    }
    check(read == expectedSize)
    hash.digest().hexLower
}

internal suspend fun DeviceAttachment.withLocalFile(path: String): DeviceAttachment {
    val file = FileUtils.getFile(Allowed, path).getOrThrow()
    require(!file.isDirectory && !file.isSymbolicLink && file.size == size)
    require(modifiedAtMillis == null || file.updatedDate == modifiedAtMillis)
    // 宿主文件保持直传，不把文件内容拉进浏览器计算摘要。
    val digest = if (WebUiAttachment.isAttached) null else attachmentDigest(path, size)
    require(sha256 == null || sha256 == digest)
    return copy(localPath = path, modifiedAtMillis = file.updatedDate, sha256 = digest)
}

internal fun planConversationSave(
    source: FileSimpleInfo,
    folder: FileSimpleInfo,
    children: List<FileSimpleInfo>,
    separator: String,
): PendingFileOperation {
    require(source.protocol == FileProtocol.Share && !source.isDirectory && !source.isSymbolicLink)
    require(!isUnsafeNetworkPathSegment(source.name) && ':' !in source.name && source.name.none { it.isISOControl() })
    require(folder.protocol == FileProtocol.Local && folder.isDirectory && !folder.isSymbolicLink)
    val planner = FilePasteOperationPlanner { _, _ -> separator }
    val state = FileOperationState()
    planner.updateConflictOperations(listOf(source), folder, children, state)
    return planner.buildPendingOperations(
        state.files.map { it.copy(type = FileOperationType.Reserve) }, folder, children,
    ).single()
}

internal suspend fun checkConversationDestination(folder: String, path: String) {
    require(PathUtils.isPathWithinRoot(Allowed, folder, path, allowNonExistentLeaf = true))
    require(!PathUtils.exists(Allowed, path) && !PathUtils.isSymbolicLink(Allowed, path))
}
