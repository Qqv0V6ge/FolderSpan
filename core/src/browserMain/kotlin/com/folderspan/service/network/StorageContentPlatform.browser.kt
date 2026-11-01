package com.folderspan.service.network

import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.createSettings
import kotlin.uuid.Uuid
import kotlin.io.encoding.Base64
import com.folderspan.service.webui.*
import io.ktor.http.Url
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

actual object StorageContentPlatform : StorageContentOperations {
    private val mutex = Mutex()
    private var contextHandle: String? = null
    private var owner = ""
    private fun currentOwner() = WebUiAttachment.target?.httpUrl("/").orEmpty() + "\n" + WebUiAttachment.sessionToken

    private suspend fun handle(): String = mutex.withLock {
        val current = currentOwner()
        if (current != owner) { contextHandle = null; owner = current }
        contextHandle ?: WebUiPlatformClient.post<WebUiHandle, WebUiHandle>(
            "/storage/content/open", WebUiHandle("")).id.also { contextHandle = it }
    }

    private fun requireProtectedRecoveryTransport() {
        val url = Url(checkNotNull(WebUiAttachment.target).httpUrl("/"))
        require(url.protocol.name == "https" || url.host in setOf("localhost", "127.0.0.1", "::1")) {
            "Recovery material requires HTTPS or a local Runtime"
        }
    }

    private fun taskReference(taskKey: Long): String {
        val runtime = WebUiAttachment.target?.httpUrl("/").orEmpty()
        val key = "storage.content.task." + Base64.UrlSafe.encode(runtime.encodeToByteArray()) + "." + taskKey
        val settings = createSettings()
        return settings.getStringOrNull(key) ?: Uuid.random().toString().also { settings.putString(key, it) }
    }

    private suspend inline fun <reified T> request(operation: String, input: WebUiStorageContentRequest): T =
        WebUiPlatformClient.post("/storage/content/$operation", input)

    override suspend fun status(config: NetworkConnectionConfig): Result<StorageContentStatus> = platformResult {
        request("status", WebUiStorageContentRequest(handle(), config))
    }
    override suspend fun create(config: NetworkConnectionConfig): Result<Unit> = platformResult {
        check(request<Boolean>("create", WebUiStorageContentRequest(handle(), config)))
    }
    override suspend fun exportRecovery(config: NetworkConnectionConfig, password: CharArray): Result<ByteArray> = platformResult {
        requireProtectedRecoveryTransport()
        request("export", WebUiStorageContentRequest(handle(), config, password = password.concatToString()))
    }
    override suspend fun verifyBackupAndEnable(config: NetworkConnectionConfig, backup: ByteArray, password: CharArray): Result<Unit> = platformResult {
        requireProtectedRecoveryTransport()
        check(request<Boolean>("verify", WebUiStorageContentRequest(handle(), config, password = password.concatToString(), backup = backup)))
    }
    override suspend fun importRecovery(config: NetworkConnectionConfig, backup: ByteArray, password: CharArray): Result<Unit> = platformResult {
        requireProtectedRecoveryTransport()
        check(request<Boolean>("import", WebUiStorageContentRequest(handle(), config, password = password.concatToString(), backup = backup)))
    }
    override suspend fun unlock(config: NetworkConnectionConfig): Result<Unit> = platformResult {
        check(request<Boolean>("unlock", WebUiStorageContentRequest(handle(), config)))
    }
    override suspend fun lock(config: NetworkConnectionConfig): Result<Unit> = platformResult {
        check(request<Boolean>("lock", WebUiStorageContentRequest(handle(), config)))
    }
    override suspend fun setEnabled(config: NetworkConnectionConfig, enabled: Boolean): Result<Unit> = platformResult {
        check(request<Boolean>("enabled", WebUiStorageContentRequest(handle(), config, enabled = enabled)))
    }
    override suspend fun createStage(taskKey: Long, entryId: String): Result<String> = platformResult {
        request("stage", WebUiStorageContentRequest(handle(), taskKey = taskKey, entryId = entryId, taskReference = taskReference(taskKey)))
    }
    override suspend fun prepareUpload(config: NetworkConnectionConfig, taskKey: Long, entryId: String,
        source: FileSimpleInfo, stagedPath: String): Result<StoragePreparedContentUpload?> = platformResult {
        request("prepare", WebUiStorageContentRequest(handle(), config, taskKey, entryId, source, stagedPath, taskReference = taskReference(taskKey)))
    }
    override suspend fun beforeMutation(config: NetworkConnectionConfig, path: StoragePath): Result<Unit> = platformResult {
        check(request<Boolean>("mutation", WebUiStorageContentRequest(handle(), config, target = path)))
    }
    override suspend fun beginUpload(config: NetworkConnectionConfig, taskKey: Long, entryId: String, target: StoragePath): Result<Unit> = platformResult {
        check(request<Boolean>("begin", WebUiStorageContentRequest(handle(), config, taskKey, entryId,
            taskReference = taskReference(taskKey), target = target)))
    }
    override suspend fun publishDownload(config: NetworkConnectionConfig, taskKey: Long, file: FileSimpleInfo,
        stagedPath: String, destinationPath: String): Result<Boolean> = platformResult {
        request("publish", WebUiStorageContentRequest(handle(), config, taskKey, file = file,
            stagedPath = stagedPath, destinationPath = destinationPath, taskReference = taskReference(taskKey)))
    }
    override suspend fun recordUploaded(config: NetworkConnectionConfig, taskKey: Long, entryId: String, entry: NetworkFileEntry): Result<Unit> = platformResult {
        check(request<Boolean>("record", WebUiStorageContentRequest(handle(), config, taskKey, entryId, entry = entry, taskReference = taskReference(taskKey))))
    }
    override suspend fun logicalFile(config: NetworkConnectionConfig, file: FileSimpleInfo): Result<FileSimpleInfo?> = platformResult {
        request("logical", WebUiStorageContentRequest(handle(), config, file = file))
    }
    override suspend fun cleanup(taskKey: Long): Result<Unit> = platformResult {
        check(request<Boolean>("cleanup", WebUiStorageContentRequest(handle(), taskKey = taskKey, taskReference = taskReference(taskKey))))
    }
}
