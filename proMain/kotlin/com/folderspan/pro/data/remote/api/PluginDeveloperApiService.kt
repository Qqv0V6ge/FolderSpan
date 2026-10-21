package com.folderspan.pro.data.remote.api

import com.folderspan.pro.core.common.ApiResult
import com.folderspan.pro.core.common.JsonResult
import com.folderspan.pro.core.common.parseApiMessage
import com.folderspan.pro.core.network.GatewayConfig
import com.folderspan.pro.core.network.defaultJson
import com.folderspan.pro.data.remote.dto.CreatePluginProjectRequest
import com.folderspan.pro.data.remote.dto.PluginArtifactUploadQuery
import com.folderspan.pro.data.remote.dto.PluginDeveloperListQuery
import com.folderspan.pro.data.remote.dto.PluginProjectLease
import com.folderspan.pro.data.remote.dto.PluginProjectRevisionRequest
import com.folderspan.pro.data.remote.dto.PluginProjectUploadRequest
import com.folderspan.pro.data.remote.dto.PluginSessionBuildRequest
import com.folderspan.pro.data.remote.dto.PluginSessionRequest
import com.folderspan.pro.data.remote.dto.PublishPluginBuildRequest
import com.folderspan.pro.data.remote.dto.RenamePluginProjectRequest
import com.folderspan.pro.data.remote.dto.RevokePluginDeviceRequest
import com.folderspan.pro.data.remote.dto.StartPluginSessionRequest
import com.folderspan.pro.data.remote.dto.SubmitPluginRequest
import com.folderspan.pro.data.remote.dto.UnpublishPluginRequest
import io.ktor.client.HttpClient
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.forms.FormDataContent
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareRequest
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpMethod
import io.ktor.http.Parameters
import io.ktor.http.URLBuilder
import io.ktor.http.URLProtocol
import io.ktor.http.contentType
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readAvailable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.yield
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.encodeToJsonElement
import strings.AppStrings

data class PluginDeveloperDownload(val bytes: ByteArray, val contentType: String?, val sha256: String?)

