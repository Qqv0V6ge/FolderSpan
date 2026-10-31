package com.folderspan.service.network

import io.ktor.http.*
import kotlinx.serialization.json.*

internal class GoogleDriveNetworkClient(
    config: NetworkConnectionConfig,
    api: StorageHttpApi = storageHttpApi(config),
) : IdStorageProvider(config, api) {
    override val rootId: String get() = config.extras.cloud.rootId.ifBlank { "root" }
    private val fields = "id,name,mimeType,size,modifiedTime,parents,trashed"
    private fun fileUrl(id: String, parameters: Map<String, String> = emptyMap(), upload: Boolean = false): String =
        storageUrl(if (upload) "https://www.googleapis.com/upload/drive/v3/files" else "https://www.googleapis.com/drive/v3/files",
            if (id.isEmpty()) emptyList() else listOf(id),
            mapOf("supportsAllDrives" to "true") + parameters)
    private fun parse(value: JsonElement): CloudStorageNode {
        val obj = value.storageObject()
        check((obj["trashed"] as? JsonPrimitive)?.booleanOrNull != true) { "Google Drive item is in the trash" }
        val mime = obj.storageString("mimeType")
        return CloudStorageNode(
            id = obj.storageString("id"), name = obj.storageString("name"),
            directory = mime == "application/vnd.google-apps.folder",
            size = obj.storageLong("size") ?: -1L,
            modified = storageTime(obj.storageOptionalString("modifiedTime")),
            parents = (obj["parents"] as? JsonArray).orEmpty().map { it.jsonPrimitive.content },
            symbolicLink = mime == "application/vnd.google-apps.shortcut",
        )
    }
    override suspend fun node(id: String): CloudStorageNode =
        parse(api.json(HttpMethod.Get, fileUrl(id, mapOf("fields" to fields))))

    override suspend fun children(directory: CloudStorageNode): List<CloudStorageNode> = collectStoragePages { cursor ->
        val parent = directory.id.replace("\\", "\\\\").replace("'", "\\'")
        val parameters = mutableMapOf(
            "q" to "'$parent' in parents and trashed = false",
            "fields" to "nextPageToken,files($fields)", "pageSize" to "1000",
            "includeItemsFromAllDrives" to "true",
        )
        if (cursor != null) parameters["pageToken"] = cursor
        val result = api.json(HttpMethod.Get, fileUrl("", parameters)).storageObject()
        (result["files"] as? JsonArray ?: error("Google Drive page has no files")).map(::parse) to
            result.storageOptionalString("nextPageToken")
    }

    override suspend fun read(node: CloudStorageNode, size: Long, onChunk: suspend (ByteArray, Long) -> Result<Unit>) {
        val target = Url(fileUrl(node.id, mapOf("alt" to "media")))
        api.client.readStorageFile(target, size, api.bearerHeaders(), allowRedirect = { next ->
            next.protocol == URLProtocol.HTTPS &&
                (sameStorageOrigin(target, next) || next.host.endsWith(".googleusercontent.com") || next.host == "drive.usercontent.google.com")
        }, onChunk = onChunk).getOrThrow()
    }

    override suspend fun write(
        parent: CloudStorageNode, name: String, existing: CloudStorageNode?, size: Long,
        progress: (Long, Long) -> Unit, source: suspend () -> ByteArray?,
    ) {
        val metadata = buildJsonObject {
            if (existing == null) {
                put("name", name)
                putJsonArray("parents") { add(parent.id) }
            }
        }
        val session = api.request(
            if (existing == null) HttpMethod.Post else HttpMethod.Patch,
            fileUrl(existing?.id.orEmpty(), mapOf("uploadType" to "resumable"), upload = true),
            metadata,
            mapOf("X-Upload-Content-Length" to size.toString(), "X-Upload-Content-Type" to "application/octet-stream"),
        ) { response -> response.headers[HttpHeaders.Location] ?: error("Google Drive upload has no session URL") }
        val sessionUrl = Url(session)
        check(sessionUrl.protocol == URLProtocol.HTTPS && sessionUrl.host == "www.googleapis.com" &&
            sessionUrl.encodedPath.startsWith("/upload/drive/v3/files") && sessionUrl.user.isNullOrEmpty() && sessionUrl.password.isNullOrEmpty()) {
            "Google Drive returned an invalid upload session"
        }
        val result = api.upload(HttpMethod.Put, session, size, progress, source).storageObject()
        check(result.storageString("id").let { existing == null || it == existing.id }) { "Google Drive upload changed the target ID" }
    }

    override suspend fun mkdir(parent: CloudStorageNode, name: String) {
        api.json(HttpMethod.Post, fileUrl(""), buildJsonObject {
            put("name", name); put("mimeType", "application/vnd.google-apps.folder")
            putJsonArray("parents") { add(parent.id) }
        }).storageObject().storageString("id")
    }
    override suspend fun remove(node: CloudStorageNode) = api.empty(HttpMethod.Delete, fileUrl(node.id))
    override suspend fun move(node: CloudStorageNode, parent: CloudStorageNode, name: String) {
        val parameters = if (parent.id in node.parents) emptyMap() else mapOf(
            "addParents" to parent.id, "removeParents" to node.parents.joinToString(","),
        )
        api.json(HttpMethod.Patch, fileUrl(node.id, parameters), buildJsonObject { put("name", name) })
    }
}
