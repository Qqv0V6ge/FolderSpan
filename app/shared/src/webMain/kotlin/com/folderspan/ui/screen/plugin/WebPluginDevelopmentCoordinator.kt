package com.folderspan.ui.screen.plugin

import com.folderspan.WebPluginChannel
import com.folderspan.plugin.PluginApiException
import com.folderspan.plugin.withWebPluginDevelopmentLock
import com.folderspan.webPluginString
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import strings.AppStrings
import kotlin.uuid.Uuid

internal class WebPluginDevelopmentCoordinator(
    private val scope: CoroutineScope,
    private val standalone: Boolean,
    private val shownProject: String?,
    private val execute: suspend (String, String) -> Boolean,
) {
    private val tabId = Uuid.random().toString()
    private val owners = mutableSetOf<String>()
    private val claims = mutableMapOf<String, MutableStateFlow<Int>>()
    private data class Pending(
        val owner: CompletableDeferred<String> = CompletableDeferred(),
        val result: CompletableDeferred<String> = CompletableDeferred(),
    )
    private val pending = mutableMapOf<String, Pending>()
    private val commands = setOf("reload", "restart", "reset", "revoke")
    private val channel = WebPluginChannel("folderspan-plugin-dev-v1", ::receive)

    suspend fun runConnection(projectId: String, run: suspend () -> Unit) {
        if (standalone) {
            if (projectId != shownProject) return
            withWebPluginDevelopmentLock(projectId, priority = true) {
                send("claim", "projectId" to projectId)
                runAsOwner(projectId, run)
            }
            return
        }

        val signals = claims.getOrPut(projectId) { MutableStateFlow(0) }
        try {
            coroutineScope {
                while (isActive) {
                    val generation = signals.value
                    val connection = async {
                        // Do not immediately requeue ahead of a foreground tab after yielding.
                        withWebPluginDevelopmentLock(projectId, priority = true) {}
                        runAsOwner(projectId, run)
                    }
                    val claim = async { signals.first { it != generation } }
                    val yielding = select {
                        connection.onAwait { false }
                        claim.onAwait { true }
                    }
                    claim.cancelAndJoin()
                    if (!yielding) break
                    connection.cancelAndJoin()
                }
            }
        } finally {
            if (claims[projectId] === signals) claims.remove(projectId)
        }
    }

    private suspend fun runAsOwner(projectId: String, run: suspend () -> Unit) =
        withWebPluginDevelopmentLock(projectId) {
            owners.add(projectId)
            try { run() }
            finally { owners.remove(projectId) }
        }

    // Null means no other tab accepted the command, so the caller may execute it locally.
    suspend fun forward(projectId: String, command: String): Boolean? {
        if (projectId in owners) return null
        require(command in commands)
        val id = Uuid.random().toString()
        val request = Pending()
        pending[id] = request
        return try {
            send("findOwner", "requestId" to id, "projectId" to projectId)
            val owner = withTimeoutOrNull(350L) { request.owner.await() } ?: return null
            send("command", "requestId" to id, "projectId" to projectId, "command" to command, "owner" to owner)
            when (withTimeoutOrNull(20_000L) { request.result.await() }) {
                "true" -> true
                "false" -> false
                else -> throw PluginApiException("development_action_failed", AppStrings.plugin_dev_tab_action_failed)
            }
        } finally {
            pending.remove(id)
        }
    }

    private fun receive(raw: String) {
        val message = runCatching { Json.parseToJsonElement(raw) as? JsonObject }.getOrNull() ?: return
        val project = message.webPluginString("projectId")
        val id = message.webPluginString("requestId")?.takeIf { it.length == 36 }
        when (message.webPluginString("type")) {
            "claim" -> if (!standalone && project != null) {
                claims[project]?.let { it.value++ }
            }
            "findOwner" -> if (id != null && project in owners) {
                send("owner", "requestId" to id, "owner" to tabId)
            }
            "command" -> if (id != null && project != null && message.webPluginString("owner") == tabId) {
                val command = message.webPluginString("command")?.takeIf { it in commands } ?: return
                scope.launch {
                    val outcome = try {
                        if (project in owners) execute(project, command).toString() else "error"
                    }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (_: Exception) { "error" }
                    send("result", "requestId" to id, "outcome" to outcome)
                }
            }
            "owner" -> message.webPluginString("owner")?.let { pending[id]?.owner?.complete(it) }
            "result" -> pending[id]?.result?.complete(message.webPluginString("outcome") ?: "error")
        }
    }

    private fun send(type: String, vararg fields: Pair<String, String>) {
        channel.send(JsonObject((fields.toMap() + ("type" to type)).mapValues { JsonPrimitive(it.value) }).toString())
    }

    fun close() { channel.close() }
}
