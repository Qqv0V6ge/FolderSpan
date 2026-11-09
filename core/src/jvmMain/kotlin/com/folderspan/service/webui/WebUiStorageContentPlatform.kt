package com.folderspan.service.webui

import com.folderspan.service.http.server.linkshare.LinkShareHttpRequest
import com.folderspan.service.http.server.linkshare.LinkShareHttpResponse
import com.folderspan.service.network.StorageContentHostContext
import com.folderspan.service.network.StorageContentException
import com.folderspan.service.network.StorageContentErrorCode
import com.folderspan.service.network.StorageUploadSessions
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
    return try {
        if (operation == "open") {
            val context = SessionContent(createContext(), resolveTask)
            return platformResponse(WebUiHandle(session.own(context) { context.mutex.withLock { context.close() } }))
        }
        if (operation in setOf("create", "export", "verify", "import", "unlock")) {
            throw StorageContentException(StorageContentErrorCode.Unavailable,
                "Use the location content password; recovery files are not supported")
        }
        if (operation == "setup-password" || operation == "unlock-password") {
            require(request.queryParameters.isEmpty()) { "Content passwords must use the request body" }
            require(request.scheme == "https" || request.scheme == "http" &&
                isStorageContentLoopbackHost(request.host) &&
                request.remoteHost in setOf("127.0.0.1", "::1", "0:0:0:0:0:0:0:1", "::ffff:127.0.0.1")) {
                "Content passwords require HTTPS or a local Runtime"
            }
        }
        val bytes = request.boundedBytes()
        val input = try {
            try { platformJson.decodeFromString<WebUiStorageContentRequest>(bytes.decodeToString()) }
            catch (_: Exception) { throw IllegalArgumentException("Invalid content encryption request") }
        } finally { bytes.fill(0) }
        require(input.password.isEmpty() || operation == "setup-password" || operation == "unlock-password") {
            "Content password is not valid for this operation"
        }
        require(input.password.length <= 1024) { "Content password is too long" }
        val resource = session.resource(input.handle) as? SessionContent ?: error("Not a content encryption handle")
        resource.mutex.withLock {
            val context = resource.context
            if (operation == "stage") {
                val path = context.createStage(resource.task(input, create = true), input.entryId).getOrThrow()
                resource.stages.add(path)
                return@withLock platformResponse(path)
            }
            if (operation == "cleanup") {
                val task = resource.task(input)
                check(!StorageUploadSessions.store.hasUncertainTask(task)) { "Storage upload completion is uncertain; preserve content evidence" }
                context.cleanup(task).getOrThrow()
                resource.tasks.remove(input.taskKey)
                return@withLock platformResponse(true)
            }
            val config = requireNotNull(input.config)
            when (operation) {
                "inspect" -> platformResponse(context.inspectPasswordLocation(config).getOrThrow())
                "setup-password" -> {
                    val password = input.password.toCharArray()
                    try { platformResponse(context.setupPassword(config, password).getOrThrow()) }
                    finally { password.fill('\u0000') }
                }
                "unlock-password" -> {
                    val password = input.password.toCharArray()
                    try {
                        context.unlockPassword(config, password).getOrThrow()
                        platformResponse(true)
                    } finally { password.fill('\u0000') }
                }
                "status" -> platformResponse(context.status(config).getOrThrow())
                "lock" -> { context.lock(config).getOrThrow(); platformResponse(true) }
                "enabled" -> { context.setEnabled(config, input.enabled).getOrThrow(); platformResponse(true) }
                "logical" -> platformResponse(context.logicalFile(config, requireNotNull(input.file)).getOrThrow())
                "list" -> platformResponse(context.logicalList(config, requireNotNull(input.target)).getOrThrow())
                "resolve-download" -> platformResponse(context.resolveDownload(config, requireNotNull(input.file)).getOrThrow())
                "rename" -> platformResponse(context.renameLogical(config, requireNotNull(input.target), requireNotNull(input.destination)).getOrThrow())
                "delete" -> platformResponse(context.deleteLogical(config, requireNotNull(input.target), input.isDirectory).getOrThrow())
                "mkdir" -> platformResponse(context.createLogicalDirectory(config, requireNotNull(input.target)).getOrThrow())
                "mutation" -> {
                    context.beforeMutation(config, requireNotNull(input.target)).getOrThrow()
                    platformResponse(true)
                }
                "upload-encryption" -> platformResponse(context.uploadEncryptionEnabled(config,
                    resource.task(input, create = true), input.entryId).getOrThrow())
                "upload-target" -> platformResponse(context.resolveUploadTarget(config, requireNotNull(input.target)).getOrThrow())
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
    } catch (error: StorageContentException) {
        LinkShareHttpResponse.text(statusCode = 400, contentType = "application/json",
            text = platformJson.encodeToString(WebUiJsonError(error.message.orEmpty(), STORAGE_CONTENT_ERROR_PREFIX + error.code.name)))
    }
}
