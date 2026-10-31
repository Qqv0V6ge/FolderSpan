package com.folderspan.service.network

import com.folderspan.utils.secureRandomBytes
import io.ktor.client.request.*
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.statement.*
import io.ktor.http.*
import kotlinx.serialization.json.*
import kotlin.io.encoding.Base64

internal class SeafileNetworkClient(
    private val config: NetworkConnectionConfig,
    private val api: StorageHttpApi = storageHttpApi(config),
) : StorageProvider, ChunkReadableNetworkClient {
    override val capabilities get() = api.capabilities().copy(sync = false)
    private val server = canonicalStorageServer(config.host)
    private val repo = config.extras.cloud.libraryId.also {
        require(it.matches(Regex("[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}"))) { "Select a Seafile library" }
    }
    private val repoToken = config.extras.cloud.seafileRepoToken
    private val root = checkedPath(config.extras.cloud.rootId.ifBlank { "/" }).trimEnd('/')
    private val json = Json { ignoreUnknownKeys = true }

    private fun checkedPath(path: String): String {
        require(path.startsWith('/') && path.length <= 16 * 1024 && path.none(Char::isISOControl)) { "Invalid Seafile path" }
        requireSafeNetworkWritePath(path)
        return path.trimEnd('/').ifBlank { "/" }
    }
    private fun remote(path: String) = root + checkedPath(path)
    private fun url(operation: String, path: String? = null, fileOperation: Boolean = false): String {
        val segments = if (repoToken) listOf("api", "v2.1", "via-repo-token", operation)
        else if (fileOperation) listOf("api", "v2.1", "repos", repo, operation)
        else listOf("api2", "repos", repo, operation)
        return storageUrl(server, segments + "", path?.let { mapOf((if (repoToken) "path" else "p") to it) } ?: emptyMap())
    }
    private suspend fun request(method: HttpMethod, url: String, form: Map<String, String>? = null): JsonElement =
        api.client.prepareRequest(url) {
            this.method = method
            api.bearerHeaders().forEach { (key, value) -> header(key, value) }
            if (form != null) setBody(FormDataContent(Parameters.build { form.forEach { (key, value) -> append(key, value) } }))
        }.execute { response ->
            if (!response.status.isSuccess()) throw StorageApiException(response.status.value)
            val text = response.readStorageBody(8L * 1024 * 1024)
            if (text.isBlank()) JsonNull else parseStorageJson(text)
        }

    override suspend fun list(path: String, requestId: String?, batchId: String?): Result<List<NetworkFileEntry>> = storageResult {
        val value = request(HttpMethod.Get, url("dir", remote(path)))
        val items = if (repoToken) value.storageObject()["dirent_list"] as? JsonArray else value as? JsonArray
        check(items != null && items.size <= 500_000) { "Invalid Seafile directory response" }
        val names = mutableSetOf<String>()
        items.map { item ->
            val obj = item.storageObject()
            val name = obj.storageString("name")
            require(!isUnsafeNetworkPathSegment(name) && name.none(Char::isISOControl) && names.add(name)) { "Invalid or duplicate Seafile entry" }
            val directory = when (obj.storageString("type")) { "dir" -> true; "file" -> false; else -> error("Unsupported Seafile entry type") }
            NetworkFileEntry(name, checkedPath(path).trimEnd('/') + "/" + name, directory,
                if (directory) -1L else obj.storageLong("size") ?: -1L,
                updatedDate = (obj.storageLong("mtime") ?: 0L).let { check(it <= Long.MAX_VALUE / 1000); it * 1000 },
                isHidden = name.startsWith('.'), isSymbolicLinkKnown = true)
        }
    }
    override suspend fun stat(path: StoragePath): Result<NetworkFileEntry> =
        if (checkedPath(path.path) == "/") storageResult {
            list("/", null, null).getOrThrow()
            NetworkFileEntry("/", "/", true, -1L)
        } else super<StorageProvider>.stat(path)

    private fun checkedTransferUrl(value: String): Url {
        val target = Url(value)
        val base = Url(server)
        require(target.protocol in listOf(URLProtocol.HTTP, URLProtocol.HTTPS) && target.host == base.host &&
            (target.protocol == URLProtocol.HTTPS || base.protocol == URLProtocol.HTTP) &&
            target.user.isNullOrEmpty() && target.password.isNullOrEmpty() && target.fragment.isEmpty()) {
            "Seafile transfer URL leaves the configured server"
        }
        return target
    }
    override suspend fun downloadByChunks(remotePath: String, size: Long, onChunk: suspend (ByteArray, Long) -> Result<Unit>): Result<Boolean> = storageResult {
        val operation = if (repoToken) "download-link" else "file"
        val link = request(HttpMethod.Get, url(operation, remote(remotePath))).jsonPrimitive.content
        val target = checkedTransferUrl(link)
        api.client.readStorageFile(target, size, emptyMap(), { sameStorageOrigin(it, target) }, onChunk = onChunk).getOrThrow()
    }
    override suspend fun download(remotePath: String, localPath: String, size: Long, onProgress: (Long, Long) -> Unit) =
        downloadStorageFile(localPath, onProgress) { consume -> downloadByChunks(remotePath, size, consume) }
    override suspend fun upload(localPath: String, remotePath: String, size: Long, onProgress: (Long, Long) -> Unit) =
        storageResult { uploadLocalStorageFile(localPath, size) { length, source -> uploadFromSource(remotePath, length, onProgress, source) }.getOrThrow() }

    override suspend fun uploadFromSource(remotePath: String, size: Long, onProgress: (Long, Long) -> Unit, readChunk: suspend () -> ByteArray?): Result<Boolean> = storageResult {
        check(capabilities.write) { "Seafile account is read-only" }
        require(size >= 0) { "Seafile upload requires a known size" }
        val path = checkedPath(remotePath)
        require(path != "/") { "Seafile root cannot be overwritten" }
        val parent = path.substringBeforeLast('/').ifBlank { "/" }
        val name = path.substringAfterLast('/')
        val target = checkedTransferUrl(request(HttpMethod.Get, url("upload-link", remote(parent))).jsonPrimitive.content)
        val boundary = "folderspan" + Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT).encode(secureRandomBytes(18))
        fun field(key: String, value: String) = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + key + "\"\r\n\r\n" + value + "\r\n"
        val filename = name.replace("\\", "\\\\").replace("\"", "\\\"")
        val prefix = (field("parent_dir", remote(parent)) + field("replace", "1") +
            "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\"" + filename +
            "\"\r\nContent-Type: application/octet-stream\r\n\r\n").encodeToByteArray()
        val suffix = ("\r\n--" + boundary + "--\r\n").encodeToByteArray()
        val destination = URLBuilder(target).apply { parameters.append("ret-json", "1") }.buildString()
        val response = api.upload(HttpMethod.Post, destination, size, onProgress, readChunk, authenticated = false,
            bodyPrefix = prefix, bodySuffix = suffix, bodyContentType = ContentType.MultiPart.FormData.withParameter("boundary", boundary))
        val files = response as? JsonArray ?: error("Seafile upload returned no file metadata")
        check(files.size == 1 && files.single().storageObject().storageString("name") == name &&
            files.single().storageObject().storageLong("size") == size) { "Seafile did not save the selected file" }
        true
    }
    override suspend fun rename(path: String, newPath: String): Result<Boolean> = storageResult {
        check(capabilities.rename) { "Seafile account is read-only" }
        val source = checkedPath(path)
        val destination = checkedPath(newPath)
        require(source != "/" && destination != "/") { "Seafile root cannot be renamed" }
        require(source.substringBeforeLast('/') == destination.substringBeforeLast('/')) { "Use file tasks to move Seafile items between directories" }
        val entry = stat(StoragePath(source)).getOrThrow()
        val parent = destination.substringBeforeLast('/').ifBlank { "/" }
        check(list(parent, null, null).getOrThrow().none { it.name == destination.substringAfterLast('/') && it.path != source }) { "Seafile rename destination already exists" }
        request(HttpMethod.Post, url(if (entry.isDirectory) "dir" else "file", remote(source), fileOperation = !entry.isDirectory),
            mapOf("operation" to "rename", "newname" to destination.substringAfterLast('/')))
        true
    }
    override suspend fun delete(path: String, isDirectory: Boolean): Result<Boolean> = storageResult {
        check(capabilities.delete) { "Seafile account is read-only" }
        val source = checkedPath(path)
        require(source != "/") { "Seafile root cannot be deleted" }
        request(HttpMethod.Delete, url(if (isDirectory) "dir" else "file", remote(source), fileOperation = !isDirectory))
        true
    }
    override suspend fun createFolder(path: String): Result<Boolean> = storageResult {
        check(capabilities.write) { "Seafile account is read-only" }
        val target = checkedPath(path)
        require(target != "/") { "Seafile root already exists" }
        val parent = target.substringBeforeLast('/').ifBlank { "/" }
        check(list(parent, null, null).getOrThrow().none { it.name == target.substringAfterLast('/') }) { "Seafile destination already exists" }
        request(HttpMethod.Post, url("dir", remote(target)), mapOf("operation" to "mkdir"))
        true
    }
    override suspend fun createFile(path: String) = uploadFromSource(path, 0L, readChunk = { null })
    override suspend fun close() = api.close()
}