/** Authenticated developer endpoints. Private responses and tickets never use the API cache. */
class PluginDeveloperApiService(
    client: HttpClient,
    config: GatewayConfig = GatewayConfig(),
) : BaseApiService(client, config) {
    suspend fun projects(token: String, query: PluginDeveloperListQuery = PluginDeveloperListQuery()): JsonResult =
        requestJson(HttpMethod.Get, "/developer/projects", token) { applyListQuery(query) }

    suspend fun createProject(request: CreatePluginProjectRequest, token: String): JsonResult =
        post("/developer/projects", request, token)

    suspend fun project(projectId: String, token: String): JsonResult =
        requestJson(HttpMethod.Get, projectPath(projectId), token)

    suspend fun renameProject(
        projectId: String, request: RenamePluginProjectRequest, lease: PluginProjectLease, token: String,
    ): JsonResult = requestJson(HttpMethod.Patch, projectPath(projectId), token, defaultJson.encodeToJsonElement(request), lease)

    suspend fun deleteProject(projectId: String, request: PluginProjectRevisionRequest, token: String): JsonResult = jsonCall {
        client.request(routes.plugin(projectPath(projectId))) {
            method = HttpMethod.Delete
            developerHeaders(token)
            contentType(ContentType.Application.FormUrlEncoded)
            setBody(FormDataContent(Parameters.build {
                append("baseRevision", request.baseRevision.toString())
                append("requestId", request.requestId)
            }))
        }
    }

    suspend fun exportProject(projectId: String, token: String): ApiResult<PluginDeveloperDownload> =
        binary(projectPath(projectId) + "/export", token, MAX_PROJECT_BYTES)

    suspend fun restoreProject(projectId: String, request: PluginProjectRevisionRequest, token: String): JsonResult =
        post(projectPath(projectId) + "/restore", request, token)

    suspend fun trashProject(
        projectId: String, request: PluginProjectRevisionRequest, lease: PluginProjectLease, token: String,
    ): JsonResult = post(projectPath(projectId) + "/trash", request, token, lease)

    suspend fun projectRoomTicket(projectId: String, token: String): JsonResult =
        requestJson(HttpMethod.Post, projectPath(projectId) + "/room-ticket", token)

    suspend fun releaseProjectRoom(projectId: String, lease: PluginProjectLease, token: String): JsonResult =
        requestJson(HttpMethod.Post, projectPath(projectId) + "/room-release", token, lease = lease)

    suspend fun reserveProjectUpload(
        projectId: String, request: PluginProjectUploadRequest, lease: PluginProjectLease, token: String,
    ): JsonResult = post(projectPath(projectId) + "/uploads", request, token, lease)

    suspend fun uploadProjectChunk(
        projectId: String, uploadId: String, sha256: String, offset: Long, bytes: ByteArray,
        lease: PluginProjectLease, token: String,
    ): JsonResult = uploadChunk(projectPath(projectId) + "/uploads", uploadId, sha256, offset, bytes, token, lease)

    suspend fun commitProjectUpload(projectId: String, uploadId: String, lease: PluginProjectLease, token: String): JsonResult =
        requestJson(HttpMethod.Post, uploadPath(projectId, uploadId, trashed = false) + "/commit", token, lease = lease)

    // Recycled projects reject active-room credentials; these calls deliberately omit the lease headers.
    suspend fun reserveTrashUpload(projectId: String, request: PluginProjectUploadRequest, token: String): JsonResult =
        post(projectPath(projectId) + "/trash/uploads", request, token)

    suspend fun uploadTrashChunk(
        projectId: String, uploadId: String, sha256: String, offset: Long, bytes: ByteArray, token: String,
    ): JsonResult = uploadChunk(projectPath(projectId) + "/trash/uploads", uploadId, sha256, offset, bytes, token)

    suspend fun commitTrashUpload(projectId: String, uploadId: String, token: String): JsonResult =
        requestJson(HttpMethod.Post, uploadPath(projectId, uploadId, trashed = true) + "/commit", token)

    suspend fun usage(token: String): JsonResult = requestJson(HttpMethod.Get, "/developer/usage", token)

    suspend fun uploadArtifact(
        query: PluginArtifactUploadQuery, bytes: ByteArray, lease: PluginProjectLease, token: String,
    ): JsonResult = jsonCall {
        val limit = when (query.kind) {
            "package", "build" -> MAX_PACKAGE_BYTES
            "media" -> MAX_MEDIA_BYTES
            else -> error("Invalid plugin artifact kind")
        }
        require(bytes.isNotEmpty() && bytes.size <= limit)
        client.request(routes.plugin("/developer/packages")) {
            method = HttpMethod.Post
            developerHeaders(token, lease)
            parameter("projectId", query.projectId)
            parameter("projectRevision", query.projectRevision)
            parameter("requestId", query.requestId)
            parameter("kind", query.kind)
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }
    }

    suspend fun artifact(artifactId: String, token: String): JsonResult =
        requestJson(HttpMethod.Get, artifactPath(artifactId), token)

    suspend fun downloadArtifact(artifactId: String, token: String): ApiResult<PluginDeveloperDownload> =
        binary(artifactPath(artifactId), token, MAX_PACKAGE_BYTES) { parameter("download", true) }

    suspend fun startSession(request: StartPluginSessionRequest, token: String): JsonResult =
        post("/developer/sessions", request, token)

    suspend fun publishBuild(request: PublishPluginBuildRequest, token: String): JsonResult =
        post("/developer/sessions/build", request, token)

    suspend fun session(request: PluginSessionRequest, token: String): JsonResult =
        post("/developer/sessions/read", request, token)

    suspend fun regeneratePairing(request: PluginSessionRequest, token: String): JsonResult =
        post("/developer/sessions/pairing", request, token)

    suspend fun sessionDevices(request: PluginSessionRequest, token: String): JsonResult =
        post("/developer/sessions/devices", request, token)

    suspend fun stopSession(request: PluginSessionRequest, token: String): JsonResult =
        post("/developer/sessions/stop", request, token)

    suspend fun sessionWebSocketTicket(request: PluginSessionRequest, token: String): JsonResult =
        post("/developer/sessions/websocket", request, token)

    suspend fun revokeDevice(request: RevokePluginDeviceRequest, token: String): JsonResult =
        post("/developer/sessions/revoke-device", request, token)

    suspend fun downloadBuild(request: PluginSessionBuildRequest, token: String): ApiResult<PluginDeveloperDownload> =
        binary("/developer/sessions/builds/read", token, MAX_PACKAGE_BYTES, HttpMethod.Post) {
            contentType(ContentType.Application.Json)
            setBody(defaultJson.encodeToString(request))
        }

    suspend fun submissions(
        token: String, query: PluginDeveloperListQuery = PluginDeveloperListQuery(), projectId: String? = null,
    ): JsonResult = requestJson(HttpMethod.Get, "/developer/submissions", token) {
        applyListQuery(query)
        projectId?.let { parameter("projectId", it) }
    }

    suspend fun submit(request: SubmitPluginRequest, token: String): JsonResult = post("/developer/submissions", request, token)

    suspend fun submission(submissionId: String, token: String): JsonResult =
        requestJson(HttpMethod.Get, submissionPath(submissionId), token)

    suspend fun deleteSubmission(submissionId: String, token: String): JsonResult =
        requestJson(HttpMethod.Delete, submissionPath(submissionId), token)

    suspend fun downloadSubmissionSource(submissionId: String, token: String): ApiResult<PluginDeveloperDownload> =
        binary(submissionPath(submissionId), token, MAX_PROJECT_BYTES) { parameter("download", "source") }

    suspend fun downloadSubmissionPackage(submissionId: String, token: String): ApiResult<PluginDeveloperDownload> =
        binary(submissionPath(submissionId), token, MAX_PACKAGE_BYTES) { parameter("download", "package") }

    suspend fun submissionMedia(submissionId: String, artifactId: String, token: String): ApiResult<PluginDeveloperDownload> =
        binary(submissionPath(submissionId) + "/media/${artifactId.pluginPathSegment()}", token, MAX_MEDIA_BYTES)

    suspend fun unpublish(pluginId: String, request: UnpublishPluginRequest, token: String): JsonResult =
        post("/developer/plugins/${pluginId.pluginPathSegment()}/unpublish", request, token)

    suspend fun earnings(token: String, query: PluginDeveloperListQuery = PluginDeveloperListQuery()): JsonResult =
        requestJson(HttpMethod.Get, "/developer/earnings", token) { applyListQuery(query) }

    suspend fun earningsSummary(token: String): JsonResult = requestJson(HttpMethod.Get, "/developer/earnings/summary", token)

    suspend fun settlements(token: String, page: Int? = null, pageSize: Int? = null): JsonResult =
        requestJson(HttpMethod.Get, "/developer/settlements", token) {
            page?.let { parameter("page", it) }
            pageSize?.let { parameter("pageSize", it) }
        }

    /** Tickets belong in the first frame within five seconds, never in either URL. */
    fun projectWebSocketUrl(): String = webSocketUrl("/connect/projects/ws")
    fun developmentWebSocketUrl(): String = webSocketUrl("/connect/ws")

    private fun webSocketUrl(path: String): String = URLBuilder(routes.plugin(path)).apply {
        protocol = when (protocol) {
            URLProtocol.HTTPS -> URLProtocol.WSS
            URLProtocol.HTTP -> URLProtocol.WS
            else -> error("Invalid plugin gateway protocol")
        }
    }.buildString()

    private suspend inline fun <reified T> post(
        path: String, request: T, token: String, lease: PluginProjectLease? = null,
    ): JsonResult = requestJson(HttpMethod.Post, path, token, defaultJson.encodeToJsonElement(request), lease)

    private suspend fun requestJson(
        method: HttpMethod, path: String, token: String, body: JsonElement? = null,
        lease: PluginProjectLease? = null, configure: HttpRequestBuilder.() -> Unit = {},
    ): JsonResult = jsonCall {
        client.request(routes.plugin(path)) {
            this.method = method
            developerHeaders(token, lease)
            if (body != null) {
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
            configure()
        }
    }

    private suspend fun uploadChunk(
        path: String, uploadId: String, sha256: String, offset: Long, bytes: ByteArray,
        token: String, lease: PluginProjectLease? = null,
    ): JsonResult = jsonCall {
        require(Regex("[0-9a-f]{64}").matches(sha256) && offset >= 0 && bytes.size in 1..MAX_CHUNK_BYTES)
        client.request(routes.plugin("$path/${uploadId.pluginPathSegment()}/files/$sha256")) {
            method = HttpMethod.Put
            developerHeaders(token, lease)
            parameter("offset", offset)
            contentType(ContentType.Application.OctetStream)
            setBody(bytes)
        }
    }

    private suspend fun binary(
        path: String, token: String, limit: Int, method: HttpMethod = HttpMethod.Get,
        configure: HttpRequestBuilder.() -> Unit = {},
    ): ApiResult<PluginDeveloperDownload> = safeCall {
        client.prepareRequest(routes.plugin(path)) {
            this.method = method
            developerHeaders(token)
            configure()
        }.execute { response ->
            if (response.status.value !in 200..299) {
                throw ApiHttpStatusException(response.status.value,
                    parseApiMessage(response.bodyAsText()) ?: AppStrings.ui_file_download_failed)
            }
            require(response.contentType()?.withoutParameters() in BINARY_CONTENT_TYPES) { AppStrings.ui_file_download_failed }
            val length = response.headers[HttpHeaders.ContentLength]?.toLong()?.also { require(it in 0..limit.toLong()) }
            val bytes = response.bodyAsChannel().readPluginBytes(limit)
            require(length == null || length == bytes.size.toLong()) { AppStrings.ui_file_download_failed }
            PluginDeveloperDownload(bytes, response.headers[HttpHeaders.ContentType], response.headers["X-Content-SHA256"])
        }
    }

    private fun HttpRequestBuilder.developerHeaders(token: String, lease: PluginProjectLease? = null) {
        require(token.isNotBlank())
        auth(token)
        header(HttpHeaders.AcceptLanguage, marketplaceLocale())
        lease?.let {
            require(it.token.isNotBlank() && it.generation > 0)
            header("X-Project-Lease", it.token)
            header("X-Project-Generation", it.generation)
        }
    }

    private fun HttpRequestBuilder.applyListQuery(query: PluginDeveloperListQuery) {
        query.page?.let { parameter("page", it) }
        query.pageSize?.let { parameter("pageSize", it) }
        query.state?.let { parameter("state", it) }
    }

    private fun projectPath(id: String) = "/developer/projects/${id.pluginPathSegment()}"
    private fun artifactPath(id: String) = "/developer/artifacts/${id.pluginPathSegment()}"
    private fun submissionPath(id: String) = "/developer/submissions/${id.pluginPathSegment()}"
    private fun uploadPath(projectId: String, uploadId: String, trashed: Boolean) =
        projectPath(projectId) + (if (trashed) "/trash/uploads/" else "/uploads/") + uploadId.pluginPathSegment()

    private companion object {
        const val MAX_PACKAGE_BYTES = 20 * 1024 * 1024
        const val MAX_MEDIA_BYTES = 5 * 1024 * 1024
        const val MAX_CHUNK_BYTES = 1024 * 1024
        const val MAX_PROJECT_BYTES = 512 * 1024 * 1024
        val BINARY_CONTENT_TYPES = setOf(ContentType.Application.OctetStream, ContentType.Application.Zip,
            ContentType.Image.PNG, ContentType.Image.JPEG)
    }
}

private suspend fun ByteReadChannel.readPluginBytes(limit: Int): ByteArray {
    val chunks = mutableListOf<ByteArray>()
    var size = 0
    val buffer = ByteArray(64 * 1024)
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = readAvailable(buffer, 0, minOf(buffer.size, limit - size + 1))
        if (count < 0) break
        if (count == 0) { yield(); continue }
        size += count
        require(size <= limit) { "Plugin download exceeds its limit" }
        chunks += buffer.copyOf(count)
    }
    return ByteArray(size).also { result ->
        var offset = 0
        for (chunk in chunks) { chunk.copyInto(result, offset); offset += chunk.size }
    }
}
