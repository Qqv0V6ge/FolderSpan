package com.folderspan.service.webui

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

object WebUiPlatformClient {
    private val mutex = Mutex()
    private data class Listener(val event: suspend (WebUiPlatformEvent) -> ByteArray, val failed: (Throwable) -> Unit)
    private val listeners = mutableMapOf<String, Listener>()

    suspend fun register(handle: String, failed: (Throwable) -> Unit, event: suspend (WebUiPlatformEvent) -> ByteArray) {
        mutex.withLock { check(listeners.put(handle, Listener(event, failed)) == null) }
    }
    suspend fun unregister(handle: String) { mutex.withLock { listeners.remove(handle) } }
    suspend fun invalidate(error: Throwable) {
        val pending = mutex.withLock { listeners.values.toList().also { listeners.clear() } }
        pending.forEach { it.failed(error) }
    }
    suspend fun dispatch(event: WebUiPlatformEvent) {
        val listener = mutex.withLock { listeners[event.handle] }
        if (listener == null) {
            // Notifications already queued at stop time are no longer relevant to their closed listener.
            if (event.requiresReply) exchange("POST", "$WEB_UI_EVENTS_PATH?id=${event.id}&failed=true", byteArrayOf(), "application/octet-stream")
            return
        }
        val result = try { listener.event(event) } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (event.requiresReply) exchange("POST", "$WEB_UI_EVENTS_PATH?id=${event.id}&failed=true", byteArrayOf(), "application/octet-stream")
            return
        }
        // A failed reply is never replayed: the server may already have accepted it.
        if (event.requiresReply) exchange("POST", "$WEB_UI_EVENTS_PATH?id=${event.id}", result, "application/octet-stream")
    }

    val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    suspend fun exchange(method: String, path: String, body: ByteArray? = null, contentType: String? = null): WebUiHttpExchange {
        val target = checkNotNull(WebUiAttachment.target) { "Select a Runtime before using host services" }
        val token = WebUiAttachment.sessionToken
        check(token.isNotBlank()) { "Runtime login required" }
        val result = WebUiBrowserHttp.exchange(method, target.httpUrl(path), mapOf(
            WEB_UI_SESSION_HEADER to token, WEB_UI_PROTOCOL_HEADER to WEB_UI_PROTOCOL_VERSION.toString(),
        ), body, contentType)
        check(WebUiAttachment.target == target && WebUiAttachment.sessionToken == token) { "Runtime session changed" }
        if (result.status == 401) {
            WebUiAttachment.hasSession = false
            WebUiAttachment.connected = false
            WebUiAttachment.stale = true
        }
        if (result.status !in 200..299) {
            val failure = runCatching { json.decodeFromString<WebUiJsonError>(result.body.decodeToString()) }.getOrNull()
            val message = failure?.error ?: "Runtime HTTP ${result.status}"
            if (result.status == 403) throw com.folderspan.exception.AuthorityException(message)
            val code = com.folderspan.service.mcp.file.FileEndpointErrorCode.entries.firstOrNull { it.wireValue == failure?.code }
            if (code != null) throw com.folderspan.service.mcp.file.FileEndpointException(code, message)
            error(message)
        }
        return result
    }

    suspend inline fun <reified T> get(path: String): T =
        json.decodeFromString(exchange("GET", WEB_UI_PLATFORM_PATH + path).body.decodeToString())

    suspend inline fun <reified T, reified R> post(path: String, value: T): R =
        json.decodeFromString(exchange("POST", WEB_UI_PLATFORM_PATH + path,
            json.encodeToString(value).encodeToByteArray(), "application/json").body.decodeToString())

    fun releaseTemporary(path: String) {
        val token = WebUiAttachment.sessionToken
        val cache = WebUiAttachment.cachePath.trimEnd('/', '\\') + WebUiAttachment.pathSeparator
        require(path.startsWith(cache)) { "not a session temporary path" }
        CoroutineScope(Dispatchers.Default).launch {
            if (token != WebUiAttachment.sessionToken) return@launch
            // The session lease also deletes this tree if the browser disappears before cleanup completes.
            runCatching { withTimeout(5_000) {
                exchange("DELETE", "$WEB_UI_PLATFORM_PATH/files/tree?path=${encodeWebUiQuery(path)}")
            } }
        }
    }

    suspend fun release(handle: String) {
        withTimeout(5_000) { exchange("DELETE", "$WEB_UI_PLATFORM_PATH/resources?handle=${encodeWebUiQuery(handle)}") }
    }
}

internal suspend inline fun <T> platformResult(block: () -> T): Result<T> = try {
    Result.success(block())
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    Result.failure(error)
}
