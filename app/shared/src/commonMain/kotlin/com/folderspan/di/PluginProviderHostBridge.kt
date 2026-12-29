package com.folderspan.di

import com.folderspan.plugin.PluginApiException
import com.folderspan.plugin.PluginFileApi
import com.folderspan.plugin.PluginProviderHostAdapter
import com.folderspan.plugin.PluginProviderConnection
import com.folderspan.plugin.PluginProviderConnectionRegistry
import com.folderspan.plugin.PluginProviderDynamicGateway
import com.folderspan.plugin.PluginProviderServiceRegistry
import com.folderspan.plugin.PluginRepository
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** Bridges provider-owned operations to the same scoped file gateway used by fs.*. */
internal class PluginProviderHostBridge(
    private val repository: PluginRepository,
    private val files: PluginFileApi,
    private val connections: PluginProviderConnectionRegistry = PluginProviderConnectionRegistry(),
    private val dynamicGateway: PluginProviderDynamicGateway? = null,
    private val serviceRegistry: PluginProviderServiceRegistry? = null,
) : PluginProviderHostAdapter {
    internal fun registerConnection(connection: PluginProviderConnection) = connections.register(connection)

    internal fun revokeConnection(
        pluginId: String,
        providerId: String,
        installationId: String,
        connectionId: String,
        sourceId: String,
    ) = connections.revoke(pluginId, providerId, installationId, connectionId, sourceId)

    internal fun clearPluginConnections(pluginId: String) = connections.clearPlugin(pluginId)

    override suspend fun call(pluginId: String, kind: String, operation: String, args: JsonObject): JsonElement {
        if (kind != "FileSystemProvider") {
            val adapter = serviceRegistry?.resolve(kind)
                ?: throw PluginApiException("unsupported", "No platform adapter is connected for $kind")
            return adapter.call(pluginId, operation, args)
        }
        val plugin = repository.plugins.value[pluginId]
            ?: throw PluginApiException("not_found", "Plugin is not installed")
        if (operation == "roots" && args["connectionId"] == null && args["sourceId"] == null) {
            val providerId = (args["providerId"] as? JsonPrimitive)?.content
            return JsonArray(connections.list(pluginId, providerId).map { connection ->
                buildJsonObject {
                    put("providerId", connection.providerId)
                    put("providerKind", connection.providerKind)
                    put("installationId", connection.installationId)
                    put("connectionId", connection.connectionId)
                    put("sourceId", connection.sourceId)
                    connection.accountId?.let { put("accountId", it) }
                    put("revision", connection.revision)
                    put("capabilities", JsonArray(connection.capabilities.sorted().map(::JsonPrimitive)))
                }
            })
        }
        // Dynamic provider mounts require a platform adapter that can bind the
        // connection identity to a live gateway. Never reuse a same-name endpoint.
        if (args["connectionId"] != null) {
            val providerId = args["providerId"]?.let { it as? JsonPrimitive }?.content
                ?: throw PluginApiException("invalid_argument", "providerId is required for dynamic sources")
            val installationId = args["installationId"]?.let { it as? JsonPrimitive }?.content
                ?: throw PluginApiException("invalid_argument", "installationId is required for dynamic sources")
            val sourceId = args["sourceId"]?.let { it as? JsonPrimitive }?.content
                ?: throw PluginApiException("invalid_argument", "sourceId is required for dynamic sources")
            val connectionId = (args["connectionId"] as? JsonPrimitive)?.content
                ?: throw PluginApiException("invalid_argument", "connectionId must be a string")
            val connection = connections.resolve(pluginId, providerId, installationId, connectionId, sourceId,
                (args["connectionRevision"] as? JsonPrimitive)?.longOrNull)
            if (!connection.supports(operation))
                throw PluginApiException("unsupported", "Provider connection does not advertise $operation")
            return dynamicGateway?.call(connection, operation, args)
                ?: throw PluginApiException("unsupported", "Dynamic provider gateway is not connected on this host")
        }
        val methodArgs = when (operation) {
            "roots" -> args.requireRef()
            "list", "stat", "details", "delete" -> args.requireRef()
            "readRange" -> JsonObject(args + buildJsonObject {
                put("offset", args["offset"] ?: JsonPrimitive(0))
                put("length", args["length"] ?: JsonPrimitive(1024 * 1024))
            })
            "create" -> args.requireRef()
            "rename" -> JsonObject(args + buildJsonObject {
                put("name", args["name"] ?: throw PluginApiException("invalid_argument", "name is required"))
            })
            "copy", "move" -> args
            else -> throw PluginApiException("unsupported", "FileSystemProvider operation is unavailable")
        }
        val method = when (operation) {
            "roots", "list" -> "list"
            "details" -> "stat"
            "readRange" -> "readBytes"
            else -> operation
        }
        return files.call(repository, pluginId, plugin.manifest, method, methodArgs)
    }

    private fun JsonObject.requireRef(): JsonObject {
        if (this["ref"] !is JsonObject) {
            throw PluginApiException("invalid_argument", "ref is required")
        }
        return this
    }
}
