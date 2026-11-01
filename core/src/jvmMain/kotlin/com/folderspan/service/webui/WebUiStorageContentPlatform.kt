package com.folderspan.service.webui

import com.folderspan.service.http.server.linkshare.LinkShareHttpRequest
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.service.network.StorageContentHostContext
import com.folderspan.createSettings
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private class SessionContent(val context: StorageContentHostContext, val resolveTask: (Long, String) -> Long) {
    val mutex = Mutex()
    val stages = mutableSetOf<String>()
    val tasks = mutableMapOf<Long, Pair<String, Long>>()
    fun task(input: WebUiStorageContentRequest, create: Boolean = false): Long {
        require(runCatching { UUID.fromString(input.taskReference).toString() == input.taskReference }.getOrDefault(false)) {
            "Invalid content task reference"
        }
        val existing = tasks[input.taskKey]
        if (existing != null) {
            require(existing.first == input.taskReference) { "Content task reference changed" }
            return existing.second
        }
        require(create) { "Unknown content encryption task" }
        val mapped = resolveTask(input.taskKey, input.taskReference)
        tasks[input.taskKey] = input.taskReference to mapped
        return mapped
    }
    fun close() = context.close()
}

@Serializable
private data class ContentTaskMapping(val version: Int = 1, val taskKey: Long, val reference: String, val runtimeTaskKey: Long)
private val contentTaskMappingLock = Any()
private fun contentRuntimeTaskId(taskKey: Long, reference: String): Long = synchronized(contentTaskMappingLock) {
    val settings = createSettings()
    val name = "auth.storage.content.task." + reference
    val existing = settings.getStringOrNull(name)?.let { Json.decodeFromString<ContentTaskMapping>(it) }
    if (existing != null) {
        require(existing.version == 1 && existing.taskKey == taskKey && existing.reference == reference) { "Content task identity changed" }
        existing.runtimeTaskKey
    } else {
        val value = UUID.randomUUID().mostSignificantBits
        settings.putString(name, Json.encodeToString(ContentTaskMapping(taskKey = taskKey, reference = reference, runtimeTaskKey = value)))
        value
    }
}

internal suspend fun storageContentPlatformRequest(request: LinkShareHttpRequest,
    session: WebUiPlatformSession,
    createContext: () -> StorageContentHostContext = { StorageContentHostContext() },
    resolveTask: (Long, String) -> Long = ::contentRuntimeTaskId,
): LinkShareHttpResponse {
    require(request.method == "POST") { "Unsupported content encryption method" }
    val operation = request.path.removePrefix("$WEB_UI_PLATFORM_PATH/storage/content/")
    if (operation == "open") {
        val context = SessionContent(createContext(), resolveTask)
        return platformResponse(WebUiHandle(session.own(context) { context.mutex.withLock { context.close() } }))
    }
    val input = request.platformBody<WebUiStorageContentRequest>()
    if (operation in setOf("export", "verify", "import")) {
        require(request.scheme == "https" ||
            (request.remoteHost in setOf("127.0.0.1", "::1", "0:0:0:0:0:0:0:1") &&
                request.host in setOf("localhost", "127.0.0.1", "::1"))) {
            "Recovery material requires HTTPS or a local Runtime"
        }
    }
    require(input.password.length <= 1024 && input.backup.size <= 4096) { "Recovery material is too large" }
    val resource = session.resource(input.handle) as? SessionContent ?: error("not a content encryption handle")
    return resource.mutex.withLock {
        val context = resource.context
        if (operation == "stage") {
            val path = context.createStage(resource.task(input, create = true), input.entryId).getOrThrow()
            resource.stages.add(path)
            return@withLock platformResponse(path)
        }
        if (operation == "cleanup") {
            check(!com.folderspan.service.network.StorageUploadSessions.store.hasUncertainTask(input.taskKey)) { "Storage upload completion is uncertain; preserve content evidence" }
            context.cleanup(resource.task(input)).getOrThrow()
            resource.tasks.remove(input.taskKey)
            return@withLock platformResponse(true)
        }
        val config = requireNotNull(input.config)
        when (operation) {
            "status" -> platformResponse(context.status(config).getOrThrow())
            "create" -> { context.create(config).getOrThrow(); platformResponse(true) }
            "export" -> {
                val password = input.password.toCharArray()
                try { platformResponse(context.exportRecovery(config, password).getOrThrow()) } finally { password.fill('\u0000') }
            }
            "verify", "import" -> {
                val password = input.password.toCharArray()
                try {
                    if (operation == "verify") context.verifyBackupAndEnable(config, input.backup, password).getOrThrow()
                    else context.importRecovery(config, input.backup, password).getOrThrow()
                    platformResponse(true)
                } finally { password.fill('\u0000') }
            }
            "unlock" -> { context.unlock(config).getOrThrow(); platformResponse(true) }
            "lock" -> { context.lock(config).getOrThrow(); platformResponse(true) }
            "enabled" -> { context.setEnabled(config, input.enabled).getOrThrow(); platformResponse(true) }
            "logical" -> platformResponse(context.logicalFile(config, requireNotNull(input.file)).getOrThrow())
            "mutation" -> {
                context.beforeMutation(config, requireNotNull(input.target)).getOrThrow()
                platformResponse(true)
            }
            "begin" -> {
                context.beginUpload(config, resource.task(input, create = true), input.entryId, requireNotNull(input.target)).getOrThrow()
                platformResponse(true)
            }
            "record" -> {
                require(input.taskKey in resource.tasks) { "Unknown content encryption task" }
                context.recordUploaded(config, resource.task(input), input.entryId, requireNotNull(input.entry)).getOrThrow()
                platformResponse(true)
            }
            "prepare" -> {
                require(input.taskKey in resource.tasks && input.stagedPath in resource.stages) { "Unknown private content stage" }
                val path = checkedPlatformPath(input.stagedPath, rejectSymbolicLinks = true)
                platformResponse(context.prepareUpload(config, resource.task(input), input.entryId, requireNotNull(input.file), path).getOrThrow())
            }
            "publish" -> {
                require(input.taskKey in resource.tasks && input.stagedPath in resource.stages) { "Unknown private content stage" }
                val path = checkedPlatformPath(input.stagedPath, rejectSymbolicLinks = true)
                val target = checkedPlatformPath(input.destinationPath, allowMissing = true, rejectSymbolicLinks = true)
                platformResponse(context.publishDownload(config, resource.task(input), requireNotNull(input.file), path, target).getOrThrow())
            }
            else -> error("Unknown content encryption operation")
        }
    }
}
