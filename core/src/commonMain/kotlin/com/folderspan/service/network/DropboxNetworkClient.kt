package com.folderspan.service.network

import io.ktor.http.*
import kotlinx.serialization.json.*

internal fun dropboxHeader(value: JsonElement): String = buildString {
    for (character in value.toString()) {
        if (character.code in 32..126) append(character)
        else append("\\u").append(character.code.toString(16).padStart(4, '0'))
    }
}

internal class DropboxNetworkClient(
    config: NetworkConnectionConfig,
    api: StorageHttpApi = storageHttpApi(config),
) : IdStorageProvider(config, api) {
    override val rootId: String get() = config.extras.cloud.rootId.ifBlank { "__root__" }
    private fun rpc(operation: String) = "https://api.dropboxapi.com/2/files/$operation"
    private fun content(operation: String) = "https://content.dropboxapi.com/2/files/$operation"
    private fun parse(value: JsonElement): CloudStorageNode {
        val obj = value.storageObject()
        val kind = obj.storageString(".tag")
        check(kind == "file" || kind == "folder") { "Unexpected Dropbox item type" }
        return CloudStorageNode(
            id = obj.storageString("id"), name = obj.storageString("name"), directory = kind == "folder",
            size = obj.storageLong("size") ?: -1L, modified = storageTime(obj.storageOptionalString("server_modified")),
            nativePath = obj.storageString("path_display"),
        )
    }

    override suspend fun node(id: String): CloudStorageNode = if (id == "__root__") {
        CloudStorageNode("__root__", "/", true, nativePath = "")
    } else parse(api.json(HttpMethod.Post, rpc("get_metadata"), buildJsonObject { put("path", id) }))

    override suspend fun withinRoot(value: CloudStorageNode, root: CloudStorageNode): Boolean {
        val prefix = root.nativePath.trimEnd('/').lowercase()
        val path = value.nativePath.lowercase()
        return prefix.isEmpty() || path == prefix || path.startsWith("$prefix/")
    }

    override suspend fun children(directory: CloudStorageNode): List<CloudStorageNode> = collectStoragePages { cursor ->
        val result = api.json(HttpMethod.Post, rpc(if (cursor == null) "list_folder" else "list_folder/continue"),
            buildJsonObject {
                if (cursor != null) put("cursor", cursor) else {
                    put("path", if (directory.id == "__root__") "" else directory.id)
                    put("recursive", false); put("include_deleted", false); put("limit", 2000)
                }
            }).storageObject()
        val more = (result["has_more"] as? JsonPrimitive)?.booleanOrNull ?: error("Dropbox page has no continuation status")
        (result["entries"] as? JsonArray ?: error("Dropbox page has no entries")).map(::parse) to
            if (more) result.storageString("cursor") else null
    }

    override suspend fun read(node: CloudStorageNode, size: Long, onChunk: suspend (ByteArray, Long) -> Result<Unit>) {
        val headers = api.bearerHeaders() + ("Dropbox-API-Arg" to dropboxHeader(buildJsonObject { put("path", node.id) }))
        api.client.readStorageFile(Url(content("download")), size, headers, method = HttpMethod.Post, onChunk = onChunk).getOrThrow()
    }

    private fun commit(parent: CloudStorageNode, name: String, existing: CloudStorageNode?): JsonObject = buildJsonObject {
        put("path", existing?.id ?: parent.nativePath.trimEnd('/') + "/" + name)
        put("mode", if (existing == null) "add" else "overwrite")
        put("autorename", false); put("strict_conflict", true)
    }

    override suspend fun write(parent: CloudStorageNode, name: String, existing: CloudStorageNode?, size: Long, progress: (Long, Long) -> Unit, source: suspend () -> ByteArray?) {
        val commit = commit(parent, name, existing)
        if (size <= 150L * 1024 * 1024) {
            val result = api.upload(HttpMethod.Post, content("upload"), size, progress, source,
                mapOf("Dropbox-API-Arg" to dropboxHeader(commit))).storageObject()
            check(existing == null || result.storageString("id") == existing.id) { "Dropbox upload changed the target ID" }
            return
        }
        val start = api.upload(HttpMethod.Post, content("upload_session/start"), 0, { _, _ -> }, { null },
            mapOf("Dropbox-API-Arg" to "{\"close\":false}")).storageObject()
        val session = start.storageString("session_id")
        val input = StorageUploadChunks(size, source)
        var offset = 0L
        while (true) {
            val part = input.next(4 * 1024 * 1024) ?: break
            val arg = buildJsonObject {
                putJsonObject("cursor") { put("session_id", session); put("offset", offset) }
                put("close", false)
            }
            var pending: ByteArray? = part
            api.upload(HttpMethod.Post, content("upload_session/append_v2"), part.size.toLong(),
                { done, _ -> progress(offset + done, size) }, { pending.also { pending = null } },
                mapOf("Dropbox-API-Arg" to dropboxHeader(arg)))
            offset += part.size
        }
        val result = api.upload(HttpMethod.Post, content("upload_session/finish"), 0, { _, _ -> }, { null },
            mapOf("Dropbox-API-Arg" to dropboxHeader(buildJsonObject {
                putJsonObject("cursor") { put("session_id", session); put("offset", offset) }
                put("commit", commit)
            }))).storageObject()
        check(existing == null || result.storageString("id") == existing.id) { "Dropbox upload changed the target ID" }
        progress(size, size)
    }
    override suspend fun mkdir(parent: CloudStorageNode, name: String) {
        api.json(HttpMethod.Post, rpc("create_folder_v2"), buildJsonObject {
            put("path", parent.nativePath.trimEnd('/') + "/" + name); put("autorename", false)
        })
    }
    override suspend fun remove(node: CloudStorageNode) {
        api.json(HttpMethod.Post, rpc("delete_v2"), buildJsonObject { put("path", node.id) })
    }
    override suspend fun move(node: CloudStorageNode, parent: CloudStorageNode, name: String) {
        api.json(HttpMethod.Post, rpc("move_v2"), buildJsonObject {
            put("from_path", node.id); put("to_path", parent.nativePath.trimEnd('/') + "/" + name); put("autorename", false)
        })
    }
}
