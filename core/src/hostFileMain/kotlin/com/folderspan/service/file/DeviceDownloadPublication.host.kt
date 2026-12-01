package com.folderspan.service.file

import com.folderspan.service.network.StorageContentFileProtection
import com.folderspan.ui.state.file.urlDownloadFileHash
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.HashingSink
import okio.Path
import okio.Path.Companion.toPath
import okio.buffer
import okio.use

internal actual val deviceDownloadPublicationSupported: Boolean = true

internal actual suspend fun createDeviceDownloadStage(request: DeviceDownloadPublication): String = withContext(Dispatchers.IO) {
    val temporary = publicationDirectory(request) / request.temporaryName
    FileSystem.SYSTEM.sink(temporary, mustCreate = true).close()
    val identity = checkNotNull(StorageContentFileProtection.fileIdentity(temporary))
    try {
        StorageContentFileProtection.restrictOwnerOnly(temporary, directory = false)
        identity
    } catch (failure: Exception) {
        runCatching { discardStage(temporary, identity) }
        throw failure
    }
}

internal actual suspend fun publishDeviceDownload(request: DeviceDownloadPublication): Boolean = withContext(Dispatchers.IO) {
    val directory = publicationDirectory(request)
    val stage = directory / request.temporaryName
    val identity = checkNotNull(request.expectedIdentity) { "Download stage identity is required" }
    check(matches(stage, request)) { "Download stage has changed" }
    if (!StorageContentFileProtection.linkWithoutReplacing(stage, directory / request.finalName)) {
        return@withContext false
    }
    runCatching { discardStage(stage, identity) }
    true
}

internal actual suspend fun verifyDeviceDownload(request: DeviceDownloadPublication): DeviceDownloadPublicationState =
    withContext(Dispatchers.IO) {
        val directory = publicationDirectory(request)
        when {
            matches(directory / request.finalName, request) -> DeviceDownloadPublicationState.Published
            matches(directory / request.temporaryName, request) -> DeviceDownloadPublicationState.Staged
            else -> DeviceDownloadPublicationState.Uncertain
        }
    }

internal actual suspend fun discardDeviceDownloadStage(request: DeviceDownloadPublication): Boolean =
    withContext(Dispatchers.IO) {
        val identity = checkNotNull(request.expectedIdentity) { "Download stage identity is required" }
        discardStage(publicationDirectory(request) / request.temporaryName, identity)
        true
    }

internal actual suspend fun bindDeviceDownloadDirectory(path: String): DeviceDownloadDirectory =
    withContext(Dispatchers.IO) {
        val directory = publicationDirectory(path)
        DeviceDownloadDirectory(
            checkNotNull(StorageContentFileProtection.directoryIdentity(directory)),
            com.folderspan.utils.PathUtils.getPathSeparator(),
        )
    }

internal actual suspend fun deviceDownloadTargetExists(request: DeviceDownloadTarget): Boolean =
    withContext(Dispatchers.IO) {
        val directory = publicationDirectory(request.directory, request.expectedDirectoryIdentity)
        val exists = FileSystem.SYSTEM.metadataOrNull(directory / request.fileName) != null
        check(StorageContentFileProtection.directoryIdentity(directory) == request.expectedDirectoryIdentity)
        exists
    }

internal actual suspend fun writeDeviceDownloadStage(
    request: DeviceDownloadPublication,
    chunks: Flow<ByteArray>,
    onWritten: suspend (Int) -> Unit,
): String = withContext(Dispatchers.IO) {
    check(request.expectedIdentity == null && request.expectedDirectoryIdentity != null)
    val directory = publicationDirectory(request)
    val stage = directory / request.temporaryName
    var identity: String? = null
    try {
        val digest = HashingSink.sha256(FileSystem.SYSTEM.sink(stage, mustCreate = true))
        digest.buffer().use { output ->
            identity = checkNotNull(StorageContentFileProtection.fileIdentity(stage))
            StorageContentFileProtection.restrictOwnerOnly(stage, directory = false)
            var remaining = request.size
            chunks.collect { bytes ->
                check(bytes.size.toLong() <= remaining)
                output.write(bytes)
                output.emit()
                remaining -= bytes.size
                onWritten(bytes.size)
            }
            check(remaining == 0L)
        }
        check(digest.hash.hex() == request.sha256)
        check(publicationDirectory(request) == directory && StorageContentFileProtection.fileIdentity(stage) == identity)
        checkNotNull(identity)
    } catch (error: Throwable) {
        identity?.let { saved -> runCatching { discardStage(stage, saved) } }
        throw error
    }
}

private fun publicationDirectory(request: DeviceDownloadPublication): Path =
    publicationDirectory(request.directory, request.expectedDirectoryIdentity)

private fun publicationDirectory(path: String, expectedIdentity: String? = null): Path {
    val directory = path.toPath()
    require(directory.isAbsolute && FileSystem.SYSTEM.canonicalize(directory) == directory)
    expectedIdentity?.let { expected ->
        check(StorageContentFileProtection.directoryIdentity(directory) == expected)
    }
    return directory
}

private suspend fun matches(file: Path, receipt: DeviceDownloadPublication): Boolean {
    val identity = receipt.expectedIdentity ?: return false
    if (StorageContentFileProtection.fileIdentity(file) != identity ||
        FileSystem.SYSTEM.metadataOrNull(file)?.size != receipt.size
    ) return false
    return urlDownloadFileHash(file).hex() == receipt.sha256 && StorageContentFileProtection.fileIdentity(file) == identity
}

private fun discardStage(file: Path, expectedIdentity: String) {
    if (StorageContentFileProtection.fileIdentity(file) == expectedIdentity) {
        FileSystem.SYSTEM.delete(file, mustExist = false)
    }
}
