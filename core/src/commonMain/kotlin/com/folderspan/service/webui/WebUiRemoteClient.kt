package com.folderspan.service.webui

import com.folderspan.data.file.FileInfo
import com.folderspan.data.file.FileSimpleInfo
import com.folderspan.data.file.PathInfo
import com.folderspan.service.mcp.file.FileEndpointRef
import com.folderspan.service.mcp.file.FileEndpointTreeSummary
import com.folderspan.service.mcp.file.FileLocator
import com.folderspan.ui.state.file.FileState
import com.folderspan.ui.state.settings.SettingsState
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.intOrNull

class WebUiRemoteClient(
    private val fileState: FileState,
    private val settingsState: SettingsState,
) : WebUiAttachedHost {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
    private var connection: WebUiConnection? = null
    private var connectionJob: Job? = null
    private fun address() = checkNotNull(WebUiAttachment.target) { "请选择 runtime 地址" }
    private fun url(path: String) = address().httpUrl(path)

    override suspend fun deviceIntent(intent: WebUiIntent): WebUiSnapshot = try {
        send(intent)
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        WebUiAttachment.deviceError.value = error.message
        throw error
    }

    suspend fun login(secret: String): Result<Unit> = try {
        disconnect()
        WebUiAttachment.hasSession = false
        val target = address()
        val bootstrap = WebUiBrowserHttp.exchange(method = "GET", path = target.httpUrl(WEB_UI_BOOTSTRAP_PATH))
        check(bootstrap.status == 200) { "目标无法提供管理接口，请检查地址、TLS 证书和浏览器网络权限" }
        val capabilities = json.parseToJsonElement(bootstrap.body.decodeToString()).jsonObject
        check(capabilities["protocolVersion"]?.jsonPrimitive?.intOrNull == WEB_UI_PROTOCOL_VERSION &&
            capabilities["transport"]?.jsonPrimitive?.content == "websocket") { "协议版本不兼容，请刷新页面或更新 runtime" }
        val payload = json.encodeToString(WebUiLoginRequest(secret = secret.trim()))
        val response = WebUiBrowserHttp.exchange(
            method = "POST", path = target.httpUrl(WEB_UI_LOGIN_PATH),
            body = payload.encodeToByteArray(), contentType = "application/json; charset=utf-8",
        )
        check(response.status == 200) { "登录失败，请检查地址和管理密钥" }
        val parsed = json.decodeFromString<WebUiLoginResponse>(response.body.decodeToString())
        WebUiAttachment.sessionToken = parsed.sessionToken
        WebUiAttachment.stale = false
        val active = WebUiConnection(
            address = target, token = parsed.sessionToken, applySnapshot = ::bind,
            invalidate = { domains ->
                val queried = domains.intersect(WEB_UI_SNAPSHOT_DOMAINS)
                if (queried.isNotEmpty()) send(WebUiIntent(domains = queried.toList()))
                if ("files" in domains || "tasks" in domains) fileState.updateFileAndFolder()
            },
            onConnection = { WebUiAttachment.connected = it },
            onExpired = {
                WebUiAttachment.hasSession = false
                WebUiAttachment.sessionToken = ""
                WebUiAttachment.stale = true
                clearSessionView()
            },
            onError = { WebUiAttachment.deviceError.value = it },
        )
        connection = active
        connectionJob = fileState.mainScope.launch { active.run() }
        withTimeout(15_000) { active.ready.await() }
        WebUiAttachment.hasSession = true
        Result.success(Unit)
    } catch (timeout: TimeoutCancellationException) {
        discardLogin()
        Result.failure(IllegalStateException("连接超时，请检查 TLS、地址和浏览器网络权限", timeout))
    } catch (cancelled: CancellationException) {
        discardLogin()
        throw cancelled
    } catch (failure: Exception) {
        discardLogin()
        Result.failure(failure)
    }

    private suspend fun discardLogin() = withContext(NonCancellable) {
        disconnect()
        val token = WebUiAttachment.sessionToken
        WebUiAttachment.sessionToken = ""
        WebUiAttachment.hasSession = false
        withContext(Dispatchers.Main) { clearSessionView() }
        if (token.isNotEmpty()) withTimeoutOrNull(2_000) {
            runCatching {
                WebUiBrowserHttp.exchange("POST", url(WEB_UI_LOGOUT_PATH), mapOf(WEB_UI_SESSION_HEADER to token))
            }
        }
        Unit
    }

    suspend fun checkConnection() {
        if (!WebUiAttachment.hasSession) return
        try {
            connection?.checkConnection()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            WebUiAttachment.connected = false
        }
    }

    suspend fun disconnect() {
        connectionJob?.cancelAndJoin()
        connectionJob = null
        connection = null
        WebUiAttachment.connected = false
    }

    suspend fun logout() {
        disconnect()
        try {
            WebUiBrowserHttp.exchange(method = "POST", path = url(WEB_UI_LOGOUT_PATH), headers = sessionHeaders())
        } finally {
            WebUiAttachment.hasSession = false
            WebUiAttachment.sessionToken = ""
            WebUiAttachment.lastSnapshot = null
            WebUiAttachment.stale = false
            withContext(Dispatchers.Main) {
                clearSessionView()
                WebUiAttachment.deviceError.value = null
            }
        }
    }

    override suspend fun refreshSnapshot(): WebUiSnapshot = send(WebUiIntent(type = WebUiIntentType.Ping))

    override suspend fun list(
        protocol: String,
        sourceId: String,
        path: String,
        onBatch: suspend (List<FileSimpleInfo>) -> Unit,
    ): Result<List<FileSimpleInfo>> = try {
        Result.success(buildList {
            command(WebUiIntent(type = WebUiIntentType.StreamFiles,
                path = path, protocol = protocol, sourceId = sourceId)) { progress ->
                val batch = json.decodeFromString<List<FileSimpleInfo>>(progress.resultJson)
                addAll(batch)
                onBatch(batch)
            }
        })
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    override suspend fun fileInfo(endpoint: FileEndpointRef, path: String): Result<FileSimpleInfo> = runCatching {
        json.decodeFromString(command(WebUiIntent(type = WebUiIntentType.FileInfo,
            protocol = endpoint.protocol.name, sourceId = endpoint.sourceId, path = path)).resultJson)
    }

    override suspend fun fileDetails(endpoint: FileEndpointRef, path: String): Result<FileInfo> = runCatching {
        json.decodeFromString(command(WebUiIntent(type = WebUiIntentType.FileDetails,
            protocol = endpoint.protocol.name, sourceId = endpoint.sourceId, path = path)).resultJson)
    }

    override suspend fun fileRoots(endpoint: FileEndpointRef): Result<List<PathInfo>> = runCatching {
        json.decodeFromString(command(WebUiIntent(type = WebUiIntentType.FileRoots,
            protocol = endpoint.protocol.name, sourceId = endpoint.sourceId)).resultJson)
    }

    override suspend fun summarizeFiles(
        endpoint: FileEndpointRef,
        paths: List<String>,
        onProgress: suspend (FileEndpointTreeSummary) -> Unit,
    ): Result<FileEndpointTreeSummary> = try {
        val result = command(WebUiIntent(
            type = WebUiIntentType.SummarizeFiles,
            protocol = endpoint.protocol.name,
            sourceId = endpoint.sourceId,
            sources = paths,
        )) { progress -> onProgress(json.decodeFromString(progress.resultJson)) }
        val summary = json.decodeFromString<FileEndpointTreeSummary>(result.resultJson)
        onProgress(summary)
        Result.success(summary)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (failure: Exception) {
        Result.failure(failure)
    }

    override suspend fun createDirectory(
        path: String,
        name: String,
        protocol: String,
        sourceId: String,
    ): Result<Boolean> = runCatching {
        send(
            WebUiIntent(
                type = WebUiIntentType.CreateDirectory,
                path = path,
                name = name,
                protocol = protocol,
                sourceId = sourceId,
            ),
        )
        true
    }

    override suspend fun createFile(
        path: String,
        name: String,
        protocol: String,
        sourceId: String,
    ): Result<Boolean> = runCatching {
        send(
            WebUiIntent(
                type = WebUiIntentType.CreateFile,
                path = path,
                name = name,
                protocol = protocol,
                sourceId = sourceId,
            ),
        )
        true
    }

    override suspend fun rename(
        path: String,
        oldName: String,
        newName: String,
        protocol: String,
        sourceId: String,
    ): Result<Boolean> = runCatching {
        send(
            WebUiIntent(
                type = WebUiIntentType.Rename,
                path = path,
                oldName = oldName,
                name = newName,
                protocol = protocol,
                sourceId = sourceId,
            ),
        )
        true
    }

    override suspend fun submitDelete(paths: List<String>, protocol: String, sourceId: String): Long {
        return command(
            WebUiIntent(
                type = WebUiIntentType.Delete,
                sources = paths,
                protocol = protocol,
                sourceId = sourceId,
            ),
        ).taskKey.also { check(it > 0) { "runtime 未返回任务标识" } }
    }

    override suspend fun submitCopy(sources: List<String>, targetPath: String, protocol: String, sourceId: String, targetProtocol: String, targetSourceId: String): Long {
        return command(
            WebUiIntent(
                type = WebUiIntentType.Copy,
                sources = sources,
                targetPath = targetPath,
                protocol = protocol,
                sourceId = sourceId,
                targetProtocol = targetProtocol,
                targetSourceId = targetSourceId,
            ),
        ).taskKey.also { check(it > 0) { "runtime 未返回任务标识" } }
    }

    override suspend fun submitMove(sources: List<String>, targetPath: String, protocol: String, sourceId: String, targetProtocol: String, targetSourceId: String): Long {
        return command(
            WebUiIntent(
                type = WebUiIntentType.Move,
                sources = sources,
                targetPath = targetPath,
                protocol = protocol,
                sourceId = sourceId,
                targetProtocol = targetProtocol,
                targetSourceId = targetSourceId,
            ),
        ).taskKey.also { check(it > 0) { "runtime 未返回任务标识" } }
    }

    override fun pauseTask(taskKey: Long) {
        fire(WebUiIntent(type = WebUiIntentType.PauseTask, taskKey = taskKey))
    }

    override fun resumeTask(taskKey: Long) {
        fire(WebUiIntent(type = WebUiIntentType.ResumeTask, taskKey = taskKey))
    }

    override fun cancelTask(taskKey: Long) {
        fire(WebUiIntent(type = WebUiIntentType.CancelTask, taskKey = taskKey))
    }

    override fun retryTask(taskKey: Long) {
        fire(WebUiIntent(type = WebUiIntentType.RetryTask, taskKey = taskKey))
    }

    override suspend fun connectNetwork(id: Long) {
        send(WebUiIntent(type = WebUiIntentType.ConnectNetwork, networkId = id))
    }

    override suspend fun configureMcp(enabled: Boolean, port: Int, lanAccess: Boolean) {
        send(
            WebUiIntent(
                type = WebUiIntentType.ConfigureMcp,
                mcpEnabled = enabled,
                mcpPort = port,
                mcpLanAccess = lanAccess,
            ),
        )
    }

    override suspend fun setSetting(key: String, value: String) {
        send(WebUiIntent(type = WebUiIntentType.SetSetting, settingKey = key, settingValue = value))
    }

    override suspend fun uploadDropped(
        target: FileLocator,
        bytes: ByteArray,
        size: Long,
        lastModified: Long,
    ) {
        val query = buildString {
            append(WEB_UI_FILES_PATH)
            append("?path=")
            append(encodeWebUiQuery(target.path))
            append("&protocol=")
            append(target.endpoint.protocol.name)
            append("&sourceId=")
            append(encodeWebUiQuery(target.endpoint.sourceId))
            append("&fileSize=")
            append(size.coerceAtLeast(bytes.size.toLong()))
            append("&offset=0")
        }
        val response = WebUiBrowserHttp.exchange(
            method = "PUT",
            path = url(query),
            headers = sessionHeaders(),
            body = bytes,
            contentType = "application/octet-stream",
        )
        if (response.status !in 200..299) {
            error(response.body.decodeToString().ifBlank { "upload failed" })
        }
    }

    override fun releaseTemporary(paths: List<String>) {
        if (paths.isEmpty()) return
        fire(WebUiIntent(type = WebUiIntentType.Delete, sources = paths))
    }

    private fun fire(intent: WebUiIntent) {
        fileState.mainScope.launch {
            try {
                send(intent)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                WebUiAttachment.deviceError.value = failure.message
            }
        }
    }

    private suspend fun command(
        intent: WebUiIntent,
        onProgress: suspend (WebUiEnvelope) -> Unit = {},
    ): WebUiEnvelope = checkNotNull(connection) { "尚未登录 runtime" }.command(intent, onProgress)

    private suspend fun send(intent: WebUiIntent): WebUiSnapshot = command(intent).snapshot

    private fun clearSessionView() {
        WebUiAttachment.lastSnapshot = null
        WebUiAttachment.rootPaths = emptyList()
        WebUiAttachment.devices.value = WebUiDevicesSnapshot()
        fileState.taskState.applyWebUiTasks(emptyList())
        fileState.applyWebUiNetworks("[]")
        fileState.deviceState.applyWebUiSnapshot(WebUiDevicesSnapshot())
        fileState.fileAndFolder.clear()
    }

    private suspend fun bind(snapshot: WebUiSnapshot) = withContext(Dispatchers.Main) {
        WebUiSnapshotBinder.apply(snapshot, fileState, settingsState)
        if (snapshot.includes("devices")) fileState.deviceState.applyWebUiSnapshot(snapshot.devices)
        if (snapshot.includes("networks")) fileState.applyWebUiNetworks(snapshot.networksJson)
    }

    private fun sessionHeaders(): Map<String, String> {
        val token = WebUiAttachment.sessionToken
        return if (token.isBlank()) emptyMap() else mapOf(WEB_UI_SESSION_HEADER to token)
    }
}
