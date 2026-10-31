package com.folderspan.service.network

import com.folderspan.data.main.network.WebDavDriveExtras
import io.ktor.http.*

internal class NextcloudNetworkClient(
    private val config: NetworkConnectionConfig,
    private val credential: suspend () -> StorageCredential = { StorageAccounts.credential(config) },
    private val capability: () -> StorageCapabilities = { StorageAccounts.capabilities(config) },
) : StorageProvider, ChunkReadableNetworkClient {
    override val capabilities get() = capability().copy(sync = false)

    private suspend fun <T> use(block: suspend (WebDavNetworkClient) -> Result<T>): Result<T> = storageResult {
        val account = credential()
        check(account.kind == StorageAccountKind.Nextcloud && account.server == canonicalStorageServer(config.host)) {
            "Nextcloud account belongs to another server"
        }
        val root = config.extras.cloud.rootId
        require(root.isEmpty() || root.startsWith('/')) { "Nextcloud root must be an absolute path" }
        requireSafeNetworkWritePath(root.ifBlank { "/" })
        require(account.providerAccountId.isNotEmpty() && !isUnsafeNetworkPathSegment(account.providerAccountId)) { "Invalid Nextcloud user ID" }
        val host = storageUrl(account.server, listOf("remote.php", "dav", "files", account.providerAccountId) +
            root.trim('/').split('/').filter { it.isNotEmpty() })
        val delegate = WebDavNetworkClient(config.copy(
            protocol = "WebDav", host = host, username = account.username, password = account.accessToken,
            extras = config.extras.copy(webdav = WebDavDriveExtras()),
        ))
        try { block(delegate).getOrThrow() } finally { delegate.close() }
    }

    override suspend fun list(path: String, requestId: String?, batchId: String?) = use { it.list(path, requestId, batchId) }
    override suspend fun download(remotePath: String, localPath: String, size: Long, onProgress: (Long, Long) -> Unit) =
        use { it.download(remotePath, localPath, size, onProgress) }
    override suspend fun downloadByChunks(remotePath: String, size: Long, onChunk: suspend (ByteArray, Long) -> Result<Unit>) =
        use { it.downloadByChunks(remotePath, size, onChunk) }
    override suspend fun upload(localPath: String, remotePath: String, size: Long, onProgress: (Long, Long) -> Unit) =
        use { check(capabilities.write) { "Nextcloud account is read-only" }; it.upload(localPath, remotePath, size, onProgress) }
    override suspend fun uploadFromSource(remotePath: String, size: Long, onProgress: (Long, Long) -> Unit, readChunk: suspend () -> ByteArray?) =
        use { check(capabilities.write) { "Nextcloud account is read-only" }; it.uploadFromSource(remotePath, size, onProgress, readChunk) }
    override suspend fun copyFile(sourcePath: String, targetPath: String) =
        use { check(capabilities.write) { "Nextcloud account is read-only" }; it.copyFile(sourcePath, targetPath) }
    override suspend fun rename(path: String, newPath: String) =
        use { check(capabilities.rename) { "Nextcloud account is read-only" }; it.rename(path, newPath) }
    override suspend fun delete(path: String, isDirectory: Boolean) =
        use { check(capabilities.delete) { "Nextcloud account is read-only" }; it.delete(path, isDirectory) }
    override suspend fun createFolder(path: String) =
        use { check(capabilities.write) { "Nextcloud account is read-only" }; it.createFolder(path) }
    override suspend fun createFile(path: String) =
        use { check(capabilities.write) { "Nextcloud account is read-only" }; it.createFile(path) }
}
