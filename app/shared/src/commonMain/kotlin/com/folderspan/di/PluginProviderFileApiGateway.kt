package com.folderspan.di

import com.folderspan.plugin.PluginApiException
import com.folderspan.plugin.PluginFileApi
import com.folderspan.plugin.PluginProviderConnection
import com.folderspan.plugin.PluginProviderDynamicGateway
import com.folderspan.plugin.PluginRepository
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/**
 * Reuses the existing scoped file gateway for a verified provider connection.
 * The connection registry remains the source of identity. This adapter only accepts
 * endpoint references whose source id matches that connection and never opens local paths.
 */
internal class PluginProviderFileApiGateway(
    private val repository: PluginRepository,
    private val files: PluginFileApi,
) : PluginProviderDynamicGateway {
    override suspend fun call(connection: PluginProviderConnection, operation: String, args: JsonObject): JsonElement {
        val plugin = repository.plugins.value[connection.pluginId]
            ?: throw PluginApiException("not_found", "Plugin is not installed")
        val ref = args["ref"]?.jsonObject ?: when (operation) {
            "copy", "move" -> null
            else -> throw PluginApiException("invalid_argument", "ref is required")
        }
        ref?.let { validateProviderReference(connection, it) }
        val payload = when (operation) {
            "roots" -> throw PluginApiException("unsupported", "Provider roots require a platform source listing")
            "list" -> buildJsonObject { put("ref", requireNotNull(ref)) }
            "stat", "details" -> buildJsonObject { put("ref", requireNotNull(ref)) }
            "readRange" -> buildJsonObject {
                put("ref", requireNotNull(ref))
                put("offset", args["offset"] ?: JsonPrimitive(0))
                put("length", args["length"] ?: JsonPrimitive(1024 * 1024))
            }
            "create" -> buildJsonObject {
                put("ref", requireNotNull(ref))
                if (args["bytes"] != null) put("bytes", args.getValue("bytes"))
            }
            "rename" -> buildJsonObject {
                put("ref", requireNotNull(ref))
                put("name", args["name"] ?: throw PluginApiException("invalid_argument", "name is required"))
            }
            "delete" -> buildJsonObject { put("ref", requireNotNull(ref)) }
            "copy", "move" -> {
                val sources = args["sources"] ?: throw PluginApiException("invalid_argument", "sources is required")
                val target = args["targetDir"]?.jsonObject ?: throw PluginApiException("invalid_argument", "targetDir is required")
                if (sources !is kotlinx.serialization.json.JsonArray || sources.isEmpty())
                    throw PluginApiException("invalid_argument", "sources must be a non-empty array")
                val sourceRefs = sources.map { it.jsonObject }
                validateProviderBatchReferences(connection, sourceRefs, target)
                buildJsonObject {
                    put("sources", sources)
                    put("targetDir", target)
                    args["conflict"]?.let { put("conflict", it) }
                }
            }
            "beginWrite", "writeRange", "commit", "abort", "space", "sync" ->
                throw PluginApiException("unsupported", "The connected platform has no safe transactional provider operation or versioned sync checkpoint")
            else -> throw PluginApiException("unsupported", "Unsupported FileSystemProvider operation")
        }
        val method = when (operation) {
            "list" -> "list"
            "stat", "details" -> "stat"
            "readRange" -> "readBytes"
            "create" -> if (args["directory"]?.jsonPrimitive?.booleanOrNull == true) "mkdir" else "create"
            else -> operation
        }
        return files.call(repository, connection.pluginId, plugin.manifest, method, payload)
    }

}

internal fun validateProviderReference(connection: PluginProviderConnection, ref: JsonObject) {
        val endpoint = ref["endpoint"]?.jsonPrimitive?.content
            ?: throw PluginApiException("invalid_argument", "endpoint is required")
        val kind = endpoint.substringBefore(':')
        if (kind !in setOf("device", "share", "network"))
            throw PluginApiException("unsupported", "Provider connection is not a remote scoped source")
        val source = endpoint.substringAfter(':', "")
        if (source.isBlank() || source != connection.sourceId)
            throw PluginApiException("permission_denied", "Provider source identity does not match the connection")
        val path = ref["path"]?.jsonPrimitive?.content
            ?: throw PluginApiException("invalid_argument", "path is required")
        if (!path.startsWith('/') || path.contains('\u0000') || path.split('/').any { it == "." || it == ".." })
            throw PluginApiException("permission_denied", "Provider path is outside the virtual source")
}

internal fun validateProviderBatchReferences(
    connection: PluginProviderConnection,
    sources: List<JsonObject>,
    target: JsonObject,
) {
    if (sources.isEmpty()) throw PluginApiException("invalid_argument", "sources must be a non-empty array")
    sources.forEach { validateProviderReference(connection, it) }
    validateProviderReference(connection, target)
    if (sources.distinctBy { it["path"]?.jsonPrimitive?.content }.size != sources.size)
        throw PluginApiException("conflict", "Provider batch contains duplicate source references")
    if (sources.any { source ->
            source["path"]?.jsonPrimitive?.content?.let { path ->
                val targetPath = target["path"]?.jsonPrimitive?.content.orEmpty()
                targetPath == path || path == "/" || targetPath.startsWith(path.trimEnd('/') + "/")
            } == true
        }) throw PluginApiException("permission_denied", "Recursive provider mounts are not allowed")
}
